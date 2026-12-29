// SecureStore.kt — where the app keeps its settings and your login token.
//
// The login token is ENCRYPTED before it is written to storage:
//   * an AES-256 key is created inside the Android Keystore (on most phones a
//     hardware security chip).  The key can never be read out of it — not
//     even by this app — it can only be asked to encrypt/decrypt.
//   * the token is encrypted with AES-GCM (which also detects tampering).
// So copying the app's files off the phone does not reveal the token.
// App data is also excluded from Android backups (see AndroidManifest.xml).
package com.ratchetwrench.app.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecureStore(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("rw_prefs", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_ALIAS = "ratchet_wrench_token_key"
        private const val TRANSFORM = "AES/GCM/NoPadding"

        /** Tests only: the build machine has no Android Keystore, so a
         *  test can hold the token here instead.  Never set by the app. */
        @androidx.annotation.VisibleForTesting
        @Volatile internal var tokenForTests: String? = null

        /** Wait until every saved setting is on disk (commit() runs after the queued apply() writes).  Before an update
         *  installs, which stops the app without the usual pause that writes them. */
        fun flushToDisk(context: Context) {
            for (name in listOf("rw_prefs", "manual-viewer", "rw_updates"))
                context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().commit()
        }
    }

    /** Get (or create on first use) the Keystore key. */
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    /** The login token (decrypted), or null when signed out. */
    var token: String?
        get() {
            tokenForTests?.let { return it }
            val stored = prefs.getString("token_enc", null) ?: return null
            return try {
                val bytes = Base64.decode(stored, Base64.NO_WRAP)
                val iv = bytes.copyOfRange(0, 12)
                val cipher = Cipher.getInstance(TRANSFORM)
                cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
                String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
            } catch (e: Exception) {
                null // key lost or data tampered with: treat as signed out
            }
        }
        set(value) {
            if (tokenForTests != null) { tokenForTests = value; return }
            if (value == null) {
                prefs.edit().remove("token_enc").apply()
                return
            }
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val out = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            prefs.edit().putString("token_enc", Base64.encodeToString(out, Base64.NO_WRAP)).apply()
        }

    /**
     * How the app is used:
     *   ""        not chosen yet (shows the welcome screen)
     *   "local"   phone only — no server, nothing leaves the phone
     *   "server"  connected to the desktop app or a home server (syncs)
     */
    var mode: String
        get() = prefs.getString("mode", "") ?: ""
        set(v) = prefs.edit().putString("mode", v).apply()

    /** First-run walkthrough: set on a brand-new install, cleared once it has been seen or skipped. */
    var walkthroughPending: Boolean
        get() = prefs.getBoolean("walk_pending", false)
        set(v) = prefs.edit().putBoolean("walk_pending", v).apply()

    /** A new install shows the "in active development" note in the Garage once, after the walkthrough (D161). */
    var devNotePending: Boolean
        get() = prefs.getBoolean("dev_note_pending", false)
        set(v) = prefs.edit().putBoolean("dev_note_pending", v).apply()

    /** Google Play build: the user has answered "Send crash reports?" (D156).  The answer itself is kept by Crashlytics. */
    var crashReportsAsked: Boolean
        get() = prefs.getBoolean("crash_asked", false)
        set(v) = prefs.edit().putBoolean("crash_asked", v).apply()

    /** Google Play build: crash reports are switched on (mirrors what was last given to Crashlytics). */
    var crashReportsOn: Boolean
        get() = prefs.getBoolean("crash_on", false)
        set(v) = prefs.edit().putBoolean("crash_on", v).apply()

    /** The vehicle tour runs the first time a vehicle is opened on a new install. */
    var vehicleTourPending: Boolean
        get() = prefs.getBoolean("vtour_pending", false)
        set(v) = prefs.edit().putBoolean("vtour_pending", v).apply()

    /** Setup-list rows ticked by hand, per vehicle (this phone only). */
    fun setupTicks(vehicleId: String): Set<String> = prefs.getStringSet("setup_$vehicleId", emptySet()) ?: emptySet()
    fun setSetupTicks(vehicleId: String, v: Set<String>) = prefs.edit().putStringSet("setup_$vehicleId", v.toSet()).apply()

    /** "Hide" on the setup list in More, per vehicle (this phone only). */
    fun setupHidden(vehicleId: String): Boolean = prefs.getBoolean("setup_hidden_$vehicleId", false)
    fun setSetupHidden(vehicleId: String, v: Boolean) = prefs.edit().putBoolean("setup_hidden_$vehicleId", v).apply()

    /** Server address, e.g. https://garage.tailnet-name.ts.net */
    var serverUrl: String
        get() = prefs.getString("server_url", "") ?: ""
        set(v) = prefs.edit().putString("server_url", v.trim().trimEnd('/')).apply()

    var username: String
        get() = prefs.getString("username", "") ?: ""
        set(v) = prefs.edit().putString("username", v).apply()

    /** Allow plain http:// — ONLY to a home-network address.  Off by default. */
    var allowHttpLocal: Boolean
        get() = prefs.getBoolean("allow_http_local", false)
        set(v) = prefs.edit().putBoolean("allow_http_local", v).apply()

    /** Light / Dark / System */
    var theme: String
        get() = prefs.getString("theme", "system") ?: "system"
        set(v) = prefs.edit().putString("theme", v).apply()

    var distanceUnit: String
        get() = prefs.getString("distance_unit", "mi") ?: "mi"
        set(v) = prefs.edit().putString("distance_unit", v).apply()

    var currency: String
        get() = prefs.getString("currency", "USD") ?: "USD"
        set(v) = prefs.edit().putString("currency", v).apply()

    /** Asked once for notification permission at start-up (Android 13+). */
    var notifyAsked: Boolean
        get() = prefs.getBoolean("notify_asked", false)
        set(v) = prefs.edit().putBoolean("notify_asked", v).apply()

    var notificationsEnabled: Boolean
        get() = prefs.getBoolean("notify", true)
        set(v) = prefs.edit().putBoolean("notify", v).apply()

    /** Can the server do AI vision for stickers? (from /api/auth/me) */
    var serverAiVision: Boolean
        get() = prefs.getBoolean("server_ai", false)
        set(v) = prefs.edit().putBoolean("server_ai", v).apply()

    /** One full send of everything on this phone has reached the server (D174).  Phones connected before 2.5.17 could
     *  have records the server never got (D169); the first sync after updating sends them all once.  v2 (D178): a server before
     *  2.5.20 refused cars with photos and the phone dropped them, so 2.5.19 sends everything once more. */
    var fullSendDone: Boolean
        get() = prefs.getBoolean("full_send_v2", false)
        set(v) = prefs.edit().putBoolean("full_send_v2", v).apply()

    /** Sync bookmark: the server's next_since from the last pull. */
    var lastSince: String?
        get() = prefs.getString("last_since", null)
        set(v) = prefs.edit().putString("last_since", v).apply()

    /** Smart Shopping (this phone only, never synced): on/off, retailers turned off, preferred retailer. */
    var shoppingEnabled: Boolean
        get() = prefs.getBoolean("shop_enabled", true)
        set(v) = prefs.edit().putBoolean("shop_enabled", v).apply()
    var shoppingDisabled: Set<String>
        get() = prefs.getStringSet("shop_disabled", emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet("shop_disabled", v.toSet()).apply()
    /** Affiliate links allowed on this phone (only matters if an approved program is set up). */
    var shoppingAffiliate: Boolean
        get() = prefs.getBoolean("shop_affiliate", true)
        set(v) = prefs.edit().putBoolean("shop_affiliate", v).apply()

    /** The services on Add Service's Quick Log row (catalog type keys, comma separated); empty means the usual five (issue #81). */
    var quickServices: List<String>
        get() = (prefs.getString("quick_services", "") ?: "").split(',').filter { it.isNotBlank() }
        set(v) = prefs.edit().putString("quick_services", v.joinToString(",")).apply()

    /** The Quick Log row was changed here and the computer hasn't been told yet. */
    var quickDirty: Boolean
        get() = prefs.getBoolean("quick_services_dirty", false)
        set(v) = prefs.edit().putBoolean("quick_services_dirty", v).apply()

    /** "Prepared by" on the complete report's cover; empty = the line is left out (issue #86). Shared with the account. */
    var reportName: String
        get() = prefs.getString("report_name", "") ?: ""
        set(v) = prefs.edit().putString("report_name", v).apply()

    /** The name was changed here and the computer hasn't been told yet. */
    var reportNameDirty: Boolean
        get() = prefs.getBoolean("report_name_dirty", false)
        set(v) = prefs.edit().putBoolean("report_name_dirty", v).apply()

    /** Shop labor rate per hour in cents (D143): "a shop would charge" and "you saved" for DIY hours.  null = not set. Shared with the account. */
    var shopRateCents: Int?
        get() = prefs.getInt("shop_rate_cents", -1).takeIf { it >= 0 }
        set(v) { prefs.edit().putInt("shop_rate_cents", v ?: -1).commit() }  // on disk at once: it must survive an app update

    /** The rate was changed here and the computer hasn't been told yet. */
    var shopRateDirty: Boolean
        get() = prefs.getBoolean("shop_rate_dirty", false)
        set(v) = prefs.edit().putBoolean("shop_rate_dirty", v).apply()

    var shoppingPreferred: String?
        get() = prefs.getString("shop_preferred", null)
        set(v) = prefs.edit().putString("shop_preferred", v).apply()

    /** The app version whose "What's new" notes were last shown (versionCode). */
    /** A random id for this install, sent with bug reports so the relay can limit them per phone.  Not tied to the person. */
    val reportClientId: String
        get() = prefs.getString("report_client_id", null) ?: java.util.UUID.randomUUID().toString().replace("-", "")
            .also { prefs.edit().putString("report_client_id", it).apply() }

    /** When bug reports were last sent from this phone (ms), for the rate limit. */
    var bugReportTimes: List<Long>
        get() = (prefs.getString("bug_reports", "") ?: "").split(',').mapNotNull { it.toLongOrNull() }
        set(v) = prefs.edit().putString("bug_reports", v.takeLast(20).joinToString(",")).apply()

    /** Record classes the connected server understands (comma-separated; empty = not known yet).  See Api.serverEntryKinds. */
    var serverEntryKinds: String
        get() = prefs.getString("server_entry_kinds", "") ?: ""
        set(v) = prefs.edit().putString("server_entry_kinds", v).apply()

    /** Classes this phone may offer/sync: all of them, unless a connected server is known to be older. */
    fun usableEntryKinds(): List<String> {
        val known = serverEntryKinds.split(',').filter { it.isNotBlank() }
        return if (mode == "server" && known.isNotEmpty()) com.ratchetwrench.app.domain.Kinds.ORDER.filter { it in known } else com.ratchetwrench.app.domain.Kinds.ORDER
    }

    /** Newer record details the connected server understands (comma-separated; "none" = an older server; empty = not known yet). */
    var serverFeatures: String
        get() = prefs.getString("server_features", "") ?: ""
        set(v) = prefs.edit().putString("server_features", v).apply()

    /** Does the connected server understand this feature ("itemized_costs", "entry_parts")?  Not known yet = assume yes. */
    fun serverHas(feature: String): Boolean {
        if (mode != "server") return true
        val known = serverFeatures
        return known.isEmpty() || feature in known.split(',')
    }

    /** "Review my old entries" (issue #18): records the owner chose to keep as they are (never proposed again; this phone only). */
    var reviewDismissed: Set<String>
        get() = prefs.getStringSet("review_dismissed", emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet("review_dismissed", v.toSet()).apply()

    var notesSeenCode: Int
        get() = prefs.getInt("notes_seen", 0)
        set(v) = prefs.edit().putInt("notes_seen", v).apply()

    /** Why the last sync failed (plain English), or null after a good sync. */
    var lastSyncError: String?
        get() = prefs.getString("last_sync_error", null)
        set(v) = prefs.edit().putString("last_sync_error", v).apply()

    var lastSyncOk: String?
        get() = prefs.getString("last_sync_ok", null)
        set(v) = prefs.edit().putString("last_sync_ok", v).apply()

    /** The last steps of saving a vehicle photo (issue #39), shown in a bug report's details so a lost photo can be traced. */
    var photoTrace: String?
        get() = prefs.getString("photo_trace", null)
        set(v) = prefs.edit().putString("photo_trace", v).apply()

    fun tracePhoto(msg: String) {
        val line = "${java.time.LocalTime.now().withNano(0)} $msg"
        photoTrace = ((photoTrace?.lines() ?: emptyList()) + line).takeLast(12).joinToString("\n")
    }

    /** Pulse's connection log (D196): when it connected, dropped and why, newest last.  On the phone, and in a bug report's details. */
    var obdLog: String
        get() = prefs.getString("obd_log", "") ?: ""
        set(v) = prefs.edit().putString("obd_log", v).apply()

    /** Pulse's last connection in numbers, one "Label: value" a line (Connection Logs). */
    var obdDetails: String
        get() = prefs.getString("obd_details", "") ?: ""
        set(v) = prefs.edit().putString("obd_details", v).apply()

    fun logObd(msg: String) {
        val line = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm:ss", java.util.Locale.US)) + " " + msg
        obdLog = (obdLog.lines().filter { it.isNotEmpty() } + line).takeLast(200).joinToString("\n")
    }

    /** Pulse (D141): the OBD-II adapter this phone uses ("demo" = the built-in demo adapter, for tests only), and which vehicle it is plugged into. */
    /** D208: the demo adapter can't be chosen any more; a phone that still uses it goes back to choosing its own. */
    fun dropDemoAdapter() { if (obdAddress == "demo") { obdAddress = ""; obdName = "" } }
    /** Ratchet Wrench Pro bought on this phone (Google Play build; set by the purchase check once Play Billing is in). */
    var proUnlocked: Boolean
        get() = prefs.getBoolean("pro_unlocked", false)
        set(v) { prefs.edit().putBoolean("pro_unlocked", v).commit() }
    var obdAddress: String
        get() = prefs.getString("obd_address", "") ?: ""
        set(v) = prefs.edit().putString("obd_address", v).apply()
    var obdName: String
        get() = prefs.getString("obd_name", "") ?: ""
        set(v) = prefs.edit().putString("obd_name", v).apply()
    var obdVehicle: String
        get() = prefs.getString("obd_vehicle", "") ?: ""
        set(v) = prefs.edit().putString("obd_vehicle", v).apply()
    /** Pulse: the mileage and the car's own distance counter at the same moment (MileageAnchor), one per vehicle. */
    fun obdMileageAnchor(vehicleId: String): String = prefs.getString("obd_miles_$vehicleId", "") ?: ""
    fun setObdMileageAnchor(vehicleId: String, v: String) = prefs.edit().putString("obd_miles_$vehicleId", v).apply()
    /** Pulse: the distance driven, from the speed, since the mileage last went up (SpeedMiles). */
    fun obdSpeedMiles(vehicleId: String): String = prefs.getString("obd_driven_$vehicleId", "") ?: ""
    fun setObdSpeedMiles(vehicleId: String, v: String) = prefs.edit().putString("obd_driven_$vehicleId", v).apply()
    /** Pulse: which of the manufacturer's sensors this vehicle answered (MakerScan). */
    fun obdFound(vehicleId: String): String = prefs.getString("obd_found_$vehicleId", "") ?: ""
    fun setObdFound(vehicleId: String, v: String) = prefs.edit().putString("obd_found_$vehicleId", v).apply()
    /** Pulse: the VIN the car gives, once the owner said it is this vehicle although the saved one differs. */
    fun obdVinOk(vehicleId: String): String = prefs.getString("obd_vin_ok_$vehicleId", "") ?: ""
    fun setObdVinOk(vehicleId: String, v: String) = prefs.edit().putString("obd_vin_ok_$vehicleId", v).apply()
    /** Pulse: how this vehicle's odometer is read, and whether it is trusted (OdometerFinder). */
    fun obdOdometer(vehicleId: String): String = prefs.getString("obd_odo_$vehicleId", "") ?: ""
    fun setObdOdometer(vehicleId: String, v: String) = prefs.edit().putString("obd_odo_$vehicleId", v).apply()
    /** Pulse: the History event for the clear that happened before Pulse first saw this car, or "-" once a later clear took its place. */
    fun obdFirstClear(vehicleId: String): String = prefs.getString("obd_first_clear_$vehicleId", "") ?: ""
    fun setObdFirstClear(vehicleId: String, v: String) = prefs.edit().putString("obd_first_clear_$vehicleId", v).apply()
    /** Pulse: the minutes a sensor moved most, one a day (SwingTrace). */
    fun obdSwings(vehicleId: String): String = prefs.getString("obd_swing_$vehicleId", "") ?: ""
    fun setObdSwings(vehicleId: String, v: String) = prefs.edit().putString("obd_swing_$vehicleId", v).apply()
    /** Pulse > Live > Tires (TireSetup): which sensor sits where, whether the owner checked them, and what was measured by hand. */
    fun obdTires(vehicleId: String): String = prefs.getString("obd_tires_$vehicleId", "") ?: ""
    fun setObdTires(vehicleId: String, v: String) = prefs.edit().putString("obd_tires_$vehicleId", v).apply()
    /** Pulse: the engine's layout ("V6") when the owner had to pick it (EngineShape). */
    fun obdEngine(vehicleId: String): String = prefs.getString("obd_engine_$vehicleId", "") ?: ""
    fun setObdEngine(vehicleId: String, v: String) = prefs.edit().putString("obd_engine_$vehicleId", v).apply()
    /** Pulse: the saved leak tests, newest first (LeakResult). */
    fun obdLeaks(vehicleId: String): String = prefs.getString("obd_leaks_$vehicleId", "") ?: ""
    fun setObdLeaks(vehicleId: String, v: String) = prefs.edit().putString("obd_leaks_$vehicleId", v).apply()
    /** Pulse > Trips: what a gallon or a litre of fuel costs, as typed; empty = not given, and no costs are shown. */
    var fuelPrice: String
        get() = prefs.getString("fuel_price", "") ?: ""
        set(v) = prefs.edit().putString("fuel_price", v).apply()
    /** Pulse: codes were cleared here, so the car's count of the distance since then is about to start again. */
    fun obdClearedHere(vehicleId: String) = prefs.getBoolean("obd_cleared_$vehicleId", false)
    fun setObdClearedHere(vehicleId: String, v: Boolean) = prefs.edit().putBoolean("obd_cleared_$vehicleId", v).apply()
    /** Pulse: the readings pinned to the top of the Live page, in order. */
    var obdPins: List<String>
        get() = (prefs.getString("obd_pins", null) ?: "now_econ,trip_km,atf_pan,clr_dist").split(',').filter { it.isNotEmpty() }
        set(v) = prefs.edit().putString("obd_pins", v.joinToString(",")).apply()

    /** When we last notified about each reminder (so we don't repeat). */
    fun lastNotified(reminderId: String): Long = prefs.getLong("notified_$reminderId", 0)
    fun setLastNotified(reminderId: String, whenMs: Long) = prefs.edit().putLong("notified_$reminderId", whenMs).apply()

    /** Forget everything except the server address and theme (data is wiped separately). */
    fun signOut() {
        val keep = serverUrl to theme
        val seen = notesSeenCode
        prefs.edit().clear().apply()
        serverUrl = keep.first
        theme = keep.second
        notesSeenCode = seen // don't show "What's new" again after signing out
    }

    /** Stop syncing but keep using the app on this phone with the same data. */
    fun disconnectKeepData() {
        token = null
        lastSince = null
        serverAiVision = false
        mode = "local"
    }
}
