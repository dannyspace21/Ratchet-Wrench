// PulsePages.kt — the Pulse tab (D141, D191): Live (the readings now, with the ones you pin at the top), Health (early signs of a part wearing
// out), Trips (each drive, with fuel economy) and Codes (what was found and cleared).  Tapping a reading, sign, trip or clear opens a sheet
// with its graph or details.  Clear Codes sits beside Add Service (VehicleScreens.kt).
package com.ratchetwrench.app.ui.screens.pulse

import kotlinx.coroutines.flow.first
import com.ratchetwrench.app.domain.obd.SwingRecorder
import com.ratchetwrench.app.domain.obd.SignDetail
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import com.ratchetwrench.app.ui.ModalBottomSheet
import androidx.compose.material3.Text
import com.ratchetwrench.app.ui.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.DiagCode
import com.ratchetwrench.app.data.DiagEvent
import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.Pulse
import com.ratchetwrench.app.data.Reminder
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.data.isoMillis
import com.ratchetwrench.app.domain.Catalog
import com.ratchetwrench.app.domain.obd.DriveTrip
import com.ratchetwrench.app.domain.obd.HealthNow
import com.ratchetwrench.app.domain.obd.HealthPoint
import com.ratchetwrench.app.domain.obd.HealthSigns
import com.ratchetwrench.app.domain.obd.HealthWords
import com.ratchetwrench.app.domain.obd.Pid
import com.ratchetwrench.app.domain.obd.Pids
import com.ratchetwrench.app.domain.obd.Trips
import com.ratchetwrench.app.ui.Field
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.PageTransition
import com.ratchetwrench.app.ui.Pill
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.Segmented
import com.ratchetwrench.app.ui.UiIcon
import com.ratchetwrench.app.ui.miles
import com.ratchetwrench.app.ui.prettyDate
import com.ratchetwrench.app.ui.screens.alpha.Bar
import com.ratchetwrench.app.ui.screens.alpha.Sparkline
import com.ratchetwrench.app.ui.screens.alpha.alphaColors
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val PAGES = listOf("live" to "Live", "health" to "Health", "trips" to "Trips", "codes" to "Codes")

private fun num(v: Double, decimals: Int) = String.format(Locale.US, "%,.${decimals}f", v)
private fun distance(km: Double, unit: String) = "${num(if (unit == "mi") km / Trips.KM_PER_MILE else km, 1)} $unit"
private fun fuel(l: Double, unit: String) = if (unit == "mi") "${num(l / Trips.L_PER_GAL, 2)} gal" else "${num(l, 2)} L"
private fun economy(v: Double?, unit: String) = v?.let { "${num(it, 1)} ${Trips.economyUnit(unit)}" }
internal fun startOf(ms: Long): String {
    val t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()); val time = t.format(DateTimeFormatter.ofPattern("h:mm a", Locale.US))
    return when (t.toLocalDate()) { LocalDate.now() -> "Today, $time"; LocalDate.now().minusDays(1) -> "Yesterday, $time"; else -> t.format(DateTimeFormatter.ofPattern(if (t.year == LocalDate.now().year) "MMM d" else "MMM d, yyyy", Locale.US)) + ", $time" }
}

@Composable
fun PulseTab(nav: NavHostController, v: Vehicle) {
    val repo = LocalRepo.current
    var page by rememberSaveable { mutableStateOf("live") }
    val trips by remember(v.id) { repo.db.diag().observeTrips(v.id) }.collectAsState(initial = null)
    val points by remember(v.id) { repo.db.diag().observeHealth(v.id) }.collectAsState(initial = null)
    val now = remember(points) { points?.let { HealthSigns.now(it) } }
    var pins by remember { mutableStateOf(repo.store.obdPins) }
    fun pin(k: String) { pins = if (k in pins) pins - k else pins + k; repo.store.obdPins = pins }
    var reading by remember { mutableStateOf<Pid?>(null) }
    var sign by remember { mutableStateOf<HealthNow?>(null) }
    var trip by remember { mutableStateOf<DriveTrip?>(null) }
    var clear by remember { mutableStateOf<DiagEvent?>(null) }
    Column {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
            Segmented(PAGES, page, describe = { l, on -> "$l, ${if (on) "selected" else "not selected"}" }) { page = it }
        }
        PageTransition(page, { p -> PAGES.indexOfFirst { it.first == p } }) { shown ->
            when (shown) {
                "health" -> PageList { health(v, points, now) { sign = it } }
                "trips" -> PageList { trips(v, trips) { trip = it } }
                "codes" -> PageList { item { CodesPage(nav, v) { clear = it } } }
                else -> LivePage(nav, v, now, pins, ::pin, onHealth = { page = "health" }) { reading = it }
            }
        }
    }
    reading?.let { p -> ReadingSheet(p, v.mileage_unit, p.key in pins, { pin(p.key) }) { reading = null } }
    sign?.let { SignSheet(v, it, points.orEmpty()[it.rule.key].orEmpty()) { sign = null } }
    trip?.let { TripSheet(v, it, Trips.average(trips.orEmpty(), v.mileage_unit)) { trip = null } }
    clear?.let { ClearDetails(v, it) { clear = null } }
}

/** One page's list, with room at the end for the two buttons over it. */
@Composable
private fun PageList(content: LazyListScope.() -> Unit) =
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { content() }
    }
}

/** Small facts, three to a row. */
@Composable
private fun FactTiles(facts: List<Pair<String, String>>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        facts.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (l, x) ->
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp).semantics(mergeDescendants = true) {}) {
                        Text(l, style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                        Text(x, fontWeight = FontWeight.Bold)
                    }
                }
                repeat(3 - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------- Live

@Composable
private fun CodesCard(open: List<DiagCode>, checked: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (open.isEmpty()) MaterialTheme.colorScheme.surface else CodeOrange.copy(alpha = 0.10f))
        .border(1.dp, if (open.isEmpty()) MaterialTheme.colorScheme.outline else CodeOrange.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
        .clickable(onClickLabel = "Open Trouble codes", onClick = onClick).padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(if (open.isEmpty()) "No trouble codes" else codesText(open), fontWeight = FontWeight.Bold, color = if (open.isEmpty()) LocalExtra.current.ok else CodeOrange)
            Text(if (open.isEmpty()) checked ?: "Checked every minute while connected" else open.take(3).joinToString(" · ") { it.code } + if (open.size > 3) " · …" else "",
                style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
        }
        UiIcon("chevron_right", Modifier.size(18.dp), LocalExtra.current.muted)
    }
}

@Composable
private fun LivePage(nav: NavHostController, v: Vehicle, now: List<HealthNow>?, pins: List<String>, onPin: (String) -> Unit, onHealth: () -> Unit, onOpen: (Pid) -> Unit) {
    val repo = LocalRepo.current
    val st by Pulse.state.collectAsState()
    val live by Pulse.live.collectAsState()
    val available by Pulse.available.collectAsState()
    val alerts by Pulse.alerts.collectAsState()
    val codes by repo.db.diag().observeCodes(v.id).collectAsState(initial = emptyList())
    val open = codes.filter { it.open }
    val on = st.phase == "on" && st.vehicleId == v.id
    var find by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf("") }
    val hot = if (on) alerts.filter { it.high }.map { it.reading }.toSet() else emptySet()
    val watch = now.orEmpty().filter { !it.healthy }
    val tile: @Composable (Pid, Modifier) -> Unit = { p, m -> ReadingTile(p, live[p.key], v.mileage_unit, m, p.key in hot, p.key in pins, { onPin(p.key) }) { onOpen(p) } }
    PageList {
        if (on) items(alerts, key = { "alert-${it.key}" }) { AlertCard(it, live, v.mileage_unit) }
        item(key = "connection") { ConnectionCard(nav, v) }
        if (on || codes.isNotEmpty()) item(key = "codes") {
            CodesCard(open, if (on) "Checked in the last minute" else codes.maxOfOrNull { it.last_seen }?.let { "Checked ${prettyDay(it)}" }) { nav.navigate("codes/${v.id}") }
        }
        if (watch.isNotEmpty()) item(key = "health") {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                .clickable(onClickLabel = "Open Health", onClick = onHealth).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(toWatch(watch.size), fontWeight = FontWeight.Bold, color = LocalExtra.current.warn)
                    Text(watch.take(3).joinToString(" · ") { it.rule.label }, style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                }
                UiIcon("chevron_right", Modifier.size(18.dp), LocalExtra.current.muted)
            }
        }
        if (!on) return@PageList
        item(key = "main") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("LIVE READINGS", style = MaterialTheme.typography.labelMedium, color = LocalExtra.current.muted, modifier = Modifier.padding(top = 4.dp))
                TileGrid(available.filter { it.group == "main" }) { p, m -> ReadingTile(p, live[p.key], v.mileage_unit, m, p.key in hot) { onOpen(p) } }
            }
        }
        item(key = "pinned") {
            val byKey = available.associateBy { it.key }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Pinned", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                TileGrid(pins.mapNotNull { byKey[it] }.filter { it.group != "main" }, tile)
                Text("Tap a star on any reading to add or remove it here.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
            }
        }
        item(key = "find") { Field("Find a reading", find, { find = it }) }
        val groups = Pids.GROUPS.filter { (g, _) -> g != "main" && available.any { it.group == g } }
        item(key = "groups") { Row(Modifier.horizontalScroll(rememberScrollState())) { Segmented(listOf("" to "All") + groups, group) { group = it } } }
        val hits = available.filter { it.group != "main" && (group.isEmpty() || it.group == group) && it.label.contains(find.trim(), ignoreCase = true) }
        if (hits.isEmpty()) item(key = "none") { Text("No reading matches.", color = LocalExtra.current.muted) }
        for ((g, title) in groups) {
            val rows = hits.filter { it.group == g }.chunked(2)
            if (rows.isEmpty()) continue
            item(key = "h-$g") { Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp)) }
            items(rows, key = { it[0].key }) { TileGrid(it, tile) }
        }
        if (available.any { it.code == Pids.MAKER && !Trips.isOwn(it.key) }) item(key = "note") {
            Text("The manufacturer's own sensors come from an open list. They aren't confirmed on every model, so check one that looks wrong before acting on it.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
        }
    }
}

/** A reading's last minute, live, and pinning it. */
@Composable
private fun ReadingSheet(p: Pid, unit: String, pinned: Boolean, onPin: () -> Unit, onDismiss: () -> Unit) {
    val live by Pulse.live.collectAsState()
    val state = p.measure.startsWith("pick:")   // on/off, a gear: nothing to draw
    val minute = remember(live) { Pulse.recent(p.key) }.map { it.first to Pids.show(p, it.second, unit).first }
    fun text(x: Double) = Pids.format(p, x) + Pids.suffix(Pids.show(p, 0.0, unit).second)
    Sheet(onDismiss) {
        Column {
            Text(p.label, color = LocalExtra.current.muted)
            Text(live[p.key]?.let { Pids.text(p, it, unit) } ?: "—", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        }
        if (minute.size > 1 && !state) {
            val last = minute.last().first; val v = minute.map { it.second }
            TrendChart(minute, "${p.label}, the last minute", "The last minute, live.", ::text, least = Math.pow(10.0, -p.decimals.toDouble()),
                ends = "${(last - minute.first().first) / 1000} s ago" to "now") { "${(last - it) / 1000} seconds ago" }
            FactTiles(listOf("Low" to text(v.min()), "Average" to text(v.average()), "High" to text(v.max())))
        }
        if (p.group == "main") SecondaryButton("Close", null, Modifier.fillMaxWidth(), onClick = onDismiss)
        else PrimaryButton(if (pinned) "Remove from the top" else "Pin to the top", null, Modifier.fillMaxWidth()) {
            onPin(); onDismiss()
        }
    }
}

// -------------------------------------------------------------------------------------------------------------- Health

private fun toWatch(n: Int) = if (n == 1) "1 thing to keep an eye on" else "$n things to keep an eye on"

@Composable
private fun HealthPill(ok: Boolean) = if (ok) Pill("Good", LocalExtra.current.okSoft, LocalExtra.current.ok) else Pill("Keep an eye on it", LocalExtra.current.warnSoft, LocalExtra.current.warn)

private fun LazyListScope.health(v: Vehicle, points: Map<String, List<HealthPoint>>?, now: List<HealthNow>?, onOpen: (HealthNow) -> Unit) {
    if (now == null || points == null) return
    if (now.isEmpty()) { item { SectionCard { Text("Not enough readings yet", fontWeight = FontWeight.Bold); Text("The health signs show after a few drives with the adapter connected.", color = LocalExtra.current.muted) } }; return }
    val watch = now.filter { !it.healthy }
    item {
        val live by Pulse.alerts.collectAsState(); val st by Pulse.state.collectAsState()
        val urgent = if (st.vehicleId == v.id) live.filter { it.high } else emptyList()
        SectionCard {
            Text(urgent.firstOrNull()?.title ?: if (watch.isEmpty()) "Everything looks healthy" else toWatch(watch.size), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(Triple("Good", now.size - watch.size, LocalExtra.current.ok), Triple("Keep an eye on", watch.size, LocalExtra.current.warn), Triple("Act now", urgent.size, MaterialTheme.colorScheme.error)).forEach { (l, n, col) ->
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                        Text(n.toString(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = if (n > 0) col else LocalExtra.current.muted)
                        Text(l, style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                    }
                }
            }
        }
    }
    items(watch + now.filter { it.healthy }, key = { it.rule.key }) { h ->
        val unit = v.mileage_unit; val weekly = remember(points) { HealthSigns.weekly(h.rule, points[h.rule.key].orEmpty()) }
        SectionCard(Modifier.clickable(onClickLabel = "Show its graph") { onOpen(h) }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text(h.rule.label, Modifier.weight(1f), fontWeight = FontWeight.Bold); HealthPill(h.healthy) }
            Column {
                Text(HealthSigns.text(h.rule, h.value, unit), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(HealthSigns.range(h.rule, unit).replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
            }
            if (weekly.size > 1) { val lo = weekly.minOf { it.value }; val span = (weekly.maxOf { it.value } - lo).takeIf { it > 0 } ?: 1.0
                Sparkline(weekly.map { Math.round((it.value - lo) / span * 1000 + 1) }, alphaColors()) }
            if (!h.healthy) Text(HealthWords.of(h.rule.key).text, style = MaterialTheme.typography.bodySmall)
        }
    }
    item { Text("Early signs, not a diagnosis. The ranges are general limits, set wide.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted) }
}

@Composable
private fun SignSheet(v: Vehicle, h: HealthNow, points: List<HealthPoint>, onDismiss: () -> Unit) {
    val repo = LocalRepo.current; val scope = rememberCoroutineScope()
    val unit = v.mileage_unit; val r = h.rule; val p = Pids.byKey.getValue(r.reading); val words = HealthWords.of(r.key)
    // a spread or a swing in volts converts the same way as a reading; only temperatures have an offset, and none of those is a swing
    fun show(x: Double) = Pids.show(p, x, unit).first
    val symbol = Pids.show(p, 0.0, unit).second
    val weekly = remember(points) { HealthSigns.weekly(r, points) }
    var added by remember { mutableStateOf(false) }
    Sheet(onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text(r.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); HealthPill(h.healthy) }
        Column {
            Text(HealthSigns.text(r, h.value, unit), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("The last two weeks", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
        }
        if (weekly.size > 1) TrendChart(weekly.map { it.at to show(it.value) }, "${r.label} by week", "Touch the graph to read a week.", { Pids.format(p, it) + Pids.suffix(symbol) }, suffix = if (symbol == "%") "%" else if (symbol.startsWith("°")) "°" else "",
            least = Math.pow(10.0, -p.decimals.toDouble()), limits = listOfNotNull(r.low, r.high).map(::show)) { "Week of ${shortDay(it)}" }
        ChartLegend(emptyList(), HealthSigns.range(r, unit))
        Text(words.text)
        SignHistory(v, h)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton(if (added) "Reminder added" else "Add reminder", null, Modifier.weight(1f), enabled = !added) {
                added = true
                // Reminders repeat, so "have a look at it" is a yearly one whose first time is two weeks from now.
                scope.launch { repo.saveReminder(Reminder(vehicle_id = v.id, type_key = r.parts.first(), title = words.check, interval_months = 12, last_done_date = LocalDate.now().minusMonths(12).plusDays(14).toString())) }
            }
            SecondaryButton("Close", null, Modifier.weight(1f), onClick = onDismiss)
        }
        if (added) Text("Due in two weeks, under Reminders.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
    }
}

/** What is behind a sign: the drive where the readings lay furthest apart, the highest and the lowest one, and the minute a sensor moved most. */
@Composable
private fun SignHistory(v: Vehicle, h: HealthNow) {
    val repo = LocalRepo.current; val r = h.rule; val p = Pids.byKey.getValue(r.reading); val unit = v.mileage_unit
    val detail by androidx.compose.runtime.produceState<SignDetail?>(null, v.id, h) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            SignDetail.of(r, repo.db.diag().observeSnapshots(v.id).first().mapNotNull { s -> com.ratchetwrench.app.data.isoMillis(s.at)?.let { at -> at to s.values().associate { it.key to it.value } } })
        }
    }
    val swing = remember(v.id) { SwingRecorder.parse(repo.store.obdSwings(v.id)).filter { it.key == r.reading && it.spread > 0 }.maxByOrNull { it.spread } }
    val d = detail ?: return
    fun show(x: Double) = Pids.show(p, x, unit).first
    val symbol = Pids.show(p, 0.0, unit).second
    fun time(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("h:mm:ss a", Locale.US))
    Text("What it is based on", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    Text("${d.count} readings in the last two weeks, about one a minute" + (if (r.swing) ", only while cruising with a warm engine (25 mph or more). Starting and stopping the car don't count." else ".") +
        if (d.count < SignDetail.FEW) " That is still few, so give it some more drives." else "", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
    if (r.swing) Text("Most of them were between ${Pids.text(p, d.usual.first, unit)} and ${Pids.text(p, d.usual.second, unit)}. That range is the swing above. The most extreme readings are left out, so one spike can't cause it.")
    if (d.drive.size > 1) {
        Text("Drive of ${startOf(d.drive.first().at)}", fontWeight = FontWeight.Bold)
        TrendChart(d.drive.map { it.at to show(it.value) }, "${p.label} during the drive", "Touch the graph to read a moment.", { Pids.format(p, it) + Pids.suffix(symbol) },
            least = Math.pow(10.0, -p.decimals.toDouble()), limits = if (r.swing) emptyList() else listOfNotNull(r.low, r.high).map(::show)) { time(it) }
    }
    for ((title, m) in listOf("Highest" to d.high, "Lowest" to d.low)) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp)) {
        Text("$title: ${Pids.text(p, m.value, unit)}", fontWeight = FontWeight.Bold)
        Text(startOf(m.at), style = MaterialTheme.typography.bodySmall)
        val around = SignDetail.AROUND.filter { it != r.reading }.mapNotNull { k -> m.around[k]?.let { x -> Pids.byKey.getValue(k).let { q -> "${q.label} ${Pids.text(q, x, unit)}" } } }
        if (around.isNotEmpty()) Text(around.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
    }
    if (swing != null && swing.points.size > 1) {
        Text("The minute it moved most", fontWeight = FontWeight.Bold)
        Text("${startOf(swing.points.first().first)}, at about ${Pids.text(Pids.byKey.getValue("speed"), swing.speed, unit)}. From ${Pids.text(p, swing.points.minOf { it.second }, unit)} to ${Pids.text(p, swing.points.maxOf { it.second }, unit)}.",
            style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
        TrendChart(swing.points.map { it.first to show(it.second) }, "${p.label}, its widest minute", "Touch the graph to read a moment.", { Pids.format(p, it) + Pids.suffix(symbol) },
            least = Math.pow(10.0, -p.decimals.toDouble())) { time(it) }
    } else if (r.swing) Text("From the next drive on, Pulse also keeps the minute this sensor moved most, second by second.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
}

// --------------------------------------------------------------------------------------------------------------- Trips

private fun LazyListScope.trips(v: Vehicle, list: List<DriveTrip>?, onOpen: (DriveTrip) -> Unit) {
    if (list == null) return
    val unit = v.mileage_unit
    if (list.isEmpty()) { item { SectionCard { Text("No trips yet", fontWeight = FontWeight.Bold); Text("Each drive with the adapter connected shows here.", color = LocalExtra.current.muted) } }; return }
    val weeks = Trips.weeks(list); val average = Trips.average(list, unit)
    item {
        val t = list.first(); val st by Pulse.state.collectAsState()
        val going = st.phase == "on" && st.vehicleId == v.id && System.currentTimeMillis() - t.end < 3 * 60_000
        SectionCard(Modifier.clickable(onClickLabel = "Open this trip") { onOpen(t) }) {
            Column { Text(if (going) "This trip" else "Last trip", fontWeight = FontWeight.Bold); Text(if (going) "Going on now" else startOf(t.start), style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOfNotNull((if (unit == "mi") "Miles" else "Kilometers") to num(if (unit == "mi") t.km / Trips.KM_PER_MILE else t.km, 1), economy(Trips.economy(t.km, t.litres, unit), unit)?.let { "Average" to it }, t.litres?.let { "Fuel used" to fuel(it, unit) }).forEach { (l, x) ->
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) { Text(x, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Text(l, style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted) }
                }
            }
            Text(spent(t), style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
        }
    }
    val eco = weeks.mapNotNull { w -> Trips.economy(w.fuelKm, w.litres, unit)?.let { w.week to it } }
    if (eco.size > 1) item {
        SectionCard {
            Column { Text("Average fuel economy", fontWeight = FontWeight.Bold); Text("Per week · ${economy(average, unit)} over ${eco.size} weeks", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted) }
            TrendChart(eco, "Average fuel economy by week", "Touch the graph to read a week.", { economy(it, unit)!! }, least = 0.5) { "Week of ${shortDay(it)}" }
        }
    }
    if (weeks.size > 1) item {
        val shown = weeks.takeLast(6); fun d(km: Double) = Math.round(if (unit == "mi") km / Trips.KM_PER_MILE else km)
        SectionCard {
            Column {
                Text(if (unit == "mi") "Miles driven" else "Distance driven", fontWeight = FontWeight.Bold)
                Text("Per week · ${"%,d".format(Locale.US, d(list.sumOf { it.km }))} $unit in ${list.size} trip${if (list.size == 1) "" else "s"} since ${shortDay(list.last().start)}", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
            }
            Column { shown.forEach { w -> Bar(alphaColors(), shortDay(w.week), d(w.km), shown.maxOf { d(it.km) }, "%,d $unit".format(Locale.US, d(w.km))) } }
        }
    }
    item { Text("Trips", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
    items(list, key = { it.start }) { t ->
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
            .clickable(onClickLabel = "Open this trip") { onOpen(t) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) { Text(startOf(t.start), fontWeight = FontWeight.Bold); Text(spent(t), style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted) }
            Column(horizontalAlignment = Alignment.End) { Text(distance(t.km, unit), fontWeight = FontWeight.Bold); economy(Trips.economy(t.km, t.litres, unit), unit)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted) } }
            UiIcon("chevron_right", Modifier.size(18.dp), LocalExtra.current.muted)
        }
    }
}

private fun spent(t: DriveTrip) = listOfNotNull("${t.minutes} min", t.idle?.let { "$it min idling" }).joinToString(" · ")

@Composable
private fun TripSheet(v: Vehicle, t: DriveTrip, average: Double?, onDismiss: () -> Unit) {
    val repo = LocalRepo.current; val unit = v.mileage_unit
    val codes by repo.db.diag().observeCodes(v.id).collectAsState(initial = emptyList())
    fun read(k: String, x: Double?) = x?.let { Pids.text(Pids.byKey.getValue(k), it, unit) }
    val found = codes.filter { c -> isoMillis(c.first_seen)?.let { it in t.start - 60_000..t.end + 60_000 } == true }.map { it.code }.distinct()
    val kinds = listOf("speed" to "Speed", "coolant" to "Coolant", "atf_pan" to "Transmission").filter { (k, _) -> t.points.count { k in it.second } > 1 }
    var kind by remember { mutableStateOf(kinds.firstOrNull()?.first) }
    Sheet(onDismiss) {
        Column {
            Text(distance(t.km, unit), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("${startOf(t.start)} · ${t.minutes} min", color = LocalExtra.current.muted)
        }
        FactTiles(listOfNotNull(economy(Trips.economy(t.km, t.litres, unit), unit)?.let { "Fuel economy" to it }, economy(average, unit)?.let { "Your average" to it }, t.litres?.let { "Fuel used" to fuel(it, unit) },
            t.idle?.let { "Idling" to "$it min" }, read("speed", t.top)?.let { "Top speed" to it }, read("coolant", t.hot)?.let { "Hottest coolant" to it }, read("atf_pan", t.atf)?.let { "Hottest trans." to it },
            read("voltage", t.charge)?.let { "Lowest charge" to it }, "Codes found" to if (found.isEmpty()) "None" else found.joinToString(", ")))
        kind?.let { k ->
            if (kinds.size > 1) Row(Modifier.horizontalScroll(rememberScrollState())) { Segmented(kinds, k) { kind = it } }
            val p = Pids.byKey.getValue(k); val symbol = Pids.show(p, 0.0, unit).second
            TrendChart(t.points.mapNotNull { (at, r) -> r[k]?.let { at to Pids.show(p, it, unit).first } }, "${kinds.first { it.first == k }.second} during the trip", "Touch the graph to read a moment.",
                { Pids.format(p, it) + Pids.suffix(symbol) }, suffix = if (symbol.startsWith("°")) "°" else "", least = 1.0, zero = k == "speed", ends = "Start" to "End") { "${(it - t.start) / 60_000} min in" }
        }
        SecondaryButton("Close", null, Modifier.fillMaxWidth(), onClick = onDismiss)
    }
}

// --------------------------------------------------------------------------------------------------------------- Codes

@Composable
private fun CodesPage(nav: NavHostController, v: Vehicle, onClear: (DiagEvent) -> Unit) {
    val repo = LocalRepo.current
    val st by Pulse.state.collectAsState()
    val codes by repo.db.diag().observeCodes(v.id).collectAsState(initial = emptyList())
    val events by repo.db.diag().observeEvents(v.id).collectAsState(initial = emptyList())
    val on = st.phase == "on" && st.vehicleId == v.id
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CodesCard(codes.filter { it.open }, if (on) "Checked in the last minute" else codes.maxOfOrNull { it.last_seen }?.let { "Checked ${prettyDay(it)}" } ?: "Connect the adapter to read the car's codes") { nav.navigate("codes/${v.id}") }
        val rows = (codes.map { it.first_seen to (it as Any) } + events.map { it.at to it }).sortedByDescending { it.first }
        if (rows.isEmpty()) return@Column
        Text("Since recording began", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        rows.forEach { (_, x) -> DiagRow(nav, v, x, onClear) }
    }
}

/** History > Diagnostics opens the same sheet for a clear. */
@Composable
fun ClearDetails(v: Vehicle, e: DiagEvent, onDismiss: () -> Unit) {
    val repo = LocalRepo.current; val ctx = LocalContext.current; val unit = v.mileage_unit
    val codes by repo.db.diag().observeCodes(v.id).collectAsState(initial = emptyList())
    val entries by repo.db.entries().observeFor(v.id).collectAsState(initial = emptyList())
    val list = e.codes.split(',').filter { it.isNotBlank() }
    fun day(iso: String, mileage: Int?) = listOfNotNull(prettyDay(iso), mileage?.let { miles(it, unit) }).joinToString(" · ")
    val at = isoMillis(e.at) ?: 0L
    val date = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate().toString()
    fun seen(c: String) = codes.filter { it.code == c }
    val found = list.mapNotNull { c -> seen(c).filter { (isoMillis(it.first_seen) ?: 0) <= at }.maxByOrNull { it.first_seen } }.minByOrNull { it.first_seen }
    val back = list.flatMap(::seen).filter { (isoMillis(it.first_seen) ?: 0) > at }.minByOrNull { it.first_seen }
    val driven = e.mileage?.let { m -> v.current_mileage?.let { it - m } } ?: 0
    fun name(x: Entry) = x.custom_type.ifBlank { Catalog.typeLabel(ctx, x.type_key) }
    val work = entries.filter { it.kind != "expense" && it.date > date }.sortedBy { it.date }
    val later = codes.filter { (isoMillis(it.first_seen) ?: 0) > at }.map { it.code }.distinct()
    Sheet(onDismiss) {
        Text(if (list.isEmpty() && e.kind != "outside") "Clean baseline" else "Codes cleared", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Facts(listOfNotNull(
            (if (list.size > 1) "Codes" else "Code") to when { e.kind == "outside" -> "Not known"; list.isEmpty() -> "None stored"; else -> list.joinToString("\n") { c -> c + (seen(c).firstOrNull()?.let { " · " + it.description } ?: "") } },
            if (e.kind == "outside") "Noticed" to prettyDay(e.at) else "Cleared" to day(e.at, e.mileage),
            if (e.kind == "outside") e.mileage?.let { "Mileage" to "About ${miles(it, unit)}" } else null,
            if (e.kind == "outside") "How" to "Outside the app" else null,
            found?.let { "First found" to day(it.first_seen, it.mileage) },
            if (list.isEmpty()) "Codes since" to if (later.isEmpty()) "None" else later.joinToString(", ")
            else "Came back?" to when { back != null -> "${back.code}, ${day(back.first_seen, back.mileage)}"; driven > 0 -> "No, in ${miles(driven, unit)}"; else -> "Not so far" },
            "Work done since" to if (work.isEmpty()) "None yet" else work.take(3).joinToString("\n") { "${name(it)}, ${prettyDate(it.date)}" } + if (work.size > 3) "\nand ${work.size - 3} more" else ""))
        SecondaryButton("Close", null, Modifier.fillMaxWidth(), onClick = onDismiss)
    }
}
