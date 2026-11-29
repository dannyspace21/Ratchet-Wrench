package com.ratchetwrench.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ratchetwrench.app.data.Attachment
import com.ratchetwrench.app.data.Repository
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.domain.ManualFiles
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Deleting a saved owner's-manual PDF on the phone: the file goes, a link is kept, and the specs are NEVER touched. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TestApp::class)
class ManualDeleteTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val mazda = "https://www.mazdausa.com/siteassets/pdf/owners-optimized/2021/mazda6/2021-mazda6-owners-manual.pdf"

    @After fun phoneOnlyAgain() { Repository(ctx).store.mode = "local" }

    /** Same captions as the computer (server/app/routers/attachments.py), so both read the link back the same way. */
    @Test fun captionKeepsTheLinkLikeTheComputer() {
        val cap = ManualFiles.caption("www.mazdausa.com", mazda)
        assertEquals("Owner's manual (from www.mazdausa.com) $mazda", cap)
        assertEquals(mazda, ManualFiles.link(cap))
        assertEquals("Owner's manual (from www.mazdausa.com)", ManualFiles.title(cap))
        // A long link drops the host first; a link too long to fit at all isn't kept (never cut in half).
        val long = "https://example.com/" + "a".repeat(215)
        assertEquals("Owner's manual $long", ManualFiles.caption("example.com", long))
        val tooLong = "https://example.com/" + "a".repeat(300)
        assertEquals("Owner's manual (from example.com)", ManualFiles.caption("example.com", tooLong))
        assertNull(ManualFiles.link("Owner's manual"))
        assertEquals("Owner's manual", ManualFiles.title("Owner's manual"))
    }

    private suspend fun setUp(repo: Repository, caption: String): Pair<Vehicle, File> {
        val v = Vehicle(make = "Mazda", model = "Mazda6", year = 2021)
        repo.saveVehicle(v)
        repo.saveSpec(v.id, "oil_type", "SAE 0W-20", "manual")
        repo.saveSpec(v.id, "coolant_type", "FL-22", "manual")
        val pdf = File(ctx.filesDir, "manuals").apply { mkdirs() }.let { File(it, "manual-test-${System.nanoTime()}.pdf") }
        pdf.writeBytes("%PDF-1.4 test".toByteArray())
        repo.addPhoto(v.id, null, "manual", pdf.path, "application/pdf", caption)
        return v to pdf
    }

    private suspend fun specsOf(repo: Repository, v: Vehicle) =
        repo.db.specs().observeFor(v.id).first().filter { it.deleted_at == null }.associate { it.key to it.value }

    @Test fun pdfFromThePhoneIsDeletedAndSpecsStay() = runBlocking {
        val repo = Repository(ctx); repo.store.mode = "local"
        val (v, pdf) = setUp(repo, "Owner's manual")
        val before = specsOf(repo, v)
        val m = manualsOf(repo, v).single()
        assertNull(repo.deleteManualPdf(m.id))
        assertFalse("file deleted", pdf.exists())
        assertTrue("no link: the record goes too", manualsOf(repo, v).isEmpty())
        assertEquals(before, specsOf(repo, v))
        assertEquals("SAE 0W-20", specsOf(repo, v)["oil_type"])
    }

    @Test fun pdfFromALinkKeepsTheLinkAndSpecsStay() = runBlocking {
        val repo = Repository(ctx); repo.store.mode = "local"
        val (v, pdf) = setUp(repo, ManualFiles.caption("www.mazdausa.com", mazda))
        val before = specsOf(repo, v)
        assertNull(repo.deleteManualPdf(manualsOf(repo, v).single().id))
        assertFalse("file deleted", pdf.exists())
        val kept = manualsOf(repo, v).single()
        assertEquals(mazda, ManualFiles.link(kept.caption))
        assertNull("no file any more", kept.localPath)
        assertFalse(kept.has_file)
        assertTrue("nothing left to upload", repo.db.attachments().pendingUploads().none { it.id == kept.id })
        assertEquals(before, specsOf(repo, v))
    }

    @Test fun computerUnreachableStillDeletesThePhonesCopy() = runBlocking {
        val repo = Repository(ctx)
        val (v, pdf) = setUp(repo, "Owner's manual")
        val m = manualsOf(repo, v).single()
        repo.db.attachments().upsert(m.copy(has_file = true))           // already uploaded to the computer
        repo.store.mode = "server"; repo.store.serverUrl = "https://127.0.0.1:9"
        val msg = repo.deleteManualPdf(m.id)
        assertNotNull("says the computer's copy is still there", msg)
        assertTrue(msg!!.contains("computer"))
        assertFalse("this phone's copy is gone", pdf.exists())
        assertEquals("specs untouched", "FL-22", specsOf(repo, v)["coolant_type"])
    }

    @Test fun onlyManualsCanBeDeletedThisWay() = runBlocking {
        val repo = Repository(ctx); repo.store.mode = "local"
        val v = Vehicle(make = "Mazda", model = "Mazda6"); repo.saveVehicle(v)
        val photo = File(ctx.filesDir, "receipt-${System.nanoTime()}.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        repo.addPhoto(v.id, null, "receipt", photo.path, "image/jpeg", "Receipt")
        val a: Attachment = repo.db.attachments().observeForVehicle(v.id).first().single()
        repo.deleteManualPdf(a.id)
        assertTrue(photo.exists())
        assertNotNull(repo.db.attachments().get(a.id))
    }

    private suspend fun manualsOf(repo: Repository, v: Vehicle) =
        repo.db.attachments().observeForVehicle(v.id).first().filter { it.category == "manual" && it.deleted_at == null }
}
