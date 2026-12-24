// PulseUi.kt — Pulse on the phone (issue #21, D141): the green light and quick look on the vehicle page, the Pulse tab, the code card
// under "Add reminder", the Garage card's code line, and History's Diagnostics rows.  The connection itself is data/Pulse.kt.
package com.ratchetwrench.app.ui.screens.pulse

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.DiagCode
import com.ratchetwrench.app.data.DiagEvent
import com.ratchetwrench.app.data.Pulse
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.domain.obd.DtcText
import com.ratchetwrench.app.domain.obd.LiveAlert
import com.ratchetwrench.app.domain.obd.Pid
import com.ratchetwrench.app.domain.obd.Pids
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.Pill
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.UiIcon
import com.ratchetwrench.app.ui.miles
import com.ratchetwrench.app.ui.prettyDate
import com.ratchetwrench.app.ui.screens.ListRow
import kotlinx.coroutines.launch

/** The connected light's green. */
val PulseGreen = Color(0xFF22C55E)
/** Trouble codes are orange everywhere (Garage, Reminders, Pulse). */
val CodeOrange = Color(0xFFEA580C)

fun codesText(n: Int) = "$n pending code${if (n == 1) "" else "s"}"

/** A soft, slowly pulsing green light: only while the adapter is connected to THIS vehicle.  Nothing at all otherwise. */
@Composable
fun PulseLight(vehicleId: String, onClick: () -> Unit) {
    val st by Pulse.state.collectAsState()
    if (st.phase != "on" || st.vehicleId != vehicleId) return
    val t = rememberInfiniteTransition(label = "pulse-light")
    val a by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "glow")
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClickLabel = "Open the quick look", role = Role.Button, onClick = onClick)
        .semantics { contentDescription = "Adapter connected" }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(24.dp).graphicsLayer { alpha = 0.15f + a * 0.3f; scaleX = 0.75f + a * 0.35f; scaleY = 0.75f + a * 0.35f }.clip(CircleShape).background(PulseGreen))
        Box(Modifier.size(11.dp).clip(CircleShape).background(PulseGreen))
    }
}

/** One live value in a small tile. */
@Composable
fun ReadingTile(p: Pid, value: Double?, unit: String, modifier: Modifier = Modifier) {
    val text = value?.let { Pids.text(p, it, unit) } ?: "—"
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp)
        .semantics(mergeDescendants = true) { contentDescription = "${p.label}: $text" }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(p.label, style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun TileGrid(pids: List<Pid>, live: Map<String, Double>, unit: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        pids.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { ReadingTile(it, live[it.key], unit, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** Tapping the green light: connection, four live readings, the code count, Open Pulse and Disconnect. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PulseQuickSheet(v: Vehicle, onOpenPulse: () -> Unit, onOpenCodes: () -> Unit, onDismiss: () -> Unit) {
    val repo = LocalRepo.current
    val st by Pulse.state.collectAsState()
    val live by Pulse.live.collectAsState()
    val codes by repo.db.diag().observeCodes(v.id).collectAsState(initial = emptyList())
    val open = codes.count { it.open }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(PulseGreen))
                Column(Modifier.weight(1f)) {
                    Text("Connected · ${st.adapter}", fontWeight = FontWeight.Bold)
                    Text("${st.values} values this car reports", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                }
            }
            TileGrid(Pids.QUICK.mapNotNull { Pids.byKey[it] }, live, v.mileage_unit)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onOpenCodes).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(if (open == 0) "No trouble codes" else codesText(open), color = if (open == 0) LocalExtra.current.ok else CodeOrange,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                UiIcon("chevron_right", Modifier.size(18.dp), LocalExtra.current.muted)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Open Pulse", "pulse", Modifier.weight(1f), onClick = onOpenPulse)
                SecondaryButton("Disconnect", null, Modifier.weight(1f)) { Pulse.disconnect(); onDismiss() }
            }
        }
    }
}

/** How far the look for the manufacturer's own sensors has got (MakerScan). */
@Composable
private fun SearchLine(s: Pulse.Search) {
    val muted = LocalExtra.current.muted
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (s.done) { Text("${s.total} manufacturer sensors checked, ${s.found} found", style = MaterialTheme.typography.bodySmall, color = muted); return@Column }
        Text("Looking for more sensors: ${s.checked} of ${s.total}, ${s.found} found", style = MaterialTheme.typography.bodySmall, color = muted)
        Box(Modifier.fillMaxWidth().heightIn(min = 6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
            Box(Modifier.fillMaxWidth(s.checked.toFloat() / s.total).heightIn(min = 6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
        }
        Text(if (s.paused) "Paused while you drive. It goes on at the next stop." else "It goes on whenever the car is standing still.", style = MaterialTheme.typography.bodySmall, color = muted)
    }
}

/** Connect / connecting / connected, for the Pulse tab. */
@Composable
private fun ConnectionCard(nav: NavHostController, v: Vehicle) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val st by Pulse.state.collectAsState()
    val search by Pulse.search.collectAsState()
    val address = repo.store.obdAddress
    var asked by remember { mutableStateOf<String?>(null) }
    fun go() { repo.store.obdVehicle = v.id; Pulse.connect(ctx, v.id) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) go() else asked = "Pulse needs the Nearby devices permission to talk to the adapter. You can allow it in Android settings."
    }
    SectionCard {
        when {
            address.isEmpty() -> {
                Text("No adapter yet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Plug a Bluetooth OBD-II adapter into the port under the dashboard, then choose it in Settings.", color = LocalExtra.current.muted)
                PrimaryButton("Set up adapter", "bluetooth", Modifier.fillMaxWidth()) { nav.navigate("obd-adapter") }
            }
            st.phase == "on" && st.vehicleId == v.id -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(PulseGreen))
                    Column(Modifier.weight(1f)) {
                        Text("Connected · ${st.adapter}", fontWeight = FontWeight.Bold)
                        Text("${st.values} values this car reports", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                    }
                    SecondaryButton("Stop", null) { Pulse.disconnect() }
                }
                search?.let { SearchLine(it) }
            }
            st.phase == "connecting" && st.vehicleId == v.id -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    com.ratchetwrench.app.ui.WrenchLoader(size = 56.dp, contentDescription = "Connecting")
                    Text(st.message ?: "Connecting…", Modifier.weight(1f))
                }
                SecondaryButton("Cancel", null, Modifier.fillMaxWidth()) { Pulse.disconnect() }
            }
            else -> {
                val other = st.phase == "on" || st.phase == "connecting"
                Text(repo.store.obdName.ifBlank { "Adapter" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                when {
                    other -> Text("The adapter is connected to another vehicle. Connecting here stops that.", color = LocalExtra.current.muted)
                    st.phase == "error" && st.vehicleId == v.id -> Text(st.message ?: "Couldn't connect.", color = MaterialTheme.colorScheme.error)
                    else -> Text("Plug it in and turn the ignition on, then connect.", color = LocalExtra.current.muted)
                }
                asked?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                PrimaryButton("Connect", "bluetooth", Modifier.fillMaxWidth()) {
                    if (address != "demo" && Build.VERSION.SDK_INT >= 31 && !Pulse.hasPermission(ctx)) perm.launch(Manifest.permission.BLUETOOTH_CONNECT) else go()
                }
            }
        }
    }
}

/** A reading past its safe limit: what is wrong, the reading, and what to do.  Red means now. */
@Composable
private fun AlertCard(a: LiveAlert, live: Map<String, Double>, unit: String) {
    val color = if (a.high) MaterialTheme.colorScheme.error else CodeOrange
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(color.copy(alpha = 0.10f)).border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
        .padding(14.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val value = Pids.byKey[a.reading]?.let { p -> live[a.reading]?.let { "${p.label} ${Pids.text(p, it, unit)}" } }
        Text(a.title, fontWeight = FontWeight.Bold, color = color)
        value?.let { Text(it, fontWeight = FontWeight.SemiBold) }
        Text(a.advice, style = MaterialTheme.typography.bodySmall)
    }
}

/** The vehicle's Pulse tab (after Sauron): connection, the codes card, and every live reading the car reports. */
@Composable
fun PulseTab(nav: NavHostController, v: Vehicle) {
    val repo = LocalRepo.current
    val st by Pulse.state.collectAsState()
    val live by Pulse.live.collectAsState()
    val available by Pulse.available.collectAsState()
    val alerts by Pulse.alerts.collectAsState()
    val codes by repo.db.diag().observeCodes(v.id).collectAsState(initial = emptyList())
    val open = codes.filter { it.open }
    val on = st.phase == "on" && st.vehicleId == v.id
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ConnectionCard(nav, v) }
        if (on) items(alerts, key = { "alert-${it.key}" }) { AlertCard(it, live, v.mileage_unit) }
        if (on || codes.isNotEmpty()) item {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                .background(if (open.isEmpty()) MaterialTheme.colorScheme.surface else CodeOrange.copy(alpha = 0.10f))
                .border(1.dp, if (open.isEmpty()) MaterialTheme.colorScheme.outline else CodeOrange.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                .clickable(onClickLabel = "Open Trouble codes") { nav.navigate("codes/${v.id}") }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(if (open.isEmpty()) "No trouble codes" else codesText(open.size), fontWeight = FontWeight.Bold,
                        color = if (open.isEmpty()) LocalExtra.current.ok else CodeOrange)
                    Text(if (open.isEmpty()) "Checked ${codes.maxOfOrNull { it.last_seen }?.let { prettyDate(it.take(10)) } ?: "every minute while connected"}"
                        else open.take(2).joinToString(" · ") { it.code } + if (open.size > 2) " · …" else "",
                        style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                }
                UiIcon("chevron_right", Modifier.size(18.dp), LocalExtra.current.muted)
            }
        }
        if (on) {
            item { Text("LIVE READINGS", style = MaterialTheme.typography.labelMedium, color = LocalExtra.current.muted, modifier = Modifier.padding(top = 4.dp)) }
            for ((group, title) in Pids.GROUPS) {
                val rows = available.filter { it.group == group }.chunked(2)
                if (rows.isEmpty()) continue
                item(key = "h-$group") { Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp)) }
                items(rows, key = { it[0].key }) { TileGrid(it, live, v.mileage_unit) }
            }
            item { Text("The readings that move while driving refresh every second or so and the rest take turns. A reading of each is saved for Sauron as you go.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted) }
            if (available.any { it.code == Pids.MAKER }) item { Text("The manufacturer's own sensors come from an open list. They aren't confirmed on every model, so check one that looks wrong before acting on it.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted) }
        }
    }
}

/** Under "Add reminder": each open code and what it means (no readings).  Nothing when there are none. */
@Composable
fun ReminderCodesCard(nav: NavHostController, v: Vehicle) {
    val repo = LocalRepo.current
    val codes by repo.db.diag().observeCodes(v.id).collectAsState(initial = emptyList())
    val open = codes.filter { it.open }
    if (open.isEmpty()) return
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CodeOrange.copy(alpha = 0.10f))
        .border(1.dp, CodeOrange.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
        .clickable(onClickLabel = "Open Trouble codes") { nav.navigate("codes/${v.id}") }.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(codesText(open.size), fontWeight = FontWeight.Bold, color = CodeOrange)
        open.take(4).forEach { c ->
            Text(c.code + " · " + c.description, style = MaterialTheme.typography.bodyMedium)
        }
        if (open.size > 4) Text("and ${open.size - 4} more", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
    }
}

/** The Garage card's line: only when the vehicle has open codes. */
@Composable
fun GarageCodesLine(n: Int) {
    if (n <= 0) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(CodeOrange))
        Text(codesText(n), color = CodeOrange, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
    }
}

/** One saved code as a history row: Open (orange) until it clears. */
@Composable
fun DiagCodeRow(c: DiagCode, unit: String, onClick: (() -> Unit)?) {
    ListRow(onClick = onClick) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(CodeOrange.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
            UiIcon("pulse", Modifier.size(22.dp), CodeOrange)
        }
        Column(Modifier.weight(1f)) {
            Text("${c.code} · ${c.description}", fontWeight = FontWeight.Bold, maxLines = 2)
            Text(listOfNotNull("Found ${prettyDate(c.first_seen.take(10))}", c.mileage?.let { miles(it, unit) },
                c.cleared_at?.let { (if (c.cleared_by == "car") "went away " else "cleared ") + prettyDate(it.take(10)) }).joinToString(" · "),
                color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
        }
        if (c.open) Pill("Open", CodeOrange.copy(alpha = 0.14f), CodeOrange) else Pill("Cleared", LocalExtra.current.okSoft, LocalExtra.current.ok)
    }
}

/** History > Diagnostics: codes found (newest first) and each time codes were cleared, in date order. */
fun LazyListScope.diagnosticsItems(nav: NavHostController, v: Vehicle, codes: List<DiagCode>, events: List<DiagEvent>) {
    val rows: List<Pair<String, Any>> = (codes.filter { it.in_history }.map { it.first_seen to it } + events.map { it.at to it }).sortedByDescending { it.first }
    if (rows.isEmpty()) {
        item { Text("No diagnostics yet. Codes you add to History from Pulse, and each time codes are cleared, show here.", color = LocalExtra.current.muted) }
        return
    }
    items(rows, key = { (it.second as? DiagCode)?.id ?: (it.second as DiagEvent).id }) { (_, x) ->
        when (x) {
            is DiagCode -> DiagCodeRow(x, v.mileage_unit, if (x.open) ({ nav.navigate("codes/${v.id}") }) else null)
            is DiagEvent -> ListRow {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(LocalExtra.current.okSoft), contentAlignment = Alignment.Center) {
                    UiIcon("check", Modifier.size(22.dp), LocalExtra.current.ok)
                }
                Column(Modifier.weight(1f)) {
                    Text("Codes cleared", fontWeight = FontWeight.Bold)
                    if (x.codes.isNotBlank()) Text(x.codes.split(',').joinToString(", "))
                    Text(listOfNotNull(prettyDate(x.at.take(10)), x.mileage?.let { miles(it, v.mileage_unit) }).joinToString(" · "),
                        color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** The numbers Metrics and Sauron show for diagnostics. */
data class DiagSummary(val found: Int, val open: Int, val clears: Int, val lastCleared: String?, val mostFrequent: Pair<String, Int>?)

fun diagSummary(codes: List<DiagCode>, events: List<DiagEvent>): DiagSummary {
    val freq = codes.groupingBy { it.code }.eachCount().maxWithOrNull(compareBy<Map.Entry<String, Int>>({ it.value }, { it.key }))
    return DiagSummary(codes.size, codes.count { it.open }, events.size, events.maxOfOrNull { it.at }, freq?.let { it.key to it.value })
}

/** Metrics' Diagnostics card (only when there is something to count). */
@Composable
fun DiagnosticsMetricsCard(nav: NavHostController, v: Vehicle) {
    val repo = LocalRepo.current
    val codes by repo.db.diag().observeCodes(v.id).collectAsState(initial = emptyList())
    val events by repo.db.diag().observeEvents(v.id).collectAsState(initial = emptyList())
    if (codes.isEmpty() && events.isEmpty()) return
    val s = diagSummary(codes, events)
    SectionCard(Modifier.clickable(onClickLabel = "Open Trouble codes") { nav.navigate("codes/${v.id}") }) {
        Text("Diagnostics", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Codes found" to s.found.toString(), "Open" to s.open.toString(), "Times cleared" to s.clears.toString()).forEach { (l, n) ->
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp)
                    .semantics(mergeDescendants = true) {}) {
                    Text(n, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = if (l == "Open" && s.open > 0) CodeOrange else Color.Unspecified)
                    Text(l, style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                }
            }
        }
        val facts = listOfNotNull(s.lastCleared?.let { "Last cleared ${prettyDate(it.take(10))}" },
            s.mostFrequent?.takeIf { it.second > 1 }?.let { "${it.first} came back ${it.second} times" })
        if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
    }
}

/** The status words and colour for a code's card. */
@Composable
fun StatusChip(status: String) {
    val label = DtcText.STATUS_LABEL[status] ?: status
    when (status) {
        "pending" -> Pill(label, MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurface)
        "permanent" -> Pill(label, MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
        else -> Pill(label, CodeOrange.copy(alpha = 0.14f), CodeOrange)
    }
}

/** Ask once for Nearby devices (Android 12+); [then] runs once it is allowed. */
@Composable
fun rememberBluetoothAsk(onDenied: () -> Unit, then: () -> Unit): () -> Unit {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) then() else onDenied() }
    return { if (Build.VERSION.SDK_INT >= 31 && !Pulse.hasPermission(ctx)) launcher.launch(Manifest.permission.BLUETOOTH_CONNECT) else then() }
}

@Composable
internal fun rememberScopeLaunch(): (suspend () -> Unit) -> Unit {
    val scope = rememberCoroutineScope()
    return { block -> scope.launch { block() } }
}
