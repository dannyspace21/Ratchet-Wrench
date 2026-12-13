// PdfLayoutReader.kt — a PDF's text WITH where it sits on each page, read on the phone (D150).
//
// Carfax reports have columns, so their text alone isn't enough: the Carfax reader needs each piece's position, as
// the computer's reader gives it.  Android's own PDF reader can't (it returns a page's text without positions, and
// only from Android 15), so this uses PdfBox (the Android port of Apache PDFBox): every letter with its position,
// on every Android version the app supports, with no computer.  domain/PdfLayout.kt groups the letters into pieces.
package com.ratchetwrench.app.data

import android.content.Context
import com.ratchetwrench.app.domain.Glyph
import com.ratchetwrench.app.domain.LayoutPage
import com.ratchetwrench.app.domain.PdfLayout
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

object PdfLayoutReader {
    private class Collect(val height: Double) : PDFTextStripper() {
        val glyphs = mutableListOf<Glyph>()
        override fun processTextPosition(t: TextPosition) {
            glyphs += Glyph(t.xDirAdj.toDouble(), height - t.yDirAdj.toDouble(), t.widthDirAdj.toDouble(), t.fontSizeInPt.toDouble(), t.unicode ?: "")
        }
    }

    /** Every page of [file], in the background; cancelling the caller stops it between pages.  [onPage]: (done, total). */
    suspend fun read(context: Context, file: File, onPage: (Int, Int) -> Unit = { _, _ -> }): List<LayoutPage> = withContext(Dispatchers.Default) {
        PDFBoxResourceLoader.init(context.applicationContext)
        val doc = try { PDDocument.load(file) } catch (e: InvalidPasswordException) {
            throw LinkError("This PDF is password-protected. Open it, save a copy without the password, and choose that.")
        } catch (e: java.io.IOException) {
            throw LinkError("This file couldn't be opened as a PDF.")
        }
        doc.use {
            val total = doc.numberOfPages
            (1..total).map { n ->
                ensureActive()
                onPage(n - 1, total)
                val page = doc.getPage(n - 1)
                val c = Collect(page.mediaBox.height.toDouble())
                c.startPage = n; c.endPage = n
                c.getText(doc)
                PdfLayout.page(page.mediaBox.width.toDouble(), c.glyphs)
            }
        }
    }
}
