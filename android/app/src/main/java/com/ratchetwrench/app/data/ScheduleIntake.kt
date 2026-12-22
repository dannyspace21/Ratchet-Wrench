// ScheduleIntake.kt — gets the text of a maintenance document on this phone, from a PDF,
// a saved manual, a link or pasted text.  The text then goes to ScheduleReader (domain)
// and Repository.readScheduleDocument, which need no computer.
package com.ratchetwrench.app.data

import com.ratchetwrench.app.domain.ManualFiles
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object ScheduleIntake {
    /** What a read needs: the page text, the PDF it came from (kept with the vehicle), the link, and the PDF's caption. */
    class Source(val pages: List<String>, val pdf: File? = null, val url: String = "", val caption: String = "Service schedule",
                 /** The PDF in Documents it was read from (when it was already there). */
                 val attachmentId: String? = null,
                 /** The layout of the pages that hold a table, by page index (data/PdfGridReader.kt, D187). */
                 val grids: Map<Int, com.ratchetwrench.app.domain.GridPage> = emptyMap())

    /** The manual size limit for links (same as the Specs reader). */
    const val MAX_LINK_BYTES = 40 * 1024 * 1024

    /** A PDF on this phone (Android 15+ reads its text here; older phones get a LinkError saying what to do instead). */
    suspend fun fromPdf(file: File, onPage: ((done: Int, total: Int) -> Unit)? = null): Source {
        val pages = pdfPages(file, onPage)
        return Source(pages, pdf = file)
    }

    /** One or more links (as pasted): web pages are read here; a PDF link is read here too, when this phone can read PDFs. */
    suspend fun fromLinks(raw: String, cacheDir: File, prefer: String? = null, onProgress: ((Long) -> Unit)? = null): Source {
        val links = ManualFetch.parseLinks(raw)
        if (links.isEmpty()) throw LinkError("Paste a public https link to the document.")
        val pages = mutableListOf<String>()
        var pdf: File? = null
        var caption = "Service schedule"
        var url = ""
        for ((n, link) in links.withIndex()) {
            val got = try {
                withContext(Dispatchers.IO) { ManualFetch.readLink(link, MAX_LINK_BYTES, prefer, cacheDir, onProgress) }
            } catch (e: LinkError) {
                throw LinkError("Link ${n + 1}: ${e.message}")
            }
            for (g in got) {
                if (url.isEmpty()) url = g.url
                if (g.kind == "pdf") {
                    val f = withContext(Dispatchers.IO) { g.file ?: File(cacheDir, "schedule-link.pdf").also { it.writeBytes(g.data) } }
                    pages += pdfPages(f)
                    // Keep the first PDF with the vehicle's documents, captioned with its link.
                    if (pdf == null) {
                        pdf = f
                        caption = ManualFiles.caption(g.url.toHttpUrlOrNull()?.host ?: "link", g.url, "Service schedule")
                    }
                } else {
                    pages += g.text
                }
            }
        }
        return Source(pages, pdf = pdf, url = url, caption = caption)
    }

    /** A saved manual whose file is on this phone (or was downloaded from the computer to a temp file for this read). */
    suspend fun fromSaved(file: File, caption: String): Source {
        val pages = pdfPages(file)
        return Source(pages, pdf = null, caption = caption)
    }

    /** A PDF's pages, read in the background; stops between pages when the read is cancelled (the screen was left). */
    private suspend fun pdfPages(file: File, onPage: ((done: Int, total: Int) -> Unit)? = null): List<String> =
        withContext(Dispatchers.IO) {
            val job = coroutineContext[kotlinx.coroutines.Job]
            PdfText.pages(file) { done, total -> job?.ensureActive(); onPage?.invoke(done, total) }
        }

    /** The most text the paste box takes (a whole manual pasted at once made the box too slow to use). */
    const val MAX_PASTE = 200_000

    /** Text pasted into the box. */
    fun fromText(text: String): Source = Source(listOf(text.trim()))
}
