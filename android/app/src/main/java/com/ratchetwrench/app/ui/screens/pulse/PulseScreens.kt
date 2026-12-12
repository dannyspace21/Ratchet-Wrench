// PulseScreens.kt — Trouble codes (one list, Add to History and Clear Codes docked at the bottom) and Settings > OBD-II adapter (D141).
package com.ratchetwrench.app.ui.screens.pulse

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.Pulse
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

/** Every open code in one scrolling list, each with what it means and its freeze frame. */
@Composable
fun TroubleCodesScreen(nav: NavHostController, vehicleId: String) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val vehicle by repo.db.vehicles().observe(vehicleId).collectAsState(initial = null)
    val codes by repo.db.diag().observeCodes(vehicleId).collectAsState(initial = emptyList())
    val st by Pulse.state.collectAsState()
    val on = st.phase == "on" && st.vehicleId == vehicleId
    val open = codes.filter { it.open }.sortedWith(compareBy({ listOf("permanent", "stored", "pending").indexOf(it.status) }, { it.code }))
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    val unit = vehicle?.mileage_unit ?: "mi"
    fun say(m: String) = scope.launch { snack.showSnackbar(m) }

    Scaffold(
        topBar = { TopBar("Trouble codes", onBack = { nav.safeBack() }) },
        snackbarHost = { SnackbarHost(snack) },
        // Docked: always at the bottom of the screen, whatever the list's length.
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!on && open.isNotEmpty()) Text("Connect the adapter (Pulse tab) to clear codes.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val allIn = open.isNotEmpty() && open.all { it.in_history }
                        SecondaryButton(if (allIn) "In History" else "Add to History", "check", Modifier.weight(1f), enabled = open.isNotEmpty() && !allIn && busy == null) {
                            scope.launch { repo.db.diag().addOpenToHistory(vehicleId); Pulse.syncSoon(ctx); say("Added to History > Diagnostics.") }
                        }
                        Button({ confirm = true }, Modifier.weight(1f).heightIn(min = 52.dp), enabled = on && open.isNotEmpty() && busy == null,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)) {
                            Text("Clear Codes", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (open.isEmpty()) "No trouble codes" else "${open.size} code${if (open.size == 1) "" else "s"} · ${vehicle?.displayName() ?: ""}",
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
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(c.code, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = CodeOrange)
                        StatusChip(c.status)
                        if (c.in_history) Pill("In History", LocalExtra.current.okSoft, LocalExtra.current.ok)
                    }
                    Text(c.description, fontWeight = FontWeight.SemiBold)
                    Text(listOfNotNull("First seen ${prettyDate(c.first_seen.take(10))}", c.mileage?.let { miles(it, unit) }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                    when (c.status) {
                        "pending" -> Text("Pending: seen once. It becomes stored (and lights the check engine light) if it happens again.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                        "permanent" -> Text("Permanent: it can't be cleared. It goes away by itself after the car confirms the fix over a few drives.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                    }
                    val ff = c.freezeValues()
                    if (ff.isNotEmpty()) {
                        HorizontalDivider()
                        Text("FREEZE FRAME · when the code was set", style = MaterialTheme.typography.labelMedium, color = LocalExtra.current.muted)
                        ff.entries.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { (k, x) -> val p = Pids.byKey[k]
                                    if (p != null) Text("${p.label}: ${Pids.text(p, x, unit)}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall) }
                                if (row.size == 1) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Clear Codes?") },
        text = { Text("This tells the car to erase its trouble codes and freeze frames and turn the check engine light off. It also resets the " +
            "emissions readiness checks, so an inspection may not pass until you've driven a few days.\n\nIt doesn't fix anything: if the problem is " +
            "still there, the code comes back.\n\nThe codes and their freeze frames are saved to History first. Permanent codes stay until the car confirms the fix.") },
        confirmButton = { TextButton({
            confirm = false; busy = "Clearing codes…"
            scope.launch { val m = Pulse.clearCodes(ctx); busy = null; say(m) }
        }) { Text("Clear Codes", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } })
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
    val vehicles by repo.db.vehicles().observeAll().collectAsState(initial = emptyList())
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
        if (vehicles.isNotEmpty() && vehicles.none { it.id == vehicleId }) { vehicleId = if (vehicles.size == 1) vehicles[0].id else ""; repo.store.obdVehicle = vehicleId }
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
                Text("Vehicle", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Which vehicle is the adapter plugged into?", color = LocalExtra.current.muted)
                if (vehicles.isEmpty()) Text("Add a vehicle first.", color = LocalExtra.current.muted)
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
