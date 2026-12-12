// Models.kt — the records the app stores on the phone.
//
// Each class is BOTH a database table on the phone (Room @Entity) and the
// JSON shape the server sends (kotlinx @Serializable), so data flows between
// them without hand-copying fields.
//
// Field names match the server exactly (snake_case).  Dates are ISO text
// ("2025-03-15"), timestamps are ISO UTC text ("2025-03-15T10:00:00Z").
//
// Phone-only bookkeeping fields are marked @Transient (never sent):
//   dirty      = "changed on this phone, not yet sent to the server"
//   localPath  = where a photo taken offline is kept until it is uploaded
package com.ratchetwrench.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import java.time.Instant
import java.util.UUID

/** A brand-new random ID (UUID) — safe to create offline. */
fun newId(): String = UUID.randomUUID().toString()

/** "Now" as an ISO UTC timestamp. */
fun nowIso(): String = Instant.now().toString()

/** Common fields every synced record has. */
interface Synced {
    val id: String
    val updated_at: String
    val deleted_at: String?
    val dirty: Boolean
}

@Serializable
@Entity(tableName = "vehicles")
data class Vehicle(
    @PrimaryKey override val id: String = newId(),
    val kind: String = "car",
    val year: Int? = null,
    val make: String = "",
    val model: String = "",
    val trim: String = "",
    val nickname: String = "",
    val vin: String = "",
    val current_mileage: Int? = null,
    val mileage_unit: String = "mi",
    val photo_attachment_id: String? = null,
    val parts_url: String = "",
    val owners_url: String = "",
    val notes: String = "",
    /** How the vehicle was acquired (issue #17).  All optional: null / "" means "not entered", never zero. */
    val purchase_price_cents: Int? = null,
    val purchase_date: String? = null,
    val purchase_mileage: Int? = null,
    @androidx.room.ColumnInfo(defaultValue = "") val purchase_type: String = "",   // "" | new | used | leased | gifted | other
    val created_at: String = nowIso(),
    override val updated_at: String = nowIso(),
    override val deleted_at: String? = null,
    @Transient override val dirty: Boolean = false,
) : Synced {
    /** Display name: nickname, else "year make model". */
    fun displayName(): String = nickname.ifBlank { listOfNotNull(year?.toString(), make, model).filter { it.isNotBlank() }.joinToString(" ") }.ifBlank { "Vehicle" }
    fun fullName(): String = listOfNotNull(year?.toString(), make, model, trim).filter { it.isNotBlank() }.joinToString(" ")
}

@Serializable
@Entity(tableName = "specs", indices = [Index("vehicle_id")])
data class Spec(
    @PrimaryKey override val id: String = newId(),
    val vehicle_id: String,
    val key: String,
    val value: String = "",
    val source: String = "user",
    val created_at: String = nowIso(),
    override val updated_at: String = nowIso(),
    override val deleted_at: String? = null,
    @Transient override val dirty: Boolean = false,
) : Synced

@Serializable
@Entity(tableName = "entries", indices = [Index("vehicle_id")])
data class Entry(
    @PrimaryKey override val id: String = newId(),
    val vehicle_id: String,
    val kind: String = "maintenance",
    val type_key: String = "custom",
    val custom_type: String = "",
    val date: String,
    val mileage: Int? = null,
    val description: String = "",
    val parts_used: String = "",
    /** The TOTAL: what every screen, report and Metric uses. */
    val cost_cents: Int? = null,
    /** Optional breakdown of the total (issue #18, phase 5).  null = not itemized — never treated as zero. */
    val parts_cost_cents: Int? = null,
    val labor_cost_cents: Int? = null,
    val other_cost_cents: Int? = null,
    val performed_by: String = "diy",
    val shop_name: String = "",
    val notes: String = "",
    val source: String = "manual",
    /** The owner chose "Keep as is" for this record's suggested category (issue #67): synced, so every device agrees. */
    @androidx.room.ColumnInfo(defaultValue = "0") val kind_confirmed: Boolean = false,
    /** How long a DIY job took, in minutes (D143): from the Service Board timer or typed in.  null = not timed. */
    val minutes: Int? = null,
    val created_at: String = nowIso(),
    override val updated_at: String = nowIso(),
    override val deleted_at: String? = null,
    @Transient override val dirty: Boolean = false,
) : Synced

/**
 * One part the owner says was installed in a history entry (issue #18, phase 6).  It records what the PERSON entered —
 * never filled from "compatible" or "recommended" data and never created automatically.
 */
@Serializable
@Entity(tableName = "entry_parts", indices = [Index("vehicle_id"), Index("entry_id")])
data class EntryPart(
    @PrimaryKey override val id: String = newId(),
    val vehicle_id: String,
    val entry_id: String,
    val name: String = "",
    val brand: String = "",
    val part_number: String = "",
    /** "oem", "aftermarket" or "unknown" */
    val origin: String = "unknown",
    val quantity: Int = 1,
    val unit_cost_cents: Int? = null,
    val notes: String = "",
    val part_id: String? = null,
    val created_at: String = nowIso(),
    override val updated_at: String = nowIso(),
    override val deleted_at: String? = null,
    @Transient override val dirty: Boolean = false,
) : Synced

@Serializable
@Entity(tableName = "attachments", indices = [Index("vehicle_id"), Index("entry_id")])
data class Attachment(
    @PrimaryKey override val id: String = newId(),
    val vehicle_id: String? = null,
    val entry_id: String? = null,
    val category: String = "photo",
    val content_type: String = "image/jpeg",
    val original_name: String = "",
    val caption: String = "",
    val size_bytes: Int = 0,
    val width: Int? = null,
    val height: Int? = null,
    val page_count: Int? = null,
    val has_file: Boolean = false,
    val created_at: String = nowIso(),
    override val updated_at: String = nowIso(),
    override val deleted_at: String? = null,
    @Transient override val dirty: Boolean = false,
    /** Path of a photo taken on this phone that still needs uploading. */
    @Transient val localPath: String? = null,
) : Synced

@Serializable
@Entity(tableName = "reminders", indices = [Index("vehicle_id")])
data class Reminder(
    @PrimaryKey override val id: String = newId(),
    val vehicle_id: String,
    val type_key: String = "custom",
    val title: String = "",
    val interval_miles: Int? = null,
    val interval_months: Int? = null,
    val last_done_date: String? = null,
    val last_done_mileage: Int? = null,
    val enabled: Boolean = true,
    val notes: String = "",
    val created_at: String = nowIso(),
    override val updated_at: String = nowIso(),
    override val deleted_at: String? = null,
    @Transient override val dirty: Boolean = false,
) : Synced

@Serializable
@Entity(tableName = "odometer", indices = [Index("vehicle_id")])
data class OdometerReading(
    @PrimaryKey override val id: String = newId(),
    val vehicle_id: String,
    val date: String,
    val mileage: Int,
    val note: String = "",
    val created_at: String = nowIso(),
    override val updated_at: String = nowIso(),
    override val deleted_at: String? = null,
    @Transient override val dirty: Boolean = false,
) : Synced

@Serializable
@Entity(tableName = "parts", indices = [Index("vehicle_id")])
data class Part(
    @PrimaryKey override val id: String = newId(),
    val vehicle_id: String,
    val type_key: String = "custom",
    val name: String = "",
    val part_number: String = "",
    val brand: String = "",
    val notes: String = "",
    val created_at: String = nowIso(),
    override val updated_at: String = nowIso(),
    override val deleted_at: String? = null,
    @Transient override val dirty: Boolean = false,
) : Synced

/**
 * One line of the shopping list: something to buy before doing the work.
 * vehicle_id is optional (a general item); reminder_id / part_id say where
 * it came from.  Never an expense, and ticking it off never marks
 * maintenance done.
 */
@Serializable
@Entity(tableName = "shopping_items", indices = [Index("vehicle_id")])
data class ShoppingItem(
    @PrimaryKey override val id: String = newId(),
    val vehicle_id: String? = null,
    val reminder_id: String? = null,
    val part_id: String? = null,
    val type_key: String = "custom",
    val description: String = "",
    val part_number: String = "",
    val spec: String = "",
    val quantity: Int = 1,
    val purchased: Boolean = false,
    val notes: String = "",
    /** The Service Board job this part is for (D143); null = not for a job. */
    val job_id: String? = null,
    val created_at: String = nowIso(),
    override val updated_at: String = nowIso(),
    override val deleted_at: String? = null,
    @Transient override val dirty: Boolean = false,
) : Synced

/**
 * A safety recall NHTSA lists for this vehicle's year/make/model, and what
 * the owner knows about it.  The id is fixed per vehicle + campaign (same as
 * the server), and rows added by a lookup carry updated_at = 1970 so any edit
 * by the owner always wins when syncing.
 */
@Serializable
@Entity(tableName = "vehicle_recalls", indices = [Index("vehicle_id")])
data class VehicleRecall(
    @PrimaryKey override val id: String,
    val vehicle_id: String,
    val campaign: String,
    val component: String = "",
    val summary: String = "",
    val consequence: String = "",
    val remedy: String = "",
    val report_date: String? = null,
    val park_it: Boolean = false,
    val status: String = "open",          // open | done | not_applicable
    val done_date: String? = null,
    val entry_id: String? = null,
    val notes: String = "",
    val created_at: String = nowIso(),
    override val updated_at: String = LOOKUP_TIME,
    override val deleted_at: String? = null,
    @Transient override val dirty: Boolean = false,
) : Synced

/**
 * A maker's maintenance document read for the Service Schedule (issue #82):
 * an owner's manual or a separate guide.  Read by the computer; the phone
 * only changes whether it is used, or removes it.
 */
@Serializable
@Entity(tableName = "schedule_docs", indices = [Index("vehicle_id")])
data class ScheduleDoc(
    @PrimaryKey override val id: String,
    val vehicle_id: String,
    val attachment_id: String? = null,
    val url: String = "",
    val title: String = "",
    val doc_type: String = "other",       // owners_manual | maintenance_guide | service_book | supplement | other
    val models: String = "",
    val years: String = "",
    val market: String = "",
    val edition: String = "",
    val sha256: String = "",
    val pages: Int = 0,
    val state: String = "none_found",     // included | points_elsewhere | partial | none_found
    val state_page: String = "",
    val state_quote: String = "",
    val points_to: String = "",
    val fit: String = "unknown",          // ok | mismatch | unknown
    val fit_note: String = "",            // JSON rows: field, doc, car, ok
    val conditions: String = "",          // driving conditions the document names
    val markets: String = "",             // market sections, one per line
    val in_use: Boolean = true,
    val created_at: String = nowIso(),
    override val updated_at: String = nowIso(),
    override val deleted_at: String? = null,
    @Transient override val dirty: Boolean = false,
) : Synced

/** One line of a maker's schedule; nothing counts until the owner accepts it. */
@Serializable
@Entity(tableName = "schedule_items", indices = [Index("vehicle_id"), Index("doc_id")])
data class ScheduleItem(
    @PrimaryKey override val id: String,
    val vehicle_id: String,
    val doc_id: String,
    val name: String = "",
    val action: String = "other",
    val rule: String = "{}",              // JSON, see domain/Schedule.kt
    val duty: String = "",                // "" = normal; a driving condition otherwise
    val applies: String = "",             // "drivetrain=awd;tires=same_size"
    val page: String = "",
    val quote: String = "",
    val confidence: String = "stated",    // stated | review
    val review: String = "pending",       // pending | accepted | not_applicable
    val type_key: String? = null,
    val sort: Int = 0,
    val notes: String = "",
    val created_at: String = nowIso(),
    override val updated_at: String = nowIso(),
    override val deleted_at: String? = null,
    @Transient override val dirty: Boolean = false,
) : Synced

/** A vehicle's driving conditions and setup answers (one row per vehicle, fixed id as on the server). */
@Serializable
@Entity(tableName = "schedule_settings", indices = [Index("vehicle_id")])
data class ScheduleSetting(
    @PrimaryKey override val id: String,
    val vehicle_id: String,
    val conditions: String = "",
    val answers: String = "",
    val created_at: String = nowIso(),
    override val updated_at: String = LOOKUP_TIME,
    override val deleted_at: String? = null,
    @Transient override val dirty: Boolean = false,
) : Synced

/** Edit time of rows added by a lookup (older than any real edit). */
const val LOOKUP_TIME = "1970-01-01T00:00:00Z"

/** Per-user settings from the server (theme, units, currency). */
@Serializable
data class UserSettings(
    val theme: String = "system",
    val distance_unit: String = "mi",
    val currency: String = "USD",
    val ntfy_enabled: Boolean = false,
    val ntfy_topic: String = "",
    /** The Quick Log row on Add Service: catalog type keys, comma separated; empty means the usual five. */
    val quick_services: String = "",
    val report_name: String = "",
    /** Shop labor rate per hour, in cents (D143): what a shop would charge for your DIY hours.  null = not set. */
    val shop_rate_cents: Int? = null,
)

/**
 * A card on the Service Board (D143).  status: up (Coming up) | parts (Get parts) | in_progress (a timer runs) | done (logged).
 * Only "done" changes anything else: it writes the History record (entry_id), resets the reminder and marks a recall fixed.
 */
@Serializable
@Entity(tableName = "jobs", indices = [Index("vehicle_id")])
data class Job(
    @PrimaryKey override val id: String = newId(),
    val vehicle_id: String,
    val title: String = "",
    val type_key: String = "custom",
    val reminder_id: String? = null,
    val recall_id: String? = null,
    val status: String = "up",
    val started_at: String? = null,
    val done_at: String? = null,
    val entry_id: String? = null,
    val notes: String = "",
    val created_at: String = nowIso(),
    override val updated_at: String = nowIso(),
    override val deleted_at: String? = null,
    @Transient override val dirty: Boolean = false,
) : Synced

/**
 * One warranty coverage kept from a booklet (D146, issue #117): its term and the in-service date and mileage it counts from.
 * How much is left is worked out when shown (domain/Warranty.kt), never stored.  distance null = unlimited.
 */
@Serializable
@Entity(tableName = "warranty_items", indices = [Index("vehicle_id")])
data class WarrantyItem(
    @PrimaryKey override val id: String = newId(),
    val vehicle_id: String,
    val attachment_id: String? = null,
    val key: String = "",
    val name: String = "",
    val months: Int? = null,
    val distance: Int? = null,
    val unit: String = "",
    val start_date: String? = null,
    val start_mileage: Int? = null,
    val page: String = "",
    val quote: String = "",
    val sort: Int = 0,
    val created_at: String = nowIso(),
    override val updated_at: String = nowIso(),
    override val deleted_at: String? = null,
    @Transient override val dirty: Boolean = false,
) : Synced

/** The server's answer to GET /api/sync. */
@Serializable
data class SyncPull(
    val server_time: String,
    val next_since: String,
    val vehicles: List<Vehicle> = emptyList(),
    val specs: List<Spec> = emptyList(),
    val entries: List<Entry> = emptyList(),
    val entry_parts: List<EntryPart> = emptyList(),
    val reminders: List<Reminder> = emptyList(),
    val odometer: List<OdometerReading> = emptyList(),
    val parts: List<Part> = emptyList(),
    val attachments: List<Attachment> = emptyList(),
    val shopping: List<ShoppingItem> = emptyList(),
    val recalls: List<VehicleRecall> = emptyList(),
    val schedule_docs: List<ScheduleDoc> = emptyList(),
    val schedule_items: List<ScheduleItem> = emptyList(),
    val schedule_settings: List<ScheduleSetting> = emptyList(),
    val diag_codes: List<DiagCode> = emptyList(),
    val diag_events: List<DiagEvent> = emptyList(),
    val obd_snapshots: List<ObdSnapshot> = emptyList(),
    val jobs: List<Job> = emptyList(),
    val warranty_items: List<WarrantyItem> = emptyList(),
    val settings: UserSettings? = null,
)
