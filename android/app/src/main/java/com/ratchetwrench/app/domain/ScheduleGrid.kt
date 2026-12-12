// ScheduleGrid.kt — the Service Schedule's mileage grid (issue #118): one column per milestone, a dot where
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
    private const val MAX_COLS = 40

    private class D(val t: String, val d: Long?, val list: List<Long>, val fd: Long?)

    /** Math.round as the web app rounds (halves up). */
    private fun jsRound(x: Double): Long = floor(x + 0.5).toLong()

    private fun distances(rule: String, unit: String): D {
        val r = Schedule.parseRule(rule)
        val f = if ((r.u ?: unit) == unit) 1.0 else if (unit == "km") KM_PER_MI else 1 / KM_PER_MI
        fun c(x: Double?): Long? = if (x == null || x == 0.0) null else jsRound(x * f)
        return D(r.t, c(r.d), r.dl.mapNotNull { c(it) }, c(r.fd))
    }

    fun grid(lines: List<GridLine>, unitIn: String, mileage: Long?): Grid {
        val unit = if (unitIn == "km") "km" else "mi"
        val ds = lines.map { it to distances(it.rule, unit) }
        var step = ds.filter { (it.second.t == "every" || it.second.t == "monitor") && it.second.d != null }.mapNotNull { it.second.d }.minOrNull() ?: 0L
        if (step == 0L) step = ds.filter { it.second.t == "points" }.flatMap { it.second.list }.minOrNull() ?: 0L
        if (step == 0L) step = if (unit == "km") 10000L else 5000L
        var end = maxOf(8 * step, ceil((mileage ?: 0L).toDouble() / step).toLong() * step + 4 * step)
        for ((_, r) in ds) {
            if (r.t == "points") r.list.maxOrNull()?.let { end = maxOf(end, it) }
            r.fd?.let { end = maxOf(end, it) }
        }
        end = minOf(ceil(end.toDouble() / step).toLong() * step, MAX_COLS * step)
        val cols = mutableListOf<Long>()
        var p = step
        while (p <= end) { cols += p; p += step }
        val tol = step / 2.0
        fun at(r: D, p: Long): Boolean {
            if ((r.t == "every" || r.t == "monitor") && r.d != null) {
                val start = r.fd ?: r.d
                if (p < start - tol) return false
                val rem = (((p - start) % r.d) + r.d) % r.d
                return rem < tol || r.d - rem < tol
            }
            if (r.t == "points") return r.list.any { abs((p - it).toDouble()) < tol }
            return false
        }
        val oil = ds.firstOrNull { it.first.typeKey == "oil_change" && it.second.t == "every" && it.second.d != null }?.second
        val hits = LinkedHashMap<String, List<Long>>()
        for ((line, r) in ds) {
            val use = if (r.t == "with") oil else r
            hits[line.id] = if (use == null) emptyList() else cols.filter { at(use, it) }
        }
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
