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

/** [carOff] = the adapter is there, but the car isn't answering: its ignition is off. */
class ObdException(message: String, val carOff: Boolean = false) : Exception(message)

/** The codes and freeze frames from one full read. */
data class CodeRead(val codes: List<FoundCode>, val freeze: Map<String, Map<String, Double>>, val milOn: Boolean?,
                    /** False when the car said nothing at all: no codes were read, which isn't the same as no codes. */ val answered: Boolean = true)

class Elm327(private val link: ObdLink) {
    private val lock = Mutex()   // one command at a time: live readings and a code read never talk over each other
    var supported: Set<Int> = emptySet(); private set
    var adapterId: String = ""; private set
    /** What the engine computer itself reports.  Those can be asked several at a time; empty when the car or adapter can't. */
    private var engine: Set<Int> = emptySet()
    private var at: Route? = null       // who the next request goes to; null = the adapter's own setting (everyone)
    private var bus = ' '               // the adapter's number for the car's CAN: 6 and 8 have 3-digit addresses, 7 and 9 have 8
    private var special = false         // the adapter is set up for a computer outside the usual ones; undone before anything else is asked
    private var extended = false
    private var otherBus = false
    private var badRoutes = HashSet<Route>()
    /** The car speaks CAN, so one computer can be asked at a time. */
    val canAddress get() = bus != ' '
    private val wideBus get() = bus == '7' || bus == '9'
    private val everyone get() = if (wideBus) Route("18DB33F1") else Route("7DF")
    private val engineRoute get() = if (wideBus) Route("18DA10F1") else Route("7E0")
    private var batchFailures = 0
    private var maker: MakerRead? = null
    private var silent: Set<String> = emptySet()   // listed by the car, but never given a value

    /**
     * Reset the adapter, let it find the car's protocol, and learn which readings the car reports.  Throws [ObdException] with a
     * plain message when the adapter answers but the car doesn't (ignition off, or not plugged in all the way).
     */
    suspend fun start(make: String = "") = lock.withLock {
        at = null; bus = ' '; special = false; badRoutes = HashSet(); engine = emptySet(); batchFailures = 0; maker = null; silent = emptySet()
        link.send("ATZ", 6000)
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATSP0")) link.send(c)
        adapterId = link.send("ATI").lines().map { it.trim().trimEnd('>') }.firstOrNull { it.isNotBlank() && it != "ATI" }.orEmpty()
        // The first request makes the adapter search for the car's protocol: give it time.
        val first = link.send("0100", 15000)
        val got = ObdParse.supported(0x00, first)
        if (got.isEmpty()) throw if (first.contains("UNABLE", true) || first.contains("NO DATA", true) || first.contains("ERROR", true))
                ObdException("The adapter answered, but the car didn't. Turn the ignition on (the engine can be off) and try again.", carOff = true)
            else ObdException("The car's answer didn't make sense. Unplug the adapter, plug it back in, and try again.")
        supported = discover(got)
        // "A6" when the adapter found it by itself.
        bus = link.send("ATDPN").trim().trimEnd('>').trim().removePrefix("A").takeIf { it in setOf("6", "7", "8", "9") }?.first() ?: ' '
        if (canAddress && address(engineRoute)) engine = discover(ObdParse.supported(0x00, link.send("0100")))
        if (canAddress && !wideBus) maker = MakerPids.forMake(make).firstOrNull { readMaker(it).isNotEmpty() }
        address(everyone)
    }

    /** Follow the car's lists of supported readings: each list says whether there is a next one. */
    private suspend fun discover(first: Set<Int>): Set<Int> {
        val all = HashSet(first)
        var base = 0x00
        while ((base + 0x20) in all && base < 0xC0) { base += 0x20; all += ObdParse.supported(base, link.send(cmd(base))) }
        return all
    }

    private fun cmd(code: Int) = String.format(java.util.Locale.US, "01%02X", code)

    /** Send what follows to one computer, or to [everyone].  False when the adapter refuses; it is then back to its usual settings. */
    private suspend fun address(to: Route): Boolean {
        if (!canAddress) return to == everyone
        if (at == to || (at == null && to == everyone)) return true
        if (special) goHome()
        if (to in badRoutes) return false
        if (usual(to)) {
            if (!setHeader(to.send)) return false
            at = to
            return true
        }
        special = true; extended = to.ext.isNotEmpty(); otherBus = to.wide != wideBus
        val ok = (!otherBus || said("ATTP" + (if (to.wide) '7' else '6'))) && setHeader(to.send) && (to.receive.isEmpty() || said("ATCRA${to.receive}")) &&
            (to.ext.isEmpty() || said("ATCEA${to.ext}") && (to.extBack == TESTER || said("ATCER${to.extBack}")))
        if (!ok) { badRoutes += to; goHome(); return false }
        // Long answers need a go-ahead sent to the right place.  An adapter that can't still gets the short ones.
        if (said("ATFCSH${to.send}") && said("ATFCSD${to.ext}300000")) said("ATFCSM1")
        at = to
        return true
    }

    private suspend fun said(cmd: String) = link.send(cmd).contains("OK", true)

    /** [r] can be asked without setting the adapter up specially. */
    fun reachesEasily(r: Route) = canAddress && usual(r)

    /** The computers every scan tool asks, whose answers the adapter lets through by itself. */
    private fun usual(r: Route) = r.wide == wideBus && r.ext.isEmpty() &&
        if (r.wide) r.send.startsWith("18DA") && r.send.endsWith("F1") && (r.receive.isEmpty() || r.receive == "18DAF1" + r.send.substring(4, 6)) || r == everyone
        else r.send == "7DF" || r.send in "7E0".."7E7" && (r.receive.isEmpty() || r.receive.toInt(16) == r.send.toInt(16) + 8)

    /** 8-digit addresses are set in two parts: the first two digits (kept until changed), then the rest. */
    private suspend fun setHeader(id: String) = if (id.length == 3) said("ATSH$id") else said("ATCP${id.take(2)}") && said("ATSH${id.drop(2)}")

    /** Undo what a special address needed.  If the adapter won't, every setting is put back to normal and the car's CAN chosen again. */
    private suspend fun goHome() {
        var ok = said("ATAR") and said("ATFCSM0")
        if (extended) ok = said("ATCEA") && ok
        if (otherBus) ok = said("ATTP$bus") && ok
        special = false; at = null; extended = false; otherBus = false
        if (!ok || !setHeader(everyone.send)) settle()
        at = everyone
    }

    private suspend fun settle() {
        for (c in listOf("ATD", "ATE0", "ATL0", "ATS0", "ATH0", if (canAddress) "ATTP$bus" else "ATSP0")) link.send(c)
        special = false; at = null; extended = false; otherBus = false
        if (canAddress && setHeader(everyone.send)) at = everyone
    }

    /** The car went quiet: put the adapter back to normal.  If a special address was in use just before, special addresses aren't used again. */
    suspend fun recover() = lock.withLock { usualOnly = usualOnly || recentlySpecial; recentlySpecial = false; batchFailures = 0; settle() }
    /** Only ask computers every scan tool asks (set after a special address left the car quiet, or the connection dropped). */
    var usualOnly = false
    private var recentlySpecial = false

    /** Ask a manufacturer's request.  The adapter's reply, or null when that computer can't be addressed. */
    suspend fun ask(a: MakerAsk): String? = lock.withLock {
        val out = !usual(a.route)
        if (out && usualOnly || !address(a.route)) null else { recentlySpecial = out; link.send(a.request) }
    }

    /** The live readings this car supports: the standard ones, and the manufacturer's own that answered. */
    fun available(): List<Pid> {
        val extra = maker?.keys.orEmpty()
        val standard = Pids.forCar(supported).associateBy { it.key }
        return Pids.SHOWN.filter { it.key !in silent }.mapNotNull { p -> if (p.code == Pids.MAKER) p.takeIf { it.key in extra } else standard[p.key] }
    }

    /**
     * Read everything once and forget what the car lists but doesn't give (a trim for a sensor that has none, say), asking twice before
     * giving up on one.  Returns what was read.
     */
    suspend fun learn(): Map<String, Double> {
        val first = read(available())
        val missing = available().filter { it.key !in first }
        if (first.isEmpty() || missing.isEmpty()) return first
        val all = first + read(missing)
        silent = missing.map { it.key }.filter { it !in all }.toSet()
        return all
    }

    /**
     * Read [pids] once; a reading the car didn't answer is left out.  Up to six go in one request where the car allows it, which is
     * what keeps fifty readings live; anything missing from such an answer is asked for on its own.
     */
    suspend fun read(pids: List<Pid>): Map<String, Double> = lock.withLock {
        val byCode = pids.filter { it.code != Pids.MAKER }.groupBy { it.code }
        val data = HashMap<Int, IntArray>()
        val together = byCode.filter { (c, p) -> c in engine && p[0].bytes <= 4 }.mapValues { it.value[0].bytes }
        if (batchFailures < 3 && together.size > 1 && address(engineRoute)) for (six in together.keys.chunked(6)) {
            val reply = link.send("01" + six.joinToString("") { String.format(java.util.Locale.US, "%02X", it) })
            val got = ObdParse.payloads(reply).map { ObdParse.split(it, together) }.maxByOrNull { it.size }.orEmpty()
            if (six.size > 1 && got.size <= 1) { if (++batchFailures >= 3) break } else batchFailures = 0
            data += got
        }
        val left = byCode.filter { it.key !in data }
        if (left.isNotEmpty()) address(everyone)
        for ((code, p) in left) ObdParse.payloads(link.send(cmd(code)))
            .firstNotNullOfOrNull { ObdParse.split(it, mapOf(code to p[0].bytes))[code] }?.let { data[code] = it }
        val own = maker?.takeIf { m -> pids.any { it.code == Pids.MAKER && it.key in m.keys } }?.let { readMaker(it) }.orEmpty()
        val out = LinkedHashMap<String, Double>()
        for (p in pids) (if (p.code == Pids.MAKER) own[p.key] else data[p.code]?.let(p.calc))?.let { out[p.key] = it }
        out
    }

    private suspend fun readMaker(m: MakerRead): Map<String, Double> = if (!address(Route(m.computer))) emptyMap() else m.decode(link.send(m.request))

    /** The car's VIN (mode 09), or null when it doesn't say.  Used to be sure the adapter is in the right car. */
    suspend fun vin(): String? = lock.withLock {
        // The engine computer alone first: when several answer at once their pieces get mixed up.
        val own = if (engine.isNotEmpty() && address(engineRoute)) ObdParse.vin(link.send("0902", 6000)) else null
        own ?: run { address(everyone); ObdParse.vin(link.send("0902", 6000)) }
    }

    /** The cylinders the car counts misfires for (its own test results, service 06); none on a car that doesn't. */
    suspend fun misfireCylinders(): List<Int> = lock.withLock { if (engine.isEmpty() || !address(engineRoute)) emptyList() else Misfires.listed(link.send(Misfires.LIST)) }
    /** Cylinder [n]'s misfires this drive, or null when the car didn't say. */
    suspend fun misfires(n: Int): Int? = lock.withLock { if (!address(engineRoute)) null else Misfires.count(n, link.send(Misfires.request(n))) }

    /** Stored, pending and permanent codes, and each code's freeze frame where the car kept one. */
    suspend fun readCodes(): CodeRead = lock.withLock {
        address(everyone)
        val found = LinkedHashMap<String, String>()
        // permanent first, then pending, then stored, so a code in several lists ends up with the most telling one
        var answered = false
        for ((cmd, mode, status) in listOf(Triple("0A", 0x4A, "permanent"), Triple("07", 0x47, "pending"), Triple("03", 0x43, "stored")))
            link.send(cmd, 6000).let { reply ->
                if (mode == 0x43 && ObdParse.payloads(reply).any { it.firstOrNull() == mode }) answered = true
                for (c in ObdParse.codes(reply, mode)) if (c !in found || status == "stored") found[c] = status
            }
        val mil = ObdParse.monitorStatus(link.send("0101"))?.first
        val freeze = HashMap<String, Map<String, Double>>()
        ObdParse.freezeCode(link.send("020200"))?.let { code ->
            val vals = LinkedHashMap<String, Double>()
            for (p in Pids.SHOWN.filter { it.key in FREEZE && it.code in supported }) ObdParse.freezeReading(p, link.send(String.format(java.util.Locale.US, "02%02X00", p.code)))?.let { vals[p.key] = it }
            freeze[code] = vals
        }
        CodeRead(found.map { (c, s) -> FoundCode(c, s) }, freeze, mil, answered || mil != null || found.isNotEmpty())
    }

    /** The engine speed right now, asked again just before clearing codes.  Null when the car doesn't say. */
    suspend fun engineSpeed(): Double? = read(listOf(Pids.byKey.getValue("rpm")))["rpm"]

    /** Mode 04: clears stored and pending codes and turns the check engine light off.  True when the car confirmed it. */
    suspend fun clearCodes(): Boolean = lock.withLock { address(everyone); ObdParse.lines(link.send("04", 8000))?.any { it.firstOrNull() == 0x44 } == true }

    /** Ask the adapter itself something (its voltage, the car's protocol). */
    suspend fun adapter(cmd: String): String = lock.withLock { link.send(cmd) }.lines().map { it.trim().trimEnd('>').trim() }.firstOrNull { it.isNotEmpty() && it != "?" && it != cmd } ?: "not given"
    /** Listed by the car, but never given a value. */
    val notGiven: Set<String> get() = silent

    fun close() = link.close()

    companion object {
        private const val TESTER = "F1"     // the address the adapter answers to unless told otherwise
        /** What a freeze frame shows. */
        val FREEZE = listOf("rpm", "speed", "coolant", "load", "stft1", "ltft1", "intake")
    }
}

/**
 * A pretend adapter on a pretend running car, so Pulse can be tried (and tested) without one.  Readings drift like an idling engine;
 * it has one stored code (P0420) with a freeze frame and one pending (P0171) until they are cleared.  Its fuel trim is a little high at idle
 * and not at higher engine speeds, like a small air leak.
 */
class DemoLink(private val clock: () -> Long = System::currentTimeMillis) : ObdLink {
    var codesStored = mutableListOf("0420")
    var codesPending = mutableListOf("0171")
    var carOn = true
    var engineOn = true
    var refusesToClear = false
    /** The engine speed someone holds with the pedal; null = idling. */
    @Volatile var pedal: Double? = null
    /** Misfires this drive, cylinder 1 first. */
    var misfires = listOf(0, 1, 0, 2, 0, 0)
    /** Tests: more answers, by request (a manufacturer's sensors, say). */
    var extra: Map<String, String> = emptyMap()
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
            c == "ATDPN" -> "A6"
            c.startsWith("AT") -> "OK"
            !carOn -> if (!searched) "SEARCHING...\nUNABLE TO CONNECT" else "NO DATA"
            c in extra -> extra.getValue(c)
            c == "06A0" -> "46 A0 " + ((1..misfires.size).fold(1L shl 31) { b, n -> b or (1L shl (31 - n)) }).let { b -> (3 downTo 0).joinToString(" ") { hx((b shr (it * 8) and 255).toInt()) } }
            c.length == 4 && c.startsWith("06") -> misfires.getOrNull(c.drop(2).toInt(16) - 0xA2)?.let { "46 ${c.drop(2)} 0C 24 ${hx(it shr 8)} ${hx(it and 255)} 00 00 FF FF" } ?: "NO DATA"
            c == "0100" -> { searched = true; "41 00 BE 3F B8 13" }        // 01, 03-07, 0B-11, 13, 15, 1C, 1F, 20
            c == "0120" -> "41 20 80 02 80 05"                              // 21, 2F, 31, 3E, 40
            c == "0140" -> "41 40 44 00 00 10"                              // 42, 46, 5C
            c == "0114" -> "41 14 82 FF"
            c == "0115" -> { val v = (wave(0.65, 0.1) * 200).toInt(); "41 15 ${hx(v)} FF" }
            c == "013E" -> { val v = (wave(420.0, 8.0) * 10).toInt() + 400; "41 3E ${hx(v shr 8)} ${hx(v and 255)}" }
            c == "2182" -> { val v = ((wave(78.0, 1.0) + 40) * 256).toInt(); "61 82 ${hx(v shr 8)} ${hx(v and 255)} ${hx((v shr 8) + 4)} 00" }
            // several readings in one request: the answers one after another, in numbered pieces like a real adapter sends them
            c.startsWith("01") && c.length > 4 -> {
                val all = listOf("41") + c.substring(2).chunked(2).flatMap { ObdParse.payloads(send("01$it", timeoutMs)).firstOrNull()?.drop(1)?.map(::hx).orEmpty() }
                if (all.size <= 7) all.joinToString(" ") else String.format(java.util.Locale.US, "%03X\n0: ", all.size) + all.take(6).joinToString(" ") +
                    all.drop(6).chunked(7).mapIndexed { i, l -> "\n${(i + 1) % 16}: " + l.joinToString(" ") }.joinToString("")
            }
            c == "0101" -> "41 01 ${hx(codesStored.size + if (codesStored.isEmpty()) 0 else 0x80)} 07 65 00"
            c == "010C" -> { val r = if (engineOn) ((pedal ?: wave(760.0, 40.0)) * 4).toInt() else 0; "41 0C ${hx(r shr 8)} ${hx(r and 255)}" }
            c == "0105" -> "41 05 ${hx((wave(91.0, 2.0) + 40).toInt())}"
            c == "0142" -> { val mv = if (engineOn) wave(14100.0, 120.0).toInt() else 12400; "41 42 ${hx(mv shr 8)} ${hx(mv and 255)}" }
            c == "010D" -> "41 0D 00"
            c == "0104" -> "41 04 ${hx((wave(22.0, 3.0) * 255 / 100).toInt())}"
            c == "010F" -> "41 0F ${hx(68)}"
            c == "0106" -> "41 06 ${hx((128 + wave(if (pedal == null) 8.0 else -4.0, 2.0) * 128 / 100).toInt())}"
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
            c == "04" && (refusesToClear || engineOn) -> "7F 04 22"
            c == "04" -> { codesStored.clear(); codesPending.clear(); "44" }
            else -> "NO DATA"
        }
        return "$reply\r\r>"
    }

    override fun close() { closed = true }
}
