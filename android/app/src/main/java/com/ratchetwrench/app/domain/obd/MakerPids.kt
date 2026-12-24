// MakerPids.kt — readings a manufacturer keeps outside the standard OBD-II list, such as transmission fluid temperature.
// Only requests that READ are ever sent (service 21), and only for the makes listed.  Which one a car answers depends on its
// transmission, so they are tried in order when connecting and the first believable answer is used.
package com.ratchetwrench.app.domain.obd

/** One manufacturer request: which [computer] to ask, what to send, and how to read the answer ("61 82 …" for "2182"). */
class MakerRead(val computer: String, val request: String, val keys: List<String>, private val calc: (IntArray) -> List<Double?>) {
    /** The values by reading key; empty when the car refused, answered something else, or gave temperatures no gearbox has. */
    fun decode(reply: String): Map<String, Double> {
        val want = request.chunked(2).map { it.toInt(16) }
        for (b in ObdParse.payloads(reply)) {
            if (b.size < 4 || b[0] != want[0] + 0x40 || b[1] != want[1]) continue
            val values = calc(b.copyOfRange(2, b.size))
            // -40 is how "no sensor" looks; anything past 180 °C is not fluid in a working gearbox.
            if (values.firstOrNull().let { it == null || it <= -39 || it > 180 }) continue
            return keys.zip(values).mapNotNull { (k, v) -> if (v == null || v <= -39 || v > 180) null else k to v }.toMap()
        }
        return emptyMap()
    }
}

object MakerPids {
    private val ATF = listOf("atf_pan", "atf_conv")
    private fun word(b: IntArray, i: Int) = if (i + 1 < b.size) (b[i] * 256 + b[i + 1]) / 256.0 - 40 else null

    /** Toyota, Lexus and Scion automatics: the 2010-and-newer request first, then the older one, from either computer that may hold it. */
    private val TOYOTA = listOf("7E1", "7E0").map { c -> MakerRead(c, "2182", ATF) { listOf(word(it, 0), word(it, 2)) } } +
        listOf("7E1", "7E0").map { c -> MakerRead(c, "21D9", ATF) { listOf(word(it, 4), word(it, 6)) } }

    fun forMake(make: String): List<MakerRead> = when (make.trim().lowercase()) {
        "toyota", "lexus", "scion" -> TOYOTA
        else -> emptyList()
    }
}
