// Schedule.kt — what the Service Schedule shows (issue #82).  IDENTICAL rules
// to the web app's web/js/schedule.js; both are checked against
// catalog/schedule_tests.json.
//   * which lines apply: accepted by the owner, the vehicle's driving
//     conditions ("primarily" towing, dusty roads…) and its answers
//     (drivetrain, market…).  An unanswered question keeps the line, marked;
//   * when each is due, from the last matching record in the history.  A line
//     the history can't track (an inspection) with no record is shown at its
//     next point in the maker's schedule, never as overdue;
//   * the order: overdue, due soon, set by the car, with the next oil change,
//     the rest by what's due first, then "check the manual".
package com.ratchetwrench.app.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.roundToLong

/** A schedule line (the fields the rules need). */
data class SchedLine(val id: String, val name: String, val rule: String, val typeKey: String?, val review: String,
                     val duty: String = "", val applies: String = "", val sort: Int = 0, val deleted: Boolean = false)

/** A history record (service type, date, odometer). */
data class SchedRecord(val typeKey: String, val date: String, val mileage: Long?, val deleted: Boolean = false)

data class SchedVehicle(val mileage: Long?, val unit: String, val purchaseType: String?, val purchaseDate: String?)

data class Rule(val t: String, val d: Double? = null, val m: Int? = null, val u: String? = null, val fd: Double? = null,
                val fm: Int? = null, val dl: List<Double> = emptyList(), val ml: List<Int> = emptyList(), val em: Int? = null)

data class Due(val state: String, val dueD: Long? = null, val dueDate: String? = null, val leftD: Long? = null,
               val last: SchedRecord? = null)

data class SchedRow(val line: SchedLine, val due: Due, val check: Boolean)

object Schedule {
    val SOON = mapOf("mi" to 1000L, "km" to 1500L)
    private const val KM_PER_MI = 1.609344
    private val RANK = mapOf("overdue" to 0, "soon" to 1, "car" to 2, "oil" to 3, "ok" to 4, "unknown" to 5, "manual" to 6, "done" to 7)

    val CONDITIONS = listOf(
        "towing" to "Towing a trailer or car-top carrier", "idling" to "Extensive idling or low-speed driving",
        "dusty" to "Dusty, sandy or dirt roads", "offroad" to "Off-road",
        "short_trips" to "Repeated short trips in freezing weather", "e85" to "Only E85 fuel", "severe" to "Severe conditions")

    data class Question(val q: String, val why: String, val options: List<Pair<String, String>>)

    val QUESTIONS = linkedMapOf(
        "drivetrain" to Question("Which drivetrain does your vehicle have?", "Some items in the manual are for one drivetrain only.",
            listOf("2wd" to "Two-wheel drive", "awd" to "All-wheel drive", "4wd" to "Four-wheel drive", "unsure" to "Not sure")),
        "tires" to Question("Are the front and rear tires and wheels the same size?", "Tire rotation applies only when they are.",
            listOf("same_size" to "Yes", "different" to "No", "unsure" to "Not sure")),
        "region" to Question("Is the vehicle used in Hawaii or Puerto Rico?", "One item applies only there.",
            listOf("hawaii_pr" to "Yes", "other" to "No")),
        "fuel" to Question("Which engine does your vehicle have?", "Some items are for one engine type only.",
            listOf("gasoline" to "Gasoline", "diesel" to "Diesel", "unsure" to "Not sure")),
        "turbo" to Question("Is the engine turbocharged?", "The manual gives different oil intervals.",
            listOf("yes" to "Yes", "no" to "No", "unsure" to "Not sure")),
        "dipstick" to Question("Does the automatic transmission have a dipstick?", "One check applies only then.",
            listOf("yes" to "Yes", "no" to "No", "unsure" to "Not sure")),
        "market" to Question("Which market is your vehicle for?", "The manual has a separate table for each market.", emptyList()),
    )

    fun parsePairs(s: String?): Map<String, String> = (s ?: "").split(";").mapNotNull {
        val i = it.indexOf('=')
        if (i > 0) it.substring(0, i) to it.substring(i + 1) else null
    }.toMap()

    fun pairsString(map: Map<String, String?>): String =
        map.keys.sorted().filter { !map[it].isNullOrEmpty() }.joinToString(";") { "$it=${map[it]}" }

    fun slug(s: String): String = s.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(40)

    fun parseRule(raw: String?): Rule {
        val o = runCatching { Json.parseToJsonElement(raw ?: "{}") as? JsonObject }.getOrNull() ?: return Rule("note")
        fun num(k: String) = (o[k] as? JsonPrimitive)?.doubleOrNull
        fun list(k: String) = (o[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull } ?: emptyList()
        val t = (o["t"] as? JsonPrimitive)?.content ?: return Rule("note")
        return Rule(t, num("d"), num("m")?.toInt(), (o["u"] as? JsonPrimitive)?.content, num("fd"), num("fm")?.toInt(),
            list("d"), list("m").map { it.toInt() }, num("em")?.toInt())
    }

    /** Does the line apply?  (show, check): check = shown because a question isn't answered. */
    fun applies(line: SchedLine, conditions: String?, answers: Map<String, String>): Pair<Boolean, Boolean> {
        if (line.review != "accepted" || line.deleted) return false to false
        val on = (conditions ?: "").split(",").filter { it.isNotEmpty() }.toSet()
        val d = line.duty
        if (if (d == "special") on.none { it != "severe" } else d.isNotEmpty() && d !in on) return false to false
        var check = false
        for ((k, v) in parsePairs(line.applies)) {
            val a = answers[k]
            if (a.isNullOrEmpty() || a == "unsure") { check = true; continue }
            if (a != v) return false to false
        }
        return true to check
    }

    fun lastDone(line: SchedLine, history: List<SchedRecord>): SchedRecord? {
        val key = line.typeKey ?: return null
        var best: SchedRecord? = null
        for (h in history) {
            if (h.deleted || h.typeKey != key) continue
            val b = best
            if (b == null || h.date > b.date || (h.date == b.date && (h.mileage ?: -1) > (b.mileage ?: -1))) best = h
        }
        return best
    }

    private fun addMonths(iso: String, months: Int): String = LocalDate.parse(iso).plusMonths(months.toLong()).toString()
    private fun addDays(iso: String, n: Long): String = LocalDate.parse(iso).plusDays(n).toString()
    private fun monthsBetween(a: String, b: String): Int {
        val x = LocalDate.parse(a); val y = LocalDate.parse(b)
        return maxOf(0, (y.year - x.year) * 12 + (y.monthValue - x.monthValue))
    }

    /** When one line is due.  startDate: the in-service date of a vehicle bought new, else null. */
    fun due(line: SchedLine, history: List<SchedRecord>, today: String, mileage: Long?, unit0: String, startDate: String?): Due {
        val r = parseRule(line.rule)
        val unit = if (unit0 == "km") "km" else "mi"
        val f = if ((r.u ?: unit) == unit) 1.0 else if (unit == "km") KM_PER_MI else 1 / KM_PER_MI
        fun conv(x: Double?): Long? = x?.let { (it * f).roundToLong() }
        val cur = mileage
        val last = lastDone(line, history)
        val tracked = line.typeKey != null
        var dueD: Long? = null
        var dueDate: String? = null
        fun finish(): Due {
            val left = if (dueD != null && cur != null) dueD!! - cur else null
            val soonDate = addDays(today, 30)
            val dd = dueDate
            val state = when {
                (left != null && left < 0) || (dd != null && dd < today) -> "overdue"
                (left != null && left <= SOON.getValue(unit)) || (dd != null && dd <= soonDate) -> "soon"
                left == null && dd == null -> "unknown"
                else -> "ok"
            }
            return Due(state, dueD, dueDate, left, last)
        }
        when (r.t) {
            "note" -> return Due("manual", last = last)
            "with" -> return Due("oil", last = last)
            "monitor" -> {
                if (last != null && (r.d != null || r.m != null)) {
                    if (r.d != null && last.mileage != null) dueD = last.mileage + conv(r.d)!!
                    if (r.m != null) dueDate = addMonths(last.date, r.m)
                    val x = finish()
                    return if (x.state == "overdue") x else x.copy(state = "car")
                }
                return Due("car", last = last)
            }
            "every" -> {
                val d = conv(r.d)
                val m = r.m
                if (last != null) {
                    if (d != null && last.mileage != null) dueD = last.mileage + d
                    if (m != null) dueDate = addMonths(last.date, m)
                    return finish()
                }
                val fd = conv(r.fd) ?: d
                val fm = r.fm ?: m
                if (fd != null) dueD = fd
                if (fm != null && startDate != null) dueDate = addMonths(startDate, fm)
                if (!tracked) {
                    val dd0 = dueD
                    if (d != null && cur != null && dd0 != null && cur > dd0) dueD = dd0 + ceil((cur - dd0).toDouble() / d).toLong() * d
                    val base = dueDate
                    if (m != null && base != null && base < today) {
                        var k = ceil(monthsBetween(base, today).toDouble() / m).toInt()
                        var next = addMonths(base, k * m)
                        while (next < today) next = addMonths(base, ++k * m)
                        dueDate = next
                    }
                }
                return finish()
            }
            "points" -> {
                val ds = r.dl.map { conv(it)!! }
                val ms = r.ml
                // "em": the book also repeats it by time, counted from when it was last done (D187).
                if (r.em != null && last != null) dueDate = addMonths(last.date, r.em)
                val i = when {
                    last?.mileage != null -> ds.indexOfFirst { it > last.mileage + SOON.getValue(unit) }
                    !tracked && cur != null -> ds.indexOfFirst { it >= cur }
                    else -> if (ds.isNotEmpty()) 0 else -1
                }
                if (i < 0) {
                    // Past the book's last point: the same pattern carries on (D148).
                    val after = when {
                        last?.mileage != null -> { val lm = last.mileage!!; ScheduleGrid.pointsAfter(ds) { it > lm + SOON.getValue(unit) } }
                        cur != null -> ScheduleGrid.pointsAfter(ds) { it >= cur }
                        else -> null
                    } ?: return Due("done", last = last)
                    dueD = after
                    return finish()
                }
                dueD = ds[i]
                if (dueDate == null && i < ms.size && startDate != null && (tracked || last != null)) dueDate = addMonths(startDate, ms[i])
                return finish()
            }
        }
        return Due("manual", last = last)
    }

    fun startDate(v: SchedVehicle): String? = if (v.purchaseType == "new" && !v.purchaseDate.isNullOrEmpty()) v.purchaseDate else null

    /** The accepted lines that apply to the vehicle, in their own order (a severe-conditions line replaces its normal one). */
    fun shown(lines: List<SchedLine>, conditions: String?, answersRaw: String?): List<SchedLine> {
        val answers = parsePairs(answersRaw)
        val ok = lines.filter { applies(it, conditions, answers).first }
        val severe = ok.filter { it.duty == "severe" }.map { "${it.name}|${it.applies}" }.toSet()
        return ok.filter { it.duty.isNotEmpty() || "${it.name}|${it.applies}" !in severe }
    }

    /** Every line to show, in order. */
    fun view(lines: List<SchedLine>, history: List<SchedRecord>, conditions: String?, answersRaw: String?, v: SchedVehicle,
             today: String): List<SchedRow> {
        val answers = parsePairs(answersRaw)
        val shown = lines.mapNotNull { l -> applies(l, conditions, answers).let { if (it.first) l to it.second else null } }
        val severe = shown.filter { it.first.duty == "severe" }.map { "${it.first.name}|${it.first.applies}" }.toSet()
        val start = startDate(v)
        val rows = shown.filter { it.first.duty.isNotEmpty() || "${it.first.name}|${it.first.applies}" !in severe }
            .map { SchedRow(it.first, due(it.first, history, today, v.mileage, v.unit, start), it.second) }
        fun key(x: SchedRow): Double = x.due.leftD?.toDouble()
            ?: x.due.dueDate?.let { ChronoUnit.DAYS.between(LocalDate.parse(today), LocalDate.parse(it)).toDouble() * 50 } ?: 1e12
        return rows.sortedWith(compareBy<SchedRow> { RANK[it.due.state] }.thenBy { key(it) }.thenBy { it.line.sort })
    }

    /** The questions the vehicle's lines depend on, with the saved answer (or null). */
    fun questions(lines: List<SchedLine>, answersRaw: String?): List<Pair<String, String?>> {
        val answers = parsePairs(answersRaw)
        val keys = mutableListOf<String>()
        for (l in lines) {
            if (l.deleted || l.review == "not_applicable") continue
            for (k in parsePairs(l.applies).keys) if (k in QUESTIONS && k !in keys) keys += k
        }
        val order = QUESTIONS.keys.toList()
        return keys.sortedBy { order.indexOf(it) }.map { it to answers[it] }
    }

    /** The answer the vehicle's saved specs suggest, or null. */
    fun suggest(key: String, specs: Map<String, String?>): String? {
        fun v(k: String) = (specs[k] ?: "").lowercase()
        when (key) {
            "drivetrain" -> {
                val d = v("drive_type")
                if (Regex("awd|all.?wheel").containsMatchIn(d)) return "awd"
                if (Regex("4wd|4x4|four.?wheel").containsMatchIn(d)) return "4wd"
                if (Regex("fwd|rwd|2wd|front.?wheel|rear.?wheel|4x2").containsMatchIn(d)) return "2wd"
            }
            "tires" -> if (v("tire_size_front").isNotEmpty() && v("tire_size_rear").isNotEmpty())
                return if (v("tire_size_front") == v("tire_size_rear")) "same_size" else "different"
            "fuel" -> {
                if ("diesel" in v("fuel_type")) return "diesel"
                if (Regex("gas|petrol").containsMatchIn(v("fuel_type"))) return "gasoline"
            }
            "turbo" -> if (v("turbo").isNotEmpty()) return if (Regex("no|none|false").containsMatchIn(v("turbo"))) "no" else "yes"
        }
        return null
    }
}
