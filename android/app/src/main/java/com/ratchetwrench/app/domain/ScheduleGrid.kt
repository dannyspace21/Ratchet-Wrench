// ScheduleGrid.kt — the Service Schedule's mileage grid (issue #118, D148): one column per milestone a service is due at, a dot where
// each service is due, the next milestone, and the services that go to Reminders from 3,000 mi (5,000 km)
// before it.  IDENTICAL rules to web/js/schedule.js grid() and server/app/schedule_grid.py; all three are
// checked against catalog/schedule_grid_tests.json.
package com.ratchetwrench.app.domain

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** A line for the grid: its id, rule (JSON) and service type. */
data class GridLine(val id: String, val rule: String, val typeKey: String?)

/** The grid: columns (milestones), the next one, and each line's columns (in the lines' order). */
data class Grid(val step: Long, val cols: List<Long>, val next: Long?, val hits: LinkedHashMap<String, List<Long>>)

object ScheduleGrid {
    val LEAD = mapOf("mi" to 3000L, "km" to 5000L)
    private const val KM_PER_MI = 1.609344
    // Only a safety net for a very short interval on a very high-mileage vehicle: the latest columns are kept.
    private const val MAX_COLS = 400

    private class D(val t: String, val d: Long?, val list: List<Long>, val fd: Long?)

    /** Math.round as the web app rounds (halves up). */
    private fun jsRound(x: Double): Long = floor(x + 0.5).toLong()

    private fun distances(rule: String, unit: String): D {
        val r = Schedule.parseRule(rule)
        val f = if ((r.u ?: unit) == unit) 1.0 else if (unit == "km") KM_PER_MI else 1 / KM_PER_MI
        fun c(x: Double?): Long? = if (x == null || x == 0.0) null else jsRound(x * f)
        return D(r.t, c(r.d), r.dl.mapNotNull { c(it) }, c(r.fd))
    }

    /**
     * How a "points" line repeats past the book's last point (D148): the most common gap between its points (a tie goes to
     * the later gap); one point repeats at that distance.  Same as schedule_grid.py points_period and schedule.js.
     */
    /** A "points" rule in a few words (2.5.3): "Every 15,000 mi or 18 months", "Every 105,000 mi".  The book's
     *  list of mileages is not repeated: the line repeats at its usual gap (pointsPeriod), as the grid carries it on.  Evenly
     *  spaced points that don't start at the gap say where they start.  em: it also repeats every so many months, whatever
     *  the points' own months say (D187).  (first, then); the same words as web schedule.js pointsText. */
    fun pointsText(ds: List<Long>, ms: List<Long>, u: String = "mi", em: Int? = null): Pair<String?, String> {
        fun n(x: Long) = "%,d".format(java.util.Locale.US, x)
        val pts = ds.toSortedSet().toList()
        val mos = ms.toSortedSet().toList()
        fun both(d: Long, m: Long?) = "${n(d)} $u" + (m?.let { " or $it month${if (it == 1L) "" else "s"}" } ?: "")
        if (pts.isEmpty()) return null to "As stated in the manual"
        // A single point repeats at its own distance, as the grid carries it on (D148).
        if (pts.size == 1) return null to "Every ${both(pts[0], em?.toLong() ?: mos.firstOrNull())}"
        val p = pointsPeriod(pts)!!
        val pm = if (mos.size > 1) pointsPeriod(mos) else null
        val gaps = pts.zipWithNext { a, b -> b - a }
        val first = if (gaps.all { it == gaps[0] } && pts[0] != p) both(pts[0], mos.firstOrNull()) else null
        return first to "Every ${both(p, em?.toLong() ?: pm)}"
    }

    fun pointsPeriod(ds: List<Long>): Long? {
        val pts = ds.toSortedSet().toList()
        if (pts.isEmpty()) return null
        if (pts.size == 1) return pts[0]
        val count = HashMap<Long, Int>()
        var best: Long? = null; var bestN = 0
        for (i in 1 until pts.size) {
            val g = pts[i] - pts[i - 1]
            val n = (count[g] ?: 0) + 1
            count[g] = n
            if (n >= bestN) { best = g; bestN = n }
        }
        return best
    }

    /** The first point (the book's, then the pattern carried on) for which ok(point) is true. */
    fun pointsAfter(ds: List<Long>, ok: (Long) -> Boolean): Long? {
        val pts = ds.toSortedSet().toList()
        pts.firstOrNull(ok)?.let { return it }
        val step = pointsPeriod(pts) ?: return null
        if (step <= 0) return null
        var p = pts.last() + step
        while (!ok(p)) p += step
        return p
    }

    private fun occurrences(r: D?, end: Long): List<Long> {
        if (r == null) return emptyList()
        if ((r.t == "every" || r.t == "monitor") && r.d != null) {
            val out = mutableListOf<Long>()
            var p = r.fd ?: r.d
            while (p <= end) { out += p; p += r.d }
            return out
        }
        if (r.t == "points" && r.list.isNotEmpty()) {
            val pts = r.list.toSortedSet().toList()
            val out = pts.filter { it <= end }.toMutableList()
            val step = pointsPeriod(pts) ?: return out
            var p = pts.last() + step
            while (p <= end) { out += p; p += step }
            return out
        }
        return emptyList()
    }

    private fun nextAfter(r: D?, m: Long): Long? {
        if (r == null) return null
        if ((r.t == "every" || r.t == "monitor") && r.d != null) {
            val start = r.fd ?: r.d
            return if (m < start) start else start + (Math.floorDiv(m - start, r.d) + 1) * r.d
        }
        if (r.t == "points" && r.list.isNotEmpty()) return pointsAfter(r.list) { it > m }
        return null
    }

    /**
     * The mileage grid: the columns are every milestone a service is actually due at (5k, 10k, 15k, 20k… as the book lists
     * them, not a fixed step), from the first up to the book's last and on past the vehicle's mileage until every service's
     * next time is shown; a book's points carry on in the same pattern past its last page (D148).
     */
    fun grid(lines: List<GridLine>, unitIn: String, mileage: Long?): Grid {
        val unit = if (unitIn == "km") "km" else "mi"
        val ds = lines.map { it to distances(it.rule, unit) }
        var step = ds.filter { (it.second.t == "every" || it.second.t == "monitor") && it.second.d != null }.mapNotNull { it.second.d }.minOrNull() ?: 0L
        if (step == 0L) step = ds.filter { it.second.t == "points" }.flatMap { it.second.list }.minOrNull() ?: 0L
        if (step == 0L) step = if (unit == "km") 10000L else 5000L
        val oil = ds.firstOrNull { it.first.typeKey == "oil_change" && it.second.t == "every" && it.second.d != null }?.second
        val uses = ds.map { (line, r) -> line to (if (r.t == "with") oil else r) }
        var end = 8 * step
        for ((_, r) in ds) {
            if (r.t == "points") r.list.maxOrNull()?.let { end = maxOf(end, it) }
            r.fd?.let { end = maxOf(end, it) }
        }
        if (mileage != null) for ((_, r) in uses) nextAfter(r, mileage)?.let { end = maxOf(end, it) }
        // Milestones within 1% of each other are one column (a miles schedule on a km vehicle: 16,094 and 16,000 km).
        val lim = end + end / 100
        val occ = uses.associate { (line, r) -> line.id to occurrences(r, lim) }
        var cols = mutableListOf<Long>()
        val snap = HashMap<Long, Long>()
        for (p in occ.values.flatten().toSortedSet()) {
            if (cols.isNotEmpty() && p - cols.last() <= cols.last() / 100) snap[p] = cols.last()
            else { cols += p; snap[p] = p }
        }
        if (cols.isEmpty()) {
            end = maxOf(end, ceil((mileage ?: 0L).toDouble() / step).toLong() * step + 4 * step)
            var p = step
            while (p <= end) { cols += p; p += step }
        }
        cols = cols.takeLast(MAX_COLS).toMutableList()
        val keep = cols.toHashSet()
        val hits = LinkedHashMap<String, List<Long>>()
        for ((line, _) in uses) hits[line.id] = occ.getValue(line.id).mapNotNull { snap[it] }.filter { it in keep }.toSortedSet().toList()
        val next = cols.firstOrNull { it > (mileage ?: -1L) }
        return Grid(step, cols, next, hits)
    }

    /** The lines due at the next milestone once the vehicle is within LEAD of it (they go to Reminders). */
    fun remindNow(g: Grid, unit: String, mileage: Long?): List<String> {
        val next = g.next ?: return emptyList()
        if (mileage == null || next - mileage > LEAD.getValue(if (unit == "km") "km" else "mi")) return emptyList()
        return g.hits.filter { next in it.value }.keys.toList()
    }

    /** "30k" / "7.5k" / "500": a grid column's heading. */
    fun colText(p: Long): String = if (p >= 1000) (if (p % 1000 == 0L) "${p / 1000}k" else "%.1fk".format(java.util.Locale.US, p / 1000.0)) else "$p"

    /** The reminder a schedule line adds: the same id on the computer (server/app/schedule_grid.py reminder_id). */
    fun reminderId(itemId: String): String =
        java.util.UUID.nameUUIDFromBytes("ratchet-wrench:schedule-reminder:$itemId".toByteArray(Charsets.UTF_8)).toString()

    /** A reminder to add for a service due at the next milestone. */
    data class DueReminder(val id: String, val itemId: String, val typeKey: String, val title: String, val interval: Long,
                           val months: Int?, val lastDone: Long, val notes: String)

    /**
     * The reminders to add (IDENTICAL to schedule_grid.py add_due_reminders): the services due at the next milestone once the
     * vehicle is within LEAD of it.  shown: the lines that apply (Schedule.shown), in order.  knownIds: every reminder id on
     * this vehicle, deleted ones too (a reminder the owner deleted isn't added again); liveTypes: the service types the owner
     * already has a reminder for.
     */
    fun dueReminders(shown: List<SchedLine>, unitIn: String, mileage: Long?, knownIds: Set<String>, liveTypes: Set<String>): List<DueReminder> {
        if (mileage == null || shown.isEmpty()) return emptyList()
        val unit = if (unitIn == "km") "km" else "mi"
        val g = grid(shown.map { GridLine(it.id, it.rule, it.typeKey) }, unit, mileage)
        val next = g.next ?: return emptyList()
        val byId = shown.associateBy { it.id }
        return remindNow(g, unit, mileage).mapNotNull { itemId ->
            val it = byId.getValue(itemId)
            val rid = reminderId(itemId)
            if (rid in knownIds || (it.typeKey != null && it.typeKey in liveTypes)) return@mapNotNull null
            val r = distances(it.rule, unit)
            val every = if ((r.t == "every" || r.t == "monitor") && r.d != null) r.d else null
            val interval = every ?: next
            DueReminder(rid, itemId, it.typeKey ?: "custom", it.name.take(128), interval, Schedule.parseRule(it.rule).m, next - interval,
                "From the Service Schedule: due at ${"%,d".format(java.util.Locale.US, next)} $unit.")
        }
    }
}
