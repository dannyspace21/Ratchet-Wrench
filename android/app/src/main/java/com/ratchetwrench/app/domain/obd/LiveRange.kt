// LiveRange.kt — what is normal for a live reading at this moment, for what the engine is doing (D206).  Used to colour the Live page and the
// engine map; it never raises a warning (LiveWatch does that).  Metric, like everything in Pids.  The limits are general ones, set wide, and
// the same as the health signs' where there is one (HealthSigns), so the two pages never disagree about a number.
package com.ratchetwrench.app.domain.obd

object LiveRange {
    private fun running(v: Map<String, Double>) = (v["rpm"] ?: 0.0) > 400
    private fun warm(v: Map<String, Double>) = (v["coolant"] ?: 0.0) >= 75
    private fun still(v: Map<String, Double>) = v["speed"].let { it != null && it < 1 }

    /** The normal range, or null when there is nothing to judge (no limit is known, or the engine isn't warm yet). */
    fun normal(key: String, v: Map<String, Double>): ClosedFloatingPointRange<Double>? = when (key) {
        "coolant" -> if (warm(v)) 75.0..110.0 else null
        "voltage" -> if (running(v)) 13.0..15.0 else null
        "atf_pan" -> if ((v[key] ?: 0.0) >= 60) 60.0..107.0 else null
        "oil" -> if ((v[key] ?: 0.0) >= 70) 70.0..135.0 else null
        "ltft1", "ltft2", "trim1", "trim2" -> if (running(v) && warm(v)) -10.0..10.0 else null
        "rpm" -> if (running(v) && warm(v) && still(v) && (v["rpm"] ?: 0.0) < 1_500 && (v["throttle"] ?: 0.0) < 25) 500.0..1_000.0 else null
        else -> null
    }

    fun outside(key: String, v: Map<String, Double>): Boolean { val x = v[key] ?: return false; val n = normal(key, v) ?: return false; return x !in n }

    /** The ends of the bar beside a reading; null = the lowest and highest of this drive. */
    fun scale(key: String): ClosedFloatingPointRange<Double>? = when {
        key == "coolant" || key == "atf_pan" || key == "oil" -> 20.0..135.0
        key == "voltage" -> 11.0..16.0
        key == "rpm" -> 0.0..6_000.0
        key == "speed" -> 0.0..130.0
        key.startsWith("ltft") || key.startsWith("stft") || key.startsWith("trim") -> -25.0..25.0
        else -> Pids.byKey[key]?.takeIf { it.unit == "%" && it.bytes == 1 && it.decimals == 0 }?.let { 0.0..100.0 }
    }

    /** Short and long fuel trim of a bank together: how much fuel the computer really adds or takes away. */
    fun trim(v: Map<String, Double>, bank: Int): Double? = v["ltft$bank"]?.let { long -> v["stft$bank"]?.let { it + long } }

    /** What the engine is doing, in a few words. */
    fun state(v: Map<String, Double>): String = when {
        v["rpm"] == null -> ""
        !running(v) -> "Engine off"
        still(v) -> if ((v["rpm"] ?: 0.0) > 1_500) "Standing still" else if (warm(v)) "Idling" else "Warming up"
        else -> "Driving"
    }
}

/** Which readings to show at the top as outside normal.  One odd value doesn't put a reading there, and one good value doesn't take it away. */
class OutsideNow {
    private val since = HashMap<String, Long>(); private val last = HashMap<String, Long>()
    fun update(now: Long, v: Map<String, Double>): Set<String> {
        for (k in v.keys) if (LiveRange.outside(k, v)) { since.getOrPut(k) { now }; if (now - since.getValue(k) >= HOLD_MS) last[k] = now } else since.remove(k)
        last.entries.removeAll { (k, at) -> k !in v || now - at > STAY_MS }
        return last.keys.toSet()
    }
    companion object { const val HOLD_MS = 3_000L; const val STAY_MS = 20_000L }
}
