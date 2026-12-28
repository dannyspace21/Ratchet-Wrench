// Odometer.kt — reads the car's own odometer, so it can replace the mileage in the app (D200).  Cars from about 2019 on have a standard
// reading for it; for older ones the manufacturer's requests are tried, a few seconds apart.  None of those is certain for every model,
// so a value has to be read twice, and unless it is close to the mileage in the app the owner is asked before it is used.
package com.ratchetwrench.app.domain.obd

import kotlin.math.abs

/**
 * Finds the car's odometer among [asks] and remembers it.  [saved] is what [save] gave last time; [standard] = the car has the standard
 * reading, which goes first.
 */
class OdometerFinder(asks: List<MakerAsk>, saved: String, standard: Boolean) {
    private val old = saved.split(';')
    @Volatile var trusted = old.getOrNull(1) == "1"; private set
    private val refused = old.getOrNull(2).orEmpty().split(',').filter { it.isNotEmpty() }.toMutableSet()
    private val sources = (if (standard) listOf(STANDARD to null) else emptyList<Pair<String, MakerAsk?>>()) +
        asks.filter { a -> a.sensors.any { it.same == "odometer" } }.map { it.id to it }.distinctBy { it.first }.take(MOST)
    private val tried = HashSet<String>()
    /** The source in use. */
    @Volatile var source: String? = old[0].takeIf { s -> s !in refused && sources.any { it.first == s } }; private set
    private var last: Double? = null
    private var nextAt = 0L
    /** What each source said, for the connection log. */
    val notes = ArrayList<String>()

    init { if (source == null) trusted = false }

    val searched get() = source == null && sources.all { it.first in tried || it.first in refused }
    val isStandard get() = source == STANDARD
    fun save() = "${source.orEmpty()};${if (trusted) 1 else 0};${refused.joinToString(",")}"

    /** The owner agreed, or the value matched. */
    fun trust() { trusted = true }
    /** The owner says that isn't the odometer: never used again, and the next one is tried. */
    @Synchronized fun refuse() { source?.let { refused += it }; source = null; trusted = false; last = null; nextAt = 0 }

    /** Kilometres once a source has answered twice alike, or null.  [still]: computers with unusual addresses are only looked for while the car stands still. */
    suspend fun read(elm: Elm327, now: Long, still: Boolean, standardKm: Double?): Double? {
        val s = source
        if (s == null) {
            val (id, ask) = sources.firstOrNull { (id, a) -> id !in tried && id !in refused && (a == null || still || elm.reachesEasily(a.route)) } ?: return null
            if (ask == null && standardKm == null) return null   // it takes its turn with the other readings
            tried += id
            val km = value(elm, id, ask, standardKm) ?: return null
            source = id; last = km; nextAt = 0
            return null
        }
        if (s == STANDARD) { val km = standardKm?.takeIf { it in REAL } ?: return null; val same = last?.let { near(it, km) } == true; last = km; return km.takeIf { same } }
        if (now < nextAt) return null
        val km = value(elm, s, sources.first { it.first == s }.second, null)
        nextAt = now + if (last == null || km == null) 5_000 else EVERY_MS
        val same = km != null && last?.let { near(it, km) } == true
        if (km != null) last = km
        return km.takeIf { same }
    }

    private suspend fun value(elm: Elm327, id: String, ask: MakerAsk?, standardKm: Double?): Double? {
        if (ask == null) return standardKm?.takeIf { it in REAL }
        val reply = elm.ask(ask)
        val km = reply?.let(ask::data)?.let { d -> ask.sensors.firstOrNull { it.same == "odometer" }?.read(d) }?.takeIf { it in REAL }
        if (notes.size < 20) notes += "$id = ${reply?.replace(Regex("[\\r\\n>]+"), " ")?.trim()?.take(40) ?: "not reachable"}"
        return km
    }

    /** An odometer only goes up, and not by much in half a minute (or while the app was away for a moment). */
    private fun near(before: Double, now: Double) = now - before in -0.01..20.0

    companion object {
        const val STANDARD = "01A6"
        private const val MOST = 12
        private const val EVERY_MS = 30_000L
        private val REAL = 100.0..2_000_000.0

        /** The mileage as the dash shows it.  Whole kilometres are taken at their middle, so a mile isn't lost to rounding. */
        fun shown(km: Double, unit: String): Int = ((km + if (km % 1.0 == 0.0) 0.5 else 0.05) * if (unit == "mi") 0.62137119 else 1.0).toInt()

        /** So close to the mileage in the app that it can only be the odometer. */
        fun close(car: Int, app: Int) = abs(car - app) <= maxOf(200, app / 50)
    }
}
