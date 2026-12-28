// SignDetail.kt — the readings behind a health sign (D202): what they were, when, and what the car was doing.
package com.ratchetwrench.app.domain.obd

/** One reading of a sign, and the other readings at that moment. */
data class SignMoment(val at: Long, val value: Double, val around: Map<String, Double>)

/** The last two weeks of a sign: the [drive] where it lay furthest apart, its [high] and [low], and
 * the [usual] range: from the 10th to the 90th percentile, which is what a swing is measured by (HealthSigns). */
data class SignDetail(val count: Int, val drive: List<SignMoment>, val high: SignMoment, val low: SignMoment, val usual: Pair<Double, Double>) {
    companion object {
        /** Fewer readings than this say something, but not much. */
        const val FEW = 60
        val AROUND = listOf("speed", "rpm", "load", "coolant", "throttle")

        fun of(rule: HealthSigns.Rule, moments: List<Pair<Long, Map<String, Double>>>): SignDetail? {
            val all = moments.mapNotNull { (at, v) -> v[rule.reading]?.takeIf { rule.use(v) }?.let { SignMoment(at, it, v.filterKeys { k -> k in AROUND }) } }.sortedBy { it.at }
            val l = all.lastOrNull()?.let { last -> all.filter { it.at > last.at - HealthSigns.WINDOW_DAYS * 86_400_000L } } ?: return null
            val drives = ArrayList<MutableList<SignMoment>>()
            for (m in l) if (drives.isEmpty() || m.at - drives.last().last().at > Trips.GAP_MS) drives.add(mutableListOf(m)) else drives.last().add(m)
            val drive = drives.maxByOrNull { d -> if (d.size < 2) -1.0 else d.maxOf { it.value } - d.minOf { it.value } }.orEmpty()
            val sorted = l.map { it.value }.sorted()
            return SignDetail(l.size, drive, l.maxBy { it.value }, l.minBy { it.value }, sorted[(0.1 * (l.size - 1)).toInt()] to sorted[(0.9 * (l.size - 1)).toInt()])
        }
    }
}

/** A minute of one sensor (time, value), and the average speed (km/h) in it. */
data class SwingTrace(val key: String, val speed: Double, val points: List<Pair<Long, Double>>) {
    val spread get() = if (points.isEmpty()) 0.0 else points.maxOf { it.second } - points.minOf { it.second }
}

/** While cruising, keeps the minute each rear O2 sensor moved most: one a day, the last [DAYS] days.  [saved] is what [save] gave. */
class SwingRecorder(saved: String) {
    private class Point(val at: Long, val value: Double, val speed: Double)
    private val best = parse(saved).toMutableList()
    private val minute = HashMap<String, ArrayDeque<Point>>()

    /** [read] = what was really asked this round, so a value isn't counted twice.  True when there is something new to keep. */
    fun add(now: Long, values: Map<String, Double>, read: Set<String>): Boolean {
        if (!HealthSigns.cruise(values)) { minute.clear(); return false }
        var changed = false
        for (k in KEYS) if (k in read) values[k]?.let { v ->
            val q = minute.getOrPut(k) { ArrayDeque() }
            if (q.isNotEmpty() && now - q.last().at > 15_000) q.clear()
            q.addLast(Point(now, v, values["speed"] ?: 0.0)); while (now - q.first().at > 60_000) q.removeFirst()
            if (q.size < LEAST) return@let
            val spread = q.maxOf { it.value } - q.minOf { it.value }
            val today = best.firstOrNull { it.key == k && it.points.first().first / DAY == now / DAY }
            // a clearly wider minute only, so a long drive doesn't write all the time
            if (today != null && spread < today.spread + 0.02) return@let
            if (today != null) best -= today
            best += SwingTrace(k, q.map { it.speed }.average(), q.map { it.at to it.value })
            while (best.count { it.key == k } > DAYS) best -= best.first { it.key == k }
            changed = true
        }
        return changed
    }

    fun save() = best.joinToString("\n") { t ->
        val from = t.points.first().first
        "${t.key};${t.speed.toInt()};$from;" + t.points.joinToString(",") { "${it.first - from}:${Math.round(it.second * 1000) / 1000.0}" }
    }

    companion object {
        val KEYS = listOf("o2b1s2_v", "o2b2s2_v")
        private const val DAYS = 7
        private const val LEAST = 8
        private const val DAY = 86_400_000L

        fun parse(s: String): List<SwingTrace> = s.lines().mapNotNull { l ->
            val f = l.split(';'); val from = f.getOrNull(2)?.toLongOrNull()
            if (f.size != 4 || from == null) null
            else SwingTrace(f[0], f[1].toDoubleOrNull() ?: 0.0, f[3].split(',').mapNotNull { p -> p.split(':').let { (it[0].toLongOrNull() ?: return@let null) to (it.getOrNull(1)?.toDoubleOrNull() ?: return@let null) } }.map { from + it.first to it.second })
                .takeIf { it.points.isNotEmpty() }
        }
    }
}
