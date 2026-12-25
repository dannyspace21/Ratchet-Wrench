// Obd.kt — Pulse (issue #21, D141): the OBD-II language spoken by ELM327 adapters (OBDLink, Veepeak, vLinker and the cheap clones).
// Plain Kotlin with no Android parts, so every rule here is unit tested: reading the adapter's replies, the live readings (mode 01),
// trouble codes (modes 03 stored, 07 pending, 0A permanent), freeze frames (mode 02) and clearing (mode 04).
package com.ratchetwrench.app.domain.obd

import java.util.Locale

/**
 * One live reading the car can report.  [calc] turns the data bytes (A, B, …) into the value in METRIC units (°C, km/h, km), which
 * is what is saved; [Pids.show] converts it for a vehicle kept in miles.  [unit] is the metric unit; [measure] says how it converts.
 * Several readings can share one [code] (an oxygen sensor answers with a voltage and a fuel trim); [bytes] is the length of the whole
 * answer.  [calc] gives null when the car says that part isn't fitted.  [code] is [Pids.MAKER] for a manufacturer's own reading.
 */
data class Pid(val code: Int, val key: String, val label: String, val unit: String, val bytes: Int, val decimals: Int = 0,
               val measure: String = "", val group: String = "engine", val calc: (IntArray) -> Double?)

object Pids {
    /** The code of readings that aren't standard: they are asked for in the manufacturer's own way ([MakerPids]). */
    const val MAKER = -1

    /** The headings live readings are shown under, in order. */
    val GROUPS = listOf("main" to "Main", "temp" to "Temperatures", "volt" to "Voltages and oxygen sensors", "fuel" to "Fuel and air",
        "engine" to "Engine", "trans" to "Transmission", "batt" to "Battery and hybrid", "chassis" to "Brakes and steering", "tires" to "Tires",
        "cabin" to "Cabin", "emis" to "Emissions", "trip" to "Trip", "other" to "Other")

    private fun a(b: IntArray) = b[0].toDouble()
    private fun ab(b: IntArray) = (b[0] * 256 + b[1]).toDouble()
    private fun cd(b: IntArray) = (b[2] * 256 + b[3]).toDouble()
    private fun signed(b: IntArray) = ab(b).let { if (it >= 32768) it - 65536 else it }
    private fun trim(x: Int) = (x - 128) * 100.0 / 128.0
    private fun pct(x: Int) = x * 100.0 / 255.0
    private const val LAMBDA = 2.0 / 65536

    private fun temp(code: Int, key: String, label: String) = Pid(code, key, label, "°C", 1, measure = "temp", group = "temp") { a(it) - 40 }
    private fun cat(code: Int, key: String, label: String) = Pid(code, key, label, "°C", 2, measure = "temp", group = "temp") { ab(it) / 10 - 40 }
    private fun percent(code: Int, key: String, label: String, group: String) = Pid(code, key, label, "%", 1, group = group) { pct(it[0]) }
    private fun torque(code: Int, key: String, label: String) = Pid(code, key, label, "%", 1) { a(it) - 125 }
    private fun fuelTrim(code: Int, key: String, label: String) = Pid(code, key, label, "%", 1, 1, group = "fuel") { trim(it[0]) }

    /** Everything one oxygen sensor can say.  [n] is its number on the car's list (0 to 7): narrow (volts), wide by voltage, wide by current. */
    private fun oxygen(n: Int, bank: Int, sensor: Int): List<Pid> {
        val k = "o2b${bank}s$sensor"; val name = "O2 bank $bank sensor $sensor"
        return listOf(
            Pid(0x14 + n, "${k}_v", name, "V", 2, 3, group = "volt") { it[0] / 200.0 },
            Pid(0x14 + n, "${k}_trim", "$name trim", "%", 2, 1, group = "fuel") { if (it[1] == 0xFF) null else trim(it[1]) },
            Pid(0x24 + n, "${k}_lam", "$name lambda", "", 4, 3, group = "volt") { ab(it) * LAMBDA },
            Pid(0x24 + n, "${k}_wv", "$name voltage", "V", 4, 3, group = "volt") { cd(it) * 8 / 65536 },
            Pid(0x34 + n, "${k}_lam", "$name lambda", "", 4, 3, group = "volt") { ab(it) * LAMBDA },
            Pid(0x34 + n, "${k}_ma", "$name current", "mA", 4, 2, group = "volt") { cd(it) / 256 - 128 },
        )
    }

    /** Most cars list the sensors as two banks of four. */
    private val OXYGEN = (0 until 8).flatMap { oxygen(it, it / 4 + 1, it % 4 + 1) }
    /** Cars that answer PID 1D instead of 13 list them as four banks of two. */
    private val OXYGEN_4_BANKS = (0 until 8).flatMap { oxygen(it, it / 2 + 1, it % 2 + 1) }
    private val oxygenCodes = (OXYGEN.map { it.code }).toSet()

    /** In the order they are shown: the four that matter most first. */
    val ALL: List<Pid> = (listOf(
        Pid(0x0C, "rpm", "Engine speed", "rpm", 2, group = "main") { ab(it) / 4.0 },
        Pid(0x05, "coolant", "Coolant", "°C", 1, measure = "temp", group = "main") { a(it) - 40 },
        Pid(0x42, "voltage", "Battery", "V", 2, 1, group = "main") { ab(it) / 1000.0 },
        Pid(0x0D, "speed", "Speed", "km/h", 1, measure = "speed", group = "main") { a(it) },
        percent(0x04, "load", "Engine load", "engine"),
        // ---- temperatures (the first two are the manufacturer's own: see MakerPids)
        Pid(MAKER, "atf_pan", "Transmission fluid", "°C", 0, measure = "temp", group = "temp") { null },
        Pid(MAKER, "atf_conv", "Transmission converter", "°C", 0, measure = "temp", group = "temp") { null },
        temp(0x5C, "oil", "Oil temperature"),
        temp(0x0F, "intake", "Intake air"),
        temp(0x46, "ambient", "Outside air"),
        Pid(0x67, "coolant_s1", "Coolant sensor 1", "°C", 3, measure = "temp", group = "temp") { if (it[0] and 1 == 0) null else it[1] - 40.0 },
        Pid(0x67, "coolant_s2", "Coolant sensor 2", "°C", 3, measure = "temp", group = "temp") { if (it[0] and 2 == 0) null else it[2] - 40.0 },
        cat(0x3C, "cat_b1s1", "Catalyst bank 1 sensor 1"), cat(0x3D, "cat_b2s1", "Catalyst bank 2 sensor 1"),
        cat(0x3E, "cat_b1s2", "Catalyst bank 1 sensor 2"), cat(0x3F, "cat_b2s2", "Catalyst bank 2 sensor 2"),
        temp(0x84, "manifold_temp", "Manifold surface"),
        // ---- fuel and air
        fuelTrim(0x06, "stft1", "Short fuel trim"), fuelTrim(0x07, "ltft1", "Long fuel trim"),
        fuelTrim(0x08, "stft2", "Short fuel trim, bank 2"), fuelTrim(0x09, "ltft2", "Long fuel trim, bank 2"),
        Pid(0x44, "lambda_cmd", "Commanded lambda", "", 2, 3, group = "fuel") { ab(it) * LAMBDA },
        percent(0x2F, "fuel", "Fuel level", "fuel"),
        Pid(0x5E, "fuel_rate", "Fuel rate", "L/h", 2, 2, "flow", "fuel") { ab(it) / 20 },
        Pid(0x0A, "fuel_press", "Fuel pressure", "kPa", 1, 0, "press", "fuel") { a(it) * 3 },
        Pid(0x22, "rail_vac", "Fuel rail (to manifold)", "kPa", 2, 0, "press", "fuel") { ab(it) * 0.079 },
        Pid(0x23, "rail_press", "Fuel rail pressure", "kPa", 2, 0, "press", "fuel") { ab(it) * 10 },
        Pid(0x59, "rail_abs", "Fuel rail, absolute", "kPa", 2, 0, "press", "fuel") { ab(it) * 10 },
        percent(0x52, "ethanol", "Ethanol in fuel", "fuel"),
        Pid(0x0B, "map", "Manifold pressure", "kPa", 1, group = "fuel") { a(it) },
        Pid(0x33, "baro", "Barometric pressure", "kPa", 1, group = "fuel") { a(it) },
        Pid(0x10, "maf", "Air flow", "g/s", 2, 1, group = "fuel") { ab(it) / 100.0 },
        // ---- engine
        percent(0x11, "throttle", "Throttle", "engine"), percent(0x45, "throttle_rel", "Throttle, relative", "engine"),
        percent(0x47, "throttle_b", "Throttle sensor B", "engine"), percent(0x48, "throttle_c", "Throttle sensor C", "engine"),
        percent(0x4C, "throttle_cmd", "Commanded throttle", "engine"),
        percent(0x49, "pedal_d", "Accelerator sensor D", "engine"), percent(0x4A, "pedal_e", "Accelerator sensor E", "engine"),
        percent(0x4B, "pedal_f", "Accelerator sensor F", "engine"), percent(0x5A, "pedal_rel", "Accelerator, relative", "engine"),
        Pid(0x0E, "timing", "Timing advance", "°", 1, 1) { a(it) / 2.0 - 64 },
        Pid(0x5D, "inj_timing", "Injection timing", "°", 2, 1) { ab(it) / 128 - 210 },
        Pid(0x43, "load_abs", "Absolute load", "%", 2) { ab(it) * 100.0 / 255.0 },
        torque(0x61, "torque_dem", "Torque requested"), torque(0x62, "torque_act", "Torque, actual"),
        Pid(0x63, "torque_ref", "Reference torque", "Nm", 2, 0, "torque") { ab(it) },
        torque(0x8E, "torque_fric", "Friction torque"),
        Pid(0xA4, "gear_ratio", "Gear ratio", "", 4, 2) { if (it[0] and 2 == 0) null else cd(it) / 1000 },
        percent(0x5B, "hybrid_batt", "Hybrid battery", "engine"),
        // ---- emissions
        percent(0x2C, "egr_cmd", "Commanded EGR", "emis"),
        Pid(0x2D, "egr_err", "EGR error", "%", 1, 1, group = "emis") { trim(it[0]) },
        percent(0x2E, "purge", "EVAP purge", "emis"),
        Pid(0x32, "evap_press", "EVAP pressure", "Pa", 2, group = "emis") { signed(it) / 4 },
        Pid(0x53, "evap_abs", "EVAP pressure, absolute", "kPa", 2, 1, group = "emis") { ab(it) / 200 },
        Pid(0x54, "evap_wide", "EVAP pressure, wide", "Pa", 2, group = "emis") { signed(it) },
        // ---- trip
        Pid(0x1F, "runtime", "Run time", "s", 2, group = "trip") { ab(it) },
        Pid(0xA6, "odometer", "Odometer", "km", 4, 0, "dist", "trip") { ((it[0].toLong() shl 24) + (it[1] shl 16) + (it[2] shl 8) + it[3]) / 10.0 },
        Pid(0x21, "mil_dist", "Driven with light on", "km", 2, measure = "dist", group = "trip") { ab(it) },
        Pid(0x31, "clr_dist", "Driven since codes cleared", "km", 2, measure = "dist", group = "trip") { ab(it) },
        Pid(0x4D, "mil_time", "Time with light on", "min", 2, group = "trip") { ab(it) },
        Pid(0x4E, "clr_time", "Time since codes cleared", "min", 2, group = "trip") { ab(it) },
        Pid(0x30, "warmups", "Warm-ups since cleared", "", 1, group = "trip") { a(it) },
    ) + OXYGEN + OXYGEN_4_BANKS).distinctBy { it.code to it.key }

    /** The readings a car with these [supported] codes gives, each key once. */
    fun forCar(supported: Set<Int>): List<Pid> {
        val oxygen = if (0x1D in supported && 0x13 !in supported) OXYGEN_4_BANKS else OXYGEN
        return (ALL.filter { it.code !in oxygenCodes } + oxygen).filter { it.code in supported }.distinctBy { it.key }
    }

    /** Every reading once, in order, for lists and charts. */
    val SHOWN: List<Pid> = ALL.distinctBy { it.key }
    /** Read every round, because they move while driving; the rest take turns. */
    val FAST = setOf("rpm", "speed", "throttle", "load", "maf", "map", "timing", "stft1", "ltft1", "stft2", "ltft2", "fuel_rate")

    val byKey = SHOWN.associateBy { it.key }
    /** Any reading by its key: a standard one, or one of the manufacturer's (the first of those loads a long list, so not on the screen's thread). */
    fun find(key: String): Pid? = byKey[key] ?: MakerBook.name(key)
    /** The four on the vehicle page's quick look. */
    val QUICK = listOf("rpm", "coolant", "voltage", "speed")

    fun c2f(c: Double) = c * 9.0 / 5.0 + 32

    /** The value and unit to show for a vehicle kept in [distanceUnit] ("mi" shows °F, mph and miles; "km" stays metric). */
    fun show(p: Pid, metric: Double, distanceUnit: String): Pair<Double, String> = if (distanceUnit != "mi") metric to p.unit else when (p.measure) {
        "temp" -> c2f(metric) to "°F"
        "speed" -> metric * 0.621371 to "mph"
        "dist" -> metric * 0.621371 to "mi"
        "press" -> metric * 0.1450377 to "psi"
        "flow" -> metric * 0.2641721 to "gal/h"
        "torque" -> metric * 0.7375621 to "lb-ft"
        "vol" -> metric * 0.2641721 to "gal"
        "econ" -> (if (metric > 0) 235.2146 / metric else 0.0) to "mpg"
        else -> metric to p.unit
    }

    /** A value as people read it: whole numbers with commas, or one decimal where it matters (never the phone's own number format). */
    fun format(p: Pid, v: Double): String =
        if (p.decimals == 0) String.format(Locale.US, "%,d", Math.round(v)) else String.format(Locale.US, "%,.${p.decimals}f", v)

    /** "1,726 rpm", "196 °F": ready to show. */
    fun text(p: Pid, metric: Double, distanceUnit: String): String {
        if (p.measure.startsWith("pick:")) return word(p, metric)
        val (v, u) = show(p, metric, distanceUnit)
        return format(p, v) + suffix(u)
    }

    /** A reading that is a state, not an amount ("pick:0=Off|1=On"): its word, or the bare number when the list doesn't have it. */
    private fun word(p: Pid, v: Double): String {
        val n = Math.round(v).toString()
        return p.measure.removePrefix("pick:").split('|').firstOrNull { it.substringBefore('=') == n }?.substringAfter('=') ?: n
    }

    /** A unit as it follows a number: "%" and "°F" touch it, "rpm" has a space, and a ratio has none. */
    fun suffix(u: String) = if (u.isEmpty() || u == "%" || u.startsWith("°")) u else " $u"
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

    /**
     * The whole answers in a reply, one per message.  A long answer comes in pieces ("00B", "0:410C1AF80D00", "1:057B…"): they are joined,
     * and the padding after the announced length is dropped.
     */
    fun payloads(reply: String): List<IntArray> {
        val out = ArrayList<IntArray>()
        var length = -1; var long: ArrayList<Int>? = null
        fun bytes(h: String): List<Int>? = if (!hex.matches(h) || h.length % 2 != 0) null else h.chunked(2).map { it.toInt(16) }
        fun finish() { long?.let { l -> out.add((if (length in 1..l.size) l.take(length) else l).toIntArray()) }; long = null; length = -1 }
        for (raw in reply.replace('\r', '\n').split('\n')) {
            val l = raw.trim().trimEnd('>').replace(" ", "").uppercase()
            if (l.length == 3 && hex.matches(l)) { finish(); length = l.toInt(16); continue }
            if (l.length > 2 && l[1] == ':') {
                if (l[0] == '0') { if (long != null) { val n = length; finish(); length = n }; long = ArrayList() }
                bytes(l.substring(2))?.let { long?.addAll(it) }
                continue
            }
            bytes(l)?.takeIf { it.isNotEmpty() }?.let { finish(); out.add(it.toIntArray()) }
        }
        finish()
        return out
    }

    /** The data for each code in one mode 01 answer that covers several ("41 0C 1A F8 0D 00 05 7B").  [lengths]: data bytes of each code asked. */
    fun split(answer: IntArray, lengths: Map<Int, Int>): Map<Int, IntArray> {
        val out = LinkedHashMap<Int, IntArray>()
        if (answer.firstOrNull() != 0x41) return out
        var i = 1
        while (i < answer.size) {
            val n = lengths[answer[i]] ?: break
            if (answer[i] in out || i + 1 + n > answer.size) break
            out[answer[i]] = answer.copyOfRange(i + 1, i + 1 + n)
            i += 1 + n
        }
        return out
    }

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

    /** The 17-character VIN in a mode 09 answer (CAN, or the older numbered pieces). */
    fun vin(reply: String): String? {
        val all = payloads(reply).filter { it.size > 2 && it[0] == 0x49 && it[1] == 0x02 }
        val bytes = if (all.size == 1) all[0].drop(2) else all.flatMap { it.drop(3) }
        return bytes.map { it.toChar() }.filter { it in '0'..'9' || it in 'A'..'Z' }.joinToString("").takeIf { it.length == 17 }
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
