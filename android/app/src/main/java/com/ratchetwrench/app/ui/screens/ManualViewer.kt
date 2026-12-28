// ManualViewer.kt — the imported owner's manual, as pages (issue #116): swipe or step through the pages, jump to a
// chapter from its contents, search its text, or open the PDF in another app.  Works offline: the PDF is on the phone
// (read here, or downloaded once from the computer).  Pages are drawn by Android's own PDF reader, in the background.
package com.ratchetwrench.app.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.ratchetwrench.app.ui.AlertDialog
import com.ratchetwrench.app.ui.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.ratchetwrench.app.ui.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.Attachment
import com.ratchetwrench.app.data.DocCache
import com.ratchetwrench.app.data.PdfOutline
import com.ratchetwrench.app.data.PdfText
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.TopBar
import com.ratchetwrench.app.ui.UiIcon
import com.ratchetwrench.app.ui.WrenchLoader
import com.ratchetwrench.app.ui.safeBack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** The PDF of [a], open for drawing; closed when the viewer goes. */
private class OpenPdf(file: File) : java.io.Closeable {
    private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val pdf = try { PdfRenderer(fd) } catch (e: Exception) { fd.close(); throw e }
    val pages = pdf.pageCount
    /** PdfRenderer draws one page at a time. */
    private val lock = Mutex()
    private var closed = false

    /** Page [i] drawn [width] pixels wide (white paper), or null once closed. */
    suspend fun draw(i: Int, width: Int): Bitmap? = lock.withLock {
        if (closed) return null
        withContext(Dispatchers.IO) {
            pdf.openPage(i).use { p ->
                val w = width.coerceIn(320, 2000)
                val h = (w.toLong() * p.height / p.width.coerceAtLeast(1)).toInt().coerceIn(1, 4000)
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
                    b.eraseColor(android.graphics.Color.WHITE)
                    p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    }

    /** The page's width / height (for its box before it is drawn). */
    suspend fun ratio(i: Int): Float = lock.withLock {
        if (closed) return 0.77f
        withContext(Dispatchers.IO) { pdf.openPage(i).use { p -> p.width.toFloat() / p.height.coerceAtLeast(1) } }
    }

    override fun close() { kotlinx.coroutines.runBlocking { lock.withLock { closed = true; runCatching { pdf.close() }; runCatching { fd.close() } } } }
}

/**
 * Specs → Owner's Manual on the phone once it's imported (D148): a manual of hundreds of pages is too big to page through in
 * the app, so it goes straight to the phone's PDF app (or the link it came from).  The file is on the phone, or downloaded
 * once from the computer and then kept, so it opens offline.
 */
@Composable
fun ManualOpener(nav: NavHostController, a: Attachment) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val x = LocalExtra.current
    var progress by remember(a.id) { mutableStateOf<String?>(null) }
    var note by remember(a.id) { mutableStateOf<String?>(null) }
    val link = com.ratchetwrench.app.domain.ManualFiles.link(a.caption)
    val file by produceState<Result<File>?>(null, a.id) {
        value = runCatching {
            withContext(Dispatchers.IO) {
                DocCache.get(ctx, repo.store, a) { done, total ->
                    progress = if (total > 0) "Getting the manual… ${"%.1f".format(java.util.Locale.US, done / 1e6)} of ${"%.1f".format(java.util.Locale.US, total / 1e6)} MB"
                        else "Getting the manual… ${"%.1f".format(java.util.Locale.US, done / 1e6)} MB"
                }
            }
        }
    }
    fun openPdf(f: File) {
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Open PDF").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { note = "No app on this phone opens PDFs." + if (link != null) " Open the link instead." else "" }
    }
    fun openLink() {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { note = "No app on this phone opens links." }
    }
    // Straight to the PDF app the first time the file is ready (rememberSaveable: not again when coming back from it).
    var launched by androidx.compose.runtime.saveable.rememberSaveable(a.id) { mutableStateOf(false) }
    LaunchedEffect(file) {
        val f = file?.getOrNull() ?: return@LaunchedEffect
        if (!launched) { launched = true; openPdf(f) }
    }
    Scaffold(topBar = { TopBar("Owner's Manual", onBack = { nav.safeBack() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val f = file?.getOrNull()
            val err = file?.exceptionOrNull()
            SectionCard {
                Text(com.ratchetwrench.app.domain.ManualFiles.title(a.caption).ifBlank { a.original_name.ifBlank { "Owner's manual" } }, fontWeight = FontWeight.Bold)
                Text(listOfNotNull(a.page_count?.takeIf { it > 0 }?.let { "$it pages" }, a.size_bytes.takeIf { it > 0 }?.let { "%.1f MB".format(java.util.Locale.US, it / 1e6) },
                    "specs saved from it are in Specs").joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = x.muted)
                when {
                    file == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        WrenchLoader(size = 48.dp, contentDescription = "Getting the manual")
                        Text(progress ?: "Getting the manual…")
                    }
                    f != null -> PrimaryButton("Open PDF", "external", Modifier.fillMaxWidth()) { openPdf(f) }
                    else -> Text(if (err is java.io.IOException) err.message ?: "The manual couldn't be opened." else "The manual couldn't be opened on this phone.",
                        color = x.repair)
                }
                if (link != null) SecondaryButton("Open the Link", "external", Modifier.fillMaxWidth()) { openLink() }
                note?.let { Text(it, color = x.repair, style = MaterialTheme.typography.bodySmall) }
            }
            Text("Opens in your PDF app, which handles a manual of hundreds of pages quickly. To use another manual, delete this one in Documents and import again.",
                style = MaterialTheme.typography.bodySmall, color = x.muted)
        }
    }
}

@Composable
fun ManualViewer(nav: NavHostController, a: Attachment) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    var progress by remember(a.id) { mutableStateOf<String?>(null) }
    // The file: on the phone, or downloaded once from the computer (then it opens offline).
    val file by produceState<Result<File>?>(null, a.id) {
        value = runCatching {
            withContext(Dispatchers.IO) {
                DocCache.get(ctx, repo.store, a) { done, total ->
                    progress = if (total > 0) "Downloading the manual… ${"%.1f".format(java.util.Locale.US, done / 1e6)} of ${"%.1f".format(java.util.Locale.US, total / 1e6)} MB"
                        else "Downloading the manual… ${"%.1f".format(java.util.Locale.US, done / 1e6)} MB"
                }
            }
        }
    }
    val pdf by produceState<Result<OpenPdf>?>(null, file) {
        val f = file?.getOrNull()
        value = if (file == null) null else if (f == null) Result.failure(file!!.exceptionOrNull()!!) else runCatching { withContext(Dispatchers.IO) { OpenPdf(f) } }
    }
    DisposableEffect(pdf) { onDispose { pdf?.getOrNull()?.close() } }
    val open = pdf?.getOrNull()
    if (open == null) {
        Scaffold(topBar = { TopBar("Owner's Manual", onBack = { nav.safeBack() }) }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val err = pdf?.exceptionOrNull()
                if (err == null) SectionCard {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        WrenchLoader(size = 96.dp, contentDescription = "Opening the manual")
                        Text(progress ?: "Opening the manual…")
                    }
                } else SectionCard {
                    Text(if (err is java.io.IOException) err.message ?: "The manual couldn't be opened." else "This PDF couldn't be opened on this phone. It may be damaged; delete it in Documents and import it again.")
                }
            }
        }
        return
    }
    PagesView(nav, a, file!!.getOrThrow(), open)
}

@Composable
private fun PagesView(nav: NavHostController, a: Attachment, file: File, pdf: OpenPdf) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val x = LocalExtra.current
    val prefs = remember { ctx.getSharedPreferences("manual-viewer", android.content.Context.MODE_PRIVATE) }
    val pager = rememberPagerState(initialPage = prefs.getInt(a.id, 0).coerceIn(0, (pdf.pages - 1).coerceAtLeast(0))) { pdf.pages }
    LaunchedEffect(pager.currentPage) { prefs.edit().putInt(a.id, pager.currentPage).apply() }
    // Contents: worked out once from the PDF's bookmarks, then kept.
    val toc by produceState(DocCache.contents(ctx, a.id) ?: emptyList(), a.id) {
        if (DocCache.contents(ctx, a.id) == null) {
            val t = withContext(Dispatchers.IO) { PdfOutline.read(file) }
            DocCache.saveContents(ctx, a.id, t); value = t
        }
    }
    var tocOpen by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<Int>?>(null) }
    var hitAt by remember { mutableStateOf(0) }
    var searchNote by remember { mutableStateOf<String?>(null) }
    var goTo by remember { mutableStateOf(false) }
    var zoomed by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun jump(i: Int) { zoomed = false; scope.launch { pager.animateScrollToPage(i.coerceIn(0, pdf.pages - 1)) } }

    /** Find the pages with [q] in their text (read once and kept; Android 15+ reads a PDF's text). */
    fun search(q: String) {
        val text = q.trim()
        if (text.length < 2) { hits = null; searchNote = "Type at least 2 letters."; return }
        job?.cancel()
        job = scope.launch {
            var pages = DocCache.pages(ctx, a.id)
            if (pages == null) {
                if (!PdfText.supported) { searchNote = "Search needs Android 15, which can read a PDF's text. Use Contents to find the chapter."; return@launch }
                pages = withContext(Dispatchers.IO) {
                    val me = coroutineContext
                    PdfText.pages(file) { done, total -> me.ensureActive(); scope.launch { searchNote = "Getting the manual ready to search… page ${done + 1} of $total" } }
                }
                DocCache.savePages(ctx, a.id, pages)
            }
            val found = withContext(Dispatchers.Default) { pages.indices.filter { pages[it].contains(text, ignoreCase = true) } }
            hits = found; hitAt = 0
            searchNote = if (found.isEmpty()) "Not found in the manual." else null
            found.firstOrNull()?.let { jump(it) }
        }
    }

    fun openPdf() {
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Open PDF").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { searchNote = "No app on this phone opens PDFs." }
    }

    Scaffold(topBar = {
        TopBar("Owner's Manual", onBack = { nav.safeBack() }) {
            IconButton({ searching = !searching; if (!searching) { hits = null; searchNote = null } }) { UiIcon("search", description = "Search the manual") }
            IconButton({ openPdf() }) { UiIcon("external", description = "Open PDF") }
        }
    }, bottomBar = {
        Surface(tonalElevation = 2.dp) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                IconButton({ jump(pager.currentPage - 1) }, enabled = pager.currentPage > 0) { UiIcon("chevron_left", description = "Previous page") }
                Text("${pager.currentPage + 1} / ${pdf.pages}", Modifier.clip(RoundedCornerShape(8.dp)).clickable { goTo = true }.padding(horizontal = 16.dp, vertical = 8.dp)
                    .semantics { contentDescription = "Page ${pager.currentPage + 1} of ${pdf.pages}. Go to a page" }, fontWeight = FontWeight.SemiBold)
                IconButton({ jump(pager.currentPage + 1) }, enabled = pager.currentPage < pdf.pages - 1) { UiIcon("chevron_right", description = "Next page") }
            }
        }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (toc.isNotEmpty()) Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                val here = toc.lastOrNull { !it.first.startsWith("  ") && it.second <= pager.currentPage + 1 } ?: toc.first()
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable { tocOpen = true }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${here.first.trim()} · p. ${here.second}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    UiIcon("chevron_down", Modifier.size(18.dp), description = "Contents")
                }
                DropdownMenu(tocOpen, { tocOpen = false }) {
                    toc.forEach { (t, p) ->
                        DropdownMenuItem({ Text("${t.trimEnd()} · p. $p", fontWeight = if (t.startsWith("  ")) FontWeight.Normal else FontWeight.SemiBold) },
                            onClick = { tocOpen = false; jump(p - 1) })
                    }
                }
            }
            if (searching) Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(query, { query = it; hits = null }, Modifier.fillMaxWidth(), singleLine = true, label = { com.ratchetwrench.app.ui.NoCopy { Text("Search the manual") } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { search(query) }),
                    trailingIcon = { IconButton({ search(query) }) { UiIcon("search", description = "Search") } }, shape = RoundedCornerShape(14.dp))
                val h = hits
                if (h != null && h.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Page ${h[hitAt] + 1} · ${hitAt + 1} of ${h.size} page${if (h.size == 1) "" else "s"}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    IconButton({ hitAt = (hitAt - 1 + h.size) % h.size; jump(h[hitAt]) }) { UiIcon("chevron_left", description = "Previous match") }
                    IconButton({ hitAt = (hitAt + 1) % h.size; jump(h[hitAt]) }) { UiIcon("chevron_right", description = "Next match") }
                }
                searchNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = x.muted) }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).background(MaterialTheme.colorScheme.surfaceVariant)) {
                val widthPx = with(LocalDensity.current) { maxWidth.toPx() }.toInt()
                HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, beyondViewportPageCount = 1, key = { it }) { i ->
                    PdfPageView(pdf, i, (widthPx * 1.25f).toInt(), zoomed && i == pager.currentPage) { zoomed = !zoomed }
                }
            }
        }
    }
    if (goTo) {
        var text by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { goTo = false }, title = { Text("Go to Page") },
            text = { com.ratchetwrench.app.ui.Field("Page (1–${pdf.pages})", text, { text = it.filter { c -> c.isDigit() }.take(5) }, numeric = true) },
            confirmButton = { TextButton({ text.toIntOrNull()?.let { jump(it - 1) }; goTo = false }) { Text("Go") } },
            dismissButton = { TextButton({ goTo = false }) { Text("Cancel") } })
    }
}

/** One page: drawn in the background, white paper on the grey desk; double-tap zooms in (then drag to move around). */
@Composable
private fun PdfPageView(pdf: OpenPdf, i: Int, widthPx: Int, zoomed: Boolean, onToggleZoom: () -> Unit) {
    val ratio by produceState(0.77f, i) { value = runCatching { pdf.ratio(i) }.getOrDefault(0.77f) }
    val bmp by produceState<Bitmap?>(null, i, widthPx) { value = runCatching { pdf.draw(i, widthPx) }.getOrNull() }
    var offset by remember(i) { mutableStateOf(Offset.Zero) }
    val scale = if (zoomed) 2.2f else 1f
    LaunchedEffect(zoomed) { if (!zoomed) offset = Offset.Zero }
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState(), enabled = !zoomed)
        .pointerInput(i) { detectTapGestures(onDoubleTap = { onToggleZoom() }) }
        .then(if (zoomed) Modifier.pointerInput("pan$i") {
            detectDragGestures { change, drag ->
                change.consume()
                val maxX = size.width * (scale - 1) / 2; val maxY = size.height * (scale - 1) / 2
                offset = Offset((offset.x + drag.x).coerceIn(-maxX, maxX), (offset.y + drag.y).coerceIn(-maxY, maxY))
            }
        } else Modifier)
        .padding(10.dp), contentAlignment = Alignment.TopCenter) {
        val b = bmp
        val m = Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(0.2f, 5f))
            .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }
            .background(Color.White)
        if (b == null) Box(m, contentAlignment = Alignment.Center) { LinearProgressIndicator(Modifier.fillMaxWidth(0.4f)) }
        else Image(b.asImageBitmap(), contentDescription = "Page ${i + 1}", modifier = m, contentScale = ContentScale.FillWidth)
    }
}
