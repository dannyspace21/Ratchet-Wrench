// PulseTires.kt — Pulse > Live > Tires (D206): the four pressures around the car, which one is low, and how each changed over the weeks.  A
// car whose sensors aren't confirmed is checked once with a gauge before anything is called low; a car without them uses the gauge alone.
package com.ratchetwrench.app.ui.screens.pulse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ratchetwrench.app.data.Pulse
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.data.moments
import com.ratchetwrench.app.domain.obd.TireDay
import com.ratchetwrench.app.domain.obd.TireSetup
import com.ratchetwrench.app.domain.obd.TireSource
import com.ratchetwrench.app.domain.obd.Tires
import com.ratchetwrench.app.ui.Field
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.Pill
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.TextButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The tires right now.  [psi] in the order of [Tires.WHEELS]; [live] = the car says so at this moment, otherwise it is from the day [at]. */
internal data class TireState(val source: TireSource?, val setup: TireSetup, val want: List<Double>?, val psi: List<Double?>, val live: Boolean, val at: Long?, val days: List<TireDay>) {
    val byHand get() = source == null
    val any get() = psi.any { it != null }
    val trusted get() = source == null || Tires.trusted(source, setup)
    /** The wheel that reads low, checked or not. */
    val lowest: Int? get() = Tires.low(psi, want)
    /** The wheel that is low, once the readings can be trusted. */
    val low: Int? get() = lowest?.takeIf { trusted }
    val unchecked: Int? get() = lowest?.takeIf { !trusted }
}

/** "35" for a vehicle in miles, "241" (kPa) for one in kilometers. */
internal fun pressure(psi: Double, unit: String) = Math.round(if (unit == "mi") psi else psi / Tires.PSI_PER_KPA).toString()
internal fun pressureUnit(unit: String) = if (unit == "mi") "psi" else "kPa"
private fun side(wheel: Int) = if (wheel % 2 == 0) "driver side" else "passenger side"

/** The tires of [v] and how to save what the owner says about them.  Changes only when a pressure does, not with every reading. */
@Composable
internal fun rememberTires(v: Vehicle, on: Boolean): Pair<TireState?, (TireSetup) -> Unit> {
    val repo = LocalRepo.current
    var setup by remember(v.id) { mutableStateOf(TireSetup.parse(repo.store.obdTires(v.id))) }
    val save: (TireSetup) -> Unit = { setup = it; repo.store.setObdTires(v.id, it.save()) }
    val keys = setup.source
    val days by produceState(emptyList<TireDay>(), v.id, keys, setup.order, setup.since) {
        if (keys == null) { value = emptyList(); return@produceState }
        repo.db.diag().observeSnapshots(v.id).conflate().map { Tires.days(it.moments(), keys, setup) }.flowOn(Dispatchers.Default).collect { value = it }
    }
    val state by produceState<TireState?>(null, v.id, on, setup, days) {
        combine(Pulse.live, Pulse.available, Pulse.sure, repo.db.specs().observeFor(v.id)) { live, available, sure, specs ->
            val found = if (on) Tires.source(available, sure) else null
            val source = if (setup.trusted == false) null else found ?: setup.source
            val want = Tires.want(specs.find { it.key == "tire_pressure_front" }?.value, specs.find { it.key == "tire_pressure_rear" }?.value)
            val now = if (on && source != null) Tires.read(source, setup, live) else emptyList()
            val last = if (source == null) setup.gauge.lastOrNull() else days.lastOrNull()
            val fresh = now.any { it != null }
            TireState(found ?: source, setup, want, if (fresh) now else last?.psi ?: List(4) { null }, fresh, if (fresh) null else last?.at, if (source == null) setup.gauge else days)
                .let { if (setup.trusted == false) it.copy(source = null) else it }
        }.distinctUntilChanged().collect { value = it }
    }
    val source = state?.source
    LaunchedEffect(source) { if (source != null && source != setup.source) save(setup.copy(source = source)) }
    return state to save
}

private fun faces(t: TireState, unit: String) = Tires.WHEELS.mapIndexed { i, name ->
    val x = t.psi[i]; val low = i == t.lowest
    WheelFace(name, x?.let { pressure(it, unit) } ?: "–", if (low) if (t.trusted) "Low" else "Low?" else if (x != null) pressureUnit(unit) else "", if (low) if (t.trusted) 2 else 1 else 0)
}

@Composable
internal fun TiresPage(v: Vehicle, t: TireState?, on: Boolean, onSave: (TireSetup) -> Unit) {
    if (t == null) return
    val repo = LocalRepo.current; val scope = rememberCoroutineScope()
    val unit = v.mileage_unit; val u = pressureUnit(unit); val search by Pulse.search.collectAsState()
    var sheet by remember { mutableStateOf("") }
    var wheel by remember { mutableStateOf<Int?>(null) }
    val specs by repo.db.specs().observeFor(v.id).collectAsState(initial = emptyList())
    val style = specs.find { it.key == "body_style" }?.value.orEmpty()
    val muted = LocalExtra.current.muted; val want = t.want; val low = t.low
    fun p(psi: Double) = pressure(psi, unit)
    val (title, text) = when {
        !t.any && t.byHand -> "Tire light on?" to (if (on && search?.done == false && t.setup.trusted == null) "Still looking for this car's tire sensors. Until they are found, measure" else "No tire pressures come from this car. Measure") + " all four tires, and the low one is marked here."
        !t.any -> "No tire pressures yet" to if (on) "The sensors wake up after a few minutes of driving." else "They show here when the adapter is connected."
        t.unchecked != null -> "Is it really the ${Tires.WHEELS[t.unchecked!!].lowercase()}?" to "These sensors aren't confirmed on this model yet. Check with a gauge once, and the app can tell you when a tire is low."
        low != null -> "${Tires.WHEELS[low]} tire is low" to "On the ${side(low)}. " + (want?.let { "Add ${p(it[low] - t.psi[low]!!)} $u to reach ${p(it[low])}." } ?: "It is well below the other three.")
        !t.trusted -> "No tire looks low" to if (t.source?.placed == false) "The car numbers its sensors without saying which wheel each one is on. Check them once with a gauge." else "These sensors aren't confirmed on this model yet. Check them once with a gauge."
        else -> "All four look good" to (want?.let { "The door sticker says ${p(it[0])} $u" + (if (p(it[0]) != p(it[2])) " in front and ${p(it[2])} $u in the rear." else ".") } ?: "None is far below the others.")
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionCard {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = if (low != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                Text(text)
                if (!t.live && t.any && t.at != null) Text((if (t.byHand) "Measured by hand, " else "Last read ") + startOf(t.at).replaceFirstChar { it.lowercase() }.let { s -> if (s.startsWith("today") || s.startsWith("yest")) s else s.replaceFirstChar { it.uppercase() } }, style = MaterialTheme.typography.bodySmall, color = muted)
            }
            CarFromAbove(style, faces(t, unit), LocalExtra.current.warn, if (t.any) ({ wheel = it }) else null)
            if (t.byHand) PrimaryButton(if (t.any) "Measure Again" else "Enter Gauge Readings", null, Modifier.fillMaxWidth()) { sheet = "gauge" }
            else if (!t.trusted && t.any) PrimaryButton("I Checked with a Gauge", null, Modifier.fillMaxWidth()) { sheet = "check" }
            Trend(t, unit, t.lowest ?: 0)
        }
        if (want == null) SecondaryButton("Add the Door Sticker's Pressure", null, Modifier.fillMaxWidth()) { sheet = "sticker" }
        if (!t.byHand && t.trusted && t.any) SecondaryButton("Tires Were Rotated", null, Modifier.fillMaxWidth()) { sheet = "rotated" }
        if (t.setup.trusted == false) TextButton({ onSave(t.setup.copy(trusted = null)) }) { Text("Use the Car's Own Sensors Again") }
    }
    wheel?.let { WheelSheet(t, it, unit) { wheel = null } }
    when (sheet) {
        "gauge" -> GaugeSheet(t, unit, { onSave(t.setup.copy(gauge = t.setup.gauge + TireDay(System.currentTimeMillis(), it))) }) { sheet = "" }
        "check", "rotated" -> PlaceSheet(t, unit, sheet == "rotated", onSave) { sheet = "" }
        "sticker" -> StickerSheet(unit, { f, r -> scope.launch { repo.saveSpec(v.id, "tire_pressure_front", "$f $u", "user"); repo.saveSpec(v.id, "tire_pressure_rear", "$r $u", "user") } }) { sheet = "" }
    }
}

/** One tire's pressure over the weeks, with the other three as thin lines. */
@Composable
private fun Trend(t: TireState, unit: String, wheel: Int) {
    fun line(i: Int) = t.days.mapNotNull { d -> d.psi[i]?.let { d.at to if (unit == "mi") it else it / Tires.PSI_PER_KPA } }
    val main = line(wheel); if (main.size < 2) return
    val u = pressureUnit(unit)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Column { Text("Pressure trend", fontWeight = FontWeight.Bold); Text("${Tires.WHEELS[wheel]}, ${if (t.byHand) "as you measured it" else "cold, the first reading of each day"}. Thin lines are the other tires.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted) }
        TrendChart(main, "${Tires.WHEELS[wheel]} tire pressure", "Touch the graph to read a day.", { "${Math.round(it)} $u" }, least = 1.0, limits = listOfNotNull(t.want?.get(wheel)?.let { it * Tires.LIGHT }?.let { if (unit == "mi") it else it / Tires.PSI_PER_KPA }),
            others = (0..3).filter { it != wheel }.map(::line)) { shortDay(it) }
        t.want?.let { ChartLegend(emptyList(), "The dash light comes on near ${pressure(it[wheel] * Tires.LIGHT, unit)} $u") }
    }
}

@Composable
private fun WheelSheet(t: TireState, wheel: Int, unit: String, onDismiss: () -> Unit) = Sheet(onDismiss) {
    val x = t.psi[wheel]; val u = pressureUnit(unit); val e = LocalExtra.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text("${Tires.WHEELS[wheel]}, ${side(wheel)}", color = e.muted)
            Text(x?.let { "${pressure(it, unit)} $u" } ?: "No reading", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        }
        when { x == null -> Unit; wheel == t.low -> Pill("Low", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer); !t.trusted -> Pill("Not checked yet", e.warnSoft, e.warn); else -> Pill("Good", e.okSoft, e.ok) }
    }
    Trend(t, unit, wheel)
    val leak = remember(t.days) { Tires.leak(t.days) }
    t.want?.let { Text("It should be ${pressure(it[wheel], unit)} $u, measured cold.") }
    when {
        leak?.wheel == wheel -> Text("It loses about ${if (unit == "mi") String.format(java.util.Locale.US, "%.1f", leak.perWeek) else pressure(leak.perWeek, unit)} $u a week while the others hold. Look for a nail, a leaking valve or a bent rim.")
        t.days.size >= 4 -> Text("It moves with the other tires. When all four drop together, it is the weather.")
    }
    SecondaryButton("Close", null, Modifier.fillMaxWidth(), onClick = onDismiss)
}

private fun digits(s: String) = s.filter { it.isDigit() || it == '.' }.take(5)

@Composable
private fun GaugeSheet(t: TireState, unit: String, onSave: (List<Double>) -> Unit, onDismiss: () -> Unit) = Sheet(onDismiss) {
    var text by remember { mutableStateOf(List(4) { "" }) }
    val u = pressureUnit(unit)
    val psi = text.map { s -> s.toDoubleOrNull()?.let { if (unit == "mi") it else it * Tires.PSI_PER_KPA }?.takeIf { it in 3.0..150.0 } }
    Text("Gauge readings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    Text("Measure them cold, in $u." + (t.want?.let { " The door sticker says ${pressure(it[0], unit)} $u." } ?: ""), color = LocalExtra.current.muted)
    for (row in 0..1) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { for (i in row * 2..row * 2 + 1) Field(Tires.WHEELS[i], text[i], { s -> text = text.toMutableList().also { it[i] = digits(s) } }, Modifier.weight(1f), numeric = true) }
    PrimaryButton("Save", null, Modifier.fillMaxWidth(), enabled = psi.all { it != null }) { onSave(psi.map { it!! }); onDismiss() }
    SecondaryButton("Cancel", null, Modifier.fillMaxWidth(), onClick = onDismiss)
}

@Composable
private fun StickerSheet(unit: String, onSave: (String, String) -> Unit, onDismiss: () -> Unit) = Sheet(onDismiss) {
    var front by remember { mutableStateOf("") }; var rear by remember { mutableStateOf("") }
    val u = pressureUnit(unit); fun ok(s: String) = Tires.sticker("$s $u") != null
    Text("Door sticker", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    Text("It is in the driver's door opening. Use the cold pressures, in $u. They are saved in Specs.", color = LocalExtra.current.muted)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Field("Front", front, { front = digits(it) }, Modifier.weight(1f), numeric = true); Field("Rear", rear, { rear = digits(it) }, Modifier.weight(1f), numeric = true) }
    PrimaryButton("Save", null, Modifier.fillMaxWidth(), enabled = ok(front) && ok(rear)) { onSave(front, rear); onDismiss() }
    SecondaryButton("Cancel", null, Modifier.fillMaxWidth(), onClick = onDismiss)
}

/** Which wheel the lowest reading belongs to: asked once when the sensors aren't confirmed, and again after the tires were rotated. */
@Composable
private fun PlaceSheet(t: TireState, unit: String, rotated: Boolean, onSave: (TireSetup) -> Unit, onDismiss: () -> Unit) = Sheet(onDismiss) {
    val known = t.psi.filterNotNull(); val u = pressureUnit(unit)
    val lowest = t.psi.indices.filter { t.psi[it] != null }.minByOrNull { t.psi[it]!! - (t.want?.get(it) ?: 0.0) }
    // without a clear difference nobody could tell which reading belongs where
    val tells = lowest != null && known.size == 4 && known.sorted().let { it[1] - it[0] } >= 2
    val now = System.currentTimeMillis()
    fun done(setup: TireSetup) { onSave(if (rotated) setup.copy(since = now) else setup); onDismiss() }
    Text(if (rotated) "Tires were rotated" else if (tells) "Which tire measured lowest?" else "Do these match your gauge?", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    if (rotated) Text("The trend starts again today." + if (tells) " Some cars keep showing the old places. Which wheel has the tire at ${pressure(t.psi[lowest!!]!!, unit)} $u now?" else " All four read about the same, so the places can't be checked right now.")
    else if (tells) Text("The car reports one at ${pressure(t.psi[lowest!!]!!, unit)} $u. Pick the one your gauge says is lowest, and each reading goes to the right wheel.")
    else Text(t.psi.mapIndexed { i, x -> "${Tires.WHEELS[i]} ${x?.let { pressure(it, unit) } ?: "–"}" }.joinToString(", ") + " $u.")
    if (tells) for (row in 0..1) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { for (i in row * 2..row * 2 + 1) SecondaryButton(Tires.WHEELS[i], null, Modifier.weight(1f)) {
        val order = t.setup.order.toMutableList(); val a = order[lowest!!]; order[lowest] = order[i]; order[i] = a
        done(t.setup.copy(order = order, trusted = true))
    } }
    if (rotated) (if (tells) SecondaryButton("Cancel", null, Modifier.fillMaxWidth(), onClick = onDismiss) else PrimaryButton("Start Again Today", null, Modifier.fillMaxWidth()) { done(t.setup) })
    else {
        // numbered sensors stay unplaced until one of them stands out
        if (!tells && t.source?.placed == true) PrimaryButton("Yes, They Match", "check", Modifier.fillMaxWidth()) { done(t.setup.copy(trusted = true)) }
        if (!tells && t.source?.placed == false) Text("They are too close together to tell which sensor is on which wheel. Try again when one is lower, or let a little air out of one tire.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
        SecondaryButton(if (tells) "None of Them Is That Low" else "No, They're Wrong", null, Modifier.fillMaxWidth()) { done(t.setup.copy(trusted = false)) }
        TextButton(onDismiss) { Text("Cancel") }
    }
}
