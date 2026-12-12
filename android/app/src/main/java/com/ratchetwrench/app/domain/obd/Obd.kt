// Obd.kt — Pulse (issue #21, D141): the OBD-II language spoken by ELM327 adapters (OBDLink, Veepeak, vLinker and the cheap clones).
// Plain Kotlin with no Android parts, so every rule here is unit tested: reading the adapter's replies, the live readings (mode 01),
// trouble codes (modes 03 stored, 07 pending, 0A permanent), freeze frames (mode 02) and clearing (mode 04).
package com.ratchetwrench.app.domain.obd

import java.util.Locale

/**
 * One live reading the car can report.  [calc] turns the data bytes (A, B, …) into the value in METRIC units (°C, km/h, km), which
 * is what is saved; [Pids.show] converts it for a vehicle kept in miles.  [unit] is the metric unit; [measure] says how it converts.
 */
data class Pid(val code: Int, val key: String, val label: String, val unit: String, val bytes: Int, val decimals: Int = 0,
               val measure: String = "", val calc: (IntArray) -> Double?)

object Pids {
    private fun a(b: IntArray) = b[0].toDouble()
    private fun ab(b: IntArray) = (b[0] * 256 + b[1]).toDouble()
    private fun trim(b: IntArray) = (b[0] - 128) * 100.0 / 128.0

    /** In the order they are shown: the four that matter most first. */
    val ALL: List<Pid> = listOf(
        Pid(0x0C, "rpm", "Engine speed", "rpm", 2) { ab(it) / 4.0 },
        Pid(0x05, "coolant", "Coolant", "°C", 1, measure = "temp") { a(it) - 40 },
        Pid(0x42, "voltage", "Battery", "V", 2, 1) { ab(it) / 1000.0 },
        Pid(0x0D, "speed", "Speed", "km/h", 1, measure = "speed") { a(it) },
        Pid(0x04, "load", "Engine load", "%", 1) { a(it) * 100.0 / 255.0 },
        Pid(0x0F, "intake", "Intake air", "°C", 1, measure = "temp") { a(it) - 40 },
        Pid(0x06, "stft1", "Short fuel trim", "%", 1, 1) { trim(it) },
        Pid(0x07, "ltft1", "Long fuel trim", "%", 1, 1) { trim(it) },
        Pid(0x11, "throttle", "Throttle", "%", 1) { a(it) * 100.0 / 255.0 },
        Pid(0x2F, "fuel", "Fuel level", "%", 1) { a(it) * 100.0 / 255.0 },
        Pid(0x0B, "map", "Manifold pressure", "kPa", 1) { a(it) },
        Pid(0x10, "maf", "Air flow", "g/s", 2, 1) { ab(it) / 100.0 },
        Pid(0x5C, "oil", "Oil temperature", "°C", 1, measure = "temp") { a(it) - 40 },
        Pid(0x46, "ambient", "Outside air", "°C", 1, measure = "temp") { a(it) - 40 },
        Pid(0x0E, "timing", "Timing advance", "°", 1, 1) { a(it) / 2.0 - 64 },
        Pid(0x1F, "runtime", "Run time", "s", 2) { ab(it) },
        Pid(0x21, "mil_dist", "Driven with light on", "km", 2, measure = "dist") { ab(it) },
        Pid(0x31, "clr_dist", "Driven since codes cleared", "km", 2, measure = "dist") { ab(it) },
    )
    val byKey = ALL.associateBy { it.key }
    val byCode = ALL.associateBy { it.code }
    /** The four on the vehicle page's quick look. */
    val QUICK = listOf("rpm", "coolant", "voltage", "speed")

    fun c2f(c: Double) = c * 9.0 / 5.0 + 32

    /** The value and unit to show for a vehicle kept in [distanceUnit] ("mi" shows °F, mph and miles; "km" stays metric). */
    fun show(p: Pid, metric: Double, distanceUnit: String): Pair<Double, String> = if (distanceUnit != "mi") metric to p.unit else when (p.measure) {
        "temp" -> c2f(metric) to "°F"
        "speed" -> metric * 0.621371 to "mph"
        "dist" -> metric * 0.621371 to "mi"
        else -> metric to p.unit
    }

    /** A value as people read it: whole numbers with commas, or one decimal where it matters (never the phone's own number format). */
    fun format(p: Pid, v: Double): String =
        if (p.decimals == 0) String.format(Locale.US, "%,d", Math.round(v)) else String.format(Locale.US, "%,.${p.decimals}f", v)

    /** "1,726 rpm", "196 °F": ready to show. */
    fun text(p: Pid, metric: Double, distanceUnit: String): String {
        val (v, u) = show(p, metric, distanceUnit)
        return format(p, v) + (if (u == "%" || u.startsWith("°")) u else " $u")
    }
}

/** One trouble code the car reported, and which list it came from. */
data class FoundCode(val code: String, val status: String)   // status: stored | pending | permanent

object ObdParse {
    private val hex = Regex("^[0-9A-F]+$")

    /**
     * The data bytes in an adapter reply, one list per answering computer (cars with more than one answer more than once).
     * Tolerates echo, spaces, "SEARCHING...", "BUS INIT", line numbers ("0: 43 01 …" on longer replies) and the ">" prompt.
     * Null when the car had nothing to say ("NO DATA", "?", "UNABLE TO CONNECT" and the like).
     */
    fun lines(reply: String, sentCmd: String? = null): List<IntArray>? {
        val out = ArrayList<IntArray>()
        val cmdNorm = sentCmd?.replace(" ", "")?.uppercase()
        for (raw in reply.replace('\r', '\n').split('\n')) {
            var l = raw.trim().trimEnd('>').trim().uppercase()
            if (l.isEmpty() || l == cmdNorm || l.startsWith("SEARCHING") || l.startsWith("BUS INIT") || l == "OK") continue
            if (l.contains("NO DATA") || l.contains("UNABLE") || l.contains("ERROR") || l == "?" || l.contains("STOPPED") || l.contains("CAN ERROR")) continue
            // multi-frame replies: "0: 43 02 01 33", or a bare byte count line ("00A")
            Regex("^[0-9A-F]:\\s*").find(l)?.let { l = l.substring(it.range.last + 1) }
            val compact = l.replace(" ", "")
            // (an odd length is a byte-count line such as "00A", not data; "44" alone is the answer to Clear Codes)
            if (!hex.matches(compact) || compact.length % 2 != 0) continue
            out.add(IntArray(compact.length / 2) { compact.substring(it * 2, it * 2 + 2).toInt(16) })
        }
        return out.ifEmpty { null }
    }

    /** Join a multi-frame reply into one byte list (line numbers already removed); single-frame replies come back as they are. */
    fun joined(reply: String, sentCmd: String? = null): IntArray? = lines(reply, sentCmd)?.let { ls -> ls.flatMap { it.toList() }.toIntArray() }

    /** A mode 01 reading: "41 0C 1A F8" -> 1726 rpm.  Uses the first computer that answered with this PID. */
    fun reading(pid: Pid, reply: String): Double? {
        for (b in lines(reply) ?: return null) {
            val i = b.indexOfPair(0x41, pid.code)
            if (i < 0 || b.size < i + 2 + pid.bytes) continue
            return pid.calc(b.copyOfRange(i + 2, i + 2 + pid.bytes))
        }
        return null
    }

    /** Supported PIDs from a "01 00"/"01 20"/"01 40" reply: bit 1 of the first byte is [base]+1, and so on. */
    fun supported(base: Int, reply: String): Set<Int> {
        val out = HashSet<Int>()
        for (b in lines(reply) ?: return out) {
            val i = b.indexOfPair(0x41, base)
            if (i < 0 || b.size < i + 6) continue
            for (byte in 0 until 4) for (bit in 0 until 8) if (b[i + 2 + byte] and (0x80 shr bit) != 0) out.add(base + byte * 8 + bit + 1)
        }
        return out
    }

    /** "P0301" from two bytes (01 33 -> P0133).  00 00 is padding, not a code. */
    fun dtc(b1: Int, b2: Int): String? {
        if (b1 == 0 && b2 == 0) return null
        val letter = "PCBU"[(b1 shr 6) and 3]
        return letter + ((b1 shr 4) and 3).toString() + String.format(Locale.US, "%X%02X", b1 and 0x0F, b2)
    }

    /**
     * Codes in a mode 03/07/0A reply.  CAN cars put a count after the mode byte ("43 02 01 33 03 01"); older cars don't
     * ("43 01 33 03 01 00 00").  [mode] is the reply byte (0x43, 0x47 or 0x4A).
     */
    fun codes(reply: String, mode: Int): List<String> {
        val out = LinkedHashSet<String>()
        val ls = lines(reply) ?: return emptyList()
        // A multi-frame CAN reply: only the first frame starts with the mode byte, the rest continue it.
        val frames = if (ls.size > 1 && ls[0].firstOrNull() == mode && ls.drop(1).none { it.firstOrNull() == mode })
            listOf(ls.flatMap { it.toList() }.toIntArray()) else ls
        for (b in frames) {
            if (b.firstOrNull() != mode) continue
            var rest = b.copyOfRange(1, b.size)
            // CAN: a count byte, then that many pairs (anything after them is padding)
            if (rest.size % 2 == 1) rest = rest.copyOfRange(1, minOf(rest.size, 1 + 2 * rest[0]))
            var j = 0
            while (j + 1 < rest.size) { dtc(rest[j], rest[j + 1])?.let { out.add(it) }; j += 2 }
        }
        return out.toList()
    }

    /** The code a freeze frame was stored for ("02 02 00" -> "42 02 00 01 33"). */
    fun freezeCode(reply: String): String? {
        for (b in lines(reply) ?: return null) {
            val i = b.indexOfPair(0x42, 0x02)
            if (i < 0 || b.size < i + 5) continue
            return dtc(b[i + 3], b[i + 4])
        }
        return null
    }

    /** A freeze-frame value ("02 05 00" -> "42 05 00 7B" = coolant when the code was set). */
    fun freezeReading(pid: Pid, reply: String): Double? {
        for (b in lines(reply) ?: return null) {
            val i = b.indexOfPair(0x42, pid.code)
            if (i < 0 || b.size < i + 3 + pid.bytes) continue
            return pid.calc(b.copyOfRange(i + 3, i + 3 + pid.bytes))
        }
        return null
    }

    /** "41 01 83 07 65 04": is the check engine light on, and how many codes does the car say it has? */
    fun monitorStatus(reply: String): Pair<Boolean, Int>? {
        for (b in lines(reply) ?: return null) {
            val i = b.indexOfPair(0x41, 0x01)
            if (i < 0 || b.size < i + 3) continue
            return ((b[i + 2] and 0x80) != 0) to (b[i + 2] and 0x7F)
        }
        return null
    }

    private fun IntArray.indexOfPair(x: Int, y: Int): Int { for (k in 0 until size - 1) if (this[k] == x && this[k + 1] == y) return k; return -1 }
}

/** What a code means: the catalog's words, or the family it belongs to when the catalog doesn't list it. */
object DtcText {
    fun describe(code: String, catalog: Map<String, String>): String {
        catalog[code.uppercase()]?.let { return it }
        val c = code.uppercase()
        if (c.length != 5) return "Unknown code"
        val system = when (c[0]) { 'P' -> "Engine or transmission"; 'C' -> "Chassis (brakes, steering, suspension)"; 'B' -> "Body (airbags, locks, climate)"; else -> "Network (computers talking to each other)" }
        val maker = c[1] == '1' || (c[1] == '2' && c[0] != 'P')
        val area = if (c[0] == 'P') when (c[2]) {
            '0', '1' -> "fuel and air metering"; '2' -> "fuel and air metering (injectors)"; '3' -> "ignition or misfire"; '4' -> "emission controls"
            '5' -> "speed, idle control or inputs"; '6' -> "computer or its outputs"; '7', '8', '9' -> "transmission"; else -> "hybrid or other"
        } else null
        return "$system code" + (area?.let { ", $it" } ?: "") + if (maker) " (specific to the manufacturer; look it up for your make)" else ""
    }

    /** How serious it sounds, for the colour of its card: high = get it checked soon. */
    fun severity(code: String, status: String): String = when {
        code.startsWith("P03") || code.startsWith("P0217") || code.startsWith("P0524") || code.startsWith("P0520") -> "high"
        status == "pending" -> "low"
        else -> "medium"
    }

    val STATUS_LABEL = mapOf("stored" to "Stored", "pending" to "Pending", "permanent" to "Permanent")
}
