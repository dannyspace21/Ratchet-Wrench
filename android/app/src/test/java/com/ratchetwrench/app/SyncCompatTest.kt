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
import kotlinx.coroutines.flow.first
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
    /** Extra kinds the fake server's GET /api/sync returns (e.g. ,"diag_codes":[…]). */
    private var pullExtra = ""
    /** The shop rate the fake server holds (GET /api/sync returns it in settings once set), and a hook run while it takes a PUT. */
    private var serverRate: String? = null
    private var duringSettingsPut: (() -> Unit)? = null

    @After fun cleanUp() {
        server?.stop(0)
        SecureStore.tokenForTests = null
        val store = SecureStore(ctx); store.mode = "local"; store.serverFeatures = ""; store.serverEntryKinds = ""
        store.shopRateCents = null; store.shopRateDirty = false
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
                val settings = serverRate?.let { ""","settings":{"shop_rate_cents":$it}""" } ?: ""
                reply(ex, 200, """{"server_time":"2026-01-01T00:00:00Z","next_since":"2026-01-01T00:00:00Z"$pullExtra$settings}"""); return@createContext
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
        s.createContext("/api/auth/settings") { ex ->
            val body = Json.parseToJsonElement(ex.requestBody.readBytes().decodeToString()).jsonObject
            body["shop_rate_cents"]?.let { serverRate = it.toString() }
            duringSettingsPut?.invoke(); duringSettingsPut = null
            reply(ex, 200, """{"shop_rate_cents":${serverRate ?: "null"}}""")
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

    /** D142 (2.2.0): Pulse records — trouble codes, "Codes cleared" and saved readings — reach a computer that knows them. */
    @Test fun pulseCodesEventsAndReadingsGoToTheComputer() = runBlocking {
        connect(startServer(features = listOf("itemized_costs", "entry_parts", "diagnostics")))
        val repo = Repository(ctx); seed(repo)
        val vid = "00000000-0000-4000-8000-0000000000a1"
        val db = AppDatabase.get(ctx)
        db.diag().upsertCode(com.ratchetwrench.app.data.DiagCode(vehicle_id = vid, code = "P0420", status = "stored", description = "Catalyst",
            first_seen = "2026-12-01T10:00:00Z", last_seen = "2026-12-01T10:00:00Z", mileage = 42100, freeze = "rpm=1850.0;coolant=88.0", in_history = true))
        db.diag().upsertEvent(com.ratchetwrench.app.data.DiagEvent(vehicle_id = vid, at = "2026-12-01T11:00:00Z", codes = "P0420", mileage = 42110))
        db.diag().putSnapshot(com.ratchetwrench.app.data.ObdSnapshot.of(vid, 1_764_583_200_000L, mapOf("rpm" to 750.0, "voltage" to 14.2, "bad" to Double.NaN)))
        SyncEngine(ctx).run()
        assertNull(SecureStore(ctx).lastSyncError)
        val code = pushes.flatMap { it["diag_codes"]?.jsonArray.orEmpty() }.single().jsonObject
        assertEquals("\"P0420\"", code["code"].toString())
        assertEquals("\"rpm=1850.0;coolant=88.0\"", code["freeze"].toString())
        assertFalse("phone-only fields stay home", code.containsKey("dirty") || code.containsKey("created_at"))
        assertEquals("\"P0420\"", pushes.flatMap { it["diag_events"]?.jsonArray.orEmpty() }.single().jsonObject["codes"].toString())
        val snap = pushes.flatMap { it["obd_snapshots"]?.jsonArray.orEmpty() }.single().jsonObject
        assertEquals("\"rpm=750.0;voltage=14.2\"", snap["readings"].toString())
        assertTrue(db.diag().dirtyCodes().isEmpty() && db.diag().dirtyEvents().isEmpty() && db.diag().dirtySnapshots().isEmpty())
    }

    /** A computer older than 2.2.0 never gets Pulse records (it would refuse the batch); they wait on the phone and go after it is updated. */
    @Test fun pulseRecordsWaitForAnOlderComputer() = runBlocking {
        connect(startServer(features = listOf("itemized_costs", "entry_parts")))
        val repo = Repository(ctx); seed(repo)
        val db = AppDatabase.get(ctx)
        db.diag().upsertCode(com.ratchetwrench.app.data.DiagCode(vehicle_id = "00000000-0000-4000-8000-0000000000a1", code = "P0171", status = "pending",
            description = "Lean", first_seen = "2026-12-01T10:00:00Z", last_seen = "2026-12-01T10:00:00Z"))
        SyncEngine(ctx).run()
        assertTrue(pushes.none { it.containsKey("diag_codes") })
        assertEquals(1, db.diag().dirtyCodes().size)
        server!!.stop(0); pushes.clear()
        connect(startServer(features = listOf("itemized_costs", "entry_parts", "diagnostics")))
        SyncEngine(ctx).run()
        assertTrue(pushes.any { it.containsKey("diag_codes") })
        assertTrue(db.diag().dirtyCodes().isEmpty())
    }

    /** Codes and readings from the computer (another phone, or after reinstalling) land on this phone, not marked to send back. */
    @Test fun pulseRecordsFromTheComputerArriveOnThePhone() = runBlocking {
        val vid = "00000000-0000-4000-8000-0000000000a1"
        pullExtra = ""","diag_codes":[{"id":"00000000-0000-4000-8000-0000000000d1","vehicle_id":"$vid","code":"P0300","status":"stored",""" +
            """"description":"Random misfire","first_seen":"2026-12-01T10:00:00Z","last_seen":"2026-12-01T10:00:00Z","mileage":null,"freeze":"",""" +
            """"cleared_at":null,"cleared_by":null,"in_history":false,"created_at":"2026-12-01T10:00:00Z","updated_at":"2026-12-01T10:00:00Z",""" +
            """"deleted_at":null,"owner_id":"u1","server_modified_at":"2026-12-01T10:00:00Z"}],""" +
            """"obd_snapshots":[{"id":"00000000-0000-4000-8000-0000000000e1","vehicle_id":"$vid","at":"2026-12-01T10:00:00+00:00","readings":"rpm=700.0",""" +
            """"created_at":"2026-12-01T10:00:00Z","updated_at":"2026-12-01T10:00:00Z","deleted_at":null}]"""
        connect(startServer(features = listOf("itemized_costs", "entry_parts", "diagnostics")))
        val repo = Repository(ctx); seed(repo)
        SyncEngine(ctx).run()
        val db = AppDatabase.get(ctx)
        val c = db.diag().openCodes(vid).single()
        assertEquals("P0300", c.code); assertFalse(c.dirty)
        val t = db.diag().observeTelemetry(vid).first()
        assertEquals(700.0, t.single().value, 0.0)
        assertEquals(java.time.Instant.parse("2026-12-01T10:00:00Z").toEpochMilli(), t.single().at)
    }

    /** D143: a 2.3 computer gets the Service Board's jobs, the job time and the basket item's job; an older one gets none of them. */
    @Test fun jobsAndJobTimeGoToA23Computer() = runBlocking {
        connect(startServer(features = listOf("itemized_costs", "entry_parts", "diagnostics", "jobs")))
        val repo = Repository(ctx); seed(repo)
        val vid = "00000000-0000-4000-8000-0000000000a1"
        val db = AppDatabase.get(ctx)
        val e = db.entries().get("00000000-0000-4000-8000-0000000000b1")!!
        repo.saveEntry(e.copy(performed_by = "diy", minutes = 85), isNew = false)
        repo.saveJob(com.ratchetwrench.app.data.Job(id = "00000000-0000-4000-8000-0000000000f1", vehicle_id = vid, title = "Wipers", status = "in_progress",
            started_at = "2026-12-12T15:00:00Z"))
        repo.saveShoppingItem(com.ratchetwrench.app.data.ShoppingItem(id = "00000000-0000-4000-8000-0000000000f2", vehicle_id = vid,
            job_id = "00000000-0000-4000-8000-0000000000f1", description = "Wiper blades"))
        SyncEngine(ctx).run()
        assertNull(SecureStore(ctx).lastSyncError)
        assertEquals("85", pushes.flatMap { it["entries"]?.jsonArray.orEmpty() }.single().jsonObject["minutes"].toString())
        val job = pushes.flatMap { it["jobs"]?.jsonArray.orEmpty() }.single().jsonObject
        assertEquals("\"in_progress\"", job["status"].toString())
        assertEquals("null", job["entry_id"].toString())
        assertFalse("phone-only fields stay home", job.containsKey("dirty") || job.containsKey("created_at"))
        val jobPush = pushes.indexOfFirst { it.containsKey("jobs") }; val shopPush = pushes.indexOfFirst { it.containsKey("shopping") }
        assertTrue("the job goes before the basket item that points to it", jobPush in 0 until shopPush)
        assertEquals("\"00000000-0000-4000-8000-0000000000f1\"", pushes[shopPush]["shopping"]!!.jsonArray.single().jsonObject["job_id"].toString())
        assertTrue(db.jobs().dirty().isEmpty())
    }

    @Test fun jobsAndJobTimeWaitForAnOlderComputer() = runBlocking {
        connect(startServer(features = listOf("itemized_costs", "entry_parts", "diagnostics")))
        val repo = Repository(ctx); seed(repo)
        val vid = "00000000-0000-4000-8000-0000000000a1"
        val db = AppDatabase.get(ctx)
        val e = db.entries().get("00000000-0000-4000-8000-0000000000b1")!!
        repo.saveEntry(e.copy(performed_by = "diy", minutes = 40), isNew = false)
        repo.saveJob(com.ratchetwrench.app.data.Job(vehicle_id = vid, title = "Wipers"))
        SyncEngine(ctx).run()
        assertNull(SecureStore(ctx).lastSyncError)
        assertFalse("no job time sent", pushes.flatMap { it["entries"]?.jsonArray.orEmpty() }.single().jsonObject.containsKey("minutes"))
        assertTrue("no jobs sent", pushes.none { it.containsKey("jobs") })
        assertEquals("the time is kept on the phone", 40, db.entries().get(e.id)!!.minutes)
        assertEquals("the job waits, still queued", 1, db.jobs().dirty().size)
    }

    /** Daniel, 2.5.9: the shop labor rate kept disappearing.  Each keystroke saves it and starts a sync; a sync that sent
     *  an earlier keystroke (a cleared box) marked the rate as sent, and the pull then put the blank back over the new rate. */
    @Test fun aShopRateTypedWhileASyncRunsIsKeptAndSent() = runBlocking {
        connect(startServer(features = listOf("jobs")))
        val store = SecureStore(ctx)
        store.shopRateCents = null; store.shopRateDirty = true                  // the box was cleared...
        duringSettingsPut = { store.shopRateCents = 12500; store.shopRateDirty = true } // ...and 125.00 typed while that was sent
        SyncEngine(ctx).run()
        assertNull("no sync error", SecureStore(ctx).lastSyncError)
        assertEquals("the pull doesn't put the blank back", 12500, SecureStore(ctx).shopRateCents)
        assertTrue("the new rate is still waiting to go", SecureStore(ctx).shopRateDirty)
        SyncEngine(ctx).run()
        assertEquals("the computer gets the new rate", "12500", serverRate)
        assertFalse(SecureStore(ctx).shopRateDirty)
        assertEquals(12500, SecureStore(ctx).shopRateCents)
    }

    /** Daniel, 2.5.23: "didn't accept 53 records: Unknown vehicle" after every sync.  They were records of a deleted vehicle. */
    @Test fun recordsOfADeletedVehicleAreRemovedAndNeverSent() = runBlocking {
        connect(startServer(features = listOf("itemized_costs", "entry_parts", "jobs", "warranty", "diagnostics")))
        val repo = Repository(ctx); seed(repo)
        val kept = Vehicle(id = "00000000-0000-4000-8000-0000000000a2", make = "Honda", model = "Civic")
        repo.saveVehicle(kept)
        repo.saveEntry(Entry(id = "00000000-0000-4000-8000-0000000000b2", vehicle_id = kept.id, date = "2024-06-01", type_key = "oil_change"), isNew = true)
        repo.deleteVehicle("00000000-0000-4000-8000-0000000000a1")
        SyncEngine(ctx).run()
        SyncEngine(ctx).run()
        assertNull("no sync problem", SecureStore(ctx).lastSyncError)
        assertTrue("the deletion itself is sent", pushes.flatMap { it["vehicles"]?.jsonArray.orEmpty() }
            .any { it.jsonObject["id"].toString().contains("a1") && it.jsonObject["deleted_at"].toString() != "null" })
        val sent = pushes.flatMap { p -> p.filterKeys { it !in setOf("vehicles", "jobs", "shopping", "recalls") }.values.flatMap { it.jsonArray } }
        assertTrue("nothing of the deleted vehicle is sent", sent.none { it.jsonObject["vehicle_id"].toString().contains("a1") })
        val db = AppDatabase.get(ctx)
        assertNull("its history is gone from the phone", db.entries().get("00000000-0000-4000-8000-0000000000b1"))
        assertNull(db.entryParts().get("00000000-0000-4000-8000-0000000000c1"))
        assertNotNull("the other vehicle keeps its history", db.entries().get("00000000-0000-4000-8000-0000000000b2"))
    }

    /** A new table with a vehicle_id must join the clean-up. */
    @Test fun everyVehicleTableIsCleanedUp() {
        val sql = AppDatabase.get(ctx).openHelper.writableDatabase
        val tables = mutableListOf<String>()
        sql.query("SELECT name, sql FROM sqlite_master WHERE type = 'table'").use { c -> while (c.moveToNext()) if (c.getString(1).contains("`vehicle_id`")) tables += c.getString(0) }
        assertEquals(tables.sorted(), AppDatabase.VEHICLE_TABLES.sorted())
    }

    /** The rate set on the phone is still there after the app is closed and opened again, and after a sync. */
    @Test fun theShopRateStaysAfterARestartAndASync() = runBlocking {
        connect(startServer(features = listOf("jobs")))
        SecureStore(ctx).apply { shopRateCents = 9500; shopRateDirty = true }
        SyncEngine(ctx).run()
        AppDatabase.resetForTests()                                             // the app is closed and opened again
        SyncEngine(ctx).run()
        assertEquals(9500, SecureStore(ctx).shopRateCents)
        assertEquals("9500", serverRate)
        SecureStore(ctx).mode = "local"                                         // and on the phone only
        SecureStore(ctx).shopRateCents = 11000
        assertEquals(11000, SecureStore(ctx).shopRateCents)
    }

    /** An app update replaces the app without pausing it: only what is on disk survives.  The rate is on disk. */
    @Test fun theShopRateIsOnDiskBeforeAnUpdateInstalls() {
        SecureStore(ctx).shopRateCents = 13500
        SecureStore.flushToDisk(ctx)
        val xml = java.io.File(ctx.applicationInfo.dataDir, "shared_prefs/rw_prefs.xml").readText()
        assertTrue("written to disk: $xml", xml.contains("name=\"shop_rate_cents\" value=\"13500\""))
    }
}
