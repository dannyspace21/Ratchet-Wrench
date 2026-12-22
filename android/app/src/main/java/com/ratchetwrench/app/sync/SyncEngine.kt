// SyncEngine.kt — keeps the phone and the server in step.
//
// One sync run does three things, in this order:
//   1. PUSH  — send every record changed on the phone (dirty) to
//              POST /api/sync.  The server applies "newest edit wins" and
//              returns its final copy of each record, which we store.
//   2. UPLOAD — upload photos taken on the phone (POST /api/attachments with
//              the phone-made ID, so a retry after a dropped connection can
//              never create a duplicate).
//   3. PULL  — GET /api/sync?since=<bookmark> for everything changed on the
//              server (including deletions) and store it, unless the phone
//              has a newer unsent edit of that record.
package com.ratchetwrench.app.sync

import android.content.Context
import com.ratchetwrench.app.data.Api
import com.ratchetwrench.app.data.AppDatabase
import com.ratchetwrench.app.data.Attachment
import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.EntryPart
import com.ratchetwrench.app.data.Job
import com.ratchetwrench.app.data.WarrantyItem
import com.ratchetwrench.app.data.JsonFormat
import com.ratchetwrench.app.data.OdometerReading
import com.ratchetwrench.app.data.Part
import com.ratchetwrench.app.data.Reminder
import com.ratchetwrench.app.data.SecureStore
import com.ratchetwrench.app.data.ShoppingItem
import com.ratchetwrench.app.data.VehicleRecall
import com.ratchetwrench.app.data.ScheduleDoc
import com.ratchetwrench.app.data.ScheduleItem
import com.ratchetwrench.app.data.ScheduleSetting
import com.ratchetwrench.app.data.DiagCode
import com.ratchetwrench.app.data.DiagEvent
import com.ratchetwrench.app.data.ObdSnapshot
import com.ratchetwrench.app.data.Spec
import com.ratchetwrench.app.data.SyncPull
import com.ratchetwrench.app.data.Synced
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.data.nowIso
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.Instant

class SyncEngine(private val context: Context) {
    private val db = AppDatabase.get(context)
    private val store = SecureStore(context)
    private val api = Api(store)
    private val json = JsonFormat

    // Fields the server accepts for each kind (it rejects anything else).
    private val allowed = mapOf(
        "vehicles" to setOf("id", "updated_at", "deleted_at", "kind", "year", "make", "model", "trim", "nickname", "vin",
            "current_mileage", "mileage_unit", "photo_attachment_id", "parts_url", "owners_url", "notes",
            "purchase_price_cents", "purchase_date", "purchase_mileage", "purchase_type"),
        "specs" to setOf("id", "updated_at", "deleted_at", "vehicle_id", "key", "value", "source"),
        "entries" to setOf("id", "updated_at", "deleted_at", "vehicle_id", "kind", "type_key", "custom_type", "date", "mileage",
            "description", "parts_used", "cost_cents", "parts_cost_cents", "labor_cost_cents", "other_cost_cents", "performed_by",
            "shop_name", "notes", "source", "kind_confirmed", "minutes"),
        "entry_parts" to setOf("id", "updated_at", "deleted_at", "vehicle_id", "entry_id", "name", "brand", "part_number", "origin",
            "quantity", "unit_cost_cents", "notes", "part_id"),
        "reminders" to setOf("id", "updated_at", "deleted_at", "vehicle_id", "type_key", "title", "interval_miles", "interval_months",
            "last_done_date", "last_done_mileage", "enabled", "notes"),
        "odometer" to setOf("id", "updated_at", "deleted_at", "vehicle_id", "date", "mileage", "note"),
        "parts" to setOf("id", "updated_at", "deleted_at", "vehicle_id", "type_key", "name", "part_number", "brand", "notes"),
        "attachments" to setOf("id", "updated_at", "deleted_at", "vehicle_id", "entry_id", "category", "caption"),
        "shopping" to setOf("id", "updated_at", "deleted_at", "vehicle_id", "reminder_id", "part_id", "type_key", "description",
            "part_number", "spec", "quantity", "purchased", "notes", "job_id"),
        // Service Board (D143): the jobs on the board.  Only a computer from 2.3 knows them ("jobs" in its features).
        "jobs" to setOf("id", "updated_at", "deleted_at", "vehicle_id", "title", "type_key", "reminder_id", "recall_id", "status",
            "started_at", "done_at", "entry_id", "notes"),
        // Warranty coverage (D146): kept from a booklet.  Only a computer from 2.5 knows it ("warranty" in its features).
        "warranty_items" to setOf("id", "updated_at", "deleted_at", "vehicle_id", "attachment_id", "key", "name", "months", "distance",
            "unit", "start_date", "start_mileage", "page", "quote", "sort"),
        "recalls" to setOf("id", "updated_at", "deleted_at", "vehicle_id", "campaign", "component", "summary", "consequence",
            "remedy", "report_date", "park_it", "status", "done_date", "entry_id", "notes"),
        // Service Schedule (issue #82): the computer reads documents; the phone sends the owner's review, links and answers.
        "schedule_docs" to setOf("id", "updated_at", "deleted_at", "vehicle_id", "in_use"),
        "schedule_items" to setOf("id", "updated_at", "deleted_at", "vehicle_id", "doc_id", "name", "rule", "duty", "applies",
            "confidence", "review", "type_key", "notes"),
        "schedule_settings" to setOf("id", "updated_at", "deleted_at", "vehicle_id", "conditions", "answers"),
        // Pulse (D142): what the phone's adapter read.  Connecting and clearing stay on the phone; the records go everywhere.
        "diag_codes" to setOf("id", "updated_at", "deleted_at", "vehicle_id", "code", "status", "description", "first_seen", "last_seen",
            "mileage", "freeze", "cleared_at", "cleared_by", "in_history"),
        "diag_events" to setOf("id", "updated_at", "deleted_at", "vehicle_id", "at", "kind", "codes", "mileage"),
        "obd_snapshots" to setOf("id", "updated_at", "deleted_at", "vehicle_id", "at", "readings"),
    )

    /** The updated_at of each record as it was sent, so an edit made while the sync runs isn't overwritten by the reply. */
    private val sentStamp = HashMap<String, String>()

    private fun <T> toPush(kind: String, ser: KSerializer<T>, item: T): JsonObject {
        if (item is Synced) sentStamp[item.id] = item.updated_at
        val full = json.encodeToJsonElement(ser, item).jsonObject
        val out = full.filterKeys { it in allowed.getValue(kind) }.toMutableMap()
        // A server from before itemized costs refuses the three extra fields (and with them the whole batch): leave them out;
        // they stay on this phone (see keepBreakdown).
        if (kind == "entries" && !store.serverHas("itemized_costs")) for (k in BREAKDOWN) out.remove(k)
        // A server from before "Keep as is" was saved refuses that field too (see keepBreakdown, which keeps this phone's value).
        if (kind == "entries" && !store.serverHas("kind_confirmed")) out.remove("kind_confirmed")
        // Job time and the basket item's job (D143): a computer from before 2.3 refuses them; they stay on this phone (keepBreakdown).
        // A newer one gets them as explicit nulls too, so clearing the time reaches it.
        if (kind == "entries") { if (store.serverHas("jobs")) out.putIfAbsent("minutes", kotlinx.serialization.json.JsonNull) else out.remove("minutes") }
        if (kind == "shopping") { if (store.serverHas("jobs")) out.putIfAbsent("job_id", kotlinx.serialization.json.JsonNull) else out.remove("job_id") }
        if (kind == "warranty_items") for (k in listOf("attachment_id", "months", "distance", "start_date", "start_mileage")) out.putIfAbsent(k, kotlinx.serialization.json.JsonNull)
        if (kind == "jobs") for (k in listOf("reminder_id", "recall_id", "started_at", "done_at", "entry_id")) out.putIfAbsent(k, kotlinx.serialization.json.JsonNull)
        // A server from before purchase information refuses those four fields too: leave them out (they stay on this phone, see keepPurchase).
        if (kind == "vehicles" && !store.serverHas("purchase_info")) for (k in PURCHASE) out.remove(k)
        // Clearing the price (back to "not entered") must reach the server: send the empty fields as explicit nulls.
        if (kind == "vehicles" && store.serverHas("purchase_info")) for (k in listOf("purchase_price_cents", "purchase_date", "purchase_mileage")) out.putIfAbsent(k, kotlinx.serialization.json.JsonNull)
        // A shopping line can be unlinked from its vehicle/reminder/part: send
        // those as explicit nulls (missing would mean "unchanged").
        if (kind == "shopping") for (k in listOf("vehicle_id", "reminder_id", "part_id")) out.putIfAbsent(k, kotlinx.serialization.json.JsonNull)
        if (kind == "recalls") for (k in listOf("done_date", "entry_id")) out.putIfAbsent(k, kotlinx.serialization.json.JsonNull)
        if (kind == "schedule_items") out.putIfAbsent("type_key", kotlinx.serialization.json.JsonNull)   // "Not linked" must reach the server
        return JsonObject(out)
    }

    private var heldBack = 0
    // Records the server refused this sync (D176): they stay queued and the reason is shown, instead of being dropped silently.
    private var refused = 0
    private var refusedWhy: String? = null

    companion object {
        /** Goes up each time a sync ends, well or badly, so an open Settings screen shows the new result. */
        val finished = kotlinx.coroutines.flow.MutableStateFlow(0)
        private val BREAKDOWN = listOf("parts_cost_cents", "labor_cost_cents", "other_cost_cents")
        private val PURCHASE = listOf("purchase_price_cents", "purchase_date", "purchase_mileage", "purchase_type")
    }

    /** An older server doesn't know the purchase information, so its copy of a vehicle has none: keep this phone's. */
    private fun keepPurchase(server: Vehicle, local: Vehicle?): Vehicle =
        if (local == null || store.serverHas("purchase_info")) server
        else server.copy(purchase_price_cents = local.purchase_price_cents, purchase_date = local.purchase_date,
            purchase_mileage = local.purchase_mileage, purchase_type = local.purchase_type)

    /** An older server doesn't know the cost breakdown, so its copy of an entry has none: keep this phone's. */
    private fun keepBreakdown(server: Entry, local: Entry?): Entry =
        if (local == null) server
        else server.copy(
            parts_cost_cents = if (store.serverHas("itemized_costs")) server.parts_cost_cents else local.parts_cost_cents,
            labor_cost_cents = if (store.serverHas("itemized_costs")) server.labor_cost_cents else local.labor_cost_cents,
            other_cost_cents = if (store.serverHas("itemized_costs")) server.other_cost_cents else local.other_cost_cents,
            kind_confirmed = if (store.serverHas("kind_confirmed")) server.kind_confirmed else local.kind_confirmed,
            minutes = if (store.serverHas("jobs")) server.minutes else local.minutes)

    /** Run a full sync.  Throws on network/auth errors (the worker retries). */
    fun run() {
        // Phone-only mode: nothing to sync, nothing leaves the phone.
        if (store.mode != "server" || store.serverUrl.isBlank()) return
        if (store.token == null) {
            // Never fail silently: say why nothing is syncing.
            store.lastSyncError = "This phone isn't signed in to your computer any more. Tap “Sign in again” in Settings."
            throw com.ratchetwrench.app.data.ApiException(401, store.lastSyncError!!)
        }
        try {
            api.ping()   // the computer isn't there (away from home): stop now, not after 15 seconds
            api.serverEntryKinds().takeIf { it.isNotEmpty() }?.let { store.serverEntryKinds = it.joinToString(",") }
            api.serverFeatures()?.let { store.serverFeatures = it.joinToString(",").ifEmpty { "none" } }
            // Once per phone: send everything, so records an older version never sent reach the server (D174).
            if (!store.fullSendDone) kotlinx.coroutines.runBlocking { db.markEverythingForUpload() }
            push()
            kotlinx.coroutines.runBlocking { db.removeLeftovers() }   // the deletions are settled now
            pushEntryParts()
            kotlinx.coroutines.runBlocking { pushRecalls() }
            kotlinx.coroutines.runBlocking { pushJobs() }
            kotlinx.coroutines.runBlocking { pushWarranty() }
            pushShopping()
            kotlinx.coroutines.runBlocking { pushSchedule() }
            kotlinx.coroutines.runBlocking { pushDiagnostics() }
            kotlinx.coroutines.runBlocking { pushQuickServices(); pushReportName(); pushShopRate() }
            uploadPhotos()
            pull()
        } catch (e: Exception) {
            // Remember WHY (in plain English) so the Garage and Settings can show it.
            store.lastSyncError = com.ratchetwrench.app.data.UrlPolicy.explainSync(e, store.serverUrl)
            finished.value++
            throw e
        }
        store.fullSendDone = true
        store.lastSyncOk = nowIso()
        store.lastSyncError = if (refused > 0)
            "Your computer or server didn't accept $refused record${if (refused == 1) "" else "s"}" +
                (refusedWhy?.let { ": $it" } ?: ".") + " They stay on this phone and are sent again next sync."
        else if (heldBack > 0)
            "$heldBack record${if (heldBack == 1) " is" else "s are"} waiting here: your computer or server is an older Ratchet Wrench that doesn't know " +
                "Inspections and Ownership expenses yet. Update it (Docker: docker compose pull, then docker compose up -d) and they'll sync."
        else null
        finished.value++
    }

    // ---------------------------------------------------------------- PUSH
    private fun push() = kotlinx.coroutines.runBlocking {
        val v = db.vehicles().dirty()
        // Nothing of a deleted vehicle is sent: the server deletes it all with the vehicle, or never had it (D188).
        val live = db.vehicles().all().map { it.id }.toSet()
        val s = db.specs().dirty().filter { it.vehicle_id in live }
        // A server that doesn't know a record class (Inspection, Ownership expense) would reject the record: keep it on
        // the phone, still queued, and tell the person to update the server (it goes up as soon as the server is updated).
        val usable = store.usableEntryKinds()
        val allEntries = db.entries().dirty().filter { it.vehicle_id in live }
        val e = allEntries.filter { it.kind in usable || it.kind !in com.ratchetwrench.app.domain.Kinds.ORDER }
        heldBack = allEntries.size - e.size
        val r = db.reminders().dirty().filter { it.vehicle_id in live }
        val o = db.odometer().dirty().filter { it.vehicle_id in live }
        val p = db.parts().dirty().filter { it.vehicle_id in live }
        // Attachments are only pushed (caption/delete) once their file is on the server.
        val a = db.attachments().dirty().filter { (it.has_file || it.deleted_at != null) && (it.vehicle_id == null || it.vehicle_id in live) }
        if (listOf(v, s, e, r, o, p, a).all { it.isEmpty() }) return@runBlocking
        val body = JsonObject(mapOf(
            "vehicles" to JsonArray(v.map { toPush("vehicles", Vehicle.serializer(), it) }),
            "specs" to JsonArray(s.map { toPush("specs", Spec.serializer(), it) }),
            "entries" to JsonArray(e.map { toPush("entries", Entry.serializer(), it) }),
            "reminders" to JsonArray(r.map { toPush("reminders", Reminder.serializer(), it) }),
            "odometer" to JsonArray(o.map { toPush("odometer", OdometerReading.serializer(), it) }),
            "parts" to JsonArray(p.map { toPush("parts", Part.serializer(), it) }),
            "attachments" to JsonArray(a.map { toPush("attachments", Attachment.serializer(), it) }),
        ))
        val results = json.parseToJsonElement(api.send("POST", "/api/sync", body)).jsonObject["results"]!!.jsonObject
        applyResults(results["vehicles"], Vehicle.serializer(), { db.vehicles().upsert(it) }, { db.vehicles().remove(it) }, { db.vehicles().get(it) }) { it.copy(dirty = false) }
        applyResults(results["specs"], Spec.serializer(), { db.specs().upsert(it) }, { db.specs().remove(it) }, { db.specs().get(it) }) { it.copy(dirty = false) }
        applyResults(results["entries"], Entry.serializer(), { db.entries().upsert(it) }, { db.entries().remove(it) }, { db.entries().get(it) }) { srv ->
            keepBreakdown(srv, e.firstOrNull { it.id == srv.id }).copy(dirty = false)
        }
        applyResults(results["reminders"], Reminder.serializer(), { db.reminders().upsert(it) }, { db.reminders().remove(it) }, { db.reminders().get(it) }) { it.copy(dirty = false) }
        applyResults(results["odometer"], OdometerReading.serializer(), { db.odometer().upsert(it) }, { db.odometer().remove(it) }, { db.odometer().get(it) }) { it.copy(dirty = false) }
        applyResults(results["parts"], Part.serializer(), { db.parts().upsert(it) }, { db.parts().remove(it) }, { db.parts().get(it) }) { it.copy(dirty = false) }
        applyResults(results["attachments"], Attachment.serializer(), { db.attachments().upsert(it) }, { db.attachments().remove(it) }, { db.attachments().get(it) }) { it.copy(dirty = false) }
    }

    /**
     * The shopping list goes in its own request: a computer still running an
     * older Ratchet Wrench doesn't know the shopping list and refuses it
     * (422).  Then the lines simply stay on the phone (still queued) and
     * everything else keeps syncing; they go up once the computer is updated.
     */
    private fun pushShopping() = kotlinx.coroutines.runBlocking {
        val items = db.shopping().dirty()
        if (items.isEmpty()) return@runBlocking
        val body = JsonObject(mapOf("shopping" to JsonArray(items.map { toPush("shopping", ShoppingItem.serializer(), it) })))
        val res = try { api.send("POST", "/api/sync", body) }
            catch (e: com.ratchetwrench.app.data.ApiException) { if (e.status == 422) return@runBlocking else throw e }
        val results = json.parseToJsonElement(res).jsonObject["results"]!!.jsonObject
        applyResults(results["shopping"], ShoppingItem.serializer(), { db.shopping().upsert(it) }, { db.shopping().remove(it) }, { db.shopping().get(it) }) { srv ->
            // An older computer doesn't keep the item's job: keep this phone's.
            (if (store.serverHas("jobs")) srv else srv.copy(job_id = items.firstOrNull { it.id == srv.id }?.job_id)).copy(dirty = false)
        }
    }

    /**
     * Service Board jobs (D143), after the entries, reminders and recalls they point to and before the basket items that point to them.
     * A computer from before 2.3 doesn't know jobs: they wait on the phone (still queued) and go once it is updated.
     */
    private suspend fun pushJobs() {
        if (!store.serverHas("jobs")) return
        val waiting = db.vehicles().dirty().map { it.id }.toSet()
        val items = db.jobs().dirty().filter { it.vehicle_id !in waiting }
        if (items.isEmpty()) return
        val res = sendOr422(JsonObject(mapOf("jobs" to JsonArray(items.map { toPush("jobs", Job.serializer(), it) })))) ?: return
        applyResults(res["jobs"], Job.serializer(), { db.jobs().upsert(it) }, { db.jobs().remove(it) }, { db.jobs().get(it) }) { it.copy(dirty = false) }
    }

    /** Warranty coverage (D146).  A computer from before 2.5 doesn't know it: it waits on the phone (still queued) until it is updated. */
    private suspend fun pushWarranty() {
        if (!store.serverHas("warranty")) return
        val waiting = db.vehicles().dirty().map { it.id }.toSet()
        val items = db.warranty().dirty().filter { it.vehicle_id !in waiting }
        if (items.isEmpty()) return
        val res = sendOr422(JsonObject(mapOf("warranty_items" to JsonArray(items.map { toPush("warranty_items", WarrantyItem.serializer(), it) })))) ?: return
        applyResults(res["warranty_items"], WarrantyItem.serializer(), { db.warranty().upsert(it) }, { db.warranty().remove(it) }, { db.warranty().get(it) }) { it.copy(dirty = false) }
    }

    /**
     * The parts installed in entries, in their own request (after the entries they belong to).  A server from before
     * this feature refuses them (422), or isn't known to have it: they stay on the phone, still queued, and go up once
     * the server is updated.  A part whose entry hasn't reached the server yet waits for it.
     */
    private fun pushEntryParts() = kotlinx.coroutines.runBlocking {
        if (!store.serverHas("entry_parts")) return@runBlocking
        val items = db.entryParts().dirty().filter { db.entries().get(it.entry_id)?.dirty != true }
        if (items.isEmpty()) return@runBlocking
        val body = JsonObject(mapOf("entry_parts" to JsonArray(items.map { toPush("entry_parts", EntryPart.serializer(), it) })))
        val res = try { api.send("POST", "/api/sync", body) }
            catch (e: com.ratchetwrench.app.data.ApiException) { if (e.status == 422) return@runBlocking else throw e }
        val results = json.parseToJsonElement(res).jsonObject["results"]!!.jsonObject
        applyResults(results["entry_parts"], EntryPart.serializer(), { db.entryParts().upsert(it) }, { db.entryParts().remove(it) }, { db.entryParts().get(it) }) { it.copy(dirty = false) }
    }

    /** The Quick Log row, when it was changed on this phone: sent to the account so the web app shows the same one. */
    private suspend fun pushQuickServices() {
        if (!store.quickDirty || !store.serverHas("quick_services")) return
        val sent = store.quickServices.joinToString(",")
        val body = JsonObject(mapOf("quick_services" to kotlinx.serialization.json.JsonPrimitive(sent)))
        // Changed again while this was on its way: keep it queued, or the next pull would put the older value back.
        try { api.send("PUT", "/api/auth/settings", body); if (store.quickServices.joinToString(",") == sent) store.quickDirty = false }
        catch (e: com.ratchetwrench.app.data.ApiException) { if (e.status == 422) store.quickDirty = false else throw e }
    }

    /** The report's "Prepared by" name, when it was changed on this phone. */
    private suspend fun pushReportName() {
        if (!store.reportNameDirty || !store.serverHas("report_name")) return
        val sent = store.reportName
        val body = JsonObject(mapOf("report_name" to kotlinx.serialization.json.JsonPrimitive(sent)))
        try { api.send("PUT", "/api/auth/settings", body); if (store.reportName == sent) store.reportNameDirty = false }
        catch (e: com.ratchetwrench.app.data.ApiException) { if (e.status == 422) store.reportNameDirty = false else throw e }
    }

    /** Recalls, also in their own request (an older computer refuses them: they wait on the phone). */
    /** The shop labor rate (D143), like the report name: only to a computer that knows it. */
    private suspend fun pushShopRate() {
        if (!store.shopRateDirty || !store.serverHas("jobs")) return
        val rate = store.shopRateCents
        val body = JsonObject(mapOf("shop_rate_cents" to (if (rate == null) kotlinx.serialization.json.JsonNull else kotlinx.serialization.json.JsonPrimitive(rate))))
        // Typed into while this was on its way (each keystroke saves): keep it queued, or the next pull would put the
        // half-typed value back, or a blank one when the box was cleared before typing the new rate.
        try { api.send("PUT", "/api/auth/settings", body); if (store.shopRateCents == rate) store.shopRateDirty = false }
        catch (e: com.ratchetwrench.app.data.ApiException) { if (e.status == 422) store.shopRateDirty = false else throw e }
    }

    private suspend fun pushRecalls() {
        val items = db.recalls().dirty()
        if (items.isEmpty()) return
        val body = JsonObject(mapOf("recalls" to JsonArray(items.map { toPush("recalls", VehicleRecall.serializer(), it) })))
        val res = try { api.send("POST", "/api/sync", body) }
            catch (e: com.ratchetwrench.app.data.ApiException) { if (e.status == 422) return else throw e }
        val results = json.parseToJsonElement(res).jsonObject["results"]!!.jsonObject
        applyResults(results["recalls"], VehicleRecall.serializer(), { db.recalls().upsert(it) }, { db.recalls().remove(it) }, { db.recalls().get(it) }) { it.copy(dirty = false) }
    }

    /** The Service Schedule, in its own request (an older computer refuses it: the changes wait on the phone). */
    private suspend fun pushSchedule() {
        val sd = db.schedule()
        val docs = sd.dirtyDocs(); val items = sd.dirtyItems(); val sets = sd.dirtySettings()
        if (docs.isEmpty() && items.isEmpty() && sets.isEmpty()) return
        val body = JsonObject(mapOf(
            "schedule_docs" to JsonArray(docs.map { toPush("schedule_docs", ScheduleDoc.serializer(), it) }),
            "schedule_items" to JsonArray(items.map { toPush("schedule_items", ScheduleItem.serializer(), it) }),
            "schedule_settings" to JsonArray(sets.map { toPush("schedule_settings", ScheduleSetting.serializer(), it) })))
        val res = try { api.send("POST", "/api/sync", body) }
            catch (e: com.ratchetwrench.app.data.ApiException) { if (e.status == 422) return else throw e }
        val results = json.parseToJsonElement(res).jsonObject["results"]!!.jsonObject
        applyResults(results["schedule_docs"], ScheduleDoc.serializer(), { sd.upsertDoc(it) }, { sd.removeDoc(it) }, { sd.doc(it) }) { it.copy(dirty = false) }
        applyResults(results["schedule_items"], ScheduleItem.serializer(), { sd.upsertItem(it) }, { sd.removeItem(it) }, { sd.item(it) }) { it.copy(dirty = false) }
        applyResults(results["schedule_settings"], ScheduleSetting.serializer(), { sd.upsertSetting(it) }, { sd.removeSetting(it) }, { sd.setting(it) }) { it.copy(dirty = false) }
    }

    /**
     * Pulse records (trouble codes, "Codes cleared", saved readings) in their own requests.  A computer older than 2.2.0 doesn't know
     * them: they wait on the phone (still dirty) and go once it is updated.  The vehicle must reach the computer first.
     */
    private suspend fun pushDiagnostics() {
        if (!store.serverHas("diagnostics")) return
        val d = db.diag()
        val waiting = db.vehicles().dirty().map { it.id }.toSet()
        fun ready(vid: String) = vid !in waiting
        val codes = d.dirtyCodes().filter { ready(it.vehicle_id) }
        val events = d.dirtyEvents().filter { ready(it.vehicle_id) }
        val codeChunks = codes.chunked(500); val eventChunks = events.chunked(500)
        for (i in 0 until maxOf(codeChunks.size, eventChunks.size)) {
            val cs = codeChunks.getOrElse(i) { emptyList() }; val es = eventChunks.getOrElse(i) { emptyList() }
            val res = sendOr422(JsonObject(mapOf(
                "diag_codes" to JsonArray(cs.map { toPush("diag_codes", DiagCode.serializer(), it) }),
                "diag_events" to JsonArray(es.map { toPush("diag_events", DiagEvent.serializer(), it) })))) ?: return
            applyResults(res["diag_codes"], DiagCode.serializer(), { d.putCode(it) }, { d.removeCode(it) }, { d.code(it) }) { it.copy(dirty = false) }
            applyResults(res["diag_events"], DiagEvent.serializer(), { d.putEvent(it) }, { d.removeEvent(it) }, { d.event(it) }) { it.copy(dirty = false) }
        }
        // Readings: up to 2,000 a request, oldest first, until all are sent (a long trip offline can leave thousands).
        repeat(20) {
            val snaps = d.dirtySnapshots(2000).filter { ready(it.vehicle_id) }
            if (snaps.isEmpty()) return
            val res = sendOr422(JsonObject(mapOf("obd_snapshots" to JsonArray(snaps.map { toPush("obd_snapshots", ObdSnapshot.serializer(), it) })))) ?: return
            applyResults(res["obd_snapshots"], ObdSnapshot.serializer(), { d.putSnapshot(it) }, { d.removeSnapshot(it) }, { d.snapshot(it) }) { it.copy(dirty = false) }
            if (snaps.size < 2000) return
        }
    }

    /** POST /api/sync; null when the computer refuses the batch (an older one): the records stay queued. */
    private fun sendOr422(body: JsonObject): kotlinx.serialization.json.JsonObject? {
        val res = try { api.send("POST", "/api/sync", body) }
            catch (e: com.ratchetwrench.app.data.ApiException) { if (e.status == 422) return null else throw e }
        return json.parseToJsonElement(res).jsonObject["results"]!!.jsonObject
    }

    /**
     * Store the server's answer for each pushed record:
     *  applied / kept_server_copy -> save the server's copy, clear "dirty"
     *  rejected                   -> clear "dirty" so it isn't retried forever
     * If the server merged our record into an existing one (e.g. a spec for
     * the same field), its ID differs: drop our copy and keep the server's.
     */
    private suspend fun <T : Synced> applyResults(
        results: JsonElement?, ser: KSerializer<T>, upsert: suspend (T) -> Unit, remove: suspend (String) -> Unit,
        get: suspend (String) -> T?, clean: (T) -> T,
    ) {
        for (el in results?.jsonArray ?: return) {
            val obj = el.jsonObject
            val id = obj["id"]?.jsonPrimitive?.content ?: continue
            val status = obj["status"]?.jsonPrimitive?.content
            val rec = obj["record"]
            if (status == "rejected") {
                // Keep it queued (still dirty) and say why; it is sent again next sync.
                refused++
                refusedWhy = refusedWhy ?: obj["error"]?.let { e -> (e as? kotlinx.serialization.json.JsonPrimitive)?.content }
                continue
            }
            if (rec != null && rec !is kotlinx.serialization.json.JsonNull) {
                val server = json.decodeFromJsonElement(ser, rec)
                if (server.id != id) remove(id)
                val local = get(server.id)
                // Changed on the phone after it was sent (e.g. Update mileage while this sync ran): keep that edit; it goes next sync.
                if (local != null && local.dirty && sentStamp[server.id]?.let { it != local.updated_at } == true) continue
                // Keep the phone-only photo path when the server copy comes back.
                upsert(clean(mergeLocal(server, local)))
            } else {
                val local = get(id)
                if (local != null && local.dirty && sentStamp[id]?.let { it != local.updated_at } == true) continue
                local?.let { upsert(clean(it)) }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> mergeLocal(server: T, local: T?): T =
        if (server is Attachment && local is Attachment) server.copy(localPath = local.localPath) as T else server

    // ---------------------------------------------------------------- UPLOAD
    private fun uploadPhotos() = kotlinx.coroutines.runBlocking {
        for (a in db.attachments().pendingUploads()) {
            val file = a.localPath?.let { File(it) }
            if (file == null || !file.exists()) {
                if (a.category == "vehicle_photo") store.tracePhoto("upload: file missing, photo ${a.id.take(8)} dropped (${a.localPath})")
                db.attachments().remove(a.id); continue
            }
            // The vehicle and entry must exist on the server first (pushed above).
            if (a.entry_id != null && db.entries().get(a.entry_id)?.dirty == true) continue
            if (a.vehicle_id != null && db.vehicles().get(a.vehicle_id)?.dirty == true) continue
            val fields = buildMap {
                put("id", a.id)
                put("vehicle_id", a.vehicle_id ?: return@runBlocking)
                put("category", a.category)
                put("caption", a.caption.take(255))
                a.entry_id?.let { put("entry_id", it) }
            }
            // One photo the server refuses must not stop the whole sync:
            // skip it (it stays queued and is retried next time).
            val res = try { api.upload("/api/attachments", file, a.content_type, fields) }
                catch (e: com.ratchetwrench.app.data.ApiException) {
                    if (a.category == "vehicle_photo") store.tracePhoto("upload: server said ${e.status} for photo ${a.id.take(8)}")
                    // 404: the server doesn't have this photo's vehicle or record (it was never sent up).  Queue them, so the
                    // next sync sends them first and the photo goes up after them (D169).  If the server deleted them, the
                    // newest edit wins there and the phone gets the deletion back.
                    if (e.status == 404) requeueParents(a)
                    if (e.status in 400..499) continue else throw e }
            val server = json.decodeFromString(Attachment.serializer(), res)
            db.attachments().upsert(server.copy(localPath = a.localPath, dirty = false))
            if (a.category == "vehicle_photo") store.tracePhoto("upload: photo ${a.id.take(8)} uploaded, server category ${server.category}")
        }
    }

    /** Mark a photo's vehicle and record as changed here, so the next push sends them to the server. */
    private suspend fun requeueParents(a: Attachment) {
        a.vehicle_id?.let { id -> db.vehicles().get(id)?.takeIf { !it.dirty }?.let { db.vehicles().upsert(it.copy(dirty = true)) } }
        a.entry_id?.let { id -> db.entries().get(id)?.takeIf { !it.dirty }?.let { db.entries().upsert(it.copy(dirty = true)) } }
    }

    // ---------------------------------------------------------------- PULL
    private fun pull() = kotlinx.coroutines.runBlocking {
        val since = store.lastSince
        val path = if (since == null) "/api/sync" else "/api/sync?since=" + java.net.URLEncoder.encode(since, "UTF-8")
        val data = json.decodeFromString(SyncPull.serializer(), api.get(path))
        suspend fun <T : Synced> merge(items: List<T>, get: suspend (String) -> T?, upsert: suspend (T) -> Unit) {
            for (item in items) {
                val local = get(item.id)
                // Don't overwrite an unsent local edit that is newer.
                if (local != null && local.dirty && newer(local.updated_at, item.updated_at)) continue
                upsert(item)
            }
        }
        merge(data.vehicles, { db.vehicles().get(it) }) { db.vehicles().upsert(keepPurchase(it, db.vehicles().get(it.id))) }
        merge(data.specs, { db.specs().get(it) }) { db.specs().upsert(it) }
        merge(data.entries, { db.entries().get(it) }) { db.entries().upsert(keepBreakdown(it, db.entries().get(it.id))) }
        merge(data.entry_parts, { db.entryParts().get(it) }) { db.entryParts().upsert(it) }
        merge(data.reminders, { db.reminders().get(it) }) { db.reminders().upsert(it) }
        merge(data.odometer, { db.odometer().get(it) }) { db.odometer().upsert(it) }
        merge(data.parts, { db.parts().get(it) }) { db.parts().upsert(it) }
        merge(data.attachments, { db.attachments().get(it) }) { server ->
            val local = db.attachments().get(server.id)
            db.attachments().upsert(server.copy(localPath = local?.localPath))
        }
        merge(data.shopping, { db.shopping().get(it) }) { srv ->
            db.shopping().upsert(if (store.serverHas("jobs")) srv else srv.copy(job_id = db.shopping().get(srv.id)?.job_id))
        }
        merge(data.jobs, { db.jobs().get(it) }) { db.jobs().upsert(it) }
        merge(data.warranty_items, { db.warranty().get(it) }) { db.warranty().upsert(it) }
        merge(data.recalls, { db.recalls().get(it) }) { db.recalls().upsert(it) }
        merge(data.schedule_docs, { db.schedule().doc(it) }) { db.schedule().upsertDoc(it) }
        merge(data.schedule_items, { db.schedule().item(it) }) { db.schedule().upsertItem(it) }
        merge(data.schedule_settings, { db.schedule().setting(it) }) { db.schedule().upsertSetting(it) }
        merge(data.diag_codes, { db.diag().code(it) }) { db.diag().putCode(it.copy(dirty = false)) }
        merge(data.diag_events, { db.diag().event(it) }) { db.diag().putEvent(it.copy(dirty = false)) }
        merge(data.obd_snapshots, { db.diag().snapshot(it) }) { db.diag().putSnapshot(it.copy(dirty = false)) }
        data.settings?.let { s ->
            store.theme = s.theme
            store.distanceUnit = s.distance_unit
            store.currency = s.currency
            if (!store.quickDirty && store.serverHas("quick_services")) store.quickServices = s.quick_services.split(',').filter { it.isNotBlank() }
            if (!store.reportNameDirty && store.serverHas("report_name")) store.reportName = s.report_name
            if (!store.shopRateDirty && store.serverHas("jobs")) store.shopRateCents = s.shop_rate_cents
        }
        store.lastSince = data.next_since
    }

    private fun newer(a: String, b: String): Boolean = try { Instant.parse(a).isAfter(Instant.parse(b)) } catch (e: Exception) { false }
}
