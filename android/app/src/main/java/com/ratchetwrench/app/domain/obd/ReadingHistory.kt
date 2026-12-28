// ReadingHistory.kt — one reading over every drive (D203): what it was, when, and everything else the car said at that moment.
package com.ratchetwrench.app.domain.obd

/** One saved value of a reading. */
data class ReadingAt(val at: Long, val value: Double)

/** A reading in one drive.  [moments] = everything saved in that drive, oldest first. */
class ReadingDrive(val points: List<ReadingAt>, private val moments: List<Pair<Long, Map<String, Double>>>) {
    val from get() = moments.first().first
    val to get() = moments.last().first
    val low = points.minBy { it.value }
    val high = points.maxBy { it.value }
    val average = points.map { it.value }.average()

    /** Every reading as it was at [at]: the manufacturer's are saved only when they change, so the newest one until then counts. */
    fun around(at: Long): Map<String, Double> {
        val out = LinkedHashMap<String, Double>()
        for ((t, v) in moments) { if (t > at) break; out.putAll(v) }
        return out
    }

    /** Another reading in the same drive. */
    fun other(key: String): List<ReadingAt> = moments.mapNotNull { (t, v) -> v[key]?.let { ReadingAt(t, it) } }

    /** What else was read, the most useful to compare with first. */
    fun others(not: String): List<String> = BESIDE.filter { k -> k != not && moments.count { k in it.second } > 1 }

    companion object { val BESIDE = listOf("speed", "rpm", "load", "throttle", "coolant", "intake", "maf", "map") }
}

object ReadingHistory {
    /** [moments] (time, values) in any order.  Oldest drive first; drives without the reading are left out. */
    fun of(key: String, moments: List<Pair<Long, Map<String, Double>>>): List<ReadingDrive> = inDrives(key, split(moments))

    fun inDrives(key: String, drives: List<List<Pair<Long, Map<String, Double>>>>): List<ReadingDrive> =
        drives.mapNotNull { d -> d.mapNotNull { (t, v) -> v[key]?.let { ReadingAt(t, it) } }.takeIf { it.isNotEmpty() }?.let { ReadingDrive(it, d) } }

    /** [moments] as drives, oldest first.  A pause of [Trips.GAP_MS] begins a new one. */
    fun split(moments: List<Pair<Long, Map<String, Double>>>): List<List<Pair<Long, Map<String, Double>>>> {
        val all = ArrayList<Pair<Long, Map<String, Double>>>()
        // the manufacturer's readings are saved a millisecond before the others: the same moment
        for (m in moments.sortedBy { it.first }) if (all.isNotEmpty() && m.first - all.last().first <= 1) all[all.size - 1] = m.first to all.last().second + m.second else all.add(m)
        val drives = ArrayList<MutableList<Pair<Long, Map<String, Double>>>>()
        for (m in all) if (drives.isEmpty() || m.first - drives.last().last().first > Trips.GAP_MS) drives.add(mutableListOf(m)) else drives.last().add(m)
        return drives
    }
}
