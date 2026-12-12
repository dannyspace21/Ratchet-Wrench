// DatabaseUpgradeTest.kt — updating the app must never lose data.
//
// Builds a REAL version-1 database (exactly the tables the previous app
// versions created, from app/schemas/.../1.json) with a vehicle in it, then
// opens it with the current app.  The vehicle must still be there and the
// new shopping list table must work.
package com.ratchetwrench.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.ratchetwrench.app.data.AppDatabase
import com.ratchetwrench.app.data.ShoppingItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TestApp::class)
class DatabaseUpgradeTest {
    /** Issue #18 (phases 5-6): a version-3 database (as release 1.0.54 made it) gets the cost-breakdown columns and the parts table, data intact. */
    @Test fun version3DatabaseUpgradesToItemizedCostsAndEntryPartsWithoutLosingData() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        AppDatabase.resetForTests()
        val file = ctx.getDatabasePath("ratchet-wrench.db")
        file.parentFile?.mkdirs(); file.delete()
        val schema = Json.parseToJsonElement(File("schemas/com.ratchetwrench.app.data.AppDatabase/3.json").readText())
            .jsonObject["database"]!!.jsonObject
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            for (e in schema["entities"]!!.jsonArray) {
                val table = e.jsonObject["tableName"]!!.jsonPrimitive.content
                old.execSQL(e.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                e.jsonObject["indices"]?.jsonArray?.forEach { i -> old.execSQL(i.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { old.execSQL(it.jsonPrimitive.content) }
            old.execSQL("""INSERT INTO vehicles (id, kind, year, make, model, `trim`, nickname, vin, current_mileage, mileage_unit,
                photo_attachment_id, parts_url, owners_url, notes, created_at, updated_at, deleted_at, dirty)
                VALUES ('v1', 'car', 2015, 'Lexus', 'RC 350', '', 'Daily', '', 42000, 'mi', NULL, '', '', '', 'x', 'x', NULL, 0)""")
            old.execSQL("""INSERT INTO entries (id, vehicle_id, kind, type_key, custom_type, date, mileage, description, parts_used, cost_cents,
                performed_by, shop_name, notes, source, created_at, updated_at, deleted_at, dirty)
                VALUES ('e1', 'v1', 'repair', 'brake_pads', '', '2024-05-01', 41000, 'Front pads', 'pads', 38450, 'shop', 'Dealer', '', 'manual', 'x', 'x', NULL, 0)""")
            old.version = 3
        }
        val db = AppDatabase.get(ctx)
        runBlocking {
            val e = db.entries().get("e1")!!
            assertEquals(38450, e.cost_cents)                               // the total is untouched …
            assertEquals(null, e.parts_cost_cents); assertEquals(null, e.labor_cost_cents); assertEquals(null, e.other_cost_cents)   // … and "not itemized" is null, not zero
            db.entries().upsert(e.copy(parts_cost_cents = 9000, labor_cost_cents = 29450))
            assertEquals(29450, db.entries().get("e1")?.labor_cost_cents)
            db.entryParts().upsert(com.ratchetwrench.app.data.EntryPart(id = "p1", vehicle_id = "v1", entry_id = "e1", name = "Brake pad set", quantity = 2))
            assertEquals(2, db.entryParts().forEntry("e1").single().quantity)
        }
        AppDatabase.resetForTests()
    }

    @Test fun version1DatabaseUpgradesWithoutLosingData() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        AppDatabase.resetForTests()
        val file = ctx.getDatabasePath("ratchet-wrench.db")
        file.parentFile?.mkdirs(); file.delete()

        // The version-1 database, exactly as Room created it.
        val schema = Json.parseToJsonElement(File("schemas/com.ratchetwrench.app.data.AppDatabase/1.json").readText())
            .jsonObject["database"]!!.jsonObject
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            for (e in schema["entities"]!!.jsonArray) {
                val table = e.jsonObject["tableName"]!!.jsonPrimitive.content
                old.execSQL(e.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                e.jsonObject["indices"]?.jsonArray?.forEach { i ->
                    old.execSQL(i.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            schema["setupQueries"]!!.jsonArray.forEach { old.execSQL(it.jsonPrimitive.content) }
            old.execSQL("""INSERT INTO vehicles (id, kind, year, make, model, `trim`, nickname, vin, current_mileage, mileage_unit,
                photo_attachment_id, parts_url, owners_url, notes, created_at, updated_at, deleted_at, dirty)
                VALUES ('v1', 'car', 2015, 'Lexus', 'RC 350', '', 'Daily', '', 42000, 'mi', NULL, '', '', '', 'x', 'x', NULL, 0)""")
            old.version = 1
        }

        val db = AppDatabase.get(ctx)
        runBlocking {
            assertEquals("Lexus", db.vehicles().get("v1")?.make)
            db.shopping().upsert(ShoppingItem(id = "s1", vehicle_id = "v1", description = "Oil filter", quantity = 2))
            assertEquals(2, db.shopping().get("s1")?.quantity)
            db.recalls().upsert(com.ratchetwrench.app.data.VehicleRecall(id = "r1", vehicle_id = "v1", campaign = "20V012000"))
            assertEquals("open", db.recalls().get("r1")?.status)
            // Version 7 (issue #82): the Service Schedule tables are there.
            db.schedule().upsertItem(com.ratchetwrench.app.data.ScheduleItem(id = "i1", vehicle_id = "v1", doc_id = "d1", name = "Rotate tires"))
            assertEquals("pending", db.schedule().item("i1")?.review)
        }
        AppDatabase.resetForTests()
    }

    /** Issue #82: a version-6 database (release 2.0.x) gets the three Service Schedule tables, data intact. */
    @Test fun version6DatabaseUpgradesToServiceScheduleWithoutLosingData() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        AppDatabase.resetForTests()
        val file = ctx.getDatabasePath("ratchet-wrench.db")
        file.parentFile?.mkdirs(); file.delete()
        val schema = Json.parseToJsonElement(File("schemas/com.ratchetwrench.app.data.AppDatabase/6.json").readText())
            .jsonObject["database"]!!.jsonObject
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            for (e in schema["entities"]!!.jsonArray) {
                val table = e.jsonObject["tableName"]!!.jsonPrimitive.content
                old.execSQL(e.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                e.jsonObject["indices"]?.jsonArray?.forEach { i ->
                    old.execSQL(i.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            schema["setupQueries"]!!.jsonArray.forEach { old.execSQL(it.jsonPrimitive.content) }
            val cols = schema["entities"]!!.jsonArray.first { it.jsonObject["tableName"]!!.jsonPrimitive.content == "vehicles" }
                .jsonObject["fields"]!!.jsonArray.map { it.jsonObject["columnName"]!!.jsonPrimitive.content }
            val values = cols.map { c -> when (c) { "id" -> "'v1'"; "make" -> "'Lexus'"; "model" -> "'IS 350'"; "year" -> "2022"; "current_mileage" -> "21000"
                "deleted_at", "photo_attachment_id", "purchase_price_cents", "purchase_date", "purchase_mileage" -> "NULL"; "dirty" -> "0"; else -> "''" } }
            old.execSQL("INSERT INTO vehicles (${cols.joinToString { "`$it`" }}) VALUES (${values.joinToString()})")
            old.version = 6
        }
        val db = AppDatabase.get(ctx)
        runBlocking {
            assertEquals("IS 350", db.vehicles().get("v1")?.model)
            db.schedule().upsertDoc(com.ratchetwrench.app.data.ScheduleDoc(id = "d1", vehicle_id = "v1", title = "Warranty and Services Guide", state = "included"))
            db.schedule().upsertSetting(com.ratchetwrench.app.data.ScheduleSetting(id = "s1", vehicle_id = "v1", conditions = "dusty"))
            assertEquals("included", db.schedule().doc("d1")?.state)
            assertEquals("dusty", db.schedule().setting("s1")?.conditions)
        }
        AppDatabase.resetForTests()
    }
    /** Pulse (D141): a version-7 database (release 2.1.19) gains the diagnostics tables; the vehicle is untouched. */
    @Test fun version7DatabaseUpgradesToPulseDiagnosticsWithoutLosingData() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        AppDatabase.resetForTests()
        val file = ctx.getDatabasePath("ratchet-wrench.db")
        file.parentFile?.mkdirs(); file.delete()
        val schema = Json.parseToJsonElement(File("schemas/com.ratchetwrench.app.data.AppDatabase/7.json").readText())
            .jsonObject["database"]!!.jsonObject
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            for (e in schema["entities"]!!.jsonArray) {
                val table = e.jsonObject["tableName"]!!.jsonPrimitive.content
                old.execSQL(e.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                e.jsonObject["indices"]?.jsonArray?.forEach { i ->
                    old.execSQL(i.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            schema["setupQueries"]!!.jsonArray.forEach { old.execSQL(it.jsonPrimitive.content) }
            val cols = schema["entities"]!!.jsonArray.first { it.jsonObject["tableName"]!!.jsonPrimitive.content == "vehicles" }
                .jsonObject["fields"]!!.jsonArray.map { it.jsonObject["columnName"]!!.jsonPrimitive.content }
            val values = cols.map { c -> when (c) { "id" -> "'v1'"; "make" -> "'Lexus'"; "model" -> "'IS 350'"; "year" -> "2022"; "current_mileage" -> "21000"
                "deleted_at", "photo_attachment_id", "purchase_price_cents", "purchase_date", "purchase_mileage" -> "NULL"; "dirty" -> "0"; else -> "''" } }
            old.execSQL("INSERT INTO vehicles (${cols.joinToString { "`$it`" }}) VALUES (${values.joinToString()})")
            old.version = 7
        }
        val db = AppDatabase.get(ctx)
        runBlocking {
            assertEquals("IS 350", db.vehicles().get("v1")?.model)
            db.diag().upsertCode(com.ratchetwrench.app.data.DiagCode(id = "c1", vehicle_id = "v1", code = "P0420", status = "stored", description = "Catalyst",
                first_seen = "2026-01-01T00:00:00Z", last_seen = "2026-01-01T00:00:00Z"))
            db.diag().putSnapshot(com.ratchetwrench.app.data.ObdSnapshot.of("v1", 1L, mapOf("rpm" to 750.0)))
            assertEquals("P0420", db.diag().openCodes("v1").single().code)
            assertEquals(1, db.diag().snapshotCount("v1"))
        }
        AppDatabase.resetForTests()
    }

    /** D142 (2.2.0): a version-8 database (release 2.1.20) keeps its codes, clear events and readings, and all of them are queued to sync. */
    @Test fun version8DatabaseUpgradesToSyncedPulseWithoutLosingReadings() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        AppDatabase.resetForTests()
        val file = ctx.getDatabasePath("ratchet-wrench.db")
        file.parentFile?.mkdirs(); file.delete()
        val schema = Json.parseToJsonElement(File("schemas/com.ratchetwrench.app.data.AppDatabase/8.json").readText())
            .jsonObject["database"]!!.jsonObject
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            for (e in schema["entities"]!!.jsonArray) {
                val table = e.jsonObject["tableName"]!!.jsonPrimitive.content
                old.execSQL(e.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                e.jsonObject["indices"]?.jsonArray?.forEach { i ->
                    old.execSQL(i.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            schema["setupQueries"]!!.jsonArray.forEach { old.execSQL(it.jsonPrimitive.content) }
            val cols = schema["entities"]!!.jsonArray.first { it.jsonObject["tableName"]!!.jsonPrimitive.content == "vehicles" }
                .jsonObject["fields"]!!.jsonArray.map { it.jsonObject["columnName"]!!.jsonPrimitive.content }
            val values = cols.map { c -> when (c) { "id" -> "'v1'"; "make" -> "'Lexus'"; "model" -> "'IS 350'"; "year" -> "2022"; "current_mileage" -> "21000"
                "deleted_at", "photo_attachment_id", "purchase_price_cents", "purchase_date", "purchase_mileage" -> "NULL"; "dirty" -> "0"; else -> "''" } }
            old.execSQL("INSERT INTO vehicles (${cols.joinToString { "`$it`" }}) VALUES (${values.joinToString()})")
            old.execSQL("INSERT INTO diag_codes (id, vehicle_id, code, status, description, first_seen, last_seen, mileage, freeze, cleared_at, cleared_by, in_history) " +
                "VALUES ('c1', 'v1', 'P0420', 'stored', 'Catalyst', '2026-11-01T10:00:00Z', '2026-11-02T10:00:00Z', 20900, 'rpm=1850.0', NULL, NULL, 1)")
            old.execSQL("INSERT INTO diag_events (id, vehicle_id, at, kind, codes, mileage) VALUES ('e1', 'v1', '2026-11-03T10:00:00Z', 'cleared', 'P0420', 20950)")
            old.execSQL("INSERT INTO telemetry (vehicle_id, at, `key`, value) VALUES ('v1', 1764583200000, 'rpm', 750.0), ('v1', 1764583200000, 'coolant', 90.0), " +
                "('v1', 1764583260000, 'rpm', 800.0)")
            old.version = 8
        }
        val db = AppDatabase.get(ctx)
        runBlocking {
            val code = db.diag().code("c1")!!
            assertEquals(true, code.dirty); assertEquals("2026-11-02T10:00:00Z", code.updated_at); assertEquals("2026-11-01T10:00:00Z", code.created_at)
            assertEquals(listOf("e1"), db.diag().dirtyEvents().map { it.id })
            val snaps = db.diag().dirtySnapshots()
            assertEquals(2, snaps.size)
            assertEquals("rpm=750.0;coolant=90.0", snaps[0].readings)
            assertEquals("2025-12-01T10:00:00Z", snaps[0].at)
            assertEquals(3, db.diag().observeTelemetry("v1").first().size)
            db.openHelper.readableDatabase.query("SELECT name FROM sqlite_master WHERE name = 'telemetry'").use { assertEquals(0, it.count) }
        }
        AppDatabase.resetForTests()
    }

    /** D143 (2.3.0): a version-9 database (release 2.2.x) gains the Service Board's jobs, job time and the basket item's job; data intact. */
    @Test fun version9DatabaseUpgradesToServiceBoardWithoutLosingData() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        AppDatabase.resetForTests()
        val file = ctx.getDatabasePath("ratchet-wrench.db")
        file.parentFile?.mkdirs(); file.delete()
        val schema = Json.parseToJsonElement(File("schemas/com.ratchetwrench.app.data.AppDatabase/9.json").readText())
            .jsonObject["database"]!!.jsonObject
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            for (e in schema["entities"]!!.jsonArray) {
                val table = e.jsonObject["tableName"]!!.jsonPrimitive.content
                old.execSQL(e.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                e.jsonObject["indices"]?.jsonArray?.forEach { i ->
                    old.execSQL(i.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            schema["setupQueries"]!!.jsonArray.forEach { old.execSQL(it.jsonPrimitive.content) }
            val cols = schema["entities"]!!.jsonArray.first { it.jsonObject["tableName"]!!.jsonPrimitive.content == "vehicles" }
                .jsonObject["fields"]!!.jsonArray.map { it.jsonObject["columnName"]!!.jsonPrimitive.content }
            val values = cols.map { c -> when (c) { "id" -> "'v1'"; "make" -> "'Lexus'"; "model" -> "'IS 350'"; "year" -> "2022"; "current_mileage" -> "21000"
                "deleted_at", "photo_attachment_id", "purchase_price_cents", "purchase_date", "purchase_mileage" -> "NULL"; "dirty" -> "0"; else -> "''" } }
            old.execSQL("INSERT INTO vehicles (${cols.joinToString { "`$it`" }}) VALUES (${values.joinToString()})")
            old.execSQL("INSERT INTO entries (id, vehicle_id, kind, type_key, custom_type, date, mileage, description, parts_used, cost_cents, parts_cost_cents, " +
                "labor_cost_cents, other_cost_cents, performed_by, shop_name, notes, source, kind_confirmed, created_at, updated_at, deleted_at, dirty) VALUES " +
                "('e1', 'v1', 'maintenance', 'oil_change', '', '2026-11-01', 20900, '', '', 6240, NULL, NULL, NULL, 'diy', '', '', 'manual', 0, " +
                "'2026-11-01T10:00:00Z', '2026-11-01T10:00:00Z', NULL, 0)")
            old.version = 9
        }
        val db = AppDatabase.get(ctx)
        runBlocking {
            val e = db.entries().get("e1")!!
            assertEquals(6240, e.cost_cents); assertEquals(null, e.minutes)
            db.entries().upsert(e.copy(minutes = 40))
            assertEquals(40, db.entries().get("e1")!!.minutes)
            db.jobs().upsert(com.ratchetwrench.app.data.Job(id = "j1", vehicle_id = "v1", title = "Wipers", status = "in_progress", started_at = "2026-12-12T15:00:00Z"))
            assertEquals("in_progress", db.jobs().get("j1")!!.status)
            db.shopping().upsert(com.ratchetwrench.app.data.ShoppingItem(id = "s1", vehicle_id = "v1", description = "Wiper blades", job_id = "j1"))
            assertEquals("j1", db.shopping().get("s1")!!.job_id)
        }
        AppDatabase.resetForTests()
    }

    /** D146: a version-10 database (release 2.4) gets the warranty table, data intact. */
    @Test fun version10DatabaseUpgradesToWarrantyWithoutLosingData() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        AppDatabase.resetForTests()
        val file = ctx.getDatabasePath("ratchet-wrench.db")
        file.parentFile?.mkdirs(); file.delete()
        val schema = Json.parseToJsonElement(File("schemas/com.ratchetwrench.app.data.AppDatabase/10.json").readText())
            .jsonObject["database"]!!.jsonObject
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            for (e in schema["entities"]!!.jsonArray) {
                val table = e.jsonObject["tableName"]!!.jsonPrimitive.content
                old.execSQL(e.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                e.jsonObject["indices"]?.jsonArray?.forEach { i ->
                    old.execSQL(i.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            schema["setupQueries"]!!.jsonArray.forEach { old.execSQL(it.jsonPrimitive.content) }
            old.execSQL("INSERT INTO jobs (id, vehicle_id, title, type_key, status, notes, created_at, updated_at, dirty) VALUES " +
                "('j1', 'v1', 'Wipers', 'wipers', 'up', '', '2026-11-01T10:00:00Z', '2026-11-01T10:00:00Z', 0)")
            old.version = 10
        }
        val db = AppDatabase.get(ctx)
        runBlocking {
            assertEquals("Wipers", db.jobs().get("j1")!!.title)
            db.warranty().upsert(com.ratchetwrench.app.data.WarrantyItem(id = "w1", vehicle_id = "v1", key = "basic", name = "Basic",
                months = 36, distance = 36000, unit = "mi", start_date = "2024-03-01"))
            assertEquals(36000, db.warranty().get("w1")!!.distance)
            assertEquals(1, db.warranty().forVehicle("v1").size)
        }
        AppDatabase.resetForTests()
    }
}
