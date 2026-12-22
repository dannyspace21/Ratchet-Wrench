// DataScreens.kt — Settings → Backup and restore (Back up, Restore) and the Danger zone's "Erase everything on this phone"
// with its breaker-bar confirm (issues #126, #127, D158).  The work itself is data/Backup.kt.
// Restore and Erase run on screens of their own (nothing else open reads the database while it is swapped or removed)
// and finish by restarting the app.  Long work shows the wrench loader, runs in the background, and reports errors as
// messages; Back up and the reading step of Restore can be cancelled.
package com.ratchetwrench.app.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.BuildConfig
import com.ratchetwrench.app.data.Backup
import com.ratchetwrench.app.data.BackupCancelled
import com.ratchetwrench.app.data.BackupSummary
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.PageTransition
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.TopBar
import com.ratchetwrench.app.ui.UiIcon
import com.ratchetwrench.app.ui.WrenchLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private val DangerRed = Color(0xFFB91C1C)

/** Settings: Back up / Restore. */
@Composable
fun YourDataCard(nav: NavHostController) {
    SectionCard {
        Text("Backup and restore", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Back up", "download", Modifier.weight(1f)) { nav.navigate("backup") }
            SecondaryButton("Restore", "upload", Modifier.weight(1f)) { nav.navigate("restore") }
        }
        Text("Back up saves one file with everything: vehicles, history, parts, specs, reminders, the schedule, photos and " +
            "documents. Restore puts all of it back, on this phone or a new one.", color = LocalExtra.current.muted,
            style = MaterialTheme.typography.bodySmall)
    }
}

/** Settings, near the bottom: Erase everything on this phone. */
@Composable
fun DangerZoneCard(nav: NavHostController) {
    SectionCard {
        Text("Danger zone", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = DangerRed)
        Text("Erase every vehicle, record, photo, document and setting from this phone. There is no account to delete: " +
            "everything lives here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton({ nav.navigate("erase") }, Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(14.dp)) {
            UiIcon("trash", Modifier.size(20.dp), DangerRed); Spacer(Modifier.size(8.dp))
            Text("Erase everything on this phone", color = DangerRed, fontWeight = FontWeight.SemiBold)
        }
    }
}

// ------------------------------------------------------------------------------------------------ Back up

/** The Back up runner: pick where to save, then write the file with the loader.  Used by Back up and by Erase. */
private class BackupRun {
    var line by mutableStateOf("")
    var fraction by mutableFloatStateOf(0f)
    var cancel by mutableStateOf(false)
}

@Composable
private fun rememberBackupLauncher(onPicked: (Uri) -> Unit) =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri -> if (uri != null) onPicked(uri) }

private suspend fun runBackup(ctx: android.content.Context, uri: Uri, run: BackupRun): BackupSummary = withContext(Dispatchers.IO) {
    try {
        ctx.contentResolver.openOutputStream(uri, "wt")!!.use { out ->
            Backup.write(ctx, out, BuildConfig.VERSION_NAME, { l, f -> run.line = l; run.fraction = f }, { run.cancel })
        }
    } catch (e: Exception) {
        // A half-written file is worse than none.
        runCatching { android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, uri) }
        throw e
    }
}

@Composable
private fun Working(title: String, line: String, fraction: Float?, onCancel: (() -> Unit)?) {
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
        WrenchLoader(size = 140.dp)
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(line, color = LocalExtra.current.muted, textAlign = TextAlign.Center)
        if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.widthIn(max = 280.dp).fillMaxWidth())
        if (onCancel != null) TextButton(onCancel) { Text("Cancel") }
    }
}

@Composable
private fun SummaryCard(title: String, s: BackupSummary, note: String) {
    SectionCard {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        s.lines().forEach { (k, v) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) { Text(k, Modifier.weight(1f)); Text(v, fontWeight = FontWeight.Bold) }
        }
        Text(note, color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
    }
}

fun sizeText(bytes: Long): String = when {
    bytes >= 1_000_000 -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1_000_000.0)
    bytes >= 1_000 -> "${bytes / 1_000} KB"
    else -> "$bytes bytes"
}

@Composable
fun BackupScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf("start") } // start · working · done
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<BackupSummary?>(null) }
    val run = remember { BackupRun() }
    val pick = rememberBackupLauncher { uri ->
        stage = "working"; error = null; run.cancel = false
        scope.launch {
            try { result = runBackup(ctx, uri, run); stage = "done" }
            catch (_: BackupCancelled) { stage = "start"; error = "Backup cancelled. No file was saved." }
            catch (e: Exception) { stage = "start"; error = "The backup couldn't be saved: ${e.message ?: "unknown problem"}." }
        }
    }
    BackHandler(stage == "working") { run.cancel = true }
    Scaffold(topBar = { TopBar("Back up", onBack = if (stage == "working") null else ({ nav.popBackStack() })) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            PageTransition(stage, { listOf("start", "working", "done").indexOf(it) }) { s ->
                when (s) {
                    "working" -> Working("Backing up", run.line, run.fraction) { run.cancel = true }
                    "done" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        result?.let { SummaryCard("Your backup is saved", it, "Keep a copy somewhere safe, like your computer or Google Drive. Restore reads it back.") }
                        PrimaryButton("Done", "check", Modifier.fillMaxWidth()) { nav.popBackStack() }
                    }
                    else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        val now = remember { runCatching { Backup.summary(ctx) }.getOrNull() }
                        if (now != null) SummaryCard("What goes in the backup", now, "Plus specs, the schedule, warranty, recalls, the Basket, Service Board jobs, Pulse codes and readings, and your settings. About ${sizeText(now.bytes)} of files.")
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        PrimaryButton("Choose where to save it", "download", Modifier.fillMaxWidth()) { pick.launch(Backup.fileName()) }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ Restore

@Composable
fun RestoreScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf("start") } // start · reading · confirm · applying · done
    var error by remember { mutableStateOf<String?>(null) }
    var checked by remember { mutableStateOf<Backup.Checked?>(null) }
    var line by remember { mutableStateOf("") }
    var cancel by remember { mutableStateOf(false) }
    val hasData = remember { runCatching { Backup.hasData(ctx) }.getOrDefault(false) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        stage = "reading"; error = null; cancel = false; line = "Reading the backup…"
        scope.launch {
            try {
                checked = withContext(Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)!!.use { Backup.unpack(ctx, it, { l, _ -> line = l }, { cancel }) }
                }
                stage = "confirm"
            } catch (_: BackupCancelled) { stage = "start"; error = "Cancelled. Nothing was changed." }
            catch (e: Exception) { stage = "start"; error = e.message ?: "This backup couldn't be read." }
        }
    }
    fun applyIt() {
        val c = checked ?: return
        stage = "applying"
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    runCatching { androidx.work.WorkManager.getInstance(ctx).cancelAllWork().result.get() }
                    Backup.apply(ctx, c)
                }
                stage = "done"
            } catch (e: Exception) { stage = "start"; error = e.message ?: "Restore didn't finish, so nothing was changed." }
        }
    }
    BackHandler(stage == "reading" || stage == "applying") { if (stage == "reading") cancel = true }
    val busy = stage == "reading" || stage == "applying" || stage == "done"
    Scaffold(topBar = { TopBar("Restore", onBack = if (busy) null else ({ nav.popBackStack() })) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            PageTransition(stage, { listOf("start", "reading", "confirm", "applying", "done").indexOf(it) }) { s ->
                when (s) {
                    "reading" -> Working("Reading the backup", line, null) { cancel = true }
                    "applying" -> Working("Restoring", "Putting your vehicles, records, photos and documents back…", null, null)
                    "confirm" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        val c = checked!!
                        val made = c.created.take(10).let { runCatching { com.ratchetwrench.app.ui.prettyDate(it) }.getOrDefault(it) }
                        SummaryCard("This backup${if (made.isNotBlank()) " from $made" else ""}", c.summary,
                            "${c.summary.files} files, ${sizeText(c.summary.bytes)}, plus specs, the schedule, warranty, Pulse and your settings.")
                        if (hasData) Text("Restoring replaces everything on this phone with this backup. What's on the phone now and isn't in " +
                            "the backup will be gone.", color = DangerRed, fontWeight = FontWeight.Medium)
                        PrimaryButton(if (hasData) "Replace everything with this backup" else "Restore this backup", "upload", Modifier.fillMaxWidth()) { applyIt() }
                        SecondaryButton("Cancel", null, Modifier.fillMaxWidth()) { c.staging.deleteRecursively(); checked = null; stage = "start" }
                    }
                    "done" -> Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
                        UiIcon("check", Modifier.size(56.dp), LocalExtra.current.ok)
                        Text("Restored", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text("Everything from the backup is back. Ratchet Wrench restarts to open it.", textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        PrimaryButton("Restart Ratchet Wrench", "check", Modifier.fillMaxWidth()) { Backup.restartApp(ctx) }
                    }
                    else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        SectionCard {
                            Text("Restore from a backup", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("Choose a .${Backup.EXTENSION} file you saved with Back up. You'll see what's in it before anything changes.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        PrimaryButton("Choose the backup file", "upload", Modifier.fillMaxWidth()) { open.launch(arrayOf("*/*")) }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ Erase

private val ERASE_STEPS = listOf("Vehicles and service history", "Photos and documents", "Reminders, schedule and specs",
    "Pulse readings and codes", "Settings and saved choices")

@Composable
fun EraseScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // ask · backing · saved · sure · tease · bar · erasing · clean
    var stage by remember { mutableStateOf("ask") }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf<BackupSummary?>(null) }
    var stepsDone by remember { mutableIntStateOf(0) }
    val now = remember { runCatching { Backup.summary(ctx) }.getOrNull() }
    val run = remember { BackupRun() }
    val order = listOf("ask", "backing", "saved", "sure", "tease", "bar", "erasing", "clean")
    val pick = rememberBackupLauncher { uri ->
        stage = "backing"; error = null; run.cancel = false
        scope.launch {
            try { saved = runBackup(ctx, uri, run); stage = "saved" }
            catch (_: BackupCancelled) { stage = "ask"; error = "Backup cancelled. No file was saved." }
            catch (e: Exception) { stage = "ask"; error = "The backup couldn't be saved: ${e.message ?: "unknown problem"}." }
        }
    }
    fun erase() {
        stage = "erasing"
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    Backup.eraseAll(ctx) { i -> stepsDone = i }
                }
                for (i in stepsDone..ERASE_STEPS.size) { stepsDone = i; delay(350) }
                stage = "clean"
            } catch (e: Exception) {
                // Whatever was erased is gone; the app restarts so it never shows half-erased data.
                error = "Erasing stopped: ${e.message ?: "unknown problem"}. Ratchet Wrench will restart."
                stage = "clean"
            }
        }
    }
    val leave = { nav.popBackStack(); Unit }
    BackHandler(stage in setOf("backing", "erasing", "clean")) { if (stage == "backing") run.cancel = true }
    val title = when (stage) { "backing" -> "Backing up"; "saved" -> "Backup saved"; "bar" -> "Break it loose"; "erasing" -> "Erasing"; "clean" -> ""; else -> "Erase everything" }
    Scaffold(topBar = { if (stage != "clean") TopBar(title, onBack = if (stage in setOf("backing", "erasing")) null else leave) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            PageTransition(stage, { order.indexOf(it) }) { s ->
                val page = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)
                when (s) {
                    "ask" -> Column(page, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        BigIcon("download", MaterialTheme.colorScheme.primary)
                        Text("Back up first?", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text("Erasing removes every vehicle, service record, photo, document, reminder and setting from this phone. " +
                            "A backup is the only way to get them back.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        PrimaryButton("Back up now", "download", Modifier.fillMaxWidth()) { pick.launch(Backup.fileName()) }
                        SecondaryButton("I already have a backup", null, Modifier.fillMaxWidth()) { stage = "sure" }
                        TextButton(leave, Modifier.fillMaxWidth()) { Text("Cancel") }
                    }
                    "backing" -> Working("Backing up", run.line, run.fraction) { run.cancel = true }
                    "saved" -> Column(page, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        saved?.let { SummaryCard("Your backup is safe", it, "Copy it somewhere safe, like your computer or Google Drive. Restore reads it back.") }
                        PrimaryButton("Continue", null, Modifier.fillMaxWidth()) { stage = "sure" }
                        TextButton(leave, Modifier.fillMaxWidth()) { Text("Keep my data and go back") }
                    }
                    "sure" -> Column(page, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        BigIcon("warning", DangerRed)
                        Text("Erase everything?", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        if (now != null) SectionCard {
                            now.lines().forEach { (k, v) -> Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) { Text(k, Modifier.weight(1f)); Text(v, fontWeight = FontWeight.Bold) } }
                        }
                        Text("This can't be undone. Anything not in a backup is gone for good.", color = DangerRed, fontWeight = FontWeight.Medium)
                        PrimaryButton("Keep my data", "check", Modifier.fillMaxWidth()) { leave() }
                        OutlinedButton({ stage = "tease" }, Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(14.dp)) {
                            Text("Yes, erase everything", color = DangerRed, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    "tease" -> Column(page, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Spacer(Modifier.height(24.dp))
                        UiIcon("wrench", Modifier.size(56.dp), MaterialTheme.colorScheme.primary)
                        Text("Whoa there, gearhead.", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        Text("You're about to strip every thread of this car's history. Even the note about where you left the 10 mm socket.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                        PrimaryButton("Put it back together", "check", Modifier.fillMaxWidth()) { leave() }
                        OutlinedButton({ stage = "bar" }, Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(14.dp)) {
                            Text("Hand me the breaker bar", color = DangerRed, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    "bar" -> Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                        Text("Last chance. This bolt was torqued to spec… by you. Pull the breaker bar all the way down to erase everything.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                        BreakerBar(Modifier.weight(1f).fillMaxWidth()) { erase() }
                        TextButton(leave, Modifier.fillMaxWidth().padding(bottom = 8.dp)) { Text("Never mind, I had a change of heart") }
                    }
                    "erasing" -> Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
                        WrenchLoader(size = 140.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            ERASE_STEPS.forEachIndexed { i, label ->
                                val done = i < stepsDone
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(if (done) "✓" else "○", color = if (done) LocalExtra.current.ok else LocalExtra.current.muted, fontWeight = FontWeight.Bold)
                                    Text(label, color = if (done) MaterialTheme.colorScheme.onSurface else LocalExtra.current.muted)
                                }
                            }
                        }
                        Text("Keep the app open. This takes a few seconds.", color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                    }
                    else -> Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
                        BigIcon("check", MaterialTheme.colorScheme.primary)
                        Text("Clean slate", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text(error ?: "Everything is erased from this phone. Torque spec: 0 ft-lb${if (saved != null) "\nYour backup file is still where you saved it." else ""}",
                            textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        PrimaryButton("Start fresh", null, Modifier.fillMaxWidth()) { Backup.restartApp(ctx) }
                    }
                }
            }
        }
    }
}

@Composable
private fun BigIcon(name: String, tint: Color) {
    Column(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(tint.copy(alpha = 0.12f)),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { UiIcon(name, Modifier.size(28.dp), tint) }
}

private const val RUMBLE_FROM = 46f

/** The breaker bar's vibration (D188): each tick is stronger than the last, then a full-strength hit with a kickback. */
private class BarBuzz(ctx: android.content.Context) {
    private val vib: android.os.Vibrator? =
        if (android.os.Build.VERSION.SDK_INT >= 31) ctx.getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") (ctx.getSystemService(android.content.Context.VIBRATOR_SERVICE) as? android.os.Vibrator)

    private fun play(e: android.os.VibrationEffect) { runCatching { vib?.takeIf { it.hasVibrator() }?.vibrate(e) } }

    /** [pull]: how far the bar is, 0 to 1.  Phones that can't change the strength feel longer ticks instead. */
    fun tick(pull: Float) {
        val p = pull.coerceIn(0f, 1f)
        play(android.os.VibrationEffect.createOneShot((12 + 26 * p).toLong(), (50 + 170 * p).toInt()))
    }

    fun crack() = play(android.os.VibrationEffect.createWaveform(longArrayOf(0, 140, 50, 70, 40, 220), intArrayOf(0, 255, 0, 160, 0, 255), -1))
}

/**
 * The breaker bar: a long bar on a lug nut.  Drag the handle down around the nut; it resists, says things, ticks, and
 * springs back if let go early.  Pulled all the way it cracks loose (shake and a strong buzz) and [onBreak] runs.
 * With a screen reader, the "Erase everything" action does the same.
 */
@Composable
private fun BreakerBar(modifier: Modifier, onBreak: () -> Unit) {
    val ctx = LocalContext.current
    val buzz = remember { BarBuzz(ctx) }
    val scope = rememberCoroutineScope()
    val angle = remember { Animatable(0f) }
    val shake = remember { Animatable(0f) }
    var dragging by remember { mutableStateOf(false) }
    var broke by remember { mutableStateOf(false) }
    var letGo by remember { mutableStateOf(false) }
    var lastTick by remember { mutableIntStateOf(0) }
    val maxAngle = 75f
    val breakAt = 72f
    fun say(a: Float): String = when {
        broke -> "CRACK! It broke loose."
        !dragging && letGo && a < 2f -> "Didn't break loose. Your data's safe… for now."
        !dragging && a < 1f -> "Grab the handle"
        a < 22f -> "Lefty loosey…"
        a < 42f -> "Put your back into it."
        a < 58f -> "She's seized. Keep pulling!"
        a < 68f -> "Almost… feel it give?"
        else -> "Little more torque!"
    }
    fun crack() {
        if (broke) return
        broke = true; dragging = false
        buzz.crack()
        scope.launch { angle.animateTo(85f, tween(250)) }
        scope.launch { for (x in listOf(-14f, 12f, -9f, 7f, -4f, 0f)) shake.animateTo(x, tween(60)) }
        scope.launch { delay(1200); onBreak() }
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        val ink = MaterialTheme.colorScheme.onSurface
        val track = MaterialTheme.colorScheme.outline
        val orange = MaterialTheme.colorScheme.primary
        Canvas(Modifier.weight(1f).fillMaxWidth().offset { IntOffset(shake.value.dp.roundToPx(), 0) }
            .semantics {
                contentDescription = "Breaker bar on a bolt. Drag the handle down to erase everything."
                customActions = listOf(CustomAccessibilityAction("Erase everything") { crack(); true })
            }
            .pointerInput(Unit) {
                val hubX = size.width * 0.15f; val hubY = size.height * 0.25f
                val len = size.width * 0.75f
                detectDragGestures(
                    onDragStart = { p ->
                        val a = Math.toRadians(angle.value.toDouble())
                        val end = Offset(hubX + (cos(a) * len).toFloat(), hubY + (sin(a) * len).toFloat())
                        if (!broke && hypot(p.x - end.x, p.y - end.y) < 64.dp.toPx() * 1.6f) { dragging = true; letGo = false }
                    },
                    onDragEnd = {
                        if (dragging && !broke) {
                            dragging = false; letGo = angle.value > 30f
                            scope.launch { angle.animateTo(0f, tween(380)) }
                        }
                    },
                    onDragCancel = { dragging = false; scope.launch { angle.animateTo(0f, tween(380)) } },
                ) { change, _ ->
                    if (!dragging || broke) return@detectDragGestures
                    change.consume()
                    val raw = Math.toDegrees(atan2((change.position.y - hubY).toDouble(), (change.position.x - hubX).toDouble())).toFloat().coerceIn(0f, maxAngle)
                    // A seized bolt: the bar lags the finger more the further it goes.
                    val a = raw * (1f - 0.18f * (raw / maxAngle))
                    scope.launch { angle.snapTo(a) }
                    // Ticks every 8 degrees, then every 2 near the end: it rumbles just before it gives.
                    val tick = if (a < RUMBLE_FROM) (a / 8f).toInt() else 100 + (a / 2f).toInt()
                    if (tick != lastTick) { lastTick = tick; buzz.tick(a / maxAngle) }
                    if (raw >= maxAngle - 1f && a >= breakAt * 0.82f) crack()
                }
            }) {
            val hub = Offset(size.width * 0.15f, size.height * 0.25f)
            val len = size.width * 0.75f
            val r = size.width * 0.13f
            // Wheel hub, the arc the handle travels, and the nut.
            drawCircle(track.copy(alpha = 0.6f), r, hub)
            drawCircle(track.copy(alpha = 0.3f), r * 0.75f, hub)
            drawArc(track, 0f, maxAngle + 5f, false, Offset(hub.x - len, hub.y - len), Size(len * 2, len * 2),
                style = Stroke(3.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(14f, 18f))))
            rotate(if (broke) 30f else 0f, hub) {
                val nut = Path()
                for (i in 0 until 6) {
                    val t = Math.toRadians(60.0 * i)
                    val p = Offset(hub.x + (cos(t) * r * 0.5f).toFloat(), hub.y + (sin(t) * r * 0.5f).toFloat())
                    if (i == 0) nut.moveTo(p.x, p.y) else nut.lineTo(p.x, p.y)
                }
                nut.close(); drawPath(nut, Color(0xFF64748B))
            }
            rotate(angle.value, hub) {
                val steel = Brush.verticalGradient(listOf(Color(0xFFE5E7EB), Color(0xFF9CA3AF), Color(0xFF4B5563)), hub.y - 12.dp.toPx(), hub.y + 12.dp.toPx())
                drawRoundRect(steel, Offset(hub.x - r * 0.4f, hub.y - 16.dp.toPx()), Size(r * 0.8f, 32.dp.toPx()), CornerRadius(6.dp.toPx()))
                drawLine(steel, Offset(hub.x, hub.y), Offset(hub.x + len * 0.72f, hub.y), 18.dp.toPx(), StrokeCap.Round)
                drawLine(Brush.verticalGradient(listOf(Color(0xFFF97316), Color(0xFFC2410C)), hub.y - 13.dp.toPx(), hub.y + 13.dp.toPx()),
                    Offset(hub.x + len * 0.74f, hub.y), Offset(hub.x + len, hub.y), 26.dp.toPx(), StrokeCap.Round)
                if (!broke) drawCircle(orange.copy(alpha = 0.18f), 30.dp.toPx(), Offset(hub.x + len * 0.9f, hub.y))
            }
            if (broke) for (k in 0 until 5) {
                val t = Math.toRadians(150.0 + k * 30)
                drawLine(Color(0xFFF59E0B), Offset(hub.x + (cos(t) * r * 0.8f).toFloat(), hub.y + (sin(t) * r * 0.8f).toFloat()),
                    Offset(hub.x + (cos(t) * r * 1.2f).toFloat(), hub.y + (sin(t) * r * 1.2f).toFloat()), 4.dp.toPx(), StrokeCap.Round)
            }
        }
        Text(say(angle.value), fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            color = if (broke || angle.value > 58f) DangerRed else ink, modifier = Modifier.padding(vertical = 8.dp))
    }
}
