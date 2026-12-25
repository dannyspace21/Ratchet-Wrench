// PulseWidgets.kt — the two home screen widgets (D191): 1 by 4 and 1 by 1, each exactly one row high in every state.
//
//  * Tap the round button (or the small widget) to connect and record; tap again to stop.
//  * While recording, the wide one shows trip miles, average mpg and coolant (red when the engine is overheating).
//  * With the check engine light on, both offer to clear it.  That opens the app's own Clear Codes, with its engine-off check.
package com.ratchetwrench.app.data

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.ratchetwrench.app.MainActivity
import com.ratchetwrench.app.R
import com.ratchetwrench.app.domain.obd.Pid
import com.ratchetwrench.app.domain.obd.Pids
import com.ratchetwrench.app.domain.obd.Trips
import com.ratchetwrench.app.ui.Pro
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

/** What a widget shows.  Pure data, so it is only sent to the home screen when something changed. */
data class WidgetFace(val mode: String, val title: String = "", val sub: String = "", val trip: String = "—", val average: String = "—", val coolant: String = "—",
                      val hot: Boolean = false, val vehicleId: String = "") {
    companion object {
        /** setup (no adapter chosen, or not allowed) | off | connecting | on | code. */
        fun of(state: Pulse.State, live: Map<String, Double>, hot: Boolean, light: Boolean, code: DiagCode?, v: Vehicle?, ready: Boolean): WidgetFace {
            val name = v?.displayName().orEmpty()
            if (!ready || v == null) return WidgetFace("setup", "Set up Pulse", "Choose your OBD-II adapter")
            if (state.vehicleId != v.id) return WidgetFace("off", "Tap to connect", name, vehicleId = v.id)
            fun text(p: Pid?, key: String) = live[key]?.let { x -> p?.let { Pids.text(it, x, v.mileage_unit) } } ?: "—"
            return when (state.phase) {
                "connecting" -> WidgetFace("connecting", "Connecting…", name, vehicleId = v.id)
                "on" -> if (light) WidgetFace("code", "Clear check engine light", code?.let { "${it.code} · ${it.description}" } ?: name, vehicleId = v.id)
                    else WidgetFace("on", trip = text(Trips.PIDS.find { it.key == Trips.DISTANCE }, Trips.DISTANCE), average = text(Trips.PIDS.find { it.key == Trips.AVERAGE }, Trips.AVERAGE),
                        coolant = text(Pids.byKey["coolant"], "coolant"), hot = hot, vehicleId = v.id)
                "error" -> WidgetFace("off", "Tap to connect", if (state.carOff) "The car is off" else "Couldn't reach the adapter", vehicleId = v.id)
                else -> WidgetFace("off", "Tap to connect", name, vehicleId = v.id)
            }
        }
    }
}

open class PulseWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context)

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == PulseWidgets.STOP) { Pulse.disconnect(); refresh(context) }
    }

    private fun refresh(context: Context) {
        val done = goAsync()
        CoroutineScope(Dispatchers.Default).launch { try { PulseWidgets.show(context.applicationContext, force = true) } finally { done?.finish() } }
    }
}

/** The 1 by 1. */
class PulseWidgetSmall : PulseWidget()

object PulseWidgets {
    const val STOP = "com.ratchetwrench.app.PULSE_STOP"
    private var job: Job? = null
    @Volatile private var last: WidgetFace? = null

    /** Follow Pulse for as long as the app runs: at most one change every two seconds. */
    fun follow(context: Context) {
        if (Pro.pulseSoon) return
        val app = context.applicationContext
        job?.cancel()
        job = CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            combine(Pulse.state, Pulse.live, Pulse.light) { _, _, _ -> }.conflate().collect { runCatching { show(app) }; delay(2_000) }
        }
    }

    private fun ids(context: Context, type: Class<*>): IntArray = AppWidgetManager.getInstance(context)?.getAppWidgetIds(ComponentName(context, type)) ?: IntArray(0)

    suspend fun show(context: Context, force: Boolean = false) {
        val wide = ids(context, PulseWidget::class.java); val small = ids(context, PulseWidgetSmall::class.java)
        if (wide.isEmpty() && small.isEmpty()) { last = null; return }
        val f = face(context)
        if (f == last && !force) return
        last = f
        val manager = AppWidgetManager.getInstance(context)
        if (wide.isNotEmpty()) manager.updateAppWidget(wide, wide(context, f))
        if (small.isNotEmpty()) manager.updateAppWidget(small, small(context, f))
    }

    private suspend fun face(context: Context): WidgetFace {
        val store = SecureStore(context); val db = AppDatabase.get(context); val state = Pulse.state.value
        val id = (if (state.phase == "off") null else state.vehicleId) ?: store.obdVehicle
        val v = if (id.isEmpty()) null else db.vehicles().get(id)
        val light = Pulse.light.value
        val code = if (light && v != null) db.diag().openCodes(v.id).sortedBy { listOf("stored", "permanent", "pending").indexOf(it.status) }.firstOrNull() else null
        return WidgetFace.of(state, Pulse.live.value, Pulse.alerts.value.any { it.reading == "coolant" }, light, code, v, store.obdAddress.isNotEmpty() && Pulse.hasPermission(context))
    }

    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    fun stop(context: Context): PendingIntent = PendingIntent.getBroadcast(context, 1, Intent(context, PulseWidget::class.java).setAction(STOP), FLAGS)

    private fun open(context: Context, request: Int, extra: String, value: String): PendingIntent = PendingIntent.getActivity(context, request,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(extra, value), FLAGS)

    /** The main button: connect, stop, or finish the setup in the app. */
    private fun main(context: Context, f: WidgetFace): PendingIntent = when (f.mode) {
        "setup" -> open(context, 2, "open_route", "adapter")
        "off" -> PendingIntent.getForegroundService(context, 3, Intent(context, PulseService::class.java).putExtra(PulseService.CONNECT, f.vehicleId), FLAGS)
        else -> stop(context)
    }

    private fun says(f: WidgetFace) = when (f.mode) { "setup" -> "Set up Pulse"; "off" -> "Connect and record"; "connecting" -> "Connecting. Tap to cancel"; else -> "Stop recording" }

    private fun RemoteViews.only(shown: Int, vararg of: Int) = of.forEach { setViewVisibility(it, if (it == shown) View.VISIBLE else View.GONE) }

    internal fun wide(context: Context, f: WidgetFace) = RemoteViews(context.packageName, R.layout.widget_pulse_wide).apply {
        only(when (f.mode) { "on" -> R.id.widget_values; "code" -> R.id.widget_code; else -> R.id.widget_text }, R.id.widget_values, R.id.widget_code, R.id.widget_text)
        only(when (f.mode) { "on", "code" -> R.id.widget_stop; "connecting" -> R.id.widget_wait; else -> R.id.widget_go }, R.id.widget_stop, R.id.widget_wait, R.id.widget_go)
        setTextViewText(R.id.widget_title, f.title); setTextViewText(R.id.widget_sub, f.sub)
        setTextViewText(R.id.widget_code_text, f.sub)
        setTextViewText(R.id.widget_trip, f.trip); setTextViewText(R.id.widget_average, f.average)
        setTextViewText(R.id.widget_coolant, f.coolant); setTextViewText(R.id.widget_coolant_hot, f.coolant)
        only(if (f.hot) R.id.widget_coolant_hot else R.id.widget_coolant, R.id.widget_coolant_hot, R.id.widget_coolant)
        setContentDescription(R.id.widget_button, says(f))
        setOnClickPendingIntent(R.id.widget_button, main(context, f))
        setOnClickPendingIntent(R.id.widget_code, open(context, 4, "clear_codes", f.vehicleId))
        // the rest of the card connects too when there's nothing else to press
        setOnClickPendingIntent(R.id.widget_text, main(context, f))
        setOnClickPendingIntent(R.id.widget_values, open(context, 5, "open_route", "pulse"))
    }

    internal fun small(context: Context, f: WidgetFace) = RemoteViews(context.packageName, R.layout.widget_pulse_small).apply {
        only(when (f.mode) { "code" -> R.id.small_code; "on" -> R.id.small_stop; "connecting" -> R.id.small_wait; else -> R.id.small_go }, R.id.small_code, R.id.small_stop, R.id.small_wait, R.id.small_go)
        if (f.mode != "code") for (id in listOf(R.id.small_stop, R.id.small_wait, R.id.small_go)) { setContentDescription(id, says(f)); setOnClickPendingIntent(id, main(context, f)) }
        setContentDescription(R.id.small_code, "Clear check engine light")
        setOnClickPendingIntent(R.id.small_code, open(context, 4, "clear_codes", f.vehicleId))
    }

    /** "Add to home screen" in Settings: Android asks where to put it.  False when this home screen can't. */
    fun add(context: Context, wide: Boolean): Boolean {
        val m = AppWidgetManager.getInstance(context) ?: return false
        return m.isRequestPinAppWidgetSupported && runCatching { m.requestPinAppWidget(ComponentName(context, if (wide) PulseWidget::class.java else PulseWidgetSmall::class.java), null, null) }.getOrDefault(false)
    }
}
