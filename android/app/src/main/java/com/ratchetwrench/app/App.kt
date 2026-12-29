// App.kt — the app's starting points.
//
//  RatchetApp   — runs once when the app process starts: creates the
//                 notification channel and schedules background sync and
//                 the offline reminder check.
//  MainActivity — the single screen container; all screens are Jetpack
//                 Compose functions shown inside it (see ui/Navigation.kt).
package com.ratchetwrench.app

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.ratchetwrench.app.sync.PulseCheckWorker
import com.ratchetwrench.app.sync.ReminderWorker
import com.ratchetwrench.app.sync.SyncWorker
import com.ratchetwrench.app.ui.AppRoot

open class RatchetApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        ReminderWorker.createChannel(this)
        ReminderWorker.schedule(this)
        SyncWorker.schedulePeriodic(this)
        com.ratchetwrench.app.data.SecureStore(this).dropDemoAdapter()
        PulseCheckWorker.createChannel(this)
        PulseCheckWorker.schedule(this)
        com.ratchetwrench.app.data.PulseService.createChannel(this)
        com.ratchetwrench.app.data.PulseWidgets.follow(this)
    }
}

/**
 * If the app ever crashes, the error details are saved ON THE PHONE
 * (never sent anywhere).  The next time you open the app it offers to copy
 * them, so you can share the exact error when reporting a problem.
 */
object CrashLog {
    private const val FILE = "last_crash.txt"

    fun install(app: Application) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val text = "Ratchet Wrench ${BuildConfig.VERSION_NAME} (Android ${android.os.Build.VERSION.RELEASE}, " +
                    "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL})\n\n" + error.stackTraceToString().take(20_000)
                java.io.File(app.filesDir, FILE).writeText(text)
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun read(context: android.content.Context): String? =
        java.io.File(context.filesDir, FILE).takeIf { it.isFile }?.readText()

    fun clear(context: android.content.Context) {
        java.io.File(context.filesDir, FILE).delete()
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        takeOpen(intent)
        setContent { AppRoot() }
    }

    /** Each time the app comes to the front, the Play build asks Google Play whether Pro was bought (restores it after a reinstall; D165). */
    override fun onResume() {
        super.onResume()
        ProBilling.refresh(this)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        takeOpen(intent)
    }

    /** A "New trouble code" notification opens that vehicle's Trouble codes; a widget opens Clear Codes, the adapter's setup or Pulse. */
    private fun takeOpen(intent: android.content.Intent?) {
        intent?.getStringExtra("open_codes")?.let { PendingOpen.route.value = "codes/$it"; intent.removeExtra("open_codes") }
        // the time makes every tap a new one, also when that screen is already open
        intent?.getStringExtra("clear_codes")?.let { PendingOpen.route.value = "codes/$it?clear=${System.currentTimeMillis()}"; intent.removeExtra("clear_codes") }
        when (intent?.getStringExtra("open_route")) {
            "adapter" -> PendingOpen.route.value = "obd-adapter"
            "pulse" -> com.ratchetwrench.app.data.SecureStore(this).obdVehicle.takeIf { it.isNotEmpty() }?.let { com.ratchetwrench.app.ui.screens.VehicleTabRequest.tab = "Pulse"; PendingOpen.route.value = "vehicle/$it" }
        }
        intent?.removeExtra("open_route")
    }
}

/** A screen to open once the app is showing (from a notification). */
object PendingOpen { val route = androidx.compose.runtime.mutableStateOf<String?>(null) }
