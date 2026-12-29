// PulseCharts.kt — the charts for what Pulse saved (D191), drawn like Sauron's own: the same smooth shaded line, faint grid, small numbers and
// touch to read (AlphaTab.kt, AlphaTimeline.kt).  Pure drawing: the numbers come from Trips, HealthSigns and the saved codes.
package com.ratchetwrench.app.ui.screens.pulse

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ratchetwrench.app.ui.screens.alpha.AText
import com.ratchetwrench.app.ui.screens.alpha.AlphaCurves
import com.ratchetwrench.app.ui.screens.alpha.alphaColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** Something that happened, on a graph: a line with a dot at the top (a ring when [hollow]). */
data class Mark(val at: Long, val name: String, val color: Color, val hollow: Boolean = false)

/** Five lines of round numbers around the values; the same rule as the web (niceScale in pulse-charts.js). */
internal data class Scale(val from: Double, val step: Double, val decimals: Int) { val top get() = from + 4 * step }
internal fun niceScale(values: List<Double>, least: Double = 0.0): Scale {
    val lo = values.min(); val hi = values.max()
    val span = (hi - lo).takeIf { it > 0 } ?: kotlin.math.abs(hi).takeIf { it > 0 } ?: 1.0
    var e = floor(log10(span)).toInt() - 1
    while (true) {
        for (m in listOf(1.0, 2.0, 2.5, 5.0)) {
            val step = m * 10.0.pow(e); val from = floor(lo / step) * step
            if (step >= least && from + 4 * step >= hi) return Scale(from, step, maxOf(0, if (m == 2.5) 1 - e else -e))
        }
        e++
    }
}

private val DAY = DateTimeFormatter.ofPattern("MMM d", Locale.US)
internal fun shortDay(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DAY)

/**
 * One line over time: hold, touch or drag to read it, and the value and its moment show in a bubble right there.  [points] = (milliseconds, value), oldest first; [text] writes a value; [suffix] follows the
 * scale's numbers ("°", "%"); [limits] are dashed when they are near the line; [least] is the smallest step of the scale; [read] names a
 * moment in the line under the graph.  [axes] says what the two sides are.  With [onPick] the screen keeps the [picked] moment (two graphs of one drive share it).
 * [others] are thin lines to compare with (the other three tires, say).
 */
@Composable
fun TrendChart(points: List<Pair<Long, Double>>, description: String, rest: String, text: (Double) -> String, modifier: Modifier = Modifier, suffix: String = "", least: Double = 0.0,
               zero: Boolean = false, limits: List<Double> = emptyList(), marks: List<Mark> = emptyList(), ends: Pair<String, String>? = null,
               mid: String? = null, axes: String? = null, picked: Long? = null, onPick: ((Long) -> Unit)? = null, others: List<List<Pair<Long, Double>>> = emptyList(), read: (Long) -> String) {
    if (points.size < 2) return
    val c = alphaColors()
    var own by remember(points.size, description) { mutableStateOf<Int?>(null) }
    val shown = if (onPick == null) own else picked?.let { p -> points.indices.minBy { kotlin.math.abs(points[it].first - p) } }
    fun pick(i: Int) { own = i; onPick?.invoke(points[i].first) }
    val values = points.map { it.second }
    val margin = (values.max() - values.min()).takeIf { it > 0 } ?: (kotlin.math.abs(values.max()) * 0.1).coerceAtLeast(1.0)
    val near = limits.filter { it > values.min() - margin && it < values.max() + margin }
    val scale = niceScale(values + near + others.flatMap { l -> l.map { it.second } } + if (zero) listOf(0.0) else emptyList(), least)
    val t0 = points.first().first; val t1 = maxOf(points.last().first, t0 + 1)
    fun at(x: Float, left: Float, right: Float): Int {
        val t = t0 + ((x - left) / (right - left)).coerceIn(0f, 1f) * (t1 - t0).toDouble()
        return points.indices.minBy { kotlin.math.abs(points[it].first - t) }
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (axes != null) AText(axes, c.ink3, 11.sp)
        Canvas(Modifier.fillMaxWidth().height(200.dp).semantics { contentDescription = "$description. ${text(values.first())} at first, ${text(values.last())} last." }
            .pointerInput(points) { detectTapGestures(onLongPress = { }, onPress = { pick(at(it.x, 44.dp.toPx(), size.width - 8.dp.toPx())) }) }
            .pointerInput(points) { detectHorizontalDragGestures(onDragStart = { pick(at(it.x, 44.dp.toPx(), size.width - 8.dp.toPx())) }) { ch, _ -> pick(at(ch.position.x, 44.dp.toPx(), size.width - 8.dp.toPx())) } }) {
            val l = 44.dp.toPx(); val r = size.width - 8.dp.toPx(); val t = (if (marks.isEmpty()) 10 else 26).dp.toPx(); val b = size.height - 22.dp.toPx()
            fun x(ms: Long) = l + ((ms - t0).toDouble() / (t1 - t0)).toFloat() * (r - l)
            fun y(v: Double) = b - ((v - scale.from) / (4 * scale.step)).toFloat() * (b - t)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = c.ink3.toArgb(); textSize = 10.sp.toPx() }
            fun words(s: String, px: Float, py: Float, align: android.graphics.Paint.Align) = drawIntoCanvas { paint.textAlign = align; it.nativeCanvas.drawText(s, px, py, paint) }
            for (g in 0..4) {
                val v = scale.from + g * scale.step
                drawLine(c.ink3.copy(alpha = 0.18f), Offset(l, y(v)), Offset(r, y(v)), strokeWidth = 1f)
                words(String.format(Locale.US, "%,.${scale.decimals}f", v) + suffix, l - 6.dp.toPx(), y(v) + 4.dp.toPx(), android.graphics.Paint.Align.RIGHT)
            }
            words(ends?.first ?: shortDay(t0), l, size.height - 4.dp.toPx(), android.graphics.Paint.Align.LEFT)
            words(ends?.second ?: shortDay(t1), r, size.height - 4.dp.toPx(), android.graphics.Paint.Align.RIGHT)
            if (ends == null || mid != null) words(mid ?: shortDay((t0 + t1) / 2), (l + r) / 2, size.height - 4.dp.toPx(), android.graphics.Paint.Align.CENTER)
            val xs = FloatArray(points.size) { x(points[it].first) }; val ys = FloatArray(points.size) { y(points[it].second) }
            val line = Path().apply { moveTo(xs[0], ys[0]); AlphaCurves.monotone(xs, ys).forEach { cubicTo(it.c1x, it.c1y, it.c2x, it.c2y, it.x, it.y) } }
            drawPath(Path().apply { addPath(line); lineTo(xs.last(), b); lineTo(xs[0], b); close() }, Brush.verticalGradient(listOf(c.acc.copy(alpha = c.fade0), c.acc.copy(alpha = c.fade1)), startY = t, endY = b))
            for (o in others) if (o.size > 1) drawPath(Path().apply { o.forEachIndexed { i, (ms, v) -> val px = x(ms.coerceIn(t0, t1)); if (i == 0) moveTo(px, y(v)) else lineTo(px, y(v)) } }, c.ink3.copy(alpha = 0.55f), style = Stroke(1.2.dp.toPx()))
            drawPath(line, c.acc, style = Stroke(1.8.dp.toPx()))
            val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
            for (v in near) drawLine(c.warn, Offset(l, y(v)), Offset(r, y(v)), strokeWidth = 1.2.dp.toPx(), pathEffect = dash)
            for (m in marks) if (m.at in t0..t1) {
                val o = Offset(x(m.at), 10.dp.toPx())
                drawLine(c.ink3.copy(alpha = 0.5f), Offset(o.x, o.y + 6.dp.toPx()), Offset(o.x, b), strokeWidth = 1f)
                if (m.hollow) drawCircle(m.color, 5.dp.toPx(), o, style = Stroke(2.5.dp.toPx())) else drawCircle(m.color, 6.dp.toPx(), o)
            }
            shown?.takeIf { it in points.indices }?.let { i ->
                drawLine(c.ink3, Offset(xs[i], t), Offset(xs[i], b), strokeWidth = 1.dp.toPx())
                drawCircle(c.l1, 6.dp.toPx(), Offset(xs[i], ys[i])); drawCircle(c.acc, 4.dp.toPx(), Offset(xs[i], ys[i]))
                // the bubble: beside the finger's line, on the side with room, away from the dot
                val value = text(points[i].second); val moment = read(points[i].first)
                val bold = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = c.ink.toArgb(); textSize = 15.sp.toPx(); isFakeBoldText = true }
                val small = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = c.ink2.toArgb(); textSize = 11.sp.toPx() }
                val wide = maxOf(bold.measureText(value), small.measureText(moment)) + 20.dp.toPx(); val high = 44.dp.toPx(); val gap = 12.dp.toPx()
                val left = if (xs[i] + gap + wide <= size.width) xs[i] + gap else (xs[i] - gap - wide).coerceAtLeast(0f)
                val top = if (ys[i] - t > (b - t) / 2) t else b - high - 4.dp.toPx()
                val round = androidx.compose.ui.geometry.CornerRadius(8.dp.toPx())
                drawRoundRect(c.l1, Offset(left, top), androidx.compose.ui.geometry.Size(wide, high), round)
                drawRoundRect(c.acc, Offset(left, top), androidx.compose.ui.geometry.Size(wide, high), round, style = Stroke(1.dp.toPx()))
                drawIntoCanvas { cv -> cv.nativeCanvas.drawText(value, left + 10.dp.toPx(), top + 19.dp.toPx(), bold); cv.nativeCanvas.drawText(moment, left + 10.dp.toPx(), top + 35.dp.toPx(), small) }
            }
        }
        val p = shown?.let { points.getOrNull(it) }
        AText(if (p == null) rest else "${read(p.first)} · ${text(p.second)}", c.ink2, 12.sp)
    }
}

/** What the marks and the dashed line on a graph are. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChartLegend(marks: List<Mark>, limit: String? = null) {
    val c = alphaColors()
    if (marks.isEmpty() && limit == null) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (m in marks) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(9.dp).clip(CircleShape).then(if (m.hollow) Modifier.border(2.dp, m.color, CircleShape) else Modifier.background(m.color)))
            AText(m.name, c.ink2, 12.sp)
        }
        if (limit != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Canvas(Modifier.width(16.dp).height(2.dp)) { drawLine(c.warn, Offset(0f, 1f), Offset(size.width, 1f), strokeWidth = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))) }
            AText(limit, c.ink2, 12.sp)
        }
    }
}

/** One thing on a lane of [LanesChart]. */
data class LaneDot(val at: Long, val title: String, val mileage: Int?)
data class Lane(val name: String, val color: Color, val dots: List<LaneDot>)

/** Codes found, codes cleared and services on one time line, like Sauron's Timeline.  Touch a dot to pick it. */
@Composable
fun LanesChart(lanes: List<Lane>, start: Long, end: Long, picked: LaneDot?, onPick: (LaneDot) -> Unit) {
    val c = alphaColors()
    val span = maxOf(1L, end - start)
    val description = lanes.joinToString(", ") { "${it.name}: ${it.dots.size}" } + ". Touch a dot to see what it is. The list below has the same as text."
    Canvas(Modifier.fillMaxWidth().height((10 + lanes.size * 40 + 28).dp).semantics { contentDescription = description }
        .pointerInput(lanes, start, end) {
            detectTapGestures { o ->
                val l = 96.dp.toPx(); val r = size.width - 14.dp.toPx()
                lanes.flatMapIndexed { i, lane -> lane.dots.map { d -> Triple(d, l + (d.at - start).toFloat() / span * (r - l), (30 + i * 40).dp.toPx()) } }
                    .minByOrNull { (_, x, y) -> (x - o.x) * (x - o.x) + (y - o.y) * (y - o.y) }
                    ?.takeIf { (_, x, y) -> kotlin.math.hypot(x - o.x, y - o.y) < 24.dp.toPx() }?.let { onPick(it.first) }
            }
        }) {
        val l = 96.dp.toPx(); val r = size.width - 14.dp.toPx(); val top = 10.dp.toPx(); val bottom = size.height - 24.dp.toPx()
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 12.sp.toPx() }
        fun words(s: String, x: Float, y: Float, color: Color, align: android.graphics.Paint.Align) = drawIntoCanvas { paint.color = color.toArgb(); paint.textAlign = align; it.nativeCanvas.drawText(s, x, y, paint) }
        fun x(ms: Long) = l + (ms - start).toFloat() / span * (r - l)
        val months = maxOf(1, kotlin.math.ceil(span / (30.4 * 86_400_000) / maxOf(1f, (r - l) / 56.dp.toPx())).toInt())
        var d = Instant.ofEpochMilli(start).atZone(ZoneId.systemDefault()).toLocalDate().withDayOfMonth(1).plusMonths(1)
        while (d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() < end) {
            val px = x(d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())
            drawLine(c.ink3.copy(alpha = 0.18f), Offset(px, top), Offset(px, bottom), strokeWidth = 1f)
            words(if (d.monthValue == 1) d.year.toString() else d.format(DateTimeFormatter.ofPattern("MMM", Locale.US)), px, size.height - 6.dp.toPx(), c.ink3, android.graphics.Paint.Align.CENTER)
            d = d.plusMonths(months.toLong())
        }
        lanes.forEachIndexed { i, lane ->
            val cy = (30 + i * 40).dp.toPx()
            drawLine(c.ink3.copy(alpha = 0.18f), Offset(l, cy), Offset(r, cy), strokeWidth = 1f)
            words(lane.name, l - 10.dp.toPx(), cy + 4.dp.toPx(), c.ink2, android.graphics.Paint.Align.RIGHT)
            for (dot in lane.dots) {
                val o = Offset(x(dot.at), cy)
                drawCircle(c.l1, 8.dp.toPx(), o); drawCircle(lane.color, 6.dp.toPx(), o)
                if (dot === picked) drawCircle(c.acc, 8.dp.toPx(), o, style = Stroke(2.5.dp.toPx()))
            }
        }
    }
}
