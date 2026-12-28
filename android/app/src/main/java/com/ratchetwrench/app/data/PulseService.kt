// PulseService.kt — keeps Pulse recording with the app closed (D191).
//
//  * While the adapter is connected, Android wants a notification to keep the app running; it is silent and has one button, Stop.
//  * It keeps the phone's processor awake meanwhile: with the screen off it would doze between two readings (D196).
//  * Connecting again after a drop is Pulse's own job; the notification follows along.
//  * Only in the direct build: the service isn't in the Google Play build's manifest, where Pulse is "coming soon".
//  * Never started for the demo adapter: nothing is being recorded.
package com.ratchetwrench.app.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.ratchetwrench.app.MainActivity
import com.ratchetwrench.app.R
import com.ratchetwrench.app.ui.Pro
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PulseService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var following = false
    private var awake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    // The type is in the direct build's manifest; the Play build doesn't have this service at all.
    @android.annotation.SuppressLint("ForegroundServiceType")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try { startForeground(NOTIFICATION, notification("Connecting…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) }
        catch (e: RuntimeException) { stopSelf(); return START_NOT_STICKY }   // Nearby devices was taken away
        running = true
        if (awake == null) awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RatchetWrench:pulse").apply { setReferenceCounted(false); acquire(AWAKE_MS) }
        val vehicle = intent?.getStringExtra(CONNECT)
        if (vehicle != null && Pulse.state.value.phase !in listOf("on", "connecting")) Pulse.connect(this, vehicle)
        follow()
        return START_NOT_STICKY
    }

    private fun follow() {
        if (following) return
        following = true
        scope.launch {
            var wasOn = false
            Pulse.state.map { it.phase to it.vehicleId }.distinctUntilChanged().collectLatest { (phase, vehicle) ->
                when (phase) {
                    "connecting" -> show(if (wasOn) "Reconnecting…" else "Connecting…")
                    "on" -> { wasOn = true; show("Recording ${name(vehicle)}") }
                    // connecting again passes through "off" for a moment
                    else -> { delay(1_500); stopSelf() }
                }
            }
        }
    }

    private suspend fun name(vehicleId: String?): String = withContext(Dispatchers.IO) { vehicleId?.let { AppDatabase.get(this@PulseService).vehicles().get(it)?.displayName() } ?: "your car" }

    private fun show(text: String) = getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(text))

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, NOTIFICATION, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_ui_pulse).setContentTitle("Pulse").setContentText(text)
            .setContentIntent(open).setOngoing(true).setSilent(true).setShowWhen(false).setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(R.drawable.ic_ui_stop, "Stop", PulseWidgets.stop(this)).build()
    }

    override fun onDestroy() { running = false; awake?.let { if (it.isHeld) it.release() }; scope.cancel(); super.onDestroy() }

    companion object {
        const val CHANNEL = "pulse_recording"
        const val CONNECT = "connect"
        private const val NOTIFICATION = 7191
        private const val AWAKE_MS = 12 * 3_600_000L   // longer than any drive; let go as soon as the recording stops
        @Volatile private var running = false

        fun createChannel(context: Context) {
            if (Pro.pulseSoon) return
            val channel = NotificationChannel(CHANNEL, context.getString(R.string.channel_pulse), NotificationManager.IMPORTANCE_LOW)
            channel.description = context.getString(R.string.channel_pulse_desc)
            channel.setShowBadge(false)
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        /** Called when a connection starts, from the app or a widget. */
        fun keepAlive(context: Context, address: String) {
            if (running || address == "demo" || Pro.pulseSoon || !Pulse.hasPermission(context)) return
            // Android refuses when the app isn't on the screen; the connection still runs for as long as the app does.
            runCatching { ContextCompat.startForegroundService(context, Intent(context, PulseService::class.java)) }
        }
    }
}
