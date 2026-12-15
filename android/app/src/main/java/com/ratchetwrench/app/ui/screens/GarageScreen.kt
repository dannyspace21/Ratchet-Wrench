// GarageScreen.kt — the home screen: what's due, your vehicles, recent work.
package com.ratchetwrench.app.ui.screens

import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.CrashLog
import com.ratchetwrench.app.domain.Catalog
import com.ratchetwrench.app.domain.Reminders
import com.ratchetwrench.app.sync.SyncEngine
import com.ratchetwrench.app.ui.AppLogo
import com.ratchetwrench.app.ui.KindPill
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.StatusPill
import com.ratchetwrench.app.ui.TypeBadge
import com.ratchetwrench.app.ui.UiIcon
import com.ratchetwrench.app.ui.UpdateBanner
import com.ratchetwrench.app.ui.openTop
import com.ratchetwrench.app.update.Updater
import com.ratchetwrench.app.ui.miles
import com.ratchetwrench.app.ui.money
import com.ratchetwrench.app.ui.prettyDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Standard top bar with an optional back arrow and action buttons. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopBarImpl(title: String, onBack: (() -> Unit)?, actions: @Composable () -> Unit) {
    TopAppBar(
        title = { Text(title, fontWeight = FontWeight.Bold, maxLines = 1) },
        navigationIcon = { if (onBack != null) IconButton(onBack) { UiIcon("chevron_left", description = "Back") } },
        actions = { actions() },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GarageScreen(nav: NavHostController) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val vehicles by repo.db.vehicles().observeAll().collectAsState(initial = emptyList())
    val reminders by repo.db.reminders().observeAll().collectAsState(initial = emptyList())
    val openCodes by repo.db.diag().observeOpenAll().collectAsState(initial = emptyList())
    // Syncing is quiet (D139): the spinner shows only when you pull the Garage down yourself.  Otherwise a small icon beside
    // the basket turns while it syncs, and becomes a grey cloud when the computer can't be reached (away from home).
    var refreshing by remember { mutableStateOf(false) }       // pulled down: the spinner
    var syncing by remember { mutableStateOf(false) }          // any sync running: the turning icon
    var unreachable by remember { mutableStateOf(false) }      // the computer didn't answer: the grey cloud
    var syncError by remember { mutableStateOf<String?>(null) }
    var syncHidden by remember { mutableStateOf(false) }       // ✕ pressed (until the app is reopened)
    var retriedAndFailed by remember { mutableStateOf(false) } // "Resync" pressed and it failed again
    val snack = remember { androidx.compose.material3.SnackbarHostState() }

    suspend fun refresh(pulled: Boolean = false) {
        if (syncing) return
        syncing = true
        if (pulled) refreshing = true
        try {
            withContext(Dispatchers.IO) { SyncEngine(ctx).run() }
            syncError = null; unreachable = false
        } catch (e: Exception) {
            syncError = repo.store.lastSyncError ?: (e.message ?: "Couldn't sync.")
            // Just away from home (no answer): only the cloud.  Anything else (signed out, older computer) keeps the bar.
            unreachable = e is java.net.ConnectException || e is java.net.NoRouteToHostException || e is java.net.UnknownHostException ||
                e is java.io.InterruptedIOException
        } finally { syncing = false; refreshing = false }
    }
    // Crash details saved last time (if the app closed unexpectedly).
    var crash by remember { mutableStateOf(CrashLog.read(ctx)) }
    crash?.let { details ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { CrashLog.clear(ctx); crash = null },
            title = { Text("Ratchet Wrench closed unexpectedly") },
            text = { Text("Sorry about that. The error details were saved on this phone only. Tap “Copy details” and paste them to whoever helps you fix it.") },
            confirmButton = {
                androidx.compose.material3.TextButton({
                    val clip = ctx.getSystemService(android.content.ClipboardManager::class.java)
                    clip?.setPrimaryClip(android.content.ClipData.newPlainText("Ratchet Wrench crash", details))
                    CrashLog.clear(ctx); crash = null
                }) { Text("Copy details") }
            },
            dismissButton = { androidx.compose.material3.TextButton({ CrashLog.clear(ctx); crash = null }) { Text("Dismiss") } },
        )
    }

    // After an update: "What's new" (once per version; not while the crash notice shows).
    if (crash == null) com.ratchetwrench.app.ui.WhatsNewDialog()

    // Google Play build only: ask once, after the walkthrough, whether to send crash reports (D156).
    var askCrashReports by remember {
        mutableStateOf(com.ratchetwrench.app.CrashReporting.AVAILABLE && !repo.store.crashReportsAsked && !repo.store.walkthroughPending)
    }
    if (askCrashReports && crash == null) {
        val answer = { on: Boolean ->
            repo.store.crashReportsAsked = true
            repo.store.crashReportsOn = on
            com.ratchetwrench.app.CrashReporting.setEnabled(on)
            askCrashReports = false
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {},
            title = { Text("Send crash reports?") },
            text = { Text(com.ratchetwrench.app.ui.CRASH_REPORTS_TEXT) },
            confirmButton = { androidx.compose.material3.TextButton({ answer(true) }) { Text("Send reports") } },
            dismissButton = { androidx.compose.material3.TextButton({ answer(false) }) { Text("Don't send") } },
        )
    }

    // A new install, once the walkthrough is done: a small note that the app is in active development (D161).
    // It stays at the top of the Garage until closed, then never shows again.
    var devNote by remember { mutableStateOf(repo.store.devNotePending && !repo.store.walkthroughPending) }
    val closeDevNote = { repo.store.devNotePending = false; devNote = false }

    // Reminder notifications are on by default, but Android 13+ also needs the
    // app to ask permission — ask once here so they actually arrive (issue #5).
    val askNotify = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33 && repo.store.notificationsEnabled && !repo.store.notifyAsked &&
            androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            repo.store.notifyAsked = true
            askNotify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(Unit) {
        if (com.ratchetwrench.app.BuildConfig.SELF_UPDATE) Updater.autoCheck(ctx) // app updates (at most every 6 hours; the Play build gets them from Play)
        // Specs saved before "specs are also parts" get their parts (the
        // computer does this itself when the phone syncs with one).
        if (repo.store.mode != "server") repo.backfillSpecParts()
        refresh()
    }

    val photos by repo.db.attachments().observeVehiclePhotos().collectAsState(initial = emptyList())

    // The phone's Garage is kept simple: your vehicles and "Add vehicle".
    // What's due, and the work done, are on each vehicle's own screen.
    Scaffold(
        topBar = {
            TopBarImpl("Garage", null) {
                // (the sync state is read first, so the bar redraws when it changes even if the phone was connected just now)
                if ((syncing || unreachable) && repo.store.mode == "server") SyncStatusIcon(syncing, unreachable) {
                    scope.launch {
                        refresh()
                        if (unreachable) {
                            val r = snack.showSnackbar("Still can't reach your computer", actionLabel = "Settings",
                                duration = androidx.compose.material3.SnackbarDuration.Short)
                            if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) nav.openTop("settings")
                        }
                    }
                }
                // The Basket, Settings and Add vehicle are on the bottom bar now (D143).
            }
        },
        snackbarHost = { androidx.compose.material3.SnackbarHost(snack) { androidx.compose.material3.Snackbar(it, actionColor = androidx.compose.ui.graphics.Color(0xFFFFA36B)) } },
    ) { pad ->
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = { scope.launch { refresh(pulled = true) } }, modifier = Modifier.padding(pad)) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp, 8.dp, 16.dp, 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { UpdateBanner() }
                if (devNote) item(key = "dev-note") { DevNoteCard(onSettings = { closeDevNote(); nav.openTop("settings") }, onClose = closeDevNote) }
                // Compact: the phone often isn't near the computer.  Resync, a short
                // fix link after a failed retry (details are in Settings), and ✕ to hide
                // it until the next sync problem.
                if (syncError != null && !unreachable && !syncHidden) item {
                    androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant) {
                        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            UiIcon("sync", Modifier.size(18.dp), LocalExtra.current.warn)
                            Column(Modifier.weight(1f)) {
                                Text(if (retriedAndFailed) "Still can't reach your computer" else "Not synced with your computer",
                                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                if (retriedAndFailed) Text("Fix in Settings", color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable { nav.openTop("settings") }.padding(vertical = 2.dp))
                            }
                            androidx.compose.material3.TextButton({ scope.launch { refresh(); retriedAndFailed = syncError != null } },
                                enabled = !syncing) { Text(if (syncing) "Syncing…" else "Resync") }
                            androidx.compose.material3.IconButton({ syncHidden = true }) {
                                UiIcon("x", Modifier.size(18.dp), LocalExtra.current.muted, description = "Dismiss")
                            }
                        }
                    }
                }
                if (vehicles.isEmpty()) item {
                    SectionCard {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            AppLogo(64.dp)
                            Text("No vehicles yet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("Tap + below to add one. You can scan the VIN barcode.", color = LocalExtra.current.muted)
                        }
                    }
                }
                items(vehicles, key = { it.id }) { v ->
                    val statuses = reminders.filter { it.vehicle_id == v.id }.map { Reminders.status(it, v.current_mileage).status }
                    GarageCard(v, photos, statuses, openCodes.count { it.vehicle_id == v.id }, onOpen = { nav.navigate("vehicle/${v.id}") }, onEdit = { nav.navigate("vehicle-edit/${v.id}") })
                }
            }
        }
    }
}

const val DEV_NOTE_TITLE = "Welcome to Ratchet Wrench"
const val DEV_NOTE_TEXT = "This app is in active development with bugs and enhancements constantly being addressed and implemented. If you find a bug or have an idea for a feature you'd like to see, please share it by going to Settings and scrolling down to Feedback & Support."

/** The one-time "in active development" note at the top of the Garage (D161). */
@Composable
private fun DevNoteCard(onSettings: () -> Unit, onClose: () -> Unit) {
    androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))) {
        Row(Modifier.padding(start = 14.dp, end = 12.dp, top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            UiIcon("lightbulb", Modifier.padding(top = 2.dp).size(20.dp), MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(DEV_NOTE_TITLE, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(DEV_NOTE_TEXT, style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    androidx.compose.material3.TextButton(onClose) { Text("Sounds Good") }
                    androidx.compose.material3.TextButton(onSettings) { Text("Open Settings") }
                }
            }
        }
    }
}

/**
 * The quiet sync status beside the basket (D139): a small turning icon while it syncs, a grey cloud with a line through it
 * when the computer can't be reached (tap it to try again), and nothing once it's synced.
 */
@Composable
private fun SyncStatusIcon(syncing: Boolean, unreachable: Boolean, onRetry: () -> Unit) {
    val muted = LocalExtra.current.muted
    when {
        syncing -> {
            val turn = androidx.compose.animation.core.rememberInfiniteTransition(label = "sync")
            val angle by turn.animateFloat(0f, 360f, androidx.compose.animation.core.infiniteRepeatable(
                androidx.compose.animation.core.tween(1400, easing = androidx.compose.animation.core.LinearEasing)), label = "angle")
            androidx.compose.foundation.layout.Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                UiIcon("sync", Modifier.size(20.dp).graphicsLayer { rotationZ = angle }, muted, description = "Syncing with your computer")
            }
        }
        unreachable -> androidx.compose.material3.IconButton(onRetry) {
            UiIcon("cloud_off", Modifier.size(22.dp), muted, description = "Can't reach your computer. Tap to try again")
        }
        else -> {}
    }
}

/**
 * One vehicle in the Garage: wide photo on top, the name across the card,
 * then mileage, the Overdue / Due soon badge and the edit pencil (D138).
 * The pencil opens Edit vehicle; anywhere else opens the vehicle.
 */
@Composable
private fun GarageCard(v: com.ratchetwrench.app.data.Vehicle, photos: List<com.ratchetwrench.app.data.Attachment>, statuses: List<String>, codes: Int,
                       onOpen: () -> Unit, onEdit: () -> Unit) {
    androidx.compose.material3.Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        com.ratchetwrench.app.ui.VehicleCover(v, photos, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
        Column(Modifier.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(v.displayName(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            val sub = v.fullName().takeIf { it.isNotBlank() && it != v.displayName() }
            if (sub != null) Text(sub, color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
            // Pulse: an orange line only when the car has open trouble codes; nothing otherwise (D141).
            com.ratchetwrench.app.ui.screens.pulse.GarageCodesLine(codes)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(miles(v.current_mileage, v.mileage_unit), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.weight(1f))
                when {
                    "overdue" in statuses -> StatusPill("overdue")
                    "due_soon" in statuses -> StatusPill("due_soon")
                    else -> {}
                }
                androidx.compose.foundation.layout.Box(
                    Modifier.size(44.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                        .clickable(onClickLabel = "Edit vehicle", role = androidx.compose.ui.semantics.Role.Button, onClick = onEdit),
                    contentAlignment = Alignment.Center,
                ) { UiIcon("edit", Modifier.size(20.dp), MaterialTheme.colorScheme.primary, description = "Edit vehicle") }
            }
        }
    }
}

@Composable
fun SectionTitle(text: String) {
    Spacer(Modifier.height(4.dp))
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}

/** A tappable card row (min 64dp tall). */
@Composable
fun ListRow(onClick: (() -> Unit)? = null, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    androidx.compose.material3.Card(
        modifier = Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Row(Modifier.heightIn(min = 64.dp).padding(14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}
