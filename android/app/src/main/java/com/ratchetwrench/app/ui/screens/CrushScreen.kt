// CrushScreen.kt — deleting one vehicle (Edit vehicle > Delete vehicle > Delete, D164): it goes into the crusher.
//
// The delete itself (Repository.deleteVehicle) starts the moment the screen opens and runs in the background; the
// animation is only the show, and the Garage comes back once both are done.  If the delete fails, the show stops and the
// error is shown as a message (the app never closes).  With animations off on the phone it skips straight to the Garage.
// Where everything is at each moment: domain/CrushTimeline.kt (side walls squeeze first, then a fixed-size platen drops).
// The crunch uses the breaker bar's shake and strong buzz (DataScreens.kt).  Approved preview: "Vehicle delete crush preview".
package com.ratchetwrench.app.ui.screens

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.domain.CrushTimeline
import com.ratchetwrench.app.domain.CrushTimeline.Caption
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.TopBar
import com.ratchetwrench.app.ui.UiIcon
import com.ratchetwrench.app.ui.onMain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private val CRUSH_STEPS = listOf("Vehicle and service history" to CrushTimeline.DROP, "Photos and documents" to CrushTimeline.LIFT,
    "Reminders, schedule and specs" to 3300f)

/** Shown on the phone and read out by TalkBack once the vehicle is gone. */
internal fun vehicleTitle(v: Vehicle?): String =
    listOfNotNull(v?.year?.toString(), v?.make?.takeIf { it.isNotBlank() }, v?.model?.takeIf { it.isNotBlank() }).joinToString(" ")
        .ifBlank { v?.nickname?.takeIf { it.isNotBlank() } ?: "Vehicle" }

@Composable
fun CrushScreen(nav: NavHostController, id: String) {
    val ctx = LocalContext.current
    val repo = LocalRepo.current
    val haptic = LocalHapticFeedback.current
    val still = remember { runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false) }
    var vehicle by remember { mutableStateOf<Vehicle?>(null) }
    var records by remember { mutableStateOf(0) }
    var photos by remember { mutableStateOf(0) }
    var deleted by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val clock = remember { Animatable(0f) }
    val toGarage = { nav.popBackStack("garage", false); Unit }
    BackHandler(error == null) { }   // it's already being deleted; Back can't stop it

    LaunchedEffect(id) {
        try {
            withContext(Dispatchers.IO) {
                val v = repo.db.vehicles().get(id)
                records = repo.db.entries().observeFor(id).first().size
                photos = repo.db.attachments().observeForVehicle(id).first().size
                vehicle = v
            }
            launch {
                try { withContext(Dispatchers.IO) { repo.deleteVehicle(id) }; deleted = true }
                catch (e: Exception) { error = "Deleting stopped: ${e.message ?: "unknown problem"}."; clock.stop() }
            }
            if (!still) clock.animateTo(CrushTimeline.END, tween(CrushTimeline.END.toInt(), easing = LinearEasing))
            snapshotFlow { deleted || error != null }.first { it }
            if (error == null) {
                val what = buildString {
                    append(vehicleTitle(vehicle)); append(" deleted")
                    if (records + photos > 0) append(", with $records record${if (records == 1) "" else "s"} and $photos photo${if (photos == 1) "" else "s"}")
                    append('.')
                }
                onMain { android.widget.Toast.makeText(ctx.applicationContext, what, android.widget.Toast.LENGTH_LONG).show(); toGarage() }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { error = "Deleting stopped: ${e.message ?: "unknown problem"}." }
    }

    // Haptics: a small tick as the press works, the breaker bar's strong buzz on the crunch, a tick on the shove.
    LaunchedEffect(Unit) {
        var prev = 0f
        snapshotFlow { clock.value }.collect { t ->
            val pressing = (t > CrushTimeline.SQUEEZE && t < CrushTimeline.DROP) || (t > CrushTimeline.PRESS && t < CrushTimeline.CRUNCH)
            if (pressing && (prev / 130).toInt() != (t / 130).toInt()) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            if (prev < CrushTimeline.CRUNCH && t >= CrushTimeline.CRUNCH) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            if (prev < CrushTimeline.PUSH && t >= CrushTimeline.PUSH) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            prev = t
        }
    }

    val bike = vehicle?.kind == "motorcycle"
    val t = clock.value
    val frame = CrushTimeline.at(t, CrushTimeline.size(vehicle?.kind))
    val caption = when (frame.caption) {
        Caption.SQUEEZE -> if (bike) "Folding the bars in…" else "Squeezing the doors in…"
        Caption.CRUSH -> if (bike) "Pressing it flat…" else "Bringing the roof down…"
        Caption.CRUNCH -> "CRUNCH!"
        Caption.CUBED -> "Cubed."
        Caption.OFF -> "Off the lot."
        Caption.GONE -> "Gone."
        Caption.NONE -> ""
    }
    Scaffold(topBar = { TopBar("Deleting", onBack = if (error != null) toGarage else null) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.widthIn(max = 480.dp).fillMaxWidth().aspectRatio(320f / 260f).clip(RoundedCornerShape(18.dp))
                .semantics { contentDescription = "${vehicleTitle(vehicle)} is crushed into a cube and pushed away" }) {
                if (vehicle != null || t > 0f) CrusherScene(t, frame, bike)
            }
            Text(error ?: caption, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                color = if (error != null || frame.caption == Caption.CRUNCH) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            if (frame.caption == Caption.GONE && error == null) Text("${vehicleTitle(vehicle)}, $records records and $photos photos",
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CRUSH_STEPS.forEach { (label, at) ->
                    val done = deleted && (still || t >= at)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(if (done) "✓" else "○", color = if (done) LocalExtra.current.ok else LocalExtra.current.muted, fontWeight = FontWeight.Bold)
                        Text(label, color = if (done) MaterialTheme.colorScheme.onSurface else LocalExtra.current.muted)
                    }
                }
            }
            if (error != null) PrimaryButton("Back to the Garage", null, Modifier.fillMaxWidth()) { toGarage() }
        }
    }
}

// ------------------------------------------------------------------------------------------------ drawing

private val Glass = Color(0xFFBFDBFE)
private val Tire = Color(0xFF111111)
private val Rim = Color(0xFF9CA3AF)
private val Chrome = Color(0xFFD1D5DB)
private val Iron = Color(0xFF374151)
private val HazardYellow = Color(0xFFFACC15)
private val HazardBlack = Color(0xFF111827)

private class Paint(val body: Color, val dark: Color, val light: Color)
private val CarPaint = Paint(Color(0xFF2563EB), Color(0xFF1E3A8A), Color(0xFF60A5FA))
private val BikePaint = Paint(Color(0xFFDC2626), Color(0xFF7F1D1D), Color(0xFFF87171))

/** A bit of flying glass, a spark, a bolt or a puff of dust: where it is is worked out from the time alone. */
private class Bit(val kind: Int, val at: Float, val x: Float, val y: Float, val vx: Float, val vy: Float, val spin: Float, val life: Float)
private const val GLASS = 0; private const val SPARK = 1; private const val BOLT = 2; private const val DUST = 3

private fun bits(bike: Boolean): List<Bit> {
    val r = Random(if (bike) 11 else 3)
    val s = CrushTimeline.size(if (bike) "motorcycle" else "car")
    val out = ArrayList<Bit>()
    val g = CrushTimeline.at(CrushTimeline.PRESS, s)
    repeat(if (bike) 6 else 16) {
        out += Bit(GLASS, CrushTimeline.PRESS, 160 + (r.nextFloat() - .5f) * 40, CrushTimeline.FLOOR - g.h * .75f,
            (r.nextFloat() - .5f) * .35f, -.15f - r.nextFloat() * .2f, (r.nextFloat() - .5f) * .9f, 900f)
    }
    val k = CrushTimeline.at(CrushTimeline.CRUNCH, s)
    for ((px, py, n) in listOf(Triple(k.left + 2, k.top + 3, 10), Triple(k.right - 2, k.top + 3, 10), Triple(k.left + 2, 218f, 5), Triple(k.right - 2, 218f, 5)))
        repeat(n) {
            val a = -PI / 2 + (r.nextFloat() - .5f) * 2.6; val sp = .18f + r.nextFloat() * .3f
            out += Bit(SPARK, CrushTimeline.CRUNCH, px, py, (cos(a) * sp).toFloat(), (sin(a) * sp).toFloat(), 0f, 520f)
        }
    repeat(3) { out += Bit(BOLT, CrushTimeline.CRUNCH, 160f, k.top + 6, (r.nextFloat() - .5f) * .3f, -.32f - r.nextFloat() * .12f, (r.nextFloat() - .5f) * 1.4f, 1100f) }
    var at = 2835f
    while (at < 3460f) {
        val f = CrushTimeline.at(at, s)
        out += Bit(DUST, at, f.cubeX - s.cube / 2 + 6, 216f, -.03f - r.nextFloat() * .04f, -.02f - r.nextFloat() * .02f, 0f, 700f)
        at += 45f
    }
    return out
}

/** Crumpled metal: every point moves a little, more as [k] goes to 1. */
private fun jig(x: Float, y: Float, k: Float) = Offset(
    x + k * (6 * sin(x * .21f + y * .13f) + 3 * sin(y * .5f + 1)), y + k * (6 * sin(y * .19f - x * .17f) + 2.5f * sin(x * .43f)))

private fun shape(k: Float, vararg p: Float): Path {
    val path = Path()
    val n = p.size / 2
    for (i in 0 until n) {
        val x0 = p[2 * i]; val y0 = p[2 * i + 1]; val x1 = p[(2 * i + 2) % p.size]; val y1 = p[(2 * i + 3) % p.size]
        val steps = (kotlin.math.hypot(x1 - x0, y1 - y0) / 8).toInt().coerceAtLeast(1)
        for (s in 0 until steps) {
            val q = s.toFloat() / steps; val o = jig(x0 + (x1 - x0) * q, y0 + (y1 - y0) * q, k)
            if (i == 0 && s == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
        }
    }
    path.close(); return path
}

private fun DrawScope.wheel(x: Float, y: Float, r: Float, k: Float, draw: DrawScope.(Offset, Float, Float) -> Unit) {
    val c = jig(x, y, k); val rx = r * (1 + .2f * k); val ry = r * (1 - .25f * k)
    draw(c, rx, ry)
}

private fun DrawScope.oval(color: Color, c: Offset, rx: Float, ry: Float, style: androidx.compose.ui.graphics.drawscope.DrawStyle = androidx.compose.ui.graphics.drawscope.Fill) =
    drawOval(color, Offset(c.x - rx, c.y - ry), Size(rx * 2, ry * 2), style = style)

private fun DrawScope.car(p: Paint, k: Float) {
    drawPath(shape(k, -108f, -20f, -109f, -34f, -104f, -41f, -95f, -44f, -60f, -48f, -35f, -72f, -25f, -76f, 35f, -76f, 48f, -72f,
        78f, -48f, 100f, -44f, 108f, -38f, 110f, -28f, 110f, -18f, 104f, -14f, -104f, -14f), p.body)
    drawPath(shape(k, -30f, -70f, -6f, -70f, -6f, -50f, -52f, -48f), Glass)
    drawPath(shape(k, 0f, -70f, 33f, -70f, 42f, -67f, 64f, -50f, 0f, -50f), Glass)
    drawLine(p.dark, jig(-3f, -70f, k), jig(-3f, -18f, k), 2f)
    drawLine(p.dark, jig(-56f, -46f, k), jig(-56f, -18f, k), 2f)
    drawLine(p.dark, jig(-108f, -26f, k), jig(110f, -26f, k), 3f)
    drawPath(shape(k, 101f, -40f, 110f, -40f, 110f, -34f, 101f, -34f), Color(0xFFFDE68A))
    drawPath(shape(k, -109f, -41f, -103f, -41f, -103f, -34f, -109f, -34f), Color(0xFFF87171))
    for (x in listOf(-68f, 70f)) {
        drawPath(shape(k, x - 24, -14f, x - 17, -31f, x, -38f, x + 17, -31f, x + 24, -14f), Color(0xFF0B1120))
        wheel(x, -19f, 19f, k) { c, rx, ry -> oval(Tire, c, rx, ry); oval(Rim, c, rx * .53f, ry * .53f); oval(Iron, c, 3f, 3f) }
    }
}

private fun DrawScope.bike(p: Paint, k: Float) {
    for (x in listOf(-66f, 66f)) wheel(x, -27f, 23f, k) { c, rx, ry ->
        oval(Tire, c, rx, ry, Stroke(8f)); oval(Color(0xFF6B7280), c, rx * .74f, ry * .74f, Stroke(1.5f))
        for (a in 0 until 4) { val t = a * PI / 4; val dx = (cos(t) * rx * .74f).toFloat(); val dy = (sin(t) * ry * .74f).toFloat()
            drawLine(Rim, Offset(c.x - dx, c.y - dy), Offset(c.x + dx, c.y + dy), 1.5f) }
        oval(Chrome, c, 4f, 4f)
    }
    val frame = listOf(-66f to -27f, -34f to -66f, 22f to -74f, 48f to -98f).map { (x, y) -> jig(x, y, k) }
    for (i in 0 until frame.size - 1) drawLine(Iron, frame[i], frame[i + 1], 6f, StrokeCap.Round)
    drawLine(Chrome, jig(48f, -98f, k), jig(66f, -27f, k), 6f, StrokeCap.Round)
    drawPath(shape(k, -22f, -60f, 20f, -60f, 20f, -28f, -22f, -28f), Iron)
    drawLine(Chrome, jig(-8f, -36f, k), jig(-84f, -48f, k), 7f, StrokeCap.Round)
    drawPath(shape(k, -12f, -70f, -6f, -84f, 4f, -90f, 20f, -90f, 34f, -88f, 42f, -74f, 20f, -68f), p.body)
    drawPath(shape(k, -58f, -72f, -36f, -80f, -12f, -72f, -14f, -66f, -54f, -66f), Tire)
    drawLine(p.body, jig(-62f, -70f, k), jig(-88f, -64f, k), 5f, StrokeCap.Round)
    drawLine(Tire, jig(40f, -104f, k), jig(60f, -110f, k), 4f, StrokeCap.Round)
    oval(Color(0xFFFDE68A), jig(60f, -90f, k), 7f, 7f)
}

private fun DrawScope.cube(p: Paint, c: Float, bike: Boolean) {
    val h = c / 2; val d = c * .16f; val dy = d * .7f
    drawPath(Path().apply { moveTo(-h, -c); lineTo(-h + d, -c - dy); lineTo(h + d, -c - dy); lineTo(h, -c); close() }, p.light)
    drawPath(Path().apply { moveTo(h, -c); lineTo(h + d, -c - dy); lineTo(h + d, -dy); lineTo(h, 0f); close() }, p.dark)
    drawRect(p.body, Offset(-h, -c), Size(c, c))
    clipRect(-h, -c, h, 0f) {
        val r = Random(if (bike) 11 else 3)
        for (i in 0 until 7) {
            val y = -c + (i + .6f) * c / 7.3f
            val line = Path().apply { moveTo(-h, y); var x = -h + 8; while (x <= h) { lineTo(x, y + (r.nextFloat() - .5f) * 7); x += 8 } }
            drawPath(line, (if (i % 2 == 1) p.dark else p.light).copy(alpha = .75f), style = Stroke(if (i % 2 == 1) 2f else 1.4f))
        }
        if (!bike) {
            drawPath(Path().apply { moveTo(-h + 6, -c * .62f); relativeLineTo(c * .4f, -6f); relativeLineTo(-4f, 9f); relativeLineTo(-c * .3f, 4f); close() }, Glass)
            oval(Tire, Offset(-h + 12, -c * .1f), 14f, 10f); oval(Tire, Offset(h - 10, -c * .15f), 11f, 8f); oval(Rim, Offset(h - 10, -c * .2f), 4f, 4f)
            drawRect(Color(0xFFFDE68A), Offset(h - 9, -c * .55f), Size(8f, 5f))
        } else {
            drawLine(Chrome, Offset(-h, -c * .45f), Offset(h, -c * .52f), 5f)
            oval(Tire, Offset(-h + 11, -c * .1f), 12f, 9f)
            oval(Tire, Offset(h - 12, -c * .3f), 9f, 9f, Stroke(4f))
            drawLine(Tire, Offset(h - 4, -c * .8f), Offset(h - 26, -c * .8f + 8), 4f)
            drawRect(Iron, Offset(-h + 10, -c * .75f), Size(c * .35f, c * .18f))
        }
    }
    drawRect(Color.Black.copy(alpha = .4f), Offset(-h, -c), Size(c, c), style = Stroke(1.5f))
}

private val SteelV = Brush.verticalGradient(listOf(Color(0xFFE5E7EB), Color(0xFF9CA3AF), Color(0xFF4B5563)))
private fun steelH(x: Float, w: Float) = Brush.horizontalGradient(listOf(Color(0xFF6B7280), Color(0xFFD1D5DB), Color(0xFF4B5563)), x, x + w)
private fun steelV(y: Float, h: Float) = Brush.verticalGradient(listOf(Color(0xFFE5E7EB), Color(0xFF9CA3AF), Color(0xFF4B5563)), y, y + h)

private fun DrawScope.hazard(x: Float, y: Float, w: Float, h: Float) {
    clipRect(x, y, x + w, y + h) {
        drawRect(HazardBlack, Offset(x, y), Size(w, h))
        var s = x - h - 20
        while (s < x + w + h) {
            drawPath(Path().apply { moveTo(s, y + h); lineTo(s + h, y); lineTo(s + h + 7, y); lineTo(s + 7, y + h); close() }, HazardYellow)
            s += 14
        }
    }
}

@Composable
private fun CrusherScene(t: Float, f: CrushTimeline.Frame, bike: Boolean) {
    val s = CrushTimeline.size(if (bike) "motorcycle" else "car")
    val paint = if (bike) BikePaint else CarPaint
    val flying = remember(bike) { bits(bike) }
    Canvas(Modifier.fillMaxSize()) {
        val sc = size.width / 320f
        val pressing = (t > CrushTimeline.SQUEEZE && t < CrushTimeline.DROP) || (t > CrushTimeline.PRESS && t < CrushTimeline.CRUNCH)
        val shake = f.shake + if (pressing) sin(t * 1.7f) * .9f else 0f
        withTransform({ scale(sc, sc, Offset.Zero); translate(shake, 0f) }) {
            val floor = CrushTimeline.FLOOR
            // The bay: back wall, its panel seams, and the tread-plate floor.
            drawRect(Brush.verticalGradient(listOf(Color(0xFF2B3445), Color(0xFF151B27)), 0f, floor), Offset(-20f, -20f), Size(360f, floor + 20))
            for (x in 40..280 step 60) drawLine(Color.White.copy(alpha = .06f), Offset(x.toFloat(), 0f), Offset(x.toFloat(), floor), 2f)
            drawRect(Color(0xFF4B5563), Offset(-20f, floor), Size(360f, 60f))
            for (x in -16..336 step 16) for (y in 0..3) {
                val yy = floor + 6 + y * 10; val xx = x + (y % 2) * 8f
                drawLine(Color(0xFF6B7280), Offset(xx + 2, yy + 4), Offset(xx + 7, yy), 2f, StrokeCap.Round)
                drawLine(Color(0xFF6B7280), Offset(xx + 10, yy), Offset(xx + 15, yy + 4), 2f, StrokeCap.Round)
            }
            drawRect(Color(0xFF9CA3AF), Offset(-20f, floor - 1), Size(360f, 3f))
            // Shadow, then the vehicle (squeezed and crumpled), then the cube it becomes.
            if (t < 3450f) {
                val shadowW = if (f.cubeAlpha > 0) minOf(f.w, 320 - f.cubeX + f.w / 2).coerceAtLeast(0f) else f.w
                oval(Color.Black.copy(alpha = .45f), Offset(if (f.cubeAlpha > 0) f.cubeX else 160f, floor + 1), shadowW / 2 + 4, 5f)
            }
            if (f.vehicleAlpha > 0f) withTransform({ translate(160f, floor); scale(f.w / s.w, f.h / s.h, Offset.Zero) }) {
                val layer = androidx.compose.ui.graphics.Paint().apply { alpha = f.vehicleAlpha }
                drawContext.canvas.saveLayer(androidx.compose.ui.geometry.Rect(-130f, -140f, 130f, 10f), layer)
                if (bike) bike(paint, f.crumple) else car(paint, f.crumple)
                drawContext.canvas.restore()
            }
            if (f.cubeAlpha > 0f) withTransform({ translate(f.cubeX, floor); rotate(f.cubeTilt, Offset.Zero); scale(f.w / s.cube, f.h / s.cube, Offset.Zero) }) {
                val layer = androidx.compose.ui.graphics.Paint().apply { alpha = f.cubeAlpha }
                drawContext.canvas.saveLayer(androidx.compose.ui.geometry.Rect(-s.cube, -s.cube * 1.3f, s.cube, 4f), layer)
                cube(paint, s.cube, bike)
                drawContext.canvas.restore()
            }
            // The top platen: one fixed size, the gap the walls close to.
            val pl = f.platenLeft; val pw = f.platen
            for (k in listOf(.3f, .7f)) drawRect(steelH(pl + pw * k - 5, 10f), Offset(pl + pw * k - 5, -20f), Size(10f, (f.top - 16 + 20).coerceAtLeast(0f)))
            drawRect(steelV(f.top - 16, 16f), Offset(pl, f.top - 16), Size(pw, 16f))
            hazard(pl, f.top - 5, pw, 5f)
            // Left wall, the pusher.
            drawRect(steelV(146f, 14f), Offset(-20f, 146f), Size((f.left - 16 + 20).coerceAtLeast(0f), 14f))
            drawRect(steelH(f.left - 16, 16f), Offset(f.left - 16, 78f), Size(16f, 142f))
            hazard(f.left - 5, 78f, 5f, 142f)
            // Right wall, which lifts like a gate.
            withTransform({ translate(0f, f.gate) }) {
                drawRect(steelV(146f, 14f), Offset(f.right + 16, 146f), Size(360f, 14f))
                drawRect(steelH(f.right, 16f), Offset(f.right, 78f), Size(16f, 142f))
                hazard(f.right, 78f, 5f, 142f)
            }
            // Glass, sparks, bolts and dust.
            for (b in flying) {
                val dt = t - b.at
                if (dt < 0 || dt > b.life) continue
                val k = dt / b.life
                val g = if (b.kind == DUST) 0f else .0009f
                val x = b.x + b.vx * dt
                var y = b.y + b.vy * dt + .5f * g * dt * dt
                when (b.kind) {
                    GLASS -> withTransform({ translate(x, y); rotate(b.spin * dt, Offset.Zero) }) {
                        drawPath(Path().apply { moveTo(0f, -4f); lineTo(3f, 2f); lineTo(-3f, 3f); close() }, Color(0xFFDBEAFE).copy(alpha = 1 - k * k))
                    }
                    SPARK -> {
                        val a = atan2(b.vy + g * dt, b.vx); val dx = cos(a) * 5; val dy = sin(a) * 5
                        drawLine((if (b.x.toInt() % 2 == 0) Color(0xFFF59E0B) else Color(0xFFFDE047)).copy(alpha = 1 - k * k),
                            Offset(x - dx, y - dy), Offset(x + dx, y + dy), 2.5f, StrokeCap.Round)
                    }
                    BOLT -> {
                        y = minOf(y, 216f)
                        withTransform({ translate(x, y); rotate(b.spin * dt, Offset.Zero) }) {
                            val hex = Path().apply { for (i in 0 until 6) { val a = PI / 3 * i + PI / 6; val px = (cos(a) * 4.6).toFloat(); val py = (sin(a) * 4.6).toFloat(); if (i == 0) moveTo(px, py) else lineTo(px, py) }; close() }
                            drawPath(hex, Color(0xFF94A3B8).copy(alpha = 1 - k * k)); drawPath(hex, Color(0xFF334155), style = Stroke(1f))
                        }
                    }
                    DUST -> oval(Color(0xFF9CA3AF).copy(alpha = .45f * (1 - k)), Offset(x, y), 3 + k * 9, 3 + k * 9)
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ the button

/** Edit vehicle's Delete vehicle: a red outline with a red trash can, like Erase everything in Settings (Daniel picked it, D164). */
@Composable
fun RedDeleteButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val red = MaterialTheme.colorScheme.error
    OutlinedButton(onClick, modifier.heightIn(min = 52.dp), shape = RoundedCornerShape(14.dp), border = BorderStroke(1.5.dp, red)) {
        UiIcon("trash", Modifier.size(20.dp), red); Spacer(Modifier.width(8.dp))
        Text(text, fontWeight = FontWeight.SemiBold, color = red)
    }
}
