// PulseUi.kt — Pulse on the phone (issue #21, D141): the green light and quick look on the vehicle page, the connection card, the code card
// under "Add reminder", the Garage card's code line, and History's Diagnostics rows.  The connection itself is data/Pulse.kt; the
// Pulse tab's pages are in PulsePages.kt.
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.drawscope.scale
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
/** "1 stored code", "2 pending codes"; "2 trouble codes" when they are of different kinds. */
fun codesText(open: List<DiagCode>): String = open.map { it.status }.distinct().singleOrNull().let { s ->
    "${open.size} ${if (s == null) "trouble" else s} code${if (open.size == 1) "" else "s"}" }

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

/** One live value in a small tile.  Tap = its graph; the star pins it to the top (both only on the Live page).  [hot] = past a safe limit. */
@Composable
fun ReadingTile(p: Pid, value: Double?, unit: String, modifier: Modifier = Modifier, hot: Boolean = false, pinned: Boolean? = null, onPin: () -> Unit = {}, onClick: (() -> Unit)? = null) {
    val text = value?.let { Pids.text(p, it, unit) } ?: "—"
    Box(modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant).then(if (onClick != null) Modifier.clickable(onClickLabel = "Show its graph", onClick = onClick) else Modifier)) {
        Column(Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = if (pinned == null) 12.dp else 38.dp)
            .semantics(mergeDescendants = true) { contentDescription = "${p.label}: $text" }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(p.label, style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, color = if (hot) MaterialTheme.colorScheme.error else Color.Unspecified)
        }
        if (pinned != null) Box(Modifier.align(Alignment.TopEnd).size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onPin)
            .semantics { contentDescription = if (pinned) "Unpin ${p.label}" else "Pin ${p.label}" }, contentAlignment = Alignment.Center) { Star(pinned) }
    }
}

private const val STAR = "m12 3 2.7 5.6 6.1.8-4.5 4.2 1.1 6.1L12 16.8l-5.4 2.9 1.1-6.1L3.2 9.4l6.1-.8z"
/** Filled when pinned. */
@Composable
private fun Star(on: Boolean) {
    val path = remember { androidx.compose.ui.graphics.vector.PathParser().parsePathString(STAR).toPath() }
    val color = if (on) MaterialTheme.colorScheme.primary else LocalExtra.current.muted
    androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
        scale(size.width / 24, size.height / 24, androidx.compose.ui.geometry.Offset.Zero) {
            if (on) drawPath(path, color)
            drawPath(path, color, style = androidx.compose.ui.graphics.drawscope.Stroke(2f, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        }
    }
}

/** Two to a row. */
@Composable
internal fun TileGrid(pids: List<Pid>, tile: @Composable (Pid, Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        pids.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { tile(it, Modifier.weight(1f)) }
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
            TileGrid(Pids.QUICK.mapNotNull { Pids.byKey[it] }) { p, m -> ReadingTile(p, live[p.key], v.mileage_unit, m) }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onOpenCodes).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(if (open == 0) "No trouble codes" else codesText(codes.filter { it.open }), color = if (open == 0) LocalExtra.current.ok else CodeOrange,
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
        Text(if (s.stopped) "Paused for this drive, because the connection dropped." else if (s.paused) "Paused while you drive. It goes on at the next stop." else "It goes on whenever the car is standing still.", style = MaterialTheme.typography.bodySmall, color = muted)
    }
}

/** Connect / connecting / connected, for the Pulse tab. */
@Composable
internal fun ConnectionCard(nav: NavHostController, v: Vehicle) {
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
                st.otherVin?.let { read ->
                    Text("Is this the right car?", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                    Text("The car's VIN: $read\nSaved here: ${v.vin}")
                    Text("The mileage isn't updated until you confirm. If the saved VIN has a typo, correct it in Edit vehicle.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                    PrimaryButton("Yes, this is the car", "check", Modifier.fillMaxWidth()) { Pulse.thisIsTheCar(ctx) }
                }
                st.odometerAsk?.let { car ->
                    val unit = v.mileage_unit
                    Text("Use the car's odometer?", fontWeight = FontWeight.Bold)
                    Text("The car says ${"%,d".format(car)} $unit." + (v.current_mileage?.let { " The app has ${"%,d".format(it)} $unit." } ?: ""))
                    Text("If the first number is what your dash shows, the mileage follows it from now on.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                    PrimaryButton("Use the car's mileage", "check", Modifier.fillMaxWidth()) { Pulse.odometerIs(ctx, true) }
                    SecondaryButton("That's not what the dash shows", null, Modifier.fillMaxWidth()) { Pulse.odometerIs(ctx, false) }
                }
                if (st.odometerOn) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Mileage comes from the car's odometer", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                    androidx.compose.material3.TextButton({ Pulse.odometerIs(ctx, false) }) { Text("Not right?") }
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
                if (st.phase == "error" && st.vehicleId == v.id) androidx.compose.material3.TextButton({ nav.navigate("obd-connection") }) { Text("Connection details") }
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
internal fun AlertCard(a: LiveAlert, live: Map<String, Double>, unit: String) {
    val color = if (a.high) MaterialTheme.colorScheme.error else CodeOrange
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(color.copy(alpha = 0.10f)).border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
        .padding(14.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val value = Pids.byKey[a.reading]?.let { p -> live[a.reading]?.let { "${p.label} ${Pids.text(p, it, unit)}" } }
        Text(a.title, fontWeight = FontWeight.Bold, color = color)
        value?.let { Text(it, fontWeight = FontWeight.SemiBold) }
        Text(a.advice, style = MaterialTheme.typography.bodySmall)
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
            Text(listOfNotNull("Found ${prettyDay(c.first_seen)}", c.mileage?.let { miles(it, unit) },
                c.cleared_at?.let { (if (c.cleared_by == "car") "went away " else "cleared ") + prettyDay(it) }).joinToString(" · "),
                color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
        }
        if (c.open) Pill("Open", CodeOrange.copy(alpha = 0.14f), CodeOrange) else Pill("Cleared", LocalExtra.current.okSoft, LocalExtra.current.ok)
    }
}

/** History > Diagnostics: codes found (newest first) and each time codes were cleared, in date order. */
fun LazyListScope.diagnosticsItems(nav: NavHostController, v: Vehicle, codes: List<DiagCode>, events: List<DiagEvent>, onClear: (DiagEvent) -> Unit) {
    val rows: List<Pair<String, Any>> = (codes.filter { it.in_history }.map { it.first_seen to it } + events.map { it.at to it }).sortedByDescending { it.first }
    if (rows.isEmpty()) {
        item { Text("No diagnostics yet. Codes you add to History from Pulse, and each time codes are cleared, show here.", color = LocalExtra.current.muted) }
        return
    }
    items(rows, key = { (it.second as? DiagCode)?.id ?: (it.second as DiagEvent).id }) { (_, x) -> DiagRow(nav, v, x, onClear) }
}

/** A code found, or a clear, as one row (History > Diagnostics and Pulse > Codes). */
@Composable
internal fun DiagRow(nav: NavHostController, v: Vehicle, x: Any, onClear: (DiagEvent) -> Unit) {
    when (x) {
        is DiagCode -> DiagCodeRow(x, v.mileage_unit) { nav.navigate("code/${v.id}/${x.code}") }
        is DiagEvent -> ListRow(onClick = { onClear(x) }) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(LocalExtra.current.okSoft), contentAlignment = Alignment.Center) {
                UiIcon("check", Modifier.size(22.dp), LocalExtra.current.ok)
            }
            Column(Modifier.weight(1f)) {
                Text("Codes cleared", fontWeight = FontWeight.Bold)
                Text(clearedWhat(x))
                val found = x.kind == "outside"   // when it happened isn't known, only when it was noticed
                Text(listOfNotNull(if (found) "Noticed ${prettyDay(x.at)}" else prettyDay(x.at), x.mileage?.let { (if (found) "at about " else "") + miles(it, v.mileage_unit) }).joinToString(" · "),
                    color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
            }
            UiIcon("chevron_right", Modifier.size(18.dp), LocalExtra.current.muted)
        }
    }
}

/** The codes of a clear, or what kind of clear it was. */
fun clearedWhat(e: DiagEvent) = when { e.kind == "outside" -> "Outside the app"; e.codes.isBlank() -> "No codes stored. Clean baseline."; else -> e.codes.split(',').joinToString(", ") }
/** The day something happened where the phone is ("…Z" times are in UTC, so late evening would show as tomorrow). */
fun prettyDay(iso: String): String = com.ratchetwrench.app.data.isoMillis(iso)?.let { prettyDate(java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()) } ?: prettyDate(iso.take(10))

/** The numbers Metrics and Sauron show for diagnostics. */
data class DiagSummary(val found: Int, val open: Int, val clears: Int, val lastCleared: String?, val mostFrequent: Pair<String, Int>?)

fun diagSummary(codes: List<DiagCode>, events: List<DiagEvent>): DiagSummary {
    val freq = codes.groupingBy { it.code }.eachCount().maxWithOrNull(compareBy<Map.Entry<String, Int>>({ it.value }, { it.key }))
    return DiagSummary(codes.size, codes.count { it.open }, events.size, events.maxOfOrNull { it.at }, freq?.let { it.key to it.value })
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
