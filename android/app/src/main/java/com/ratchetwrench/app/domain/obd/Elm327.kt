// Elm327.kt — one conversation with an ELM327 adapter (Pulse, D141).  The link underneath (Bluetooth, or the demo adapter) only moves
// text; everything about what to send and how to read the answer is here, so it is tested with the demo adapter on the build machine.
package com.ratchetwrench.app.domain.obd

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Sends one command and returns the adapter's reply up to its ">" prompt.  Throws when the adapter can't be reached. */
interface ObdLink {
    suspend fun send(cmd: String, timeoutMs: Long = 4000): String
    fun close()
}

class ObdException(message: String) : Exception(message)

/** The codes and freeze frames from one full read. */
data class CodeRead(val codes: List<FoundCode>, val freeze: Map<String, Map<String, Double>>, val milOn: Boolean?)

class Elm327(private val link: ObdLink) {
    private val lock = Mutex()   // one command at a time: live readings and a code read never talk over each other
    var supported: Set<Int> = emptySet(); private set
    var adapterId: String = ""; private set

    /**
     * Reset the adapter, let it find the car's protocol, and learn which readings the car reports.  Throws [ObdException] with a
     * plain message when the adapter answers but the car doesn't (ignition off, or not plugged in all the way).
     */
    suspend fun start() = lock.withLock {
        link.send("ATZ", 6000)
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATSP0")) link.send(c)
        adapterId = link.send("ATI").lines().map { it.trim().trimEnd('>') }.firstOrNull { it.isNotBlank() && it != "ATI" }.orEmpty()
        // The first request makes the adapter search for the car's protocol: give it time.
        val first = link.send("0100", 15000)
        val got = ObdParse.supported(0x00, first)
        if (got.isEmpty()) throw ObdException(
            if (first.contains("UNABLE", true) || first.contains("NO DATA", true) || first.contains("ERROR", true))
                "The adapter answered, but the car didn't. Turn the ignition on (the engine can be off) and try again."
            else "The car's answer didn't make sense. Unplug the adapter, plug it back in, and try again.")
        val all = HashSet(got)
        var base = 0x00
        while ((base + 0x20) in all && base < 0x80) { base += 0x20; all += ObdParse.supported(base, link.send(String.format(java.util.Locale.US, "01%02X", base))) }
        supported = all
    }

    /** The live readings this car supports, out of [Pids.ALL]. */
    fun available(): List<Pid> = Pids.ALL.filter { it.code in supported }

    /** Read [pids] once; a reading the car didn't answer is left out. */
    suspend fun read(pids: List<Pid>): Map<String, Double> = lock.withLock {
        val out = LinkedHashMap<String, Double>()
        for (p in pids) ObdParse.reading(p, link.send(String.format(java.util.Locale.US, "01%02X", p.code)))?.let { out[p.key] = it }
        out
    }

    /** Stored, pending and permanent codes, and each code's freeze frame where the car kept one. */
    suspend fun readCodes(): CodeRead = lock.withLock {
        val found = LinkedHashMap<String, String>()
        // permanent first, then pending, then stored, so a code in several lists ends up with the most telling one
        for ((cmd, mode, status) in listOf(Triple("0A", 0x4A, "permanent"), Triple("07", 0x47, "pending"), Triple("03", 0x43, "stored")))
            for (c in ObdParse.codes(link.send(cmd, 6000), mode)) if (c !in found || status == "stored") found[c] = status
        val mil = ObdParse.monitorStatus(link.send("0101"))?.first
        val freeze = HashMap<String, Map<String, Double>>()
        ObdParse.freezeCode(link.send("020200"))?.let { code ->
            val vals = LinkedHashMap<String, Double>()
            for (p in Pids.ALL.filter { it.key in FREEZE && it.code in supported }) ObdParse.freezeReading(p, link.send(String.format(java.util.Locale.US, "02%02X00", p.code)))?.let { vals[p.key] = it }
            freeze[code] = vals
        }
        CodeRead(found.map { (c, s) -> FoundCode(c, s) }, freeze, mil)
    }

    /** Mode 04: clears stored and pending codes and turns the check engine light off.  True when the car confirmed it. */
    suspend fun clearCodes(): Boolean = lock.withLock { ObdParse.lines(link.send("04", 8000))?.any { it.firstOrNull() == 0x44 } == true }

    fun close() = link.close()

    companion object {
        /** What a freeze frame shows. */
        val FREEZE = listOf("rpm", "speed", "coolant", "load", "stft1", "ltft1", "intake")
    }
}

/**
 * A pretend adapter on a pretend running car, so Pulse can be tried (and tested) without one.  Readings drift like an idling engine;
 * it has one stored code (P0420) with a freeze frame and one pending (P0171) until they are cleared.
 */
class DemoLink(private val clock: () -> Long = System::currentTimeMillis) : ObdLink {
    var codesStored = mutableListOf("0420")
    var codesPending = mutableListOf("0171")
    var carOn = true
    var closed = false; private set
    private var searched = false

    override suspend fun send(cmd: String, timeoutMs: Long): String {
        if (closed) throw ObdException("The adapter disconnected.")
        val c = cmd.uppercase().replace(" ", "")
        val t = (clock() % 60_000) / 60_000.0 * 2 * Math.PI
        fun wave(mid: Double, amp: Double) = mid + amp * kotlin.math.sin(t)
        fun hx(v: Int) = String.format(java.util.Locale.US, "%02X", v.coerceIn(0, 255))
        val reply = when {
            c == "ATZ" -> "ELM327 v1.5"
            c == "ATI" -> "ELM327 v1.5 (demo)"
            c.startsWith("AT") -> "OK"
            !carOn -> if (!searched) "SEARCHING...\nUNABLE TO CONNECT" else "NO DATA"
            c == "0100" -> { searched = true; "41 00 BE 3F B8 13" }        // 01-07, 0B-0F, 10, 11, 13, 15, 1C, 1F, 20
            c == "0120" -> "41 20 80 02 80 01"                              // 21, 2F, 31, 40
            c == "0140" -> "41 40 44 00 00 10"                              // 42, 46, 5C
            c == "0101" -> "41 01 ${hx(0x80 or codesStored.size)} 07 65 00"
            c == "010C" -> { val r = (wave(760.0, 40.0) * 4).toInt(); "41 0C ${hx(r shr 8)} ${hx(r and 255)}" }
            c == "0105" -> "41 05 ${hx((wave(91.0, 2.0) + 40).toInt())}"
            c == "0142" -> { val mv = wave(14100.0, 120.0).toInt(); "41 42 ${hx(mv shr 8)} ${hx(mv and 255)}" }
            c == "010D" -> "41 0D 00"
            c == "0104" -> "41 04 ${hx((wave(22.0, 3.0) * 255 / 100).toInt())}"
            c == "010F" -> "41 0F ${hx(68)}"
            c == "0106" -> "41 06 ${hx((128 + wave(2.0, 3.0) * 128 / 100).toInt())}"
            c == "0107" -> "41 07 ${hx(128 + 9)}"
            c == "0111" -> "41 11 ${hx(36)}"
            c == "010B" -> "41 0B ${hx(32)}"
            c == "010E" -> "41 0E ${hx(140)}"
            c == "0110" -> "41 10 01 9A"
            c == "011F" -> { val s = ((clock() / 1000) % 3600).toInt(); "41 1F ${hx(s shr 8)} ${hx(s and 255)}" }
            c == "0121" -> "41 21 00 ${hx(if (codesStored.isEmpty()) 0 else 42)}"
            c == "0131" -> "41 31 05 DC"
            c == "0146" -> "41 46 ${hx(58)}"
            c == "012F" -> "41 2F ${hx(150)}"
            c == "015C" -> "41 5C ${hx((wave(88.0, 1.5) + 40).toInt())}"
            c == "03" -> "43 " + hx(codesStored.size) + codesStored.joinToString("") { " ${it.substring(0, 2)} ${it.substring(2)}" }
            c == "07" -> "47 " + hx(codesPending.size) + codesPending.joinToString("") { " ${it.substring(0, 2)} ${it.substring(2)}" }
            c == "0A" -> "4A 00"
            c == "020200" -> if (codesStored.isEmpty()) "NO DATA" else "42 02 00 ${codesStored[0].substring(0, 2)} ${codesStored[0].substring(2)}"
            c == "020C00" -> "42 0C 00 21 70"   // 2,140 rpm
            c == "020D00" -> "42 0D 00 48"      // 72 km/h
            c == "020500" -> "42 05 00 7B"      // 83 °C
            c == "020400" -> "42 04 00 5C"
            c == "020600" -> "42 06 00 8C"
            c == "020700" -> "42 07 00 89"
            c == "020F00" -> "42 0F 00 42"
            c == "04" -> { codesStored.clear(); codesPending.clear(); "44" }
            else -> "NO DATA"
        }
        return "$reply\r\r>"
    }

    override fun close() { closed = true }
}
