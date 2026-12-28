// StreamLink.kt — talks to an ELM327 adapter over a pair of streams (Bluetooth's; a pretend one in the tests).
//
// An answer can come late.  The next request then used to read it as its own answer, and from there on every answer belonged to the
// request before it, so nothing made sense and Pulse let go of the car (D196).  After a late answer the two are lined up again first.
package com.ratchetwrench.app.domain.obd

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

open class StreamLink(private val input: InputStream, private val output: OutputStream, private val shut: () -> Unit) : ObdLink {
    private var late = false        // the last request got no ">" in time
    private var unanswered = 0      // requests in a row the adapter said nothing at all to

    // Counted on the clock that stops while the phone sleeps: a nap in the middle of an answer isn't the adapter being slow.
    private fun now() = System.nanoTime() / 1_000_000

    override suspend fun send(cmd: String, timeoutMs: Long): String = withContext(Dispatchers.IO) {
        try {
            if (late) lineUp()
            while (input.available() > 0) input.read()   // anything left over from an earlier answer
            write("$cmd\r")
            val (text, whole) = answer(timeoutMs)
            late = !whole
            unanswered = if (whole || text.isNotEmpty()) 0 else unanswered + 1
            if (unanswered >= GONE) throw ObdException("The adapter stopped answering. Check that it's plugged in.")
            text
        } catch (e: IOException) { throw ObdException("The adapter stopped answering. Check that it's plugged in.") }
    }

    private fun write(s: String) { output.write(s.toByteArray(Charsets.US_ASCII)); output.flush() }

    /** What comes back up to the adapter's ">", and whether that came in time. */
    private suspend fun answer(timeoutMs: Long): Pair<String, Boolean> {
        val sb = StringBuilder()
        val end = now() + timeoutMs
        while (true) {
            if (input.available() > 0) {
                val ch = input.read()
                if (ch < 0) throw ObdException("The adapter disconnected.")
                if (ch.toChar() == '>') return sb.toString() to true
                sb.append(ch.toChar())
            } else if (now() > end) return sb.toString() to false
            else delay(8)
        }
    }

    /** Wait for the late answer's end.  Still nothing: a space makes the adapter drop what it is doing (it ignores one while idle). */
    private suspend fun lineUp() {
        if (!answer(300).second) { write(" "); answer(1_000) }
        late = false
    }

    override fun close() { runCatching { shut() } }

    private companion object { const val GONE = 4 }
}
