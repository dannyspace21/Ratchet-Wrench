// AlsoFoundTest.kt — reading an owner's manual offers the maintenance and warranty in the same book (D187).
package com.ratchetwrench.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ratchetwrench.app.data.DocReads
import com.ratchetwrench.app.data.DocResult
import com.ratchetwrench.app.data.DocSource
import com.ratchetwrench.app.data.Repository
import com.ratchetwrench.app.data.Vehicle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TestApp::class)
class AlsoFoundTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/warranty_tests.json").isFile }
    private val cases = Json.parseToJsonElement(File(root, "catalog/warranty_tests.json").readText()).jsonObject
    private fun pages(kind: String, name: String) = cases[kind]!!.jsonArray.map { it.jsonObject }
        .first { name in it["name"]!!.jsonPrimitive.content }["pages"]!!.jsonArray.map { it.jsonPrimitive.content }

    private suspend fun done(vehicle: String, kind: String): DocResult = withTimeout(20_000) {
        (DocReads.state(DocReads.key(vehicle, kind)).first { it is DocReads.State.Done || it is DocReads.State.Failed } as DocReads.State.Done).result
    }

    @Test fun theWarrantyInAManualIsOfferedUntilItIsCheckedOrPutAway() = runBlocking {
        val repo = Repository(ctx).also { it.store.mode = "local" }
        repo.saveVehicle(Vehicle(id = "duc-1", make = "Ducati", model = "Monster 696", year = 2009, kind = "motorcycle"))
        val text = pages("read", "(Ducati)") + pages("named", "Honda")
        DocReads.start(ctx, repo, "duc-1", "manual", DocSource.Text(text))
        val manual = done("duc-1", "manual")
        assertEquals(1, manual.also!!.warranty)
        assertEquals(0, manual.also!!.schedule)
        DocReads.clear(DocReads.key("duc-1", "manual"))              // the specs were saved: the offer stays
        val offer = DocReads.offer("duc-1").value!!
        assertEquals("Motorcycle Limited Warranty", offer.named.names.first())

        DocReads.follow(ctx, repo, "duc-1", "warranty")
        val warranty = done("duc-1", "warranty") as DocResult.Warranty
        assertEquals(listOf("emissions"), warranty.found.map { it.key })
        assertEquals(0, DocReads.offer("duc-1").value!!.warranty)
        DocReads.putAway("duc-1")
        assertNull(DocReads.offer("duc-1").value)
    }
}
