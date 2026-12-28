// ConnectionDetails.kt — everything about Pulse's connection on one page, with one button that copies it all (D198).
package com.ratchetwrench.app.ui.screens.pulse

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.navigation.NavHostController
import com.ratchetwrench.app.BuildConfig
import com.ratchetwrench.app.data.Pulse
import com.ratchetwrench.app.data.SecureStore
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.TopBar
import com.ratchetwrench.app.ui.safeBack
import kotlinx.coroutines.delay

/** What the page shows, and what the button copies.  Never the VIN or the adapter's address. */
data class ConnectionReport(val phone: List<Pair<String, String>>, val connection: List<Pair<String, String>>, val log: List<String>) {
    fun text() = (listOf("PULSE CONNECTION DETAILS") + phone.map { "${it.first}: ${it.second}" } + "" + "LAST CONNECTION" +
        (if (connection.isEmpty()) listOf("None yet") else connection.map { "${it.first}: ${it.second}" }) + "" + "LOG" + log.ifEmpty { listOf("Empty") }).joinToString("\n")

    companion object {
        fun of(ctx: Context): ConnectionReport {
            val store = SecureStore(ctx)
            val st = Pulse.state.value
            val unrestricted = ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) == true
            return ConnectionReport(listOf(
                "App" to "Ratchet Wrench ${BuildConfig.VERSION_NAME}",
                "Phone" to "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
                "Now" to when (st.phase) { "on" -> "Connected"; "connecting" -> st.message ?: "Connecting"; "error" -> st.message ?: "Not connected"; else -> "Not connected" },
                "Nearby devices" to if (Pulse.hasPermission(ctx)) "allowed" else "not allowed",
                "Notifications" to if (NotificationManagerCompat.from(ctx).areNotificationsEnabled()) "allowed" else "not allowed",
                "Battery use" to if (unrestricted) "unrestricted" else "managed by Android"),
                store.obdDetails.lines().filter { ": " in it }.map { it.substringBefore(": ") to it.substringAfter(": ") },
                store.obdLog.lines().filter { it.isNotEmpty() })
        }
    }
}

@Composable
fun ConnectionDetailsScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    var report by remember { mutableStateOf(ConnectionReport.of(ctx)) }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { while (true) { delay(2_000); report = ConnectionReport.of(ctx) } }
    LaunchedEffect(copied) { if (copied) { delay(3_000); copied = false } }
    Scaffold(topBar = { TopBar("Connection details", onBack = { nav.safeBack() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            PrimaryButton(if (copied) "Copied" else "Copy all details", if (copied) "check" else null, Modifier.fillMaxWidth()) {
                val now = ConnectionReport.of(ctx); report = now
                ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Pulse connection details", now.text()))
                copied = true
            }
            Rows("Phone", report.phone)
            if (report.connection.isEmpty()) SectionCard {
                Text("Last connection", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Connect in the Pulse tab, or tap Check adapter, and the details show here.", color = LocalExtra.current.muted)
            } else Rows("Last connection", report.connection)
            SectionCard {
                Text("Log", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (report.log.isEmpty()) Text("Nothing yet.", color = LocalExtra.current.muted)
                report.log.takeLast(40).reversed().forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
private fun Rows(title: String, rows: List<Pair<String, String>>) = SectionCard {
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    rows.forEach { (label, value) ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(label, Modifier.weight(2f), color = LocalExtra.current.muted, style = MaterialTheme.typography.bodyMedium)
            Text(value, Modifier.weight(3f), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
