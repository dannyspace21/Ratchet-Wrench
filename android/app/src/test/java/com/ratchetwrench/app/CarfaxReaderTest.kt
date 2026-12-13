package com.ratchetwrench.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.PdfLayoutReader
import com.ratchetwrench.app.data.Repository
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.domain.CarfaxEntry
import com.ratchetwrench.app.domain.CarfaxReader
import com.ratchetwrench.app.domain.LayoutItem
import com.ratchetwrench.app.domain.LayoutPage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Carfax reports are read and saved on the phone, with no computer (D150).  The shared cases in
 * catalog/carfax_reads.json: each PDF in catalog/carfax/, read by the phone's own PDF reader (PdfBox) and Carfax
 * reader, gives exactly the records the computer reads (server/tests/test_carfax_reads.py checks the same file).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TestApp::class)
class CarfaxReaderTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/carfax_reads.json").isFile }

    private fun expected(o: JsonObject) = CarfaxEntry(
        date = o["date"]!!.jsonPrimitive.content, mileage = o["mileage"]!!.let { if (it is JsonNull) null else it.jsonPrimitive.int },
        typeKey = o["type_key"]!!.jsonPrimitive.content, customType = o["custom_type"]!!.jsonPrimitive.content,
        kind = o["kind"]!!.jsonPrimitive.content, description = o["description"]!!.jsonPrimitive.content,
        shopName = o["shop_name"]!!.jsonPrimitive.content, performedBy = o["performed_by"]!!.jsonPrimitive.content,
        notes = o["notes"]!!.jsonPrimitive.content, suggested = o["suggested"]!!.jsonPrimitive.boolean, visit = o["visit"]!!.jsonPrimitive.int)

    @After fun phoneOnlyAgain() { Repository(ctx).store.mode = "local" }

    @Test fun sharedCasesReadTheSameAsTheComputer() = runBlocking {
        val cases = Json.parseToJsonElement(File(root, "catalog/carfax_reads.json").readText()).jsonObject["cases"]!!.jsonArray
        assertEquals(4, cases.size)
        for (c in cases.map { it.jsonObject }) {
            val pdf = c["pdf"]!!.jsonPrimitive.content
            val pages = PdfLayoutReader.read(ctx, File(root, pdf))
            val (format, entries) = CarfaxReader.read(pages)
            assertEquals(pdf, c["format"]!!.jsonPrimitive.content, format)
            val want = c["entries"]!!.jsonArray.map { expected(it.jsonObject) }
            assertEquals("$pdf: how many", want.size, entries.size)
            want.zip(entries).forEach { (w, got) -> assertEquals(pdf, w, got) }
        }
    }

    @Test fun dashAndCommentAsOnePiece() {
        // The same page as server test_dash_and_comment_as_one_piece.
        fun i(x: Double, y: Double, t: String) = LayoutItem(x, y, t)
        val page = LayoutPage(612.0, listOf(i(59.0, 700.0, "Date"), i(132.0, 700.0, "Mileage"), i(184.0, 700.0, "Source"), i(350.0, 700.0, "Comments"),
            i(59.0, 680.0, "04/27/2015"), i(184.0, 680.0, "Pennsylvania"), i(184.0, 668.0, "Motor Vehicle Dept."),
            i(350.0, 680.0, "Title issued or updated"), i(350.0, 668.0, "-First owner reported"),
            i(350.0, 656.0, "- Titled or registered as personal lease"), i(355.0, 644.0, "vehicle"), i(184.0, 620.0, "4.7 / 5.0")), "")
        val (format, entries) = CarfaxReader.read(listOf(page))
        assertEquals("dealer_report", format)
        assertEquals("Title issued or updated; First owner reported; Titled or registered as personal lease vehicle", entries[0].description)
        assertEquals("Pennsylvania Motor Vehicle Dept.", entries[0].shopName)
    }

    /** Read, review and save with no computer: records, odometer readings, reminders and the PDF, all waiting to sync. */
    @Test fun importsWithNoComputer() = runBlocking {
        val repo = Repository(ctx).also { it.store.mode = "local" }
        repo.saveVehicle(Vehicle(id = "cf-1", make = "Lexus", model = "RC 350", year = 2015))
        // One record already typed in by the owner: shown as already in the history, not ticked.
        repo.db.entries().upsert(Entry(vehicle_id = "cf-1", type_key = "oil_change", date = "2019-03-15", description = "Oil change"))
        val pdf = File(root, "catalog/carfax/history_report.pdf")
        val found = CarfaxReader.read(PdfLayoutReader.read(ctx, pdf)).second
        val proposals = repo.carfaxProposals("cf-1", found)
        val oil = proposals.first { it.entry.typeKey == "oil_change" }
        assertTrue(oil.duplicate); assertFalse(oil.entry.suggested)
        val picked = proposals.filter { it.entry.suggested && !it.duplicate }.map { it.entry }
        val saved = repo.applyCarfax("cf-1", picked, updateOdometer = true, updateReminders = true)
        assertEquals(picked.size, saved.created)
        val entries = repo.db.entries().observeFor("cf-1").first()
        assertEquals(picked.size, entries.count { it.source == "carfax" && it.dirty })
        assertTrue("odometer readings added", saved.readings > 0)
        assertEquals(33800, repo.db.vehicles().get("cf-1")!!.current_mileage)
        assertTrue("a tire rotation reminder was created", "Tire rotation" in saved.remindersCreated)
        repo.keepCarfax("cf-1", pdf.copyTo(File(ctx.cacheDir, "c.pdf"), overwrite = true), 1)
        val doc = repo.db.attachments().observeForVehicle("cf-1").first().single { it.category == "carfax" }
        assertTrue(!doc.has_file && doc.localPath != null && File(doc.localPath!!).isFile)
        // Saving the same records again adds nothing.
        assertEquals(0, repo.applyCarfax("cf-1", picked, updateOdometer = true, updateReminders = true).created)
    }
}
