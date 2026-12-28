// MeteredLink.kt — counts how the adapter and the car answer, for Pulse's Connection details (D198).  It changes nothing about the talk.
package com.ratchetwrench.app.domain.obd

class MeteredLink(private val link: ObdLink, private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 }) : ObdLink {
    private var asked = 0; private var answered = 0; private var silent = 0; private var noData = 0
    private var totalMs = 0L; private var slowestMs = 0L
    private val errors = LinkedHashMap<String, Int>()
    private val recent = ArrayDeque<String>()

    override suspend fun send(cmd: String, timeoutMs: Long): String {
        val began = nowMs()
        val reply = try { link.send(cmd, timeoutMs) } catch (e: ObdException) { note(cmd, null, nowMs() - began); throw e }
        note(cmd, reply, nowMs() - began)
        return reply
    }

    @Synchronized private fun note(cmd: String, reply: String?, ms: Long) {
        val text = reply.orEmpty().replace(Regex("[\\r\\n>]+"), " ").trim()
        if (!cmd.startsWith("AT")) {
            asked++
            val bad = ERRORS.firstOrNull { text.contains(it, true) }
            when {
                text.isEmpty() -> silent++
                bad != null -> errors[bad] = (errors[bad] ?: 0) + 1
                else -> { answered++; totalMs += ms; slowestMs = maxOf(slowestMs, ms); if (text.contains("NO DATA", true)) noData++ }
            }
        }
        // The VIN is never written down: it is the answer to service 09, and to a manufacturer's F190.
        val shown = when { text.isEmpty() -> "nothing"; cmd.startsWith("09") || cmd.contains("F190") -> "(hidden)"; else -> text.take(40) }
        recent.addLast("$cmd = $shown, $ms ms")
        while (recent.size > KEEP) recent.removeFirst()
    }

    /** Start counting afresh: connecting is slow by nature and would hide what the drive is like. */
    @Synchronized fun restart() { asked = 0; answered = 0; silent = 0; noData = 0; totalMs = 0; slowestMs = 0; errors.clear() }

    /** The last few requests, newest last. */
    @Synchronized fun last(): String = recent.joinToString(" | ")

    @Synchronized fun lines(): List<Pair<String, String>> = listOf(
        "Requests" to "$asked asked, $answered answered",
        "Answer speed" to if (answered == 0) "nothing answered yet" else "${totalMs / answered} ms on average, $slowestMs ms at most",
        "Missed answers" to "$silent",
        "Not available in the car" to "$noData",
        "Adapter errors" to if (errors.isEmpty()) "none" else errors.entries.joinToString { "${it.key} ${it.value}" })

    @Synchronized fun brief() = "$asked requests, $silent missed, ${errors.values.sum()} errors, ${if (answered == 0) 0 else totalMs / answered} ms on average"

    override fun close() = link.close()

    private companion object {
        const val KEEP = 6
        val ERRORS = listOf("UNABLE TO CONNECT", "BUS INIT", "BUS BUSY", "BUS ERROR", "CAN ERROR", "DATA ERROR", "RX ERROR", "FB ERROR", "BUFFER FULL", "STOPPED", "LV RESET", "LP ALERT", "ACT ALERT")
    }
}
