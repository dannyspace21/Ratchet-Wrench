// UpdateUi.kt — the app-update banner (Garage screen) and the
// "App updates" section in Settings.  The work itself is in update/Updater.kt.
package com.ratchetwrench.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ratchetwrench.app.BuildConfig
import com.ratchetwrench.app.update.UpdateState
import com.ratchetwrench.app.update.Updater
import kotlinx.coroutines.launch

/** Opens Android's "Install unknown apps" switch for Ratchet Wrench. */
fun openInstallPermission(context: android.content.Context) {
    context.startActivity(
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}

/** Slim banner shown on the Garage screen only while an update needs attention. */
@Composable
fun UpdateBanner() {
    if (!BuildConfig.SELF_UPDATE) return // Play build: Google Play does the updates
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Updater.state.collectAsState()
    val (text, action) = when (val s = state) {
        is UpdateState.Available -> "Update ${s.version} is available." to ("Update now" to { scope.launch { Updater.downloadAndInstall(ctx) }; Unit })
        is UpdateState.Downloading -> "Downloading update ${s.version}… ${s.percent}%" to null
        is UpdateState.Installing -> "Installing update ${s.version}… tap “Update” if Android asks." to null
        is UpdateState.NeedsPermission -> "An update is ready. Allow Ratchet Wrench to install its updates (one time)." to
            ("Allow" to { openInstallPermission(ctx) })
        is UpdateState.Failed -> s.message to ("Try again" to { scope.launch { Updater.check(ctx, userAsked = true) }; Unit })
        else -> return
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primaryContainer).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            UiIcon("download", tint = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(text, Modifier.weight(1f), color = MaterialTheme.colorScheme.onPrimaryContainer)
            action?.let { (label, onClick) -> SecondaryButton(label) { onClick() } }
        }
        val s = state
        if (s is UpdateState.Downloading) LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
    }
}

/** "App updates" card for the Settings screen. */
@Composable
fun UpdateSettingsCard() {
    if (!BuildConfig.SELF_UPDATE) { PlayUpdatesCard(); return }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Updater.state.collectAsState()
    var auto by remember { mutableStateOf(Updater.autoEnabled(ctx)) }
    SectionCard {
        Text("App updates", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text("Installed version: ${Updater.currentVersion()}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Update automatically when I open the app (downloads on Wi-Fi)", Modifier.weight(1f))
            Switch(auto, { auto = it; Updater.setAutoEnabled(ctx, it) })
        }
        SecondaryButton("Check for updates now", "sync") { scope.launch { Updater.check(ctx, userAsked = true) } }
        when (val s = state) {
            is UpdateState.UpToDate -> Text("You have the latest version.", color = LocalExtra.current.ok)
            is UpdateState.Failed -> Text(s.message, color = MaterialTheme.colorScheme.error)
            is UpdateState.NeedsPermission -> SecondaryButton("Allow app updates (Android setting)") { openInstallPermission(ctx) }
            is UpdateState.Downloading -> Text("Downloading ${s.version}… ${s.percent}%")
            is UpdateState.Installing -> Text("Installing ${s.version}…")
            is UpdateState.Available -> Text("Version ${s.version} is available.")
            else -> {}
        }
        Text("Updates come from this project's GitHub Releases and are installed only if they're signed with the app's own key.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}

/** "App updates" card in the Google Play build: Play installs the updates, so there is nothing to switch on here. */
@Composable
private fun PlayUpdatesCard() {
    SectionCard {
        Text("App updates", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text("Installed version: ${BuildConfig.VERSION_NAME}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Updates come from Google Play. To get them automatically, turn on auto-update for Ratchet Wrench in the Play Store.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}

/** What a crash report holds, shown in the first-launch question and in Settings (D156). */
const val CRASH_REPORTS_TEXT =
    "If the app crashes, send a report to Google Firebase Crashlytics so it can be fixed: the error and where in " +
        "the app it happened, the app version, your phone model and Android version, and a random ID for this " +
        "install. Ratchet Wrench never adds your vehicles, VINs, records, documents, photos or anything else you " +
        "enter to a report. You can change this any time in Settings."

/** "Crash reports" card for Settings, in the Google Play build only. */
@Composable
fun CrashReportsCard() {
    if (!com.ratchetwrench.app.CrashReporting.AVAILABLE) return
    val ctx = LocalContext.current
    val store = remember { com.ratchetwrench.app.data.SecureStore(ctx) }
    var on by remember { mutableStateOf(store.crashReportsOn) }
    SectionCard {
        Text("Crash reports", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Send crash reports", Modifier.weight(1f))
            Switch(on, {
                on = it
                store.crashReportsAsked = true
                store.crashReportsOn = it
                com.ratchetwrench.app.CrashReporting.setEnabled(it)
            })
        }
        Text(CRASH_REPORTS_TEXT, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}
