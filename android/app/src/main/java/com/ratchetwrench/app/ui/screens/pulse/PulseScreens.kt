// PulseScreens.kt — Trouble codes (one list, Add to History and Clear Codes docked at the bottom), one code's own page with the search for a
// fix (D191), and Settings > OBD-II adapter (D141).
package com.ratchetwrench.app.ui.screens.pulse

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.ratchetwrench.app.ui.AlertDialog
import com.ratchetwrench.app.ui.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import com.ratchetwrench.app.ui.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.DiagCode
import com.ratchetwrench.app.data.Pulse
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.domain.obd.CodeHelp
import com.ratchetwrench.app.domain.obd.Pids
import com.ratchetwrench.app.sync.PulseCheckWorker
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.Pill
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.TopBar
import com.ratchetwrench.app.ui.UiIcon
import com.ratchetwrench.app.ui.WrenchLoader
import com.ratchetwrench.app.ui.miles
import com.ratchetwrench.app.ui.prettyDate
import com.ratchetwrench.app.ui.safeBack
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Clear Codes from anywhere: the adapter and Bluetooth first, then the steps (ClearCodes.kt).  Returns what the button does. */
@Composable
fun rememberClearCodes(nav: NavHostController, v: Vehicle, openNow: Long = 0, onHistory: () -> Unit): () -> Unit {
    val repo = LocalRepo.current
    var show by rememberSaveable { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    val ask = rememberBluetoothAsk(onDenied = { denied = true }) { show = true }
    val go = { if (repo.store.obdAddress.isEmpty()) nav.navigate("obd-adapter") else if (repo.store.obdAddress == "demo") show = true else ask() }
    var opened by rememberSaveable { mutableStateOf(0L) }
    androidx.compose.runtime.LaunchedEffect(openNow) { if (openNow != opened) { opened = openNow; go() } }
    if (show) ClearCodesSheet(v, onHistory = { show = false; onHistory() }) { show = false }
    if (denied) AlertDialog(onDismissRequest = { denied = false }, title = { Text("Nearby devices isn't allowed") },
        text = { Text("Pulse needs it to talk to the adapter. You can allow it in Android settings > Apps > Ratchet Wrench > Permissions.") },
        confirmButton = { TextButton({ denied = false }) { Text("OK") } })
    return go
}

/** The values the car kept from the moment the code was set. */
@Composable
private fun FreezeFrame(c: DiagCode, unit: String) {
    Text("FREEZE FRAME · when the code was set", style = MaterialTheme.typography.labelMedium, color = LocalExtra.current.muted)
    c.freezeValues().entries.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (k, x) -> val p = Pids.byKey[k]
                if (p != null) Text("${p.label}: ${Pids.text(p, x, unit)}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall) }
            if (row.size == 1) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun CodeHead(c: DiagCode, unit: String, more: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(c.code, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = CodeOrange)
        if (c.open) StatusChip(c.status) else Pill("Cleared", LocalExtra.current.okSoft, LocalExtra.current.ok)
        if (c.in_history && c.open) Pill("In History", LocalExtra.current.okSoft, LocalExtra.current.ok)
        androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
        if (more) UiIcon("chevron_right", Modifier.size(18.dp), LocalExtra.current.muted)
    }
    Text(c.description, fontWeight = FontWeight.SemiBold)
    Text(listOfNotNull("First seen ${prettyDay(c.first_seen)}", c.mileage?.let { miles(it, unit) }).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
}

/** Every open code in one scrolling list.  Tapping one opens what it means and how to look for the fix.  [clear] = when the widget was tapped: start Clear Codes. */
@Composable
fun TroubleCodesScreen(nav: NavHostController, vehicleId: String, clear: Long = 0) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val vehicle by repo.db.vehicles().observe(vehicleId).collectAsState(initial = null)
    val codes by repo.db.diag().observeCodes(vehicleId).collectAsState(initial = emptyList())
    val st by Pulse.state.collectAsState()
    val on = st.phase == "on" && st.vehicleId == vehicleId
    val open = codes.filter { it.open }.sortedWith(compareBy({ listOf("permanent", "stored", "pending").indexOf(it.status) }, { it.code }))
    var busy by remember { mutableStateOf<String?>(null) }
    val v = vehicle ?: return
    fun say(m: String) = scope.launch { snack.showSnackbar(m) }
    val clearCodes = rememberClearCodes(nav, v, clear) { nav.openHistory(v.id) }

    Scaffold(
        topBar = { TopBar("Trouble codes", onBack = { nav.safeBack() }) },
        snackbarHost = { SnackbarHost(snack) },
        // Docked: always at the bottom of the screen, whatever the list's length.
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val allIn = open.isNotEmpty() && open.all { it.in_history }
                    SecondaryButton(if (allIn) "In History" else "Add to History", "check", Modifier.weight(1f), enabled = open.isNotEmpty() && !allIn && busy == null) {
                        scope.launch { repo.db.diag().addOpenToHistory(vehicleId); Pulse.syncSoon(ctx); say("Added to History > Diagnostics.") }
                    }
                    Button(clearCodes, Modifier.weight(1f).heightIn(min = 52.dp), enabled = busy == null, shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)) {
                        Text("Clear Codes", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (open.isEmpty()) "No trouble codes" else "${open.size} code${if (open.size == 1) "" else "s"} · ${v.displayName()}",
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (on) TextButton({ busy = "Reading codes…"; scope.launch { val m = Pulse.readCodesNow(ctx); busy = null; say(m) } }, enabled = busy == null) { Text("Check again") }
                }
            }
            busy?.let { b -> item { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                WrenchLoader(size = 48.dp, contentDescription = b); Text(b) } } }
            if (open.isEmpty()) item {
                Text(if (on) "The car reports no stored, pending or permanent codes." else "None saved. Connect the adapter on the Pulse tab to read the car's codes.",
                    color = LocalExtra.current.muted)
            }
            items(open, key = { it.id }) { c ->
                SectionCard(Modifier.clickable(onClickLabel = "What ${c.code} means") { nav.navigate("code/$vehicleId/${c.code}") }) {
                    CodeHead(c, v.mileage_unit, more = true)
                    when (c.status) {
                        "pending" -> Text("Pending: seen once. It becomes stored (and lights the check engine light) if it happens again.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                        "permanent" -> Text("Permanent: it can't be cleared. It goes away by itself after the car confirms the fix over a few drives.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                    }
                    if (c.freeze.isNotEmpty()) { HorizontalDivider(); FreezeFrame(c, v.mileage_unit) }
                    Text("What it means and how to fix it", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** To History > Diagnostics of the vehicle: back to it when it's underneath, or open it. */
fun NavHostController.openHistory(vehicleId: String) {
    com.ratchetwrench.app.ui.screens.VehicleTabRequest.kind = "diagnostics"
    if (!popBackStack("vehicle/{id}", inclusive = false)) navigate("vehicle/$vehicleId") { launchSingleTop = true }
}

private fun online(context: android.content.Context): Boolean = runCatching {
    val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
    cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
}.getOrDefault(true)

/** One code: what it means, whether to keep driving, the usual causes beside this vehicle's own history, and a search for the fix. */
@Composable
fun CodeScreen(nav: NavHostController, vehicleId: String, code: String) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val vehicle by repo.db.vehicles().observe(vehicleId).collectAsState(initial = null)
    val codes by repo.db.diag().observeCodes(vehicleId).collectAsState(initial = emptyList())
    val entries by repo.db.entries().observeFor(vehicleId).collectAsState(initial = emptyList())
    val v = vehicle ?: return
    val c = codes.filter { it.code == code }.sortedWith(compareByDescending<DiagCode> { it.open }.thenByDescending { it.first_seen }).firstOrNull()
    val help = remember(code) { CodeHelp.of(code) }
    val query = CodeHelp.query(v.year, v.make, v.model, code, c?.description ?: com.ratchetwrench.app.data.DtcCatalog.describe(ctx, code))
    var net by remember { mutableStateOf(online(ctx)) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { net = online(ctx); onPauseOrDispose { } }
    fun search(site: String) = com.ratchetwrench.app.ui.screens.openLink(ctx, site + java.net.URLEncoder.encode(query, "UTF-8"))
    val muted = LocalExtra.current.muted
    Scaffold(topBar = { TopBar(code, onBack = { nav.safeBack() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionCard {
                if (c != null) CodeHead(c, v.mileage_unit, more = false)
                Text(help.meaning)
            }
            val edge = if (help.urgent) CodeOrange else MaterialTheme.colorScheme.outline
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (help.urgent) CodeOrange.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surface)
                .border(1.dp, edge, RoundedCornerShape(16.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Can I keep driving?", fontWeight = FontWeight.Bold)
                Text(help.driving)
            }
            if (code in LEAN) SectionCard {
                Column { Text("Find the cause", fontWeight = FontWeight.Bold); Text("A one-minute test tells an air leak from a fuel problem.", color = muted) }
                PrimaryButton("Test for an air leak", null, Modifier.fillMaxWidth()) { nav.navigate("leak/${v.id}") }
            }
            if (help.causes.isNotEmpty()) SectionCard {
                Column { Text("Common causes", fontWeight = FontWeight.Bold); Text("Checked against your service history", style = MaterialTheme.typography.bodySmall, color = muted) }
                help.causes.forEach { cause ->
                    val last = entries.filter { it.type_key in cause.parts }.maxByOrNull { it.date }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(cause.name, Modifier.weight(1f))
                        if (cause.parts.isNotEmpty()) Text(last?.let { "${com.ratchetwrench.app.domain.Catalog.typeLabel(ctx, it.type_key)}, ${prettyDate(it.date)}" } ?: "no record yet", Modifier.weight(0.8f),
                            style = MaterialTheme.typography.bodySmall, color = muted, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                    }
                }
            }
            SectionCard {
                Column { Text("Search online for your car", fontWeight = FontWeight.Bold)
                    Text(if (net) "Opens your browser. Only the words below are sent." else "No internet right now. Everything above works without it.", style = MaterialTheme.typography.bodySmall, color = muted) }
                Text(query, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp))
                PrimaryButton("Search how to fix it", "external", Modifier.fillMaxWidth(), enabled = net) { search("https://www.google.com/search?q=") }
                SecondaryButton("Find a video", null, Modifier.fillMaxWidth(), enabled = net) { search("https://www.youtube.com/results?search_query=") }
            }
            if (c != null && c.freeze.isNotEmpty()) SectionCard { FreezeFrame(c, v.mileage_unit) }
        }
    }
}

/** A paired Bluetooth device: its name and address. */
data class Paired(val name: String, val address: String)

/** Paired devices, likely adapters first.  Empty when Bluetooth is missing, off or not allowed. */
@SuppressLint("MissingPermission")
fun pairedDevices(context: android.content.Context): List<Paired> = runCatching {
    if (!Pulse.hasPermission(context)) return emptyList()
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
    val likely = Regex("obd|elm|vlink|veepeak|vgate|konnwei|carista|bafx|scan|icar", RegexOption.IGNORE_CASE)
    adapter.bondedDevices.orEmpty().map { Paired(it.name ?: it.address, it.address) }
        .sortedWith(compareBy({ !likely.containsMatchIn(it.name) }, { it.name.lowercase() }))
}.getOrDefault(emptyList())

/** Settings > OBD-II adapter: how to plug it in, choose the adapter, check it, choose the vehicle, and the quiet code check. */
@Composable
fun AdapterScreen(nav: NavHostController) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val all by repo.db.vehicles().observeAll().collectAsState(initial = emptyList())
    val vehicles = remember(all) { all.filter { it.kind != "motorcycle" } }   // no Pulse on motorcycles (D194)
    var address by remember { mutableStateOf(repo.store.obdAddress) }
    var vehicleId by remember { mutableStateOf(repo.store.obdVehicle) }
    var auto by remember { mutableStateOf(repo.store.obdAutoCheck) }
    var paired by remember { mutableStateOf(pairedDevices(ctx)) }
    var allowed by remember { mutableStateOf(Pulse.hasPermission(ctx)) }
    var checkResult by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var checkJob by remember { mutableStateOf<Job?>(null) }
    var denied by remember { mutableStateOf(false) }
    val ask = rememberBluetoothAsk(onDenied = { denied = true }) { allowed = true; denied = false; paired = pairedDevices(ctx) }
    fun use(name: String, addr: String) {
        if (addr != address && Pulse.state.value.phase != "off") Pulse.disconnect()
        repo.store.obdAddress = addr; repo.store.obdName = name; address = addr; checkResult = null
        PulseCheckWorker.schedule(ctx)
    }
    androidx.compose.runtime.LaunchedEffect(vehicles) {
        // One vehicle: it's that one.  The vehicle was deleted: choose again.
        if (all.isNotEmpty() && vehicles.none { it.id == vehicleId }) { vehicleId = if (vehicles.size == 1) vehicles[0].id else ""; repo.store.obdVehicle = vehicleId }
    }

    Scaffold(topBar = { TopBar("OBD-II adapter", onBack = { nav.safeBack() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SectionCard {
                Text("Plug in once", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                listOf("Plug the adapter into the OBD-II port under the dashboard, near the steering column.",
                    "Turn the ignition on. The engine can stay off.",
                    "Pair it once in Android's Bluetooth settings (the PIN is usually 1234 or 0000), then choose it below.").forEachIndexed { i, t ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("${i + 1}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Text(t, Modifier.weight(1f))
                    }
                }
                Text("Works with Bluetooth ELM327 adapters such as OBDLink, Veepeak and vLinker. Bluetooth LE-only adapters aren't supported yet.",
                    style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
            }
            SectionCard {
                Text("Paired adapters", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (!allowed) {
                    Text("To list your adapters, allow Nearby devices. Ratchet Wrench only talks to the adapter you choose.", color = LocalExtra.current.muted)
                    if (denied) Text("Not allowed. You can turn it on in Android settings > Apps > Ratchet Wrench > Permissions.", color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                    PrimaryButton("Allow Nearby devices", "bluetooth", Modifier.fillMaxWidth()) { ask() }
                } else if (paired.isEmpty()) Text("Nothing paired yet. Tap “Pair a new adapter”, pair it, then come back.", color = LocalExtra.current.muted)
                (if (allowed) paired else emptyList()).forEach { d -> AdapterRow(d.name, d.address, d.address == address) { use(d.name, d.address) } }
                AdapterRow("Demo adapter", "No car needed: shows how Pulse works", address == "demo") { use("Demo adapter", "demo") }
                SecondaryButton("Pair a new adapter", "bluetooth", Modifier.fillMaxWidth()) {
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
                if (allowed) TextButton({ paired = pairedDevices(ctx) }) { Text("Refresh the list") }
            }
            if (address.isNotEmpty()) SectionCard {
                Text("Check the adapter", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (checking) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        WrenchLoader(size = 48.dp, contentDescription = "Checking the adapter"); Text("Talking to the adapter… (up to 20 seconds)", Modifier.weight(1f))
                    }
                    SecondaryButton("Cancel", null, Modifier.fillMaxWidth()) { checkJob?.cancel(); checking = false }
                } else {
                    checkResult?.let { r -> Text(r, color = if (r.startsWith("Adapter answered")) LocalExtra.current.ok else MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold) }
                    SecondaryButton("Check adapter", "check", Modifier.fillMaxWidth()) {
                        checking = true
                        checkJob = scope.launch { try { checkResult = Pulse.check(ctx, address) } finally { checking = false } }
                    }
                }
            }
            SectionCard {
                Text("Connection details", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("How the adapter and the car answer, and why a connection dropped. One tap copies it all.", color = LocalExtra.current.muted)
                SecondaryButton("Open connection details", null, Modifier.fillMaxWidth()) { nav.navigate("obd-connection") }
            }
            SectionCard {
                Text("Home screen widgets", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("One tap connects and starts recording.", color = LocalExtra.current.muted)
                var cant by remember { mutableStateOf(false) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Add 1 by 4", "plus", Modifier.weight(1f)) { cant = !com.ratchetwrench.app.data.PulseWidgets.add(ctx, wide = true) }
                    SecondaryButton("Add 1 by 1", "plus", Modifier.weight(1f)) { cant = !com.ratchetwrench.app.data.PulseWidgets.add(ctx, wide = false) }
                }
                if (cant) Text("Your home screen doesn't take widgets from here. Hold a finger on it, tap Widgets, then Ratchet Wrench.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
            }
            SectionCard {
                Text("Vehicle", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Which vehicle is the adapter plugged into?", color = LocalExtra.current.muted)
                if (vehicles.isEmpty()) Text("Add a car first. Pulse doesn't work with motorcycles.", color = LocalExtra.current.muted)
                vehicles.forEach { v ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(v.id == vehicleId, role = Role.RadioButton) { vehicleId = v.id; repo.store.obdVehicle = v.id },
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(v.id == vehicleId, null)
                        Text(v.fullName().ifBlank { v.displayName() }, Modifier.padding(start = 8.dp))
                    }
                }
            }
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Check for codes when the car is on", fontWeight = FontWeight.Bold)
                        Text("Quietly, every 15 minutes or so. You're only notified when a new code is found.",
                            style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                    }
                    Switch(auto, { auto = it; repo.store.obdAutoCheck = it; PulseCheckWorker.schedule(ctx) })
                }
            }
        }
    }
}

@Composable
private fun AdapterRow(name: String, detail: String, inUse: Boolean, onUse: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Use $name", enabled = !inUse, onClick = onUse).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        UiIcon("bluetooth", Modifier.size(22.dp), if (inUse) PulseGreen else LocalExtra.current.muted)
        Column(Modifier.weight(1f)) {
            Text(name, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
        }
        if (inUse) Pill("In use", LocalExtra.current.okSoft, LocalExtra.current.ok) else TextButton(onUse) { Text("Use") }
    }
}
