// ClearCodes.kt — Clear Codes, step by step (D191).  One sheet, opened from every Pulse page, the Trouble codes screen and the widget:
//   1. Ask: the engine must be off and the ignition on.  The car itself is watched for that; the button only appears once it says so.  Turning
//      the engine off usually drops the connection, so the sheet connects again by itself until the ignition is on.
//   2. Run: the check engine light glows, and goes out only when the car has confirmed.
//   3. Done (what was cleared, when, the mileage, where it's saved), or: the car didn't clear it, nothing changed.
package com.ratchetwrench.app.ui.screens.pulse

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ratchetwrench.app.data.Pulse
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.domain.obd.ClearCheck
import com.ratchetwrench.app.domain.obd.Pids
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.UiIcon
import com.ratchetwrench.app.ui.miles
import com.ratchetwrench.app.ui.prettyDateTime
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Whether Android's "remove animations" setting is on. */
@Composable
private fun stillScreen(): Boolean {
    val ctx = LocalContext.current
    return remember { android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClearCodesSheet(v: Vehicle, onHistory: () -> Unit, onDismiss: () -> Unit) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by Pulse.state.collectAsState()
    val live by Pulse.live.collectAsState()
    val codes by repo.db.diag().observeCodes(v.id).collectAsState(initial = emptyList())
    val open = codes.filter { it.open && it.status != "permanent" }
    var stage by remember { mutableStateOf("ask") }      // ask | run | done | fail
    var result by remember { mutableStateOf<Pulse.Cleared?>(null) }
    val out = remember { Animatable(0f) }                // the light: 0 = on, 1 = out
    val still = stillScreen()
    val mine = st.vehicleId == v.id
    val check = ClearCheck.of(st.phase == "on" && mine, live)
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { stage != "run" })

    DisposableEffect(Unit) { Pulse.hurry = true; onDispose { Pulse.hurry = false } }
    // Not connected, or the ignition was turned off on the way: connect again until the car answers.
    LaunchedEffect(st.phase, mine, stage) {
        if (stage != "ask" || (mine && (st.phase == "on" || st.phase == "connecting"))) return@LaunchedEffect
        if (mine && st.phase == "error") delay(2500)
        repo.store.obdVehicle = v.id
        Pulse.connect(ctx, v.id)
    }

    fun clear() {
        stage = "run"
        scope.launch {
            out.snapTo(0f)
            // the light is seen glowing for a moment even when the car answers at once
            val shown = async { delay(if (still) 0 else 1400) }
            val r = Pulse.clearCodes(ctx)
            shown.await()
            result = r
            if (r.ok) {
                if (still) out.snapTo(1f) else out.animateTo(1f, keyframes {
                    durationMillis = 1000
                    0f at 0; 0.75f at 130; 0f at 230; 0f at 330; 0.8f at 420; 0.35f at 560; 1f at 1000
                })
                if (!still) delay(350)
                stage = "done"
            } else stage = "fail"
        }
    }

    ModalBottomSheet(onDismissRequest = { if (stage != "run") onDismiss() }, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (stage == "ask" && !check.ready) {
                Title(if (check.moving) "Park, then turn the engine off" else "Turn the engine off first", "Then switch the ignition to ON without starting the engine.")
                // The demo has no key to turn: touching this one does it.
                val demo = repo.store.obdAddress == "demo"
                Ignition(still, if (demo) Modifier.clickable(onClickLabel = "Turn the demo key to ON") { Pulse.lastDemo?.engineOn = false } else Modifier)
                Steps(listOf(Step("Engine Off", check.engineOff, live["rpm"]?.takeIf { mine }?.let { Pids.text(Pids.byKey.getValue("rpm"), it, v.mileage_unit) } ?: "Pending"), Step("Ignition On", false, "Pending")))
                if (st.phase == "error" && mine && !st.carOff) Text(st.message ?: "Couldn't connect.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Text("Push-Button Start: Press the start button without touching the brakes until the dash lights up.", color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                SecondaryButton("Cancel", null, Modifier.fillMaxWidth(), onClick = onDismiss)
            } else if (stage == "ask") {
                Title(if (open.isEmpty()) "Ready to clear" else "Ready to clear " + open.joinToString(", ") { it.code }, if (open.isEmpty()) "No codes right now. This gives you a clean baseline." else null)
                Steps(listOf(Step("Engine Off", true, "0 rpm"), Step("Ignition On", true, live["voltage"]?.let { Pids.text(Pids.byKey.getValue("voltage"), it, v.mileage_unit) } ?: "")))
                Pair2({ SecondaryButton("Cancel", null, it, onClick = onDismiss) }) { m ->
                    Button({ clear() }, m.heightIn(min = 52.dp), shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)) { Text("Clear Codes", fontWeight = FontWeight.SemiBold) }
                }
            } else {
                CheckEngineLight(out.value, glowing = stage == "run" && !still)
                val r = result
                if (stage == "done" && r != null) {
                    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                        Title(if (r.codes.isEmpty()) "Clean baseline set" else if (r.lightOn) "Codes cleared" else "Check engine light is off", null)
                    }
                    Facts(listOfNotNull(
                        "Cleared" to if (r.codes.isEmpty()) "No codes were stored" else r.codes.joinToString("\n") { "${it.code} · ${it.description}" },
                        "When" to prettyDateTime(r.at),
                        r.mileage?.let { "Mileage" to miles(it, v.mileage_unit) },
                        r.still.takeIf { it.isNotEmpty() }?.let { "Still reported" to it.joinToString(", ") },
                        "Saved in" to "History > Diagnostics"))
                    Pair2({ SecondaryButton("See in History", null, it, onClick = onHistory) }) { PrimaryButton("Done", null, it, onClick = onDismiss) }
                } else if (stage == "fail") {
                    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { Title("The car didn't clear it", "Nothing changed. Check that the ignition is on and the engine is off.") }
                    Pair2({ SecondaryButton("Cancel", null, it, onClick = onDismiss) }) { PrimaryButton("Try again", null, it) { stage = "ask" } }
                }
            }
        }
    }
}

@Composable
private fun Title(text: String, sub: String?) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text, Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        if (sub != null) Text(sub, Modifier.fillMaxWidth(), color = LocalExtra.current.muted, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Pair2(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { first(Modifier.weight(1f)); second(Modifier.weight(1f)) }
}

private class Step(val name: String, val ok: Boolean, val value: String)

@Composable
private fun Steps(steps: List<Step>) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 14.dp)) {
        steps.forEachIndexed { i, s ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).semantics(mergeDescendants = true) { contentDescription = "${s.name}: ${if (s.ok) "yes" else "not yet"}. ${s.value}" },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(26.dp).clip(CircleShape).background(if (s.ok) LocalExtra.current.ok else MaterialTheme.colorScheme.outline), contentAlignment = Alignment.Center) {
                    if (s.ok) UiIcon("check", Modifier.size(16.dp), MaterialTheme.colorScheme.surface)
                }
                Text(s.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                Text(s.value, color = LocalExtra.current.muted)
            }
        }
    }
}

/** Label and value, one under the other: what was saved. */
@Composable
internal fun Facts(rows: List<Pair<String, String>>) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 14.dp)) {
        rows.forEachIndexed { i, (label, value) ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(label, Modifier.weight(0.36f), color = LocalExtra.current.muted)
                Text(value, Modifier.weight(0.64f), fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
            }
        }
    }
}

private const val ENGINE = "M8 4.6h6M11 4.6V8M6 8h8.6l2.4 2.6h1.6V9.2H21v8h-2.4v-1.5H17v3H9.6L7 16H6zM2.6 9.2v6M2.6 12.2H6"
private val AMBER = Color(0xFFFFB020)

/** The check engine light on a dark dash.  [out]: 0 = lit, 1 = off. */
@Composable
private fun CheckEngineLight(out: Float, glowing: Boolean) {
    val path = remember { PathParser().parsePathString(ENGINE).toPath() }
    val t = rememberInfiniteTransition(label = "light")
    val beat by t.animateFloat(0f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "beat")
    val lit = (1 - out) * if (glowing) 1f - beat * 0.28f else 1f
    Canvas(Modifier.fillMaxWidth().height(212.dp).clip(RoundedCornerShape(18.dp)).background(Brush.radialGradient(listOf(Color(0xFF1B1E27), Color(0xFF08090C))))
        .semantics { contentDescription = if (out < 0.5f) "Check engine light on" else "Check engine light off" }) {
        val side = 118.dp.toPx(); val s = side / 24
        if (lit > 0.02f) drawCircle(Brush.radialGradient(listOf(Color(0xFFFF9A00).copy(alpha = 0.34f * lit), Color.Transparent), center, side), side, center)
        translate(center.x - side / 2, center.y - side / 2) {
            scale(s, s, Offset.Zero) {
                if (lit > 0.02f) drawPath(path, Color(0xFFFF9A00).copy(alpha = 0.22f * lit), style = Stroke(4.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(path, lerp(Color(0xFF343843), AMBER, lit.coerceIn(0f, 1f)), style = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

/** The ignition switch, with the key turning from OFF to ON. */
@Composable
private fun Ignition(still: Boolean, modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "key")
    val turn by t.animateFloat(-62f, 28f, infiniteRepeatable(keyframes { durationMillis = 3200; -62f at 0; -62f at 560 using FastOutSlowInEasing; 28f at 1450; 28f at 2700 using FastOutSlowInEasing; -62f at 3200 }, RepeatMode.Restart), label = "turn")
    Canvas(Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF0D0F14)).then(modifier).semantics { contentDescription = "Turn the key to ON" }) {
        val u = 1.dp.toPx(); val o = Offset(center.x, 112 * u)
        drawCircle(Color(0xFF1D212B), 54 * u, o); drawCircle(Color(0xFF3A4050), 54 * u, o, style = Stroke(3 * u))
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD }
        fun words(s: String, dx: Float, dy: Float, size: Float, color: Color, align: android.graphics.Paint.Align) =
            drawIntoCanvas { paint.textSize = size; paint.color = color.toArgb(); paint.textAlign = align; it.nativeCanvas.drawText(s, o.x + dx * u, o.y + dy * u, paint) }
        words("OFF", -78f, -36f, 13.sp.toPx(), Color(0xFFA4ACBB), android.graphics.Paint.Align.RIGHT)
        words("ACC", -34f, -72f, 13.sp.toPx(), Color(0xFFA4ACBB), android.graphics.Paint.Align.CENTER)
        words("ON", 36f, -72f, 17.sp.toPx(), AMBER, android.graphics.Paint.Align.CENTER)
        words("START", 76f, -36f, 13.sp.toPx(), Color(0xFFA4ACBB), android.graphics.Paint.Align.LEFT)
        drawCircle(AMBER, 4 * u, Offset(o.x + 29 * u, o.y - 61 * u))
        rotate(if (still) 28f else turn, o) {
            drawRoundRect(Color(0xFFCFD5E0), Offset(o.x - 10 * u, o.y - 48 * u), Size(20 * u, 96 * u), androidx.compose.ui.geometry.CornerRadius(10 * u))
            drawLine(Color(0xFFEA580C), Offset(o.x, o.y - 40 * u), Offset(o.x, o.y - 22 * u), 5 * u, StrokeCap.Round)
        }
    }
}
