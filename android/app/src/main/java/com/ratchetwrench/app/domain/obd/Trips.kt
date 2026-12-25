// Trips.kt — trips, counted while driving (TripMeter) and worked out again from Pulse's saved snapshots (Trips).  The trip so far goes into
// every snapshot as trip_km, trip_l (fuel, litres), trip_idle (seconds standing with the engine running) and trip_top (km/h), so a trip
// needs no table of its own.  Snapshots saved before that only have the speed once a minute: their distance comes from it, without fuel.
// The web works trips out the same way (web/js/trips.js); both are checked by catalog/trip_tests.json, so change them together.
package com.ratchetwrench.app.domain.obd

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Counts one drive as it happens.  The engine off for [Trips.GAP_MS] ends it: the next start begins a new one. */
class TripMeter(private val gasoline: Boolean = true) {
    private var km = 0.0
    private var litres = 0.0
    private var fuel = false
    private var idle = 0.0
    private var top = 0.0
    private var last: Long? = null
    private var ran: Long? = null
    private var speed = 0.0
    private var rate: Double? = null

    /** [values] = the live readings (metric) at [now] (milliseconds).  Returns the trip so far, or nothing before the engine has run. */
    fun update(now: Long, values: Map<String, Double>): Map<String, Double> {
        val v = values["speed"] ?: 0.0
        val running = (values["rpm"] ?: 0.0) > 400
        if ((running || v > 0) && ran?.let { now - it > Trips.GAP_MS } == true) { km = 0.0; litres = 0.0; fuel = false; idle = 0.0; top = 0.0; last = null }
        val r = if (running) FuelRate.of(values, gasoline) else 0.0
        val hours = last?.let { now - it }?.takeIf { it in 1..MAX_STEP_MS }?.let { it / 3_600_000.0 }
        if (hours != null) {
            km += (speed + v) / 2 * hours
            rate?.let { before -> r?.let { litres += (before + it) / 2 * hours } }
            if (running && v < 1) idle += hours * 3600
        }
        if (running && r != null) fuel = true
        if (v > top) top = v
        speed = v; rate = r; last = now
        if (running || v > 0) ran = now
        return if (ran == null) emptyMap() else linkedMapOf(Trips.KM to km, Trips.IDLE to idle, Trips.TOP to top).also { if (fuel) it[Trips.LITRES] = litres }
    }

    private companion object { const val MAX_STEP_MS = 15_000L }
}

/** Litres per hour: the car's own figure, or worked out from the air it takes in.  Null when the car gives neither. */
object FuelRate {
    private const val AIR_TO_FUEL = 14.7
    private const val GRAMS_PER_LITRE = 745.0
    /** Only a gasoline engine keeps air and fuel in a fixed proportion, so air flow says nothing about a diesel's fuel. */
    fun of(v: Map<String, Double>, gasoline: Boolean): Double? = v["fuel_rate"]
        ?: v["maf"]?.takeIf { gasoline }?.let { it * 3600 / (AIR_TO_FUEL * (v["lambda_cmd"]?.takeIf { l -> l in 0.6..1.6 } ?: 1.0) * GRAMS_PER_LITRE) }
}

/** One finished (or running) trip; null = not known.  [points] = its snapshots, oldest first. */
data class DriveTrip(val start: Long, val end: Long, val minutes: Int, val km: Double, val litres: Double?, val idle: Int?, val top: Double?,
                     val hot: Double?, val atf: Double?, val charge: Double?, val points: List<Pair<Long, Map<String, Double>>>)

/** One week of trips, from Monday; [fuelKm] = the distance of the trips that have a fuel figure. */
data class TripWeek(val week: Long, val km: Double, val litres: Double, val fuelKm: Double, val trips: Int)

object Trips {
    const val KM = "trip_km"
    const val LITRES = "trip_l"
    const val IDLE = "trip_idle"
    const val TOP = "trip_top"
    const val KM_PER_MILE = 1.609344
    const val L_PER_GAL = 3.785411784
    const val GAP_MS = 10 * 60_000L
    private const val STEP_MS = 3 * 60_000L
    private const val MIN_KM = 0.3

    // ---- shown live beside the car's own readings, and can be pinned
    val ECONOMY = Pid(Pids.MAKER, "now_econ", "Fuel economy", "L/100 km", 0, 1, "econ", "trip") { null }
    val AVERAGE = Pid(Pids.MAKER, "trip_econ", "Average, this trip", "L/100 km", 0, 1, "econ", "trip") { null }
    val DISTANCE = Pid(Pids.MAKER, KM, "This trip", "km", 0, 1, "dist", "trip") { null }
    val FUEL = Pid(Pids.MAKER, LITRES, "Fuel used", "L", 0, 2, "vol", "trip") { null }
    val PIDS = listOf(ECONOMY, AVERAGE, DISTANCE, FUEL)
    /** Kept with every snapshot to place it; none of them is a reading of the car. */
    fun isOwn(key: String) = key.startsWith("trip_") || key == ECONOMY.key

    /** What to show live next to the car's readings. */
    fun live(trip: Map<String, Double>, values: Map<String, Double>, gasoline: Boolean): Map<String, Double> {
        val out = LinkedHashMap<String, Double>()
        val speed = values["speed"] ?: 0.0
        if (speed >= 5) FuelRate.of(values, gasoline)?.let { out[ECONOMY.key] = (it / speed * 100).coerceIn(2.0, 60.0) }
        val km = trip[KM] ?: return out
        val l = trip[LITRES]
        if (l != null && l > 0 && km >= MIN_KM) out[AVERAGE.key] = l / km * 100
        out[KM] = km
        l?.let { out[LITRES] = it }
        return out
    }

    /** Snapshots (time, readings) as trips, newest first. */
    fun of(moments: List<Pair<Long, Map<String, Double>>>): List<DriveTrip> {
        val rows = moments.filter { (_, r) -> (r["rpm"] ?: 0.0) > 400 || (r["speed"] ?: 0.0) > 0 }.sortedBy { it.first }
        val groups = ArrayList<MutableList<Pair<Long, Map<String, Double>>>>()
        for (p in rows) {
            val last = groups.lastOrNull()?.last()
            val a = last?.second?.get(KM); val b = p.second[KM]
            if (last == null || p.first - last.first > GAP_MS || (a != null && b != null && b < a)) groups.add(mutableListOf(p)) else groups.last().add(p)
        }
        return groups.map(::trip).filter { it.km >= MIN_KM }.reversed()
    }

    private fun trip(points: List<Pair<Long, Map<String, Double>>>): DriveTrip {
        fun all(k: String) = points.mapNotNull { it.second[k] }
        val start = points.first().first; val end = points.last().first
        val km = all(KM).lastOrNull() ?: points.zipWithNext { a, b ->
            val dt = b.first - a.first
            if (dt > STEP_MS) 0.0 else ((a.second["speed"] ?: 0.0) + (b.second["speed"] ?: 0.0)) / 2 * dt / 3_600_000
        }.sum()
        return DriveTrip(start, end, maxOf(1, Math.round((end - start) / 60_000.0).toInt()), km, all(LITRES).lastOrNull(),
            all(IDLE).lastOrNull()?.let { Math.round(it / 60).toInt() }, all(TOP).lastOrNull() ?: all("speed").maxOrNull(), all("coolant").maxOrNull(), all("atf_pan").maxOrNull(),
            points.filter { (it.second["rpm"] ?: 0.0) > 400 }.mapNotNull { it.second["voltage"] }.minOrNull(), points)
    }

    /** Miles per gallon, or litres per 100 km for a vehicle kept in km; null without a fuel figure. */
    fun economy(km: Double, litres: Double?, unit: String): Double? =
        if (litres == null || litres <= 0 || km <= 0) null else if (unit == "mi") (km / KM_PER_MILE) / (litres / L_PER_GAL) else litres / km * 100
    fun economyUnit(unit: String) = if (unit == "mi") "mpg" else "L/100 km"

    /** Over every trip that has a fuel figure. */
    fun average(trips: List<DriveTrip>, unit: String): Double? = trips.filter { (it.litres ?: 0.0) > 0 }.let { l -> economy(l.sumOf { it.km }, l.sumOf { it.litres ?: 0.0 }, unit) }

    /** Trips per week (Monday to Sunday where the phone is), oldest first. */
    fun weeks(trips: List<DriveTrip>, zone: ZoneId = ZoneId.systemDefault()): List<TripWeek> = trips.groupBy {
        Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(zone).toInstant().toEpochMilli()
    }.map { (week, l) ->
        val fuel = l.filter { (it.litres ?: 0.0) > 0 }
        TripWeek(week, l.sumOf { it.km }, fuel.sumOf { it.litres ?: 0.0 }, fuel.sumOf { it.km }, l.size)
    }.sortedBy { it.week }
}
