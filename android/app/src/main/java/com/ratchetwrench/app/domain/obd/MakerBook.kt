// MakerBook.kt — the manufacturer's own sensors for every make OBDb covers (D189): which computer to ask for what, and how to read the
// answer.  The lists are resources/obd/*.tsv, made by tools/make_obd_makers.py from OBDb (github.com/OBDb) and kept under OBDb's licence
// (CC BY-SA 4.0).  Requests only read (services 21 and 22).  Most entries aren't confirmed for every model and year, so a value is only
// used when it is within its limits, and never moves the mileage or raises a warning unless OBDb confirmed it for this model and year.
package com.ratchetwrench.app.domain.obd

/** Where a request goes: the CAN id to [send] to and [receive] from (3 hex digits, or 8 on 29-bit cars), and the extra address some cars use. */
data class Route(val send: String, val receive: String = "", val ext: String = "", val extBack: String = "") {
    val wide get() = send.length == 8
}

/** One value inside an answer: [bit] and [length] say where, the rest how to read it. */
class MakerSensor(val pid: Pid, val same: String, private val bit: Int, private val length: Int, private val signed: Boolean, private val lowFirst: Boolean,
                  private val scale: Double, private val add: Double, private val min: Double?, private val max: Double?, private val emptyLow: Double?, private val emptyHigh: Double?,
                  /** The first byte says the unit: 1 = km, 2 = miles (Toyota's dash). */ private val unitFirst: Boolean = false) {
    /** The value in [data] (the bytes after the request's own echo), or null when it isn't there, is the car's "no value", or can't be true. */
    fun read(data: IntArray): Double? {
        if (length !in 1..32 || bit + length > data.size * 8) return null
        var raw = 0L
        if (lowFirst && length > 8) {
            val from = bit / 8; val n = (length + 7) / 8
            for (i in n - 1 downTo 0) raw = (raw shl 8) or data[from + i].toLong()
            // the wanted bits are counted from the top of the turned-around bytes
            raw = (raw shr (n * 8 - length - bit % 8).coerceAtLeast(0)) and ((1L shl length) - 1)
        } else for (i in bit until bit + length) raw = (raw shl 1) or ((data[i / 8] shr (7 - i % 8)) and 1).toLong()
        // Every bit set is how most computers say "no value"; a percentage or a small number may really be full.
        if (length >= 16 && !signed && raw == (1L shl length) - 1) return null
        if (signed && raw and (1L shl (length - 1)) != 0L) raw -= 1L shl length
        val v = (raw * scale + add) * if (!unitFirst) 1.0 else when (data[0]) { 1 -> 1.0; 2 -> 1.609344; else -> return null }
        if (emptyLow != null && v <= emptyLow + NEAR || emptyHigh != null && v >= emptyHigh - NEAR) return null
        if (min != null && v < min - NEAR || max != null && v > max + NEAR) return null
        if (pid.measure == "temp" && v <= -40) return null    // -40 is a sensor that isn't there
        return v
    }
    private companion object { const val NEAR = 1e-6 }
}

/** One request and everything in its answer.  [sure] = OBDb confirmed it on this model and year. */
class MakerAsk(val id: String, val route: Route, val request: String, val sensors: List<MakerSensor>, val sure: Boolean) {
    private val want = request.chunked(2).map { it.toInt(16) }

    /** The data after the echo ("62 11 5A …" for "22115A"), or null when [reply] isn't an answer to this request. */
    fun data(reply: String): IntArray? {
        for (b in ObdParse.payloads(reply)) for (i in 0..2) {   // (some adapters leave the extra address in front)
            if (b.size <= i + want.size || b[i] != want[0] + 0x40) continue
            if ((1 until want.size).all { b[i + it] == want[it] }) return b.copyOfRange(i + want.size, b.size)
        }
        return null
    }

    /** The reason code when the computer turned the request down ("7F 22 31"), or null. */
    fun refusal(reply: String): Int? = ObdParse.payloads(reply).firstNotNullOfOrNull { b ->
        (0..1).firstOrNull { i -> b.size >= i + 3 && b[i] == 0x7F && b[i + 1] == want[0] }?.let { b[it + 2] }
    }
}

object MakerBook {
    private fun lines(name: String): Sequence<String> =
        MakerBook::class.java.getResourceAsStream("/obd/$name.tsv")?.bufferedReader(Charsets.UTF_8)?.lineSequence()?.filter { !it.startsWith("#") } ?: emptySequence()

    private val book: Map<String, Pair<Pid, String>> by lazy {
        lines("names").map { it.split('\t') }.filter { it.size == 7 }
            .associate { f -> f[0] to (Pid(Pids.MAKER, f[0], f[1], f[2], 0, f[3].toInt(), f[4], f[5]) { null } to f[6]) }
    }

    /** A manufacturer sensor by its key.  Reads the whole list the first time, so not on the screen's thread. */
    fun name(key: String): Pid? = book[key]?.first

    private fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    private val ALIAS = mapOf("chevy" to "chevrolet", "vw" to "volkswagen", "mercedes" to "mercedesbenz", "benz" to "mercedesbenz", 
        "rangerover" to "landrover", "vauxhall" to "vauxhallopel", "opel" to "vauxhallopel")

    /** Which of [names] (OBDb's "Lexus-RC", "Ford-F-150", "Toyota") describes this vehicle best; null when the make isn't there at all. */
    fun match(names: Collection<String>, make: String, model: String): String? {
        val mk = plain(make).let { ALIAS[it] ?: it }
        if (mk.isEmpty()) return null
        val mine = names.associateBy { plain(it) }.filterKeys { it.startsWith(mk) }.mapKeys { it.key.removePrefix(mk) }
        val words = model.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        val whole = words.joinToString("")
        if (whole.isNotEmpty()) {
            // "RC 350 F Sport" tries rc350fsport, rc350fs…, rc350, then rc; "is250" also tries is; "328i" is a 3 Series and "C 300" a C-Class
            val tries = LinkedHashSet<String>()
            for (n in words.size downTo 1) tries += words.take(n).joinToString("")
            for (n in 1..words.size) words.take(n).joinToString("").let { w -> tries += w.takeWhile { it.isLetter() }.takeIf { it.length >= 2 || mk == "mercedesbenz" }.orEmpty() }
            for (t in tries) if (t.isNotEmpty()) (mine[t] ?: mine[t + "class"])?.let { return it }
            Regex("^m?([1-8])\\d\\d").find(whole)?.takeIf { mk == "bmw" }?.let { m -> mine[m.groupValues[1] + "series"]?.let { return it } }
            // "Silverado" when only "Silverado 1500" and up are listed
            if (whole.length >= 3) mine.keys.filter { it.startsWith(whole) }.minWithOrNull(compareBy({ it.length }, { it }))?.let { return mine[it] }
        }
        return mine[""]
    }

    private fun inYears(ranges: String, year: Int?) = ranges.isEmpty() || year == null ||
        ranges.split('.').any { r -> val (a, b) = r.split('-').let { it[0].toInt() to it.last().toInt() }; year in a..b }

    /**
     * Ways to ask for the odometer that go before the lists.  Toyota, Lexus and Scion (OBDb): the engine computer keeps a copy, in km, and
     * the dash gives its own in the unit it shows.
     */
    fun odometers(make: String): List<MakerAsk> {
        if (plain(make) !in setOf("toyota", "lexus", "scion")) return emptyList()
        val pid = Pids.byKey.getValue("odometer").copy(code = Pids.MAKER)
        fun one(send: String, back: String, request: String, bit: Int) = MakerAsk("$send:$request", Route(send, back), request,
            listOf(MakerSensor(pid, "odometer", bit, 24, false, false, 1.0, 0.0, 0.0, 16777214.0, null, null, unitFirst = bit == 8)), false)
        return listOf(one("7E0", "7E8", "2128", 0), one("701", "709", "220103", 8), one("700", "708", "220103", 8))
    }

    /** Everything worth asking this vehicle, the confirmed ones first, then the engine and gearbox computers, one computer after another. */
    fun asks(make: String, model: String, year: Int?): List<MakerAsk> {
        class Line(val name: String, val from: Int?, val to: Int?, val list: String)
        val routes = ArrayList<Route>(); val requests = ArrayList<String>(); val models = ArrayList<Line>()
        for (l in lines("makers")) when (l[0]) {
            'E' -> l.split('\t').let { routes += Route(it[1], it[2], it[3], it[4]) }
            'C' -> requests += l
            'M' -> l.split('\t').let { models += Line(it[1], it[2].toIntOrNull(), it[3].toIntOrNull(), it[4]) }
        }
        fun of(name: String): List<MakerAsk> {
            val pages = models.filter { it.name == name }
            val page = pages.firstOrNull { it.from != null && year != null && year in it.from..it.to!! } ?: pages.firstOrNull { it.from == null } ?: return emptyList()
            var at = 0
            return page.list.split(',').filter { it.isNotEmpty() }.mapNotNull { x ->
                val sure = x.substringAfter('@', "-"); val valid = x.substringBefore('@').substringAfter('!', "")
                at += x.substringBefore('@').substringBefore('!').toInt(36)
                if (!inYears(valid, year)) null else ask(requests[at], routes, year != null && sure != "-" && inYears(sure, year))
            }
        }
        val name = match(models.map { it.name }, make, model) ?: return emptyList()
        val found = of(name).ifEmpty { match(models.map { it.name }, make, "")?.let(::of).orEmpty() }
        fun rank(r: Route) = when { r.send in setOf("7E0", "7E1", "18DA10F1", "18DA18F1") -> 0; r.ext.isEmpty() -> 1; else -> 2 }
        return found.distinctBy { it.id }.sortedWith(compareBy({ !it.sure }, { rank(it.route) }, { it.route.send }, { it.route.receive }, { it.route.ext }))
    }

    private fun ask(line: String, routes: List<Route>, sure: Boolean): MakerAsk? {
        val (_, e, request, list) = line.split('\t')
        val route = routes[e.toInt(36)]
        val sensors = list.split(',').mapNotNull { s ->
            val f = s.split(':'); val (pid, same) = book[f[0]] ?: return@mapNotNull null
            MakerSensor(pid, same, f[1].toInt(), f[2].toInt(), 's' in f[3], 'l' in f[3], f[4].toDouble(), f.getOrNull(5)?.toDoubleOrNull() ?: 0.0,
                f.getOrNull(6)?.toDoubleOrNull(), f.getOrNull(7)?.toDoubleOrNull(), f.getOrNull(8)?.toDoubleOrNull(), f.getOrNull(9)?.toDoubleOrNull(),
                unitFirst = same == "odometer" && request == "220103" && f[1] == "8" && f[2] == "24")
        }
        return if (sensors.isEmpty()) null else MakerAsk("${route.send}${route.ext}:$request", route, request, sensors, sure)
    }
}
