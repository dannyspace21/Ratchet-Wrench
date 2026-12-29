// FuelSplit.kt — where a trip's fuel went (D206): idling, warming up, stop and go, or highway.  Worked out of the trip's saved snapshots, about
// one a minute, so it is close rather than exact.  A trip without a fuel figure has none.
package com.ratchetwrench.app.domain.obd

data class FuelSplit(val litres: Map<Kind, Double>, val minutes: Map<Kind, Double>) {
    enum class Kind(val label: String, val about: String) {
        IDLE("Idling", "Engine on, car standing still."),
        WARM("Warming up", "A cold engine burns extra fuel."),
        TOWN("Stop and go", "Lights, turns and pulling away."),
        ROAD("Highway", "Steady driving above 50 mph."),
    }
    val total get() = litres.values.sum()
    fun share(k: Kind) = (litres[k] ?: 0.0) / total
    /** Whole percents that add up to 100. */
    val percents: Map<Kind, Int> by lazy {
        val raw = Kind.entries.associateWith { share(it) * 100 }; val out = raw.mapValues { it.value.toInt() }.toMutableMap()
        raw.entries.sortedByDescending { it.value - it.value.toInt() }.take(100 - out.values.sum()).forEach { out[it.key] = out.getValue(it.key) + 1 }
        out
    }
    val most get() = litres.maxBy { it.value }.key

    companion object {
        private const val ROAD_KMH = 80.0       // about 50 mph
        private const val WARM_C = 65.0
        private const val IDLE_L_H = 0.9        // when the idle's own rate was never saved
        private const val STEP_MS = 3 * 60_000L

        fun of(t: DriveTrip): FuelSplit? {
            val all = t.points.filter { Trips.LITRES in it.second }
            if ((t.litres ?: 0.0) <= 0 || all.size < 2) return null
            val rates = all.filter { (it.second["speed"] ?: 1.0) < 1 && (it.second["rpm"] ?: 0.0) > 400 }.mapNotNull { FuelRate.of(it.second, true) }
            val rate = if (rates.isEmpty()) IDLE_L_H else rates.average()
            val l = Kind.entries.associateWith { 0.0 }.toMutableMap(); val m = Kind.entries.associateWith { 0.0 }.toMutableMap()
            fun kind(a: Map<String, Double>, b: Map<String, Double>): Kind {
                val warm = listOfNotNull(a["coolant"], b["coolant"]).let { it.isEmpty() || it.average() >= WARM_C }
                return if (!warm) Kind.WARM else if (((a["speed"] ?: 0.0) + (b["speed"] ?: 0.0)) / 2 >= ROAD_KMH) Kind.ROAD else Kind.TOWN
            }
            fun put(k: Kind, litres: Double, minutes: Double) { l[k] = l.getValue(k) + litres; m[k] = m.getValue(k) + minutes }
            // what was burned before the first snapshot
            all[0].second.let { p -> put(kind(p, p), p.getValue(Trips.LITRES), 0.0) }
            for ((a, b) in all.zipWithNext()) {
                val burned = (b.second.getValue(Trips.LITRES) - a.second.getValue(Trips.LITRES)).coerceAtLeast(0.0)
                val time = (b.first - a.first).coerceAtMost(STEP_MS) / 60_000.0
                val stood = (((b.second[Trips.IDLE] ?: 0.0) - (a.second[Trips.IDLE] ?: 0.0)) / 60).coerceIn(0.0, time)
                val moving = kind(a.second, b.second)
                // standing still while cold is warming up, not wasted idling
                val idle = if (time - stood < 0.05) burned else minOf(burned, stood / 60 * rate)
                put(if (moving == Kind.WARM) Kind.WARM else Kind.IDLE, idle, stood)
                put(moving, burned - idle, time - stood)
            }
            return FuelSplit(l, m).takeIf { it.total > 0 }
        }
    }
}
