// SyncCompatTest.kt — a new phone talking to an OLDER or a NEWER server (issue #18, phases 5-6).
//
// A small fake server (the JDK's own HTTP server) answers like a real one.  An older Ratchet Wrench server REFUSES records
// with fields it doesn't know (422), so the phone must not send the cost breakdown or the parts to it — and must keep them
// on the phone, intact, until the server is updated.  A newer server gets everything.
package com.ratchetwrench.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ratchetwrench.app.data.AppDatabase
import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.EntryPart
import com.ratchetwrench.app.data.Repository
import com.ratchetwrench.app.data.SecureStore
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.sync.SyncEngine
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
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
import java.net.InetSocketAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TestApp::class)
class SyncCompatTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private var server: HttpServer? = null
    /** Every POST /api/sync body the fake server received. */
    private val pushes = mutableListOf<JsonObject>()
    /** Runs while the fake server handles a push: stands in for the person editing on the phone mid-sync. */
    private var duringPush: (() -> Unit)? = null

    @After fun cleanUp() {
        server?.stop(0)
        SecureStore.tokenForTests = null
        val store = SecureStore(ctx); store.mode = "local"; store.serverFeatures = ""; store.serverEntryKinds = ""
        AppDatabase.resetForTests()
    }

    /** `features` = what /api/health lists (null = an older server that doesn't list the field, and refuses unknown fields). */
    private fun startServer(features: List<String>?): String {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        fun reply(ex: com.sun.net.httpserver.HttpExchange, code: Int, body: String) {
            val bytes = body.toByteArray(); ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(code, bytes.size.toLong()); ex.responseBody.use { it.write(bytes) }
        }
        s.createContext("/api/health") { ex ->
            val f = features?.let { ""","features":[${it.joinToString(",") { x -> "\"$x\"" }}]""" } ?: ""
            reply(ex, 200, """{"status":"ok","entry_kinds":["maintenance","repair","inspection","expense"]$f}""")
        }
        s.createContext("/api/sync") { ex ->
            if (ex.requestMethod == "GET") {
                reply(ex, 200, """{"server_time":"2026-01-01T00:00:00Z","next_since":"2026-01-01T00:00:00Z"}"""); return@createContext
            }
            val body = Json.parseToJsonElement(ex.requestBody.readBytes().decodeToString()).jsonObject
            pushes += body
            duringPush?.invoke(); duringPush = null
            // An older server refuses what it doesn't know: the cost breakdown, and the parts list.
            val unknown = features == null && (body["entry_parts"] != null ||
                body["entries"]?.jsonArray?.any { e -> e.jsonObject.keys.any { it.endsWith("_cost_cents") && it != "cost_cents" } } == true)
            if (unknown) { reply(ex, 422, """{"detail":"extra fields not permitted"}"""); return@createContext }
            // Otherwise every record is "applied" and echoed back as the server's copy.
            val results = body.entries.joinToString(",") { (kind, items) ->
                "\"$kind\":[" + items.jsonArray.joinToString(",") { r -> """{"id":${r.jsonObject["id"]},"status":"applied","record":${r}}""" } + "]"
            }
            reply(ex, 200, """{"server_time":"2026-01-01T00:00:00Z","results":{$results}}""")
        }
        s.start(); server = s
        return "http://127.0.0.1:${s.address.port}"
    }

    private fun connect(url: String) {
        val store = SecureStore(ctx)
        store.serverUrl = url; store.allowHttpLocal = true
        SecureStore.tokenForTests = "test-token"
        store.mode = "server"; store.lastSince = null; store.serverFeatures = ""; store.serverEntryKinds = ""
    }

    private suspend fun seed(repo: Repository) {
        val v = Vehicle(id = "00000000-0000-4000-8000-0000000000a1", make = "Lexus", model = "RC 350")
        repo.saveVehicle(v)
        val e = Entry(id = "00000000-0000-4000-8000-0000000000b1", vehicle_id = v.id, date = "2024-05-01", type_key = "brake_pads", kind = "repair",
            cost_cents = 17000, parts_cost_cents = 4500, labor_cost_cents = 12000, other_cost_cents = 500)
        repo.saveEntry(e, isNew = true, parts = listOf(EntryPart(id = "00000000-0000-4000-8000-0000000000c1", vehicle_id = v.id, entry_id = e.id,
            name = "Brake pad set", brand = "Akebono", part_number = "ACT1234", origin = "aftermarket", quantity = 2, unit_cost_cents = 4500)))
    }

    @Test fun anOlderServerNeverGetsTheBreakdownOrPartsAndTheyStayOnThePhone() = runBlocking {
        connect(startServer(features = null))
        val repo = Repository(ctx); seed(repo)
        SyncEngine(ctx).run()                                                 // would throw if the phone sent what the old server refuses
        assertNull("no sync error", SecureStore(ctx).lastSyncError)
        val sentEntry = pushes.flatMap { it["entries"]?.jsonArray.orEmpty() }.single().jsonObject
        assertEquals("the total still goes up", "17000", sentEntry["cost_cents"].toString())
        assertFalse("no breakdown sent", sentEntry.keys.any { it.endsWith("_cost_cents") && it != "cost_cents" })
        assertTrue("no parts sent", pushes.none { it["entry_parts"] != null })
        val db = AppDatabase.get(ctx)
        val e = db.entries().get("00000000-0000-4000-8000-0000000000b1")!!
        assertFalse("the entry itself synced", e.dirty)
        assertEquals("the breakdown is kept on the phone", listOf(4500, 12000, 500), listOf(e.parts_cost_cents, e.labor_cost_cents, e.other_cost_cents))
        assertTrue("the part waits, still queued", db.entryParts().get("00000000-0000-4000-8000-0000000000c1")!!.dirty)
    }

    @Test fun aNewerServerGetsTheBreakdownAndTheParts() = runBlocking {
        connect(startServer(features = listOf("itemized_costs", "entry_parts")))
        val repo = Repository(ctx); seed(repo)
        SyncEngine(ctx).run()
        val sentEntry = pushes.flatMap { it["entries"]?.jsonArray.orEmpty() }.single().jsonObject
        assertEquals("4500", sentEntry["parts_cost_cents"].toString())
        assertEquals("12000", sentEntry["labor_cost_cents"].toString())
        assertEquals("500", sentEntry["other_cost_cents"].toString())
        val sentPart = pushes.flatMap { it["entry_parts"]?.jsonArray.orEmpty() }.single().jsonObject
        assertEquals("\"Brake pad set\"", sentPart["name"].toString())
        assertEquals("\"aftermarket\"", sentPart["origin"].toString())
        assertEquals("2", sentPart["quantity"].toString())
        assertEquals("4500", sentPart["unit_cost_cents"].toString())
        assertEquals("00000000-0000-4000-8000-0000000000b1", sentPart["entry_id"]!!.toString().trim('"'))
        val db = AppDatabase.get(ctx)
        assertFalse("part synced", db.entryParts().get("00000000-0000-4000-8000-0000000000c1")!!.dirty)
        assertNotNull(db.entries().get("00000000-0000-4000-8000-0000000000b1")!!.parts_cost_cents)
    }

    @Test fun updatingTheServerLaterSendsWhatWasWaiting() = runBlocking {
        connect(startServer(features = null))
        val repo = Repository(ctx); seed(repo)
        SyncEngine(ctx).run()
        // The person updates the server: the next sync sends the breakdown (entry changed) and the waiting part.
        server!!.stop(0); pushes.clear()
        connect(startServer(features = listOf("itemized_costs", "entry_parts")))
        val db = AppDatabase.get(ctx)
        db.entries().upsert(db.entries().get("00000000-0000-4000-8000-0000000000b1")!!.copy(dirty = true))
        SyncEngine(ctx).run()
        assertTrue("the waiting part went up", pushes.any { it["entry_parts"] != null })
        assertFalse(db.entryParts().get("00000000-0000-4000-8000-0000000000c1")!!.dirty)
    }

    /** D139: Update mileage saved while a sync was running used to be overwritten by the computer's (older) reply to that sync. */
    @Test fun anEditMadeDuringASyncIsKeptAndSentNextTime() = runBlocking {
        connect(startServer(features = listOf("itemized_costs", "entry_parts")))
        val repo = Repository(ctx)
        val v = Vehicle(id = "00000000-0000-4000-8000-0000000000a2", make = "Lexus", model = "RC 350", current_mileage = 48000)
        repo.saveVehicle(v)
        duringPush = { runBlocking { Thread.sleep(5); repo.setCurrentMileage(v.id, 48500) } }   // typed while the first push is on its way
        SyncEngine(ctx).run()
        val db = AppDatabase.get(ctx)
        val after = db.vehicles().get(v.id)!!
        assertEquals("the new mileage is kept", 48500, after.current_mileage)
        assertTrue("and still queued for the computer", after.dirty)
        SyncEngine(ctx).run()
        val sent = pushes.last()["vehicles"]!!.jsonArray.single().jsonObject
        assertEquals("the next sync sends it", "48500", sent["current_mileage"].toString())
        assertFalse("then it's synced", db.vehicles().get(v.id)!!.dirty)
    }
}
