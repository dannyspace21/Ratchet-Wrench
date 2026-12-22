// PdfGridReader.kt — where every word, drawn symbol and ruled line sits on a PDF page, read on the phone (D187).
//
// A motorcycle's maintenance schedule is a grid of dots, ticks, letters or small drawings; Android's own PDF text says
// what is on the page but not where.  This reads the likely pages (domain/PdfGrid.kt gridPages) with PdfBox, as
// server/app/pdf_worker.py (page_grid) does on the computer, and domain/BikeSchedule.kt reads the table.
// It only adds to a read: a page or a file it can't read is left out, never an error.
package com.ratchetwrench.app.data

import android.content.Context
import android.graphics.Path
import android.graphics.PointF
import com.ratchetwrench.app.domain.GridPage
import com.ratchetwrench.app.domain.GridRule
import com.ratchetwrench.app.domain.GridWord
import com.ratchetwrench.app.domain.PdfGrid
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.contentstream.PDFGraphicsStreamEngine
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDTransparencyGroup
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImage
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.util.Matrix
import com.tom_roush.pdfbox.util.Vector
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

object PdfGridReader {
    private const val MAX_GLYPHS = 30_000
    private const val MAX_RULES = 6_000
    /** How much of the file PdfBox may hold in memory; the rest goes to a temporary file. */
    private const val MEMORY = 24L * 1024 * 1024

    /** The layout of these pages (by index).  [check] runs before each page and may throw to stop (Cancel). */
    fun read(context: Context, file: File, pages: List<Int>, check: () -> Unit = {}): Map<Int, GridPage> {
        if (pages.isEmpty()) return emptyMap()
        val out = LinkedHashMap<Int, GridPage>()
        val doc = try {
            PDFBoxResourceLoader.init(context.applicationContext)
            PDDocument.load(file, MemoryUsageSetting.setupMixed(MEMORY).setTempDir(context.cacheDir))
        } catch (e: java.io.IOException) { return emptyMap() } catch (e: RuntimeException) { return emptyMap() } catch (e: LinkageError) { return emptyMap() } catch (e: OutOfMemoryError) { return emptyMap() }
        doc.use {
            for (i in pages) {
                check()
                if (i !in 0 until doc.numberOfPages) continue
                try {
                    out[i] = Walk(doc.getPage(i)).run()
                } catch (e: java.io.IOException) { continue } catch (e: RuntimeException) { continue } catch (e: LinkageError) { continue } catch (e: OutOfMemoryError) { return out }
            }
        }
        return out
    }

    /** Walks one page's drawing commands and keeps its letters, symbols and ruled lines. */
    private class Walk(private val shown: PDPage) : PDFGraphicsStreamEngine(shown) {
        private class Seg(val op: Char, val pts: List<PointF>)
        private val glyphs = ArrayList<GridWord>()
        private val rules = ArrayList<GridRule>()
        private val path = ArrayList<Seg>()
        private var at = PointF(0f, 0f)
        private val box = shown.mediaBox
        private val turn = ((shown.rotation % 360) + 360) % 360

        fun run(): GridPage {
            processPage(shown)
            val w = box.width.toDouble(); val h = box.height.toDouble()
            return if (turn == 90 || turn == 270) GridPage(h, w, PdfGrid.words(glyphs), rules) else GridPage(w, h, PdfGrid.words(glyphs), rules)
        }

        /** From the PDF's own coordinates to the page as shown, y downwards. */
        private fun view(x0: Double, y0: Double): Pair<Double, Double> {
            val x = x0 - box.lowerLeftX; val y = y0 - box.lowerLeftY
            return when (turn) {
                90 -> y to x
                180 -> box.width - x to y
                270 -> box.height - y to box.width - x
                else -> x to box.height - y
            }
        }
        private fun view(p: PointF) = view(p.x.toDouble(), p.y.toDouble())
        private fun view(m: Matrix, x: Float, y: Float) = view(m.transformPoint(x, y))

        override fun showGlyph(trm: Matrix, font: PDFont, code: Int, displacement: Vector) {
            if (glyphs.size >= MAX_GLYPHS) return
            // A letter with no known character still has a place; it reads as an unknown mark.
            val text = font.toUnicode(code) ?: ('\uE000' + (code and 0xFF)).toString()
            val (ax, ay) = view(trm, 0f, 0f)
            val (bx, by) = view(trm, displacement.x, 0f)
            val (ux, uy) = view(trm, 0f, 1f)
            val high = hypot(ux - ax, uy - ay)
            if (bx >= ax && abs(by - ay) <= 0.05 * high + 0.01 && high > 0.5) glyphs += GridWord(ax, bx, ay, high, text)      // upright text only
        }

        // ---- drawn paths: straight lines are the table's rules, a small drawing is a symbol
        private fun seg(op: Char, vararg p: PointF) { path += Seg(op, p.toList()); if (p.isNotEmpty()) at = p.last() }
        override fun appendRectangle(p0: PointF, p1: PointF, p2: PointF, p3: PointF) { seg('m', p0); seg('l', p1); seg('l', p2); seg('l', p3); seg('h') }
        override fun moveTo(x: Float, y: Float) = seg('m', PointF(x, y))
        override fun lineTo(x: Float, y: Float) = seg('l', PointF(x, y))
        override fun curveTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) = seg('c', PointF(x1, y1), PointF(x2, y2), PointF(x3, y3))
        override fun getCurrentPoint(): PointF = at
        override fun closePath() = seg('h')
        override fun endPath() = path.clear()
        override fun clip(windingRule: Path.FillType) {}
        override fun strokePath() = paint()
        override fun fillPath(windingRule: Path.FillType) = paint()
        override fun fillAndStrokePath(windingRule: Path.FillType) = paint()
        override fun shadingFill(shadingName: COSName) {}

        private fun paint() {
            val lines = ArrayList<Pair<Pair<Double, Double>, Pair<Double, Double>>>()
            val pts = ArrayList<Pair<Double, Double>>()
            var last: Pair<Double, Double>? = null
            var start: Pair<Double, Double>? = null
            for (s in path) {
                val p = s.pts.map { view(it) }
                pts += p
                when (s.op) {
                    'm' -> { last = p[0]; start = p[0] }
                    'l' -> { last?.let { lines += it to p[0] }; last = p[0] }
                    'h' -> { val a = last; val b = start; if (a != null && b != null) lines += a to b; last = start }
                    else -> last = p.last()
                }
            }
            val ops = path.map { it.op }.joinToString("")
            path.clear()
            if (pts.isEmpty()) return
            val x0 = pts.minOf { it.first }; val x1 = pts.maxOf { it.first }
            val y0 = pts.minOf { it.second }; val y1 = pts.maxOf { it.second }
            val slanted = lines.any { (a, b) -> abs(a.first - b.first) > 0.7 && abs(a.second - b.second) > 0.7 }
            if (('c' in ops || slanted) && x1 - x0 in 1.5..PdfGrid.SYMBOL_MAX && y1 - y0 in 1.5..PdfGrid.SYMBOL_MAX) {
                val shape = pts.joinToString("") { (x, y) -> "${(8 * (x - x0) / (x1 - x0)).roundToInt()}${(8 * (y - y0) / (y1 - y0)).roundToInt()}" }
                symbol(x0, y0, x1, y1, code((ops + shape).toByteArray()))
                return
            }
            for ((a, b) in lines) {
                if (rules.size >= MAX_RULES) return
                val dx = abs(a.first - b.first); val dy = abs(a.second - b.second)
                if ((dy <= 0.7 && dx > 0.7) || (dx <= 0.7 && dy > 0.7)) rules += GridRule(PdfGrid.round1(minOf(a.first, b.first)),
                    PdfGrid.round1(minOf(a.second, b.second)), PdfGrid.round1(maxOf(a.first, b.first)), PdfGrid.round1(maxOf(a.second, b.second)))
            }
        }

        private fun code(b: ByteArray): String = java.security.MessageDigest.getInstance("SHA-256").digest(b).take(4).joinToString("") { "%02x".format(it) }

        private fun symbol(x0: Double, y0: Double, x1: Double, y1: Double, code: String) {
            if (glyphs.size < MAX_GLYPHS) glyphs += GridWord(x0, x1, y1 - 0.15 * (y1 - y0), y1 - y0, PdfGrid.SHAPE + code)
        }

        /** A box drawn with [m]: a small one is a symbol.  Returns whether it was. */
        private fun small(m: Matrix, l: Float, b: Float, r: Float, t: Float, bytes: () -> ByteArray): Boolean {
            val c = listOf(view(m, l, b), view(m, l, t), view(m, r, b), view(m, r, t))
            val x0 = c.minOf { it.first }; val x1 = c.maxOf { it.first }; val y0 = c.minOf { it.second }; val y1 = c.maxOf { it.second }
            if (x1 - x0 > PdfGrid.SYMBOL_MAX || y1 - y0 > PdfGrid.SYMBOL_MAX) return false
            symbol(x0, y0, x1, y1, code(bytes()))
            return true
        }

        override fun drawImage(pdImage: PDImage) {
            if (pdImage is PDImageXObject) small(graphicsState.currentTransformationMatrix, 0f, 0f, 1f, 1f) {
                pdImage.cosObject.createRawInputStream().use { it.readBytes() }
            }
        }
        override fun showForm(form: PDFormXObject) { if (!smallForm(form)) super.showForm(form) }
        override fun showTransparencyGroup(form: PDTransparencyGroup) { if (!smallForm(form)) super.showTransparencyGroup(form) }
        private fun smallForm(form: PDFormXObject): Boolean {
            val b = form.bBox ?: return false
            return small(form.matrix.multiply(graphicsState.currentTransformationMatrix), b.lowerLeftX, b.lowerLeftY, b.upperRightX, b.upperRightY) {
                form.contents.use { it.readBytes() }
            }
        }
    }
}
