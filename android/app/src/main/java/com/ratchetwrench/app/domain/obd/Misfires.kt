// Misfires.kt — misfires for each cylinder (D206).  Cars on CAN keep these counts in their own test results (service 06, tests A2 to AD: one
// for each cylinder, SAE J1979), and any car may name a cylinder with a code (P0301 = cylinder 1).  Reading them changes nothing in the car.
package com.ratchetwrench.app.domain.obd

object Misfires {
    /** The test of cylinder [n] (1 to 12). */
    fun request(n: Int) = String.format(java.util.Locale.US, "06%02X", 0xA1 + n)
    const val LIST = "06A0"
    private const val THIS_DRIVE = 0x0C      // "misfire counts for the last or current driving cycle"
    private const val COUNTS = 0x24          // the value is a plain count

    /** The cylinders the car counts for, from its list ("46 A0 F8 00 00 01"). */
    fun listed(reply: String): List<Int> {
        for (b in ObdParse.payloads(reply)) {
            if (b.size < 6 || b[0] != 0x46 || b[1] != 0xA0) continue
            val bits = (b[2].toLong() shl 24) or (b[3].toLong() shl 16) or (b[4].toLong() shl 8) or b[5].toLong()
            return (1..12).filter { n -> bits shr (31 - n) and 1L == 1L }     // the first bit is A1, all cylinders together
        }
        return emptyList()
    }

    /** The count of cylinder [n] in the car's answer: each test is 9 bytes (test, item, kind of number, value, lowest, highest). */
    fun count(n: Int, reply: String): Int? {
        for (b in ObdParse.payloads(reply)) {
            if (b.firstOrNull() != 0x46) continue
            var i = 1
            while (i + 9 <= b.size) {
                if (b[i] == 0xA1 + n && b[i + 1] == THIS_DRIVE && b[i + 2] == COUNTS) return b[i + 3] * 256 + b[i + 4]
                i += 9
            }
        }
        return null
    }

    /** The name a count is saved under with the drive (part of the trip, not a reading). */
    fun key(n: Int) = "trip_mf$n"

    /** Cylinders the car itself says misfire: "P0303" is cylinder 3. */
    fun named(codes: Collection<String>): Set<Int> = codes.mapNotNull { Regex("^P03(0[1-9]|1[0-2])$").find(it)?.groupValues?.get(1)?.toInt() }.toSet()

    /** A few stray misfires are nothing.  This many, and far more than the others, is a cylinder to look at. */
    fun bad(counts: Map<Int, Int>): Set<Int> = counts.filter { (n, x) ->
        val others = counts.filterKeys { it != n }.values.sorted()
        x >= MANY && x >= 3 * (others.getOrNull(others.size / 2) ?: 0)
    }.keys
    const val MANY = 10

    /** The highest count of cylinder [n] in each of the last [drives] drives, oldest first; null = not counted then. */
    fun history(trips: List<DriveTrip>, n: Int, drives: Int = 8): List<Pair<Long, Int>> =
        trips.mapNotNull { t -> t.points.mapNotNull { it.second[key(n)] }.maxOrNull()?.let { t.start to Math.round(it).toInt() } }.take(drives).reversed()
}
