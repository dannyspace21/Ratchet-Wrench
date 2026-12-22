// BikeSchedule.kt — read a motorcycle's maintenance table (D187).
//
// A motorcycle owner's manual prints its schedule as a grid: one column per mileage, one row per job, and a dot, a tick,
// a letter (I, R, T…) or a small drawing where the job is due.  This reads the page's layout (PdfGrid.kt): where each word,
// symbol and ruled line sits.  The heading rows give each column its mileage and months; the ruled lines give the rows and
// cells; the book's own legend says what a mark means; a row can also say it in words ("Replace every 4 years").  Nothing
// is guessed: a letter the book doesn't explain is marked not sure, for the owner to check.
//
// The same reader as server/app/bike_schedule.py, function by function: change both, then rebuild
// catalog/bike_schedule_reads.json (tools/make_bike_schedule_tests.py); BikeScheduleTest checks both give the same lines.
package com.ratchetwrench.app.domain

import com.ratchetwrench.app.domain.PdfGrid.SHAPE
import com.ratchetwrench.app.domain.ScheduleReader.Rule
import kotlin.math.abs
import kotlin.math.roundToLong

object BikeSchedule {
    /** One line read: its name, the verb, when it is due, and whether the book itself says all of it. */
    class Job(var name: String, val verb: String, val rule: Rule, val notes: String, val quote: String, val sure: Boolean, val job: String, var page: Int = 0)

    /** A column headed in words: "once" (first service), "every", "at". */
    private data class Says(val kind: String, val d: Long?, val u: String?, val m: Int?)
    private class Col(val x: Double, var km: Double? = null, var mi: Double? = null, var mo: Double? = null, val says: Says? = null) {
        fun at(unit: String): Double = (if (unit == "mi") mi else km) ?: 0.0
        fun set(unit: String, v: Double) { when (unit) { "mi" -> mi = v; "km" -> km = v; else -> mo = v } }
        fun moved(by: Double) = Col(x + by, km, mi, mo, says)
    }
    private class Heading(val top: Double, var bottom: Double, val units: MutableList<String>, val gap: Double, val cols: List<Col>, val steps: Boolean = false)

    private fun rx(p: String, ignoreCase: Boolean = false) = uRegex(p, ignoreCase)
    private val NUM = rx("^\\(?(\\d{1,3}(?:[.,]\\d{1,3})*|\\d+)\\)?$")
    private val UNIT = rx("^\\(?(km|kms|kilometers|kilometres|mi|mls|mile|miles|months?)\\)?$", true)
    private val THOUSAND = rx("^[x×]?1[.,]?000$", true)
    private val DASH = rx("^[-–—―]+$")
    private const val TICKS = "•●■◆○◯✓✔√☑×✕✗"
    private const val VERBS = "inspect|check|replace|change|renew|clean|lubricate|adjust|tighten|drain|flush|repack|" +
        "perform|test|synchronise|synchronize|grease|service|rotate|torque|retorque"
    private val VERB = rx("\\b($VERBS)(?:ing|ed|d)?\\b", true)
    private val VERB_FIRST = rx("^\\b($VERBS)(?:ing|ed|d)?\\b", true)
    /** Letters most makers use, for a book whose legend isn't found (those lines are not sure). */
    private val LETTERS = mapOf("I" to "Inspect", "R" to "Replace", "C" to "Clean", "L" to "Lubricate", "A" to "Adjust", "T" to "Tighten")
    private val REPLACES = setOf("replace", "change", "renew")
    /** The app's service each job counts as, for a motorcycle (checked in order); true = only when it is replaced. */
    private val TYPES = listOf(
        Triple("valve clearance", "valve_adjustment", false), Triple("engine oil filter|oil filter", "oil_filter", true),
        Triple("fork.*\\boil\\b|front fork", "fork_oil", true), Triple("final (?:drive|gear).*\\boil\\b", "final_drive_oil", true),
        Triple("primary.*(?:oil|fluid|lubricant)", "primary_oil", true), Triple("transmission (?:oil|fluid)", "transmission_fluid", true),
        Triple("engine oil", "oil_change", true), Triple("air (?:filter|cleaner)", "air_filter", true), Triple("fuel filter", "fuel_filter", true),
        Triple("spark plug", "spark_plugs", true), Triple("timing belt", "timing_belt", true), Triple("drive belt", "drive_belt", true),
        Triple("coolant|cooling system", "coolant", true), Triple("brake fluid|(?:clutch and|and) brake.*fluid", "brake_fluid", true),
        Triple("clutch fluid", "clutch_fluid", true), Triple("brake (?:hose|line)", "brake_lines", true), Triple("brake pads?", "brake_pads", true),
        Triple("drive chain|\\bchain\\b", "chain_replacement", true),
    ).map { (p, k, n) -> Triple(rx(p), k, n) }

    // ------------------------------------------------------------ small helpers
    private val PAREN = charArrayOf('(', ')')
    private val GROUPED = rx("\\d{1,3}(?:[.,]\\d{3})+")
    private val DOT_COMMA = rx("[.,]")
    private val NOT_DIGIT = rx("\\D")
    private val SPACES = rx("\\s+")

    /** "1,000" and "10.000" are thousands; "12.8" and "0.6" are decimals. */
    private fun value(s0: String): Double {
        val s = s0.trim(*PAREN)
        return if (GROUPED.matches(s)) DOT_COMMA.replace(s, "").toDouble() else s.replace(",", ".").toDoubleOrNull() ?: NOT_DIGIT.replace(s, "").toDouble()
    }

    private fun unitOf(s0: String): String {
        val s = s0.trim(*PAREN).lowercase()
        return if (s.startsWith("month")) "mo" else if (s.startsWith("k")) "km" else "mi"
    }

    /** Words on the same line, top to bottom. */
    private fun lines(words: List<GridWord>): List<List<GridWord>> {
        val out = mutableListOf<MutableList<GridWord>>()
        for (w in words.sortedWith(compareBy({ it.y }, { it.x0 }))) {
            if (out.isNotEmpty() && w.y - out.last()[0].y <= 0.35 * maxOf(w.size, 1.0)) out.last().add(w) else out.add(mutableListOf(w))
        }
        return out.map { l -> l.sortedBy { it.x0 } }
    }

    private fun GridWord.shape() = text.startsWith(SHAPE)

    /** Words in reading order as one string, without drawn symbols. */
    private fun text(words: List<GridWord>): String =
        SPACES.replace(lines(words.filter { !it.shape() }).joinToString(" ") { l -> l.joinToString(" ") { it.text } }, " ").trim()

    private fun isTick(t: String) = t.length == 1 && (t[0] in TICKS || t[0] in '\uE000'..'\uF8FF')

    // ------------------------------------------------------------ 1. the heading: which column is which mileage
    private class Row(val unit: String, val y: Double, val size: Double, val cells: List<Pair<Double, Double>>)

    private fun startsWithTimes(t: String) = t.trim(*PAREN).firstOrNull()?.let { it in "xX×" } == true

    /** Every line that gives numbers for a unit. */
    private fun headingRows(words: List<GridWord>): List<Row> {
        val rows = mutableListOf<Row>()
        for (line in lines(words)) {
            // "10000 km   20000 km   30000 km", or the same in brackets on the line below
            class Pair4(val x: Double, val v: Double, val u: String, val w: GridWord)
            val pairs = line.zipWithNext().mapNotNull { (a, b) ->
                if (NUM.containsMatchIn(a.text) && UNIT.containsMatchIn(b.text) && b.x0 - a.x1 < a.size && unitOf(b.text) != "mo") Pair4((a.x0 + b.x1) / 2, value(a.text), unitOf(b.text), a) else null
            }
            if (pairs.size >= 3 && pairs.map { it.u }.toSet().size == 1) {
                rows += Row(pairs[0].u, pairs[0].w.y, pairs[0].w.size, pairs.map { it.x to it.v })
                continue
            }
            // "Odometer reading (miles)" over a line of bare mileages
            val bare = line.filter { NUM.containsMatchIn(it.text) }
            if (bare.size >= 3 && line.none { UNIT.containsMatchIn(it.text) }) {
                val values = bare.map { value(it.text) }
                val over = words.filter { UNIT.containsMatchIn(it.text) && line[0].y - it.y > 0 && line[0].y - it.y < 4 * line[0].size && unitOf(it.text) != "mo" }
                if (over.isNotEmpty() && values[0] >= 300 && values == values.toSortedSet().toList() && values.all { it % 50 == 0.0 }) {
                    rows += Row(unitOf(over.maxByOrNull { it.y }!!.text), bare[0].y, bare[0].size, bare.map { it.cx }.zip(values))
                    continue
                }
            }
            // "km x1000  1 12 24", "× 1,000 mi  0.6 4 8", "months  2 12 24"
            for ((k, w) in line.withIndex()) {
                if (!UNIT.containsMatchIn(w.text)) continue
                var times = 1
                var at = k + 1
                if (at < line.size && line[at].text.lowercase() in setOf("x", "×")) at++
                if (at < line.size && THOUSAND.containsMatchIn(line[at].text.trim(*PAREN)) && (at > k + 1 || startsWithTimes(line[at].text))) {
                    times = 1000; at++
                } else if (k > 0 && THOUSAND.containsMatchIn(line[k - 1].text.trim(*PAREN)) &&
                    (startsWithTimes(line[k - 1].text) || (k > 1 && line[k - 2].text.trim(*PAREN).lowercase() in setOf("x", "×")))) {
                    times = 1000; at = k + 1
                } else at = k + 1
                val cells = mutableListOf<Pair<Double, Double>>()
                while (at < line.size && NUM.containsMatchIn(line[at].text)) { cells += line[at].cx to value(line[at].text) * times; at++ }
                val values = cells.map { it.second }
                if (cells.isNotEmpty() && values == values.toSortedSet().toList()) rows += Row(unitOf(w.text), w.y, w.size, cells)
                break
            }
        }
        return rows
    }

    private val EVERY_WORD = rx("every|each", true)

    /** The tables' headings on a page. */
    private fun headings(page: GridPage): List<Heading> {
        val out = mutableListOf<Heading>()
        for (r in headingRows(page.words)) {
            val h = out.lastOrNull()
            if (h != null && r.y - h.bottom <= 4 * r.size && r.unit !in h.units && r.cells.size == h.cols.size &&
                h.cols.zip(r.cells).all { (c, v) -> abs(c.x - v.first) < maxOf(8.0, h.gap / 2) }) {
                h.cols.zip(r.cells).forEach { (c, v) -> c.set(r.unit, v.second) }
                h.bottom = r.y
                h.units += r.unit
                continue
            }
            val gaps = r.cells.map { it.first }.zipWithNext { a, b -> b - a }.sorted()
            out += Heading(r.y - r.size, r.y, mutableListOf(r.unit), if (gaps.isNotEmpty()) gaps[gaps.size / 2] else 30.0,
                r.cells.map { (x, v) -> Col(x).also { it.set(r.unit, v) } })
        }
        // A real heading has a distance row, and either several columns or several rows that line up.  "Every" over a
        // column makes it an interval, not a mileage: wordedHeading reads those.
        fun worded(h: Heading): Boolean {
            val a = h.cols.first().x - h.gap / 2; val b = h.cols.last().x + h.gap / 2
            return page.words.any { EVERY_WORD.matches(it.text) && it.cx > a && it.cx < b && it.y > h.top - 25 && it.y <= h.bottom + 1 }
        }
        return out.filter { h -> ("km" in h.units || "mi" in h.units) && (h.cols.size >= 3 || h.units.size >= 2) && !worded(h) }
    }

    // Headings in words: "Every 5,000 mi", "First service 600 mi", "Annually", "2 years".
    private val FIRST = rx("\\b(?:first|initial|after|run-?in|break-?in|running-?in)\\b|\\b1st\\b", true)
    private val YEARLY = rx("\\b(?:annual|annually|yearly|every year|each year|once a year)\\b", true)
    private val EVERY = rx("\\bevery\\b", true)
    private val EVERY_EACH = rx("\\bevery\\b|\\beach\\b", true)
    private val WORDNUM = mapOf("one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "ten" to 10, "twelve" to 12, "twenty-four" to 24)
    private val TIME = rx("\\b(\\d{1,3}|" + WORDNUM.keys.joinToString("|") + ")\\s*(years?|months?)\\b", true)
    private val DIST = rx("\\b(\\d{1,3}(?:[., ]\\d{3})+|\\d+)\\s*(km|mi|miles)\\b", true)

    private fun months(text: String): Int? {
        val m = TIME.find(text) ?: return null
        val n = WORDNUM[m.groupValues[1].lowercase()] ?: m.groupValues[1].toInt()
        return if (m.groupValues[2].lowercase().startsWith("year")) n * 12 else n
    }

    /** The first distance in each unit. */
    private fun distances(text: String): Map<String, Long> {
        val found = LinkedHashMap<String, Long>()
        for (d in DIST.findAll(text)) { val u = unitOf(d.groupValues[2]); if (u !in found) found[u] = NOT_DIGIT.replace(d.groupValues[1], "").take(15).toLong() }
        return found
    }

    /** What a column headed by these words means. */
    private fun phrase(text: String): Says? {
        val found = distances(text)
        val u = if ("mi" in found) "mi" else if ("km" in found) "km" else null
        val d = u?.let { found.getValue(it) }?.takeIf { it >= 100 }
        val mo = if (YEARLY.containsMatchIn(text)) 12 else months(text)?.takeIf { it != 0 }
        if (d == null && mo == null) return null
        val kind = if (FIRST.containsMatchIn(text)) "once" else if (EVERY_EACH.containsMatchIn(text) || d == null) "every" else "at"
        return Says(kind, d, if (d != null) u else null, mo)
    }

    private fun linesByMiddle(words: List<GridWord>): List<List<GridWord>> {
        val out = mutableListOf<MutableList<GridWord>>()
        for (w in words.sortedWith(compareBy({ it.mid }, { it.x0 }))) {
            if (out.isNotEmpty() && w.mid - out.last()[0].mid <= 0.4 * maxOf(w.size, 1.0)) out.last().add(w) else out.add(mutableListOf(w))
        }
        return out
    }

    /** Lines that hold dots, ticks or symbols after some words (a bullet before the words is not a mark). */
    private fun markRows(page: GridPage): List<List<GridWord>> = linesByMiddle(page.words).mapNotNull { line ->
        val first = line.filter { it.text.length > 2 && !it.shape() }.minOfOrNull { it.x0 } ?: return@mapNotNull null
        line.filter { w -> (w.shape() || isTick(w.text) || w.text in LETTERS || w.text == "X") && w.x0 > first + 20 }.ifEmpty { null }
    }

    /** The x of each column of marks. */
    private fun clusters(rows: List<List<GridWord>>): List<Double> {
        val groups = mutableListOf<MutableList<Double>>()
        for (x in rows.flatten().map { it.cx }.sorted()) if (groups.isNotEmpty() && x - groups.last().last() <= 5) groups.last().add(x) else groups.add(mutableListOf(x))
        return groups.map { it.sum() / it.size }
    }

    /** The ruled line just above the first row, or the row's own top. */
    private fun lineOver(page: GridPage, x: Double, top: Double): Double =
        page.rules.filter { it.flat && it.x0 <= x && x <= it.x1 && it.y0 > top - 30 && it.y0 <= top + 3 }.maxOfOrNull { it.y0 } ?: top

    /** A table whose columns are headed by words, one phrase per column: in its own cell, or stacked in steps above the columns. */
    private fun wordedHeading(page: GridPage): Heading? {
        val rows = markRows(page)
        if (rows.size < 3) return null
        val xs = clusters(rows)
        if (xs.isEmpty() || xs.size > 12) return null
        val top = rows.minOf { it[0].mid - it[0].size }
        val gaps = xs.zipWithNext { a, b -> b - a }.sorted()
        val gap = if (gaps.isNotEmpty()) gaps[gaps.size / 2] else 60.0
        val above = page.words.filter { it.mid > top - 130 && it.mid < top + 1 }
        var cells: List<Says?> = xs.map { x ->
            val near = page.rules.filter { it.upright && it.y1 > top - 25 && it.y0 < top + 25 }
            val a = near.filter { it.x0 > x - 1.5 * gap - 5 && it.x0 < x }.maxOfOrNull { it.x0 } ?: (x - gap / 2)
            val b = near.filter { it.x0 > x && it.x0 < x + 1.5 * gap + 5 }.minOfOrNull { it.x0 } ?: (x + gap / 2)
            phrase(text(above.filter { it.cx >= a - 1 && it.cx <= b + 1 }))
        }
        var stepped = false
        val told = cells.filterNotNull()
        if (told.size < maxOf(1, xs.size - 1) || (xs.size > 1 && told.toSet().size < told.size)) {
            val steps = lines(above).mapNotNull { l -> phrase(l.joinToString(" ") { it.text }) }
            if (steps.size != xs.size || xs.size < 2) return null
            cells = steps.reversed()
            stepped = true
        }
        return Heading(top - 1, lineOver(page, xs[0], top), mutableListOf(), gap, xs.zip(cells).filter { it.second != null }.map { (x, c) -> Col(x, says = c) }, stepped)
    }

    /** The table of the page before, running on without its heading. */
    private fun carriedOn(page: GridPage, h: Heading): Heading? {
        val rows = markRows(page)
        if (rows.size < 3) return null
        val xs = clusters(rows)
        for (shift in listOf(0.0, xs.last() - h.cols.last().x, xs.first() - h.cols.first().x)) {
            val cols = h.cols.map { it.moved(shift) }
            if (xs.all { x -> cols.minOf { abs(it.x - x) } < minOf(6.0, h.gap / 3) }) {
                val top = rows.minOf { it[0].mid - it[0].size }
                return Heading(top - 1, lineOver(page, xs[0], top), h.units, h.gap, cols, h.steps)
            }
        }
        return null
    }

    // ------------------------------------------------------------ 2. rows and cells
    private fun merge(ys: List<Double>, near: Double = 2.5): List<Double> {
        val out = mutableListOf<Double>()
        for (y in ys.sorted()) if (out.isEmpty() || y - out.last() > near) out += y
        return out
    }

    /** The table's rows (top, bottom), from the lines ruled across the mileage columns; with none, one per printed line. */
    private fun bands(page: GridPage, h: Heading, right: Double, end: Double): List<Pair<Double, Double>> {
        val x = h.cols[0].x
        val ys = merge(page.rules.filter { it.flat && it.x0 <= x && x <= it.x1 && it.y0 > h.bottom - 1 && it.y0 < end }.map { it.y0 })
        if (ys.size >= 3) return ys.zipWithNext()
        return lines(page.words.filter { it.mid > h.bottom + 1 && it.mid < end && it.x0 < right }).map { (it[0].y - it[0].size) to (it[0].y + 0.2 * it[0].size) }
    }

    /** The cells left of the mileage columns that a row belongs to (a cell can cover several rows). */
    private fun labelCells(page: GridPage, band: Pair<Double, Double>, left: Double, top: Double, start: Double): List<String> {
        val mid = (band.first + band.second) / 2
        val xs = merge(page.rules.filter { it.upright && it.y0 - 1 <= mid && mid <= it.y1 + 1 && it.x0 >= start - 3 && it.x0 < left - 3 }.map { it.x0 })
        val edges = listOf(start - 3) + xs.filter { it > start + 2 } + left
        return edges.zipWithNext().map { (a, b) ->
            val cx = (a + b) / 2
            val ys = page.rules.filter { it.flat && it.x0 - 1 <= cx && cx <= it.x1 + 1 }.map { it.y0 }
            val y0 = if (ys.isEmpty()) band.first else (ys.filter { it <= band.first + 2.5 } + top).max()
            val y1 = if (ys.isEmpty()) band.second else (ys.filter { it >= band.second - 2.5 } + page.h).min()
            text(page.words.filter { it.cx >= a - 1 && it.cx < b && it.mid >= y0 - 0.5 && it.mid < y1 + 0.5 })
        }.filter { it.isNotEmpty() }
    }

    // ------------------------------------------------------------ 3. what the marks and footnotes mean
    private fun verb(s: String): String? = VERB.find(s)?.groupValues?.get(1)?.lowercase()?.replaceFirstChar { it.uppercase() }

    private val LEGEND = rx("(?:^|[\\s;,(])([A-Z])\\s*[=:–-]\\s*([A-Za-z]+)")

    /** "R= Replace", or a drawn symbol followed by ": Replace". */
    private fun legend(pages: List<GridPage>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (p in pages) {
            for (line in lines(p.words)) for (m in LEGEND.findAll(line.joinToString(" ") { it.text })) {
                val v = verb(m.groupValues[2])
                if (v != null && m.groupValues[1] !in out) out[m.groupValues[1]] = v
            }
            for (w in p.words) {
                if (!(w.shape() || isTick(w.text)) || w.text in out) continue
                // The words right after the symbol, on its line, up to the next symbol or a wide gap.
                val after = p.words.filter { it.x0 >= w.x1 - 0.5 && abs(it.mid - w.mid) < 0.5 * w.size }.sortedBy { it.x0 }
                if (after.isEmpty() || after[0].text.first() !in ":=" || after[0].x0 - w.x1 > w.size) continue
                val first = after[0].text.trimStart(':', '=').ifEmpty { after.getOrNull(1)?.text ?: "" }
                if (VERB_FIRST.containsMatchIn(first)) out[w.text] = verb(first) ?: ""
            }
        }
        return out
    }

    private val FOOT = rx("^(\\*\\s?\\d|\\(\\d\\))\\s*:?\\s+([A-Z0-9].*)$")
    private val FOOT_NEXT = rx("^(?:\\*|\\()\\s?\\d")

    /** "*2 : Service more frequently when…", "(1) Operation to be carried out only…". */
    private fun footnotes(pages: List<GridPage>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (p in pages) {
            val ls = lines(p.words)
            for ((k, line) in ls.withIndex()) {
                val m = FOOT.find(line.filter { !it.shape() }.joinToString(" ") { it.text }) ?: continue
                var body = m.groupValues[2]
                for (more in ls.drop(k + 1).take(2)) {
                    val t = more.joinToString(" ") { it.text }
                    if (body.endsWith(".") || more[0].y - line[0].y > 3.5 * line[0].size || FOOT_NEXT.containsMatchIn(t)) break
                    body += " $t"
                }
                val key = m.groupValues[1].replace(" ", "")
                if (key !in out) out[key] = body.trim()
            }
        }
        return out
    }

    // ------------------------------------------------------------ 4. rules and names
    private val YEAR_NEXT = rx("^\\s*year\\b", true)

    /** "Every 40000 km (24000 mi)", "Replace every 4 years or 48000 km (29000 miles)". */
    private fun wordsRule(text: String): Rule? {
        val m = EVERY.find(text) ?: return null
        val part = text.substring(m.range.last + 1).take(80)
        val found = distances(part)
        val u = if ("mi" in found) "mi" else if ("km" in found) "km" else null
        val rule = Rule("every")
        if (u != null && found.getValue(u) > 0) { rule.d = found.getValue(u); rule.u = u }
        rule.m = months(part)?.takeIf { it != 0 } ?: if (YEAR_NEXT.containsMatchIn(part)) 12 else null
        return if (rule.d != null || rule.m != null) rule else null
    }

    /** Due at these columns.  yearly: also due every so many months ("ANNUAL CHECK", "Regular replace 1 year"). */
    private fun marksRule(cols: List<Col>, h: Heading, months: Boolean, yearly: Int?): Rule? {
        if (cols[0].says != null) return wordedRule(cols.map { it.says!! }, yearly)
        val unit = if ("mi" in h.units) "mi" else "km"
        val ds = cols.map { it.at(unit).roundToLong() }.toMutableList()
        var ms = if (months && "mo" in h.units) cols.map { (it.mo ?: 0.0).toInt() } else emptyList()
        val first = h.cols[0]
        val runningIn = h.cols.size > 1 && first.at(unit) * 3 <= h.cols[1].at(unit)
        if (ds.size == 1 && runningIn && cols[0] === first) return null      // only at the first service: nothing repeats
        val step = ds[0]
        if (ds.withIndex().all { (n, d) -> d == step * (n + 1) } && (ms.isEmpty() || ms.withIndex().all { (n, m) -> m == ms[0] * (n + 1) })) {
            return Rule("every").apply { d = step; u = unit; m = yearly ?: ms.firstOrNull() }
        }
        if (ds.size == 2 && runningIn && cols[0] === first && 2 * ds[1] > h.cols.last().at(unit)) {
            // The first service, then one more: the next is past the table's end.  Without it the gap between the two
            // (600 to 16,000) would look like the interval.
            ds += 2 * ds[1]
            if (ms.size == 2) ms = ms + 2 * ms[1]
        }
        // The time it repeats at, for counting from when it was last done.
        val gaps = ms.zipWithNext { a, b -> b - a }
        return Rule("points").apply { dl = ds; ml = ms; u = unit; em = yearly ?: gaps.maxWithOrNull(compareBy({ g -> gaps.count { it == g } }, { it })) }
    }

    /** Columns headed "First 600 mi", "Every 6,000 mi", "Every year": the shortest distance and time that repeat. */
    private fun wordedRule(says: List<Says>, yearly: Int?): Rule? {
        var again = says.filter { it.kind == "every" }
        val at = says.filter { it.kind == "at" && it.d != null }
        if (at.isNotEmpty() && again.isEmpty()) again = listOf(at.minByOrNull { it.d!! }!!)
        val ds = again.filter { it.d != null }
        val ms = again.mapNotNull { it.m } + listOfNotNull(yearly)
        if (ds.isEmpty() && ms.isEmpty()) return null
        return Rule("every").apply {
            ds.minWithOrNull(compareBy({ it.d!! }, { it.u!! }))?.let { d = it.d; u = it.u }
            m = ms.minOrNull()
        }
    }

    private val PAGE_REF = rx("\\(\\s*[\uE000-\uF8FF]?\\s*\\d+\\s*-\\s*\\d+\\s*\\)")
    private val ODD = rx("[\uE000-\uF8FF\u0080-\u009F]")
    private val STAR = rx("\\s*\\*\\s?\\d?(?=\\s|$)|^\\*\\s*")
    private val NOTE_REF = rx("\\s*\\(\\d\\)")
    private fun tidy(s: String): String =
        SPACES.replace(NOTE_REF.replace(STAR.replace(ODD.replace(PAGE_REF.replace(s, ""), " "), " "), ""), " ").trim(' ', '.', ':')

    private val PLAIN_WORD = rx("[A-Z][a-z]+(?:[-/,][A-Za-z]+)*[,]?|[A-Z][a-z]*,|A")

    /** "Fuel Line" -> "fuel line"; names in capitals ("PAIR", "EXUP") and brackets stay. */
    private fun lower(item: String): String {
        var depth = 0
        return item.split(" ").joinToString(" ") { w ->
            (if (depth == 0 && PLAIN_WORD.matches(w)) w.lowercase() else w).also { depth += w.count { it == '(' } - w.count { it == ')' } }
        }
    }

    private fun jobName(verb: String, item: String): String {
        val low = item.lowercase()
        if (low == "cooling system" && verb.lowercase() in REPLACES) return "$verb coolant"
        if (low.take(7) == verb.lowercase().take(7)) return item          // "Lubrication", with "Lubricate every 1000 km" beside it
        return "$verb ${lower(item)}"
    }

    fun typeKey(name: String, verb: String): String? {
        val low = name.lowercase()
        if ("lubricate" in low && "chain" in low && low.split(" ").last() == "chain") return "chain_lube"
        for ((p, key, onlyNew) in TYPES) if (p.containsMatchIn(low)) return if (verb.lowercase() in REPLACES || !onlyNew) key else null
        return null
    }

    private fun n(x: Long) = "%,d".format(java.util.Locale.US, x)

    private fun say(s: Says): String = (when (s.kind) { "once" -> "first at "; "every" -> "every "; else -> "" }) +
        listOfNotNull(s.d?.let { "${n(it)} ${s.u}" }, s.m?.let { "$it months" }).joinToString(" or ")

    private fun show(h: Heading, cols: List<Col>): String {
        if (cols[0].says != null) return cols.joinToString(", ") { say(it.says!!) }
        val unit = if ("mi" in h.units) "mi" else "km"
        return cols.joinToString(", ") { n(it.at(unit).roundToLong()) } + " $unit"
    }

    private val BULLET = rx("[\u0080-\u009F•\uF06C\uF0B7]")
    private val ANNUAL = rx("annual|yearly", true)
    private val REGULAR = rx("regular", true)
    private val LETTER_MARK = rx("[A-Z](?:[/,&+][A-Z])*")
    private val LETTER_SPLIT = rx("[/,&+]")
    private val ROW_NUMBER = rx("\\*|\\d{1,3}\\.?")
    private val REF = rx("\\*\\s?\\d|\\(\\d\\)")
    private val ITEM_JOB = rx("^(.*\\w\\)?)\\s*(?:\\s[-–—]|:)\\s+(\\S.*)$")
    private val HAS_WORD = rx("[A-Za-z]{3}")
    private val BY_DISTANCE = rx("\\bonly at the specified distance", true)
    private val OWN = rx("^General\\b|^Road test\\b")
    private val ONLY = rx("\\bonly\\b", true)
    private val BRACKETS = rx("\\([^)]*\\)")

    /** The jobs of one table. */
    private fun readTable(page: GridPage, h: Heading, end: Double, legend: Map<String, String>, notes: Map<String, String>): List<Job> {
        val cols = h.cols; val gap = h.gap
        val left = page.rules.filter { it.upright && it.y1 >= h.bottom - 2 && it.y0 < h.bottom + 40 && it.x0 > cols[0].x - gap * 1.2 && it.x0 < cols[0].x - 3 }
            .maxOfOrNull { it.x0 } ?: (cols[0].x - gap / 2)
        val last = cols.last().x
        // Columns after the mileages: a yearly check, a regular replacement; a page number is left out.
        var yearlyX: Double? = null
        var regularX: Double? = null
        for (w in page.words) if (w.y >= h.top - 3 * w.size && w.y <= h.bottom + 2 * w.size && w.cx > last + gap * 0.4) {
            if (ANNUAL.matches(w.text)) yearlyX = w.cx else if (REGULAR.matches(w.text)) regularX = w.cx
        }
        val right = (listOf(last + gap / 2) + listOfNotNull(yearlyX, regularX).map { it + gap / 2 }).max()
        // The table's left edge: along its ruled lines, which can be drawn cell by cell.
        val across = page.rules.filter { it.flat && it.y0 > h.bottom - 60 && it.y0 < end }.sortedWith(compareBy({ -it.x1 }, { it.x0 }))
        val begins = HashMap<Int, Int>()
        for (y in merge(across.map { it.y0 })) {
            var a = left
            for (r in across) if (abs(r.y0 - y) <= 2.5 && r.x0 < a && r.x1 >= a - 3) a = r.x0
            if (a < left - 20) begins[a.toInt()] = (begins[a.toInt()] ?: 0) + 1
        }
        var start = begins.entries.maxWithOrNull(compareBy({ it.value }, { -it.key }))?.key?.toDouble() ?: left
        if (start > left - 20) start = page.words.filter { it.y > h.bottom && it.y < end }.minOfOrNull { it.x0 } ?: 0.0
        val drawn = legend.keys.any { it.startsWith(SHAPE) }
        val out = mutableListOf<Job>()
        for (band in bands(page, h, right, end)) {
            val inside = page.words.filter { it.mid >= band.first - 0.5 && it.mid < band.second + 0.5 && it.cx >= left - 1 && it.cx <= right }
            if (inside.isEmpty()) continue
            val marks = LinkedHashMap<String, MutableList<Col>>()
            val plain = mutableListOf<GridWord>(); val regular = mutableListOf<GridWord>()
            var yearly = false
            for (w in inside) {
                var t = w.text
                val x = w.cx
                if (regularX != null && abs(x - regularX) < gap * 0.7 && x > last + gap / 2) { regular += w; continue }
                val isMark = w.shape() || isTick(t) || LETTER_MARK.matches(t)
                if (DASH.containsMatchIn(t)) continue
                if (yearlyX != null && abs(x - yearlyX) < gap * 0.7 && x > last + gap / 2) { if (isMark) yearly = true else plain += w; continue }
                if (!isMark) { plain += w; continue }
                if (t !in legend && (isTick(t) || t == "X" || (w.shape() && !drawn))) t = "•"     // any dot, tick or cross the book doesn't explain: due here
                val col = cols.minByOrNull { abs(it.x - x) }!!
                for (one in if (t.startsWith(SHAPE)) listOf(t) else t.split(LETTER_SPLIT)) marks.getOrPut(one) { mutableListOf() }.let { if (col !in it) it += col }
            }
            val says = text(plain)
            val cells = labelCells(page, band, left, h.bottom, start).filter { !ROW_NUMBER.matches(it) }
            if (cells.isEmpty() || (marks.isEmpty() && says.isEmpty())) continue
            val told = REF.findAll(cells.joinToString(" ")).mapNotNull { notes[it.value.replace(" ", "")] }.toList()
            var item = tidy(cells[0])
            var jobs = if (cells.size > 1) cells[1].split(BULLET).map { it.trim() }.filter { it.isNotEmpty() } else emptyList()
            val named = ITEM_JOB.find(item)
            if (named != null && jobs.isEmpty() && !VERB_FIRST.containsMatchIn(item) && VERB_FIRST.containsMatchIn(named.groupValues[2])) {   // "Engine oil - change"
                item = named.groupValues[1]; jobs = listOf(named.groupValues[2])
            }
            var detail = ""
            if (jobs.isNotEmpty() && jobs.none { verb(it) != null }) {      // not a job but which one it is ("SUZUKI SUPER LONG LIFE COOLANT")
                detail = tidy(cells.drop(1).joinToString(" ")).replace("“", "").replace("”", ""); jobs = emptyList()
            }
            if (!HAS_WORD.containsMatchIn(item)) continue
            val months = told.none { BY_DISTANCE.containsMatchIn(it) }
            val own = VERB_FIRST.containsMatchIn(item) || OWN.containsMatchIn(item)
            val inWords = if (EVERY.containsMatchIn(says)) wordsRule(says) else null

            /** One line for the schedule. */
            fun add(verb: String, rule: Rule?, shown: String, sure: Boolean, extra: String = "") {
                var name: String
                val v: String
                if ((own && jobs.isEmpty()) || verb == "Service") {       // its own words say it, or nothing says what to do
                    name = item; v = verb(item) ?: if (own) "Perform" else "Service"
                } else { name = jobName(verb, item); v = verb }
                if (detail.isNotEmpty()) name += ": $detail"
                val toldJob = jobs.joinToString(" ")
                val text = mutableListOf<String>()
                if (toldJob.trimEnd('.').lowercase().let { it != "" && it != v.lowercase() }) text += toldJob
                if (extra.isNotEmpty()) text += extra
                if (rule == null) text += "Only once: $shown." else if (cols[0].says != null && "first at" in shown) text += "Due $shown."
                out += Job(name, v.split(" ")[0], rule ?: Rule("note"), (text + told).joinToString(" ").trim(), "$item: $shown", sure, jobs.firstOrNull()?.trimEnd('.') ?: "")
            }

            if (inWords != null) {
                var verbs = VERB.findAll(says).map { it.groupValues[1] }.toList()
                    .ifEmpty { marks.keys.mapNotNull { legend[it]?.ifEmpty { null } } }.ifEmpty { jobs.mapNotNull { verb(it) } }
                val sure = verbs.isNotEmpty() || own
                verbs = verbs.distinct().map { it.lowercase() }.ifEmpty { listOf("service") }
                if (jobs.isNotEmpty() && !VERB.containsMatchIn(says)) verbs = verbs.take(1)
                add(verbs.joinToString(" and ").replaceFirstChar { it.uppercase() }, inWords, says, sure, if (BRACKETS.replace(says, "").length > 60) says else "")
            } else {
                var limits = ""
                if (ONLY.containsMatchIn(says) && plain.isNotEmpty()) {       // "(CA. only)" under one mark
                    limits = "${show(h, listOf(cols.minByOrNull { abs(it.x - plain[0].cx) }!!))}: ${says.trim('*', '(', ')', ' ')}."
                }
                var wait = if (regular.isNotEmpty()) months(text(regular)) else null
                for ((mark, at0) in marks) {
                    val at = at0.sortedBy { it.x }
                    val verb: String
                    var sure: Boolean
                    if (mark in legend || mark in LETTERS) { verb = legend[mark]?.ifEmpty { null } ?: LETTERS.getValue(mark); sure = mark in legend }
                    else if (mark.startsWith(SHAPE)) continue                 // a drawing the legend doesn't give a job for
                    else { val first = jobs.firstNotNullOfOrNull { verb(it) }; verb = first ?: "Service"; sure = first != null || own }
                    val also = if (verb.lowercase() in REPLACES) wait else null
                    // Columns told by words stacked above them can't be checked against a ruled cell: the owner does.
                    sure = sure && !h.steps
                    add(verb, marksRule(at, h, months, also ?: if (yearly) 12 else null), show(h, at), sure, limits)
                    if (also != null) wait = null
                }
                if (wait != null) add("Replace", Rule("every").apply { m = wait }, "every ${text(regular)}", true)
                else if (yearly && marks.isEmpty()) add(jobs.firstNotNullOfOrNull { verb(it) } ?: "Service", Rule("every").apply { m = 12 }, "every year", true)
            }
        }
        return out
    }

    /** Every maintenance table in the book: its jobs with their page index, and the pages they are on.  [grids]: {page index: layout}. */
    fun readGrids(grids: Map<Int, GridPage>): Pair<List<Job>, List<Int>> {
        val order = grids.keys.sorted()
        val heads = order.associateWith { headings(grids.getValue(it)) }.toMutableMap()
        for (i in order) if (heads.getValue(i).isEmpty()) {
            val h = heads[i - 1]?.lastOrNull()?.let { carriedOn(grids.getValue(i), it) } ?: wordedHeading(grids.getValue(i))
            heads[i] = listOfNotNull(h)
        }
        val withTable = order.filter { heads.getValue(it).isNotEmpty() }
        val near = order.filter { i -> withTable.any { abs(i - it) <= 1 } }.map { grids.getValue(it) }
        val legend = legend(near); val notes = footnotes(near)
        val out = mutableListOf<Job>()
        val seen = HashMap<String, Job>()
        for (i in withTable) {
            val hs = heads.getValue(i)
            for ((k, h) in hs.withIndex()) {
                val end = if (k + 1 < hs.size) hs[k + 1].top - 2 else grids.getValue(i).h
                for (r in readTable(grids.getValue(i), h, end, legend, notes)) {
                    r.page = i
                    val before = seen[r.name]
                    if (before != null && r.job.isNotEmpty() && before.job != r.job) r.name += ": ${r.job.replaceFirstChar { it.lowercase() }}"
                    else if (before != null) {
                        if (before.rule.json() == r.rule.json()) continue
                        // The same job in another list (the dealer's list, then the owner's): told apart by when it is due.
                        if (r.rule.t == "every") r.name += r.rule.d?.let { " (every ${n(it)} ${r.rule.u ?: "mi"})" } ?: " (every ${r.rule.m} months)"
                    }
                    seen[r.name] = r
                    out += r
                }
            }
        }
        return out to out.map { it.page }.toSortedSet().toList()
    }
}
