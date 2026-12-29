// MakerScan.kt — finds which of the manufacturer's sensors (MakerBook) a car answers, a few at a time while it stands still, and keeps
// reading those that did.  What was found is remembered per vehicle, so it is only looked for once.
package com.ratchetwrench.app.domain.obd

class MakerScan(private val asks: List<MakerAsk>, private val standard: Set<String>, saved: String = "") {
    /** One answered request and the readings taken from it (a sensor OBDb confirmed for this car takes the standard reading's place). */
    private class Found(val ask: MakerAsk, val gives: List<Pair<Pid, MakerSensor>>)

    private val stamp = "${asks.size}-${asks.fold(7) { h, a -> h * 31 + a.id.hashCode() }.toUInt().toString(36)}"
    private val found = ArrayList<Found>()
    private val claimed = HashSet<String>()
    private val seen = LinkedHashSet<String>()
    private val later = LinkedHashSet<Int>()       // "not now": asked once more at the end
    private var next = 0
    private var turn = 0
    private val quiet = HashMap<Route, Int>()      // requests without any answer since the computer last said something
    private val misses = HashMap<String, Int>()

    init {
        val f = saved.split(';')
        if (f.size == 4 && f[0] == stamp) {
            next = f[1].toIntOrNull()?.coerceIn(0, asks.size) ?: 0
            for (i in f[2].split(',').mapNotNull { it.toIntOrNull(36) }) asks.getOrNull(i)?.let(::take)
            later += f[3].split(',').mapNotNull { it.toIntOrNull(36) }.filter { it in asks.indices }
        }
    }

    val total get() = asks.size
    val checked get() = (next - later.size).coerceAtLeast(0)
    val done get() = next >= asks.size && later.isEmpty()
    /** The readings that have given a value since connecting, under their headings' order. */
    val pids: List<Pid> get() = found.flatMap { f -> f.gives.map { it.first } }.filter { it.key in seen }

    /** Of those, the ones OBDb confirmed on this model and year. */
    val sure: Set<String> get() = found.filter { it.ask.sure }.flatMap { f -> f.gives.map { it.first.key } }.filter { it in seen }.toSet()

    /** What to remember: which list this was, how far it got, what answered, and what to ask again. */
    fun save() = listOf(stamp, next, found.joinToString(",") { asks.indexOf(it.ask).toString(36) }, later.joinToString(",") { it.toString(36) }).joinToString(";")

    /**
     * What [a] can add.  When OBDb lists several ways to read the same thing from one answer (they differ between gearboxes, say) and
     * hasn't confirmed one for this car, none is shown: at most one of them would be right.
     */
    private fun useful(a: MakerAsk): List<Pair<Pid, MakerSensor>> = a.sensors.filter { s -> a.sure || a.sensors.count { it.pid.key == s.pid.key } == 1 }.mapNotNull { s ->
        val same = if (s.same.isEmpty()) null else Pids.byKey[s.same]
        when {
            same != null && same.key in standard -> null
            same != null && a.sure -> same.copy(code = Pids.MAKER) to s
            else -> s.pid to s
        }
    }.distinctBy { it.first.key }.filter { it.first.key !in claimed }

    private fun take(a: MakerAsk): Found? = useful(a).takeIf { it.isNotEmpty() }?.let { g -> claimed += g.map { it.first.key }; Found(a, g).also { found += it } }

    /** Ask up to [count] of the requests not tried yet.  Call it only while the car stands still.  Returns the new readings. */
    suspend fun look(elm: Elm327, count: Int): Map<String, Double> {
        val out = LinkedHashMap<String, Double>()
        var asked = 0
        while (asked < count && !done) {
            val again = next >= asks.size
            val i = if (again) later.first() else next
            val a = asks[i]
            if ((quiet[a.route] ?: 0) < QUIET && useful(a).isNotEmpty()) {
                asked++
                val reply = elm.ask(a)
                val data = reply?.let(a::data); val no = reply?.let(a::refusal)
                if (data == null && no == null) quiet[a.route] = if (reply == null) QUIET else (quiet[a.route] ?: 0) + 1 else quiet[a.route] = 0
                if (data != null) {
                    val values = useful(a).mapNotNull { (p, s) -> s.read(data)?.let { p.key to it } }
                    if (values.isNotEmpty()) { take(a); out += values; seen += values.map { it.first } }
                } else if (no in NOT_NOW && !again) later += i
            }
            if (again) later -= i else next++
        }
        return out
    }

    /**
     * Read the next [count] of the requests that answered, all from one computer.  The value is null for a reading that wasn't answered
     * twice in a row, so an old one isn't left showing.
     */
    suspend fun read(elm: Elm327, count: Int): Map<String, Double?> {
        if (found.isEmpty()) return emptyMap()
        if (turn >= found.size) turn = 0
        val route = found[turn].ask.route
        val out = LinkedHashMap<String, Double?>()
        for (n in 0 until count) {
            val f = found.getOrNull(turn)?.takeIf { it.ask.route == route } ?: break
            turn++
            val data = elm.ask(f.ask)?.let(f.ask::data)
            for ((p, s) in f.gives) {
                val v = data?.let(s::read)
                if (v != null) { seen += p.key; misses -= p.key; out[p.key] = v }
                else if ((misses.merge(p.key, 1, Int::plus) ?: 0) >= 2) out[p.key] = null
            }
        }
        return out
    }

    private companion object {
        const val QUIET = 3                                   // a computer that isn't there: stop asking it
        val NOT_NOW = setOf(0x21, 0x22, 0x23, 0x24, 0x78)     // busy, or the conditions aren't right
    }
}
