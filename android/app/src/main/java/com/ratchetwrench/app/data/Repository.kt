// Repository.kt — every change you make goes through here.
//
// Offline-first: a change is written to the phone's database straight away
// (marked dirty = "not yet on the server") and a background sync is
// requested.  The screens update instantly, with or without a connection.
//
// It also mirrors two server rules so the phone is correct while offline:
//   * logging maintenance moves matching reminders forward
//   * a higher mileage on an entry/odometer reading updates the vehicle
package com.ratchetwrench.app.data

import android.content.Context
import com.ratchetwrench.app.sync.SyncWorker
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray

class Repository(private val context: Context) {
    val db = AppDatabase.get(context)
    val store = SecureStore(context)

    private fun requestSync() = SyncWorker.runSoon(context)

    suspend fun saveVehicle(v: Vehicle) {
        db.vehicles().upsert(v.copy(updated_at = nowIso(), dirty = true))
        addDueReminders(v.id)
        requestSync()
    }

    suspend fun deleteVehicle(id: String) {
        val v = db.vehicles().get(id) ?: return
        val now = nowIso()
        // The server cascades the delete to everything that belongs to it.
        db.vehicles().upsert(v.copy(deleted_at = now, updated_at = now, dirty = true))
        for (r in db.recalls().observeFor(id).first()) db.recalls().upsert(r.copy(deleted_at = now, updated_at = now, dirty = true))
        // Its Service Schedule goes on the server with it; hidden here at once.
        for (d in db.schedule().docsFor(id)) db.schedule().upsertDoc(d.copy(deleted_at = now))
        for (i in db.schedule().itemsFor(id)) db.schedule().upsertItem(i.copy(deleted_at = now))
        // Its Service Board jobs go too (the server does the same).
        for (j in db.jobs().all().filter { it.vehicle_id == id }) db.jobs().upsert(j.copy(deleted_at = now, updated_at = now, dirty = true))
        // Its shopping-list lines go too (the server does the same).
        for (i in db.shopping().all().filter { it.vehicle_id == id }) {
            db.shopping().upsert(i.copy(deleted_at = now, updated_at = now, dirty = true))
        }
        requestSync()
    }

    /** Save a spec value, reusing the existing row for that field. */
    suspend fun saveSpec(vehicleId: String, key: String, value: String, source: String) {
        val existing = db.specs().find(vehicleId, key)
        // The VIN beats the owner's manual (same rule as the server): a value
        // from the VIN is never replaced by one from the manual.
        if (source == "manual" && existing != null && existing.deleted_at == null && existing.value.isNotBlank() && fromVin(existing.source)) return
        val spec = existing?.copy(value = value, source = source) ?: Spec(vehicle_id = vehicleId, key = key, value = value, source = source)
        db.specs().upsert(spec.copy(updated_at = nowIso(), dirty = true))
        applySpecPart(vehicleId, key, value)
        requestSync()
    }

    companion object {
        /** Sources that mean "decoded from the VIN" (NHTSA, or a VIN spec service). */
        fun fromVin(source: String?) = source == "vin" || source == "provider"

        /** Part number for a spec value — same rule as the server (spec_parts.part_number); null = nothing to buy (e.g. LED). */
        fun partNumber(m: com.ratchetwrench.app.domain.SpecPart, value: String): String? {
            val v = value.trim()
            if (m.skip.isNotEmpty() && Regex(m.skip, RegexOption.IGNORE_CASE).containsMatchIn(v)) return null
            if (m.as_is.isNotEmpty() && Regex(m.as_is, RegexOption.IGNORE_CASE).containsMatchIn(v)) return v.take(64)
            return m.format.replace("{v}", v).take(64)
        }
    }

    /** The fixed ID of the part made from a spec — the same one the server uses (spec_parts.py). */
    fun specPartId(vehicleId: String, key: String): String =
        java.util.UUID.nameUUIDFromBytes("ratchet-wrench:spec-part:$vehicleId:$key".toByteArray(Charsets.UTF_8)).toString()

    /**
     * Specs that are also parts (oil type, oil filter number, tire sizes…):
     * filling one in adds/updates the part on the Parts tab; clearing it
     * removes the part.  Same rules as the server, same part ID, so syncing
     * never makes a duplicate.  A part you deleted stays deleted unless the
     * spec changes.
     */
    private suspend fun applySpecPart(vehicleId: String, key: String, value: String?) {
        val m = com.ratchetwrench.app.domain.Catalog.get(context).spec_parts.firstOrNull { it.spec == key } ?: return
        val id = specPartId(vehicleId, key)
        val part = db.parts().get(id)
        val v = value?.trim().orEmpty()
        val now = nowIso()
        if (v.isEmpty()) {
            if (part != null && part.deleted_at == null) db.parts().upsert(part.copy(deleted_at = now, updated_at = now, dirty = true))
            return
        }
        val number = partNumber(m, v)
        if (number == null) {
            // e.g. an "LED" headlight: nothing to buy, so no part (remove an old one).
            if (part != null && part.deleted_at == null) db.parts().upsert(part.copy(deleted_at = now, updated_at = now, dirty = true))
            return
        }
        when {
            // Already saved by hand (same kind of part, same number)? Don't add it twice.
            part == null && db.parts().forVehicle(vehicleId).any { it.type_key == m.type_key && it.part_number == number } -> Unit
            part == null -> db.parts().upsert(Part(id = id, vehicle_id = vehicleId, type_key = m.type_key, name = m.name,
                part_number = number, notes = "Added from Specs", updated_at = now, dirty = true))
            part.part_number != number -> db.parts().upsert(part.copy(part_number = number, deleted_at = null, updated_at = now, dirty = true))
        }
    }

    /** Once: parts for specs saved before "specs are also parts" existed (never re-adds a deleted one). */
    suspend fun backfillSpecParts() {
        val keys = com.ratchetwrench.app.domain.Catalog.get(context).spec_parts.map { it.spec }.toSet()
        var added = false
        for (s in db.specs().allLive().filter { it.key in keys && it.value.isNotBlank() }) {
            if (db.parts().get(specPartId(s.vehicle_id, s.key)) == null) { applySpecPart(s.vehicle_id, s.key, s.value); added = true }
        }
        if (added) requestSync()
    }

    suspend fun deleteSpec(id: String) {
        val s = db.specs().get(id) ?: return
        db.specs().upsert(s.copy(deleted_at = nowIso(), updated_at = nowIso(), dirty = true))
        applySpecPart(s.vehicle_id, s.key, null)
        requestSync()
    }

    /**
     * Save an entry.  `parts` (issue #18, phase 6) is the COMPLETE list of parts installed in it as the form shows it: parts
     * missing from the list are deleted, the rest are added or updated.  null = leave the entry's parts alone.
     */
    suspend fun saveEntry(e: Entry, isNew: Boolean, parts: List<EntryPart>? = null) {
        db.entries().upsert(e.copy(updated_at = nowIso(), dirty = true))
        if (parts != null) {
            val now = nowIso()
            val keep = parts.map { it.id }.toSet()
            for (old in db.entryParts().forEntry(e.id)) if (old.id !in keep) db.entryParts().upsert(old.copy(deleted_at = now, updated_at = now, dirty = true))
            for (p in parts) db.entryParts().upsert(p.copy(vehicle_id = e.vehicle_id, entry_id = e.id, updated_at = now, deleted_at = null, dirty = true))
        }
        bumpMileage(e.vehicle_id, e.mileage)
        // Any new record of this type (maintenance OR repair, e.g. a brake job
        // logged as a repair) moves matching reminders' "last done" forward.
        if (isNew) markRemindersDone(e)
        addDueReminders(e.vehicle_id)
        requestSync()
    }

    suspend fun deleteEntry(id: String) {
        val e = db.entries().get(id) ?: return
        val now = nowIso()
        db.entries().upsert(e.copy(deleted_at = now, updated_at = now, dirty = true))
        for (p in db.entryParts().forEntry(id)) db.entryParts().upsert(p.copy(deleted_at = now, updated_at = now, dirty = true))
        requestSync()
    }

    /** Keep a photo (already copied into app storage) for upload later. */
    suspend fun addPhoto(vehicleId: String, entryId: String?, category: String, localPath: String, mime: String, caption: String, fileName: String = caption): String {
        val a = Attachment(vehicle_id = vehicleId, entry_id = entryId, category = category, content_type = mime,
            original_name = fileName, caption = caption, localPath = localPath, has_file = false)
        db.attachments().upsert(a)
        requestSync()
        return a.id
    }

    suspend fun deleteAttachment(id: String) {
        val a = db.attachments().get(id) ?: return
        if (!a.has_file && a.localPath != null) {
            // Never reached the server: just forget it.
            java.io.File(a.localPath).delete()
            db.attachments().remove(id)
        } else {
            db.attachments().upsert(a.copy(deleted_at = nowIso(), updated_at = nowIso(), dirty = true))
        }
        requestSync()
    }

    /**
     * Delete a saved owner's-manual PDF — the file only, never the specs read from it (those are separate records).
     * If the manual came from a link, the record stays as that link so it can be read again; otherwise the record goes too.
     * Connected to a computer: its copy is deleted as well.  Returns a message if the computer couldn't be reached
     * (this phone's copy is gone either way).
     */
    suspend fun deleteManualPdf(id: String): String? {
        val a = db.attachments().get(id) ?: return null
        if (a.category != "manual") return null
        a.localPath?.let { java.io.File(it).delete() }
        val link = com.ratchetwrench.app.domain.ManualFiles.link(a.caption)
        if (a.has_file && store.mode == "server") {
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Api(store).delete("/api/attachments/$id/file") }
            } catch (e: ApiException) {
                if (e.status != 409) {   // 409: the computer already has no file — nothing left to do there
                    db.attachments().upsert(a.copy(localPath = null))
                    return "Deleted from this phone. Your computer couldn't delete its copy (${e.message}) — try again later."
                }
            } catch (e: Exception) {
                db.attachments().upsert(a.copy(localPath = null))
                return "Deleted from this phone. Your computer couldn't be reached, so its copy is still there — delete it again when connected."
            }
        }
        if (link != null) {
            // The computer did the same (kept the record as a link), so this isn't sent again.
            db.attachments().upsert(a.copy(localPath = null, has_file = false, size_bytes = 0, page_count = null))
        } else if (a.has_file) {
            deleteAttachment(id)
        } else {
            db.attachments().remove(id)   // never reached a computer
        }
        return null
    }

    /**
     * "Mark as Done" from a reminder: sets when (and at what mileage) it was
     * last done — both, so a "whichever comes first" reminder can't stay
     * overdue on the mileage side — and, if asked, adds the matching record to
     * the vehicle's history.  The vehicle's mileage goes up if this is higher.
     */
    suspend fun markReminderDone(r: Reminder, date: String, mileage: Int?, addToHistory: Boolean, note: String = "") {
        if (addToHistory) {
            saveEntry(Entry(vehicle_id = r.vehicle_id, date = date, type_key = r.type_key, kind = "maintenance",
                mileage = mileage, description = note.ifBlank { r.title }), isNew = true)
        } else {
            bumpMileage(r.vehicle_id, mileage)
        }
        // Exactly what was entered (even an earlier date, to correct a mistake).
        val fresh = db.reminders().get(r.id) ?: r
        saveReminder(fresh.copy(last_done_date = date, last_done_mileage = mileage ?: fresh.last_done_mileage))
    }

    suspend fun saveReminder(r: Reminder) { db.reminders().upsert(r.copy(updated_at = nowIso(), dirty = true)); requestSync() }
    suspend fun deleteReminder(id: String) {
        val r = db.reminders().get(id) ?: return
        db.reminders().upsert(r.copy(deleted_at = nowIso(), updated_at = nowIso(), dirty = true)); requestSync()
    }

    suspend fun savePart(p: Part) { db.parts().upsert(p.copy(updated_at = nowIso(), dirty = true)); requestSync() }
    suspend fun deletePart(id: String) {
        val p = db.parts().get(id) ?: return
        db.parts().upsert(p.copy(deleted_at = nowIso(), updated_at = nowIso(), dirty = true)); requestSync()
    }

    /** "Keep as Is" on a suggested category: saved with each record and synced (issue #67). */
    suspend fun confirmKinds(ids: List<String>) {
        var any = false
        for (id in ids) {
            val e = db.entries().get(id) ?: continue
            if (e.kind_confirmed) continue
            db.entries().upsert(e.copy(kind_confirmed = true, updated_at = nowIso(), dirty = true)); any = true
        }
        if (any) requestSync()
    }

    // ------------------------------------------------------------ recalls
    /** Fixed id of a vehicle's recall row — the same one the server uses. */
    fun recallId(vehicleId: String, campaign: String): String =
        java.util.UUID.nameUUIDFromBytes("ratchet-wrench:recall:$vehicleId:$campaign".toByteArray(Charsets.UTF_8)).toString()

    /** Look up NHTSA recalls for the vehicle and add any not listed yet.
     *  Never changes existing rows (or what the owner marked).  Returns how many were added. */
    suspend fun refreshRecalls(v: Vehicle): Int {
        val year = v.year ?: throw java.io.IOException("Add the vehicle's year, make and model to look up recalls.")
        val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Nhtsa.recalls(v.make, v.model, year) }
        var added = 0
        for (r in found) {
            val id = recallId(v.id, r.campaign)
            if (db.recalls().get(id) != null) continue
            db.recalls().upsert(VehicleRecall(id = id, vehicle_id = v.id, campaign = r.campaign, component = r.component, summary = r.summary,
                consequence = r.consequence, remedy = r.remedy, report_date = r.reportDate, park_it = r.parkIt,
                updated_at = LOOKUP_TIME, dirty = true))
            added++
        }
        if (added > 0) requestSync()
        return added
    }

    suspend fun setRecallStatus(id: String, status: String) {
        val r = db.recalls().get(id) ?: return
        db.recalls().upsert(r.copy(status = status, done_date = if (status == "open") null else r.done_date,
            entry_id = if (status == "open") null else r.entry_id, updated_at = nowIso(), dirty = true))
        requestSync()
    }

    /** Add the recall repair to the history and mark the recall done. */
    suspend fun markRecallDone(r: VehicleRecall, date: String, mileage: Int?, shop: String) {
        val e = Entry(vehicle_id = r.vehicle_id, type_key = "recall", kind = "repair", date = date, mileage = mileage,
            description = "Recall ${r.campaign}: ${r.component}".take(500), performed_by = "shop", shop_name = shop.trim().take(128),
            notes = if (r.remedy.isNotBlank()) "Fix: ${r.remedy}".take(5000) else "")
        saveEntry(e, isNew = true)
        val fresh = db.recalls().get(r.id) ?: r
        db.recalls().upsert(fresh.copy(status = "done", done_date = date, entry_id = e.id, updated_at = nowIso(), dirty = true))
        requestSync()
    }

    // ------------------------------------------------------------ Service Schedule (issue #82)
    /** The vehicle's answers row: the same fixed id as on the server. */
    fun scheduleSettingsId(vehicleId: String): String =
        java.util.UUID.nameUUIDFromBytes("ratchet-wrench:schedule-settings:$vehicleId".toByteArray(Charsets.UTF_8)).toString()

    suspend fun saveScheduleItem(i: ScheduleItem) {
        db.schedule().upsertItem(i.copy(name = i.name.trim().take(255), updated_at = nowIso(), dirty = true))
        addDueReminders(i.vehicle_id)
        requestSync()
    }

    /**
     * Save the reviewed schedule (issue #118): the ticked lines are accepted, the rest don't apply.  A schedule that has the
     * maker's table takes over from an older one (what you logged stays; the older one stays in Source).
     */
    suspend fun saveScheduleReview(doc: ScheduleDoc, accepted: Map<String, Boolean>) {
        val now = nowIso()
        for (i in db.schedule().itemsOf(doc.id)) {
            val keep = accepted[i.id] ?: continue
            db.schedule().upsertItem(i.copy(review = if (keep) "accepted" else "not_applicable", updated_at = now, dirty = true))
        }
        if (doc.state == "included" || doc.state == "partial") {
            for (old in db.schedule().docsFor(doc.vehicle_id)) {
                if (old.id != doc.id && old.in_use && (old.state == "included" || old.state == "partial"))
                    db.schedule().upsertDoc(old.copy(in_use = false, updated_at = now, dirty = true))
            }
        }
        addDueReminders(doc.vehicle_id)
        requestSync()
    }

    /**
     * The services due at the next milestone go to Reminders by themselves from 3,000 mi (5,000 km) before it (issue #118) —
     * the same reminders, with the same ids, as the computer adds, so the two never double up.  They show on the Service
     * Board under Coming up like any reminder.  A reminder the owner deleted, or already has for that service, is left alone.
     */
    suspend fun addDueReminders(vehicleId: String): Int {
        val v = db.vehicles().get(vehicleId) ?: return 0
        if (v.deleted_at != null || v.current_mileage == null) return 0
        val inUse = db.schedule().docsFor(vehicleId).filter { it.in_use }.map { it.id }.toSet()
        if (inUse.isEmpty()) return 0
        val lines = db.schedule().itemsFor(vehicleId).filter { it.doc_id in inUse }.sortedBy { it.sort }.map {
            com.ratchetwrench.app.domain.SchedLine(it.id, it.name, it.rule, it.type_key, it.review, it.duty, it.applies, it.sort, it.deleted_at != null)
        }
        val settings = db.schedule().setting(scheduleSettingsId(vehicleId))?.takeIf { it.deleted_at == null }
        val shown = com.ratchetwrench.app.domain.Schedule.shown(lines, settings?.conditions, settings?.answers)
        val ever = db.reminders().everFor(vehicleId)
        val due = com.ratchetwrench.app.domain.ScheduleGrid.dueReminders(shown, v.mileage_unit, v.current_mileage.toLong(), ever.map { it.id }.toSet(),
            ever.filter { it.deleted_at == null && it.type_key.isNotEmpty() && it.type_key != "custom" }.map { it.type_key }.toSet())
        val now = nowIso()
        for (d in due) {
            db.reminders().upsert(Reminder(id = d.id, vehicle_id = vehicleId, type_key = d.typeKey, title = d.title, interval_miles = d.interval.toInt(),
                interval_months = d.months, last_done_mileage = d.lastDone.toInt(), enabled = true, notes = d.notes,
                created_at = now, updated_at = now, dirty = true))
        }
        if (due.isNotEmpty()) requestSync()
        return due.size
    }

    // ------------------------------------------------------------ warranty (issue #117)
    /**
     * Keep the coverages the owner ticked.  A newer booklet updates the coverage it shares with the old one (same kind);
     * the rest stay.  Every coverage counts from the same in-service date and mileage.
     */
    suspend fun saveWarranty(vehicleId: String, attachmentId: String?, found: List<com.ratchetwrench.app.domain.FoundCoverage>,
                             startDate: String?, startMileage: Int) {
        val now = nowIso()
        val have = db.warranty().forVehicle(vehicleId)
        for ((n, c) in found.withIndex()) {
            val old = have.firstOrNull { it.key == c.key }
            db.warranty().upsert(WarrantyItem(id = old?.id ?: newId(), vehicle_id = vehicleId, attachment_id = attachmentId, key = c.key,
                name = c.name.take(128), months = c.months, distance = c.distance?.toInt(), unit = if (c.distance == null) "" else c.unit,
                start_date = startDate, start_mileage = startMileage, page = c.page.take(32), quote = c.quote.take(2000), sort = n,
                created_at = old?.created_at ?: now, updated_at = now, dirty = true))
        }
        requestSync()
    }

    /** Change the in-service date and mileage every coverage counts from. */
    suspend fun setWarrantyStart(vehicleId: String, startDate: String?, startMileage: Int) {
        val now = nowIso()
        for (w in db.warranty().forVehicle(vehicleId)) db.warranty().upsert(w.copy(start_date = startDate, start_mileage = startMileage, updated_at = now, dirty = true))
        requestSync()
    }

    // ------------------------------------------------------------ Carfax, read and saved on the phone (D150)
    /** A proposed record on the review screen: [duplicate] = already in this vehicle's History. */
    data class CarfaxProposal(val entry: com.ratchetwrench.app.domain.CarfaxEntry, val duplicate: Boolean)

    /**
     * The Carfax reader's proposals for this vehicle, as the computer's /carfax/parse makes them: mileage in km for a
     * vehicle kept in km; a record already in the History is marked, and one you entered yourself is not ticked.
     */
    suspend fun carfaxProposals(vehicleId: String, found: List<com.ratchetwrench.app.domain.CarfaxEntry>): List<CarfaxProposal> {
        val v = db.vehicles().get(vehicleId)
        val live = db.entries().observeFor(vehicleId).first()
        fun key(date: String, type: String, custom: String) = Triple(date, type, custom.lowercase())
        val have = live.filter { it.source != "carfax" }.map { key(it.date, it.type_key, it.custom_type) }.toSet()
        val haveCarfax = live.filter { it.source == "carfax" }.map { key(it.date, it.type_key, it.custom_type) }.toSet()
        return found.map { f ->
            val e = if (v?.mileage_unit == "km" && f.mileage != null) f.copy(mileage = Math.rint(f.mileage * 1.609344).toInt()) else f
            val k = key(e.date, e.typeKey, e.customType)
            CarfaxProposal(if (k in have) e.copy(suggested = false) else e, k in have || k in haveCarfax)
        }
    }

    /** Keep the Carfax PDF with the vehicle's documents (it uploads to the computer at the next sync). */
    suspend fun keepCarfax(vehicleId: String, file: java.io.File, pages: Int?): String = withContext(Dispatchers.IO) {
        val dir = java.io.File(context.filesDir, "carfax").apply { mkdirs() }
        val dest = java.io.File(dir, "carfax-${System.currentTimeMillis()}.pdf").also { file.copyTo(it, overwrite = true) }
        val a = Attachment(vehicle_id = vehicleId, category = "carfax", content_type = "application/pdf", original_name = "Carfax report.pdf",
            caption = "Carfax report", localPath = dest.path, has_file = false, size_bytes = dest.length().coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            page_count = pages)
        db.attachments().upsert(a)
        requestSync()
        a.id
    }

    data class CarfaxSaved(val created: Int, val skipped: Int, val readings: Int, val remindersCreated: List<String>, val remindersUpdated: List<String>)

    /**
     * Save the records the owner ticked, on the phone (the same steps as the computer's /carfax/apply): a record
     * already in the History is skipped; then, if asked, one odometer reading per day (the highest that day) and the
     * reminders brought up to date (the newest record of each routine service; a typical interval for a new one).
     */
    suspend fun applyCarfax(vehicleId: String, picked: List<com.ratchetwrench.app.domain.CarfaxEntry>, updateOdometer: Boolean,
                            updateReminders: Boolean): CarfaxSaved {
        val v = db.vehicles().get(vehicleId)
        val have = db.entries().observeFor(vehicleId).first()
            .map { listOf(it.date, it.type_key, it.custom_type.lowercase(), it.description.lowercase()) }.toMutableSet()
        var created = 0; var skipped = 0
        // Oldest first, so "last done" ends on the newest record.
        for (p in picked.sortedBy { it.date }) {
            val key = listOf(p.date, p.typeKey, p.customType.lowercase(), p.description.lowercase())
            if (key in have) { skipped++; continue }
            val e = Entry(vehicle_id = vehicleId, kind = p.kind, type_key = p.typeKey, custom_type = p.customType, date = p.date,
                mileage = p.mileage, description = p.description, performed_by = p.performedBy,
                shop_name = if (p.performedBy == "diy") "" else p.shopName, notes = p.notes, source = "carfax", dirty = true)
            db.entries().upsert(e)
            bumpMileage(vehicleId, e.mileage)
            markRemindersDone(e)
            have += key; created++
        }
        var readings = 0
        if (updateOdometer) {
            val perDay = picked.filter { it.mileage != null }.groupBy { it.date }.mapValues { (_, l) -> l.maxOf { it.mileage!! } }
            val existing = db.odometer().observeFor(vehicleId).first().map { it.date to it.mileage }.toSet()
            for ((day, mileage) in perDay.toSortedMap()) {
                if ((day to mileage) in existing) continue
                db.odometer().upsert(OdometerReading(vehicle_id = vehicleId, date = day, mileage = mileage, note = "From Carfax", dirty = true))
                bumpMileage(vehicleId, mileage)
                readings++
            }
        }
        val remCreated = mutableListOf<String>(); val remUpdated = mutableListOf<String>()
        if (updateReminders) {
            val newest = linkedMapOf<String, Pair<String, Int?>>()
            for (p in picked) {
                if (p.kind != "maintenance" || p.typeKey !in com.ratchetwrench.app.domain.CarfaxReader.DEFAULT_REMINDERS) continue
                // Only a real (state/safety) inspection is a yearly event; "brakes checked" style inspections get no reminder.
                if (p.typeKey == "inspection" && !Regex("safety|state", RegexOption.IGNORE_CASE).containsMatchIn(p.description)) continue
                val cur = newest[p.typeKey]
                if (cur == null || compareValuesBy(p.date to (p.mileage ?: 0), cur.first to (cur.second ?: 0), { it.first }, { it.second }) > 0) {
                    newest[p.typeKey] = p.date to p.mileage
                }
            }
            val km = v?.mileage_unit == "km"
            for ((type, dm) in newest) {
                val (day, mileage) = dm
                val label = com.ratchetwrench.app.domain.Catalog.typeLabel(context, type)
                val rems = db.reminders().forType(vehicleId, type)
                if (rems.isNotEmpty()) {
                    var moved = false
                    for (r in rems) if (r.last_done_date == null || day >= r.last_done_date) {
                        db.reminders().upsert(r.copy(last_done_date = day, last_done_mileage = mileage ?: r.last_done_mileage, updated_at = nowIso(), dirty = true))
                        moved = true
                    }
                    if (moved) remUpdated += label
                    continue
                }
                val (miles0, months) = com.ratchetwrench.app.domain.CarfaxReader.DEFAULT_REMINDERS.getValue(type)
                val miles = if (miles0 != null && km) (Math.rint(miles0 * 1.609344 / 1000) * 1000).toInt() else miles0
                db.reminders().upsert(Reminder(vehicle_id = vehicleId, type_key = type, interval_miles = miles, interval_months = months,
                    last_done_date = day, last_done_mileage = mileage, enabled = true,
                    notes = "Created from a Carfax import. The interval is a typical one — change it to match your owner's manual.", dirty = true))
                remCreated += label
            }
        }
        addDueReminders(vehicleId)
        requestSync()
        return CarfaxSaved(created, skipped, readings, remCreated, remUpdated)
    }

    // ------------------------------------------------------------ documents (issue #116)
    /**
     * Keep a PDF that was read with the vehicle's documents (it uploads to the computer at the next sync).
     * caption: "Owner's manual", "Warranty booklet", "Service schedule", or a link's caption (ManualFiles.caption).
     */
    suspend fun keepDocument(vehicleId: String, file: java.io.File, caption: String, pages: Int?): String = withContext(Dispatchers.IO) {
        val dir = java.io.File(context.filesDir, "manuals").apply { mkdirs() }
        val dest = java.io.File(dir, "manual-${System.currentTimeMillis()}.pdf").also { file.copyTo(it, overwrite = true) }
        val a = Attachment(vehicle_id = vehicleId, category = "manual", content_type = "application/pdf", original_name = caption.take(255),
            caption = caption, localPath = dest.path, has_file = false, size_bytes = dest.length().coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            page_count = pages)
        db.attachments().upsert(a)
        requestSync()
        a.id
    }

    /**
     * Delete a file from Documents.  Only the file goes: the specs, schedule, reminders and warranty saved from it stay
     * (issue #116).  Its copy on this phone is erased now; the computer's at the next sync.
     */
    suspend fun deleteDocument(id: String) {
        val a = db.attachments().get(id) ?: return
        withContext(Dispatchers.IO) {
            a.localPath?.let { java.io.File(it).delete() }
            com.ratchetwrench.app.data.DocCache.forget(context, id)
        }
        if (a.has_file) db.attachments().upsert(a.copy(localPath = null, deleted_at = nowIso(), updated_at = nowIso(), dirty = true))
        else db.attachments().remove(id)   // never reached a computer
        requestSync()
    }

    suspend fun saveScheduleSettings(vehicleId: String, conditions: String? = null, answers: String? = null) {
        val id = scheduleSettingsId(vehicleId)
        val cur = db.schedule().setting(id) ?: ScheduleSetting(id = id, vehicle_id = vehicleId)
        db.schedule().upsertSetting(cur.copy(conditions = conditions ?: cur.conditions, answers = answers ?: cur.answers,
            deleted_at = null, updated_at = nowIso(), dirty = true))
        requestSync()
    }

    /** Remove a document from the schedule; its items go with it (the server does the same). */
    suspend fun removeScheduleDoc(d: ScheduleDoc) {
        val now = nowIso()
        db.schedule().upsertDoc(d.copy(deleted_at = now, updated_at = now, dirty = true))
        for (i in db.schedule().itemsOf(d.id)) db.schedule().upsertItem(i.copy(deleted_at = now))
        requestSync()
    }

    /** Fill in a read's pieces: the document, its lines (pending until the owner accepts them) and the answers row. */
    private fun fitNote(rows: List<Map<String, Any?>>): String = JsonArray(rows.map { r ->
        JsonObject(r.mapValues { (_, v) ->
            when (v) { null -> JsonNull; is Boolean -> JsonPrimitive(v); is Number -> JsonPrimitive(v); else -> JsonPrimitive(v.toString()) }
        })
    }).toString()

    private suspend fun ensureScheduleSettings(vehicleId: String, now: String) {
        val sid = scheduleSettingsId(vehicleId)
        // Created with the 1970 time so any answer the owner gives (on this phone or the web) always wins.
        if (db.schedule().setting(sid) == null) {
            db.schedule().upsertSetting(ScheduleSetting(id = sid, vehicle_id = vehicleId, created_at = now, updated_at = LOOKUP_TIME, dirty = true))
        }
    }

    /**
     * Read a maintenance document on this phone (no computer needed): what it is, whether the schedule is in it,
     * and its lines.  Reading the same document again replaces the lines still waiting for review; reviewed ones stay.
     */
    suspend fun readScheduleDocument(vehicleId: String, source: com.ratchetwrench.app.data.ScheduleIntake.Source): ScheduleDoc {
        if (source.pages.none { it.isNotBlank() }) throw java.io.IOException("No readable text was found (it may be a scan of paper pages). Try “Paste text” or a link.")
        val vehicle = db.vehicles().get(vehicleId) ?: throw java.io.IOException("That vehicle isn't on this phone.")
        // Reading a whole manual takes seconds on a phone: never on the screen's thread (issue #89: the app froze).
        val info = withContext(Dispatchers.Default) { com.ratchetwrench.app.domain.ScheduleReader.readDocument(source.pages, null, source.grids, vehicle.kind) }
        // Same id rule as the server: the file's bytes for a PDF, otherwise the text of the pages.
        val sha = withContext(Dispatchers.IO) {
            source.pdf?.let { com.ratchetwrench.app.domain.ScheduleReader.sha256Hex(it) }
                ?: com.ratchetwrench.app.domain.ScheduleReader.sha256Hex(source.pages.joinToString("\u000c").toByteArray(Charsets.UTF_8))
        }
        val now = nowIso()
        val prev = db.schedule().docsFor(vehicleId).firstOrNull { it.sha256 == sha }
        val attachmentId = source.pdf?.let { keepDocument(vehicleId, it, source.caption, source.pages.size) } ?: source.attachmentId
        val (fit, rows) = com.ratchetwrench.app.domain.ScheduleReader.fitCheck(info.identity, info.models, info.years, vehicle.year, vehicle.model)
        val docId = prev?.id ?: newId()
        val doc = ScheduleDoc(
            id = docId, vehicle_id = vehicleId, attachment_id = attachmentId ?: prev?.attachment_id,
            url = source.url.take(1000), title = info.title, doc_type = info.docType, models = info.models, years = info.years,
            market = info.market, edition = info.edition, sha256 = sha, pages = info.pages, state = info.state,
            state_page = info.statePage, state_quote = info.stateQuote, points_to = info.pointsTo, conditions = info.conditions,
            markets = info.markets, fit = fit, fit_note = fitNote(rows), in_use = fit != "mismatch",
            created_at = prev?.created_at ?: now, updated_at = now, dirty = true,
        )
        val old = db.schedule().itemsOf(docId)
        val kept = old.filter { it.review != "pending" }.map { Triple(it.name, it.duty, it.applies) }.toSet()
        for (i in old) if (i.review == "pending") db.schedule().upsertItem(i.copy(deleted_at = now, updated_at = now, dirty = true))
        for (it in info.items) {
            if (Triple(it.name, it.duty, it.applies) in kept) continue
            db.schedule().upsertItem(ScheduleItem(id = newId(), vehicle_id = vehicleId, doc_id = docId, name = it.name, action = it.action,
                rule = it.rule.json(), duty = it.duty, applies = it.applies, page = it.page, quote = it.quote, confidence = it.confidence,
                review = "pending", type_key = it.typeKey, sort = it.sort, notes = it.notes.take(5000),
                created_at = now, updated_at = now, dirty = true))
        }
        db.schedule().upsertDoc(doc)
        ensureScheduleSettings(vehicleId, now)
        requestSync()
        return doc
    }

    /** Keep a document that doesn't fit for another of the owner's vehicles (checked against that one), on this phone. */
    suspend fun moveScheduleDoc(d: ScheduleDoc, targetVehicleId: String) {
        if (d.vehicle_id == targetVehicleId) throw java.io.IOException("The document is already on that vehicle.")
        val target = db.vehicles().get(targetVehicleId) ?: throw java.io.IOException("That vehicle isn't on this phone.")
        val now = nowIso()
        val (fit, rows) = com.ratchetwrench.app.domain.ScheduleReader.fitCheck(d.models, d.models, d.years, target.year, target.model)
        // Synced rows can't change vehicle: the old ones are deleted and new ones made for the target.
        val newDocId = newId()
        db.schedule().upsertDoc(d.copy(id = newDocId, vehicle_id = targetVehicleId, fit = fit, fit_note = fitNote(rows),
            in_use = fit != "mismatch", created_at = now, updated_at = now, dirty = true))
        for (i in db.schedule().itemsOf(d.id)) {
            db.schedule().upsertItem(i.copy(id = newId(), vehicle_id = targetVehicleId, doc_id = newDocId, review = "pending",
                created_at = now, updated_at = now, dirty = true))
            db.schedule().upsertItem(i.copy(deleted_at = now, updated_at = now, dirty = true))
        }
        db.schedule().upsertDoc(d.copy(deleted_at = now, updated_at = now, dirty = true))
        ensureScheduleSettings(targetVehicleId, now)
        requestSync()
    }

    // ------------------------------------------------------------ shopping list
    suspend fun saveShoppingItem(i: ShoppingItem) {
        db.shopping().upsert(i.copy(description = i.description.trim().take(200), part_number = i.part_number.trim().take(64),
            spec = i.spec.trim().take(200), quantity = i.quantity.coerceIn(1, 999), updated_at = nowIso(), dirty = true))
        requestSync()
    }
    suspend fun deleteShoppingItem(id: String) {
        val i = db.shopping().get(id) ?: return
        db.shopping().upsert(i.copy(deleted_at = nowIso(), updated_at = nowIso(), dirty = true)); requestSync()
    }
    suspend fun setPurchased(id: String, purchased: Boolean) {
        val i = db.shopping().get(id) ?: return
        saveShoppingItem(i.copy(purchased = purchased))
    }
    /** Remove every ticked-off line; returns how many. */
    suspend fun removeBought(): Int {
        val bought = db.shopping().all().filter { it.purchased }
        bought.forEach { deleteShoppingItem(it.id) }
        return bought.size
    }
    /** Add lines (e.g. a reminder's supplies), skipping ones already waiting
     *  on the list for the same reminder/part.  Returns how many were added. */
    suspend fun addToShoppingList(lines: List<ShoppingItem>): Int {
        val open = db.shopping().all().filter { !it.purchased }
        var added = 0
        for (l in lines) {
            val dup = open.any { o ->
                (l.part_id != null && o.part_id == l.part_id) ||
                    (l.reminder_id != null && o.reminder_id == l.reminder_id && o.description.equals(l.description, ignoreCase = true))
            }
            if (!dup) { saveShoppingItem(l); added++ }
        }
        return added
    }

    // ------------------------------------------------------------ Service Board (D143)
    suspend fun saveJob(j: Job) { db.jobs().upsert(j.copy(title = j.title.trim().take(128), notes = j.notes.take(5000), updated_at = nowIso(), dirty = true)); requestSync() }
    suspend fun deleteJob(id: String) {
        val j = db.jobs().get(id) ?: return
        db.jobs().upsert(j.copy(deleted_at = nowIso(), updated_at = nowIso(), dirty = true)); requestSync()
    }

    /** The card's job: its own, or a new one for a due reminder or open recall the board showed by itself. */
    private suspend fun jobFor(c: com.ratchetwrench.app.domain.JobTime.Card): Job =
        c.job?.let { db.jobs().get(it.id) ?: it } ?: Job(vehicle_id = c.vehicleId, title = c.title.take(128), type_key = c.typeKey,
            reminder_id = c.reminder?.id, recall_id = c.recall?.id)

    /** Move a card to a column.  In progress only starts the timer; Coming up and Get parts stop it.  Nothing else changes. */
    suspend fun moveJob(c: com.ratchetwrench.app.domain.JobTime.Card, status: String): Job {
        val j = jobFor(c)
        val next = j.copy(status = status, started_at = if (status == "in_progress") (j.started_at ?: nowIso()) else null)
        saveJob(next); return next
    }

    /** Get parts: the job moves to Get parts and what it needs goes on the Basket, marked as this job's. */
    suspend fun getPartsFor(c: com.ratchetwrench.app.domain.JobTime.Card, lines: List<ShoppingItem>): Int {
        val j = moveJob(c, "parts")
        return addToShoppingList(lines.map { it.copy(job_id = j.id, vehicle_id = j.vehicle_id, reminder_id = it.reminder_id ?: j.reminder_id) })
    }

    /** A part added to a job by hand. */
    suspend fun addJobPart(j: Job, description: String) =
        saveShoppingItem(ShoppingItem(vehicle_id = j.vehicle_id, job_id = j.id, reminder_id = j.reminder_id, description = description))

    /** Stop the timer: back to Get parts while something is still to buy, otherwise Coming up. */
    suspend fun stopJob(j: Job) {
        val items = com.ratchetwrench.app.domain.JobTime.jobItems(j, db.shopping().all())
        saveJob(j.copy(status = com.ratchetwrench.app.domain.JobTime.stoppedStatus(items), started_at = null))
    }

    /**
     * Done: the History record (with the time), its parts, the reminder reset, the recall marked fixed, the used parts off the Basket,
     * and the job kept in Done with its record.  Works offline like everything else.
     */
    suspend fun logJob(c: com.ratchetwrench.app.domain.JobTime.Card, e: Entry, parts: List<EntryPart>, usedItemIds: List<String>) {
        val j = jobFor(c)
        saveEntry(e, isNew = true, parts = parts)
        c.reminder?.let { r ->
            val fresh = db.reminders().get(r.id) ?: r
            saveReminder(fresh.copy(last_done_date = e.date, last_done_mileage = e.mileage ?: fresh.last_done_mileage))
        }
        c.recall?.let { r ->
            val fresh = db.recalls().get(r.id) ?: r
            db.recalls().upsert(fresh.copy(status = "done", done_date = e.date, entry_id = e.id, updated_at = nowIso(), dirty = true))
        }
        for (id in usedItemIds) deleteShoppingItem(id)
        saveJob(j.copy(status = "done", done_at = nowIso(), entry_id = e.id, started_at = j.started_at))
    }

    suspend fun addOdometer(vehicleId: String, date: String, mileage: Int) {
        db.odometer().upsert(OdometerReading(vehicle_id = vehicleId, date = date, mileage = mileage, dirty = true))
        bumpMileage(vehicleId, mileage)
        addDueReminders(vehicleId)
        requestSync()
    }

    /** The car's own mileage while Pulse is connected, with one odometer entry ([entryId]) for the whole trip.  [exact] = read from its odometer, so it also lowers it. */
    suspend fun pulseMileage(vehicleId: String, mileage: Int, entryId: String, exact: Boolean = false) {
        val old = db.odometer().get(entryId)
        db.odometer().upsert((old ?: OdometerReading(id = entryId, vehicle_id = vehicleId, date = LocalDate.now().toString(), mileage = mileage, note = "Read by Pulse"))
            .copy(mileage = mileage, updated_at = nowIso(), dirty = true))
        if (exact) db.vehicles().get(vehicleId)?.let { v -> if (v.current_mileage != mileage) db.vehicles().upsert(v.copy(current_mileage = mileage, updated_at = nowIso(), dirty = true)) }
        else bumpMileage(vehicleId, mileage)
        addDueReminders(vehicleId)
        requestSync()
    }

    /** Update mileage: what is typed IS the current mileage now, even when it's lower (correcting a typo). D139. */
    suspend fun setCurrentMileage(vehicleId: String, mileage: Int) {
        db.odometer().upsert(OdometerReading(vehicle_id = vehicleId, date = LocalDate.now().toString(), mileage = mileage, dirty = true))
        val v = db.vehicles().get(vehicleId)
        if (v != null && v.current_mileage != mileage) db.vehicles().upsert(v.copy(current_mileage = mileage, updated_at = nowIso(), dirty = true))
        addDueReminders(vehicleId)
        requestSync()
    }

    suspend fun deleteOdometer(id: String) {
        val o = db.odometer().get(id) ?: return
        db.odometer().upsert(o.copy(deleted_at = nowIso(), updated_at = nowIso(), dirty = true)); requestSync()
    }

    private suspend fun bumpMileage(vehicleId: String, mileage: Int?) {
        if (mileage == null) return
        val v = db.vehicles().get(vehicleId) ?: return
        if (v.current_mileage == null || mileage > v.current_mileage) {
            db.vehicles().upsert(v.copy(current_mileage = mileage, updated_at = nowIso(), dirty = true))
        }
    }

    private suspend fun markRemindersDone(e: Entry) {
        val date = LocalDate.parse(e.date)
        for (r in db.reminders().forType(e.vehicle_id, e.type_key)) {
            if (r.last_done_date == null || !date.isBefore(LocalDate.parse(r.last_done_date))) {
                db.reminders().upsert(r.copy(last_done_date = e.date, last_done_mileage = e.mileage ?: r.last_done_mileage,
                    updated_at = nowIso(), dirty = true))
            }
        }
    }
}
