// PdfLayout.kt — a PDF page as pieces of text with where they sit (D150).
//
// The phone's PDF reader (data/PdfLayoutReader.kt, PdfBox) gives every letter with its position.  This groups them
// into the same kind of pieces the computer's reader (server/app/pdf_worker.py, "layout" mode) gives: one piece per
// run of text on a line, a new piece where a gap wider than a letter starts another column.  Positions are in points from the
// page's bottom-left corner (x right, y up), as on the computer, so the Carfax reader works the same on both.
package com.ratchetwrench.app.domain

/** One letter (or a few) as the PDF reader gives it: x, the baseline y (from the bottom), width and font size. */
data class Glyph(val x: Double, val y: Double, val w: Double, val size: Double, val text: String)

/** One piece of text: [x], [y] (baseline, from the bottom of the page) and its text. */
data class LayoutItem(val x: Double, val y: Double, val text: String)

/** A page: its width, its pieces, and its plain text (lines top to bottom). */
data class LayoutPage(val w: Double, val items: List<LayoutItem>, val text: String)

object PdfLayout {
    /** Ligature letters some PDFs use; written out as plain letters. */
    private val LIG = mapOf("ﬀ" to "ff", "ﬁ" to "fi", "ﬂ" to "fl", "ﬃ" to "ffi", "ﬄ" to "ffl", "ﬅ" to "st", "ﬆ" to "st")

    /** Group a page's letters into pieces of text and lines. */
    fun page(width: Double, glyphs: List<Glyph>): LayoutPage {
        val gs = glyphs.filter { it.text.isNotEmpty() && it.size > 0 }
        // Lines: letters whose baselines are within a third of the font size, top to bottom.
        val lines = mutableListOf<MutableList<Glyph>>()
        for (g in gs.sortedWith(compareBy({ -it.y }, { it.x }))) {
            val line = lines.lastOrNull()
            if (line != null && kotlin.math.abs(line.first().y - g.y) <= maxOf(1.0, line.first().size / 3)) line.add(g)
            else lines.add(mutableListOf(g))
        }
        val items = mutableListOf<LayoutItem>()
        val textLines = mutableListOf<String>()
        for (line in lines) {
            line.sortBy { it.x }
            // How wide a letter is on this line (the font size the PDF states can be scaled, so it can't be used):
            // a gap wider than about one letter is a new column; a smaller one between words is a space.
            val widths = line.filter { it.text.isNotBlank() }.map { it.w / it.text.length }.filter { it > 0 }.sorted()
            val letter = if (widths.isEmpty()) 5.0 else widths[widths.size / 2]
            val pieces = mutableListOf<Pair<Glyph, StringBuilder>>()
            var end = 0.0
            for (g in line) {
                val cur = pieces.lastOrNull()
                val gap = g.x - end
                if (cur == null || gap > letter * 1.05) {           // a new column
                    pieces.add(g to StringBuilder(g.text)); end = g.x + g.w; continue
                }
                if (gap > letter * 0.3 && !cur.second.endsWith(" ") && g.text != " ") cur.second.append(' ')
                cur.second.append(g.text)
                end = maxOf(end, g.x + g.w)
            }
            val parts = pieces.map { (g, sb) -> LayoutItem(round1(g.x), round1(g.y), clean(sb.toString())) }.filter { it.text.isNotEmpty() }
            items += parts
            if (parts.isNotEmpty()) textLines += parts.joinToString(" ") { it.text }
        }
        return LayoutPage(round1(width), items, textLines.joinToString("\n"))
    }

    private fun clean(s: String): String {
        var t = s
        for ((a, b) in LIG) t = t.replace(a, b)
        return t.replace(Regex("[\\u00A0\\s]+"), " ").trim()
    }

    private fun round1(v: Double) = Math.round(v * 10) / 10.0
}
