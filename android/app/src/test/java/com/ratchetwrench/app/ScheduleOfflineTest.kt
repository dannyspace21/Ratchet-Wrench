package com.ratchetwrench.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ratchetwrench.app.data.Repository
import com.ratchetwrench.app.data.ScheduleIntake
import com.ratchetwrench.app.data.Vehicle
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The Service Schedule works on a phone with no computer: a document is read here, its lines wait for review,
 * a re-read keeps what the owner accepted, and a document can move to another vehicle on the phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TestApp::class)
class ScheduleOfflineTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "server/tests/real_schedule_excerpts.json").isFile }

    /** The Ford F-150 (2017) manual excerpt the server reader is tested with. */
    private fun fordPages(): List<String> {
        val doc = Json.parseToJsonElement(File(root, "server/tests/real_schedule_excerpts.json").readText())
            .jsonObject["docs"]!!.jsonObject["ford_f150_2017"]!!.jsonObject
        return doc["pages"]!!.jsonArray.map { it.jsonPrimitive.content }
    }

    @After fun phoneOnlyAgain() { Repository(ctx).store.mode = "local" }

    @Test fun readsAndKeepsAcceptedLinesWithNoComputer() = runBlocking {
        val repo = Repository(ctx).also { it.store.mode = "local" }
        val ford = Vehicle(id = "ford-1", make = "Ford", model = "F-150", year = 2017)
        repo.saveVehicle(ford)

        val doc = repo.readScheduleDocument("ford-1", ScheduleIntake.Source(fordPages()))
        assertEquals("included", doc.state)
        assertEquals("ok", doc.fit)
        assertTrue(doc.in_use)
        val lines = repo.db.schedule().itemsOf(doc.id)
        assertEquals(54, lines.size)
        assertTrue(lines.all { it.review == "pending" && it.dirty })
        assertTrue(repo.db.schedule().docsFor("ford-1").any { it.id == doc.id })

        // The owner accepts one line; reading the same document again keeps it and replaces only the pending ones.
        val first = lines.first()
        repo.db.schedule().upsertItem(first.copy(review = "accepted", dirty = true))
        val again = repo.readScheduleDocument("ford-1", ScheduleIntake.Source(fordPages()))
        assertEquals(doc.id, again.id)
        val after = repo.db.schedule().itemsOf(doc.id)
        assertEquals(54, after.size)
        assertEquals(1, after.count { it.review == "accepted" })
    }

    @Test fun pastedTextIsReadHere() = runBlocking {
        val repo = Repository(ctx).also { it.store.mode = "local" }
        repo.saveVehicle(Vehicle(id = "ford-2", make = "Ford", model = "F-150", year = 2017))
        val doc = repo.readScheduleDocument("ford-2", ScheduleIntake.fromText(fordPages().joinToString("\n")))
        assertEquals("included", doc.state)
        assertTrue(repo.db.schedule().itemsOf(doc.id).isNotEmpty())
    }

    @Test fun blankTextSaysWhatToDo() = runBlocking {
        val repo = Repository(ctx).also { it.store.mode = "local" }
        repo.saveVehicle(Vehicle(id = "ford-3", make = "Ford", model = "F-150", year = 2017))
        try {
            repo.readScheduleDocument("ford-3", ScheduleIntake.fromText("   "))
            fail("a blank document should not read")
        } catch (e: java.io.IOException) {
            assertTrue(e.message!!.contains("Paste text"))
        }
    }

    @Test fun movesADocumentToAnotherVehicleOnThePhone() = runBlocking {
        val repo = Repository(ctx).also { it.store.mode = "local" }
        repo.saveVehicle(Vehicle(id = "ford-4", make = "Ford", model = "F-150", year = 2017))
        repo.saveVehicle(Vehicle(id = "civic-4", make = "Honda", model = "Civic", year = 2016))
        val doc = repo.readScheduleDocument("ford-4", ScheduleIntake.Source(fordPages()))
        repo.moveScheduleDoc(doc, "civic-4")

        // The old document is gone from the Ford; the Civic has it, and it doesn't fit that car.
        assertTrue(repo.db.schedule().docsFor("ford-4").none { it.id == doc.id })
        val moved = repo.db.schedule().docsFor("civic-4").single()
        assertEquals("mismatch", moved.fit)
        assertTrue(!moved.in_use)
        assertEquals(54, repo.db.schedule().itemsOf(moved.id).size)
        assertTrue(repo.db.schedule().itemsOf(doc.id).isEmpty())
    }
}
