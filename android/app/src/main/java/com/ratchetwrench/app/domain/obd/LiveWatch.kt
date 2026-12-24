// LiveWatch.kt — looks at the live readings for trouble while driving, before the car sets a code.  A reading has to stay past its
// limit for a while, so one odd value never raises a warning.  The limits are general ones, set wide so a healthy car stays quiet.
package com.ratchetwrench.app.domain.obd

/** [high] = act now (red); otherwise have it looked at (orange).  [reading] is the [Pids] key it is about. */
data class LiveAlert(val key: String, val title: String, val advice: String, val high: Boolean, val reading: String)

class LiveWatch {
    private class Rule(val alert: LiveAlert, val seconds: Int, val bad: (Map<String, Double>) -> Boolean)
    private val since = HashMap<String, Long>()

    /** The warnings that apply right now, the serious ones first.  [now] in milliseconds. */
    fun update(now: Long, values: Map<String, Double>): List<LiveAlert> = RULES.filter { r ->
        if (!r.bad(values)) { since.remove(r.alert.key); false } else now - since.getOrPut(r.alert.key) { now } >= r.seconds * 1000L
    }.map { it.alert }.sortedByDescending { it.high }

    private companion object {
        fun running(v: Map<String, Double>) = (v["rpm"] ?: 0.0) > 400
        fun trim(v: Map<String, Double>, bank: Int): Double? = v["ltft$bank"]?.let { long -> v["stft$bank"]?.let { it + long } }
            ?.takeIf { running(v) && (v["coolant"] ?: 0.0) >= 70 }

        val RULES = listOf(
            Rule(LiveAlert("hot", "Engine is overheating", "Stop when it's safe, turn the engine off and let it cool before checking the coolant.", true, "coolant"), 10) { (it["coolant"] ?: 0.0) >= 118 },
            Rule(LiveAlert("atf", "Transmission fluid is very hot", "Ease off, or stop and let it idle in Park until it cools.", true, "atf_pan"), 20) { (it["atf_pan"] ?: 0.0) >= 130 },
            Rule(LiveAlert("oil", "Engine oil is very hot", "Ease off and let it cool. Check the oil level when you stop.", true, "oil"), 20) { (it["oil"] ?: 0.0) >= 145 },
            Rule(LiveAlert("lowv", "Battery isn't charging", "The voltage is low with the engine running. Check the alternator, belt and battery.", true, "voltage"), 60) { running(it) && (it["voltage"] ?: 99.0) < 12.0 },
            Rule(LiveAlert("highv", "Charging voltage is too high", "This can damage the battery. Check the alternator and its regulator.", false, "voltage"), 30) { (it["voltage"] ?: 0.0) > 15.5 },
            Rule(LiveAlert("lean1", "Engine is running lean", "It's adding a lot of extra fuel. Look for an air leak, a dirty air flow sensor or low fuel pressure.", false, "ltft1"), 60) { v -> (1..2).any { (trim(v, it) ?: 0.0) >= 25 } },
            Rule(LiveAlert("rich1", "Engine is running rich", "It's taking a lot of fuel away. Look for a leaking injector or high fuel pressure.", false, "ltft1"), 60) { v -> (1..2).any { (trim(v, it) ?: 0.0) <= -25 } },
            Rule(LiveAlert("cat", "Catalyst is very hot", "This often comes from a misfire. Drive gently and read the codes.", false, "cat_b1s1"), 20) { v -> listOf("cat_b1s1", "cat_b2s1").any { (v[it] ?: 0.0) >= 950 } },
        )
    }
}
