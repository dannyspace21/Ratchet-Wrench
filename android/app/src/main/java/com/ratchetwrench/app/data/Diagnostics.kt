// Diagnostics.kt — what Pulse (issue #21, D141) keeps: trouble codes, each time codes were cleared, and saved readings for Frodo.
// Since 2.2.0 (D142) all three sync to the computer like any other record, so the web shows them too.  Reading the car stays on the phone.
// Database version 9 adds the sync columns to diag_codes and diag_events, and replaces the one-value-per-row telemetry table with
// obd_snapshots (every value read at one moment in one row), copying the readings already saved.
package com.ratchetwrench.app.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.migration.Migration
import com.ratchetwrench.app.domain.obd.DriveStat
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import com.ratchetwrench.app.domain.obd.HealthPoint
import com.ratchetwrench.app.domain.obd.HealthSigns
import com.ratchetwrench.app.domain.obd.Pid
import com.ratchetwrench.app.domain.obd.Pids
import java.time.Instant
import java.time.OffsetDateTime

/**
 * One trouble code on one vehicle, from the first time it was read until it is cleared (by you, or because the car stopped reporting it).
 * [status] is the list it was last seen in: stored | pending | permanent.  [freeze] = "rpm=2140;coolant=91" (metric values, see Pids).
 * [in_history] = shown under History > Diagnostics ("Add to History", or saved automatically before Clear Codes).
 */
@Serializable
@Entity(tableName = "diag_codes", indices = [Index("vehicle_id")])
data class DiagCode(
    @PrimaryKey override val id: String = newId(),
    val vehicle_id: String,
    val code: String,
    val status: String,
    val description: String,
    val first_seen: String,
    val last_seen: String,
    val mileage: Int? = null,
    val freeze: String = "",
    val cleared_at: String? = null,
    /** "you" = Clear Codes on this phone; "car" = the car stopped reporting it. */
    val cleared_by: String? = null,
    val in_history: Boolean = false,
    @ColumnInfo(defaultValue = "") val created_at: String = nowIso(),
    @ColumnInfo(defaultValue = LOOKUP_TIME) override val updated_at: String = nowIso(),
    override val deleted_at: String? = null,
    @ColumnInfo(defaultValue = "1") @Transient override val dirty: Boolean = false,
) : Synced {
    val open get() = cleared_at == null
    fun freezeValues(): Map<String, Double> = freeze.split(';').mapNotNull { kv ->
        val i = kv.indexOf('='); if (i <= 0) null else kv.substring(0, i) to (kv.substring(i + 1).toDoubleOrNull() ?: return@mapNotNull null)
    }.toMap()
}

/** "Codes cleared": when, which codes (none = a clean baseline), and the mileage then.  [kind] = cleared (here) or outside (not by this app; found later). */
@Serializable
@Entity(tableName = "diag_events", indices = [Index("vehicle_id")])
data class DiagEvent(
    @PrimaryKey override val id: String = newId(),
    val vehicle_id: String,
    val at: String,
    val kind: String = "cleared",
    val codes: String,
    val mileage: Int? = null,
    @ColumnInfo(defaultValue = "") val created_at: String = nowIso(),
    @ColumnInfo(defaultValue = LOOKUP_TIME) override val updated_at: String = nowIso(),
    override val deleted_at: String? = null,
    @ColumnInfo(defaultValue = "1") @Transient override val dirty: Boolean = false,
) : Synced

/** One saved reading (metric value; see Pids) for Frodo's charts: one value of an [ObdSnapshot], [at] in milliseconds. */
data class Telemetry(val vehicle_id: String, val at: Long, val key: String, val value: Double)

/**
 * Every live value read at one moment ("rpm=750.0;coolant=90.0", metric; see Pids).  Saved about once a minute while connected;
 * the phone keeps the newest [Pulse.KEEP_SNAPSHOTS] of a vehicle (the computer keeps them all).
 */
@Serializable
@Entity(tableName = "obd_snapshots", indices = [Index(value = ["vehicle_id", "at"])])
data class ObdSnapshot(
    @PrimaryKey override val id: String = newId(),
    val vehicle_id: String,
    val at: String,
    val readings: String,
    val created_at: String = nowIso(),
    override val updated_at: String = nowIso(),
    override val deleted_at: String? = null,
    @Transient override val dirty: Boolean = false,
) : Synced {
    fun values(): List<Telemetry> {
        val ms = isoMillis(at) ?: return emptyList()
        return readings.split(';').mapNotNull { kv ->
            val i = kv.indexOf('='); if (i <= 0) null
            else kv.substring(i + 1).toDoubleOrNull()?.let { Telemetry(vehicle_id, ms, kv.substring(0, i), it) }
        }
    }

    companion object {
        /** [values] in as many snapshots of the same moment as they need (see [of]). */
        fun all(vehicleId: String, atMs: Long, values: Map<String, Double>): List<ObdSnapshot> {
            val out = ArrayList<ObdSnapshot>(); var rest = values.filter { (k, v) -> v.isFinite() && KEY.matches(k) }
            while (rest.isNotEmpty()) {
                val s = of(vehicleId, atMs, rest)
                val n = s.readings.count { it == ';' } + 1
                out += s
                rest = rest.entries.drop(n).associate { it.key to it.value }
            }
            return out
        }

        /**
         * Only names and plain numbers, at most [MAX_CHARS] in all (the computer refuses anything else).  Three decimals are finer than any
         * sensor; readings that still don't fit are left out from the end, in the order [values] has them.
         */
        fun of(vehicleId: String, atMs: Long, values: Map<String, Double>): ObdSnapshot {
            val s = StringBuilder()
            for ((k, v) in values) {
                if (!v.isFinite() || !KEY.matches(k)) continue
                val one = "$k=${Math.round(v * 1000) / 1000.0}"
                if (s.length + one.length + 1 > MAX_CHARS) break
                if (s.isNotEmpty()) s.append(';')
                s.append(one)
            }
            return ObdSnapshot(vehicle_id = vehicleId, at = Instant.ofEpochMilli(atMs).toString(), dirty = true, readings = s.toString())
        }

        /** The vehicle's own mileage (km) when the readings were taken, first in each main snapshot: it places them, it isn't one of them (D190). */
        const val MILEAGE = "veh_km"

        private const val MAX_CHARS = 1000

        private val KEY = Regex("[a-z0-9_]{1,16}")
    }
}

/**
 * What to save each minute: every standard reading, and those of the manufacturer's that changed since they were last saved (a car can have
 * hundreds, and most stand still).
 */
class SnapshotSaver(private val vehicleId: String) {
    private val last = HashMap<String, Double>()

    /** The standard readings come last, so the newest snapshot is always the one with the main readings. */
    fun next(atMs: Long, standard: Map<String, Double>, maker: Map<String, Double>, vehicleKm: Double? = null, trip: Map<String, Double> = emptyMap()): List<ObdSnapshot> {
        val changed = maker.filter { (k, v) -> last.put(k, v) != v }
        return ObdSnapshot.all(vehicleId, atMs - 1, changed) + ObdSnapshot.all(vehicleId, atMs, vehicleKm?.let { mapOf(ObdSnapshot.MILEAGE to it) }.orEmpty() + trip + standard)
    }
}

/** One drive in short, kept for good while its snapshots go one day (D205).  On the phone only: the computer keeps every snapshot. */
@Entity(tableName = "drive_stats", indices = [Index(value = ["vehicle_id", "start"])])
data class SavedDrive(@PrimaryKey val id: String = newId(), val vehicle_id: String, val start: Long, val finish: Long, val vehicle_km: Double?, val trip_km: Double?, val readings: String) {
    fun stat() = DriveStat(start, finish, vehicle_km, trip_km, DriveStat.decode(readings))
}

/** Version 12 (D205): the drive summaries, exactly as Room would create the table. */
val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `drive_stats` (`id` TEXT NOT NULL, `vehicle_id` TEXT NOT NULL, `start` INTEGER NOT NULL, `finish` INTEGER NOT NULL, " +
            "`vehicle_km` REAL, `trip_km` REAL, `readings` TEXT NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_drive_stats_vehicle_id_start` ON `drive_stats` (`vehicle_id`, `start`)")
    }
}

/** (time, values) of each snapshot. */
fun List<ObdSnapshot>.moments(): List<Pair<Long, Map<String, Double>>> = mapNotNull { s -> isoMillis(s.at)?.let { at -> at to s.values().associate { it.key to it.value } } }

/** One reading over all its saved snapshots (metric), ready to draw: [recent] is the newest [RECENT] values, oldest first. */
data class ReadingSummary(val key: String, val latest: Double, val low: Double, val average: Double, val high: Double, val count: Int, val recent: List<Double>,
                          val firstAt: Long, val lastAt: Long, val pid: Pid? = null) {
    companion object {
        private const val RECENT = 240
        /** [snapshots] oldest first. */
        fun of(snapshots: List<ObdSnapshot>): List<ReadingSummary> = snapshots.flatMap { it.values() }.filter { it.key != ObdSnapshot.MILEAGE && !com.ratchetwrench.app.domain.obd.Trips.isOwn(it.key) }.groupBy { it.key }.map { (k, r) ->
            val v = r.map { it.value }
            ReadingSummary(k, v.last(), v.min(), v.average(), v.max(), v.size, v.takeLast(RECENT), r.first().at, r.last().at, Pids.find(k))
        }
    }
}

/** An ISO time from the phone ("…Z") or the computer ("…+00:00") in milliseconds; null if it can't be read. */
fun isoMillis(s: String): Long? = runCatching { Instant.parse(s).toEpochMilli() }.getOrNull()
    ?: runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()

/** 8 -> 9: sync columns on codes and clear events; readings move from telemetry (one value per row) to obd_snapshots. */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        for (t in listOf("diag_codes", "diag_events")) {
            db.execSQL("ALTER TABLE `$t` ADD COLUMN `created_at` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `$t` ADD COLUMN `updated_at` TEXT NOT NULL DEFAULT '$LOOKUP_TIME'")
            db.execSQL("ALTER TABLE `$t` ADD COLUMN `deleted_at` TEXT")
            db.execSQL("ALTER TABLE `$t` ADD COLUMN `dirty` INTEGER NOT NULL DEFAULT 1")
        }
        db.execSQL("UPDATE diag_codes SET created_at = first_seen, updated_at = COALESCE(cleared_at, last_seen)")
        db.execSQL("UPDATE diag_events SET created_at = at, updated_at = at")
        db.execSQL(SNAPSHOTS_SQL)
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_obd_snapshots_vehicle_id_at` ON `obd_snapshots` (`vehicle_id`, `at`)")
        val grouped = LinkedHashMap<Pair<String, Long>, MutableMap<String, Double>>()
        db.query("SELECT vehicle_id, at, `key`, value FROM telemetry ORDER BY at").use { c ->
            while (c.moveToNext()) grouped.getOrPut(c.getString(0) to c.getLong(1)) { LinkedHashMap() }[c.getString(2)] = c.getDouble(3)
        }
        for ((k, values) in grouped) {
            val s = ObdSnapshot.of(k.first, k.second, values)
            if (s.readings.isEmpty()) continue
            db.execSQL("INSERT INTO obd_snapshots (id, vehicle_id, at, readings, created_at, updated_at, deleted_at, dirty) VALUES (?, ?, ?, ?, ?, ?, NULL, 1)",
                arrayOf(s.id, s.vehicle_id, s.at, s.readings, s.at, s.at))
        }
        db.execSQL("DROP TABLE IF EXISTS telemetry")
    }

    private val SNAPSHOTS_SQL = "CREATE TABLE IF NOT EXISTS `obd_snapshots` (`id` TEXT NOT NULL, `vehicle_id` TEXT NOT NULL, `at` TEXT NOT NULL, " +
        "`readings` TEXT NOT NULL, `created_at` TEXT NOT NULL, `updated_at` TEXT NOT NULL, `deleted_at` TEXT, `dirty` INTEGER NOT NULL, PRIMARY KEY(`id`))"
}

@Dao
interface DiagDao {
    @Query("SELECT * FROM diag_codes WHERE vehicle_id = :vehicleId AND deleted_at IS NULL ORDER BY first_seen DESC")
    fun observeCodes(vehicleId: String): Flow<List<DiagCode>>

    @Query("SELECT * FROM diag_codes WHERE cleared_at IS NULL AND deleted_at IS NULL")
    fun observeOpenAll(): Flow<List<DiagCode>>

    @Query("SELECT * FROM diag_codes WHERE vehicle_id = :vehicleId AND cleared_at IS NULL AND deleted_at IS NULL")
    suspend fun openCodes(vehicleId: String): List<DiagCode>

    @Query("SELECT * FROM diag_codes WHERE vehicle_id = :vehicleId AND deleted_at IS NULL")
    suspend fun codes(vehicleId: String): List<DiagCode>

    /** Sync only: saves the record exactly as given.  Changes made on the phone go through [upsertCode]. */
    @Upsert suspend fun putCode(c: DiagCode)

    /** A change made on the phone: marked to send to the computer. */
    suspend fun upsertCode(c: DiagCode) = putCode(c.copy(updated_at = nowIso(), dirty = true))

    @Query("UPDATE diag_codes SET in_history = 1, updated_at = :now, dirty = 1 WHERE vehicle_id = :vehicleId AND cleared_at IS NULL AND deleted_at IS NULL AND in_history = 0")
    suspend fun addOpenToHistoryAt(vehicleId: String, now: String)

    suspend fun addOpenToHistory(vehicleId: String) = addOpenToHistoryAt(vehicleId, nowIso())

    @Query("SELECT * FROM diag_codes WHERE id = :id") suspend fun code(id: String): DiagCode?
    @Query("SELECT * FROM diag_codes WHERE dirty = 1") suspend fun dirtyCodes(): List<DiagCode>
    @Query("DELETE FROM diag_codes WHERE id = :id") suspend fun removeCode(id: String)
    @Query("UPDATE diag_codes SET dirty = 1") suspend fun markCodesDirty()

    @Query("SELECT * FROM diag_events WHERE vehicle_id = :vehicleId AND deleted_at IS NULL ORDER BY at DESC")
    fun observeEvents(vehicleId: String): Flow<List<DiagEvent>>

    @Upsert suspend fun putEvent(e: DiagEvent)
    suspend fun upsertEvent(e: DiagEvent) = putEvent(e.copy(updated_at = nowIso(), dirty = true))
    @Query("SELECT * FROM diag_events WHERE id = :id") suspend fun event(id: String): DiagEvent?
    @Query("SELECT * FROM diag_events WHERE dirty = 1") suspend fun dirtyEvents(): List<DiagEvent>
    @Query("DELETE FROM diag_events WHERE id = :id") suspend fun removeEvent(id: String)
    @Query("UPDATE diag_events SET dirty = 1") suspend fun markEventsDirty()

    @Upsert suspend fun putSnapshot(s: ObdSnapshot)
    @Query("SELECT * FROM obd_snapshots WHERE id = :id") suspend fun snapshot(id: String): ObdSnapshot?
    @Query("SELECT * FROM obd_snapshots WHERE dirty = 1 ORDER BY at LIMIT :limit") suspend fun dirtySnapshots(limit: Int = 2000): List<ObdSnapshot>
    @Query("DELETE FROM obd_snapshots WHERE id = :id") suspend fun removeSnapshot(id: String)
    @Query("UPDATE obd_snapshots SET dirty = 1") suspend fun markSnapshotsDirty()

    @Query("SELECT * FROM obd_snapshots WHERE vehicle_id = :vehicleId AND deleted_at IS NULL ORDER BY at")
    fun observeSnapshots(vehicleId: String): Flow<List<ObdSnapshot>>

    /** Every saved value of a vehicle, oldest first (Frodo's charts). */
    fun observeTelemetry(vehicleId: String): Flow<List<Telemetry>> = observeSnapshots(vehicleId).map { l -> l.flatMap { it.values() } }

    /** Every reading of a vehicle summed up (Sauron), worked out in the background: a season of driving is hundreds of thousands of values. */
    fun observeReadings(vehicleId: String): Flow<List<ReadingSummary>> =
        observeSnapshots(vehicleId).conflate().map { ReadingSummary.of(it) }.flowOn(kotlinx.coroutines.Dispatchers.Default)

    /** What the readings say about the parts (HealthSigns), worked out in the background like [observeReadings]. */
    fun observeHealth(vehicleId: String): Flow<Map<String, List<HealthPoint>>> = observeSnapshots(vehicleId).conflate()
        .map { l -> HealthSigns.points(l.asSequence().mapNotNull { s -> isoMillis(s.at)?.let { at -> at to s.values().associate { it.key to it.value } } }) }
        .flowOn(kotlinx.coroutines.Dispatchers.Default)

    /** Every drive, newest first, worked out in the background like [observeReadings]. */
    fun observeTrips(vehicleId: String): Flow<List<com.ratchetwrench.app.domain.obd.DriveTrip>> = observeSnapshots(vehicleId).conflate()
        .map { l -> com.ratchetwrench.app.domain.obd.Trips.of(l.mapNotNull { s -> isoMillis(s.at)?.let { at -> at to s.values().associate { it.key to it.value } } }) }
        .flowOn(kotlinx.coroutines.Dispatchers.Default)

    /** When the oldest saved snapshot was taken: the start of recording. */
    @Query("SELECT MIN(at) FROM obd_snapshots WHERE vehicle_id = :vehicleId AND deleted_at IS NULL")
    fun observeRecordingSince(vehicleId: String): Flow<String?>

    @Query("SELECT COUNT(*) FROM obd_snapshots WHERE vehicle_id = :vehicleId AND deleted_at IS NULL")
    suspend fun snapshotCount(vehicleId: String): Int

    @Query("SELECT * FROM obd_snapshots WHERE vehicle_id = :vehicleId AND deleted_at IS NULL ORDER BY at") suspend fun snapshots(vehicleId: String): List<ObdSnapshot>
    @Query("SELECT * FROM drive_stats WHERE vehicle_id = :vehicleId ORDER BY start") suspend fun savedDrives(vehicleId: String): List<SavedDrive>
    @Query("SELECT * FROM drive_stats WHERE vehicle_id = :vehicleId ORDER BY start") fun observeSavedDrives(vehicleId: String): Flow<List<SavedDrive>>
    @Upsert suspend fun putDrives(l: List<SavedDrive>)

    /** Sums up every finished drive that has no summary yet. */
    suspend fun summarizeDrives(vehicleId: String, now: Long = System.currentTimeMillis()) {
        val drives = com.ratchetwrench.app.domain.obd.ReadingHistory.split(snapshots(vehicleId).moments()).map { DriveStat.of(it) }
        val new = DriveStat.missing(savedDrives(vehicleId).map { it.stat() }, drives, now)
        if (new.isNotEmpty()) putDrives(new.map { SavedDrive(vehicle_id = vehicleId, start = it.from, finish = it.to, vehicle_km = it.vehicleKm, trip_km = it.tripKm, readings = it.encode()) })
    }

    /** Keep the newest [keep] snapshots of a vehicle on the phone (the computer keeps every one it was sent). */
    @Query("DELETE FROM obd_snapshots WHERE vehicle_id = :vehicleId AND id NOT IN (SELECT id FROM obd_snapshots WHERE vehicle_id = :vehicleId ORDER BY at DESC LIMIT :keep)")
    suspend fun trimSnapshots(vehicleId: String, keep: Int)
}
