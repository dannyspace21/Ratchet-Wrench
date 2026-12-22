// PdfGrid.kt — a PDF page as words, drawn symbols and ruled lines with where they sit (D187).
//
// A motorcycle's maintenance schedule is a grid: a dot, a tick, a letter or a small drawing under each mileage.  Its text
// alone loses which column a mark is in, so the pages that look like one are read again with positions
// (data/PdfGridReader.kt), and domain/BikeSchedule.kt reads the table.  The same rules as server/app/pdf_worker.py
// (looks_like_grid, grid_pages, words_from_glyphs): change both.
package com.ratchetwrench.app.domain

/** A word: left, right, baseline (from the top of the page), size, text.  A drawn symbol's text is [PdfGrid.SHAPE] + a code. */
class GridWord(val x0: Double, val x1: Double, val y: Double, val size: Double, val text: String) {
    val cx: Double get() = (x0 + x1) / 2
    /** The middle of the word's height. */
    val mid: Double get() = y - 0.3 * size
}

/** A ruled line, or one side of a drawn box. */
class GridRule(val x0: Double, val y0: Double, val x1: Double, val y1: Double) {
    val flat: Boolean get() = y1 - y0 <= 0.7
    val upright: Boolean get() = x1 - x0 <= 0.7
}

/** A page in points from its top-left corner as it is shown. */
class GridPage(val w: Double, val h: Double, val words: List<GridWord>, val rules: List<GridRule>)

object PdfGrid {
    const val SHAPE = "\u0002"
    /** Points: a drawing bigger than this isn't a symbol in a table. */
    const val SYMBOL_MAX = 24.0

    private val UNIT = uRegex("\\b(?:km|mi|miles?)\\b\\s*\\)?\\s*[x×]\\s*1[.,]?000|[x×]\\s*1[.,]?000\\s*\\(?\\s*(?:km|mi|miles?)\\b", true)
    private val ROW = uRegex("\\b(?:km|mi|miles)\\b[ :]*(?:\\d[\\d.,]*\\s+){2,}\\d", true)
    private val MARK = uRegex("[•●■◆○◯✓✔√☑×✕✗\uE000-\uF8FF]")
    private val COL = uRegex("\\b\\d{1,3}(?:[ .,]?\\d{3})\\s*(?:km|mi|miles)\\b", true)
    private val BARE = uRegex("(?<![\\d.,])\\d{1,3}(?:[.,]?\\d{3})?(?![\\d.,]*\\d)")
    private val WORDS = uRegex("\\b(?:inspect|replace|lubricate|adjust|check|change|renew|maintenance)\\b", true)
    private val DIST_WORD = uRegex("\\b(?:km|mi|miles)\\b", true)
    private val NOT_DIGIT = uRegex("\\D")

    /** Could this page hold a table with a column per mileage?  (Generous: the reader decides.) */
    fun looksLikeGrid(text: String): Boolean {
        if (UNIT.containsMatchIn(text) || ROW.containsMatchIn(text)) return true
        // The text can come column by column: "miles km 600 1000 4000 6000..." with the jobs under it.
        if (WORDS.containsMatchIn(text) && DIST_WORD.containsMatchIn(text) &&
            BARE.findAll(text).map { NOT_DIGIT.replace(it.value, "").toLong() }.filter { it >= 500 && it % 50 == 0L }.toSet().size >= 5) return true
        val distances = COL.findAll(text).map { NOT_DIGIT.replace(it.value, "") }.toSet().size
        return distances >= 5 || (distances >= 2 && MARK.findAll(text).count() >= 6)
    }

    /** The pages to look at closely: the likely ones, and the page on each side (a table runs on without its heading). */
    fun gridPages(texts: List<String>): List<Int> =
        texts.indices.filter { looksLikeGrid(texts[it]) }.flatMap { listOf(it - 1, it, it + 1) }.filter { it in texts.indices }.toSortedSet().toList()

    private class Open(val x0: Double, var x1: Double, val y: Double, val size: Double, val text: StringBuilder, var last: String, var lastX: Double)

    /** Letters (as [GridWord]s) put together as words, top to bottom. */
    fun words(glyphs: List<GridWord>): List<GridWord> {
        val lines = mutableListOf<MutableList<GridWord>>()
        for (g in glyphs.sortedWith(compareBy({ it.y }, { it.x0 }))) {
            val first = lines.lastOrNull()?.first()
            if (first == null || g.y - first.y > maxOf(1.0, 0.3 * minOf(g.size, first.size))) lines.add(mutableListOf(g)) else lines.last().add(g)
        }
        val out = mutableListOf<Open>()
        for (line in lines) {
            var cur: Open? = null
            var spaced = false
            for (g in line.sortedBy { it.x0 }) {
                if (g.text.isBlank()) { spaced = true; continue }
                val c = cur
                val alone = g.text.startsWith(SHAPE) || (c != null && c.text.startsWith(SHAPE))
                if (c != null && g.text == c.last && kotlin.math.abs(g.x0 - c.lastX) < 0.15 * g.size) continue     // bold printed as the same letter twice
                val gap = if (c != null) g.x0 - c.x1 else 0.0
                if (c == null || alone || gap > (if (spaced) 0.1 else 0.2) * g.size) {
                    cur = Open(g.x0, g.x1, g.y, g.size, StringBuilder(g.text), g.text, g.x0).also { out.add(it) }
                } else {
                    c.x1 = maxOf(c.x1, g.x1); c.text.append(g.text); c.last = g.text; c.lastX = g.x0
                }
                spaced = false
            }
        }
        return out.map { GridWord(round1(it.x0), round1(it.x1), round1(it.y), round1(it.size), it.text.toString().take(300)) }
    }

    fun round1(x: Double): Double = Math.round(x * 10) / 10.0
}
