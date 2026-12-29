// Tires.kt — tire pressure by wheel for Pulse > Live > Tires (D206).  Many cars give a pressure for each wheel among the manufacturer's sensors
// (MakerBook).  Some only number the sensors, and most aren't confirmed for the exact model and year: those are never called low until the
// owner has checked one with a gauge.  Cars without pressures (their light counts wheel turns) use what the owner measures.
package com.ratchetwrench.app.domain.obd

import java.time.Instant
import java.time.ZoneId

/** Where the four pressures come from, in the order of [Tires.WHEELS].  [placed] = the car says which wheel each one is. */
data class TireSource(val keys: List<String>, val placed: Boolean, /** OBDb confirmed them on this model and year. */ val sure: Boolean)

/** The first pressures of one day (psi), before the drive warmed the tires.  Null = that wheel gave nothing. */
data class TireDay(val at: Long, val psi: List<Double?>)

/** What the owner told us: which sensor sits at which wheel, whether the readings can be trusted, and since when (tires rotated). */
data class TireSetup(val order: List<Int> = listOf(0, 1, 2, 3), val trusted: Boolean? = null, val since: Long = 0, val gauge: List<TireDay> = emptyList(),
                     /** The sensors found last time, for when the car isn't connected. */ val source: TireSource? = null) {
    fun save() = listOf(order.joinToString(""), when (trusted) { true -> "y"; false -> "n"; null -> "" }, since.toString(),
        gauge.takeLast(60).joinToString("|") { d -> "${d.at}:" + d.psi.joinToString(",") { it?.toString().orEmpty() } },
        source?.let { (it.keys + listOf(if (it.placed) "1" else "0", if (it.sure) "1" else "0")).joinToString(",") }.orEmpty()).joinToString(";")

    companion object {
        fun parse(s: String): TireSetup {
            val f = s.split(';'); if (f.size != 5) return TireSetup()
            val order = f[0].map { it - '0' }.takeIf { it.sorted() == listOf(0, 1, 2, 3) } ?: return TireSetup()
            return TireSetup(order, when (f[1]) { "y" -> true; "n" -> false; else -> null }, f[2].toLongOrNull() ?: 0, f[3].split('|').mapNotNull { d ->
                val at = d.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
                TireDay(at, d.substringAfter(':').split(',').map { it.toDoubleOrNull() }.takeIf { it.size == 4 } ?: return@mapNotNull null)
            }, f[4].split(',').takeIf { it.size == 6 }?.let { TireSource(it.take(4), it[4] == "1", it[5] == "1") })
        }
    }
}

object Tires {
    val WHEELS = listOf("Front left", "Front right", "Rear left", "Rear right")
    const val PSI_PER_KPA = 0.1450377
    /** The light on the dash comes on about a quarter under the door sticker. */
    const val LIGHT = 0.75

    /** Trucks list an outer and an inner rear wheel; with two rear wheels only the outer ones answer. */
    private val NOT = Regex("suspension|set ?point|specified|warning|altitude|spare|inner|set 2|brake", RegexOption.IGNORE_CASE)
    private val NUMBER = Regex("""(?:tire|wheel|sensor)\s*#?\s*([1-4])\b""", RegexOption.IGNORE_CASE)

    /** Which wheel a sensor's name means (0 to 3), and whether the name says the place (true) or only a number (false).  Null = not a tire's pressure. */
    fun wheel(p: Pid): Pair<Int, Boolean>? {
        if (p.measure != "press" || p.group != "tires" || !p.label.contains("pressure", true) || NOT.containsMatchIn(p.label)) return null
        val w = p.label.lowercase().split(Regex("[^a-z]+"))
        val front = "front" in w; val rear = "rear" in w; val left = "left" in w; val right = "right" in w
        if (front != rear && left != right) return ((if (front) 0 else 2) + (if (left) 0 else 1)) to true
        return NUMBER.find(p.label)?.let { it.groupValues[1].toInt() - 1 to false }
    }

    /** The four sensors to use out of everything the car gives: a complete set, confirmed and named ones first. */
    fun source(pids: List<Pid>, sure: Set<String>): TireSource? {
        // sensors that differ only in the wheel belong together ("Tire 1 current pressure", "Tire 2 current pressure", …)
        fun family(l: String) = l.lowercase().replace(Regex("front|rear|left|right|outer|[1-4]"), "").filter { it.isLetter() }
        return pids.mapNotNull { p -> wheel(p)?.let { p to it } }.groupBy { (p, w) -> family(p.label) to w.second }.mapNotNull { (_, l) ->
            val by = l.associate { (p, w) -> w.first to p.key }
            if (by.size < 4) null else (0..3).map { by.getValue(it) }.let { k -> TireSource(k, l[0].second.second, k.all { it in sure }) }
        }.maxByOrNull { (if (it.sure) 2 else 0) + (if (it.placed) 1 else 0) }
    }

    /** The psi of each wheel, sensors put in the owner's order.  A sensor that sleeps answers zero: that is no reading, not a flat. */
    fun read(s: TireSource, setup: TireSetup, v: Map<String, Double>): List<Double?> = (0..3).map { w -> v[s.keys[setup.order[w]]]?.let { it * PSI_PER_KPA }?.takeIf { it in 3.0..150.0 } }

    /** The pressures can be called low: confirmed for this car and named by wheel, or checked by the owner. */
    fun trusted(s: TireSource, setup: TireSetup) = setup.trusted ?: (s.sure && s.placed)

    /** The sticker's psi for a spec like "35 psi", "240 kPa (35 psi)" or "2.4 bar". */
    fun sticker(text: String?): Double? {
        if (text == null) return null
        fun n(unit: String) = Regex("""(\d{1,3}(?:\.\d+)?)\s*$unit""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.toDoubleOrNull()
        return (n("psi") ?: n("kpa")?.let { it * PSI_PER_KPA } ?: n("bar")?.let { it * 14.50377 } ?: Regex("""^\s*(\d{2,3}(?:\.\d+)?)\s*$""").find(text)?.groupValues?.get(1)?.toDoubleOrNull())?.takeIf { it in 15.0..150.0 }
    }

    /** What each wheel should have: front and rear from the sticker, or null. */
    fun want(front: String?, rear: String?): List<Double>? { val f = sticker(front) ?: sticker(rear) ?: return null; val r = sticker(rear) ?: f; return listOf(f, f, r, r) }

    /** The wheel that is low, or null: a quarter under the sticker, or without one a fifth under the middle of the other three. */
    fun low(psi: List<Double?>, want: List<Double>?): Int? = psi.indices.filter { i ->
        val x = psi[i] ?: return@filter false
        if (want != null) x <= want[i] * LIGHT + 0.25
        else psi.filterIndexed { j, y -> j != i && y != null }.map { it!! }.sorted().let { o -> o.size == 3 && x <= o[1] * 0.8 }
    }.minByOrNull { psi[it]!! / (want?.get(it) ?: 1.0) }

    /** One entry a day from the saved readings, oldest first: the first of the day is the coldest.  Rotating the tires starts it again. */
    fun days(moments: List<Pair<Long, Map<String, Double>>>, s: TireSource, setup: TireSetup, zone: ZoneId = ZoneId.systemDefault()): List<TireDay> {
        val out = LinkedHashMap<Any, TireDay>()
        for ((at, v) in moments) {
            if (at < setup.since) continue
            val psi = read(s, setup, v); if (psi.all { it == null }) continue
            val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
            // only changed values are saved, so a day's four can be spread over a few moments
            out[day] = out[day]?.let { d -> d.copy(psi = d.psi.mapIndexed { i, x -> x ?: psi[i] }) } ?: TireDay(at, psi)
        }
        return out.values.toList()
    }

    data class Leak(val wheel: Int, /** psi lost more than the other tires, each week. */ val perWeek: Double)
    /** The wheel going down while the others hold.  Weather moves all four together, so each is measured against the middle of the others. */
    fun leak(days: List<TireDay>): Leak? {
        val d = days.filter { x -> x.psi.all { it != null } }
        if (d.size < 4) return null
        val weeks = (d.last().at - d.first().at) / 604_800_000.0; if (weeks < 1) return null
        fun lead(x: TireDay, i: Int) = x.psi[i]!! - x.psi.filterIndexed { j, _ -> j != i }.map { it!! }.sorted()[1]
        return (0..3).map { i -> i to d.takeLast(2).map { lead(it, i) }.average() - d.take(2).map { lead(it, i) }.average() }.minBy { it.second }
            .takeIf { it.second <= -3 }?.let { (i, lost) -> Leak(i, -lost / weeks) }
    }
}
