// PdfGridReaderTest.kt — a maintenance table in a PDF is read on the phone, from the file to the lines (D187).
package com.ratchetwrench.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ratchetwrench.app.data.PdfGridReader
import com.ratchetwrench.app.domain.BikeSchedule
import com.ratchetwrench.app.domain.PdfGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TestApp::class)
class PdfGridReaderTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    /** Made by server/tests/test_bike_schedule.py (_table_pdf): AES-256 protected with no password, as makers' manuals are. */
    @Test fun aProtectedPdfsTableIsRead() {
        val f = File.createTempFile("table", ".pdf")
        javaClass.getResourceAsStream("/maintenance_table_protected.pdf")!!.use { i -> f.outputStream().use { i.copyTo(it) } }
        val (jobs, pages) = BikeSchedule.readGrids(PdfGridReader.read(ctx, f, listOf(0, 7)))
        assertEquals(listOf(0), pages)
        assertEquals(listOf("Replace engine oil", "Inspect air filter", "Replace air filter", "Replace spark plugs", "Inspect brake fluid",
            "Replace brake fluid", "Inspect valve clearance", "Lubricate drive chain"), jobs.map { it.name })
        assertEquals(listOf(600L, 4000L, 8000L, 12000L), jobs.first().rule.dl)
        assertTrue(jobs.all { it.sure })
        f.delete()
    }

    @Test fun aFileThatIsNotAPdfGivesNothingAndNoError() {
        val f = File.createTempFile("broken", ".pdf").also { it.writeText("%PDF-1.7\nnot really") }
        assertTrue(PdfGridReader.read(ctx, f, listOf(0)).isEmpty())
        f.delete()
    }

    @Test fun likelyPagesAreFoundByTheirText() {
        assertTrue(PdfGrid.looksLikeGrid("Periodic maintenance\nmiles\nkm\n600\n1000\n4000\n6000\n8000\n12000\nEngine oil R R R R"))
        assertTrue(PdfGrid.looksLikeGrid("km x1000 1 12 24 36"))
        assertFalse(PdfGrid.looksLikeGrid("Never ride more than 5000 km without service."))
        assertEquals(listOf(1, 2, 3), PdfGrid.gridPages(listOf("", "", "km x1000 1 12 24", "", "")))
    }

    /** With real manuals on this machine: RW_MANUALS="a.pdf:63-64:27,b.pdf:..." (file, PDF pages, lines expected). */
    @Test fun realManualsOnThisMachine() {
        val list = System.getenv("RW_MANUALS") ?: ""
        assumeTrue(list.isNotBlank())
        for (x in list.split(",")) {
            val (path, span, count) = x.split(":")
            val (a, b) = span.split("-").map { it.toInt() }
            val jobs = BikeSchedule.readGrids(PdfGridReader.read(ctx, File(path), (a - 1 until b).toList())).first
            File("$path.phone.txt").writeText(jobs.joinToString("\n") { "${it.page}|${it.name}|${it.rule.json()}|${it.notes}|${it.quote}|${it.sure}" })
            assertEquals(path, count.toInt(), jobs.size)
        }
    }
}
