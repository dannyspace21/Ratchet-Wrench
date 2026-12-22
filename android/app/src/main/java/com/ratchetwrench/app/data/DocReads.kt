// DocReads.kt — reading an owner's manual, a maintenance schedule or a warranty booklet ON THE PHONE, in the
// background (issues #115, #116).
//
// A read runs in the app, not in the screen: leaving the screen doesn't stop it, and coming back shows where it is.
// It says what it is doing ("Downloading… 12.4 of 38.6 MB", "Reading page 212 of 612") and can be cancelled at
// any time; a cancelled or failed read keeps nothing.  Every failure becomes a message, never a crash.
package com.ratchetwrench.app.data

import android.content.Context
import android.net.Uri
import com.ratchetwrench.app.domain.GridPage
import com.ratchetwrench.app.domain.ManualFiles
import com.ratchetwrench.app.domain.PdfGrid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File

/** Where a document's text comes from. */
sealed class DocSource {
    /** A PDF picked on this phone. */
    class Picked(val uri: Uri) : DocSource()
    /** A PDF already in Documents. */
    class Saved(val attachment: Attachment) : DocSource()
    /** One or more links, as pasted. */
    class Links(val raw: String) : DocSource()
    /** Pasted text, one entry per pasted section. */
    class Text(val texts: List<String>) : DocSource()
}

/** What else the same document holds (D187): maintenance lines, warranty coverages, and warranties it only names ("see the
 *  Warranty Booklet").  Nothing of it is saved; the screen offers to check them.  The same as the server's also_found. */
class AlsoFound(val schedule: Int, val warranty: Int, val named: com.ratchetwrench.app.domain.WarrantyReader.Named)

/** What a read found, before the owner reviews it. */
sealed class DocResult {
    /** Set once the read is done. */
    var also: AlsoFound? = null

    /** pages/readable: counts; attachmentId: the PDF kept in Documents (null for links to web pages and pasted text). */
    class Manual(val specs: List<com.ratchetwrench.app.domain.ManualSpecResult>, val where: List<String>, val pages: Int, val readable: Int,
                 val attachmentId: String?) : DocResult()
    class Schedule(val doc: ScheduleDoc) : DocResult()
    class Warranty(val found: List<com.ratchetwrench.app.domain.FoundCoverage>, val pages: Int, val readable: Int, val attachmentId: String?) : DocResult()
}

object DocReads {
    /** What the read is doing; fraction null = no total known yet. */
    data class Progress(val text: String, val fraction: Float?)

    sealed class State {
        data object Idle : State()
        data class Running(val progress: Progress) : State()
        class Done(val result: DocResult) : State()
        data class Failed(val message: String) : State()
    }

    /** The caption a kept PDF gets: how Documents tells a warranty booklet or maintenance guide from the owner's manual. */
    val CAPTION = mapOf("manual" to "Owner's manual", "schedule" to "Service schedule", "warranty" to "Warranty booklet")

    /** What else was in the document just read, until it is checked or put away: saving the specs doesn't lose the maintenance
     *  schedule or the warranty found in the same book (D187). */
    class Offer(val from: String, val src: DocSource, val schedule: Int, val warranty: Int, val named: com.ratchetwrench.app.domain.WarrantyReader.Named)

    private val offers = HashMap<String, MutableStateFlow<Offer?>>()
    @Synchronized private fun offerFlow(vehicleId: String) = offers.getOrPut(vehicleId) { MutableStateFlow(null) }
    fun offer(vehicleId: String): StateFlow<Offer?> = offerFlow(vehicleId)
    fun putAway(vehicleId: String) { offerFlow(vehicleId).value = null }

    /** Read another part of the document the offer is about: that part is off the list, the rest stays. */
    fun follow(context: Context, repo: Repository, vehicleId: String, kind: String) {
        val f = offerFlow(vehicleId)
        val o = f.value ?: return
        f.value = Offer(o.from, o.src, if (kind == "schedule") 0 else o.schedule, if (kind == "warranty") 0 else o.warranty, o.named)
        start(context, repo, vehicleId, kind, o.src, following = true)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val states = HashMap<String, MutableStateFlow<State>>()
    private val jobs = HashMap<String, Job>()

    fun key(vehicleId: String, kind: String) = "$vehicleId/$kind"

    @Synchronized private fun flow(key: String) = states.getOrPut(key) { MutableStateFlow(State.Idle) }
    fun state(key: String): StateFlow<State> = flow(key)

    /** Stop a read: nothing it found is kept. */
    @Synchronized fun cancel(key: String) { jobs.remove(key)?.cancel(); flow(key).value = State.Idle }

    /** The owner is done with the result (saved or dismissed). */
    fun clear(key: String) { if (flow(key).value !is State.Running) flow(key).value = State.Idle }

    /** Read [src] for [kind] ("manual" | "schedule" | "warranty") of a vehicle, in the background. */
    @Synchronized fun start(context: Context, repo: Repository, vehicleId: String, kind: String, src: DocSource, following: Boolean = false) {
        val key = key(vehicleId, kind)
        jobs.remove(key)?.cancel()
        val f = flow(key)
        f.value = State.Running(Progress("Starting…", null))
        val ctx = context.applicationContext
        jobs[key] = scope.launch {
            try {
                val result = read(ctx, repo, vehicleId, kind, src) { f.value = State.Running(it) }
                if (!following) result.also?.let { a ->
                    val pdf = when (result) {
                        is DocResult.Manual -> result.attachmentId
                        is DocResult.Warranty -> result.attachmentId
                        is DocResult.Schedule -> result.doc.attachment_id
                    }?.let { repo.db.attachments().get(it) }
                    offerFlow(vehicleId).value = Offer(kind, if (pdf != null) DocSource.Saved(pdf) else src, a.schedule, a.warranty, a.named)
                }
                f.value = State.Done(result)
            } catch (e: CancellationException) {
                f.value = State.Idle
                throw e
            } catch (e: Throwable) {
                // Anything that goes wrong is said on the screen; it never closes the app.
                f.value = State.Failed(message(e))
            } finally {
                val me = currentCoroutineContext()[Job]
                synchronized(this@DocReads) { if (jobs[key] === me) jobs.remove(key) }
            }
        }
    }

    private fun message(e: Throwable): String = when (e) {
        is OutOfMemoryError -> "The document is too big for this phone to read. Read it on your computer, or paste the pages you need."
        is LinkError -> e.message ?: "The link couldn't be read."
        is java.io.IOException -> e.message?.takeIf { it.isNotBlank() } ?: "The document couldn't be read."
        else -> e.message?.takeIf { it.isNotBlank() }?.let { "The document couldn't be read ($it)." } ?: "The document couldn't be read."
    }

    private fun mb(n: Long) = "%.1f".format(java.util.Locale.US, n / 1_000_000.0)

    /** The text gathered from a source, and the PDF it came from (to keep in Documents). */
    private class Got(val pages: List<String>, val where: List<String>, val titles: List<String?>, val pdf: File?, val caption: String,
                      val url: String, val savedId: String?, val grids: Map<Int, GridPage> = emptyMap())

    private suspend fun read(ctx: Context, repo: Repository, vehicleId: String, kind: String, src: DocSource, report: (Progress) -> Unit): DocResult {
        val got = load(ctx, repo, vehicleId, kind, src, report)
        try {
            report(Progress("Finding what's in it…", null))
            currentCoroutineContext().ensureActive()
            val readable = got.pages.count { it.isNotBlank() }
            val result = when (kind) {
                "manual" -> {
                    val v = repo.db.vehicles().get(vehicleId)
                    // The vehicle in words, so a book for several models offers this one's values first (same as the server's manual_result).
                    val litres = repo.db.specs().find(vehicleId, "displacement_l")?.value?.trim()?.takeIf { Regex("""\d{1,2}(\.\d+)?""").matches(it) }
                        ?.let { "%.1fL".format(java.util.Locale.US, it.toDouble()) }
                    val words = listOfNotNull(v?.year?.toString(), v?.make, v?.model, v?.trim, repo.db.specs().find(vehicleId, "engine")?.value, litres)
                        .filter { it.isNotBlank() }.joinToString(" ")
                    val specs = com.ratchetwrench.app.domain.ManualSpecs.find(got.pages, got.titles, v?.kind ?: "car", words)
                    if (readable == 0) throw java.io.IOException("No readable text was found (it may be a scan of paper pages). Copy the specifications and use “Paste text”.")
                    val id = keep(ctx, repo, vehicleId, got) ?: got.savedId
                    DocResult.Manual(specs, got.where, got.pages.size, readable, id)
                }
                "warranty" -> {
                    val found = com.ratchetwrench.app.domain.WarrantyReader.find(got.pages)
                    val id = if (found.isEmpty()) got.savedId else keep(ctx, repo, vehicleId, got) ?: got.savedId
                    DocResult.Warranty(found, got.pages.size, readable, id)
                }
                else -> {
                    val doc = repo.readScheduleDocument(vehicleId, ScheduleIntake.Source(got.pages, got.pdf, got.url, got.caption, attachmentId = got.savedId, grids = got.grids))
                    DocResult.Schedule(doc)
                }
            }
            result.also = alsoFound(repo.db.vehicles().get(vehicleId)?.kind ?: "car", got, kind)
            return result
        } finally {
            got.pdf?.delete()
        }
    }

    private fun alsoFound(vehicleKind: String, got: Got, kind: String): AlsoFound {
        val lines = if (kind == "schedule") 0 else com.ratchetwrench.app.domain.ScheduleReader.readDocument(got.pages, null, got.grids, vehicleKind)
            .let { r -> if (r.state == "included" || r.state == "partial") r.items.count { it.rule.t != "note" } else 0 }
        val none = com.ratchetwrench.app.domain.WarrantyReader.Named(emptyList(), "")
        return if (kind == "warranty") AlsoFound(lines, 0, none)
        else AlsoFound(lines, com.ratchetwrench.app.domain.WarrantyReader.find(got.pages).size, com.ratchetwrench.app.domain.WarrantyReader.namedOnly(got.pages))
    }

    /** Keep the PDF in Documents, with its pages' text and its contents for the viewer.  Returns its id. */
    private suspend fun keep(ctx: Context, repo: Repository, vehicleId: String, got: Got): String? {
        val pdf = got.pdf ?: return null
        val id = repo.keepDocument(vehicleId, pdf, got.caption, got.pages.size)
        withContext(Dispatchers.IO) {
            DocCache.savePages(ctx, id, got.pages)
            DocCache.saveContents(ctx, id, PdfOutline.read(pdf))
        }
        return id
    }

    private suspend fun load(ctx: Context, repo: Repository, vehicleId: String, kind: String, src: DocSource, report: (Progress) -> Unit): Got {
        val job = currentCoroutineContext()[Job]
        val caption = CAPTION.getValue(kind)
        val grids = HashMap<Int, GridPage>()
        /** [before]: how many pages came before this PDF's (several links). */
        fun pdfPages(file: File, label: String, before: Int = 0): Pair<List<String>, List<String>> {
            val pages = PdfText.pages(file) { done, total ->
                job?.ensureActive()
                report(Progress("Reading page ${done + 1} of $total", (done + 1f) / total))
            }
            // The pages that look like a maintenance table are read again with where everything sits on them (D187).
            val tables = PdfGrid.gridPages(pages)
            if (tables.isNotEmpty()) report(Progress("Reading the maintenance tables…", null))
            for ((k, g) in PdfGridReader.read(ctx, file, tables) { job?.ensureActive() }) grids[before + k] = g
            return pages to pages.indices.map { "page ${it + 1}" + if (label.isNotEmpty()) " of $label" else "" }
        }
        return withContext(Dispatchers.IO) {
            when (src) {
                is DocSource.Text -> {
                    val t = src.texts.filter { it.isNotBlank() }
                    Got(t, t.indices.map { if (t.size == 1) "pasted text" else "pasted section ${it + 1}" }, t.map { null }, null, caption, "", null)
                }
                is DocSource.Picked -> {
                    report(Progress("Opening the PDF…", null))
                    val f = File.createTempFile("doc-", ".pdf", ctx.cacheDir)
                    try {
                        (ctx.contentResolver.openInputStream(src.uri) ?: throw java.io.IOException("Couldn't open that file.")).use { i ->
                            f.outputStream().use { o -> val b = ByteArray(256 * 1024); while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); job?.ensureActive() } }
                        }
                        val head = f.inputStream().use { i -> ByteArray(5).also { i.read(it) } }
                        if (String(head, Charsets.ISO_8859_1) != "%PDF-") throw java.io.IOException("That file isn't a PDF.")
                        val (p, w) = pdfPages(f, "")
                        Got(p, w, p.map { null }, f, caption, "", null, grids)
                    } catch (e: Throwable) { f.delete(); throw e }
                }
                is DocSource.Saved -> {
                    val f = DocCache.get(ctx, repo.store, src.attachment) { done, total ->
                        job?.ensureActive()
                        report(Progress(if (total > 0) "Downloading… ${mb(done)} of ${mb(total)} MB" else "Downloading… ${mb(done)} MB",
                            if (total > 0) done.toFloat() / total else null))
                    }
                    val (p, w) = pdfPages(f, "")
                    DocCache.savePages(ctx, src.attachment.id, p)
                    Got(p, w, p.map { null }, null, caption, "", src.attachment.id, grids)
                }
                is DocSource.Links -> {
                    val links = ManualFetch.parseLinks(src.raw)
                    if (links.isEmpty()) throw LinkError("Paste a public https link.")
                    val pages = mutableListOf<String>(); val where = mutableListOf<String>(); val titles = mutableListOf<String?>()
                    var pdf: File? = null; var cap = caption; var url = ""
                    // The engine size (when known) picks which engine's pages to read first in a big web manual.
                    val prefer = repo.db.specs().find(vehicleId, "displacement_l")?.value?.trim()?.toDoubleOrNull()?.let { "%.1f".format(java.util.Locale.US, it) }
                    try {
                        for ((n, link) in links.withIndex()) {
                            ManualFetch.lastSize.set(0L)
                            val got = try {
                                ManualFetch.readLink(link, ScheduleIntake.MAX_LINK_BYTES, prefer, ctx.cacheDir) { bytes ->
                                    job?.ensureActive()
                                    val total = ManualFetch.lastSize.get()
                                    report(Progress(if (total > 0) "Downloading… ${mb(bytes)} of ${mb(total)} MB" else "Downloading… ${mb(bytes)} MB",
                                        if (total > 0) bytes.toFloat() / total else null))
                                }
                            } catch (e: LinkError) { throw LinkError(if (links.size > 1) "Link ${n + 1}: ${e.message}" else e.message ?: "") }
                            for (g in got) {
                                if (url.isEmpty()) url = g.url
                                val host = g.url.toHttpUrlOrNull()?.host ?: "link"
                                if (g.kind == "pdf") {
                                    val f = g.file ?: File.createTempFile("doc-", ".pdf", ctx.cacheDir).also { it.writeBytes(g.data) }
                                    val (p, w) = pdfPages(f, if (links.size > 1) "link ${n + 1}" else "", pages.size)
                                    pages += p; where += w; titles += p.map { null }
                                    // The first PDF is kept in Documents, its link in the caption (so it can be read again).
                                    if (pdf == null) { pdf = f; cap = ManualFiles.caption(host, g.url, caption) } else f.delete()
                                } else {
                                    pages += g.text; titles += g.title.ifEmpty { null }
                                    where += g.title.ifEmpty { if (links.size > 1) "link ${n + 1} ($host)" else host }
                                }
                            }
                        }
                    } catch (e: Throwable) { pdf?.delete(); throw e }
                    // The caption starts with what the file was added as, so Documents never takes a warranty booklet or schedule for the manual.
                    Got(pages, where, titles, pdf, cap, url, null, grids)
                }
            }
        }
    }
}
