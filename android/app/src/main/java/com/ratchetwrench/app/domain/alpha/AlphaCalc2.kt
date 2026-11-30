// AlphaCalc2.kt — Alpha phase 2 (issue #16): maintenance intelligence, component analytics, recurring repairs.  The same rules as the web
// app (web/js/alpha/calc2.js); both are tested against catalog/alpha_phase2_tests.json, made by an independent Python reference.
//
//   * Component = the record's type; a "custom" record is its own exact typed name (trimmed, case kept, never merged with another).
//   * Records of one component are ordered by date, then mileage (none = 0), then id.
//   * A gap sits between two consecutive records.  Miles need both mileages.  A gap that goes DOWN is a typo: it stays in the list,
//     flagged, and is left out of every figure.  Months are TENTHS (65 = 6.5): days * 16 / 487, rounded half up.
//   * The typical gap is the median; with an even count the middle two are averaged, half up.
//   * Reminder compare needs exactly one enabled reminder with an interval; miles and months are compared separately:
//     more than 10% over = "long", more than 10% under = "early", otherwise "on".
//   * Lifetime only for wear items (catalog.wear_items).  Frequency is over the whole filtered history, the same span for every row.
//   * A recurring repair: a Repair-kind record followed by another of the same component within the window, in calendar months OR miles
//     (inclusive).  Miles need both mileages and must not go down.
package com.ratchetwrench.app.domain.alpha

import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.Reminder
import com.ratchetwrench.app.domain.CatalogData
import com.ratchetwrench.app.domain.Kinds
import com.ratchetwrench.app.domain.Metrics
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class Gap(val from: String, val to: String, val miles: Int?, val months: Int, val typo: Boolean)
data class Stat(val median: Int?, val min: Int?, val max: Int?, val of: Int)
data class Compare(val status: String, val pct: Int)
data class Longer(val longer: Int, val of: Int)
data class ReminderInfo(
    val state: String,                       // none | several | set
    val intervalMiles: Int? = null, val intervalMonths: Int? = null,
    val milesCompare: Compare? = null, val milesLonger: Longer? = null,
    val monthsCompare: Compare? = null, val monthsLonger: Longer? = null,
)
data class Lifetime(val miles: Int?, val months: Int?)
data class ComponentRow(
    val key: String, val label: String, val n: Int, val cents: Long, val withCost: Int,
    val ids: List<String>, val gaps: List<Gap>, val miles: Stat, val months: Stat, val wear: Boolean,
    val perYear: Int?, val per10k: Int?,          // tenths
    val lifetime: Lifetime?, val reminder: ReminderInfo,
)
data class Components(val spanDays: Int?, val spanMiles: Int?, val rows: List<ComponentRow>)
data class RepairPair(val from: String, val to: String, val days: Int, val months: Int, val miles: Int?, val byMonths: Boolean, val byMiles: Boolean)
data class RecurringRepair(val key: String, val label: String, val pairs: List<RepairPair>, val ids: List<String>)
data class RepairWindow(val months: Int = 12, val miles: Int = 12000)
data class TimelinePoint(val id: String, val date: String, val kind: String, val mileage: Int?, val cents: Long)
data class TimelineLane(val system: String, val count: Int, val points: List<TimelinePoint>)
data class Timeline(val start: String?, val end: String?, val lanes: List<TimelineLane>)

object AlphaCalc2 {
    /** Half-up rounding of num/den for whole numbers (half away from zero for negatives). */
    private fun halfUp(num: Long, den: Long): Int {
        val s = if ((num < 0) != (den < 0)) -1 else 1
        val n = Math.abs(num); val d = Math.abs(den)
        return (s * Math.floorDiv(2 * n + d, 2 * d)).toInt()
    }

    fun daysBetween(a: String, b: String): Int = ChronoUnit.DAYS.between(LocalDate.parse(a), LocalDate.parse(b)).toInt()
    fun monthsTenths(a: String, b: String): Int = halfUp(daysBetween(a, b) * 160L, 487)

    /** The date [m] calendar months later (the day is kept, or clamped to the month's last day) — java.time does exactly that. */
    fun addMonths(iso: String, m: Int): String = LocalDate.parse(iso).plusMonths(m.toLong()).toString()

    private fun median(vals: List<Int>): Int? {
        val v = vals.sorted(); val n = v.size
        if (n == 0) return null
        return if (n % 2 == 1) v[(n - 1) / 2] else halfUp((v[n / 2 - 1] + v[n / 2]).toLong(), 2)
    }

    fun componentKey(e: Entry): String = if (e.type_key == "custom") "custom:" + e.custom_type.trim() else e.type_key
    fun componentLabel(e: Entry, c: CatalogData): String =
        if (e.type_key == "custom") e.custom_type.trim().ifEmpty { "Custom / other" } else c.types.firstOrNull { it.key == e.type_key }?.label ?: e.type_key

    private val order = Comparator<Entry> { a, b ->
        val d = a.date.compareTo(b.date); if (d != 0) return@Comparator d
        val m = (a.mileage ?: 0).compareTo(b.mileage ?: 0); if (m != 0) return@Comparator m
        a.id.compareTo(b.id)
    }

    fun components(list: List<Entry>, reminders: List<Reminder>, c: CatalogData): Components {
        val wear = c.wear_items.toSet()
        val spanDays = if (list.isEmpty()) null else daysBetween(list.minOf { it.date }, list.maxOf { it.date })
        val miles = list.mapNotNull { it.mileage }
        val spanMiles = if (miles.size >= 2) miles.max() - miles.min() else null
        val rows = list.groupBy { componentKey(it) }.map { (key, g) ->
            val recs = g.sortedWith(order)
            val gaps = recs.zipWithNext().map { (a, b) ->
                val mi = if (a.mileage != null && b.mileage != null) b.mileage - a.mileage else null
                Gap(a.id, b.id, mi, monthsTenths(a.date, b.date), mi != null && mi < 0)
            }
            val valid = gaps.filter { it.miles != null && !it.typo }.map { it.miles!! }
            val mths = gaps.map { it.months }
            fun stat(v: List<Int>) = Stat(median(v), v.minOrNull(), v.maxOrNull(), v.size)
            val milesStat = stat(valid); val monthsStat = stat(mths)
            val isWear = key in wear
            val rem = if (key.startsWith("custom:")) emptyList() else reminders.filter {
                it.type_key == key && it.enabled && it.deleted_at == null && ((it.interval_miles ?: 0) != 0 || (it.interval_months ?: 0) != 0)
            }
            val info = when {
                rem.isEmpty() -> ReminderInfo("none")
                rem.size > 1 -> ReminderInfo("several")
                else -> {
                    val im = rem[0].interval_miles?.takeIf { it != 0 }; val imo = rem[0].interval_months?.takeIf { it != 0 }
                    fun cmp(m: Int, base: Int): Compare {
                        val diff = m - base
                        return Compare(if (diff * 10 > base) "long" else if (diff * 10 < -base) "early" else "on", halfUp(diff * 100L, base.toLong()))
                    }
                    ReminderInfo("set", im, imo,
                        milesCompare = if (im != null && milesStat.median != null) cmp(milesStat.median, im) else null,
                        milesLonger = if (im != null && milesStat.median != null) Longer(valid.count { it > im }, valid.size) else null,
                        monthsCompare = if (imo != null && monthsStat.median != null) cmp(monthsStat.median, imo * 10) else null,
                        monthsLonger = if (imo != null && monthsStat.median != null) Longer(mths.count { it > imo * 10 }, mths.size) else null)
                }
            }
            ComponentRow(key, componentLabel(recs[0], c), recs.size, recs.sumOf { (it.cost_cents ?: 0).toLong() }, recs.count { (it.cost_cents ?: 0) > 0 },
                recs.map { it.id }, gaps, milesStat, monthsStat, isWear,
                perYear = if (spanDays != null && spanDays > 0) halfUp(recs.size * 36525L, 10L * spanDays) else null,
                per10k = if (spanMiles != null && spanMiles > 0) halfUp(recs.size * 100000L, spanMiles.toLong()) else null,
                lifetime = if (isWear) Lifetime(milesStat.median, monthsStat.median) else null, reminder = info)
        }.sortedWith(compareByDescending<ComponentRow> { it.n }.thenBy { it.key })
        return Components(spanDays, spanMiles, rows)
    }

    fun recurring(list: List<Entry>, c: CatalogData, w: RepairWindow): List<RecurringRepair> =
        list.filter { Kinds.known(it.kind) == "repair" }.groupBy { componentKey(it) }.mapNotNull { (key, g) ->
            val recs = g.sortedWith(order)
            val pairs = recs.zipWithNext().mapNotNull { (a, b) ->
                val byMonths = b.date <= addMonths(a.date, w.months)
                val mi = if (a.mileage != null && b.mileage != null) b.mileage - a.mileage else null
                val byMiles = mi != null && mi >= 0 && mi <= w.miles
                if (byMonths || byMiles) RepairPair(a.id, b.id, daysBetween(a.date, b.date), monthsTenths(a.date, b.date), mi, byMonths, byMiles) else null
            }
            if (pairs.isEmpty()) null else RecurringRepair(key, componentLabel(recs[0], c), pairs, pairs.flatMap { listOf(it.from, it.to) }.distinct())
        }.sortedWith(compareByDescending<RecurringRepair> { it.pairs.size }.thenBy { it.key })

    /**
     * The Timeline: one lane per system that has records (most records first, then name), dots oldest first.  The axis runs from the start
     * of the range (or the first record) to today (or the last record, if later).  Mileage is passed through as recorded, never estimated.
     */
    fun timeline(list: List<Entry>, c: CatalogData, range: String, today: LocalDate): Timeline {
        if (list.isEmpty()) return Timeline(null, null, emptyList())
        val first = list.minOf { it.date }; val last = list.maxOf { it.date }
        val start = Metrics.cutoff(range, today)?.toString() ?: first
        val end = if (today.toString() > last) today.toString() else last
        val lanes = list.groupBy { AlphaCalc.systemOf(it.type_key, c) }.map { (system, recs) ->
            val sorted = recs.sortedWith(compareBy<Entry>({ it.date }, { it.id }))
            TimelineLane(system, sorted.size, sorted.map { TimelinePoint(it.id, it.date, Kinds.known(it.kind), it.mileage, (it.cost_cents ?: 0).toLong()) })
        }.sortedWith(compareByDescending<TimelineLane> { it.count }.thenBy { it.system })
        return Timeline(start, end, lanes)
    }
}
