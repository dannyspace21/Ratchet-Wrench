// PulseLive.kt — Pulse > Live (D206): All readings, Engine map and Tires, one at a time, with everything that needs a look on one line above
// them.  While connected the connection itself is behind the green light at the top of the vehicle page.
package com.ratchetwrench.app.ui.screens.pulse

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.Pulse
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.domain.obd.DriveTrip
import com.ratchetwrench.app.domain.obd.EngineShape
import com.ratchetwrench.app.domain.obd.HealthNow
import com.ratchetwrench.app.domain.obd.LiveRange
import com.ratchetwrench.app.domain.obd.Misfires
import com.ratchetwrench.app.domain.obd.Pid
import com.ratchetwrench.app.domain.obd.Pids
import com.ratchetwrench.app.domain.obd.TireSetup
import com.ratchetwrench.app.domain.obd.Tires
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

internal val LIVE = listOf("all" to "All readings", "map" to "Engine map", "tires" to "Tires")

/** Misfires by cylinder.  [counts] is empty when the car doesn't count them; [bad] are the ones to look at, by count or by a code (P0303). */
internal data class MisfireState(val counts: Map<Int, Int>, val bad: Set<Int>, val named: Set<Int>, /** Counted in the drive going on now. */ val now: Boolean) {
    val known get() = counts.isNotEmpty() || named.isNotEmpty()
    fun says(n: Int) = counts[n]?.let { "$it misfire${if (it == 1) "" else "s"}" } ?: if (n in named) "Misfire code" else "Not counted"
}

@Composable
internal fun rememberMisfires(v: Vehicle, on: Boolean, trips: List<DriveTrip>?): MisfireState {
    val repo = LocalRepo.current
    val live by Pulse.misfires.collectAsState()
    val codes by repo.db.diag().observeCodes(v.id).collectAsState(initial = emptyList())
    val last = remember(trips) { trips?.firstOrNull()?.points?.lastOrNull()?.second.orEmpty().let { p -> (1..12).mapNotNull { n -> p[Misfires.key(n)]?.let { n to Math.round(it).toInt() } }.toMap() } }
    val counts = if (on) live.orEmpty() else last
    val named = remember(codes) { Misfires.named(codes.filter { it.open }.map { it.code }) }
    return MisfireState(counts, Misfires.bad(counts) + named, named, on)
}

/** Something that needs a look: one word or two on the line, and the whole of it in the sheet the line opens. */
internal class Look(val red: Boolean, val label: String, val title: String, val detail: String, val onClick: () -> Unit)

@Composable
internal fun LookCard(l: Look) {
    val edge = if (l.red) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (l.red) edge.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surface).border(1.dp, if (l.red) edge.copy(alpha = 0.6f) else edge, RoundedCornerShape(16.dp))
        .clickable(onClick = l.onClick).padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(l.title, fontWeight = FontWeight.Bold, color = if (l.red) edge else LocalExtra.current.warn)
            if (l.detail.isNotEmpty()) Text(l.detail, style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
        }
        UiIcon("chevron_right", Modifier.size(18.dp), LocalExtra.current.muted)
    }
}

/** Everything that needs a look, on one line.  One thing opens right away, more open as a list. */
@Composable
private fun LookLine(looks: List<Look>, onOpen: () -> Unit) {
    val red = looks.any { it.red }; val color = if (red) MaterialTheme.colorScheme.error else LocalExtra.current.warn
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(color.copy(alpha = 0.10f)).border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
        .clickable(onClickLabel = "See what needs a look", role = Role.Button) { looks.singleOrNull()?.onClick?.invoke() ?: onOpen() }.padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(24.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) { Text("${looks.size}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.surface) }
        Text(looks.joinToString(" · ") { it.label }, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        UiIcon("chevron_right", Modifier.size(18.dp), LocalExtra.current.muted)
    }
}

@Composable
internal fun LivePage(nav: NavHostController, v: Vehicle, now: List<HealthNow>?, trips: List<DriveTrip>?, tires: TireState?, onTires: (TireSetup) -> Unit, misfires: MisfireState, pins: List<String>, onPin: (String) -> Unit,
                      sub: String, onSub: (String) -> Unit, leak: List<Int>, onHealth: () -> Unit) {
    val repo = LocalRepo.current; val unit = v.mileage_unit
    val st by Pulse.state.collectAsState(); val live by Pulse.live.collectAsState(); val available by Pulse.available.collectAsState()
    val alerts by Pulse.alerts.collectAsState(); val outside by Pulse.outside.collectAsState()
    val codes by repo.db.diag().observeCodes(v.id).collectAsState(initial = emptyList())
    val on = st.phase == "on" && st.vehicleId == v.id
    val open = codes.filter { it.open }; val watch = now.orEmpty().filter { !it.healthy }
    var reading by remember { mutableStateOf<Pid?>(null) }
    var cylinder by remember { mutableStateOf<Int?>(null) }
    var sheet by remember { mutableStateOf("") }
    var warned by remember { mutableStateOf<com.ratchetwrench.app.domain.obd.LiveAlert?>(null) }
    val looks = buildList {
        for (n in misfires.bad.sorted()) add(Look(true, "Cylinder $n", "Cylinder $n is misfiring", misfires.counts[n]?.let { "${misfires.says(n)} ${if (misfires.now) "this drive" else "in the last drive"}" } ?: "The car set a misfire code") { sheet = ""; cylinder = n })
        tires?.low?.let { w -> add(Look(true, "${Tires.WHEELS[w]} tire", "${Tires.WHEELS[w]} tire is low", tireLine(tires, w, unit)) { sheet = ""; onSub("tires") }) }
        tires?.unchecked?.let { w -> add(Look(false, "Tire sensors", "Check your tire sensors once", "One tire reads ${pressure(tires.psi[w]!!, unit)} ${pressureUnit(unit)}") { sheet = ""; onSub("tires") }) }
        if (on) for (a in alerts.filter { !it.high }) add(Look(false, a.title, a.title, a.advice) { sheet = ""; warned = a })
        if (open.isNotEmpty()) add(Look(false, codesText(open), codesText(open), open.take(3).joinToString(" · ") { it.code } + if (open.size > 3) " · …" else "") { sheet = ""; nav.navigate("codes/${v.id}") })
        if (watch.isNotEmpty()) add(Look(false, if (watch.size == 1) "1 health sign" else "${watch.size} health signs", toWatch(watch.size), watch.take(3).joinToString(" · ") { it.rule.label }) { sheet = ""; onHealth() })
    }
    // a reading past a safe limit is never put away on the line, and neither is a question about the car
    val top: LazyListScope.() -> Unit = {
        if (on) for (a in alerts.filter { it.high }) item(key = "alert-${a.key}") { AlertCard(a, live, unit) }
        if (!on || st.otherVin != null || st.odometerAsk != null) item(key = "connection") { ConnectionCard(nav, v) }
        if (looks.isNotEmpty()) item(key = "looks") { LookLine(looks) { sheet = "looks" } }
        else if (on) item(key = "codes") { Text("No trouble codes, checked in the last minute", Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Open Trouble codes") { nav.navigate("codes/${v.id}") }.padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.ok, fontWeight = FontWeight.SemiBold) }
    }
    Column {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 10.dp)) {
            Segmented(LIVE, sub, fill = true, describe = { l, x -> "$l, ${if (x) "selected" else "not selected"}" }, onSelect = onSub)
        }
        PageTransition(sub, { p -> LIVE.indexOfFirst { it.first == p } }) { shown ->
            when (shown) {
                "map" -> PageList { top(); item(key = "map") { EnginePage(v, on, if (on) live else trips?.firstOrNull()?.points?.lastOrNull()?.second.orEmpty(), if (on) null else trips?.firstOrNull()?.end, available, outside, misfires, leak, { reading = it }, { cylinder = it }) { sheet = "misfires" } } }
                "tires" -> PageList { top(); item(key = "tires") { TiresPage(v, tires, on, onTires) } }
                else -> AllReadings(on, live, available, outside, pins, unit, top) { reading = it }
            }
        }
    }
    reading?.let { p -> ReadingSheet(nav, v, p, p.key in pins, { onPin(p.key) }) { reading = null } }
    cylinder?.let { CylinderSheet(it, engineOf(v), misfires, trips.orEmpty()) { cylinder = null } }
    warned?.let { a -> Sheet({ warned = null }) { AlertCard(a, live, unit); SecondaryButton("Close", null, Modifier.fillMaxWidth()) { warned = null } } }
    when (sheet) {
        "looks" -> Sheet({ sheet = "" }) { Text("Needs a look", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); looks.forEach { LookCard(it) }; SecondaryButton("Close", null, Modifier.fillMaxWidth()) { sheet = "" } }
        "misfires" -> Sheet({ sheet = "" }) { MisfireList(misfires) { sheet = ""; cylinder = it }; SecondaryButton("Close", null, Modifier.fillMaxWidth()) { sheet = "" } }
    }
}

internal fun tireLine(t: TireState, wheel: Int, unit: String) = "${pressure(t.psi[wheel]!!, unit)} ${pressureUnit(unit)}" + (t.want?.let { ", should be ${pressure(it[wheel], unit)}" } ?: ", well below the others")

// --------------------------------------------------------------------------------------------------------- All readings

private val SHORT = mapOf("temp" to "Temps", "volt" to "O2 and volts", "fuel" to "Fuel", "batt" to "Battery", "chassis" to "Brakes")

@Composable
private fun AllReadings(on: Boolean, live: Map<String, Double>, available: List<Pid>, outside: Set<String>, pins: List<String>, unit: String, top: LazyListScope.() -> Unit, onOpen: (Pid) -> Unit) {
    var group by rememberSaveable { mutableStateOf("main") }
    var find by rememberSaveable { mutableStateOf("") }
    PageList {
        top()
        if (!on) return@PageList
        val groups = Pids.GROUPS.filter { (g, _) -> g != "main" && available.any { it.group == g } }
        val shown = if (group == "main" || group == "all" || groups.any { it.first == group }) group else "main"
        item(key = "groups") { Row(Modifier.horizontalScroll(rememberScrollState())) { Segmented(listOf("main" to "Main", "all" to "All") + groups.map { (g, t) -> g to (SHORT[g] ?: t) }, shown, describe = { l, x -> "$l, ${if (x) "selected" else "not selected"}" }) { group = it } } }
        fun rows(title: String, list: List<Pid>) { if (list.isNotEmpty()) item(key = "g-$title") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))) {
                    list.forEachIndexed { i, p -> if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline); ReadingRow(p, live, unit, p.key in outside) { onOpen(p) } }
                }
            }
        } }
        if (shown == "main") {
            val byKey = available.associateBy { it.key }; val main = available.filter { it.group == "main" }
            val odd = available.filter { it.key in outside && it.group != "main" }
            rows("Outside normal", odd); rows("Pinned", pins.mapNotNull { byKey[it] }.filter { it !in main && it !in odd }); rows("Main", main)
        } else {
            if (shown == "all") item(key = "find") { Field("Find a reading", find, { find = it }) }
            val hits = available.filter { (shown == "all" || it.group == shown) && (shown != "all" || it.label.contains(find.trim(), ignoreCase = true)) }
            if (hits.isEmpty()) item(key = "none") { Text("No reading matches.", color = LocalExtra.current.muted) }
            for ((g, title) in Pids.GROUPS) rows(title, hits.filter { it.group == g })
        }
        item(key = "note") {
            Text("Dark mark: now. Green: normal. Small marks: the lowest and highest since connecting." +
                if (shown != "main" && available.any { it.code == Pids.MAKER && !Trips.isOwn(it.key) }) " The manufacturer's own sensors come from an open list. They aren't confirmed on every model, so check one that looks wrong before acting on it." else "",
                style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
        }
    }
}

/** One reading as a line: its name, where it stands between its normal limits, and its value. */
@Composable
private fun ReadingRow(p: Pid, live: Map<String, Double>, unit: String, out: Boolean, onClick: () -> Unit) {
    val x = live[p.key]; val bad = MaterialTheme.colorScheme.error
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).background(if (out) bad.copy(alpha = 0.10f) else Color.Transparent).clickable(onClickLabel = "Show its graph", role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(p.label, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        if (x != null && !p.measure.startsWith("pick:") && p.group != "trip") RangeBar(p.key, x, LiveRange.normal(p.key, live), Pulse.range(p.key), out)
        Text(x?.let { Pids.text(p, it, unit) } ?: "—", Modifier.width(88.dp), fontWeight = FontWeight.Bold, color = if (out) bad else MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.End, maxLines = 2)
    }
}

@Composable
private fun RangeBar(key: String, x: Double, normal: ClosedFloatingPointRange<Double>?, seen: Pair<Double, Double>?, out: Boolean) {
    val scale = LiveRange.scale(key) ?: seen?.takeIf { it.second > it.first }?.let { (lo, hi) -> lo..hi }
    val line = MaterialTheme.colorScheme.outline; val ink = if (out) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface; val good = LocalExtra.current.ok.copy(alpha = 0.45f); val mark = LocalExtra.current.muted
    Canvas(Modifier.width(76.dp).height(20.dp)) {
        if (scale == null) return@Canvas
        fun at(v: Double) = ((v - scale.start) / (scale.endInclusive - scale.start)).coerceIn(0.0, 1.0).toFloat() * size.width
        val h = 6.dp.toPx(); val y = (size.height - h) / 2; val round = CornerRadius(h / 2)
        drawRoundRect(line, Offset(0f, y), Size(size.width, h), round)
        normal?.let { drawRoundRect(good, Offset(at(it.start), y), Size(at(it.endInclusive) - at(it.start), h), round) }
        seen?.takeIf { it.second > it.first }?.let { (lo, hi) -> for (v in listOf(lo, hi)) drawLine(mark, Offset(at(v), y - 2.dp.toPx()), Offset(at(v), y + h + 2.dp.toPx()), 1.5.dp.toPx()) }
        val w = 4.dp.toPx(); drawRoundRect(ink, Offset((at(x) - w / 2).coerceIn(0f, size.width - w), 1.dp.toPx()), Size(w, size.height - 2.dp.toPx()), CornerRadius(w / 2))
    }
}

/** What a reading is and what it means when it is off, for the ones on the engine map. */
private fun about(key: String): String? = when {
    key == "maf" -> "Counts the air going into the engine. A dirty one throws off the fuel trim at every speed, on both banks together."
    key == "map" || key == "load" -> "The air in the intake manifold. A leak here lets in air that was never counted."
    key.startsWith("trim") -> "How much fuel the computer adds or takes away, short and long trim together. High at idle points to an air leak; high at every speed points to low fuel pressure or a dirty air flow sensor."
    key.startsWith("ltft") -> "What the computer has learned to add or take away. Above 10% it is making up for too much air or too little fuel."
    key.startsWith("stft") -> "What the computer adds or takes away right now. It moves all the time."
    key.startsWith("o2") && "s1" in key -> "The mixture before the catalyst." + if (key.endsWith("_lam")) " 1.000 is the target." else ""
    key.startsWith("o2") && "s2" in key && !key.endsWith("_trim") -> "After the catalyst. A steady reading means the catalyst is working."
    key == "coolant" -> "Around 195 to 220°F (90 to 105°C) is usual once the engine is warm."
    key == "atf_pan" -> "Healthy below 225°F (107°C). Heat is what wears a transmission out."
    key == "voltage" -> "With the engine running, 13 to 15 V means the battery is charging. Some cars go lower for a while on purpose."
    else -> null
}

/** A reading's last minute, live, what it means, and pinning it. */
@Composable
internal fun ReadingSheet(nav: NavHostController, v: Vehicle, p: Pid, pinned: Boolean, onPin: () -> Unit, onDismiss: () -> Unit) {
    val live by Pulse.live.collectAsState(); val outside by Pulse.outside.collectAsState(); val st by Pulse.state.collectAsState()
    val unit = v.mileage_unit; val values = remember(live) { EngineParts.withTrims(live) }; val connected = st.phase == "on" && st.vehicleId == v.id
    val state = p.measure.startsWith("pick:")   // on/off, a gear: nothing to draw
    val bank = p.key.removePrefix("trim").toIntOrNull()
    val minute = remember(live) {
        if (bank == null) Pulse.recent(p.key) else Pulse.recent("stft$bank").let { short -> val long = Pulse.recent("ltft$bank").toMap(); short.mapNotNull { (at, x) -> long[at]?.let { at to x + it } } }
    }.map { it.first to Pids.show(p, it.second, unit).first }
    fun text(x: Double) = Pids.format(p, x) + Pids.suffix(Pids.show(p, 0.0, unit).second)
    val normal = LiveRange.normal(p.key, values); val out = p.key in outside
    Sheet(onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(p.label, color = LocalExtra.current.muted)
                Text(values[p.key]?.let { Pids.text(p, it, unit) } ?: "—", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            }
            if (connected && normal != null) if (out) Pill("Outside normal", LocalExtra.current.warnSoft, LocalExtra.current.warn) else Pill("Normal", LocalExtra.current.okSoft, LocalExtra.current.ok)
        }
        if (!connected) Text("Connect the adapter to see it live.", color = LocalExtra.current.muted)
        if (minute.size > 1 && !state) {
            val last = minute.last().first; val x = minute.map { it.second }
            TrendChart(minute, "${p.label}, the last minute", "The last minute, live.", ::text, least = Math.pow(10.0, -p.decimals.toDouble()), limits = normal?.let { listOf(it.start, it.endInclusive) }.orEmpty().map { Pids.show(p, it, unit).first },
                ends = "${(last - minute.first().first) / 1000} s ago" to "now") { "${(last - it) / 1000} seconds ago" }
            normal?.let { ChartLegend(emptyList(), "Normal right now: ${Pids.text(p, it.start, unit)} to ${Pids.text(p, it.endInclusive, unit)}") }
            FactTiles(listOf("Low" to text(x.min()), "Average" to text(x.average()), "High" to text(x.max())))
        }
        about(p.key)?.let { Text(it) }
        if (out && (values[p.key] ?: 0.0) > 0 && (bank != null || p.key.startsWith("ltft"))) PrimaryButton("Test for an air leak", null, Modifier.fillMaxWidth()) { onDismiss(); nav.navigate("leak/${v.id}") }
        if (p.group == "main" || bank != null) SecondaryButton("Close", null, Modifier.fillMaxWidth(), onClick = onDismiss)
        else PrimaryButton(if (pinned) "Remove from the top" else "Pin to the top", null, Modifier.fillMaxWidth()) { onPin(); onDismiss() }
    }
}

// ----------------------------------------------------------------------------------------------------------- Engine map

/** The engine's layout from the specs or the owner's pick; null when neither says. */
@Composable
internal fun engineOf(v: Vehicle, picked: String = LocalRepo.current.store.obdEngine(v.id)): EngineShape? {
    val specs by LocalRepo.current.db.specs().observeFor(v.id).collectAsState(initial = null)
    return remember(specs, picked, v.make) { specs?.let { l -> EngineShape.of(v.make, l.associate { it.key to it.value }, picked) } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EnginePage(v: Vehicle, on: Boolean, values: Map<String, Double>, lastAt: Long?, available: List<Pid>, outside: Set<String>, misfires: MisfireState, leak: List<Int>, onPart: (Pid) -> Unit, onCylinder: (Int) -> Unit, onMisfires: () -> Unit) {
    val repo = LocalRepo.current; val muted = LocalExtra.current.muted
    val specs by repo.db.specs().observeFor(v.id).collectAsState(initial = null)
    var picked by remember(v.id) { mutableStateOf(repo.store.obdEngine(v.id)) }; var asking by remember { mutableStateOf(false) }
    val l = specs ?: return
    if (l.find { it.key == "fuel_type" }?.value.orEmpty().let { it.startsWith("electric", true) && !it.contains("gas", true) }) { SectionCard { Text("This vehicle has no engine", fontWeight = FontWeight.Bold); Text("Its readings are under All readings.", color = muted) }; return }
    val shape = engineOf(v, picked)
    if (shape == null || asking) {
        SectionCard {
            Column { Text("Which engine does it have?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Text(if (shape == null) "The specs don't say how its cylinders are laid out. Pick it once." else "Pick the layout to draw.", color = muted) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (c in EngineShape.CHOICES) SecondaryButton(EngineShape.of(v.make, emptyMap(), c)!!.name, null) { picked = c; asking = false; repo.store.setObdEngine(v.id, c) }
            }
            if (asking) com.ratchetwrench.app.ui.TextButton({ asking = false }) { Text("Cancel") }
        }
        return
    }
    val all = remember(values) { EngineParts.withTrims(values) }
    val keys = remember(available, values.keys, on) { (if (on) available.map { it.key } else values.keys).toSet().let { k -> k + (1..2).filter { "stft$it" in k && "ltft$it" in k }.map { "trim$it" } } }
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(l.find { it.key == "engine" }?.value?.takeIf { it.isNotBlank() && picked.isEmpty() } ?: shape.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(if (on) LiveRange.state(values) else lastAt?.let { "Last drive, ${startOf(it).substringBefore(',').lowercase().let { d -> if (d == "today" || d == "yesterday") d else startOf(it).substringBefore(',') }}" } ?: "Not connected", style = MaterialTheme.typography.bodySmall, color = muted)
        }
        EngineDrawing(shape, all, { it in keys }, v.mileage_unit, if (on) outside else emptySet(), on && (values["rpm"] ?: 0.0) > 400, misfires.counts, misfires.bad, leak, LocalExtra.current.warn, onPart, if (misfires.known) onCylinder else null)
        if (leak.isNotEmpty()) Text("Look here first: the intake gasket and the hoses at the red ring.", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).then(if (misfires.known) Modifier.clickable(onClickLabel = "Show each cylinder", onClick = onMisfires) else Modifier).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (misfires.now) "Misfires this drive" else "Misfires, last drive", Modifier.weight(1f))
            val bad = misfires.bad.sorted()
            Text(when { bad.isNotEmpty() -> bad.joinToString { n -> "Cylinder $n" + (misfires.counts[n]?.let { ": $it" } ?: "") }; misfires.counts.isNotEmpty() -> "Normal"; else -> "Not counted" }, fontWeight = FontWeight.Bold,
                color = when { bad.isNotEmpty() -> MaterialTheme.colorScheme.error; misfires.counts.isNotEmpty() -> LocalExtra.current.ok; else -> muted })
            if (misfires.known) UiIcon("chevron_right", Modifier.size(18.dp), muted)
        }
        Text("Tap a part for its graph. Red is outside normal for what the engine is doing." + (if (shape.sure) "" else " Makers number cylinders differently, so check yours before you work on one."), style = MaterialTheme.typography.bodySmall, color = muted)
        if (picked.isNotEmpty()) com.ratchetwrench.app.ui.TextButton({ asking = true }) { Text("Not a ${shape.name}?") }
    }
}

// ------------------------------------------------------------------------------------------------------------- Misfires

@Composable
private fun MisfireList(m: MisfireState, onCylinder: (Int) -> Unit) {
    Column { Text("Misfires by cylinder", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); Text(if (m.now) "Counted by the car in this drive." else "Counted by the car in the last drive.", color = LocalExtra.current.muted) }
    (m.counts.keys + m.named).sorted().chunked(3).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { n -> val bad = n in m.bad
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (bad) MaterialTheme.colorScheme.error.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant).clickable { onCylinder(n) }.padding(10.dp).semantics(mergeDescendants = true) { contentDescription = "Cylinder $n: ${m.says(n)}" }) {
                    Text("Cylinder $n", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                    Text(m.counts[n]?.toString() ?: "Code", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                }
            }
            repeat(3 - row.size) { Box(Modifier.weight(1f)) }
        }
    }
    Text("Tap a cylinder for its last eight drives. A few stray misfires are nothing to chase.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
}

/** One cylinder: its last eight drives, and the coil swap that tells the coil from the rest. */
@Composable
internal fun CylinderSheet(n: Int, shape: EngineShape?, m: MisfireState, trips: List<DriveTrip>, onDismiss: () -> Unit) {
    val bad = n in m.bad; val other = shape?.other(n); var swap by remember { mutableStateOf<Boolean?>(null) }
    val past = remember(trips) { Misfires.history(trips, n) }; val error = MaterialTheme.colorScheme.error; val good = LocalExtra.current.ok
    Sheet(onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Cylinder $n" + if (shape != null && shape.banks.size > 1) ", bank ${shape.bankOf(n)}" else "", color = LocalExtra.current.muted)
                Text(m.says(n), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            }
            if (bad) Pill("Misfiring", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer) else Pill("Normal", LocalExtra.current.okSoft, good)
        }
        if (past.size > 1) {
            val top = past.maxOf { it.second }.coerceAtLeast(Misfires.MANY)
            Row(Modifier.fillMaxWidth().height(110.dp).semantics(mergeDescendants = true) { contentDescription = "Misfires in the last ${past.size} drives: ${past.joinToString { it.second.toString() }}" }, verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                past.forEach { (_, x) -> Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("$x", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    Box(Modifier.fillMaxWidth().height((3 + 80f * x / top).dp).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(if (x >= Misfires.MANY) error else good))
                } }
            }
            Text("The last ${past.size} drives, from ${shortDay(past.first().first)} to ${shortDay(past.last().first)}.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
        }
        if (!bad) Text("A stray misfire now and then is nothing to chase.")
        else if (other != null) {
            Column { Text("Find out if it's the coil", fontWeight = FontWeight.Bold); Text("With the engine off, swap its coil with cylinder $other's, then drive again. Which one misfires now?") }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { SecondaryButton("Cylinder $other", null, Modifier.weight(1f)) { swap = true }; SecondaryButton("Still cylinder $n", null, Modifier.weight(1f)) { swap = false } }
            swap?.let { moved -> Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp)) {
                Text(if (moved) "The coil is bad" else "It isn't the coil", fontWeight = FontWeight.Bold)
                Text(if (moved) "The misfire moved with it. Replace the coil that is now on cylinder $other." else "Check the spark plug next, then the injector and the compression.")
            } }
        } else Text("Check its spark plug and coil first, then the injector and the compression.")
        SecondaryButton("Close", null, Modifier.fillMaxWidth(), onClick = onDismiss)
    }
}
