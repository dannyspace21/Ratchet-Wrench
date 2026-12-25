// HealthSigns.kt — what Pulse's saved readings say about a part (D190).  A reading alone says little, so only a few that point at a part
// are used, each with the driving it needs (engine warm, engine off, ...), a healthy range, and the parts it is about.  Two numbers come
// out of the history: how it is now, and how it was before and after each service of that part.  The web has the same rules
// (web/js/health.js); both are checked by catalog/health_tests.json.  Made for Frodo (Sauron's test area).
package com.ratchetwrench.app.domain.obd

import kotlin.math.abs

/** One usable value of a sign at one moment (metric). */
data class HealthPoint(val at: Long, val value: Double)

/** How a sign is now: over its newest [HealthSigns.WINDOW_DAYS] days of readings. */
data class HealthNow(val rule: HealthSigns.Rule, val value: Double, val count: Int) {
    val healthy get() = rule.healthy(value)
}

/** A sign before and after one service. */
data class HealthChange(val rule: HealthSigns.Rule, val before: Double, val after: Double)

object HealthSigns {
    const val WINDOW_DAYS = 14
    /** Fewer readings than this on either side say nothing. */
    const val MIN_READINGS = 10
    private const val DAY = 86_400_000L

    /**
     * [reading] is the [Pids] key it is read from; [parts] are catalog keys, the likeliest first; [low]..[high] is the healthy range (null = no
     * limit); [peak] = the high end of the readings counts, not their average; [step] = a smaller change than this isn't worth telling;
     * [swing] = how far the readings spread counts, for a sensor that should hold steady.
     */
    data class Rule(val key: String, val label: String, val reading: String, val parts: List<String>, val low: Double?, val high: Double?,
                    val peak: Boolean, val step: Double, val swing: Boolean = false, val use: (Map<String, Double>) -> Boolean) {
        fun healthy(v: Double) = (low == null || v >= low) && (high == null || v <= high)
    }

    private fun running(v: Map<String, Double>) = (v["rpm"] ?: 0.0) > 400
    private fun warm(v: Map<String, Double>) = running(v) && (v["coolant"] ?: 0.0) >= 70
    /** A steady cruise.  Off the pedal, or flat out, the exhaust changes and the sensor after the catalyst rightly follows it. */
    private fun cruise(v: Map<String, Double>) = warm(v) && (v["speed"] ?: 0.0) >= 40 && (v["load"] ?: 0.0) in 15.0..70.0
    private val FUEL = listOf("air_filter", "fuel_filter", "fuel_system_cleaning")

    // General limits, set wide: a healthy car stays inside them whatever its make.
    val RULES = listOf(
        Rule("trim1", "Long fuel trim", "ltft1", FUEL, -10.0, 10.0, false, 3.0, use = ::warm),
        Rule("trim2", "Long fuel trim, bank 2", "ltft2", FUEL, -10.0, 10.0, false, 3.0, use = ::warm),
        Rule("rest", "Battery, engine off", "voltage", listOf("battery"), 12.2, null, false, 0.2) { v -> v["rpm"]?.let { it < 1 } == true },
        Rule("charge", "Charging", "voltage", listOf("alternator", "battery"), 13.0, 15.0, false, 0.3, use = ::running),
        Rule("hot", "Hottest coolant", "coolant", listOf("coolant", "thermostat", "radiator", "water_pump"), null, 110.0, true, 5.0, use = ::running),
        Rule("warm", "Coolant once warmed up", "coolant", listOf("thermostat"), 75.0, null, false, 5.0) { running(it) && (it["runtime"] ?: 0.0) >= 900 },
        Rule("atf", "Hottest transmission fluid", "atf_pan", listOf("transmission_fluid"), null, 107.0, true, 5.0) { true },
        Rule("oil", "Hottest engine oil", "oil", listOf("oil_change"), null, 130.0, true, 5.0) { true },
        Rule("rear1", "Rear O2 sensor swing", "o2b1s2_v", listOf("catalytic_converter", "exhaust"), null, 0.45, false, 0.15, swing = true, use = ::cruise),
        Rule("rear2", "Rear O2 sensor swing, bank 2", "o2b2s2_v", listOf("catalytic_converter", "exhaust"), null, 0.45, false, 0.15, swing = true, use = ::cruise),
    )

    /** The usable values of each rule out of saved [moments] (time, readings), oldest first.  Rules without any are left out. */
    fun points(moments: Sequence<Pair<Long, Map<String, Double>>>): Map<String, List<HealthPoint>> {
        val out = LinkedHashMap<String, MutableList<HealthPoint>>()
        for ((at, values) in moments) for (r in RULES) values[r.reading]?.let { if (r.use(values)) out.getOrPut(r.key) { ArrayList() }.add(HealthPoint(at, it)) }
        return out.mapValues { (_, l) -> l.sortedBy { it.at } }
    }

    private fun sum(rule: Rule, l: List<HealthPoint>, least: Int = MIN_READINGS): Double? {
        if (l.size < least) return null
        // from the 10th to the 90th percentile: once a minute is enough to tell a steady sensor from one that keeps swinging
        if (rule.swing) return l.map { it.value }.sorted().let { it[(0.9 * (l.size - 1)).toInt()] - it[(0.1 * (l.size - 1)).toInt()] }
        // the 95th percentile, so a single odd value isn't taken for the peak
        return if (rule.peak) l.map { it.value }.sorted()[(0.95 * (l.size - 1)).toInt()] else l.sumOf { it.value } / l.size
    }
    /** The newest two weeks of [l]. */
    private fun newest(l: List<HealthPoint>) = l.lastOrNull()?.let { last -> l.filter { it.at > last.at - WINDOW_DAYS * DAY } }.orEmpty()

    fun now(points: Map<String, List<HealthPoint>>): List<HealthNow> = RULES.mapNotNull { r ->
        val l = newest(points[r.key].orEmpty()); sum(r, l)?.let { HealthNow(r, it, l.size) }
    }

    /** The sign week by week, oldest first, for its graph.  A week with almost nothing is left out. */
    fun weekly(rule: Rule, l: List<HealthPoint>): List<HealthPoint> = l.groupBy { Math.floorDiv(it.at - 4 * DAY, 7 * DAY) }.toSortedMap().values
        .mapNotNull { w -> sum(rule, w, 3)?.let { HealthPoint(w.sumOf { p -> p.at / w.size.toDouble() }.toLong(), it) } }

    /**
     * What changed at each service of [part].  [services] = (id, start of that day in milliseconds).  Before: the two weeks up to that day.  After:
     * the newest two weeks since, so it says whether the change lasted.  Neither reaches past another service of the same part, and the day itself
     * is left out: it could be either.  Only changes worth telling.
     */
    fun changes(part: String, services: List<Pair<String, Long>>, points: Map<String, List<HealthPoint>>): Map<String, List<HealthChange>> {
        val days = services.map { it.second }.distinct().sorted()
        return services.associate { (id, day) ->
            val previous = days.lastOrNull { it < day }?.let { it + DAY } ?: Long.MIN_VALUE
            val next = days.firstOrNull { it > day } ?: Long.MAX_VALUE
            id to RULES.filter { part in it.parts }.mapNotNull { r ->
                val l = points[r.key].orEmpty()
                val before = sum(r, l.filter { it.at < day && it.at >= maxOf(previous, day - WINDOW_DAYS * DAY) })
                val after = sum(r, newest(l.filter { it.at >= day + DAY && it.at < next }))
                if (before == null || after == null || abs(after - before) < r.step) null else HealthChange(r, before, after)
            }
        }.filterValues { it.isNotEmpty() }
    }

    /** "healthy below 230°F", "healthy from 13.0 V to 15.0 V". */
    fun range(r: Rule, unit: String): String {
        val p = Pids.byKey.getValue(r.reading); fun t(v: Double) = Pids.text(p, v, unit)
        return "healthy " + when { r.low == null -> "below ${t(r.high!!)}"; r.high == null -> "above ${t(r.low)}"; else -> "from ${t(r.low)} to ${t(r.high)}" }
    }
    fun text(r: Rule, v: Double, unit: String) = Pids.text(Pids.byKey.getValue(r.reading), v, unit)
}
