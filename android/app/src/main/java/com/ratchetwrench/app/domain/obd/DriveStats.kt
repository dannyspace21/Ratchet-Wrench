// DriveStats.kt — one short summary of each drive, kept for good (D205), and a reading now next to how it was many miles ago.
package com.ratchetwrench.app.domain.obd

/** A reading over one drive (metric). */
data class ReadingStat(val low: Double, val average: Double, val high: Double, val count: Int)

/** One drive: [vehicleKm] = the vehicle's mileage at its end, [tripKm] = how far it went, [readings] by key. */
data class DriveStat(val from: Long, val to: Long, val vehicleKm: Double?, val tripKm: Double?, val readings: Map<String, ReadingStat>) {
    /** "rpm=650.0|1710.4|3120.0|27;…" */
    fun encode() = readings.entries.joinToString(";") { (k, r) -> "$k=${short(r.low)}|${short(r.average)}|${short(r.high)}|${r.count}" }

    companion object {
        private fun short(v: Double) = Math.round(v * 1000) / 1000.0

        fun decode(s: String): Map<String, ReadingStat> = s.split(';').mapNotNull { one ->
            val f = one.substringAfter('=', "").split('|')
            if (f.size != 4) null else ReadingStat(f[0].toDoubleOrNull() ?: return@mapNotNull null, f[1].toDoubleOrNull() ?: return@mapNotNull null,
                f[2].toDoubleOrNull() ?: return@mapNotNull null, f[3].toIntOrNull() ?: return@mapNotNull null).let { one.substringBefore('=') to it }
        }.toMap()

        /** The key the vehicle's mileage is saved under (ObdSnapshot.MILEAGE). */
        private const val VEHICLE_KM = "veh_km"

        /** One of [ReadingHistory.split]'s drives, summed up. */
        fun of(drive: List<Pair<Long, Map<String, Double>>>): DriveStat {
            val all = LinkedHashMap<String, MutableList<Double>>()
            for ((_, v) in drive) for ((k, x) in v) if (k != VEHICLE_KM && !Trips.isOwn(k)) all.getOrPut(k) { ArrayList() }.add(x)
            return DriveStat(drive.first().first, drive.last().first, drive.lastOrNull { VEHICLE_KM in it.second }?.second?.get(VEHICLE_KM),
                drive.mapNotNull { it.second[Trips.KM] }.maxOrNull(), all.mapValues { (_, l) -> ReadingStat(l.min(), l.average(), l.max(), l.size) })
        }

        /** [kept] summaries and the [detailed] drives still saved minute by minute, oldest first; a drive in both counts once. */
        fun join(kept: List<DriveStat>, detailed: List<DriveStat>): List<DriveStat> =
            (kept.filter { k -> detailed.none { it.from <= k.to && it.to >= k.from } } + detailed).sortedBy { it.from }

        /** The [drives] that aren't in [kept] yet and are over. */
        fun missing(kept: List<DriveStat>, drives: List<DriveStat>, now: Long): List<DriveStat> =
            drives.filter { d -> now - d.to > Trips.GAP_MS && kept.none { it.from <= d.to && it.to >= d.from } }
    }
}

/** A reading in the newest miles ([now]) and [ago] (km) before that ([then]). */
data class ThenAndNow(val ago: Double, val now: ReadingStat, val then: ReadingStat)

object Compare {
    private const val NOW_KM = 160.0
    private const val FASTEST_KMH = 130.0

    /**
     * How far each drive is from the first one (km), oldest first.  The mileage in the app can be corrected (D200), so a step that no car
     * could have driven in that time, or one backwards, isn't distance: then the drive's own length counts.
     */
    fun positions(drives: List<DriveStat>): List<Double> {
        val out = ArrayList<Double>(); var at = 0.0
        for ((i, d) in drives.withIndex()) {
            if (i > 0) {
                val before = drives[i - 1]
                val step = if (d.vehicleKm != null && before.vehicleKm != null) d.vehicleKm - before.vehicleKm else null
                at += step?.takeIf { it >= 0 && it <= (d.to - before.to) / 3_600_000.0 * FASTEST_KMH + 5 } ?: (d.tripKm ?: 0.0)
            }
            out.add(at)
        }
        return out
    }

    private fun sum(l: List<ReadingStat>): ReadingStat? {
        val n = l.sumOf { it.count }
        return if (n < 5) null else ReadingStat(l.minOf { it.low }, l.sumOf { it.average * it.count } / n, l.maxOf { it.high }, n)
    }

    /** [key] now against each of [distances] (km) ago, within a quarter of that distance.  Distances without readings are left out. */
    fun of(key: String, drives: List<DriveStat>, distances: List<Double>): List<ThenAndNow> {
        val at = positions(drives); val end = at.lastOrNull() ?: return emptyList()
        fun between(a: Double, b: Double) = sum(drives.indices.filter { at[it] in a..b }.mapNotNull { drives[it].readings[key] })
        val now = between(end - NOW_KM, end) ?: return emptyList()
        return distances.mapNotNull { d -> between(end - d * 1.25, end - d * 0.75)?.let { ThenAndNow(d, now, it) } }
    }

    /** How many km the readings go back. */
    fun reach(drives: List<DriveStat>) = positions(drives).lastOrNull() ?: 0.0
}
