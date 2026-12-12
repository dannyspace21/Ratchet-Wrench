// Diagnostics.kt — what Pulse (issue #21, D141) keeps: trouble codes, each time codes were cleared, and saved readings for Frodo.
// These tables live ON THE PHONE only (like the adapter itself): nothing here is sent to the computer, so Pulse needs no server change
// and works the same in phone-only mode.  Database version 8 only ADDS these three tables.
package com.ratchetwrench.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * One trouble code on one vehicle, from the first time it was read until it is cleared (by you, or because the car stopped reporting it).
 * [status] is the list it was last seen in: stored | pending | permanent.  [freeze] = "rpm=2140;coolant=91" (metric values, see Pids).
 * [in_history] = shown under History > Diagnostics ("Add to History", or saved automatically before Clear Codes).
 */
@Entity(tableName = "diag_codes", indices = [Index("vehicle_id")])
data class DiagCode(
    @PrimaryKey val id: String = newId(),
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
) {
    val open get() = cleared_at == null
    fun freezeValues(): Map<String, Double> = freeze.split(';').mapNotNull { kv ->
        val i = kv.indexOf('='); if (i <= 0) null else kv.substring(0, i) to (kv.substring(i + 1).toDoubleOrNull() ?: return@mapNotNull null)
    }.toMap()
}

/** "Codes cleared": when, which codes, and the mileage then. */
@Entity(tableName = "diag_events", indices = [Index("vehicle_id")])
data class DiagEvent(
    @PrimaryKey val id: String = newId(),
    val vehicle_id: String,
    val at: String,
    val kind: String = "cleared",
    val codes: String,
    val mileage: Int? = null,
)

/** One saved reading (metric value; see Pids) for Frodo's charts.  Saved about once a minute while connected; the newest 20,000 per vehicle are kept. */
@Entity(tableName = "telemetry", indices = [Index(value = ["vehicle_id", "at"])])
data class Telemetry(
    @PrimaryKey(autoGenerate = true) val n: Long = 0,
    val vehicle_id: String,
    val at: Long,
    val key: String,
    val value: Double,
)

@Dao
interface DiagDao {
    @Query("SELECT * FROM diag_codes WHERE vehicle_id = :vehicleId ORDER BY first_seen DESC")
    fun observeCodes(vehicleId: String): Flow<List<DiagCode>>

    @Query("SELECT * FROM diag_codes WHERE cleared_at IS NULL")
    fun observeOpenAll(): Flow<List<DiagCode>>

    @Query("SELECT * FROM diag_codes WHERE vehicle_id = :vehicleId AND cleared_at IS NULL")
    suspend fun openCodes(vehicleId: String): List<DiagCode>

    @Query("SELECT * FROM diag_codes WHERE vehicle_id = :vehicleId")
    suspend fun codes(vehicleId: String): List<DiagCode>

    @Upsert suspend fun upsertCode(c: DiagCode)

    @Query("UPDATE diag_codes SET in_history = 1 WHERE vehicle_id = :vehicleId AND cleared_at IS NULL")
    suspend fun addOpenToHistory(vehicleId: String)

    @Query("SELECT * FROM diag_events WHERE vehicle_id = :vehicleId ORDER BY at DESC")
    fun observeEvents(vehicleId: String): Flow<List<DiagEvent>>

    @Upsert suspend fun upsertEvent(e: DiagEvent)

    @androidx.room.Insert suspend fun addTelemetry(rows: List<Telemetry>)

    @Query("SELECT * FROM telemetry WHERE vehicle_id = :vehicleId ORDER BY at")
    fun observeTelemetry(vehicleId: String): Flow<List<Telemetry>>

    @Query("SELECT COUNT(*) FROM telemetry WHERE vehicle_id = :vehicleId")
    suspend fun telemetryCount(vehicleId: String): Int

    /** Keep the newest [keep] readings of a vehicle. */
    @Query("DELETE FROM telemetry WHERE vehicle_id = :vehicleId AND n NOT IN (SELECT n FROM telemetry WHERE vehicle_id = :vehicleId ORDER BY at DESC LIMIT :keep)")
    suspend fun trimTelemetry(vehicleId: String, keep: Int)
}
