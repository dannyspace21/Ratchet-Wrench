// Warranty.kt — the warranty (issue #117).
//   * WarrantyReader: the coverages in a booklet's text (IDENTICAL rules to server/app/warranty.py);
//   * Warranty.status: how much of a coverage is left, by date or distance, whichever ends first
//     (IDENTICAL to web/js/warranty.js).
// Both are checked against catalog/warranty_tests.json.
package com.ratchetwrench.app.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.floor

data class FoundCoverage(val key: String, val name: String, val months: Int, val distance: Long?, val unit: String,
                         val page: String, val quote: String)

object WarrantyReader {
    private val KINDS = listOf(
        Triple("noise", "Noise control", "noise\\s+(?:emissions?|control)"),
        Triple("emissions_performance", "Emissions: performance", "emissions?\\s+(?:control\\s+)?(?:system\\s+)?performance"),
        Triple("emissions_california", "Emissions: California", "california\\s+emissions?"),
        Triple("emissions_major", "Emissions: major components", "emissions?\\s+(?:select|specified\\s+major|major)\\s+components?|specified\\s+major\\s+components?"),
        Triple("emissions", "Emissions: defects", "emissions?"),
        Triple("hybrid", "Hybrid or EV battery", "hybrid|high[\\s-]voltage|ev\\s+battery|electric\\s+vehicle\\s+(?:battery|components?)"),
        Triple("restraints", "Seat belts and airbags", "seat\\s*belts?|air\\s*bags?|restraint"),
        Triple("corrosion_surface", "Corrosion (surface rust)", "surface\\s+(?:corrosion|rust)|\\bagainst\\s+rust\\b"),
        Triple("corrosion", "Corrosion (rust-through)", "corrosion|perforation|rusts?[\\s-]through"),
        Triple("powertrain", "Powertrain", "power\\s*train|drive\\s*train"),
        Triple("accessories", "Accessories", "accessor(?:y|ies)"),
        Triple("parts", "Replacement parts", "replacement\\s+parts?|genuine\\s+parts?"),
        Triple("audio", "Audio and navigation", "audio|navigation"),
        Triple("tires", "Tires", "\\btires?\\b"),
        Triple("roadside", "Roadside assistance", "roadside"),
        Triple("basic", "Basic (bumper to bumper)", "bumper[\\s-]to[\\s-]bumper|basic|new\\s+vehicle\\s+limited|comprehensive|limited\\s+warranty\\s+coverage|(?:complete|entire)\\s+vehicle\\s+is\\s+covered" +
            "|\\b(?:motorcycles?|scooter|motorcycle\\s+limited)\\b[^.]{0,60}\\bwarrant|\\bwarrant\\w*\\b[^.]{0,60}\\b(?:motorcycles?|scooter)\\b|unlimited[\\s-]mileage\\s+warranty"),
    ).map { (k, n, p) -> Triple(k, n, uRegex(p, true)) }

    private val WORDS = mapOf("one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8,
        "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "fifteen" to 15, "twenty" to 20)
    private const val N = "(\\d{1,3}|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|fifteen|twenty)"
    private const val TIME = "$N[\\s-]*(years?|yrs?\\.?|months?|mos?\\.?)"
    private const val DIST = "(\\d{1,3}(?:,\\d{3})+|\\d{4,7})[\\s-]*(miles?|mi\\b|kilometers?|kilometres?|km\\b)"
    private const val UNLIMITED = "(?:unlimited|any|regardless[\\s-]+of)[\\s-]+(?:miles?|mileage|kilometers?|kilometres?|km|distance)|no\\s+(?:mileage|distance)\\s+limit"
    private val TIME_FIRST = uRegex("$TIME(?:[^.\\n]{0,40}?(?:$DIST|($UNLIMITED)))?", true)
    private val DIST_FIRST = uRegex("$DIST[^.\\n]{0,25}?$TIME", true)
    private val WORTH = uRegex("warrant|coverage|covered|years?|months?|\\d$", true)
    private val WARRANTY_WORD = uRegex("warrant|coverage|covered", true)

    private const val NUMBER_WORD = "(?:(?:twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety)(?:[\\s-][a-z]+)?|eighteen|" +
        "one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|fifteen|twenty)"
    private val TWICE = uRegex("\\b(\\d{1,3})\\s*\\(\\s*$NUMBER_WORD\\s*\\)|\\b$NUMBER_WORD\\s*\\(\\s*(\\d{1,3})\\s*\\)", true)

    /** "5 (five) years" and "five (5) years" -> "5 years". */
    private fun once(line: String) = TWICE.replace(line) { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }

    // A maintenance schedule says "warranty" in passing, next to "67,500 miles / 54 months".
    private val SCHEDULE_PAGE = uRegex("maintenance\\s+(?:and\\s+)?(?:schedules?|intervals?|chart)", true)
    private val ABOUT = uRegex("warrant(?:y|ies|s|ed)\\b|\\bcoverages?\\b", true)
    private val NOISE_END = uRegex("\\bnoise$", true)
    private val GENERAL = uRegex("warrant|\\bcovered\\b", true)
    private val PART_ONLY = uRegex("batter(?:y|ies)|paint|chrome|repairs?\\b|rental", true)

    /** Whether the document is about its warranty: a good part of its pages mention it.  In an owner's manual only the
     *  pages that mention a warranty are read, so "120,000 miles or 8 years" for coolant is never taken for one. */
    private fun booklet(pages: List<String>): Boolean {
        val read = pages.filter { it.isNotBlank() }
        return 4 * read.count { ABOUT.containsMatchIn(it) } >= read.size
    }

    private fun num(s: String): Int = WORDS[s.lowercase()] ?: s.toInt()
    private fun months(n: String, unit: String) = num(n) * (if (unit.lowercase().startsWith("mo")) 1 else 12)
    private fun dist(n: String, unit: String): Pair<Long, String> = n.replace(",", "").toLong() to (if (unit.lowercase().startsWith("k")) "km" else "mi")

    private data class Term(val months: Int, val distance: Long?, val unit: String)

    private fun term(line: String): Term? {
        var best: Pair<Int, Term>? = null
        var timeOnly = false
        DIST_FIRST.find(line)?.let { m ->
            val (d, u) = dist(m.groupValues[1], m.groupValues[2])
            best = m.range.first to Term(months(m.groupValues[3], m.groupValues[4]), d, u)
        }
        TIME_FIRST.find(line)?.let { m ->
            val b = best
            if (b == null || m.range.first < b.first) {
                val mo = months(m.groupValues[1], m.groupValues[2])
                when {
                    m.groupValues[3].isNotEmpty() -> { val (d, u) = dist(m.groupValues[3], m.groupValues[4]); best = m.range.first to Term(mo, d, u) }
                    m.groupValues[5].isNotEmpty() -> best = m.range.first to Term(mo, null, "")
                    b == null -> { best = m.range.first to Term(mo, null, ""); timeOnly = true }
                }
            }
        }
        val t = best?.second ?: return null
        // A bare "2 years" with no distance and no "unlimited" is too loose unless the line is about a warranty.
        if (timeOnly && !WARRANTY_WORD.containsMatchIn(line)) return null
        if (t.months !in 1..600) return null
        return t
    }

    private fun kind(text: String): Pair<String, String>? = KINDS.firstOrNull { it.third.containsMatchIn(text) }?.let { it.first to it.second }

    /** The heading a coverage is under: "Powertrain Component Coverage", "Restraint System Warranty". */
    private val HEADING = uRegex("^[A-Z][^.:;,•]{3,60}\\b(?:Coverages?|Warranty|Warranties)$" +
        "|^[A-Z][^.:;,•]{0,40}\\b[Ww]arranty\\s+(?:on|for)\\s+[^.:;,•]{3,60}$")
    private val CALIFORNIA = uRegex("^California\\s+Emissions?\\b", true)
    private val FEDERAL = uRegex("^Federal\\s+Emissions?\\b", true)
    private val ROADSIDE = uRegex("\\broadside\\s+assistance\\s+is\\s+provided\\s+for\\s+the\\s+duration\\s+of\\s+the\\s+([^.]{3,60}?)\\s+warranty\\b", true)
    private const val HEADING_LINES = 30
    private val SPACES = uRegex("\\s+")

    private fun start(text: String): Int = listOfNotNull(TIME_FIRST.find(text)?.range?.first, DIST_FIRST.find(text)?.range?.first).minOrNull() ?: text.length

    private fun tidy(page: String): List<String> = page.lines().filter { it.isNotBlank() }.map { once(it.trim().split(SPACES).joinToString(" ")) }

    /** Each coverage found, in the order printed. */
    fun find(pages: List<String>): List<FoundCoverage> {
        val found = LinkedHashMap<String, FoundCoverage>()
        var california = false
        var general: FoundCoverage? = null      // "The warranty period is 36 months": the whole vehicle, when nothing else says so
        val repaired = CarSpecs.repair(pages)
        val booklet = booklet(repaired)
        if (booklet) readSections(repaired).let { if (it.isNotEmpty()) return it }
        repaired.forEachIndexed { pi, page ->
            val about = booklet || (ABOUT.containsMatchIn(page) && !SCHEDULE_PAGE.containsMatchIn(page))
            val lines = tidy(page)
            lines.forEachIndexed { i, line ->
                if (CALIFORNIA.containsMatchIn(line)) california = true else if (FEDERAL.containsMatchIn(line)) california = false
                if (!WORTH.containsMatchIn(line)) return@forEachIndexed
                // A term can go on to the next line: "... for 5 years or" / "60,000 miles, whichever comes first".
                val both = if (line.endsWith(".") || line.endsWith(":") || i + 1 >= lines.size) line else "$line ${lines[i + 1]}"
                val text = if (start(both) < line.length) both else line
                val t = term(text) ?: return@forEachIndexed
                val quote = if (term(line) == t) line else both
                // The coverage is named on the line itself, before the term, or in a heading just above it.
                var k = kind(text.substring(0, start(text))) ?: kind(line) ?: kind(quote)
                var j = i - 1
                while (k == null && j >= 0 && j >= i - 3) { k = kind(lines[j]); j-- }
                if (k == null) k = (i - 1 downTo maxOf(0, i - HEADING_LINES)).firstOrNull { HEADING.containsMatchIn(lines[it]) }?.let { kind(lines[it]) }
                if (k?.first == "emissions" && california) {
                    k = "emissions_california" to "Emissions: California"
                    val old = found["emissions_california"]
                    if (old != null && t.months > (old.months ?: 0)) k = "emissions_california_long" to "Emissions: California, high-cost parts"
                }
                // "applicable noise / emission standards for one year or 3,730 miles"
                if (k?.first == "emissions" && i > 0 && NOISE_END.containsMatchIn(lines[i - 1])) k = "noise" to "Noise control"
                if (k == null && general == null && about && GENERAL.containsMatchIn(text) && !PART_ONLY.containsMatchIn(text)) {
                    general = FoundCoverage("basic", "Basic (bumper to bumper)", t.months, t.distance, t.unit, (pi + 1).toString(), quote.take(300))
                }
                if (k == null || k.first in found || !(about || k.first == "noise")) return@forEachIndexed
                found[k.first] = FoundCoverage(k.first, k.second, t.months, t.distance, t.unit, (pi + 1).toString(), quote.take(300))
            }
            val m = ROADSIDE.find(lines.joinToString(" "))
            val same = m?.let { kind(it.groupValues[1]) }?.let { found[it.first] }
            if (m != null && same != null && "roadside" !in found) {
                found["roadside"] = FoundCoverage("roadside", "Roadside assistance", same.months, same.distance, same.unit, (pi + 1).toString(), m.value.take(300))
            }
        }
        general?.let { if ("basic" !in found) found["basic"] = it }
        return found.values.toList()
    }

    // --- A booklet in sections ---
    // Kia and Hyundai print one section per warranty, with its name at the edge of each page ("Federal / Emission Control
    // Warranty 18"), and inside it a sentence per coverage under a bullet ("• Paint": "... covered for the first 36 Months/36,000
    // miles").  Which coverage a term is for comes from the section and the bullet, not from the lines just above it.
    private class VehicleKind(val key: String, val name: String, val rx: Regex)
    private val SECTIONS = listOf(
        "corrosion" to uRegex("perforation|corrosion|rust", true), "california" to uRegex("california\\s+emission", true),
        "federal" to uRegex("emissions?\\b", true), "parts" to uRegex("replacement\\s+parts", true),
        "roadside" to uRegex("roadside", true), "vehicle" to uRegex("new\\s+vehicle|vehicle\\s+limited|basic", true),
    )
    private val VEHICLE_KINDS = listOf(
        VehicleKind("powertrain", "Powertrain", uRegex("power\\s*train", true)),
        VehicleKind("adjustments", "Service adjustments", uRegex("adjustments?\\s+(?:coverage|are\\s+covered)", true)),
        VehicleKind("ac_refrigerant", "A/C refrigerant", uRegex("refrigerant", true)),
        VehicleKind("audio", "Audio and entertainment", uRegex("audio|entertainment|navigation|\\bradio\\b", true)),
        VehicleKind("brake_linings", "Brake and clutch linings", uRegex("\\b(?:brake|clutch)\\b.{0,20}\\blinings?\\b", true)),
        VehicleKind("battery", "Original battery", uRegex("\\bbattery\\b", true)),
        VehicleKind("paint", "Paint", uRegex("\\bpaint\\b", true)),
        VehicleKind("restraints", "Seat belts and airbags", uRegex("seat\\s*belts?|air\\s*bags?|restraint", true)),
        VehicleKind("basic", "Basic (bumper to bumper)", uRegex("\\bbasic\\b|\\ball\\s+components\\b", true)),
    )
    private val COVER = uRegex("\\bcover(?:s|ed|age)?\\b|warrant|\\bperiod\\b|\\beffective\\b|\\bprovided\\s+on\\b|^for\\b", true)
    private val SECTION_TERM = uRegex("$TIME[^.\\n]{0,90}?(?:$DIST|($UNLIMITED))|$DIST[^.\\n]{0,25}?$TIME", true)
    private val NOT_YET = uRegex("(?:expiration\\s+of(?:\\s+the)?|more\\s+than|less\\s+than|except\\s+the|last)\\s+$", true)
    private val PARTS_LIST = uRegex("^[^.]{0,40}\\bparts\\s+list\\b", true)
    private val LATER_OWNER = uRegex("\\bsubsequent\\s+owners?(?:\\s*\\(s\\))?\\s+(?=\\d)", true)
    private val UNIT_START = uRegex("^(?:[•●▪■◆-]\\s|\\d{1,2}\\.\\s|\\([a-z]\\)\\s|NOTE\\s+\\d)", true)
    private val PERFORMANCE = uRegex("^emissions?\\s+performance\\s+warranty$", true)
    private val EDGE_NUMBER = uRegex("^\\d{1,3}\\s+|\\s*\\d{1,3}$")
    private val ABOUT_TITLE = uRegex("\\bwarranty\\b|\\broadside\\s+assistance\\b", true)
    private val SENTENCE_END = uRegex("(?<=[.:])\\s+(?=[A-Z(\\d])")
    private val STATE_ONLY = uRegex("\\bsold\\s+in\\s+the\\s+State\\s+of\\s+([A-Z][a-z]+)")
    private val FIRST_OWNER = uRegex("\\boriginal\\s+owner", true)
    private val CLEANEST = uRegex("\\bSULEV\\b|\\bPZEV\\b")
    private val ROADSIDE_WORD = uRegex("roadside", true)

    private fun edge(line: String): String = EDGE_NUMBER.replace(line, "").trim()

    /** The section each page is in, from the title printed at its edge ("" when it has none), and every line printed at the edge of two pages. */
    private fun findSections(pages: List<List<String>>): Pair<List<String>, Set<String>> {
        val edges = pages.map { lines -> (lines.take(4) + lines.drop(4).takeLast(3)).map { edge(it) } }
        val seen = HashMap<String, Int>()
        for (es in edges) for (e in es.toSet()) seen[e] = (seen[e] ?: 0) + 1
        val out = edges.map { es ->
            val title = es.filter { e -> e.length > 3 && seen.getValue(e) >= 2 && e[0].isUpperCase() && e.none { it in ".,:;" } }.distinct().joinToString(" ")
            if (ABOUT_TITLE.containsMatchIn(title)) SECTIONS.firstOrNull { it.second.containsMatchIn(title) }?.first ?: "" else ""
        }
        return out to seen.filterValues { it >= 2 }.keys
    }

    /** Every coverage term in a sentence, with the part of a long sentence it is printed in. */
    private fun terms(sentence: String): List<Pair<Term, String>> {
        val out = ArrayList<Pair<Term, String>>()
        for (m in SECTION_TERM.findAll(sentence)) {
            val at = m.range.first
            if (NOT_YET.containsMatchIn(sentence.substring(0, at)) || PARTS_LIST.containsMatchIn(sentence.substring(m.range.last + 1))) continue
            val g = m.groupValues
            val t = if (g[1].isNotEmpty()) {
                val d = if (g[3].isNotEmpty()) dist(g[3], g[4]) else null
                Term(months(g[1], g[2]), d?.first, d?.second ?: "")
            } else dist(g[6], g[7]).let { Term(months(g[8], g[9]), it.first, it.second) }
            if (t.months !in 1..600) continue
            val cut = if (sentence.length <= 300 || at < 150) 0 else sentence.substring(0, at - 100).lastIndexOf(' ') + 1
            out += t to (if (cut > 0) "… " else "") + sentence.substring(cut)
        }
        return out
    }

    private class Part(val section: String, val performance: Boolean, val heading: String, var text: String) {
        val starts = ArrayList<Pair<Int, Int>>()     // where in the text a page starts, and the page
    }

    /** The coverages of a booklet printed in sections; empty when it isn't one (at least the vehicle's own and two others). */
    private fun readSections(pages: List<String>): List<FoundCoverage> {
        val tidy = pages.map { tidy(it) }
        val (sections, titles) = findSections(tidy)
        if ("vehicle" !in sections || (sections.toSet() - "").size < 3) return emptyList()
        val found = LinkedHashMap<String, FoundCoverage>()
        fun keep(key: String, name: String, t: Term, page: Int, quote: String) {
            if (key !in found) found[key] = FoundCoverage(key, name, t.months, t.distance, t.unit, page.toString(), quote.take(300))
        }
        // One part per bullet, numbered paragraph or start of a section.
        val parts = ArrayList<Part>()
        var performance = false
        var last = ""
        tidy.forEachIndexed { pi, lines ->
            val sec = sections[pi]
            val heads = lines.any { PERFORMANCE.containsMatchIn(it) }
            if (sec != last || (heads && !performance)) {
                performance = heads; last = sec
                parts += Part(sec, performance, "", "")
            }
            if (sec.isEmpty()) return@forEachIndexed
            parts.last().let { it.starts += it.text.length to pi + 1 }
            lines.forEachIndexed { k, line ->
                val e = edge(line)
                if (((k < 4 || k >= lines.size - 3) && (e.isEmpty() || e in titles)) || PERFORMANCE.containsMatchIn(line)) return@forEachIndexed
                val start = UNIT_START.find(line)
                if (start != null) {
                    val rest = line.substring(start.range.last + 1).trim()
                    parts += Part(sec, performance, if (rest.length <= 60 && rest.none { it in ".," }) rest else "", rest).also { it.starts += 0 to pi + 1 }
                } else parts.last().let { it.text = "${it.text} $line".trim() }
            }
        }
        for (u in parts) {
            if (u.section.isEmpty()) continue
            var from = 0
            for (sentence in u.text.split(SENTENCE_END)) {
                val begin = u.text.indexOf(sentence, from)
                val page = u.starts.last { it.first <= begin }.second
                from = begin + sentence.length
                val terms = if (COVER.containsMatchIn(sentence)) terms(sentence) else emptyList()
                if (terms.isEmpty()) continue
                val (term, quote) = terms[0]
                when {
                    u.section == "vehicle" -> {
                        val kind = VEHICLE_KINDS.firstOrNull { it.rx.containsMatchIn(u.heading) } ?: VEHICLE_KINDS.firstOrNull { it.rx.containsMatchIn(sentence) } ?: continue
                        var name = kind.name
                        STATE_ONLY.find(sentence)?.let { name = "${name.split(" and ")[0]} (sold in ${it.groupValues[1]} only)" }
                        if (kind.key == "powertrain" && FIRST_OWNER.containsMatchIn(sentence)) name += " (original owner)"
                        keep(kind.key, name, term, page, quote)
                    }
                    u.section == "corrosion" -> keep("corrosion", "Corrosion (rust-through)", term, page, quote)
                    u.section == "parts" -> keep("parts", "Replacement parts and accessories", term, page, quote)
                    u.section == "roadside" -> if (ROADSIDE_WORD.containsMatchIn(sentence)) keep("roadside", "Roadside assistance", term, page, quote)
                    u.section == "california" && CLEANEST.containsMatchIn(sentence) ->
                        keep("emissions_california_sulev", "Emissions: California, SULEV/PZEV cars only", terms.last().first, page, terms.last().second)
                    else -> {
                        // The first term is for any emission part; a longer one is for the parts the booklet lists.
                        val (base, more) = when {
                            u.section == "california" -> ("emissions_california" to "Emissions: California") to ("emissions_california_long" to "Emissions: California, high-cost parts")
                            u.performance -> ("emissions_performance" to "Emissions: performance") to ("emissions_performance_major" to "Emissions: performance, major components")
                            else -> ("emissions" to "Emissions: defects") to ("emissions_major" to "Emissions: major components")
                        }
                        for ((t, q) in terms) {
                            val have = found[base.first]
                            if (have == null) keep(base.first, base.second, t, page, q)
                            else if (t.months > have.months) keep(more.first, more.second, t, page, q)
                        }
                    }
                }
            }
        }
        if ("powertrain" in found) tidy.forEachIndexed { pi, lines ->
            for (line in lines) {
                val m = LATER_OWNER.find(line) ?: continue
                val t = terms(line.substring(m.range.last + 1)).firstOrNull() ?: continue
                keep("powertrain_later_owner", "Powertrain (second or later owner)", t.first, pi + 1, line)
            }
        }
        val order = found.keys.toMutableList()
        if (order.remove("powertrain_later_owner")) order.add(order.indexOf("powertrain") + 1, "powertrain_later_owner")
        return order.map { found.getValue(it) }
    }

    /** Warranties a book lists by name while their length is in a separate booklet (D187); page "" when it names no booklet. */
    data class Named(val names: List<String>, val page: String)

    // "• Motorcycle Limited Warranty" in a list, and the page that sends the owner to a separate booklet.
    private val NAMED = uRegex("[•●▪■◆]\\s*((?:[A-Z][\\w-]*\\s+){1,9}Warranty)\\b")
    private val BOOKLET = uRegex("warrant(?:y|ies)\\s+(?:policy\\s+|information\\s+)?booklet|warranty\\s*(?:and|&)\\s*consumer\\s+information\\s+(?:manual|booklet)", true)
    private val SPLIT_WORD = uRegex("(\\w)-\\s*\\n\\s*([a-z])")

    fun namedOnly(pages: List<String>): Named {
        val names = mutableListOf<String>()
        var first = 0
        CarSpecs.repair(pages).forEachIndexed { pi, page ->
            val text = SPLIT_WORD.replace(page) { it.groupValues[1] + it.groupValues[2] }.trim().split(SPACES).joinToString(" ")
            if (!BOOKLET.containsMatchIn(text)) return@forEachIndexed
            val here = NAMED.findAll(text).map { it.groupValues[1] }.filter { it !in names }.toList()
            if (first == 0 || (here.isNotEmpty() && names.isEmpty())) first = pi + 1
            names += here
        }
        return Named(names.take(12), if (first > 0) first.toString() else "")
    }
}

/** How much of a coverage is left. */
data class WarrantyStatus(val state: String, val endsDate: String?, val endsD: Long?, val left: Double?, val endedBy: String?,
                          val needsDate: Boolean = false, val near: Boolean = false)

object Warranty {
    private const val KM_PER_MI = 1.609344
    /** A coverage with this much or less left is "near" its end (an orange bar). */
    const val NEAR = 0.15

    /** months/distance/unit: the term; startDate/startMileage: the in-service date and mileage; unit: the vehicle's. */
    fun status(months: Int?, distance: Long?, distUnit: String, startDate: String?, startMileage: Long?, today: String,
               mileage: Long?, unitIn: String): WarrantyStatus {
        val unit = if (unitIn == "km") "km" else "mi"
        var endsDate: String? = null
        var endsD: Long? = null
        val parts = mutableListOf<Triple<String, Double, Boolean>>()
        if (months != null && months > 0 && startDate != null) {
            val start = LocalDate.parse(startDate)
            val end = start.plusMonths(months.toLong())
            endsDate = end.toString()
            val total = ChronoUnit.DAYS.between(start, end).toDouble()
            val left = ChronoUnit.DAYS.between(LocalDate.parse(today), end).toDouble()
            parts += Triple("date", if (total > 0) (left / total).coerceIn(0.0, 1.0) else 0.0, left <= 0)
        }
        if (distance != null && distance > 0) {
            val u = distUnit.ifEmpty { unit }
            val d = if (u == unit) distance else floor((if (unit == "km") distance * KM_PER_MI else distance / KM_PER_MI) + 0.5).toLong()
            val end = (startMileage ?: 0L) + d
            endsD = end
            if (mileage != null) parts += Triple("distance", ((end - mileage).toDouble() / d).coerceIn(0.0, 1.0), mileage >= end)
        }
        // Without the in-service date a coverage with a distance is still counted by the miles; years only is unknown (D148).
        val needsDate = months != null && months > 0 && startDate == null
        if (parts.isEmpty()) return WarrantyStatus("unknown", endsDate, endsD, null, null, needsDate)
        val ended = parts.filter { it.third }
        if (ended.isNotEmpty()) return WarrantyStatus("ended", endsDate, endsD, 0.0, ended[0].first, needsDate)
        val left = floor(parts.minOf { it.second } * 1000 + 0.5) / 1000
        return WarrantyStatus("active", endsDate, endsD, left, null, needsDate, left <= NEAR)
    }

    /** "5 years / 60,000 mi", "15 years, any miles". */
    fun termText(months: Int?, distance: Long?, unit: String): String {
        val m = months ?: 0
        val time = if (m == 0) "" else if (m % 12 == 0) "${m / 12} year${if (m == 12) "" else "s"}" else "$m months"
        val dist = if (distance != null && distance > 0) "%,d %s".format(java.util.Locale.US, distance, unit.ifEmpty { "mi" }) else ""
        return when {
            time.isNotEmpty() && dist.isNotEmpty() -> "$time / $dist"
            time.isNotEmpty() -> "$time, any ${if (unit == "km") "distance" else "miles"}"
            else -> dist.ifEmpty { "As printed" }
        }
    }
}
