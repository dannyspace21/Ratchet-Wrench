// BigManualTest.kt — issue #25: a manual bigger than the old 40 MB limit must download (streamed to a file, never held in memory).
package com.ratchetwrench.app

import com.ratchetwrench.app.data.LinkError
import com.ratchetwrench.app.data.ManualFetch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.InputStream

class BigManualTest {
    /** A stream of [size] bytes made on the fly (so the test itself uses no memory for it). */
    private fun fake(size: Long) = object : InputStream() {
        var left = size
        override fun read(): Int = if (left-- > 0) 0x41 else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = minOf(len.toLong(), left).toInt(); java.util.Arrays.fill(b, off, off + n, 0x41); left -= n; return n
        }
    }

    @Test fun aSixtyMegabytePdfStreamsToDiskPastTheOldFortyMegabyteLimit() {
        val out = File.createTempFile("big-manual", ".pdf"); val seen = mutableListOf<Long>()
        try {
            val head = "%PDF-1.7\n".toByteArray()
            val size = ManualFetch.streamToFile(head, fake(60_000_000), out, ManualFetch.MAX_PDF_BYTES) { seen += it }
            assertEquals(60_000_000L + head.size, size)
            assertEquals(size, out.length())
            assertTrue("progress is reported while it downloads", seen.size > 10 && seen.last() == size && seen == seen.sorted())
            assertTrue("well above the old limit", out.length() > 40L * 1024 * 1024)
        } finally { out.delete() }
    }

    @Test fun theSafetyCapStillStopsAnAbsurdFileAndLeavesNothingBehind() {
        val out = File.createTempFile("huge-manual", ".pdf")
        try {
            ManualFetch.streamToFile("%PDF-".toByteArray(), fake(5_000_000), out, 1_000_000)
            fail("expected a LinkError")
        } catch (e: LinkError) {
            assertTrue(e.message!!.contains("larger than"))
            assertFalse("a refused download is deleted", out.exists())
        } finally { out.delete() }
        assertEquals(1_000_000_000L, ManualFetch.MAX_PDF_BYTES)
    }
}
