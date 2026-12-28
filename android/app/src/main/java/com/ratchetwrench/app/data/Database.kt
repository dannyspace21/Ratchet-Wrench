// Database.kt — the on-phone database (Room / SQLite) and its queries.
//
// Screens observe these queries as live "Flows", so the moment a record is
// saved (by you, or by a sync from the server) every screen updates itself.
// Deleted records stay in the table with deleted_at set (soft delete) until
// the server has been told; screens simply filter them out.
package com.ratchetwrench.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

@Dao
interface VehicleDao {
    /** Mark every record as "needs sending" (used when connecting for the first time). */
    @Query("UPDATE vehicles SET dirty = 1")
    suspend fun markAllDirty()

    @Query("SELECT * FROM vehicles WHERE deleted_at IS NULL ORDER BY created_at")
    fun observeAll(): Flow<List<Vehicle>>

    @Query("SELECT * FROM vehicles WHERE id = :id")
    fun observe(id: String): Flow<Vehicle?>

    @Query("SELECT * FROM vehicles WHERE id = :id")
    suspend fun get(id: String): Vehicle?

    @Query("SELECT * FROM vehicles WHERE deleted_at IS NULL")
    suspend fun all(): List<Vehicle>

    @Query("SELECT * FROM vehicles WHERE dirty = 1")
    suspend fun dirty(): List<Vehicle>

    @Upsert suspend fun upsert(item: Vehicle)

    @Query("DELETE FROM vehicles WHERE id = :id")
    suspend fun remove(id: String)
}

@Dao
interface SpecDao {
    /** Mark every record as "needs sending" (used when connecting for the first time). */
    @Query("UPDATE specs SET dirty = 1")
    suspend fun markAllDirty()

    @Query("SELECT * FROM specs WHERE vehicle_id = :vehicleId AND deleted_at IS NULL")
    fun observeFor(vehicleId: String): Flow<List<Spec>>

    @Query("SELECT * FROM specs WHERE vehicle_id = :vehicleId AND `key` = :key AND deleted_at IS NULL LIMIT 1")
    suspend fun find(vehicleId: String, key: String): Spec?

    @Query("SELECT * FROM specs WHERE id = :id")
    suspend fun get(id: String): Spec?

    @Query("SELECT * FROM specs WHERE dirty = 1")
    suspend fun dirty(): List<Spec>

    @Query("SELECT * FROM specs WHERE deleted_at IS NULL")
    suspend fun allLive(): List<Spec>

    @Upsert suspend fun upsert(item: Spec)

    @Query("DELETE FROM specs WHERE id = :id")
    suspend fun remove(id: String)
}

@Dao
interface EntryDao {
    /** Mark every record as "needs sending" (used when connecting for the first time). */
    @Query("UPDATE entries SET dirty = 1")
    suspend fun markAllDirty()

    @Query("SELECT * FROM entries WHERE vehicle_id = :vehicleId AND deleted_at IS NULL ORDER BY date DESC, mileage DESC")
    fun observeFor(vehicleId: String): Flow<List<Entry>>

    @Query("SELECT * FROM entries WHERE deleted_at IS NULL ORDER BY date DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<Entry>>

    /** Every record of every vehicle (Service Board: "you usually take…" and the Done cards). */
    @Query("SELECT * FROM entries WHERE deleted_at IS NULL")
    fun observeAll(): Flow<List<Entry>>

    @Query("SELECT * FROM entries WHERE id = :id")
    fun observe(id: String): Flow<Entry?>

    @Query("SELECT * FROM entries WHERE id = :id")
    suspend fun get(id: String): Entry?

    @Query("SELECT * FROM entries WHERE dirty = 1")
    suspend fun dirty(): List<Entry>

    @Upsert suspend fun upsert(item: Entry)

    @Query("DELETE FROM entries WHERE id = :id")
    suspend fun remove(id: String)
}

@Dao
interface EntryPartDao {
    @Query("UPDATE entry_parts SET dirty = 1")
    suspend fun markAllDirty()

    @Query("SELECT * FROM entry_parts WHERE entry_id = :entryId AND deleted_at IS NULL ORDER BY created_at")
    fun observeForEntry(entryId: String): Flow<List<EntryPart>>

    @Query("SELECT * FROM entry_parts WHERE vehicle_id = :vehicleId AND deleted_at IS NULL ORDER BY created_at")
    fun observeForVehicle(vehicleId: String): Flow<List<EntryPart>>

    @Query("SELECT * FROM entry_parts WHERE entry_id = :entryId AND deleted_at IS NULL ORDER BY created_at")
    suspend fun forEntry(entryId: String): List<EntryPart>

    @Query("SELECT * FROM entry_parts WHERE id = :id")
    suspend fun get(id: String): EntryPart?

    @Query("SELECT * FROM entry_parts WHERE dirty = 1")
    suspend fun dirty(): List<EntryPart>

    @Upsert suspend fun upsert(item: EntryPart)

    @Query("DELETE FROM entry_parts WHERE id = :id")
    suspend fun remove(id: String)
}

@Dao
interface AttachmentDao {
    /** Mark every record as "needs sending" (used when connecting for the first time). */
    @Query("UPDATE attachments SET dirty = 1")
    suspend fun markAllDirty()

    @Query("SELECT * FROM attachments WHERE entry_id = :entryId AND deleted_at IS NULL")
    fun observeForEntry(entryId: String): Flow<List<Attachment>>

    @Query("SELECT * FROM attachments WHERE vehicle_id = :vehicleId AND deleted_at IS NULL")
    fun observeForVehicle(vehicleId: String): Flow<List<Attachment>>

    @Query("SELECT * FROM attachments WHERE id = :id")
    suspend fun get(id: String): Attachment?

    /** Every vehicle photo, newest first (for the garage list and vehicle header). */
    @Query("SELECT * FROM attachments WHERE category = 'vehicle_photo' AND deleted_at IS NULL ORDER BY created_at DESC")
    fun observeVehiclePhotos(): Flow<List<Attachment>>

    /** Photos taken on the phone that still need uploading. */
    @Query("SELECT * FROM attachments WHERE localPath IS NOT NULL AND has_file = 0 AND deleted_at IS NULL")
    suspend fun pendingUploads(): List<Attachment>

    @Query("SELECT * FROM attachments WHERE dirty = 1")
    suspend fun dirty(): List<Attachment>

    @Upsert suspend fun upsert(item: Attachment)

    @Query("DELETE FROM attachments WHERE id = :id")
    suspend fun remove(id: String)
}

@Dao
interface ReminderDao {
    /** Mark every record as "needs sending" (used when connecting for the first time). */
    @Query("UPDATE reminders SET dirty = 1")
    suspend fun markAllDirty()

    @Query("SELECT * FROM reminders WHERE deleted_at IS NULL")
    fun observeAll(): Flow<List<Reminder>>

    @Query("SELECT * FROM reminders WHERE vehicle_id = :vehicleId AND deleted_at IS NULL")
    fun observeFor(vehicleId: String): Flow<List<Reminder>>

    @Query("SELECT * FROM reminders WHERE deleted_at IS NULL")
    suspend fun all(): List<Reminder>

    /** Every reminder of a vehicle, deleted ones too (a schedule reminder the owner deleted isn't added again). */
    @Query("SELECT * FROM reminders WHERE vehicle_id = :vehicleId")
    suspend fun everFor(vehicleId: String): List<Reminder>

    @Query("SELECT * FROM reminders WHERE vehicle_id = :vehicleId AND type_key = :typeKey AND deleted_at IS NULL")
    suspend fun forType(vehicleId: String, typeKey: String): List<Reminder>

    @Query("SELECT * FROM reminders WHERE id = :id")
    suspend fun get(id: String): Reminder?

    @Query("SELECT * FROM reminders WHERE id = :id")
    fun observe(id: String): Flow<Reminder?>

    @Query("SELECT * FROM reminders WHERE dirty = 1")
    suspend fun dirty(): List<Reminder>

    @Upsert suspend fun upsert(item: Reminder)

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun remove(id: String)
}

@Dao
interface OdometerDao {
    /** Mark every record as "needs sending" (used when connecting for the first time). */
    @Query("UPDATE odometer SET dirty = 1")
    suspend fun markAllDirty()

    @Query("SELECT * FROM odometer WHERE vehicle_id = :vehicleId AND deleted_at IS NULL ORDER BY date DESC")
    fun observeFor(vehicleId: String): Flow<List<OdometerReading>>

    @Query("SELECT * FROM odometer WHERE id = :id")
    suspend fun get(id: String): OdometerReading?

    @Query("SELECT * FROM odometer WHERE dirty = 1")
    suspend fun dirty(): List<OdometerReading>

    @Upsert suspend fun upsert(item: OdometerReading)

    @Query("DELETE FROM odometer WHERE id = :id")
    suspend fun remove(id: String)
}

@Dao
interface PartDao {
    /** Mark every record as "needs sending" (used when connecting for the first time). */
    @Query("UPDATE parts SET dirty = 1")
    suspend fun markAllDirty()

    @Query("SELECT * FROM parts WHERE vehicle_id = :vehicleId AND deleted_at IS NULL")
    fun observeFor(vehicleId: String): Flow<List<Part>>

    @Query("SELECT * FROM parts WHERE id = :id")
    suspend fun get(id: String): Part?

    @Query("SELECT * FROM parts WHERE dirty = 1")
    suspend fun dirty(): List<Part>

    @Query("SELECT * FROM parts WHERE vehicle_id = :vehicleId AND deleted_at IS NULL")
    suspend fun forVehicle(vehicleId: String): List<Part>

    @Upsert suspend fun upsert(item: Part)

    @Query("DELETE FROM parts WHERE id = :id")
    suspend fun remove(id: String)
}

@Dao
interface ShoppingDao {
    @Query("UPDATE shopping_items SET dirty = 1")
    suspend fun markAllDirty()

    /** The list: still to buy first, then oldest first (same order as the server). */
    @Query("SELECT * FROM shopping_items WHERE deleted_at IS NULL ORDER BY purchased, created_at")
    fun observeAll(): Flow<List<ShoppingItem>>

    @Query("SELECT * FROM shopping_items WHERE deleted_at IS NULL")
    suspend fun all(): List<ShoppingItem>

    @Query("SELECT * FROM shopping_items WHERE id = :id")
    fun observe(id: String): Flow<ShoppingItem?>

    @Query("SELECT * FROM shopping_items WHERE id = :id")
    suspend fun get(id: String): ShoppingItem?

    @Query("SELECT * FROM shopping_items WHERE dirty = 1")
    suspend fun dirty(): List<ShoppingItem>

    @Upsert suspend fun upsert(item: ShoppingItem)

    @Query("DELETE FROM shopping_items WHERE id = :id")
    suspend fun remove(id: String)
}

@Dao
interface JobDao {
    @Query("UPDATE jobs SET dirty = 1")
    suspend fun markAllDirty()

    @Query("SELECT * FROM jobs WHERE deleted_at IS NULL ORDER BY created_at")
    fun observeAll(): Flow<List<Job>>

    @Query("SELECT * FROM jobs WHERE deleted_at IS NULL")
    suspend fun all(): List<Job>

    @Query("SELECT * FROM jobs WHERE id = :id")
    suspend fun get(id: String): Job?

    @Query("SELECT * FROM jobs WHERE dirty = 1")
    suspend fun dirty(): List<Job>

    @Upsert suspend fun upsert(item: Job)

    @Query("DELETE FROM jobs WHERE id = :id")
    suspend fun remove(id: String)
}

@Dao
interface WarrantyDao {
    @Query("UPDATE warranty_items SET dirty = 1")
    suspend fun markAllDirty()

    @Query("SELECT * FROM warranty_items WHERE vehicle_id = :vehicleId AND deleted_at IS NULL ORDER BY sort, name")
    fun observeFor(vehicleId: String): Flow<List<WarrantyItem>>

    @Query("SELECT * FROM warranty_items WHERE vehicle_id = :vehicleId AND deleted_at IS NULL ORDER BY sort, name")
    suspend fun forVehicle(vehicleId: String): List<WarrantyItem>

    @Query("SELECT * FROM warranty_items WHERE id = :id")
    suspend fun get(id: String): WarrantyItem?

    @Query("SELECT * FROM warranty_items WHERE dirty = 1")
    suspend fun dirty(): List<WarrantyItem>

    @Upsert suspend fun upsert(item: WarrantyItem)

    @Query("DELETE FROM warranty_items WHERE id = :id")
    suspend fun remove(id: String)
}

@Dao
interface RecallDao {
    @Query("UPDATE vehicle_recalls SET dirty = 1")
    suspend fun markAllDirty()

    @Query("SELECT * FROM vehicle_recalls WHERE vehicle_id = :vehicleId AND deleted_at IS NULL")
    fun observeFor(vehicleId: String): Flow<List<VehicleRecall>>

    @Query("SELECT * FROM vehicle_recalls WHERE deleted_at IS NULL")
    fun observeAll(): Flow<List<VehicleRecall>>

    @Query("SELECT * FROM vehicle_recalls WHERE id = :id")
    fun observe(id: String): Flow<VehicleRecall?>

    @Query("SELECT * FROM vehicle_recalls WHERE id = :id")
    suspend fun get(id: String): VehicleRecall?

    @Query("SELECT * FROM vehicle_recalls WHERE dirty = 1")
    suspend fun dirty(): List<VehicleRecall>

    @Upsert suspend fun upsert(item: VehicleRecall)

    @Query("DELETE FROM vehicle_recalls WHERE id = :id")
    suspend fun remove(id: String)
}

@Dao
interface ScheduleDao {
    @Query("UPDATE schedule_docs SET dirty = 1") suspend fun markDocsDirty()
    @Query("UPDATE schedule_items SET dirty = 1") suspend fun markItemsDirty()
    @Query("UPDATE schedule_settings SET dirty = 1") suspend fun markSettingsDirty()

    @Query("SELECT * FROM schedule_docs WHERE vehicle_id = :vehicleId AND deleted_at IS NULL ORDER BY created_at")
    fun observeDocs(vehicleId: String): Flow<List<ScheduleDoc>>
    @Query("SELECT * FROM schedule_items WHERE vehicle_id = :vehicleId AND deleted_at IS NULL ORDER BY sort")
    fun observeItems(vehicleId: String): Flow<List<ScheduleItem>>
    @Query("SELECT * FROM schedule_settings WHERE vehicle_id = :vehicleId AND deleted_at IS NULL LIMIT 1")
    fun observeSettings(vehicleId: String): Flow<ScheduleSetting?>

    @Query("SELECT * FROM schedule_docs WHERE id = :id") suspend fun doc(id: String): ScheduleDoc?
    @Query("SELECT * FROM schedule_items WHERE id = :id") suspend fun item(id: String): ScheduleItem?
    @Query("SELECT * FROM schedule_settings WHERE id = :id") suspend fun setting(id: String): ScheduleSetting?
    @Query("SELECT * FROM schedule_items WHERE doc_id = :docId AND deleted_at IS NULL") suspend fun itemsOf(docId: String): List<ScheduleItem>
    @Query("SELECT * FROM schedule_docs WHERE vehicle_id = :vehicleId AND deleted_at IS NULL") suspend fun docsFor(vehicleId: String): List<ScheduleDoc>
    @Query("SELECT * FROM schedule_items WHERE vehicle_id = :vehicleId AND deleted_at IS NULL") suspend fun itemsFor(vehicleId: String): List<ScheduleItem>

    @Query("SELECT * FROM schedule_docs WHERE dirty = 1") suspend fun dirtyDocs(): List<ScheduleDoc>
    @Query("SELECT * FROM schedule_items WHERE dirty = 1") suspend fun dirtyItems(): List<ScheduleItem>
    @Query("SELECT * FROM schedule_settings WHERE dirty = 1") suspend fun dirtySettings(): List<ScheduleSetting>

    @Upsert suspend fun upsertDoc(item: ScheduleDoc)
    @Upsert suspend fun upsertItem(item: ScheduleItem)
    @Upsert suspend fun upsertSetting(item: ScheduleSetting)
    @Query("DELETE FROM schedule_docs WHERE id = :id") suspend fun removeDoc(id: String)
    @Query("DELETE FROM schedule_items WHERE id = :id") suspend fun removeItem(id: String)
    @Query("DELETE FROM schedule_settings WHERE id = :id") suspend fun removeSetting(id: String)
}

// Version 8 (Pulse, issue #21): the phone-only diagnostics tables (Diagnostics.kt) — additions only.
// Version 7 (issue #82): the Service Schedule's three tables — additions only.
// Version 4 (issue #18): three optional cost columns on entries and the entry_parts table — additions only, so the
// automatic migration never touches existing data.
// Version 2 added the shopping list table (an automatic migration: new
// table only, nothing existing changes, so no data is touched).
// Version 10 (D143): the Service Board's jobs table, entries.minutes and shopping_items.job_id — additions only (automatic).
// Version 11 (D146): the warranty_items table — an addition only, written by hand (MIGRATION_10_11) because version 10's
// schema file was never exported, which an automatic migration needs.
// Version 12 (D205): the drive_stats table — an addition only (MIGRATION_11_12, by hand like 11).
// Version 9 (D142): Pulse data syncs — sync columns on diag_codes/diag_events, readings move to obd_snapshots (MIGRATION_8_9, by hand
// because the readings are regrouped).
@Database(
    entities = [Vehicle::class, Spec::class, Entry::class, Attachment::class, Reminder::class, OdometerReading::class, Part::class,
        ShoppingItem::class, VehicleRecall::class, EntryPart::class, ScheduleDoc::class, ScheduleItem::class, ScheduleSetting::class,
        DiagCode::class, DiagEvent::class, ObdSnapshot::class, Job::class, WarrantyItem::class, SavedDrive::class],
    version = 12,
    exportSchema = true,
    // Each version only ADDED a table (2: shopping list, 3: recalls), so the
    // automatic migrations never touch existing data.
    autoMigrations = [androidx.room.AutoMigration(from = 1, to = 2), androidx.room.AutoMigration(from = 2, to = 3),
        androidx.room.AutoMigration(from = 3, to = 4), androidx.room.AutoMigration(from = 4, to = 5), androidx.room.AutoMigration(from = 5, to = 6),
        androidx.room.AutoMigration(from = 6, to = 7), androidx.room.AutoMigration(from = 7, to = 8),
        androidx.room.AutoMigration(from = 9, to = 10)],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun vehicles(): VehicleDao
    abstract fun specs(): SpecDao
    abstract fun entries(): EntryDao
    abstract fun entryParts(): EntryPartDao
    abstract fun attachments(): AttachmentDao
    abstract fun reminders(): ReminderDao
    abstract fun odometer(): OdometerDao
    abstract fun parts(): PartDao
    abstract fun shopping(): ShoppingDao
    abstract fun recalls(): RecallDao
    abstract fun schedule(): ScheduleDao
    abstract fun diag(): DiagDao
    abstract fun jobs(): JobDao
    abstract fun warranty(): WarrantyDao

    /** Before the first sync with a server, queue everything made on this
     *  phone so it is uploaded (photos taken here are queued separately). */
    suspend fun markEverythingForUpload() {
        vehicles().markAllDirty(); specs().markAllDirty(); entries().markAllDirty(); entryParts().markAllDirty(); reminders().markAllDirty()
        odometer().markAllDirty(); parts().markAllDirty(); shopping().markAllDirty(); recalls().markAllDirty()
        schedule().markDocsDirty(); schedule().markItemsDirty(); schedule().markSettingsDirty()
        diag().markCodesDirty(); diag().markEventsDirty(); diag().markSnapshotsDirty(); jobs().markAllDirty()
        warranty().markAllDirty()
    }

    /**
     * Remove what is left of vehicles that are gone (D188).  Deleting a vehicle leaves its history, specs, parts and so on here;
     * a server without that vehicle refuses them ("Unknown vehicle"), and they were sent again every sync.  A vehicle still
     * waiting to tell the server it was deleted is left alone until that is settled, in case the server's newer copy brings it back.
     */
    suspend fun removeLeftovers() = withTransaction {
        val sql = openHelper.writableDatabase
        for (t in VEHICLE_TABLES) sql.execSQL("DELETE FROM `$t` WHERE vehicle_id IS NOT NULL AND vehicle_id NOT IN " +
            "(SELECT id FROM vehicles WHERE deleted_at IS NULL OR dirty = 1)")
    }

    /** Remove every record (used when you sign out). */
    suspend fun wipe() = clearAllTables()

    companion object {
        @Volatile private var instance: AppDatabase? = null

        /** Every table whose records belong to a vehicle (a new one must be added here; SyncCompatTest checks). */
        val VEHICLE_TABLES = listOf("specs", "entries", "entry_parts", "attachments", "reminders", "odometer", "parts", "shopping_items",
            "vehicle_recalls", "schedule_docs", "schedule_items", "schedule_settings", "diag_codes", "diag_events", "obd_snapshots", "drive_stats", "jobs", "warranty_items")

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "ratchet-wrench.db")
                .addMigrations(MIGRATION_8_9, MIGRATION_10_11, MIGRATION_11_12)
                .build().also { instance = it }
        }

        /** Restore and Erase (D158): close the database so its files can be swapped or removed.  The app restarts after. */
        fun closeForRestore() = synchronized(this) { instance?.close(); instance = null }

        /** Tests only: close the database so the next test starts fresh. */
        @androidx.annotation.VisibleForTesting
        fun resetForTests() = synchronized(this) { instance?.close(); instance = null }
    }
}

/** Version 11 (D146): the warranty coverage table, exactly as Room would create it. */
val MIGRATION_10_11 = object : androidx.room.migration.Migration(10, 11) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `warranty_items` (`id` TEXT NOT NULL, `vehicle_id` TEXT NOT NULL, `attachment_id` TEXT, " +
            "`key` TEXT NOT NULL, `name` TEXT NOT NULL, `months` INTEGER, `distance` INTEGER, `unit` TEXT NOT NULL, `start_date` TEXT, " +
            "`start_mileage` INTEGER, `page` TEXT NOT NULL, `quote` TEXT NOT NULL, `sort` INTEGER NOT NULL, `created_at` TEXT NOT NULL, " +
            "`updated_at` TEXT NOT NULL, `deleted_at` TEXT, `dirty` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_warranty_items_vehicle_id` ON `warranty_items` (`vehicle_id`)")
    }
}
