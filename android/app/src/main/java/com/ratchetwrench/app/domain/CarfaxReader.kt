// CarfaxReader.kt — the service records in a Carfax PDF, read ON THE PHONE (D150).
//
// A line-for-line copy of server/app/carfax.py, so the phone proposes exactly what the computer does, for all three
// kinds of Carfax PDF: the "Car Care" service history (two columns), the classic Vehicle History Report (text
// rows) and the dealer print of the History Report (a table read by position).  The pages come from
// data/PdfLayoutReader.kt → domain/PdfLayout.kt.  Shared cases: catalog/carfax_reads.json (the PDFs are in
// catalog/carfax/), checked by server/tests/test_carfax_reads.py and CarfaxReaderTest.kt.
//
// The result is only a proposal: the owner reviews every row before anything is saved.
package com.ratchetwrench.app.domain

import java.time.LocalDate

data class CarfaxEntry(
    val date: String,
    val mileage: Int?,
    val typeKey: String,
    val customType: String,
    val kind: String,
    val description: String,
    val shopName: String,
    val performedBy: String,
    val notes: String,
    val suggested: Boolean,
    val visit: Int,
)

object CarfaxReader {
    private val DATE_AT_START = Regex("""^\s*(\d{1,2})/(\d{1,2})/(\d{4})\b\s*(.*)$""")
    private val MILEAGE = Regex("""^\b(\d{1,3}(?:,\d{3})+|\d{1,7})\s*(?:mi\b|miles\b|km\b)?""", RegexOption.IGNORE_CASE)
    private val DATE_ONLY = Regex("""^(\d{1,2})/(\d{1,2})/(\d{4})$""")
    private val ODOMETER_ONLY = Regex("""^(\d{1,3}(?:,\d{3})+|\d{1,7})\s*(mi|km)$""", RegexOption.IGNORE_CASE)
    private val SPACES = uRegex("""\s+""")
    private val URL_IN_NAME = Regex("""\s*\(https?://[^)]*\)?""", RegexOption.IGNORE_CASE)

    private data class Rule(val keyword: String, val type: String, val role: String)
    private fun r(k: String, t: String, role: String) = Rule(k, t, role)

    /** What each Carfax service line means; first match wins (same list as carfax.py SERVICE_RULES). */
    private val SERVICE_RULES = listOf(
        r("vehicle serviced", "scheduled_service", "vague"),
        r("mile service", "scheduled_service", "plan"),
        r("recommended maintenance", "scheduled_service", "plan"),
        r("scheduled maintenance", "scheduled_service", "plan"),
        r("factory scheduled", "scheduled_service", "plan"),
        r("title issued", "registration", "admin"), r("new owner", "registration", "admin"),
        r("registration", "registration", "admin"), r("registered", "registration", "admin"),
        r("offered for sale", "registration", "admin"), r("odometer reading reported", "registration", "admin"),
        r("brakes checked", "brake_inspection", "work"), r("brake checked", "brake_inspection", "work"),
        r("brakes inspected", "brake_inspection", "work"), r("brake inspection", "brake_inspection", "work"),
        r("alignment checked", "inspection", "check"), r("tire condition", "inspection", "check"),
        r("pressure checked", "inspection", "check"), r("fluids checked", "inspection", "check"),
        r("battery checked", "inspection", "check"), r("battery tested", "inspection", "check"),
        r("inspection completed", "inspection", "check"), r("multi-point", "inspection", "check"),
        r("checked", "inspection", "check"),
        r("floor mat", "carpet_mats", "work"),
        r("cabin air filter", "cabin_filter", "work"), r("cabin filter", "cabin_filter", "work"),
        r("oil and filter", "oil_change", "work"), r("oil & filter", "oil_change", "work"), r("oil/filter", "oil_change", "work"),
        r("oil change", "oil_change", "work"), r("oil changed", "oil_change", "work"), r("changed oil", "oil_change", "work"),
        r("lube, oil", "oil_change", "work"),
        r("oil filter", "oil_filter", "work"),
        r("air filter", "air_filter", "work"), r("fuel filter", "fuel_filter", "work"),
        r("spark plug", "spark_plugs", "work"), r("ignition coil", "ignition_coils", "work"),
        r("serpentine", "serpentine_belt", "work"), r("drive belt", "serpentine_belt", "work"),
        r("timing belt", "timing_belt", "work"), r("timing chain", "timing_chain", "work"),
        r("throttle body", "throttle_body", "work"), r("fuel system", "fuel_system_cleaning", "work"),
        r("fuel injection", "fuel_system_cleaning", "work"), r("pcv", "pcv_valve", "work"),
        r("engine mount", "engine_mounts", "work"), r("valve", "valve_adjustment", "work"),
        r("coolant", "coolant", "work"), r("antifreeze", "coolant", "work"), r("radiator", "radiator", "work"),
        r("water pump", "water_pump", "work"), r("thermostat", "thermostat", "work"), r("hose", "hoses", "work"),
        r("transmission", "transmission_fluid", "work"), r("brake fluid", "brake_fluid", "work"),
        r("power steering", "power_steering_fluid", "work"), r("differential", "differential_fluid", "work"),
        r("transfer case", "transfer_case_fluid", "work"), r("washer fluid", "washer_fluid", "work"),
        r("tires rotated", "tire_rotation", "work"), r("tire rotation", "tire_rotation", "work"),
        r("rotated", "tire_rotation", "work"),
        r("alignment", "wheel_alignment", "work"),
        r("balanced", "wheel_balance", "work"), r("balance", "wheel_balance", "work"),
        r("wheel(s) repaired", "wheel_repair", "work"), r("wheel repaired", "wheel_repair", "work"),
        r("wheels repaired", "wheel_repair", "work"), r("wheel repair", "wheel_repair", "work"),
        r(" rim", "wheel_repair", "work"), r("refinish", "wheel_repair", "work"),
        r("tpms", "tpms_sensor", "work"), r("tire pressure monitor", "tpms_sensor", "work"),
        r("flat", "tire_repair", "work"), r("puncture", "tire_repair", "work"), r("tire repaired", "tire_repair", "work"),
        r("tire(s) repaired", "tire_repair", "work"), r("patched", "tire_repair", "work"),
        r("mounted", "tire_replacement", "work"), r("tire(s) replaced", "tire_replacement", "work"),
        r("tires replaced", "tire_replacement", "work"), r("tire replaced", "tire_replacement", "work"),
        r("new tire", "tire_replacement", "work"),
        r("wheel bearing", "wheel_bearings", "work"),
        r("rotor", "brake_rotors", "work"), r("caliper", "brake_calipers", "work"), r("brake line", "brake_lines", "work"),
        r("brake pad", "brake_pads", "work"), r("brakes replaced", "brake_pads", "work"), r("brake", "brake_pads", "work"),
        r("control arm", "suspension", "work"), r("bushing", "suspension", "work"), r("ball joint", "suspension", "work"),
        r("sway bar", "suspension", "work"), r("stabilizer", "suspension", "work"), r("spring", "suspension", "work"),
        r("suspension", "suspension", "work"),
        r("shock", "shocks_struts", "work"), r("strut", "shocks_struts", "work"),
        r("tie rod", "steering", "work"), r("steering", "steering", "work"),
        r("cv ", "cv_axles", "work"), r("axle", "cv_axles", "work"),
        r("battery", "battery", "work"), r("alternator", "alternator", "work"), r("starter", "starter", "work"),
        r("bulb", "lights_bulbs", "work"), r("headlight", "lights_bulbs", "work"), r(" light", "lights_bulbs", "work"),
        r("fuse", "fuses", "work"), r("check engine", "diagnostics", "work"), r("diagnos", "diagnostics", "work"),
        r("clutch", "clutch", "work"), r("exhaust", "exhaust", "work"), r("muffler", "exhaust", "work"),
        r("catalytic", "catalytic_converter", "work"), r("a/c", "ac_service", "work"), r("air conditioning", "ac_service", "work"),
        r("wiper", "wipers", "work"), r("windshield", "glass", "work"), r("glass", "glass", "work"),
        r("washed", "detailing", "work"), r("detail", "detailing", "work"), r("wash", "detailing", "work"),
        r(" key", "locks_keys", "work"), r(" lock", "locks_keys", "work"),
        r("paint", "body_paint", "work"), r("body", "body_paint", "work"), r(" dent", "body_paint", "work"),
        r("accident", "accident_damage", "work"), r("damage", "accident_damage", "work"), r("collision", "accident_damage", "work"),
        r("recall", "recall", "work"), r("campaign", "recall", "work"),
        r("emissions", "emissions", "work"), r("smog", "emissions", "work"),
        r("inspection", "inspection", "work"), r("inspected", "inspection", "work"),
        r("chain", "chain_adjustment", "work"), r("sprocket", "sprockets", "work"), r("fork", "fork_oil", "work"),
    )

    private val REPAIR_TYPES = setOf(
        "wheel_repair", "tire_repair", "suspension", "shocks_struts", "steering", "cv_axles", "wheel_bearings",
        "accident_damage", "body_paint", "glass", "general_repair", "recall", "diagnostics", "alternator", "starter",
        "water_pump", "radiator", "thermostat", "hoses", "exhaust", "catalytic_converter", "clutch", "brake_calipers",
        "brake_lines", "engine_mounts", "ignition_coils", "timing_chain", "fuses", "locks_keys",
    )
    private val REPAIR_WORDS = listOf("repaired", "repair", "leak", "failed", "broken", "damage")
    private val RANK = mapOf("vague" to 0, "admin" to 1, "check" to 2, "plan" to 3, "work" to 4)
    private val ORDER = mapOf("work" to 0, "plan" to 1, "vague" to 1, "check" to 2, "admin" to 3)

    /** (type_key, role) for one Carfax service line. */
    fun classify(line: String): Pair<String, String> {
        val low = " " + line.lowercase() + " "
        for (rule in SERVICE_RULES) if (rule.keyword in low) return rule.type to rule.role
        return "custom" to "work"
    }

    private fun kindOf(typeKey: String, lines: List<String>): String = when {
        typeKey in REPAIR_TYPES -> "repair"
        typeKey == "custom" && REPAIR_WORDS.any { it in lines.joinToString(" ").lowercase() } -> "repair"
        else -> "maintenance"
    }

    /** Python's str.strip(chars). */
    private fun String.stripChars(chars: String) = trim { it in chars }

    /** (performed_by, shop_name) from Carfax's source name. */
    fun cleanShop(name: String): Pair<String, String> {
        val n = URL_IN_NAME.replace(name, "").replace(Regex("""\s{2,}"""), " ").stripChars(" -·")
        if (n.isEmpty() || Regex("""^self[- ]?service|^diy\b|^owner""", RegexOption.IGNORE_CASE).containsMatchIn(n)) return "diy" to ""
        return "shop" to n.take(120)
    }

    private class Group(val type: String, var role: String, val lines: MutableList<String> = mutableListOf())

    /** Turn one visit (its service lines) into proposed entries. */
    fun visitToEntries(date: LocalDate, mileage: Int?, source: String, rawLines: List<String>, visit: Int): List<CarfaxEntry> {
        val (performedBy, shop) = cleanShop(source)
        val lines = rawLines.map { it.replace(SPACES, " ").stripChars(" -•·") }.filter { it.isNotEmpty() }
        var groups = LinkedHashMap<String, Group>()
        for (ln in lines) {
            val (typeKey, role) = classify(ln)
            val gkey = if (typeKey == "custom") "custom:${ln.lowercase()}" else typeKey
            val g = groups.getOrPut(gkey) { Group(typeKey, role) }
            if (RANK.getValue(role) > RANK.getValue(g.role)) g.role = role
            if (ln !in g.lines) g.lines.add(ln)
        }
        if (groups.values.any { it.role in setOf("work", "check", "plan") }) {
            groups = LinkedHashMap(groups.filterValues { it.role != "vague" })
        }
        if (groups.isEmpty() && lines.isNotEmpty()) {
            groups = linkedMapOf("scheduled_service" to Group("scheduled_service", "plan", mutableListOf(lines[0])))
        }
        val allLines = lines.joinToString("; ")
        return groups.values.map { g ->
            g.role to CarfaxEntry(
                date = date.toString(), mileage = mileage, typeKey = g.type,
                customType = if (g.type == "custom") g.lines[0].take(64) else "",
                kind = kindOf(g.type, g.lines), description = g.lines.joinToString("; ").take(480),
                shopName = shop, performedBy = performedBy,
                notes = "Imported from Carfax. Everything recorded for this visit: $allLines".take(2000),
                suggested = g.role != "admin", visit = visit,
            )
        }.sortedBy { ORDER.getValue(it.first) }.map { it.second }   // sortedBy is stable, like Python's sort
    }

    private fun dateOf(text: String): LocalDate? {
        val m = DATE_ONLY.find(text.trim()) ?: return null
        val d = runCatching { LocalDate.of(m.groupValues[3].toInt(), m.groupValues[1].toInt(), m.groupValues[2].toInt()) }.getOrNull() ?: return null
        return if (d.year in 1980..LocalDate.now().year + 1) d else null
    }

    private fun milesOf(text: String): Int? {
        val m = ODOMETER_ONLY.find(text.trim()) ?: return null
        val v = m.groupValues[1].replace(",", "").toLong()
        return if (v < 2_000_000) v.toInt() else null
    }

    /** Python's round() (half to even), used for sorting by line. */
    private fun pyRound(v: Double) = Math.rint(v)

    // ---------------------------------------------------------------- Format 1: Car Care service history
    private val CARD_END_WORDS = setOf("upload receipts", "view receipt", "view receipts", "add note", "edit note")
    private val NAV_WORDS = setOf("garage", "dashboard", "service history", "maintenance schedule", "repair costs", "add record",
        "invite shop", "(https://www.carfax.com)")

    fun isCarCare(pages: List<LayoutPage>) = pages.any { p -> p.items.any { it.text.trim().lowercase() == "services performed" } }

    private class Visit(val source: String, var date: LocalDate? = null, var mileage: Int? = null, val lines: MutableList<String> = mutableListOf())

    fun parseCarCare(pages: List<LayoutPage>): List<CarfaxEntry> {
        val heads = pages.flatMap { p -> p.items.filter { it.text.trim().lowercase() == "services performed" }.map { it.x } }
        val stream = mutableListOf<String>()
        for (page in pages) {
            val width = if (page.w > 0) page.w else 612.0
            val edge = if (heads.isNotEmpty()) heads.min() - 5 else width * 0.38
            page.items.filter { it.x >= edge }.sortedWith(compareBy({ -pyRound(it.y / 2) }, { it.x })).forEach { stream += it.text.trim() }
        }
        val visits = mutableListOf<Visit>()
        var pendingName = mutableListOf<String>()
        var cur: Visit? = null
        var state = "between"
        for (text in stream) {
            val low = text.lowercase()
            if (low == "date") {
                cur = Visit(pendingName.joinToString(" ")).also { visits += it }
                pendingName = mutableListOf(); state = "header"
                continue
            }
            if (low in NAV_WORDS || "/service/" in low || Regex("""\d{1,3}""").matches(text)) continue
            if (low in CARD_END_WORDS) { state = "between"; pendingName = mutableListOf(); continue }
            if (cur == null || state == "between") {
                pendingName.add(text)
                pendingName = pendingName.takeLast(4).toMutableList()
                continue
            }
            if (low == "odometer" || low == "edit record") continue
            if (low == "services performed") { state = "services"; continue }
            if (state == "header") {
                val d = dateOf(text); val mi = milesOf(text)
                if (d != null && cur.date == null) cur.date = d
                else if (mi != null && cur.mileage == null) cur.mileage = mi
                continue
            }
            if (state == "services") cur.lines.add(text)
        }
        return visits.filter { it.date != null && it.lines.isNotEmpty() }.flatMapIndexed { i, v -> visitToEntries(v.date!!, v.mileage, v.source, v.lines, i) }
    }

    // ---------------------------------------------------------------- Format 2: classic Vehicle History Report
    private val NOT_SERVICE_HINTS = listOf("title issued", "offered for sale", "listed as a dealer vehicle", "registration issued",
        "vehicle sold", "auction", "loan", "lien", "odometer reading reported", "manufacturer")
    private val TEXT_END = Regex("""^\s*(Date\s+Mileage|Page \d+|CARFAX|Have Questions|Glossary)""", RegexOption.IGNORE_CASE)

    private class TextRecord(val date: LocalDate, val first: String, val more: MutableList<String> = mutableListOf())

    fun parseText(pages: List<String>): List<CarfaxEntry> {
        val lines = pages.flatMap { p -> p.lines().map { it.trimEnd() } }
        val records = mutableListOf<TextRecord>()
        var current: TextRecord? = null
        for (line in lines) {
            val m = DATE_AT_START.find(line)
            if (m != null) {
                val (mo, dy, yr, rest) = m.destructured
                val whenD = runCatching { LocalDate.of(yr.toInt(), mo.toInt(), dy.toInt()) }.getOrNull()
                if (whenD != null && yr.toInt() in 1980..LocalDate.now().year + 1) {
                    current = TextRecord(whenD, rest.trim()).also { records += it }
                    continue
                }
            }
            if (current != null && line.isNotBlank()) {
                if (TEXT_END.containsMatchIn(line)) { current = null; continue }
                if (current.more.size < 20) current.more.add(line.trim())
            }
        }
        val out = mutableListOf<CarfaxEntry>()
        records.forEachIndexed { i, rec ->
            var first = rec.first
            var mileage: Int? = null
            MILEAGE.find(first)?.let { mm ->
                val v = mm.groupValues[1].replace(",", "").toLong()
                if (v < 2_000_000) { mileage = v.toInt(); first = first.substring(mm.range.last + 1).trim() }
            }
            var comments = rec.more.filter { it.trim().let { s -> s.startsWith("-") || s.startsWith("•") || s.startsWith("·") } }
                .map { it.trimStart { c -> c in "-•· " }.trim() }
            var source = first
            if (comments.isEmpty() && " - " in first) {
                source = first.substringBefore(" - "); comments = listOf(first.substringAfter(" - "))
            }
            if (comments.isEmpty()) comments = rec.more.take(1).ifEmpty { listOf(first) }
            var entries = visitToEntries(rec.date, mileage, source, comments, i)
            val low = (listOf(first) + rec.more).joinToString(" ").lowercase()
            if (NOT_SERVICE_HINTS.any { it in low }) entries = entries.map { it.copy(suggested = false) }
            out += entries
        }
        return out
    }

    // ---------------------------------------------------------------- Format 3: dealer print of the History Report
    private val LIGATURES = listOf("""\belter\b""" to "filter", """\biuid\b""" to "fluid", """\biushed\b""" to "flushed",
        """\bVerieed\b""" to "Verified", """\bcertieed\b""" to "certified", """\bCertiecate\b""" to "Certificate",
        """\bqualieed\b""" to "qualified", """\berst\b""" to "first", """\bOreeeld\b""" to "Orefield", "oiehigh" to "oflehigh",
        """\btranc\b""" to "traffic").map { Regex(it.first) to it.second }
    private val DEALER_JUNK = Regex("^(Damage Severity Scale|MINOR|MODERATE|SEVERE|Damage Location|FRONT|LEFT|RIGHT|REAR|LEFT RIGHT|" +
        "CARFAX HAS THE MOST|ACCIDENT & DAMAGE|INFORMATION|Minor damage is usually.*|dents or scratches.*|" +
        "Favorites|Customer Favorites|[\\d,]+ ?Customer Favorites)$")
    private val LOCATION = Regex("""^[A-Z][A-Za-z .'-]+, [A-Z]{2}$""")
    private val PHONE = Regex("""^\(?\d{3}\)?[- ]?\d{3}-\d{4}$""")
    private val WEBSITE = Regex("""\.(com|net|org|us|biz)/?$""", RegexOption.IGNORE_CASE)
    private val PRINT_TIME = Regex("""\d{1,2}/\d{1,2}/\d{2}, \d{1,2}:\d{2} [AP]M""")
    private val RATING = Regex("""[\d.,]+(?: ?/ 5\.0)?|/ 5\.0""")
    private val REVIEWS = Regex("""Verified Reviews|Customer Favorites|^Customer$""")

    private fun unligature(s: String) = LIGATURES.fold(s) { acc, (re, to) -> re.replace(acc, to) }

    fun isDealerReport(pages: List<LayoutPage>) = pages.any { p -> p.items.map { it.text.trim() }.toSet().containsAll(listOf("Date", "Mileage", "Source", "Comments")) }

    private class Row(val date: LocalDate, var mileage: Int?, val source: MutableList<String> = mutableListOf(),
                      val comments: MutableList<String> = mutableListOf(), val owner: Int, var fresh: Boolean = false) {
        var name = ""; var loc = ""; var phone = ""; var web = ""; var title = ""; var kind = ""
    }

    private fun dealerRows(pages: List<LayoutPage>): List<Row> {
        var cols: Triple<Double, Double, Double>? = null
        val records = mutableListOf<Row>()
        var cur: Row? = null
        var owner = 0; var inTable = false
        for (page in pages) {
            val head = mutableMapOf<String, Double>()
            for (it in page.items) { val t = it.text.trim(); if (t == "Mileage" || t == "Source" || t == "Comments") head[t] = it.x }
            if (head.size == 3) cols = Triple(head.getValue("Mileage") - 12, head.getValue("Source") - 4, head.getValue("Comments") - 4)
            var newPage = true
            for (item in page.items.sortedWith(compareBy({ -pyRound(it.y) }, { it.x }))) {
                val x = item.x; val y = item.y
                var t = unligature(item.text.trim())
                if (t.isEmpty() || y <= 55) continue
                if (Regex("""Owner \d+""").matches(t) && x < 120) { owner = t.split(" ")[1].toInt(); inTable = false; cur = null; continue }
                if (PRINT_TIME.matches(t) || DEALER_JUNK.containsMatchIn(t)) continue
                val c = cols
                if (t == "Date" && c != null && x < c.first) { inTable = true; continue }
                if (t in setOf("Mileage", "Source", "Comments") || t.startsWith("https://www.carfaxonline") || Regex("""^Page \d+ of \d+""").containsMatchIn(t)) continue
                if (t.startsWith("Have Questions") || t.startsWith("Glossary")) { inTable = false; cur = null; continue }
                if (!inTable || c == null) continue
                if (x < c.first && DATE_ONLY.containsMatchIn(t)) {
                    newPage = false
                    val d = dateOf(t)
                    cur = if (d != null) Row(d, null, owner = owner).also { records += it } else null
                    continue
                }
                val r = cur ?: continue
                if (x < c.second) {
                    if (Regex("""[\d,]+""").matches(t)) t.replace(",", "").toIntOrNull()?.let { r.mileage = it }
                    continue
                }
                if (x < c.third) {
                    if (RATING.matches(t) || REVIEWS.containsMatchIn(t)) continue
                    if (t !in r.source) r.source.add(t)
                    continue
                }
                if (t == "-") { r.fresh = true; continue }
                if (Regex("""^-\s*\S""").containsMatchIn(t)) { r.fresh = true; t = t.substring(1).trim() }   // "-" and its comment as one piece
                if (newPage && r.comments.any { t in it }) { r.fresh = false; continue }
                val wasFresh = r.fresh
                r.fresh = false
                if (r.comments.isNotEmpty() && !wasFresh && (x > c.third + 6 || t.first().isLowerCase())) r.comments[r.comments.size - 1] += " $t"
                else r.comments.add(t)
            }
        }
        val merged = mutableListOf<Row>()
        for (r in records) {
            val p = merged.firstOrNull { it.date == r.date && it.mileage == r.mileage && it.source.take(1) == r.source.take(1) }
            if (p != null) {
                p.source += r.source.filter { it !in p.source }
                p.comments += r.comments.filter { it !in p.comments }
            } else merged += r
        }
        return merged
    }

    private fun splitSource(r: Row) {
        val name = mutableListOf<String>()
        for (s in r.source) when {
            LOCATION.matches(s) && r.loc.isEmpty() -> r.loc = s
            PHONE.matches(s) -> if (r.phone.isEmpty()) r.phone = s
            WEBSITE.containsMatchIn(s) && ' ' !in s -> if (r.web.isEmpty()) r.web = s.trimEnd('/')
            s.startsWith("Title #") -> r.title = s
            r.loc.isEmpty() -> name.add(s)
        }
        r.name = name.joinToString(" ").trim()
    }

    private fun recordKind(comments: List<String>, name: String): String {
        val c = comments.joinToString(" ").lowercase(); val n = name.lowercase()
        return when {
            "motor vehicle" in n || "dmv" in n -> "title"
            "damage report" in n || "damage reported" in c || "accident reported" in c -> "damage"
            "manufactured" in c -> "built"
            "passed emissions" in c || "failed emissions" in c || n == "inspection station" -> "inspection"
            listOf("offered for sale", "vehicle sold", "sold as", "returned to dealer", "purchase reported", "auction").any { it in c } -> "sale"
            listOf("serviced", "performed", "replaced", "changed", "installed", "checked", "rotated", "inspect").any { it in c } -> "service"
            else -> "other"
        }
    }

    fun parseDealerReport(pages: List<LayoutPage>): List<CarfaxEntry> {
        val recs = dealerRows(pages)
        for (r in recs) { splitSource(r); r.kind = recordKind(r.comments, r.name) }
        for (r in recs) if (r.mileage == null) recs.firstOrNull { it !== r && it.date == r.date && it.mileage != null }?.let { r.mileage = it.mileage }
        for (r in recs) if (r.kind == "inspection" && recs.any { it.kind == "service" && it.date == r.date && "emission" in it.comments.joinToString(" ").lowercase() }) r.kind = "folded"
        val out = mutableListOf<CarfaxEntry>()
        recs.forEachIndexed { i, r ->
            if (r.kind in setOf("folded", "built", "sale", "other")) return@forEachIndexed
            val source = r.name.ifEmpty { if (r.kind == "inspection") "Inspection Station" else "" }
            var entries = visitToEntries(r.date, r.mileage, source, r.comments, i)
            if ((r.kind == "title" || r.kind == "damage") && entries.isNotEmpty()) {
                val one = entries.firstOrNull { it.typeKey == "registration" || it.typeKey == "accident_damage" } ?: entries[0]
                entries = listOf(one.copy(typeKey = if (r.kind == "title") "registration" else "accident_damage", customType = "",
                    description = r.comments.joinToString("; ").take(480), kind = if (r.kind == "damage") "repair" else one.kind))
            }
            val where = listOf(r.loc, r.phone, r.web, r.title).filter { it.isNotEmpty() }.joinToString(" · ")
            out += entries.map { e ->
                var x = e
                if (where.isNotEmpty()) x = x.copy(notes = (x.notes.trimEnd('.') + ". Shop: $source ($where).").take(2000))
                if (r.kind == "title" || r.kind == "damage") x = x.copy(suggested = false)
                x
            }
        }
        return out
    }

    /** Pick the right reader for this PDF: (format name, proposals). */
    fun read(pages: List<LayoutPage>): Pair<String, List<CarfaxEntry>> = when {
        isDealerReport(pages) -> "dealer_report" to parseDealerReport(pages)
        isCarCare(pages) -> "car_care" to parseCarCare(pages)
        else -> "history_report" to parseText(pages.map { it.text })
    }

    /** Reminder defaults offered after an import (miles, months); routine maintenance only (carfax.py DEFAULT_REMINDERS). */
    val DEFAULT_REMINDERS: Map<String, Pair<Int?, Int?>> = mapOf(
        "oil_change" to (5000 to 6), "tire_rotation" to (5000 to 6), "air_filter" to (15000 to 12), "cabin_filter" to (15000 to 12),
        "brake_fluid" to (null to 24), "wheel_alignment" to (null to 12), "differential_fluid" to (30000 to 36),
        "transmission_fluid" to (60000 to 60), "coolant" to (null to 60), "spark_plugs" to (60000 to null),
        "wipers" to (null to 12), "emissions" to (null to 12), "inspection" to (null to 12),
    )
}
