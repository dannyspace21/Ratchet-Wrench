// ScheduleReader.kt — reads a maker's maintenance schedule out of a document's
// text ON THE PHONE (issue #88).  A port of server/app/schedules.py, the same
// rules: the same answers for the same pages, checked against
// catalog/schedule_reads.json (ScheduleReaderTest.kt).
//
// Three questions, never guessing past what is printed:
//   1. What is the document?  (title, type, models, years, market, edition)
//   2. Does it hold the schedule?  included | points_elsewhere | partial | none_found
//   3. Which maintenance lines does it list?  Each with a rule (see Schedule.kt).
package com.ratchetwrench.app.domain

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest

object ScheduleReader {
    // ---------------------------------------------------------------- results
    /** One rule, as the schedule stores it (see Schedule.kt parseRule). */
    class Rule(var t: String) {
        var d: Long? = null
        var m: Int? = null
        var u: String? = null
        var fd: Long? = null
        var fm: Int? = null
        var a: String? = null
        var dl: List<Long> = emptyList()
        var ml: List<Int> = emptyList()
        var em: Int? = null

        fun copy(): Rule = Rule(t).also { it.d = d; it.m = m; it.u = u; it.fd = fd; it.fm = fm; it.a = a; it.dl = dl; it.ml = ml; it.em = em }

        fun json(): String = buildJsonObject {
            put("t", t)
            when (t) {
                "every", "monitor" -> {
                    d?.let { put("d", it) }; m?.let { put("m", it) }; u?.let { put("u", it) }
                    fd?.let { put("fd", it) }; fm?.let { put("fm", it) }
                }
                "points" -> { put("d", JsonArray(dl.map { JsonPrimitive(it) })); put("m", JsonArray(ml.map { JsonPrimitive(it) })); u?.let { put("u", it) }; em?.let { put("em", it) } }
                "with" -> a?.let { put("a", it) }
            }
        }.toString()
    }

    /** One schedule line, as read. */
    class Item(
        var name: String, var action: String, var rule: Rule, val duty: String, val applies: String, val page: String,
        val quote: String, var confidence: String, var typeKey: String?, var notes: String, var foot: String = "",
        var sort: Int = 0,
    )

    class Info(val title: String, val docType: String, val models: String, val years: String, val market: String,
               val edition: String, val identity: String)

    class Result(
        val title: String, val docType: String, val models: String, val years: String, val market: String, val edition: String,
        val identity: String, val pages: Int, val state: String, val statePage: String, val stateQuote: String,
        val pointsTo: String, val conditions: String, val markets: String, val items: List<Item>,
    )

    // ---------------------------------------------------------------- helpers
    /**
     * Python 3 str regexes: \\s \\w \\d \\b are Unicode-aware.  uRegex() gives the same on the JVM (tests) and on
     * Android (ICU is Unicode-aware already).  Never use Pattern.UNICODE_CHARACTER_CLASS or "(?U)" directly:
     * Android rejects both, and this object then fails to load — the 2.1.1 crash on Read Link (issue #89).
     */
    private fun rx(p: String, ci: Boolean = false): Regex = uRegex(p, ci)
    /** Python's re.match: the pattern must match at the start (patterns here start with ^). */
    private fun at(r: Regex, s: String): MatchResult? = r.find(s)?.takeIf { it.range.first == 0 }
    private fun g(m: MatchResult, i: Int): String = m.groups[i]?.value ?: ""
    private fun gOrNull(m: MatchResult, i: Int): String? = m.groups[i]?.value

    private val WS = rx("[\\s\\u00a0]+")

    fun clean(s0: String): String =
        s0.replace("’", "'").replace("–", "-").replace("­", "").replace("\t", " ").replace(WS, " ").trim()

    private fun joinLines(text: String?): String =
        clean(rx("([a-z])-\\s*\\n\\s*([a-z])").replace(text ?: "", "$1$2").replace("\n", " "))

    private fun norm(s: String?): String = (s ?: "").lowercase().replace(Regex("[^a-z0-9]"), "")

    private fun n(s: String): Long = s.replace(",", "").toLong()

    private val WORDNUM = mapOf("one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8,
        "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "eighteen" to 18, "twenty-four" to 24)

    /** Months from a number word ("six") or digits, years are twelve months each. Null when unknown. */
    private fun months(word: String, unit: String): Int? {
        val w = word.lowercase()
        val v = if (w.all { it.isDigit() } && w.isNotEmpty()) w.toInt() else WORDNUM[w]
        if (v == null) return null
        return if (unit.lowercase().startsWith("year")) v * 12 else v
    }

    private fun unitOf(u: String): String = if (u.lowercase().startsWith("k")) "km" else "mi"

    private const val NUM = "(\\d{1,3}(?:,\\d{3})+|\\d+)"
    private const val UNIT = "(miles|mi\\b|kilometers|kilometres|km\\b)"

    private val ACTIONS = listOf("visually inspect", "replace", "change", "rotate", "inspect", "check", "clean", "lubricate", "adjust",
        "drain", "tighten", "add", "perform", "reset", "program", "road test", "flush", "refill", "fill")
    private val ACTION_RE = rx("^(?:" + ACTIONS.joinToString("|") { it.replace(" ", "\\s+") } + ")\\b", true)
    private val EVERY_RE = rx("\\bevery\\s+$NUM\\s*$UNIT(?:\\s*\\([^)]*\\))?(?:\\s*(?:or|/)\\s*(\\w+)\\s+(months?|years?))?", true)
    private val EVERY_TIME_RE = rx("\\bevery\\s+(\\w+)\\s+(months?|years?)(?:\\s*(?:or|/)\\s*$NUM\\s*$UNIT)?", true)
    private val AT_RE = rx("\\bat\\s+$NUM\\s*$UNIT", true)
    private val CHART_RE = rx("^(\\d{1,3})\\s+Months?\\s+or\\s+$NUM\\s+(Miles|Kilometers|Kilometres|km)(?:\\d)?\\b", true)
    private val HONDA_FT_RE = rx("\\bat\\s+$NUM\\s*$UNIT\\s+or\\s+(\\w+)\\s+years?,?\\s+thereafter\\s+every\\s+$NUM\\s*$UNIT\\s+or\\s+(\\w+)\\s+years?", true)
    private val FIRST_RE = rx("initial\\s+replacement\\s+(?:is\\s+)?at\\s+(\\w+)\\s+(months?|years?)\\s*(?:/|or)\\s*$NUM\\s*$UNIT", true)
    private val THEN_RE = rx("every\\s+(\\w+)\\s+(months?|years?)\\s*(?:/|or)\\s*$NUM\\s*$UNIT", true)
    private val CAP_RE = rx("(?:never|do\\s+not)\\s+exceed\\s+(\\w+)\\s+(months?|years?)\\s+or\\s+$NUM\\s*$UNIT", true)
    private val MESSAGE_RE = rx("(?:maintenance|message|reminder)[^.]{0,120}?approximately\\s+$NUM\\s*$UNIT[^.]{0,80}?(?:reset)", true)
    private val HEAD_RE = rx("(?:[A-Z][\\w,\\- ]{2,60} )?(?:country )?models")

    private data class Cond(val key: String, val label: String, val rx: Regex)
    private val CONDITIONS = listOf(
        Cond("towing", "Towing a trailer or car-top carrier", rx("\\btowing\\b", true)),
        Cond("idling", "Extensive idling or low-speed driving", rx("\\bidling\\b", true)),
        Cond("dusty", "Dusty, sandy or dirt roads", rx("\\b(?:dusty|dirt roads|sandy)\\b", true)),
        Cond("offroad", "Off-road", rx("\\boff-road\\b", true)),
        Cond("short_trips", "Repeated short trips in freezing weather", rx("trips of less than", true)),
        Cond("e85", "Only E85 fuel", rx("\\bE85\\b")),
    )
    private val CONDITION_HEAD = listOf(
        "towing" to rx("^towing (?:a trailer|or)", true),
        "idling" to rx("^extensive idling", true),
        "dusty" to rx("^(?:driving on dirt roads|operating in dusty)", true),
        "offroad" to rx("^off-road operation", true),
        "e85" to rx("^exclusive use of e85", true),
    )
    private val TYPE_KEYS = listOf(
        "engine oil and engine oil filter" to "oil_change", "engine oil filter|^replace oil filter$" to "oil_filter", "engine oil|oil and filter" to "oil_change", "oil filter" to "oil_filter",
        "cabin air filter|climate control air filter|in-cabin microfilter|passenger compartment air filter|dust and pollen filter|pollen filter" to "cabin_filter",
        "engine air filter|air cleaner|air filter" to "air_filter", "fuel filter" to "fuel_filter",
        "spark plug" to "spark_plugs", "coolant|engine cooling system" to "coolant", "brake fluid" to "brake_fluid",
        "transfer case" to "transfer_case_fluid", "transmission fluid|cvt fluid|transaxle (?:oil|fluid)" to "transmission_fluid",
        "axle fluid|differential (?:oil|fluid)" to "differential_fluid", "rotate tir|rotate tyr" to "tire_rotation",
        "drive belt" to "serpentine_belt", "valve clearance" to "valve_adjustment", "wiper" to "wipers",
        "smart key battery|key battery" to "locks_keys", "brake pads|front and rear brakes" to "brake_pads",
    ).map { rx(it.first) to it.second }
    private val COUNTS_FROM = setOf("replace", "change", "rotate", "drain", "flush", "refill", "adjust")
    private val BOOKLET_TITLE = rx("warranty\\s+(?:and|&)\\s+consumer\\s+information(?:\\s+manual)?", true)
    private val OTHER_BOOK_RE = rx("\\b(?:check|see|consult|refer\\s+to|read)\\s+(?:the|your)\\s+$", true)
    private val TITLES = listOf(
        rx("warranty\\s+and\\s+services?\\s+guide", true) to "maintenance_guide",
        rx("limited\\s+warranty\\s+and\\s+owner\\s+assistance\\s+information", true) to "other",
        BOOKLET_TITLE to "other",
        rx("features\\s*&\\s*functions\\s+guide", true) to "other",
        rx("scheduled\\s+maintenance\\s+guide|maintenance\\s+guide", true) to "maintenance_guide",
        rx("owner'?s\\s+manual\\s+supplement", true) to "supplement",
        rx("service\\s+book(?:let)?", true) to "service_book",
        rx("owner'?s\\s+manual|owners?\\s+manual", true) to "owners_manual",
    )
    private val SMALL = setOf("and", "or", "of", "the", "for", "to")

    private fun printedTitle(s0: String): String {
        val s = clean(s0)
        return s.split(" ").mapIndexed { i, w ->
            if (i > 0 && w.lowercase() in SMALL) w.lowercase() else w.take(1).uppercase() + w.drop(1).lowercase()
        }.joinToString(" ")
    }

    private fun rawLine(page: String, cleaned: String): String {
        for (x in page.lines()) if (clean(x) == cleaned) return x.trim()
        return cleaned
    }

    // ---------------------------------------------------------------- 0. pages and labels
    /** The printed page number of each page when the document has a steady offset, else "PDF p. N". */
    fun pageLabels(pages: List<String>, numbers: List<Int>?): List<String> {
        val cands = ArrayList<Set<Int>>()
        val diffs = LinkedHashMap<Int, Int>()
        for ((i, t) in pages.withIndex()) {
            val lines = t.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val found = HashSet<Int>()
            for (line in lines.take(3) + lines.takeLast(4)) {
                for (m in listOfNotNull(at(rx("^(\\d{1,4})(?!\\d)"), line), rx("(?<![\\d.,/-])(\\d{1,4})$").find(line))) {
                    found.add(g(m, 1).toInt())
                }
            }
            cands.add(found)
            val at = numbers?.takeIf { it.isNotEmpty() }?.get(i) ?: (i + 1)
            for (f in found) if (at - f in 0..80) diffs[at - f] = (diffs[at - f] ?: 0) + 1
        }
        var off: Int? = null
        if (diffs.isNotEmpty()) {
            val (d, c) = diffs.entries.sortedByDescending { it.value }.first().let { it.key to it.value }
            if (c >= maxOf(3, pages.size / 10)) off = d
        }
        val nums = numbers?.takeIf { it.isNotEmpty() } ?: (1..pages.size).toList()
        return pages.indices.map { i ->
            val printed = off?.let { nums[i] - it }
            if (printed != null && printed != 0 && printed in cands[i]) "p. $printed" else "PDF p. ${nums[i]}"
        }
    }

    // ---------------------------------------------------------------- 1. identity
    fun identify(pages: List<String>, numbers: List<Int>?): Info {
        val first = pages.firstOrNull() ?: ""
        val cover = clean(first.replace("’", "'"))
        val coverLines = first.lines().filter { it.isNotBlank() }.map { clean(it) }
        var title = ""
        var docType = "other"
        val nums = numbers?.takeIf { it.isNotEmpty() } ?: (1..pages.size).toList()
        val early = pages.mapIndexedNotNull { k, p -> if (nums[k] <= 6) clean(p) else null }
        outer@ for ((s, scope) in listOf(listOf(cover), early).withIndex()) {
            for ((pat, kind) in TITLES) {
                if (s == 1 && pat === BOOKLET_TITLE) continue      // an owner's manual names its warranty booklet on its first pages
                for (text in scope) {
                    // "Always check the Owner's Manual for ..." on a cover names another book.
                    val m = pat.findAll(text).firstOrNull { !OTHER_BOOK_RE.containsMatchIn(text.substring(0, it.range.first)) }
                    if (m != null) { title = printedTitle(m.value); docType = kind; break }
                }
                if (title.isNotEmpty()) break
            }
            if (title.isNotEmpty()) break@outer
        }
        // A line printed on most pages (Ford: "F-150 (TFC) Canada/United States of America, enUSA, Edition date: ...").
        val common = LinkedHashMap<String, Int>()
        for (t in pages) {
            for (line in t.lines().map { it.trim() }.toSet()) if (line.length > 15) common[line] = (common[line] ?: 0) + 1
        }
        var running = ""
        val digits = common.entries.sortedByDescending { it.value }.filter { it.key.any { c -> c.isDigit() } }
        if (digits.isNotEmpty()) {
            val (line, c) = digits[0].key to digits[0].value
            if (c >= maxOf(5, pages.size / 4)) running = clean(line)
        }
        var models = ""
        var years = ""
        var market = ""
        var edition = ""
        for (m in rx("\\b((?:19|20)\\d\\d)\\s+([A-Z0-9][\\w\\- ]{0,30}?)\\s+Owner'?s\\s+Manual").findAll(cover)) {
            if (!rx("printing|edition|manual|printed", true).containsMatchIn(g(m, 2))) {
                years = g(m, 1); models = g(m, 2).trim(); break
            }
        }
        if (models.isEmpty()) {
            for (i in 0 until coverLines.size - 1) {
                val line = coverLines[i]
                if (rx("(?:19|20)\\d\\d").matches(line)) {
                    val nxt = coverLines[i + 1]
                    if (nxt.any { it.isUpperCase() } && nxt.any { it.isDigit() } && nxt.length <= 40 && at(rx("^\\d{6,}"), nxt) == null) {
                        years = line
                        models = splitWide(rawLine(first, nxt)).joinToString(", ")
                        break
                    }
                }
            }
        }
        if (models.isEmpty() && docType == "other" && title.isNotEmpty()) {
            // "2014 Warranty and Consumer Information Manual"; "Forte Features & Functions Guide" at the foot of a page.
            rx("\\b((?:19|20)\\d\\d)\\s+" + Regex.escape(title), true).find(cover)?.let { years = g(it, 1) }
            val foot = rx("^([A-Z][\\w-]+(?: [A-Z][\\w-]+)?) " + Regex.escape(title) + "$", true)
            val name = pages.asSequence().flatMap { it.lines().asSequence() }.mapNotNull { at(foot, clean(it)) }.map { g(it, 1) }
                .firstOrNull { it.lowercase() !in setOf("this", "the", "your") }
            if (name != null) models = if (allCaps(name)) printedTitle(name) else name
        }
        if (models.isEmpty()) {
            val m = at(rx("^([A-Z0-9]+(?:_[A-Za-z0-9]+)*?)_OM_"), first.trim())
            if (m != null) {
                models = g(m, 1).split("_").joinToString(", ")
                if (rx("_\\(U\\)").containsMatchIn(first.take(120))) market = "U.S."
            }
        }
        if (models.isEmpty()) {
            // "BMW 5 SERIES SEDAN." on the cover; a file name such as "COROLLA_U".
            for (line in coverLines) {
                val b = at(rx("^BMW\\s+(.{2,40}?)\\.?$"), line)
                val t = at(rx("^([A-Z][A-Z0-9 -]{2,30})_U$"), line)
                val y = at(rx("^((?:19|20)\\d\\d)\\s+(?:NISSAN|INFINITI)\\s+([A-Z0-9][A-Z0-9 -]{1,40})$"), line)
                if (y != null) { years = g(y, 1); models = printedTitle(g(y, 2)); break }   // "2026 NISSAN ROGUE PLUG-IN HYBRID"
                if (b != null && g(b, 1).any { it.isDigit() }) { models = printedTitle(g(b, 1)); break }
                if (t != null) { models = printedTitle(g(t, 1)); market = "U.S."; break }
            }
        }
        if (running.isNotEmpty()) {
            // GM: "Chevrolet Tahoe/Suburban Owner Manual (GMNA-Localizing-U.S./Canada/Mexico-17744848) - 2024".
            val gm = at(rx("^(\\w+)\\s+(.*?)\\s*(?:Owner'?s?\\s+Manual|Limited\\s+Warranty\\b.*?)\\s+\\((?:GMNA-Localizing-)?([^()]*?)(?:-\\d+)?\\)\\s*-\\s*((?:19|20)\\d\\d)$"), running)
            if (gm != null) {
                if (models.isEmpty()) models = g(gm, 2).split("/").map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
                if (market.isEmpty()) market = g(gm, 3)
                if (years.isEmpty()) years = g(gm, 4)
            }
            val rm = at(rx("^([A-Z0-9][\\w\\-]{1,20})\\s*\\(([^)]*)\\)\\s*([^,]+),"), running)
            if (rm != null) {
                if (models.isEmpty()) models = g(rm, 1)
                if (market.isEmpty()) market = g(rm, 3).trim()
            }
            val em = rx("Edition date:\\s*([^,]+(?:,\\s*\\w+ Printing)?)").find(running)
            if (em != null) edition = g(em, 1).trim()
        }
        val pm = rx("\\bPrinted\\s+(\\d{1,2}/\\d{2})\\b").find(cover)
        if (pm != null && edition.isEmpty()) edition = "Printed ${g(pm, 1)}"
        if (title.isEmpty() && rx("_OM_").containsMatchIn(first.take(200))) { title = "Owner's Manual"; docType = "owners_manual" }
        return Info(
            title = title.ifEmpty { "Document" }, docType = docType, models = models.take(255), years = years,
            market = market.take(128), edition = edition.take(128), identity = (cover.take(1500) + " " + running),
        )
    }

    /** Python's re.split(r"\s{2,}", s) on the raw line, dropping empty pieces. */
    private fun splitWide(s: String): List<String> = s.split(rx("\\s{2,}")).map { it.trim() }.filter { it.isNotEmpty() }

    // ---------------------------------------------------------------- fit
    /** Does the document name this vehicle?  "mismatch" only when it names models or years and this vehicle isn't among them. */
    fun fitCheck(identity: String, models: String, years: String, year: Int?, model: String?): Pair<String, List<Map<String, Any?>>> {
        val rows = ArrayList<Map<String, Any?>>()
        val ident = norm("$identity $models")
        var verdict = "ok"
        if (!model.isNullOrBlank()) {
            val words = model.trim().split(rx("\\s+"))
            val tries = listOf(norm(model), norm(words.take(2).joinToString(" ")))
                .plus(if (words.isNotEmpty() && (rx("\\d").containsMatchIn(words[0]) || words[0].length >= 4)) listOf(norm(words[0])) else emptyList())
            var hit = tries.any { it.isNotEmpty() && ident.contains(it) }
            // A book for a whole BMW series ("5 Series Sedan") is for the 530i, the 540i and the M550i.
            val series = at(rx("^(\\d) Series\\b"), models)
            val sm = at(rx("^M?(\\d)\\d\\d"), model)
            if (series != null && sm != null) hit = g(series, 1) == g(sm, 1)
            val named = models.isNotEmpty()
            rows += mapOf("field" to "Model", "doc" to models.ifEmpty { "Not printed" }, "car" to model, "ok" to if (named) hit else null)
            if (named && !hit) verdict = "mismatch"
            else if (!named && !hit) verdict = "unknown"
        }
        if (year != null && years.isNotEmpty()) {
            val ok = years.split(",").contains(year.toString())
            rows += mapOf("field" to "Year", "doc" to years, "car" to year.toString(), "ok" to ok)
            if (!ok) verdict = "mismatch"
        }
        if (model.isNullOrBlank()) verdict = "unknown"
        return verdict to rows
    }

    // ---------------------------------------------------------------- 2. the schedule's place
    private class Ref(val page: String, val quote: String, val pointsTo: String)

    private fun findReference(pages: List<String>, labels: List<String>, near: Set<Int>): Ref? {
        var best: Pair<Int, Ref>? = null
        for ((i, t) in pages.withIndex()) {
            val text = joinLines(t).replace("“", "\"").replace("”", "\"")
            for (s0 in text.split(rx("(?<=[.!?])\\s+"))) {
                var s = s0
                val book = rx("\\bconsult\\s+(?:the|your)\\s+(Maintenance\\s+Booklet)\\b", true).find(s)   // BMW names it without the word "schedule"
                if (book != null && s.length <= 400) {
                    if (best == null) best = 0 to Ref(labels[i], s.trim().take(400), printedTitle(g(book, 1)))
                    continue
                }
                if (s.length > 400 || !rx("maintenance", true).containsMatchIn(s) || !rx("schedule", true).containsMatchIn(s)) continue
                if (!rx("refer to|available in|see (?:the|your)", true).containsMatchIn(s)) continue
                if (!rx("guide|book|supplement", true).containsMatchIn(s)) continue
                val names = rx("\"([^\"]{3,60}?)[,.]?\"").findAll(s).map { g(it, 1) }.toList()
                var to: String
                if (names.isNotEmpty()) {
                    to = names.joinToString(" or ") { it.trim() }
                } else {
                    val m = rx("(?:the|your)\\s+((?:[a-z]+\\s+){0,2}(?:service book|guide|booklet|supplement))", true).find(s)
                    to = if (m != null) printedTitle(g(m, 1)) else "Another document"
                    to = to.take(1).uppercase() + to.drop(1)
                }
                if (rx("^\\d").containsMatchIn(s)) {
                    val lead = rx("\\b(?:If|For|Refer|See|The|Your|This)\\b").find(s)
                    if (lead != null) s = s.substring(lead.range.first)
                }
                val bare = rx("\"[^\"]*\"").replace(s, "")
                var score = if (rx("maintenance", true).containsMatchIn(bare) && rx("schedule", true).containsMatchIn(bare)) 1 else 0
                if (near.isNotEmpty() && i in near) score += 2
                if (best == null || score > best.first) {
                    best = score to Ref(labels[i], s.trim().take(400), to.take(255))
                }
            }
        }
        return best?.second
    }

    // ---------------------------------------------------------------- 3. lines
    private fun applies(name: String): MutableMap<String, String> {
        val a = LinkedHashMap<String, String>()
        if (rx("\\(AWD\\)").containsMatchIn(name)) a["drivetrain"] = "awd"
        if (rx("four.wheel drive|\\(4WD\\)|equipped with 4WD|4X4", true).containsMatchIn(name)) a["drivetrain"] = "4wd"
        if (rx("two.wheel drive|\\(2WD\\)", true).containsMatchIn(name)) a["drivetrain"] = "2wd"
        if (rx("Hawaii and Puerto Rico only", true).containsMatchIn(name)) a["region"] = "hawaii_pr"
        if (rx("same size front and rear tires", true).containsMatchIn(name)) a["tires"] = "same_size"
        if (rx("\\(Gasoline Engine\\)", true).containsMatchIn(name)) a["fuel"] = "gasoline"
        if (rx("\\(Diesel Engine\\)", true).containsMatchIn(name)) a["fuel"] = "diesel"
        if (rx("if equipped with dipstick", true).containsMatchIn(name)) a["dipstick"] = "yes"
        return a
    }

    private fun actionOf(name: String): String {
        val m = ACTION_RE.find(name)?.takeIf { it.range.first == 0 } ?: return "other"
        val w = g(m, 0).lowercase().replace(WS, "_")
        return when (w) { "visually_inspect" -> "inspect"; "road_test" -> "test"; "fill" -> "refill"; else -> w }
    }

    private fun typeKeyOf(name: String, action: String): String? {
        val low = name.lowercase()
        if (action !in COUNTS_FROM && !(action == "inspect" && rx("brake pads|front and rear brakes").containsMatchIn(low))) return null
        if (action == "replace" && "battery" in low && "key" !in low) return "battery"
        for ((r, key) in TYPE_KEYS) if (r.containsMatchIn(low)) return key
        return null
    }

    /** One schedule line: the name as printed (its applicability brackets moved to the condition), action, rule and type. */
    private fun item(name0: String, rule: Rule, page: String, quote: String, duty: String = "", confidence: String = "stated",
                     applies: Map<String, String> = emptyMap(), notes: String = ""): Item {
        var name = clean(name0).trimEnd(' ', '.', ';', ':')
        name = name.replace(rx("\\s*\\*\\d$"), "")
        val action = actionOf(name)
        val a = applies(name)
        a.putAll(applies)
        if (a.isNotEmpty()) {
            val short = rx("\\s*\\((?:[^()]*?)(?:applies to|AWD|4WD|2WD|Four-wheel drive vehicles|Two-wheel drive vehicles|Gasoline Engine|Diesel Engine|Hawaii and Puerto Rico only|if equipped with dipstick)[^()]*\\)", true)
                .replace(name, "").trim(' ', '.', ';', ':')
            name = rx(",?\\s*if equipped with 4WD", true).replace(short, "").ifEmpty { name }
        }
        val appliesStr = a.toSortedMap().entries.joinToString(";") { "${it.key}=${it.value}" }
        return Item(
            name = name.take(255), action = action, rule = rule, duty = duty, applies = appliesStr, page = page,
            quote = clean(quote).take(300), confidence = confidence, typeKey = typeKeyOf(name, action), notes = notes,
        )
    }

    private fun parsePairs(s: String): Map<String, String> = s.split(";").mapNotNull {
        val i = it.indexOf('=')
        if (i > 0) it.substring(0, i) to it.substring(i + 1) else null
    }.toMap()

    /** Points (months, distance) as one rule: "every" when they repeat evenly, else the listed points. */
    private fun ruleFromPoints(pts0: List<Pair<Int, Long>>, unit: String): Rule {
        val pts = pts0.distinct().sortedWith(compareBy({ it.second }, { it.first }))
        val ds = pts.map { it.second }
        val ms = pts.map { it.first }
        if (pts.size >= 2) {
            val dd = ds.zipWithNext { a, b -> b - a }.toSet()
            val dm = ms.zipWithNext { a, b -> b - a }.toSet()
            if (dd.size == 1 && dm.size == 1) {
                val step = dd.first()
                val mstep = dm.first()
                return Rule("every").also {
                    it.d = step; it.m = mstep; it.u = unit
                    if (ds[0] != step || ms[0] != mstep) { it.fd = ds[0]; it.fm = ms[0] }
                }
            }
        }
        return Rule("points").also { it.dl = ds; it.ml = ms; it.u = unit }
    }

    /** Lexus / Toyota guides: one checklist per "N Months or N Miles" point. */
    private fun readCharts(pages: List<String>, labels: List<String>): List<Item> {
        class Found(val name: String, val duty: String, val page: String, val quote: String, val notes: String) {
            val points = ArrayList<Pair<Int, Long>>()
        }
        class Cur(var name: String, val duty: String)
        val found = LinkedHashMap<Pair<String, String>, Found>()
        var unit = "mi"
        var anyChart = false
        var specialNote = ""
        fun add(name: String, duty: String, point: Pair<Int, Long>, page: String, quote: String, notes: String = "") {
            val key = norm(name) to duty
            val f = found.getOrPut(key) { Found(name, duty, page, quote, notes) }
            f.points.add(point)
        }
        for ((i, t) in pages.withIndex()) {
            val lines = (t).lines().map { it.trimEnd() }
            val allHeads = lines.mapIndexedNotNull { k, x -> at(CHART_RE, x.trim())?.let { k to it } }
            // A heading repeated further down the page is a running header: the later one is the chart's.
            val heads = allHeads.filterIndexed { j, (_, m) ->
                allHeads.drop(j + 1).none { (_, m2) -> g(m2, 1) == g(m, 1) && g(m2, 2) == g(m, 2) }
            }
            if (heads.isEmpty()) continue
            // Most guides print a chart's heading after its lines; some (2015 RC 350) print it first.
            val firstBox = lines.indexOfFirst { it.trim().startsWith("❑") }.let { if (it < 0) lines.size else it }
            val headingFirst = heads[0].first < firstBox
            anyChart = true
            unit = unitOf(g(heads[0].second, 3))
            var start = 0
            for ((h, pair) in heads.withIndex()) {
                val (k, m) = pair
                var seg: List<String>
                if (headingFirst) {
                    seg = lines.subList(k + 1, if (h + 1 < heads.size) heads[h + 1].first else lines.size)
                } else {
                    seg = lines.subList(start, k)
                    // The second column of a one-chart page comes after the heading: it is the normal list again.
                    if (h == heads.size - 1) seg = lines.subList(start, k) + listOf("__RESET__") + lines.drop(k + 1)
                }
                val point = g(m, 1).toInt() to n(g(m, 2))
                val heading = clean(lines[k])
                var duty = ""
                var prefix = ""
                var cur: Cur? = null
                val items = ArrayList<Cur>()
                for (raw in seg) {
                    val s = clean(raw)
                    if (s.isEmpty()) continue
                    if (s == "__RESET__") { duty = ""; cur = null; continue }
                    if (s.startsWith("❑")) {
                        val body = clean(s.trimStart('❑', ' '))
                        if (at(rx("inspect the following:?$", true), body) != null) {
                            prefix = "Inspect"; cur = null; continue
                        }
                        prefix = ""
                        cur = Cur(body, duty); items.add(cur)
                        continue
                    }
                    if (s.startsWith("__")) {
                        // An "Inspect the following" sub-list never belongs to a special-condition block: when one
                        // follows that block's heading, the text has moved on to the chart's second column.
                        duty = ""
                        val body = clean(s.trimStart('_', ' '))
                        cur = Cur("${prefix.ifEmpty { "Inspect" }} ${body.take(1).lowercase()}${body.drop(1)}", "")
                        items.add(cur)
                        continue
                    }
                    val cond = CONDITION_HEAD.firstOrNull { at(it.second, s) != null }?.first
                    if (cond != null && s.endsWith(":")) { duty = cond; cur = null; continue }
                    if (at(rx("^(note:|if you drive|perform these|special operating|date:|\\d+ this service|\\d+$)", true), s) != null) { cur = null; continue }
                    val c = cur
                    if (c != null && (raw.startsWith(" ") || at(rx("^[a-z(]"), s) != null)) { c.name = clean(c.name + " " + s); continue }
                    cur = null
                }
                val marks = footnoteTexts(seg)
                for (cu in items) {
                    val mk = rx("(?<=[a-z)])(\\d)$").find(cu.name)
                    val note = if (mk != null) marks[g(mk, 1)] ?: "" else ""
                    val name = if (mk != null) cu.name.substring(0, mk.range.first) else cu.name
                    add(name, cu.duty, point, labels[i], "$heading: $name", notes = note)
                }
                val text = joinLines(seg.joinToString("\n"))
                val note = rx("Note: (If 0W-20 oil was not used[^.]*|If you drive primarily[^.]*)\\.").find(text)
                if (note != null && rx("replace the engine oil", true).containsMatchIn(g(note, 1))) {
                    if (specialNote.isEmpty() || note.value.contains("0W-20")) specialNote = note.value
                }
                start = k + 1
            }
        }
        if (!anyChart) return emptyList()
        val out = ArrayList<Item>()
        for (f in found.values) {
            out += item(f.name, ruleFromPoints(f.points, unit), f.page, f.quote, duty = f.duty, notes = f.notes)
        }
        if (specialNote.isNotEmpty()) {
            // "If you drive primarily under any of the conditions noted, you should replace the engine oil and oil filter every
            // six months or 5,000 miles" (Lexus p. 44); the charts repeat it as a note.
            for ((i, t) in pages.withIndex()) {
                val j = joinLines(t)
                val m = rx("replace the engine oil and oil filter every (\\w+) (months?|years?) or $NUM\\s*$UNIT", true).find(j) ?: continue
                val st = rfindIn(j, ". ", m.range.first)
                val end = j.indexOf(".", m.range.last + 1)
                val quote = j.substring(if (st >= 0) st + 2 else 0, if (end >= 0) end + 1 else j.length)
                out += item("Replace engine oil and oil filter", Rule("every").also {
                    it.d = n(g(m, 3)); it.m = months(g(m, 1), g(m, 2)); it.u = unitOf(g(m, 4))
                }, labels[i], quote, duty = "special", notes = if (specialNote.contains("0W-20")) specialNote else "")
                break
            }
        }
        return out
    }

    /** Python's str.rfind(sub, 0, end): the last start index where sub lies entirely before [end]. */
    private fun rfindIn(s: String, sub: String, end: Int): Int {
        var k = minOf(end - sub.length, s.length - sub.length)
        while (k >= 0) { if (s.regionMatches(k, sub, 0, sub.length)) return k; k-- }
        return -1
    }

    private fun footnoteTexts(lines: List<String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val clean = lines.map { clean(it) }
        for ((k, x) in clean.withIndex()) {
            val m = rx("(\\d)\\s*(.*)").matchEntire(x) ?: continue
            val text = g(m, 2).ifEmpty { if (k + 1 < clean.size) clean[k + 1] else "" }
            if (at(rx("(Required under|After initial)"), text) != null) out[g(m, 1)] = text.split(".")[0] + "."
        }
        return out
    }

    private val PREV_NUM = rx("^\\*?\\d+:")
    private val AT_OIL = rx("^at every oil change interval", true)
    private val OTHER_MAINT = rx("^other maintenance items", true)
    private val OTHER_MAINT2 = rx("^other maintenance", true)
    private val STAR_OR_DIGIT = rx("^(\\*+|\\d)$")
    private val SEVERE_TURBO = rx("^(severe|turbo|non turbo)\\b", true)
    private val CHECK_EVERY = rx("^Check every (\\w+)?\\s*(months?)$")
    private val CAP_START = rx("^[A-Z]")
    private val INSPECT_FREQ = rx("^inspect frequently", true)
    private val NOT_HEADS = rx("these maintenance items|the services shown|the following|extra maintenance", true)
    private val RESET_START = rx("^reset\\b", true)
    private val CONT_START = rx("^[a-z(]")
    private val OR_AS = rx("^(?:or|as required)\\b")

    /** The lines that continue the previous line (lower case, not "or ..."). */
    private fun contCount(lines: List<String>): Int {
        var k = 0
        for (y in lines) {
            if (at(CONT_START, y) != null && at(OR_AS, y) == null) k++ else break
        }
        return k
    }

    private fun slug(s: String): String = s.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(40)

    /** Owner's manual tables and lists (Ford, Honda). */
    // GM: "Every 36 000 km (22,500 mi)" / "Every Five Years" on a line of its own, then the jobs due as bullets.
    private val HEADED_RE = rx("^(.*?)\\s*\\bEvery\\s+(?:([\\d ]{4,9})\\s*km\\s*\\(([\\d,]{4,8})\\s*mi\\)|(\\w+)\\s+(years?|months?))$", true)

    /** Maintenance printed as an interval heading with bulleted jobs under it.  Only when at least three such headings are found. */
    private fun readHeaded(pages: List<String>, labels: List<String>): Pair<List<Item>, List<Int>> {
        class Job(var text: String, val rule: Rule, val duty: String, val page: String, val quote: String)
        var heads = 0
        val region = ArrayList<Int>()
        var duty = ""
        var rule = Rule("every")
        var quote = ""
        val jobs = ArrayList<Job>()
        var open = false
        val common = HashMap<String, Int>()
        for (t in pages) for (x in t.lines().map { clean(it) }.toSet()) if (x.length > 15) common[x] = (common[x] ?: 0) + 1
        for ((i, t) in pages.withIndex()) {
            val lines = t.lines().map { clean(it) }.filter { it.isNotEmpty() && (common[it] ?: 0) < maxOf(3, pages.size / 4) }
            var k = 0
            while (k < lines.size) {
                var line = lines[k]
                if (rx("\\bevery$", true).containsMatchIn(line) && k + 1 < lines.size && at(rx("^\\d"), lines[k + 1]) != null) { line = "$line ${lines[k + 1]}"; k++ }
                k++
                if (at(rx("^(?:.*[-–—]\\s*)?normal service$", true), line) != null) { duty = ""; open = false; continue }
                if (at(rx("^(?:.*[-–—]\\s*)?severe service$", true), line) != null) { duty = "severe"; open = false; continue }
                if (at(rx("^owner checks and services$", true), line) != null) { duty = ""; open = false; continue }
                val bullet = line.startsWith("•")
                val m = if (bullet) null else at(HEADED_RE, line)
                if (m != null) {
                    val every = gOrNull(m, 4)?.let { months(it, g(m, 5)) }
                    rule = when {
                        gOrNull(m, 3) != null -> Rule("every").also { it.d = n(g(m, 3)); it.u = "mi" }
                        every != null -> Rule("every").also { it.m = every }
                        else -> continue
                    }
                    heads++
                    open = true; quote = line
                    if (i !in region) region.add(i)
                    if (at(rx("^tire rotation\\b", true), g(m, 1)) != null) jobs.add(Job("Rotate tires.", rule, duty, labels[i], quote))
                    continue
                }
                if (!open) continue
                val words = rx("[A-Za-z-]{4,}").findAll(line).map { it.value }.toList()
                if (!bullet && words.isNotEmpty() && line.none { it in ".,;:" } && line.length < 60 && line.split(" ").size > 1 &&
                    words.all { it[0].isUpperCase() } && jobs.isNotEmpty() && jobs.last().text.endsWith(".")) {
                    open = false      // the next heading: its bullets aren't due at this interval
                    continue
                }
                if (bullet) jobs.add(Job(line.trimStart('•', ' '), rule, duty, labels[i], quote))
                else if (jobs.isNotEmpty() && jobs.last().quote == quote && !(line.length < 60 && at(rx("^.{0,40}\\b\\d{1,3}$"), line) != null && isTitle(line)))
                    jobs.last().text += " $line"
            }
        }
        if (heads < 3) return emptyList<Item>() to emptyList()
        val out = ArrayList<Item>()
        for (j in jobs) {
            var r = j.rule.copy()
            val shown = at(rx("^When the .{3,60}? message displays, the (.+?) should be (replaced|changed)\\b", true), j.text)
            val oil = rx("\\bchange engine oil and filter\\b", true).containsMatchIn(j.text)
            val first = j.text.split(rx("\\.(?:\\s|$)"))[0]
            var notes = ""
            var name: String
            if (shown != null) {
                name = (if (g(shown, 2).lowercase() == "replaced") "Replace " else "Change ") + g(shown, 1)
                r = Rule("monitor")
            } else if (oil) {
                name = "Change engine oil and filter"
                val every = r.d
                r = Rule("monitor").also { it.d = every; it.u = "mi"; if (rx("at least once a year", true).containsMatchIn(j.text)) it.m = 12 }
                notes = "$first."
            } else if (at(ACTION_RE, first) != null) {
                name = first
                val also = rx("\\bOr every (\\w+) (months?|years?), whichever\\b", true).find(j.text)
                if (also != null) months(g(also, 1), g(also, 2))?.let { r.m = it }
            } else continue
            name = rx("\\s+every \\w+ years?$", true).replace(name, "")
            out += item(name, r, j.page, "${j.quote}: ${j.text}", duty = j.duty, notes = notes)
        }
        return out to region
    }

    // Nissan: "7,500 miles/(12,000 km)/" "6 months" heads the jobs due then, split into "Standard maintenance" and what
    // "Severe use maintenance" adds, each as "Inspections:" and "Essential:" bullets (which come out of the PDF as "z").
    private val POINT_RE = rx("^([\\d,]{4,7})\\s+miles/\\s*\\([\\d,]+\\s*km\\)\\s*/\\s*(\\d{1,3})\\s+months$", true)
    private val SMALL_WORDS_RE = rx("\\b(In-cabin|Front|Rear|Brake|Steering|Axle|Drive|Emergency|Fuel|Exhaust|Coolant|High|Evaporative|Intake|Air)\\b")

    /** Maintenance printed as one list of jobs per mileage.  Only when at least three such headings are found. */
    private fun readPoints(pages: List<String>, labels: List<String>): Pair<List<Item>, List<Int>> {
        class Job(var text: String, val duty: String, val page: String, val kind: String)
        class Head(val at: Pair<Int, Long>, val title: String) { val jobs = ArrayList<Job>(); val notes = HashMap<String, String>() }
        class Found(val name: String, val page: String, val quote: String) { val points = ArrayList<Pair<Int, Long>>(); var note = "" }
        val region = ArrayList<Int>()
        val heads = ArrayList<Head>()
        var duty = ""
        var kind = ""
        for ((i, t) in pages.withIndex()) {
            val lines = t.lines().map { clean(it) }.filter { it.isNotEmpty() }
            var cur: Job? = null
            var note = ""
            var k = 0
            while (k < lines.size) {
                val line = lines[k]
                k++
                var m = at(POINT_RE, line)
                if (m == null && k < lines.size && at(rx("^[\\d,]{4,7}\\s+miles/", true), line) != null) {
                    m = at(POINT_RE, "$line ${lines[k]}")
                    if (m != null) k++
                }
                if (m != null) {
                    heads.add(Head(g(m, 2).toInt() to n(g(m, 1)), "${g(m, 1)} miles / ${g(m, 2)} months"))
                    duty = ""; kind = ""; cur = null; note = ""
                    if (i !in region) region.add(i)
                    continue
                }
                if (heads.isEmpty() || i > region.last() + 1) continue
                val h = heads.last()
                val c = cur
                if (at(rx("^(?:standard|severe use) maintenance:?$", true), line) != null) {
                    duty = if (line.lowercase().startsWith("severe")) "severe" else ""
                    kind = ""; cur = null; note = ""
                } else if (at(rx("^(?:inspections|essential):$", true), line) != null) {
                    kind = line.trimEnd(':').lowercase(); cur = null; note = ""
                } else if (kind.isNotEmpty() && at(rx("^(?:z|•)\\s+\\S"), line) != null) {
                    cur = Job(line.substring(1).trim(), duty, labels[i], kind); note = ""
                    h.jobs.add(cur)
                    if (i !in region) region.add(i)
                } else if (at(rx("^\\(\\d\\)\\s"), line) != null) {
                    cur = null; note = line.substring(1, 2)
                    h.notes[note] = line.substring(3).trim()
                } else if (at(rx("^\\*\\s"), line) != null || at(rx("^(?:note|additional information)\\b", true), line) != null) {
                    cur = null; note = ""
                } else if (note.isNotEmpty()) {
                    h.notes[note] = h.notes[note] + " " + line
                } else if (c != null && c.text.length < 80) {
                    c.text = (if (rx("[a-z]-$").containsMatchIn(c.text)) c.text.dropLast(1) else c.text + " ") + line
                }
            }
        }
        if (heads.size < 3) return emptyList<Item>() to emptyList()
        val found = LinkedHashMap<Pair<String, String>, Found>()
        for (h in heads) for (j in h.jobs) {
            val marks = rx("\\((\\d)\\)").findAll(j.text).map { g(it, 1) }.toList()
            var name = clean(rx("\\s*\\(\\d\\)|\\*").replace(j.text, ""))
            if (at(rx("^tire rotation$", true), name) != null) name = "Rotate tires"
            else if (j.kind == "inspections" && at(ACTION_RE, name) == null) name = "Inspect $name"
            name = SMALL_WORDS_RE.replace(name) { it.value.lowercase() }
            val f = found.getOrPut(norm(name) to j.duty) { Found(name, j.page, "${h.title}: $name") }
            f.points.add(h.at)
            if (f.note.isEmpty()) f.note = marks.joinToString(" ") { h.notes[it] ?: "" }.trim()
        }
        val out = ArrayList<Item>()
        for ((key, f) in found) {
            var points: List<Pair<Int, Long>> = f.points
            val standard = if (key.second.isNotEmpty()) found[key.first to ""] else null
            if (standard != null) {
                // The severe list only adds to the standard one, so a job on both is due at the points of both.
                points = points + standard.points
                if (points.toSet() == standard.points.toSet()) continue
            }
            var rule = ruleFromPoints(points, "mi")
            val ms = points.map { it.first }.distinct().sorted()
            val ds = points.map { it.second }.distinct().sorted()
            val then = rx("After first replacement, replace every ([\\d,]+) miles \\([\\d,]+ km\\) or (\\d+) months", true).find(f.note)
            if (then != null) {
                rule = Rule("every").also { it.d = n(g(then, 1)); it.m = g(then, 2).toInt(); it.u = "mi"; it.fd = ds[0]; it.fm = ms[0] }
            } else if (rx("\\bbased on mileage only\\b", true).containsMatchIn(f.note)) {
                rule = Rule("every").also { it.d = ds[0]; it.u = "mi" }
            } else if (rx("\\bbased on the number of months\\b", true).containsMatchIn(f.note) && ms.size >= 2) {
                val step = ms.zipWithNext { a, b -> b - a }.min()
                rule = Rule("every").also { it.m = step; if (ms[0] != step) it.fm = ms[0] }
            }
            out += item(f.name, rule, f.page, f.quote, duty = key.second, notes = f.note)
        }
        for (i in region.last() until minOf(region.last() + 2, pages.size)) {
            val m = rx("\\bReplace the ([\\w ]{3,50}?) every ([\\d,]+)\\s*miles\\s*\\([\\d,]+\\s*km\\) or (\\d+)\\s+months\\.", true).find(joinLines(pages[i])) ?: continue
            val what = g(m, 1).take(1).lowercase() + g(m, 1).drop(1)
            out += item("Replace $what", Rule("every").also { it.d = n(g(m, 2)); it.m = g(m, 3).toInt(); it.u = "mi" }, labels[i], m.value)
            break
        }
        val before = (maxOf(0, region[0] - 2) until region[0]).filter { rx("severe operating conditions", true).containsMatchIn(joinLines(pages[it])) }
        return out to (before + region)
    }

    // Kia and Hyundai: "7,500 miles (12,000 km) or 6 months" heads the jobs due then, one box each.  A job can print its own
    // interval, one for each engine ("Replace engine oil and filter - MPI/GDI Engine : Every 7,500 miles or 12 months - Turbo GDI
    // Engine : At first, replace at 3,000 miles or 6 months, after that, every 5,000 miles or 6 months").  A list that runs into the
    // next column or page ends with "(Continued)", and so does the place it goes on from.
    private val LIST_RE = rx("^([\\d,]{4,7})\\s*(miles|km)\\s*\\([\\d,]+\\s*(?:km|miles)\\)\\s*or\\s*(\\d{1,3})\\s+months$", true)
    private const val PAIR = "$NUM\\s*$UNIT(?:\\s*\\([^)]*\\))?\\s*(?:or|/)\\s*(\\d{1,3})\\s*months?"
    private val OWN_FIRST_RE = rx("\\bfirst\\b[^\\d]{0,60}$PAIR\\.?,?\\s*after(?:\\s+that)?,?\\s*every\\s+$PAIR", true)
    private val OWN_EVERY_RE = rx("\\bevery\\s+$PAIR", true)
    private val ENGINE_WORD_RE = rx("\\b(?:T-?GDI|GDI|MPI|turbo|engine|hybrid|diesel|gasoline|V6|V8|\\d\\.\\d\\s?L?)\\b", true)
    private val TURBO_RE = rx("\\bturbo|\\bT-?GDI\\b", true)
    private val JOB_BOX_RE = rx("^[❑❒❏□☐•]\\s*(?=[A-Za-z])")
    private val SEVERE_PAGE_RE = rx("\\bsevere\\s+(?:usage|driving)\\s+conditions?\\b", true)
    private val SEVERE_ROW_RE = rx("\\s([RI])\\s+((?i:more\\s+frequently|every\\s+[\\d,]+\\s*(?:miles|km)(?:\\s*\\([^)]*\\))?(?:\\s*or\\s*\\d+\\s*months)?))\\s+([A-Z](?:\\s*,\\s*[A-Z])*)(?![A-Za-z])")
    private val SEVERE_EVERY_RE = rx("^every\\s+$NUM\\s*$UNIT(?:\\s*\\([^)]*\\))?(?:\\s*or\\s*(\\d+)\\s*months)?", true)
    private val CONDITION_LINE_RE = rx("^([A-Z])\\s?[-:]\\s?(\\S.*)$")
    private val CONDITION_CUT_RE = rx("\\bcondition\\s|\\(continued\\)", true)
    private val BRACKETS_RE = rx("\\s*\\(([^)]*)\\)")
    private val SPLIT_END_RE = rx("[a-z]-$")
    private val SCHEDULE_HEAD_RE = rx("\\bmaintenance schedule\\b", true)
    private val CONTINUED_RE = rx("^\\(continued\\)$", true)
    private val NONE_DUE_RE = rx("^no check,? no service required", true)
    private val STAR_NOTE_RE = rx("^\\*\\s?(\\d)\\s?[:.]\\s*")
    private val STAR_MARK_RE = rx("\\*\\s?(\\d)")
    private val OTHER_MARK_RE = rx("^[❈※]")
    private val OWN_START_RE = rx("\\s*\\((?:every|first)\\b.*$", true)

    private fun allCaps(s: String): Boolean = s.any { it.isUpperCase() } && s.none { it.isLowerCase() }
    private fun lowerFirst(s: String): String = s.take(1).lowercase() + s.drop(1)

    /** A line added to the text it goes on from: a word split at the end of the line is joined again. */
    private fun goOn(text: String, line: String): String = if (SPLIT_END_RE.containsMatchIn(text)) text.dropLast(1) + line else "$text $line"

    /** A long footnote's first whole sentences. */
    private fun whole(note: String): String = if (note.length <= 300) note else note.substring(0, rfindIn(note, ". ", 300) + 1).ifEmpty { note.take(300) }

    /** The interval a job prints for itself. */
    private fun ownRule(text: String): Rule? {
        OWN_FIRST_RE.find(text)?.let { m ->
            return Rule("every").also {
                it.d = n(g(m, 4)); it.m = g(m, 6).toInt(); it.u = unitOf(g(m, 5))
                if (n(g(m, 1)) != it.d || g(m, 3).toInt() != it.m) { it.fd = n(g(m, 1)); it.fm = g(m, 3).toInt() }
            }
        }
        val m = OWN_EVERY_RE.find(text) ?: return null
        return Rule("every").also { it.d = n(g(m, 1)); it.m = g(m, 3).toInt(); it.u = unitOf(g(m, 2)) }
    }

    /** (months, distance) points as a rule; months are 0 when the chart gives none. */
    private fun pointsRule(points: List<Pair<Int, Long>>, unit: String): Rule {
        if (points.any { it.first != 0 }) return ruleFromPoints(points, unit)
        val ds = points.map { it.second }.distinct().sorted()
        val steps = (listOf(0L) + ds).zipWithNext { a, b -> b - a }.toSet()
        return if (ds.size > 1 && steps.size == 1) Rule("every").also { it.d = ds[0]; it.u = unit }
        else Rule("points").also { it.dl = ds; it.u = unit }
    }

    private class SevereJob(val name: String, val engine: String, val rule: Rule?, val page: String, val quote: String, val note: String)

    /** The jobs of a list or chart, each with the points it is due at or the interval it prints. */
    private class Jobs {
        class Found(val name: String, val engine: String, var rule: Rule?, val page: String, val quote: String, val note: String) { val points = ArrayList<Pair<Int, Long>>() }
        private val found = LinkedHashMap<Pair<String, String>, Found>()

        fun add(name0: String, engine: String, points: List<Pair<Int, Long>>, rule: Rule?, page: String, quote: String, note0: String) {
            val note = if (rx("\\(if equipped\\)|\\*\\*", true).containsMatchIn(name0)) "$note0 If equipped.".trim() else note0
            val name = clean(rx("\\s*\\((?:if equipped|for [^)]*)\\)|\\*+", true).replace(name0, "")).trimEnd(' ', '.', ',', ';')
            val f = found.getOrPut(norm(name) to engine) { Found(name, engine, null, page, quote, note) }
            f.points += points
            if (f.rule == null) f.rule = rule
        }

        fun items(unit: String, severe: List<SevereJob>): List<Item> {
            val out = ArrayList<Item>()
            val turbo = found.keys.filter { TURBO_RE.containsMatchIn(it.second) }.map { it.first }.toSet()
            fun one(f: Found, rule: Rule, s: SevereJob? = null): Item {
                var name = f.name
                val applies = LinkedHashMap<String, String>()
                if (TURBO_RE.containsMatchIn(f.engine)) applies["turbo"] = "yes"
                else if (f.engine.isNotEmpty() && norm(name) in turbo) applies["turbo"] = "no"
                else if (f.engine.isNotEmpty()) name = "$name (${f.engine})"
                return item(name, rule.copy(), s?.page ?: f.page, s?.quote ?: f.quote, duty = if (s != null) "severe" else "", applies = applies, notes = s?.note ?: f.note)
            }
            // The same job for two engines that count as one here ("MPI/GDI" with its own interval, "GDI" at one point of it).
            val merged = LinkedHashMap<Pair<String, String>, Found>()
            for ((k, f) in found) {
                val (key, engine) = k
                val side = if (engine.isNotEmpty() && key in turbo) (if (TURBO_RE.containsMatchIn(engine)) "yes" else "no") else engine
                val have = merged[key to side]
                if (have != null) { have.points += f.points; if (have.rule == null) have.rule = f.rule }
                else merged[key to side] = f
            }
            for (f in merged.values) {
                val rule = f.rule ?: pointsRule(f.points, unit).also { f.rule = it }
                out += one(f, rule)
            }
            for (s in severe) {
                var like = merged.filterKeys { it.first.startsWith(norm(s.name)) }.values.toList()
                if (s.engine.isNotEmpty()) like = like.filter { TURBO_RE.containsMatchIn(it.engine) == TURBO_RE.containsMatchIn(s.engine) }
                val named = Found(s.name, s.engine, null, s.page, s.quote, s.note)
                if (s.rule != null) { out += one(like.firstOrNull() ?: named, s.rule, s); continue }
                // "More frequently": the everyday interval stays, with what the book says about it.
                for (f in like.ifEmpty { listOf(named) }) out += one(f, f.rule ?: Rule("note"), s)
            }
            return out
        }
    }

    /** "ENGINE OIL AND FILTER (Turbo GDI)  R  EVERY 3,000 MILES (5,000 KM) OR 3 MONTHS  A, B, C": what severe use changes. */
    private fun severeTable(pages: List<String>, labels: List<String>, near: IntRange, noneDue: List<String>): Pair<List<SevereJob>, List<Int>> {
        class Row(val name: String, val m: MatchResult, val page: Int)
        val rows = ArrayList<Row>()
        val used = ArrayList<Int>()
        val letters = HashMap<String, String>()
        for (i in near) {
            if (i >= pages.size || !SEVERE_PAGE_RE.containsMatchIn(clean(pages[i]))) continue
            var cur = ""
            for (line in pages[i].lines().map { clean(it) }) {
                val m = at(CONDITION_LINE_RE, line)
                if (m != null) { cur = g(m, 1); letters[cur] = g(m, 2) }
                else if (line.isEmpty() || at(rx("^maintenance\\s+item\\b", true), line) != null) cur = ""
                else if (cur.isNotEmpty()) letters[cur] = goOn(letters.getValue(cur), line)
            }
            val text = joinLines(pages[i])
            var from = 0
            for (m in SEVERE_ROW_RE.findAll(text)) {
                val name = text.substring(from, m.range.first).split(CONDITION_CUT_RE).last().trim()
                from = m.range.last + 1
                if (name.length in 3..120) { rows += Row(name, m, i); if (i !in used) used += i }
            }
        }
        val out = rows.map { r ->
            val engine = BRACKETS_RE.findAll(r.name).map { g(it, 1) }.firstOrNull { ENGINE_WORD_RE.containsMatchIn(it) } ?: ""
            var name = BRACKETS_RE.replace(r.name, "")
            if (allCaps(name)) name = name.lowercase()
            val rule = at(SEVERE_EVERY_RE, g(r.m, 2))?.let { e ->
                Rule("every").also { it.d = n(g(e, 1)); it.u = unitOf(g(e, 2)); if (g(e, 3).isNotEmpty()) it.m = g(e, 3).toInt() }
            }
            val which = Regex("[A-Z]").findAll(g(r.m, 3)).map { it.value }.toList()
            val said = which.mapNotNull { letters[it] }.joinToString("; ")
            val whenUsed = "Severe use ${which.joinToString(", ")}" + (if (said.isNotEmpty() && said.length <= 160) ": $said." else " (listed on ${labels[used.last()]}).")
            var note = if (rule != null) whenUsed else "More often than this in severe use; the manual gives no interval. $whenUsed"
            if (noneDue.any { norm(it) == norm(name) }) note += " In normal use: no check or service required."
            val verb = if (g(r.m, 1) == "R") "Replace" else "Inspect"
            SevereJob("$verb ${lowerFirst(name)}", engine, rule, labels[r.page], "$name: ${r.m.value.trim()}", note)
        }
        return out to used
    }

    /** Maintenance printed as one list of boxed jobs per "N miles (N km) or N months".  Only when at least three such headings are found. */
    private fun readLists(pages: List<String>, labels: List<String>): Pair<List<Item>, List<Int>> {
        class Group(val at: Pair<Int, Long>?, val title: String)      // at: null for "No check, no service required"
        class Job(var text: String, val at: Pair<Int, Long>, val title: String, val page: String)
        val heads = HashSet<Long>()
        val region = ArrayList<Int>()
        val raw = ArrayList<Job>()
        val notes = HashMap<String, String>()
        val noneDue = ArrayList<String>()
        var unit = "mi"
        var cur: Group? = null          // the list being read
        var waiting: Group? = null      // a list that said "(Continued)" and hasn't gone on yet
        for ((i, t) in pages.withIndex()) {
            val lines = t.lines().map { clean(it) }.filter { it.isNotEmpty() }
            val starts = lines.any { at(LIST_RE, it) != null }
            if (!starts && !(region.isNotEmpty() && i <= region.last() + 1 && waiting != null)) {
                cur = null
                if (!SCHEDULE_HEAD_RE.containsMatchIn(lines.take(6).joinToString(" "))) continue
            }
            var job: Job? = null
            var note = ""
            for (line in lines) {
                val m = at(LIST_RE, line)
                val star = at(STAR_NOTE_RE, line)
                val c = cur
                val j = job
                if (m != null) {
                    cur = Group(g(m, 3).toInt() to n(g(m, 1)), line); job = null; note = ""
                    unit = unitOf(g(m, 2))
                    heads += n(g(m, 1))
                    if (i !in region) region += i
                } else if (at(CONTINUED_RE, line) != null) {
                    if (waiting != null) { cur = waiting; waiting = null } else waiting = cur
                    job = null; note = ""
                    if (i !in region) region += i
                } else if (at(NONE_DUE_RE, line) != null) {
                    cur = Group(null, ""); job = null; note = ""
                } else if (star != null) {
                    job = null; note = g(star, 1)
                    notes[note] = line.substring(star.range.last + 1)
                } else if (at(JOB_BOX_RE, line) != null) {
                    note = ""; job = null
                    val body = JOB_BOX_RE.replace(line, "")
                    if (c != null && c.at == null) noneDue += BRACKETS_RE.replace(body, "")
                    else if (c != null) { job = Job(body, c.at!!, c.title, labels[i]); raw += job }
                } else if (at(OTHER_MARK_RE, line) != null || SCHEDULE_HEAD_RE.containsMatchIn(line)) {
                    job = null; note = ""
                } else if (j != null && j.text.length < 600) j.text = goOn(j.text, line)
                else if (note.isNotEmpty() && notes.getValue(note).length < 900) notes[note] = goOn(notes.getValue(note), line)
            }
        }
        if (heads.size < 3) return emptyList<Item>() to emptyList()
        val jobs = Jobs()
        for (j in raw) {
            val marks = STAR_MARK_RE.findAll(j.text).map { g(it, 1) }.toList()
            val parts = clean(STAR_MARK_RE.replace(j.text, " ")).split(rx("\\s+-\\s+"))
            var name = OWN_START_RE.replace(parts[0], "")
            var engines = parts.drop(1).filter { ENGINE_WORD_RE.containsMatchIn(it) }
            if (engines.size != parts.size - 1) { name = OWN_START_RE.replace(parts.joinToString(" - "), ""); engines = emptyList() }
            val note = marks.mapNotNull { notes[it] }.joinToString(" ") { whole(it) }
            for (p in engines.ifEmpty { listOf("") }) {
                val engine = rx("\\s+engines?$", true).replace(p.split(rx("\\s*[:(]"))[0].trim(), "")
                jobs.add(name, engine, listOf(j.at), ownRule(p.ifEmpty { parts[0] }), j.page, "${j.title}: ${j.text}", note)
            }
        }
        val (severe, more) = severeTable(pages, labels, region[0]..region.last() + 3, noneDue)
        val before = (maxOf(0, region[0] - 2) until region[0]).filter { rx("maintenance\\s+(?:under|schedule|service)", true).containsMatchIn(joinLines(pages[it])) }
        return jobs.items(unit, severe) to before + region + more.filter { it !in region }
    }

    // A chart of letters: "15,000 miles A B C D" on each row, and what each letter stands for ("D Replace — Climate control air filter**").
    private val LETTER_ROW_RE = rx("^([\\d,]{4,7})\\s*(miles|km)((?:\\s+[A-Z])+)$", true)
    private val LETTER_JOB_RE = rx("^(?:([A-Z])\\s+)?(Inspect|Replace|Perform|Check|Clean|Lubricate|Adjust|Change|Rotate)\\s?\\*?\\s*(?:[-—]\\s*(.*))?$")
    private val GLUED_MARK_RE = rx("(?<=[a-z)*])(\\d(?:,\\d)*)(?=[\\s,;)(]|$)")
    private val LETTER_NOTE_RE = rx("^(\\d)\\s+(\\S.*)$")
    private val MONTHLY_RE = rx("^((?:check|inspect)\\s.{3,60}?)\\s+once\\s+a\\s+month\\b", true)

    /** Maintenance printed as a chart with letters for the jobs.  Only when at least four rows and what their letters mean are found. */
    private fun readLetters(pages: List<String>, labels: List<String>): Pair<List<Item>, List<Int>> {
        class Entry(val letter: String, val verb: String, var text: String)
        for ((i, t) in pages.withIndex()) {
            val lines = t.lines().map { clean(it) }.filter { it.isNotEmpty() }
            val rows = lines.mapNotNull { at(LETTER_ROW_RE, it) }
            if (rows.size < 4) continue
            val due = LinkedHashMap<String, MutableList<Pair<Int, Long>>>()
            for (m in rows) for (letter in g(m, 3).trim().split(WS)) due.getOrPut(letter) { ArrayList() }.add(0 to n(g(m, 1)))
            val unit = unitOf(g(rows[0], 2))
            val legend = ArrayList<Entry>()
            val notes = HashMap<String, String>()
            val extra = ArrayList<Item>()
            var letter = ""
            var open = false
            var note = ""
            for (line in lines) {
                val m = at(LETTER_JOB_RE, line)
                if (m != null && (g(m, 1).isNotEmpty() || letter.isNotEmpty())) {
                    letter = g(m, 1).ifEmpty { letter }
                    legend += Entry(letter, g(m, 2), g(m, 3))
                    open = true; note = ""
                    continue
                }
                val nm = at(LETTER_NOTE_RE, line)
                val monthly = at(MONTHLY_RE, line)
                if (at(LETTER_ROW_RE, line) != null || line.startsWith("* ") || line.startsWith("** ")) {
                    letter = ""; open = false; note = ""
                } else if (monthly != null) {
                    extra += item(g(monthly, 1), Rule("every").also { it.m = 1 }, labels[i], line)
                    letter = ""; open = false; note = ""
                } else if (nm != null && (!open || g(nm, 1) == "1")) {
                    letter = ""; open = false; note = g(nm, 1)
                    notes[note] = g(nm, 2)
                } else if (open) legend.last().let { it.text = "${it.text} ${rx("^[-—]\\s*").replace(line, "")}".trim() }
                else if (note.isNotEmpty() && !(notes.getValue(note).endsWith(".") && at(rx("^(?:See|Warranty|Call|©)"), line) != null)) notes[note] = notes[note] + " " + line
            }
            if (legend.none { it.letter in due }) continue
            val jobs = Jobs()
            for (e in legend) {
                val points = due[e.letter] ?: continue
                val rule = ownRule(e.text)
                var body = rx("\\s*\\((?:first|every)\\b.*$", true).replace(e.text, "")
                var engine = ""
                val tail = rx("\\s*\\(([^)]*)\\)([\\d,]*)$").find(body)
                if (tail != null && ENGINE_WORD_RE.containsMatchIn(g(tail, 1))) {
                    engine = g(tail, 1)
                    body = body.substring(0, tail.range.first) + (if (g(tail, 2).isNotEmpty()) "*" + g(tail, 2) else "")
                }
                val pieces = body.split(rx("\\s*;\\s*")).flatMap { piece -> piece.split(rx(",\\s+")).let { if (it.size >= 4) it else listOf(piece) } }
                for (piece in pieces) {
                    val marks = GLUED_MARK_RE.findAll(piece).map { g(it, 1) }.joinToString(",").split(",").distinct()
                    val plain = GLUED_MARK_RE.replace(piece, "").trim()
                    if (plain.trim('*').isEmpty()) continue
                    val name = if (at(ACTION_RE, plain) != null) plain.take(1).uppercase() + plain.drop(1) else "${e.verb} ${lowerFirst(plain)}"
                    var said = marks.mapNotNull { notes[it] }.map { whole(it) }
                    // A note can give another engine its own interval: "1.6L TGDI - At first replace engine oil ... every 5,000 miles".
                    val other = said.filter { ENGINE_WORD_RE.containsMatchIn(it.split(" - ")[0].take(20)) && ownRule(it) != null }
                    said = said.filter { it !in other }
                    jobs.add(name, engine, points, rule, labels[i], "${e.letter} ${e.verb} - ${e.text}", said.joinToString(" "))
                    for (x in other) jobs.add(name, x.split(" - ")[0], emptyList(), ownRule(x), labels[i], x, "")
                }
            }
            val items = jobs.items(unit, emptyList()) + extra
            if (items.size >= 3) return items to listOf(i)
        }
        return emptyList<Item>() to emptyList()
    }

    /** Python's str.istitle(): every word starts with a capital and goes on in small letters. */
    private fun isTitle(s: String): Boolean {
        var cased = false
        var prev = false
        for (c in s) {
            if (c.isUpperCase()) { if (prev) return false; prev = true; cased = true }
            else if (c.isLowerCase()) { if (!prev) return false; prev = true; cased = true }
            else prev = false
        }
        return cased
    }

    private fun readLines(pages: List<String>, labels: List<String>, region: List<Int>): List<Item> {
        val out = ArrayList<Item>()
        var market = ""
        for (i in region) {
            val lines = (pages[i]).lines().map { clean(it) }
            val heads = lines.filter { HEAD_RE.matches(it) && it.length <= 60 }
            market = if (heads.isNotEmpty()) heads.last() else market
            var withOil = false
            val blocks = ArrayList<MutableList<String>>()
            var prev = ""
            for (x in lines) {
                if (at(PREV_NUM, prev) != null && at(PREV_NUM, x) == null) { prev = x; continue }
                prev = x
                var s = rx("^\\(\\s*[\\d,]+\\s*(?:km|kilometers)\\s*\\)\\s*").replace(x, "")
                s = rx("^\\*+(?=\\S)").replace(s, "")
                if (s.isEmpty()) continue
                if (at(AT_OIL, s) != null) { withOil = true; continue }
                if (at(OTHER_MAINT, s) != null || at(STAR_OR_DIGIT, s) != null) {
                    if (at(OTHER_MAINT2, s) != null) withOil = false
                    blocks.add(mutableListOf("__BREAK__"))
                    continue
                }
                val cond = CONDITION_HEAD.firstOrNull { at(it.second, s) != null }?.first
                if (cond != null) { withOil = false; blocks.add(mutableListOf("__DUTY__$cond")); continue }
                if (at(SEVERE_TURBO, s) != null && blocks.isNotEmpty() &&
                    (!blocks.last()[0].startsWith("__") || blocks.last()[0].startsWith("__VARIANT__"))) {
                    val last = blocks.last()
                    val base = if (last[0].startsWith("__VARIANT__")) last[1] else last[0]
                    blocks.add(mutableListOf("__VARIANT__$s", base))
                    continue
                }
                val ck = at(CHECK_EVERY, s)
                if (ck != null) {
                    val mo = months(gOrNull(ck, 1) ?: "one", "month")
                    blocks.add(mutableListOf("__CHECK__${mo ?: "None"}"))
                    continue
                }
                if (blocks.isNotEmpty() && blocks.last()[0].startsWith("__CHECK__")) {
                    if (at(CAP_START, s) != null && s.length < 120 && at(ACTION_RE, s) == null && s.endsWith(".")) {
                        val chk = blocks.last()[0].substring(9)
                        blocks.add(mutableListOf("Check ${s.take(1).lowercase()}${s.drop(1)}", "__CHECKED__$chk"))
                        blocks.add(blocks[blocks.size - 2])
                        continue
                    }
                    blocks.add(mutableListOf("__BREAK__"))
                }
                if (at(ACTION_RE, s) != null && s.take(1).any { it.isUpperCase() } && at(INSPECT_FREQ, s) == null &&
                    !NOT_HEADS.containsMatchIn(s) && at(RESET_START, s) == null) {
                    blocks.add(mutableListOf(s, "__OIL__${if (withOil) 1 else 0}"))
                    continue
                }
                if (blocks.isNotEmpty() && !blocks.last()[0].startsWith("__")) blocks.last().add(s)
            }
            var duty = ""
            var lastRule: Rule? = null
            var prevItem: Item? = null
            for (b in blocks) {
                var head = b[0]
                if (head == "__BREAK__") { lastRule = null; continue }
                if (head.startsWith("__DUTY__")) { duty = head.substring(8); lastRule = null; continue }
                if (head.startsWith("__CHECK__")) continue
                if (b.size > 1 && b[1].startsWith("__CHECKED__")) {
                    val li = item(head, Rule("every").also { r -> r.m = b[1].substring(11).toIntOrNull() }, labels[i], head, duty = duty,
                        applies = if (market.isNotEmpty()) mapOf("market" to slug(market)) else emptyMap())
                    li.foot = ""
                    out.add(li)
                    continue
                }
                var variant: String? = null
                var bodyText: String
                var blockOil: Boolean
                if (head.startsWith("__VARIANT__")) {
                    variant = head.substring(11)
                    head = b[1]
                    bodyText = variant
                    blockOil = false
                } else {
                    blockOil = b.getOrElse(1) { "" } == "__OIL__1"
                    bodyText = (listOf(head) + b.drop(2)).joinToString(" ")
                }
                var name = head
                if (variant == null) {
                    for (y in b.drop(2)) {
                        if (at(CONT_START, y) != null && at(OR_AS, y) == null) {
                            val keep = rx("\\b[A-Z]-$").containsMatchIn(name)
                            val base = if (keep) name else name.replace(Regex("-$"), "")
                            name = base + (if (name.endsWith("-")) "" else " ") + y
                        } else break
                    }
                    bodyText = (listOf(name) + b.drop(2 + contCount(b.drop(2)))).joinToString(" ")
                }
                name = name.split(rx("\\.(?=[A-Z*\\d])|\\s+as indicated by the information")).first()
                val cut = rx("(?:\\.|\\s)(?=(?:\\d)?(?:Every|At)\\s+[\\d,]+|\\s*(?:Non Turbo|Turbo|Normal|Severe|Iridium)\\b|\\s*•)").find(name)
                if (cut != null) name = name.substring(0, cut.range.first + 1)
                name = rx("\\s+\\d$").replace(name.trimEnd(' ', '.'), "")
                val foot = rx("(?:\\.\\s*|\\s)(\\d)$").find(head) ?: rx("\\.?(\\d)(?=At|Every)").find(bodyText)
                val applies = LinkedHashMap<String, String>()
                if (market.isNotEmpty()) applies["market"] = slug(market)
                val text = if (variant != null) bodyText
                    else if (bodyText.startsWith(name)) bodyText.substring(name.length) else bodyText
                val nonTurbo = rx("\\bNon Turbo\\b")
                if (variant != null) {
                    if (at(rx("^non turbo", true), variant) != null || nonTurbo.containsMatchIn(head)) applies["turbo"] = "no"
                    if (at(rx("^turbo", true), variant) != null) applies["turbo"] = "yes"
                    if (at(rx("^severe", true), variant) != null && nonTurbo.containsMatchIn(head) && prevItem != null) {
                        applies.putAll(parsePairs(prevItem.applies))
                    }
                } else if (nonTurbo.containsMatchIn(head)) applies["turbo"] = "no"
                val d = if (variant != null && at(rx("^severe", true), variant) != null) "severe" else duty
                var (rule, conf) = ruleFromText(text)
                if (rule == null && rx("as indicated by the information display", true).containsMatchIn(bodyText)) {
                    rule = Rule("monitor"); conf = "stated"
                }
                if (blockOil && variant == null) {
                    rule = Rule("with").also { it.a = "oil" }; conf = "stated"
                    if (rx("engine oil", true).containsMatchIn(name)) rule = Rule("monitor").also { it.u = "mi" }
                }
                if (rule == null && rx("inspect frequently|as required", true).containsMatchIn(text)) { rule = Rule("note"); conf = "stated" }
                if (rule == null && text.contains("•")) { rule = Rule("note"); conf = "review" }
                if (rule == null && rx("when indicator comes on", true).containsMatchIn(text)) { rule = Rule("monitor"); conf = "stated" }
                if (rule == null) {
                    val lr = lastRule
                    if (lr != null) { rule = lr.copy(); conf = "review" } else { rule = Rule("note"); conf = "review" }
                } else {
                    lastRule = rule
                }
                val fixed: Rule = rule!!
                if (fixed.t == "monitor") {
                    val m = rx("when indicator comes on or (\\w+) years?", true).find(text)
                    if (m != null) fixed.m = months(g(m, 1), "year")
                }
                val quote = if (variant == null) (listOf(b[0]) + b.drop(2)).joinToString(" ") else "$head — $variant"
                val li = item(name, fixed, labels[i], quote, duty = d, confidence = conf, applies = applies)
                li.foot = if (foot != null) g(foot, 1) else ""
                out.add(li)
                if (variant == null) prevItem = li
            }
        }
        return out
    }

    /** A rule from an interval phrase, and how sure the reader is. */
    private fun ruleFromText(text: String): Pair<Rule?, String> {
        HONDA_FT_RE.find(text)?.let { m ->
            return Rule("every").also {
                it.d = n(g(m, 4)); it.m = months(g(m, 6), "year"); it.u = unitOf(g(m, 2))
                it.fd = n(g(m, 1)); it.fm = months(g(m, 3), "year")
            } to "stated"
        }
        EVERY_RE.find(text)?.let { m ->
            val r = Rule("every").also { it.d = n(g(m, 1)); it.u = unitOf(g(m, 2)) }
            if (gOrNull(m, 3) != null && g(m, 3).isNotEmpty()) {
                val mo = months(g(m, 3), g(m, 4))
                if (mo != null) r.m = mo
            }
            return r to "stated"
        }
        EVERY_TIME_RE.find(text)?.let { m ->
            val mo = months(g(m, 1), g(m, 2))
            if (mo != null) {
                val r = Rule("every").also { it.m = mo }
                if (g(m, 3).isNotEmpty()) { r.d = n(g(m, 3)); r.u = unitOf(g(m, 4)) }
                return r to "stated"
            }
        }
        AT_RE.find(text)?.let { m ->
            return Rule("points").also { it.dl = listOf(n(g(m, 1))); it.ml = emptyList(); it.u = unitOf(g(m, 2)) } to "stated"
        }
        return null to "review"
    }

    /** The pages that hold the maintenance tables: most interval phrases and operation lines, plus their neighbours. */
    private fun scheduleRegion(pages: List<String>, numbers: List<Int>?): List<Int> {
        val score = pages.map { t ->
            val k = EVERY_RE.findAll(t).count() + EVERY_TIME_RE.findAll(t).count() + AT_RE.findAll(t).count()
            val acts = t.lines().count { at(ACTION_RE, clean(it)) != null }
            if (k >= 1 && acts >= 2 && rx("maintenance", true).containsMatchIn(t)) k else 0
        }
        if (score.all { it == 0 }) return emptyList()
        val best = score.indices.maxBy { score[it] }
        val region = sortedSetOf(best)
        val nums = numbers?.takeIf { it.isNotEmpty() }
        for (step in listOf(-1, 1)) {
            var j = best
            var gap = 0
            while (j + step in pages.indices && gap <= 1) {
                if (nums != null && kotlin.math.abs(nums[j + step] - nums[j]) != 1) break
                j += step
                if (score[j] != 0 || rx("at every oil change interval|special operating conditions|maintenance schedule", true)
                        .containsMatchIn(pages[j])) {
                    region.add(j); gap = 0
                } else gap++
            }
        }
        return region.toList()
    }

    private fun firstThen(pages: List<String>, labels: List<String>, items: List<Item>) {
        for ((i, t) in pages.withIndex()) {
            val joined = joinLines(t)
            for (m in FIRST_RE.findAll(joined)) {
                val tail = joined.substring(m.range.last + 1, minOf(joined.length, m.range.last + 1 + 220))
                val nn = THEN_RE.find(tail) ?: continue
                val fm = months(g(m, 1), g(m, 2))
                val fd = n(g(m, 3))
                val mm = months(g(nn, 1), g(nn, 2))
                val dd = n(g(nn, 3))
                val rule = Rule("every").also { it.d = dd; it.m = mm; it.u = unitOf(g(m, 4)); it.fd = fd; it.fm = fm }
                val before = joined.substring(0, m.range.first)
                val foot = rx("(\\d)\\s*$").find(before)
                var heading: String? = null
                val lines = (t).lines().map { clean(it) }
                for (k in lines.indices) {
                    if (rx("initial\\s+replacement", true).containsMatchIn(lines[k])) {
                        for (back in (k - 1) downTo maxOf(0, k - 44)) {
                            if (rx("(?:[A-Z][a-z']+)(?: [A-Z][a-z']+){0,3}").matches(lines[back]) && lines[back].length < 40) {
                                heading = lines[back]; break
                            }
                        }
                        break
                    }
                }
                val quote = clean(joined.substring(m.range.first, m.range.last + 1 + nn.range.last + 1))
                for (it in items) {
                    if (it.duty.isNotEmpty() || it.action !in setOf("replace", "change", "drain", "flush")) continue
                    val hit = (foot != null && it.foot == g(foot, 1)) ||
                        (heading != null && heading.split(Regex("\\s+")).last().lowercase() in it.name.lowercase())
                    if (hit) {
                        it.rule = rule.copy(); it.confidence = "stated"
                        it.notes = (if (it.notes.isNotEmpty()) it.notes + " " else "") + "$quote (${labels[i]})"
                    }
                }
            }
        }
    }

    private fun footnotes(pages: List<String>, region: List<Int>, items: List<Item>) {
        for (i in region) {
            val joined = joinLines(pages[i])
            for (m in rx("(?:^|\\s)(\\d)\\s+(After initial inspection[^.]*\\.)").findAll(joined)) {
                for (it in items) if (it.foot == g(m, 1)) it.notes = (if (it.notes.isNotEmpty()) it.notes + " " else "") + g(m, 2)
            }
        }
    }

    private fun monitorCaps(pages: List<String>, region: List<Int>, items: List<Item>) {
        for (i in region) {
            val m = CAP_RE.find(joinLines(pages[i])) ?: continue
            for (it in items) {
                if (it.rule.t == "monitor" && it.rule.d == null && it.rule.m == null) {
                    it.rule.d = n(g(m, 3)); it.rule.m = months(g(m, 1), g(m, 2)); it.rule.u = unitOf(g(m, 4))
                }
            }
            return
        }
    }

    private fun message(pages: List<String>, labels: List<String>): List<Item> {
        for ((i, t) in pages.withIndex()) {
            val m = MESSAGE_RE.find(joinLines(t)) ?: continue
            val s = joinLines(t)
            val r = rfindIn(s, ". ", m.range.first)
            val start = if (r >= 0) r + 2 else 0
            val end = s.indexOf(".", m.range.last + 1)
            val quote = s.substring(start, if (end >= 0) end + 1 else s.length)
            val it = item("Maintenance message", Rule("monitor").also { it.d = n(g(m, 1)); it.u = unitOf(g(m, 2)) }, labels[i], quote)
            return listOf(Item(it.name, "other", it.rule, it.duty, it.applies, it.page, it.quote, it.confidence, it.typeKey, it.notes))
        }
        return emptyList()
    }

    // ---------------------------------------------------------------- the whole document
    /** Everything the reader found, for the owner to review.  [numbers]: the PDF page number of each page, when only some are given. */
    /** The least lines a table read from its layout must have to be a schedule. */
    private const val LAYOUT_LINES = 5

    /** The lines of the maintenance tables drawn as grids of dots, letters or symbols (BikeSchedule.kt, D187). */
    private fun readLayout(grids: Map<Int, GridPage>, labels: List<String>, kind: String): Pair<List<Item>, List<Int>> {
        val (jobs, region) = BikeSchedule.readGrids(grids)
        if (jobs.count { it.rule.t != "note" } < LAYOUT_LINES) return emptyList<Item>() to emptyList()
        return jobs.map { j ->
            item(j.name, j.rule, labels[j.page], j.quote, confidence = if (j.sure) "stated" else "review", notes = j.notes).also {
                val verb = j.verb.lowercase()
                it.action = when (verb) { "renew" -> "replace"; "service" -> "other"; else -> verb }
                if (kind == "motorcycle") it.typeKey = BikeSchedule.typeKey(it.name, verb)
            }
        } to region
    }

    /** [grids]: the layout of the pages that hold a table, by index in the pages (data/PdfGridReader.kt).  A motorcycle's
     *  schedule is read from it first; any other vehicle's only when the text gives none. */
    fun readDocument(pages0: List<String>, numbers: List<Int>? = null, grids: Map<Int, GridPage> = emptyMap(), kind: String = "car"): Result {
        val pages = CarSpecs.repair(pages0)
        val labels = pageLabels(pages, numbers)
        val info = identify(pages, numbers)
        var drawn = if (grids.isNotEmpty() && kind == "motorcycle") readLayout(grids, labels, kind) else emptyList<Item>() to emptyList()
        var items: MutableList<Item> = drawn.first.ifEmpty { readCharts(pages, labels) }.toMutableList()
        var region: List<Int> = drawn.second
        var headed = if (items.isEmpty()) readHeaded(pages, labels) else null
        for (reader in listOf(::readPoints, ::readLists, ::readLetters)) if (headed != null && headed.first.isEmpty()) headed = reader(pages, labels)
        if (headed != null && headed.first.isNotEmpty()) {
            items = headed.first.toMutableList()
            region = headed.second
        } else if (items.isEmpty()) {
            region = scheduleRegion(pages, numbers)
            items = readLines(pages, labels, region).toMutableList()
            firstThen(pages, labels, items)
            footnotes(pages, region, items)
            monitorCaps(pages, region, items)
        } else if (drawn.first.isEmpty()) {
            firstThen(pages, labels, items)
        }
        val nums = numbers?.takeIf { it.isNotEmpty() } ?: (1..pages.size).toList()
        val nearNums = region.flatMap { p -> listOf(-1, 0, 1).map { nums[p] + it } }.toSet()
        val near = pages.indices.filter { nums[it] in nearNums }.toSet()
        var ref = findReference(pages, labels, near)
        val stated = items.count { it.rule.t in setOf("every", "points", "monitor", "with") }
        var state: String
        if (stated < 3 && grids.isNotEmpty() && drawn.first.isEmpty()) {
            drawn = readLayout(grids, labels, kind)
            if (drawn.first.isNotEmpty()) { items = drawn.first.toMutableList(); region = drawn.second }
        }
        if (drawn.first.isNotEmpty()) {
            state = "included"; ref = null
        } else if (stated >= 3) {
            state = if (ref != null) "partial" else "included"
        } else {
            state = if (ref != null) "points_elsewhere" else "none_found"
            if (ref != null) items = mutableListOf()
        }
        if (state == "points_elsewhere" || state == "none_found") items += message(pages, labels)
        var statePage: String
        var stateQuote: String
        if (state == "included" || state == "partial") {
            val firstPage = if (items.isNotEmpty()) items[0].page else ""
            var heading = ""
            val scan = region.ifEmpty { pages.indices.toList() }
            for (p in scan) {
                val txt = joinLines(pages[p])
                val m = rx("(?:scheduled maintenance|maintenance schedule|normal maintenance intervals|[\\d]+ Months or [\\d,]+ Miles)", true).find(txt)
                if (m != null && (labels[p] == firstPage || heading.isEmpty())) {
                    heading = m.value
                    if (labels[p] == firstPage) break
                }
            }
            statePage = firstPage
            stateQuote = "Maintenance intervals listed from $firstPage" + (if (heading.isNotEmpty()) " ($heading)" else "")
            if (ref != null && state == "partial") { stateQuote = ref.quote; statePage = ref.page }
        } else if (ref != null) {
            statePage = ref.page; stateQuote = ref.quote
        } else {
            statePage = ""; stateQuote = ""
        }
        val regionText = (if (region.isNotEmpty()) region else chartPages(pages)).joinToString(" ") { joinLines(pages[it]) }
        val conds = CONDITIONS.filter { it.rx.containsMatchIn(regionText) }.map { it.key }.toMutableList()
        if (items.any { it.duty == "severe" }) conds.add("severe")
        val used = items.flatMap { it.applies.split(";") }.filter { it.startsWith("market=") }.map { it.substring(7) }.toSet()
        val markets = ArrayList<String>()
        for (p in region) {
            for (x0 in pages[p].lines()) {
                val x = clean(x0)
                if (HEAD_RE.matches(x) && x.length <= 60 && x !in markets && slug(x) in used) markets.add(x)
            }
        }
        items.forEachIndexed { k, li -> li.sort = k }
        return Result(
            title = info.title, docType = info.docType, models = info.models, years = info.years, market = info.market,
            edition = info.edition, identity = info.identity, pages = pages.size, state = state, statePage = statePage,
            stateQuote = stateQuote.take(400), pointsTo = ref?.pointsTo ?: "", conditions = conds.joinToString(","),
            markets = markets.joinToString("\n"), items = items,
        )
    }

    private fun chartPages(pages: List<String>): List<Int> = pages.indices.filter { i ->
        pages[i].lines().any { at(CHART_RE, it.trim()) != null } || rx("special operating conditions", true).containsMatchIn(pages[i])
    }

    /** A document's text needs at least one page with words in it. */
    fun hasText(pages: List<String>): Boolean = pages.any { it.isNotBlank() }

    /** The SHA-256 of the file's bytes, in hex (the same id the server gives a saved file). */
    fun sha256Hex(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    /** The SHA-256 of a file, read a piece at a time (a manual can be 50 MB: it is never loaded whole). */
    fun sha256Hex(file: java.io.File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return hex(md.digest())
    }

    private fun hex(b: ByteArray): String = buildString { for (x in b) { val v = x.toInt() and 0xff; append("0123456789abcdef"[v shr 4]); append("0123456789abcdef"[v and 15]) } }
}
