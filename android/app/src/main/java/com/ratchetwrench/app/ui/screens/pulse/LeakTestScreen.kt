// LeakTestScreen.kt — the one-minute air leak test (D206): idle, then 2,500 rpm, and what the difference means (LeakTest).  The result is kept
// under Pulse > Codes by itself.
package com.ratchetwrench.app.ui.screens.pulse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.Pulse
import com.ratchetwrench.app.domain.obd.LeakResult
import com.ratchetwrench.app.domain.obd.LeakTest
import com.ratchetwrench.app.domain.obd.LiveRange
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.TopBar
import com.ratchetwrench.app.ui.safeBack

/** Where the Pulse tab should open next (from the leak test), and the banks to mark on the engine. */
internal object PulseJump { var to by mutableStateOf(""); var leak by mutableStateOf<Pair<String, List<Int>>?>(null) }

/** Tests make the seconds go by faster. */
@androidx.annotation.VisibleForTesting
internal var leakClock: () -> Long = System::currentTimeMillis

/** Codes where the engine gets too much air or too little fuel: the ones this test can say something about. */
internal val LEAN = setOf("P0171", "P0174", "P2187", "P2189", "P2177", "P2179")

private fun percent(x: Double?) = x?.let { (if (it > 0.05) "+" else "") + String.format(java.util.Locale.US, "%.1f%%", it).replace('-', '−') } ?: "–"

/** The averages at idle and at 2,500 rpm, for each bank. */
@Composable
internal fun LeakTable(idle: List<Double?>, fast: List<Double?>, two: Boolean) {
    val rows = listOf(listOf("Average") + if (two) listOf("Bank 1", "Bank 2") else listOf("Fuel trim"), listOf("At idle") + idle.take(if (two) 2 else 1).map(::percent), listOf("At 2,500 rpm") + fast.take(if (two) 2 else 1).map(::percent))
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { rows.forEachIndexed { r, cells -> Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) { cells.forEachIndexed { i, s ->
        val high = r > 0 && i > 0 && (if (r == 1) idle else fast)[i - 1].let { it != null && it >= LeakResult.HIGH }
        Text(s, Modifier.weight(if (i == 0) 1.3f else 1f), textAlign = if (i == 0) TextAlign.Start else TextAlign.End, fontWeight = if (r == 0 || i == 0) null else FontWeight.Bold,
            style = if (r == 0) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyLarge, color = if (high) MaterialTheme.colorScheme.error else if (r == 0) LocalExtra.current.muted else MaterialTheme.colorScheme.onSurface)
    } } } }
}

@Composable
fun LeakTestScreen(nav: NavHostController, vehicleId: String) {
    val repo = LocalRepo.current
    val vehicle by repo.db.vehicles().observe(vehicleId).collectAsState(initial = null)
    val st by Pulse.state.collectAsState(); val live by Pulse.live.collectAsState()
    val v = vehicle ?: return
    val on = st.phase == "on" && st.vehicleId == v.id
    val test = remember { LeakTest() }; var now by remember { mutableStateOf(test.now) }
    val running = now.step == LeakTest.Step.IDLE || now.step == LeakTest.Step.FAST
    LaunchedEffect(running, on) {
        if (!running) return@LaunchedEffect
        if (!on) { test.cancel(); now = test.now; return@LaunchedEffect }
        while (true) {
            now = test.update(leakClock(), Pulse.live.value)
            now.result?.let { r -> repo.store.setObdLeaks(v.id, (listOf(r.copy(at = System.currentTimeMillis())) + LeakResult.list(repo.store.obdLeaks(v.id))).take(20).joinToString("|") { it.save() }); break }
            kotlinx.coroutines.delay(250)
        }
    }
    // the demo car's pedal goes down by itself; a real one is up to the driver
    LaunchedEffect(now.step) { Pulse.demoPedal(if (now.step == LeakTest.Step.FAST) 2_500.0 else null) }
    val view = LocalView.current
    DisposableEffect(running) { view.keepScreenOn = running; onDispose { view.keepScreenOn = false } }
    DisposableEffect(Unit) { onDispose { Pulse.demoPedal(null) } }
    val two = LiveRange.trim(live, 2) != null || now.result?.twoBanks == true
    val r = now.result; val blocked = if (on) test.blocked(live) else null
    Scaffold(topBar = { TopBar("Air leak test", onBack = { nav.safeBack() }) }, bottomBar = {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when {
                !on -> Unit
                running -> SecondaryButton("Cancel", null, Modifier.fillMaxWidth()) { test.cancel(); now = test.now }
                r != null -> {
                    if (r.verdict == LeakResult.Verdict.LEAK) PrimaryButton("Show me where on the engine", null, Modifier.fillMaxWidth()) {
                        PulseJump.leak = v.id to r.banks; PulseJump.to = "map"; if (!nav.popBackStack("vehicle/{id}", false)) nav.navigate("vehicle/${v.id}")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { SecondaryButton("Run it again", null, Modifier.weight(1f)) { test.start(); now = test.now }; SecondaryButton("Done", null, Modifier.weight(1f)) { nav.safeBack() } }
                }
                else -> PrimaryButton("Start the test", null, Modifier.fillMaxWidth(), enabled = blocked == null) { test.start(); now = test.now }
            }
        }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!on) { Text("Connect the adapter first. The test reads the fuel trim while the engine runs."); ConnectionCard(nav, v); return@Column }
            Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(when (now.step) { LeakTest.Step.READY -> "Leave it idling in Park"; LeakTest.Step.IDLE -> "Hold still, engine idling"; LeakTest.Step.FAST -> "Now hold 2,500 rpm"; LeakTest.Step.DONE -> r!!.title }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(when (now.step) { LeakTest.Step.READY -> "Warm engine, parking brake on, outside or with the door open. It takes about a minute."; LeakTest.Step.IDLE -> "Measuring the fuel trim at idle."; LeakTest.Step.FAST -> "Press the pedal gently in Park and keep it there."; LeakTest.Step.DONE -> r!!.text })
                (now.wait ?: blocked.takeIf { now.step == LeakTest.Step.READY })?.let { Text(it, fontWeight = FontWeight.SemiBold, color = LocalExtra.current.warn) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (s in listOf(LeakTest.Step.IDLE, LeakTest.Step.FAST)) Box(Modifier.weight(1f).height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(if (now.step > s) 1f else if (now.step == s) now.part else 0f).background(MaterialTheme.colorScheme.primary))
            } }
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(if (two) "Total trim, bank 1" else "Total fuel trim", color = LocalExtra.current.muted); Text(percent(LiveRange.trim(live, 1)), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold) }
                    Column(horizontalAlignment = Alignment.End) { Text("Engine speed", color = LocalExtra.current.muted); Text(live["rpm"]?.let { "%,d rpm".format(java.util.Locale.US, Math.round(it)) } ?: "—", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
                }
                if (now.points.size > 1) {
                    val t0 = now.points.first().first
                    TrendChart(now.points.map { it.first to it.second }, "Total fuel trim during the test", if (two) "The thin line is bank 2." else "Touch the graph to read a moment.", { percent(it) }, suffix = "%", least = 1.0, zero = true, limits = listOf(-10.0, 10.0), ends = "Start" to "Now",
                        others = if (two) listOf(now.points.mapNotNull { p -> p.third?.let { p.first to it } }) else emptyList()) { "${(it - t0) / 1000} seconds in" }
                    ChartLegend(emptyList(), "Normal is between −10% and +10%")
                }
                if (now.step != LeakTest.Step.READY) LeakTable(now.idle, now.fast, two)
            }
            if (r != null) Text("Saved under Pulse > Codes. It is a strong hint, not a proof: a smoke test shows the exact spot.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
        }
    }
}
