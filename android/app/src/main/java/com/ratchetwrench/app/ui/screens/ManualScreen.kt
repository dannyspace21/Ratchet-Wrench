// ManualScreen.kt — Specs → "Fill from owner's manual".
//
// The manual is read on the computer (the Ratchet Wrench server reads PDF
// text in a locked-down helper; the phone can't).  The server PROPOSES the
// oil, coolant, transmission and brake fluid types and capacities it found,
// each with the page and line it came from.  The owner picks / edits / skips
// each one; approved values are saved "From owner's manual" and synced.
// Nothing is sent anywhere except the owner's own server.
package com.ratchetwrench.app.ui.screens

import com.ratchetwrench.app.ui.safeBack
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.Api
import com.ratchetwrench.app.data.JsonFormat
import com.ratchetwrench.app.domain.Catalog
import com.ratchetwrench.app.ui.Field
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.TopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/** A value found in the manual: what it says, on which page, in which line. */
data class ManualOption(val value: String, val page: Int, val snippet: String, val where: String = "page $page")

/** One spec on the review screen. */
class ManualProposal(val key: String, val label: String, val current: String?, val options: List<ManualOption>,
                     /** The saved value came from the VIN: the VIN wins over the manual, so it can't be replaced here. */
                     val locked: Boolean = false) {
    var chosen by mutableStateOf(0)
    var value by mutableStateOf(options.firstOrNull()?.value ?: "")
    var keep by mutableStateOf(current.isNullOrBlank() && !locked)
}

object ManualResult {
    /** Parse the server's /manual/scan answer. */
    fun parse(body: String): Triple<Int, Int, List<ManualProposal>> {
        val o = JsonFormat.parseToJsonElement(body).jsonObject
        val specs = o["specs"]?.jsonArray.orEmpty().map { el ->
            val s = el.jsonObject
            ManualProposal(
                key = s["key"]!!.jsonPrimitive.content,
                label = s["label"]?.jsonPrimitive?.contentOrNull ?: "",
                current = s["current"]?.jsonPrimitive?.contentOrNull,
                options = s["options"]?.jsonArray.orEmpty().map { op ->
                    val x = op.jsonObject
                    ManualOption(x["value"]!!.jsonPrimitive.content, x["page"]?.jsonPrimitive?.intOrNull ?: 0, x["snippet"]?.jsonPrimitive?.contentOrNull ?: "",
                    x["where"]?.jsonPrimitive?.contentOrNull ?: "page ${x["page"]?.jsonPrimitive?.intOrNull ?: 0}")
                },
                locked = s["locked"]?.jsonPrimitive?.booleanOrNull == true)
        }.filter { it.options.isNotEmpty() }
        return Triple(o["pages"]?.jsonPrimitive?.intOrNull ?: 0, o["readable_pages"]?.jsonPrimitive?.intOrNull ?: 0, specs)
    }
}

private data class SavedManual(val id: String, val title: String)

/** Where specs usually are in an owner's manual (same list as the web app). */
val MANUAL_SECTIONS = listOf(
    "Technical data / Specifications", "Capacities / Fluids and lubricants", "Light bulbs",
    "Tires and wheels / Tire pressure", "Wiper blades, Battery, Spark plugs", "Air conditioning (refrigerant)",
)

/** "Share → Ratchet Wrench": which vehicle is this manual text for? */
@Composable
fun ShareManualScreen(nav: NavHostController) {
    val repo = LocalRepo.current
    val vehicles by repo.db.vehicles().observeAll().collectAsState(initial = null)
    Scaffold(topBar = { TopBar("Read manual text", onBack = { com.ratchetwrench.app.SharedManualText.take(); nav.safeBack() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Which vehicle is this owner's manual text for? Next you'll review every value before anything is saved.", color = LocalExtra.current.muted)
            val list = vehicles
            when {
                list == null -> Unit
                list.isEmpty() -> Text("Add a vehicle first, then share the text again.", color = LocalExtra.current.muted)
                list.size == 1 -> LaunchedEffect(Unit) { nav.navigate("manual/${list[0].id}") { popUpTo("share-manual") { inclusive = true } } }
                else -> list.forEach { v ->
                    SecondaryButton(listOfNotNull(v.nickname.ifBlank { null }, listOfNotNull(v.year?.toString(), v.make, v.model).joinToString(" ")).joinToString(" — "),
                        "car", Modifier.fillMaxWidth()) { nav.navigate("manual/${v.id}") { popUpTo("share-manual") { inclusive = true } } }
                }
            }
        }
    }
}

@Composable
fun ManualScreen(nav: NavHostController, vehicleId: String) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // Connected to a computer: its saved manuals are listed too (if it can be reached).
    // Everything else — links, pasted text, PDFs — is read right here on the phone.
    val server = repo.store.mode == "server"
    val manuals = remember { mutableStateListOf<SavedManual>() }
    val vehicle by repo.db.vehicles().observe(vehicleId).collectAsState(initial = null)
    var how by remember { mutableStateOf("pdf") }
    var links by remember { mutableStateOf("") }
    // One or more pasted sections (web manuals split the specs over many pages).
    val pastes = remember { mutableStateListOf("") }
    var picked by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf<String?>(null) }
    val proposals = remember { mutableStateListOf<ManualProposal>() }
    val maxBytes = 40 * 1024 * 1024
    // Manuals kept with this vehicle (PDFs, and links whose PDF was deleted).
    val attachments by repo.db.attachments().observeForVehicle(vehicleId).collectAsState(initial = emptyList())
    val keptManuals = attachments.filter { it.category == "manual" && it.deleted_at == null }
    var confirmDelete by remember { mutableStateOf<com.ratchetwrench.app.data.Attachment?>(null) }

    LaunchedEffect(server) {
        if (!server) { loaded = true; return@LaunchedEffect }
        try {
            val body = withContext(Dispatchers.IO) { Api(repo.store).get("/api/attachments?vehicle_id=$vehicleId") }
            manuals.clear()
            JsonFormat.parseToJsonElement(body).jsonArray.map { it.jsonObject }
                .filter { it["category"]?.jsonPrimitive?.contentOrNull == "manual" && it["has_file"]?.jsonPrimitive?.booleanOrNull == true }
                .forEach { a -> manuals += SavedManual(a["id"]!!.jsonPrimitive.content,
                    (a["caption"]?.jsonPrimitive?.contentOrNull ?: a["original_name"]?.jsonPrimitive?.contentOrNull)?.ifBlank { null } ?: "Owner's manual") }
            picked = manuals.firstOrNull()?.id
        } catch (e: Exception) {
            // Not a problem: the phone reads manuals by itself.
            status = "Your computer isn't reachable right now, so manuals saved on it aren't listed. You can still read a PDF, a link or pasted text on this phone."
        }
        loaded = true
    }

    /** Find the specs in these pages (on the phone) and show the review. */
    suspend fun review(pages: List<String>, where: List<String>, titles: List<String?>? = null) {
        val specs = withContext(Dispatchers.Default) { com.ratchetwrench.app.domain.ManualSpecs.find(pages, titles) }
        val saved = repo.db.specs().observeFor(vehicleId).first().associateBy { it.key }
        proposals.clear()
        proposals.addAll(specs.map { s ->
            val cur = saved[s.key]?.takeIf { it.value.isNotBlank() }
            ManualProposal(s.key, s.label, cur?.value,
                s.options.map { o -> ManualOption(o.value, o.page, o.snippet, where.getOrNull(o.page - 1) ?: "page ${o.page}") },
                locked = cur != null && com.ratchetwrench.app.data.Repository.fromVin(cur.source))
        })
        val readable = pages.count { it.isNotBlank() }
        summary = "$readable of ${pages.size} page${if (pages.size == 1) "" else "s"} read"
        status = when {
            specs.isNotEmpty() -> null
            readable == 0 -> "No readable text was found (it may be a scan of paper pages). Copy the specifications and use “Paste text”."
            else -> "No specs were found. Look for the Specifications or Capacities pages and paste them, or enter the values by hand."
        }
    }

    /** A PDF's pages, read on the phone (Android 15+); otherwise by the computer if it can be reached. */
    suspend fun pdfPages(file: File, label: String): Pair<List<String>, List<String>> {
        val mb = file.length() / 1_000_000
        val pages = withContext(Dispatchers.IO) {
            com.ratchetwrench.app.data.PdfText.pages(file) { done, total ->
                // A big manual takes a while: say how far along it is (every 10 pages, so the screen isn't flooded).
                if (done % 10 == 0) scope.launch(Dispatchers.Main) { status = "Reading the manual ($mb MB): page ${done + 1} of $total…" }
            }
        }
        return pages to pages.indices.map { "page ${it + 1}" + if (label.isNotEmpty()) " of $label" else "" }
    }

    /** Keep a PDF with the vehicle's documents (uploaded to the computer at the next sync). */
    suspend fun keepPdf(file: File, caption: String) {
        val dest = withContext(Dispatchers.IO) {
            File(ctx.filesDir, "manuals").apply { mkdirs() }.let { dir -> File(dir, "manual-${System.currentTimeMillis()}.pdf").also { file.copyTo(it) } }
        }
        repo.addPhoto(vehicleId, null, "manual", dest.path, "application/pdf", caption)
    }

    fun run(work: suspend () -> Unit) {
        busy = true; status = "Reading the manual… a long one can take a minute."
        scope.launch {
            try { work() } catch (e: Exception) { status = "Couldn't read the manual: ${e.message}" } finally { busy = false }
        }
    }

    fun readText(texts: List<String>) = run {
        review(texts, texts.indices.map { if (texts.size == 1) "pasted text" else "pasted section ${it + 1}" })
    }

    fun readLinks(raw: String) = run {
        val links = com.ratchetwrench.app.data.ManualFetch.parseLinks(raw)
        val pages = mutableListOf<String>(); val where = mutableListOf<String>(); val titles = mutableListOf<String?>()
        // The engine size (when known) picks which engine's pages to read first in a big web manual.
        val prefer = repo.db.specs().find(vehicleId, "displacement_l")?.value?.trim()?.toDoubleOrNull()?.let { "%.1f".format(java.util.Locale.US, it) }
        for ((n, link) in links.withIndex()) {
            val got = try {
                withContext(Dispatchers.IO) {
                    com.ratchetwrench.app.data.ManualFetch.readLink(link, maxBytes, prefer, ctx.cacheDir) { bytes ->
                        scope.launch(Dispatchers.Main) { status = "Downloading the manual… ${bytes / 1_000_000} MB" }
                    }
                }
            }
                catch (e: com.ratchetwrench.app.data.LinkError) { throw com.ratchetwrench.app.data.LinkError("Link ${n + 1}: ${e.message}") }
            for (g in got) {
                val host = g.url.toHttpUrlOrNull()?.host ?: "link"
                if (g.kind == "pdf") {
                    // Streamed straight to a file when downloaded (no size limit worth the name); small in-memory PDFs are written out.
                    val f = withContext(Dispatchers.IO) { g.file ?: File(ctx.cacheDir, "manual-link.pdf").also { it.writeBytes(g.data) } }
                    val (p, w) = pdfPages(f, if (links.size > 1) "link ${n + 1}" else "")
                    pages += p; where += w; titles += p.map { null }
                    // The link goes in the caption, so it's kept if the PDF is deleted later.
                    keepPdf(f, com.ratchetwrench.app.domain.ManualFiles.caption(host, g.url))
                    f.delete()
                } else {
                    pages += g.text
                    titles += g.title.ifEmpty { null }
                    // A topic from the manual's contents is labelled with its title.
                    where += g.title.ifEmpty { if (links.size > 1) "link ${n + 1} ($host)" else host }
                }
            }
        }
        review(pages, where, titles)
    }

    fun readSaved(id: String) = run {
        // A manual saved on the computer: download it, then read it here.
        val f = withContext(Dispatchers.IO) { File(ctx.cacheDir, "manual-saved.pdf").also { it.writeBytes(Api(repo.store).bytes("/api/attachments/$id/file")) } }
        try { val (p, w) = pdfPages(f, ""); review(p, w) } finally { f.delete() }
    }

    fun readPdf(f: File) = run {
        try { val (p, w) = pdfPages(f, ""); keepPdf(f, "Owner's manual"); review(p, w) } finally { f.delete() }
    }

    // Text shared from a browser ("Share → Ratchet Wrench"): put it in the paste box and read it.
    LaunchedEffect(Unit) {
        com.ratchetwrench.app.SharedManualText.take()?.let { text ->
            how = "text"; pastes[0] = text
            readText(listOf(text))
        }
    }

    val pickPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val f = withContext(Dispatchers.IO) {
                runCatching {
                    File(ctx.cacheDir, "manual-upload.pdf").also { out -> ctx.contentResolver.openInputStream(uri)!!.use { i -> out.outputStream().use { i.copyTo(it) } } }
                }.getOrNull()
            }
            if (f == null) status = "Couldn't open that file." else readPdf(f)
        }
    }

    Scaffold(topBar = { TopBar("Fill from owner's manual", onBack = { nav.safeBack() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Finds the specs in your owner's manual — fluids, capacities, tires, bulbs, wipers and more. You pick and confirm each one.",
                color = LocalExtra.current.muted)
            if (proposals.isEmpty()) {
                vehicle?.let { v ->
                    val owners = v.owners_url.ifBlank { Catalog.links(ctx, v.make, v.kind).owners ?: "" }
                    SectionCard {
                        Text("1. Find your manual", fontWeight = FontWeight.SemiBold)
                        Text(if (owners.isNotBlank()) "${v.make}'s owner website has the manuals. Download the PDF, or copy the link to the manual (or its contents page)."
                             else "Search the web for the ${listOfNotNull(v.year?.toString(), v.make, v.model).joinToString(" ")} owner's manual on the manufacturer's website.",
                            color = LocalExtra.current.muted)
                        Text("Specs are usually in: " + MANUAL_SECTIONS.joinToString("; "), style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                        if (owners.isNotBlank()) SecondaryButton("Open ${v.make} owner website", "external", Modifier.fillMaxWidth()) { openLink(ctx, owners) }
                    }
                }
                SectionCard {
                    Text("2. Read it", fontWeight = FontWeight.SemiBold)
                    com.ratchetwrench.app.ui.Segmented(listOf("pdf" to "PDF", "links" to "Links", "text" to "Paste text"), how) { how = it }
                    when (how) {
                        "links" -> {
                            Field("Links (one per line)", links, { links = it })
                            Text("This phone downloads only these links (public https websites — never your home network). A link to a manual's contents page (like Ford's) also opens its specification pages. If the site needs you to sign in, download the PDF instead.",
                                style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                            PrimaryButton("Read manual", "book", Modifier.fillMaxWidth(), enabled = !busy && links.isNotBlank()) { readLinks(links) }
                        }
                        "text" -> {
                            pastes.forEachIndexed { i, t ->
                                Field(if (pastes.size == 1) "Manual text" else "Manual text — section ${i + 1}", t, { pastes[i] = it })
                            }
                            SecondaryButton("Add another section", "plus", Modifier.fillMaxWidth()) { pastes.add("") }
                            Text("Works with any manual, including web manuals that only open in a browser (Audi, VW, Mercedes, BMW…): select the text there and paste it, or use Share → Ratchet Wrench.",
                                style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                            PrimaryButton("Read text", "book", Modifier.fillMaxWidth(), enabled = !busy && pastes.any { it.isNotBlank() }) {
                                readText(pastes.filter { it.isNotBlank() })
                            }
                        }
                        else -> {
                            if (manuals.isNotEmpty()) {
                                Text("Saved on your computer", fontWeight = FontWeight.SemiBold)
                                manuals.forEach { m ->
                                    Row(Modifier.fillMaxWidth().clickable { picked = m.id }, verticalAlignment = Alignment.CenterVertically) {
                                        RadioButton(picked == m.id, { picked = m.id }); Text(m.title)
                                    }
                                }
                                PrimaryButton("Read manual", "book", Modifier.fillMaxWidth(), enabled = !busy && picked != null) { readSaved(picked!!) }
                            }
                            SecondaryButton("Choose a PDF…", "upload", Modifier.fillMaxWidth(), enabled = !busy) { pickPdf.launch(arrayOf("application/pdf")) }
                            Text(if (com.ratchetwrench.app.data.PdfText.supported) "Read on this phone and kept with the vehicle's documents."
                                 else "This phone's Android version can't read PDF text — use Links or Paste text, or read the PDF with your computer.",
                                style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                        }
                    }
                }
            }
            if (proposals.isEmpty() && keptManuals.isNotEmpty()) SectionCard {
                Text("Saved manuals", fontWeight = FontWeight.SemiBold)
                keptManuals.forEach { m ->
                    val link = com.ratchetwrench.app.domain.ManualFiles.link(m.caption)
                    val pdf = m.has_file || (m.localPath?.let { File(it).exists() } == true)
                    Text(com.ratchetwrench.app.domain.ManualFiles.title(m.caption))
                    Text(when {
                        pdf && link != null -> "PDF saved · from a link"
                        pdf -> "PDF saved"
                        else -> "Link only (the PDF was deleted)"
                    }, style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (pdf) SecondaryButton("Delete PDF", "trash", enabled = !busy) { confirmDelete = m }
                        if (link != null) SecondaryButton("Read link", "book", enabled = !busy) { how = "links"; links = link; readLinks(link) }
                    }
                }
                Text("Deleting a PDF frees space on this phone (and your computer). The specs you saved from it stay exactly as they are.",
                    style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
            }
            confirmDelete?.let { m ->
                val hasLink = com.ratchetwrench.app.domain.ManualFiles.link(m.caption) != null
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { confirmDelete = null },
                    title = { Text("Delete this PDF?") },
                    text = { Text("The PDF will be deleted from this phone" + (if (repo.store.mode == "server") " and your computer" else "") +
                        ". The specs you saved from it stay exactly as they are." +
                        (if (hasLink) " The link is kept, so you can read the manual again." else "")) },
                    confirmButton = { androidx.compose.material3.TextButton({
                        confirmDelete = null
                        scope.launch { status = repo.deleteManualPdf(m.id) ?: "PDF deleted. Your specs are unchanged." }
                    }) { Text("Delete PDF") } },
                    dismissButton = { androidx.compose.material3.TextButton({ confirmDelete = null }) { Text("Cancel") } },
                )
            }
            status?.let { Text(it, color = LocalExtra.current.muted) }
            if (proposals.isNotEmpty()) {
                Text("Review what was found" + (summary?.let { " ($it)" } ?: ""), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Each value shows the page and line it came from. Pick the right one and fix it if needed. Specs that already have a value are unticked.",
                    style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                proposals.forEach { p -> ProposalCard(p, Catalog.specLabel(ctx, p.key).takeIf { it != p.key } ?: p.label) }
                PrimaryButton("Save selected", "check", Modifier.fillMaxWidth(), enabled = !busy) {
                    val chosen = proposals.filter { it.keep && !it.locked && it.value.isNotBlank() }
                    if (chosen.isEmpty()) { status = "Nothing selected to save."; return@PrimaryButton }
                    scope.launch {
                        chosen.forEach { repo.saveSpec(vehicleId, it.key, it.value.trim(), "manual") }
                        nav.safeBack()
                    }
                }
                SecondaryButton("Cancel", modifier = Modifier.fillMaxWidth()) { nav.safeBack() }
            }
        }
    }
}

@Composable
private fun ProposalCard(p: ManualProposal, label: String) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(p.keep, { p.keep = it }, enabled = !p.locked)
            Column(Modifier.weight(1f)) {
                Text(label, fontWeight = FontWeight.SemiBold)
                if (p.locked) Text("From VIN: ${p.current} — the VIN wins over the manual, so this stays. (You can still change it yourself in Specs.)",
                    style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                else p.current?.takeIf { it.isNotBlank() }?.let { Text("Saved now: $it", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted) }
            }
        }
        p.options.forEachIndexed { i, o ->
            Row(Modifier.fillMaxWidth().clickable { p.chosen = i; p.value = o.value; p.keep = !p.locked }, verticalAlignment = Alignment.Top) {
                RadioButton(p.chosen == i, { p.chosen = i; p.value = o.value; p.keep = !p.locked })
                Column(Modifier.weight(1f).padding(top = 12.dp)) {
                    Text("${o.value} · ${o.where}", fontWeight = FontWeight.SemiBold)
                    Text(o.snippet, style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, color = LocalExtra.current.muted)
                }
            }
        }
        Field("Value to save", p.value, { p.value = it })
    }
}
