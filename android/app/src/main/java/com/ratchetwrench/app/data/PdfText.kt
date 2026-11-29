// PdfText.kt — the text of a PDF, read ON THE PHONE with Android's own PDF
// reader (Android 15+ can return a page's text; no extra library).  Used by
// the owner's-manual reader so a PDF manual works without the computer.
package com.ratchetwrench.app.data

import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.File

object PdfText {
    const val MAX_PAGES = 1500

    /** Android 15 (API 35) and later can read a PDF's text. */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= 35

    /** One string per page (empty for pages with no text layer, e.g. scans). */
    fun pages(file: File, onPage: ((done: Int, total: Int) -> Unit)? = null): List<String> {
        if (!supported) throw LinkError("This phone's Android version can't read PDF text. Use “Paste text” or links, or read it with your computer.")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { pdf ->
                if (pdf.pageCount > MAX_PAGES) throw LinkError("That PDF has more than $MAX_PAGES pages.")
                (0 until pdf.pageCount).map { i ->
                    onPage?.invoke(i, pdf.pageCount)
                    pdf.openPage(i).use { page -> if (Build.VERSION.SDK_INT >= 35) page.textContents.joinToString("\n") { it.text } else "" }
                }
            }
        }
    }
}
