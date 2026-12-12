// JobTime.kt — the Service Board and job time (D143), the same rules as web/js/jobtime.js.
// Both run the shared cases in catalog/job_time_tests.json (JobTimeTest here, web/tests/jobtime.test.mjs on the web).
// Pure Kotlin (no Android), so the logic tests run on the plain JVM too.
package com.ratchetwrench.app.domain

import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.Job
import com.ratchetwrench.app.data.Reminder
import com.ratchetwrench.app.data.VehicleRecall
import java.time.Instant

object JobTime {
    /** Done jobs stay in the Done column this long. */
    const val DONE_DAYS = 30L

    /** "1 h 55 min", "40 min", "2 h"; "" for no time. */
    fun durText(minutes: Int?): String {
        val m = minutes ?: return ""
        if (m <= 0) return ""
        val h = m / 60; val min = m % 60
        return when { h == 0 -> "$min min"; min == 0 -> "$h h"; else -> "$h h $min min" }
    }

    /** Hours and minutes boxes as they show a time: blank boxes for no time. */
    fun split(minutes: Int?): Pair<String, String> =
        if (minutes != null && minutes > 0) (minutes / 60).toString() to (minutes % 60).toString() else "" to ""

    /** The two boxes back to minutes; blank or zero = no time (null). */
    fun join(h: String, m: String): Int? {
        val hh = h.filter { it.isDigit() }.take(6).toIntOrNull(); val mm = m.filter { it.isDigit() }.take(6).toIntOrNull()
        if (hh == null && mm == null) return null
        val total = (hh ?: 0) * 60 + (mm ?: 0)
        return if (total > 0) minOf(total, 100_000) else null
    }

    private fun seconds(startedAt: String, nowMs: Long): Long =
        runCatching { maxOf(0L, (nowMs - Instant.parse(startedAt).toEpochMilli()) / 1000) }.getOrDefault(0L)

    /** The running timer, "0:23:05". */
    fun clockText(startedAt: String, nowMs: Long = System.currentTimeMillis()): String {
        val s = seconds(startedAt, nowMs)
        return "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60)
    }

    /** Whole minutes on the timer, at least 1 once it has started. */
    fun timerMinutes(startedAt: String, nowMs: Long = System.currentTimeMillis()): Int =
        maxOf(1, Math.round(seconds(startedAt, nowMs) / 60.0).toInt())

    private fun timed(e: Entry) = e.deleted_at == null && e.performed_by != "shop" && (e.minutes ?: 0) > 0

    /** A record's job name for grouping: the custom name, or the type's label. */
    fun jobName(e: Entry, label: (String) -> String): String =
        if (e.type_key == "custom" || e.type_key.isBlank()) e.custom_type.ifBlank { e.description.ifBlank { "Custom" } } else label(e.type_key)

    data class Diy(val jobs: Int, val minutes: Int, val partsCents: Int, val savedCents: Int?, val shopCents: Int?)

    /** DIY time on a list of records: hours worked and, with a shop rate, what a shop would have charged and what you saved. */
    fun diy(entries: List<Entry>, rateCents: Int?): Diy {
        val list = entries.filter(::timed)
        val minutes = list.sumOf { it.minutes ?: 0 }
        val parts = list.sumOf { it.parts_cost_cents ?: it.cost_cents ?: 0 }
        val rate = rateCents?.takeIf { it > 0 }
        val saved = rate?.let { Math.round(minutes / 60.0 * it).toInt() }
        return Diy(list.size, minutes, parts, saved, saved?.let { parts + it })
    }

    /** Minutes worked in each month of a year (12 numbers, January first). */
    fun byMonth(entries: List<Entry>, year: Int): IntArray {
        val out = IntArray(12)
        for (e in entries.filter(::timed)) if (e.date.startsWith("$year-") && e.date.length >= 7) {
            val m = e.date.substring(5, 7).toIntOrNull() ?: continue
            if (m in 1..12) out[m - 1] += e.minutes ?: 0
        }
        return out
    }

    data class Avg(val name: String, val avg: Int, val count: Int)

    /** Average minutes per job name, most-timed first. */
    fun averages(entries: List<Entry>, label: (String) -> String): List<Avg> =
        entries.filter(::timed).groupBy { jobName(it, label) }
            .map { (k, v) -> Avg(k, Math.round(v.sumOf { it.minutes ?: 0 }.toDouble() / v.size).toInt(), v.size) }
            .sortedWith(compareByDescending<Avg> { it.count }.thenBy { it.name })

    /** "You usually take…": the average of your timed DIY records of the same kind on this vehicle (null if none). */
    fun usual(entries: List<Entry>, vehicleId: String, typeKey: String, title: String, label: (String) -> String): Int? {
        val want = if (typeKey.isNotBlank() && typeKey != "custom") label(typeKey) else title
        val list = entries.filter { timed(it) && it.vehicle_id == vehicleId && jobName(it, label) == want }
        return if (list.isEmpty()) null else Math.round(list.sumOf { it.minutes ?: 0 }.toDouble() / list.size).toInt()
    }

    data class Trend(val name: String, val times: List<Pair<String, Int>>) { val change: Int get() = times.last().second - times.first().second }

    /** Getting faster: each job timed at least twice, oldest time first; biggest improvement first. */
    fun trends(entries: List<Entry>, label: (String) -> String): List<Trend> =
        entries.filter(::timed).sortedBy { it.date }.groupBy { jobName(it, label) }
            .filter { it.value.size >= 2 }.map { (k, v) -> Trend(k, v.map { it.date to (it.minutes ?: 0) }) }
            .sortedWith(compareBy<Trend> { it.change }.thenBy { it.name })

    /** Minutes by system (the catalog category of each record's type), largest first. */
    fun bySystem(entries: List<Entry>, categoryOf: (String) -> String?): List<Pair<String, Int>> =
        entries.filter(::timed).groupBy { categoryOf(it.type_key) ?: "Other" }.map { (k, v) -> k to v.sumOf { it.minutes ?: 0 } }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })

    /** One card on the board.  job is null for a card the app put in Coming up by itself (a due reminder or an open recall). */
    data class Card(val key: String, val vehicleId: String, val title: String, val typeKey: String, val job: Job?, val reminder: Reminder?,
                    val recall: VehicleRecall?, val dueStatus: String? = null)

    data class Columns(val up: List<Card>, val parts: List<Card>, val inProgress: List<Card>, val done: List<Card>)

    /**
     * The board's four columns.  [reminders] come with their due status ("overdue", "due_soon", "ok"…).
     * Coming up: overdue reminders and open recalls (a "park it" recall first), then due soon, then jobs you added.
     */
    fun columns(jobs: List<Job>, reminders: List<Pair<Reminder, String>>, recalls: List<VehicleRecall>, nowMs: Long,
                label: (String) -> String): Columns {
        val active = jobs.filter { it.deleted_at == null && it.status != "done" }
        fun taken(id: String, f: (Job) -> String?) = active.any { f(it) == id }
        val statusOf = reminders.associate { it.first.id to it.second }
        fun card(j: Job) = Card("job:${j.id}", j.vehicle_id, j.title, j.type_key.ifBlank { "custom" }, j,
            reminders.firstOrNull { it.first.id == j.reminder_id }?.first, recalls.firstOrNull { it.id == j.recall_id },
            j.reminder_id?.let { statusOf[it] })
        val up = buildList {
            reminders.filter { (r, s) -> r.deleted_at == null && r.enabled && (s == "overdue" || s == "due_soon") && !taken(r.id) { it.reminder_id } }
                .forEach { (r, s) -> add(Card("rem:${r.id}", r.vehicle_id, r.title.ifBlank { label(r.type_key) }, r.type_key, null, r, null, s)) }
            recalls.filter { it.deleted_at == null && it.status == "open" && !taken(it.id) { j -> j.recall_id } }
                .forEach { add(Card("rec:${it.id}", it.vehicle_id, "Recall: ${it.component.ifBlank { it.campaign }}", "recall", null, null, it)) }
            active.filter { it.status == "up" }.forEach { add(card(it)) }
        }
        fun rank(c: Card) = when {
            c.recall?.park_it == true -> -1
            c.dueStatus == "overdue" && c.reminder != null -> 0
            c.recall != null -> 1
            c.dueStatus == "due_soon" && c.reminder != null -> 2
            else -> 3
        }
        val cutoff = nowMs - DONE_DAYS * 86_400_000L
        fun ms(t: String?) = t?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
        val done = jobs.filter { it.deleted_at == null && it.status == "done" && ms(it.done_at ?: it.updated_at) >= cutoff }
            .sortedByDescending { ms(it.done_at) }.map(::card)
        return Columns(up.sortedBy(::rank), active.filter { it.status == "parts" }.map(::card),
            active.filter { it.status == "in_progress" }.map(::card), done)
    }

    /** Where a stopped job goes back to: Get parts while something is still to buy, otherwise Coming up. */
    fun stoppedStatus(items: List<com.ratchetwrench.app.data.ShoppingItem>): String =
        if (items.any { it.deleted_at == null && !it.purchased }) "parts" else "up"

    /** A job's basket items: the ones made for it, plus (for a reminder's job) the ones added from that reminder. */
    fun jobItems(job: Job, shopping: List<com.ratchetwrench.app.data.ShoppingItem>) =
        shopping.filter { it.deleted_at == null && (it.job_id == job.id || (job.reminder_id != null && it.job_id == null && it.reminder_id == job.reminder_id)) }
}
