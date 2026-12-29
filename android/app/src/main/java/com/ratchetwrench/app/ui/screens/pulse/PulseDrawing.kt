// PulseDrawing.kt — the engine and the car drawn on Pulse > Live (D206).  Shapes are written like an SVG, in the drawing's own units, and scaled
// to the screen.  Plain Compose drawing: what the numbers mean is decided in EngineMap.kt and PulseTires.kt.
package com.ratchetwrench.app.ui.screens.pulse

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp

/** The colours of the drawings, for the light and the dark screen. */
internal class DrawColors(val dark: Boolean, val card: Color, val soft: Color, val line: Color, val ink: Color, val muted: Color, val bad: Color, val warn: Color) {
    val badSoft = if (dark) Color(0xFF3B1618) else Color(0xFFFDEAEA)
    val good = if (dark) Color(0xFF2FAE65) else Color(0xFF22A35A)
    val air = if (dark) Color(0xFF5FB2E2) else Color(0xFF2F7FB0)
    val pipe = if (dark) Color(0xFF6F6353) else Color(0xFFC9B8A4)
    val metal = if (dark) listOf(Color(0xFF4B5870), Color(0xFF334058), Color(0xFF222C40)) else listOf(Color(0xFFF2F4F7), Color(0xFFC3CAD4), Color(0xFF98A2B1))
}

@Composable
internal fun drawColors(warn: Color): DrawColors = MaterialTheme.colorScheme.let { DrawColors(it.surface.luminance() < 0.5f, it.surface, it.surfaceVariant, it.outline, it.onSurface, it.onSurfaceVariant, it.error, warn) }

/** A drawing kept ready: the shapes are read once and only drawn again. */
internal class Scene {
    private class Item(val path: Path, val fill: Brush?, val stroke: Color?, val width: Float, val alpha: Float, val mirror: Float?, val shrink: Pair<Float, Float>?)
    class Words(val text: String, val x: Float, val y: Float, val size: Float, val color: Color, val bold: Boolean)
    private val items = ArrayList<Item>()
    val words = ArrayList<Words>()
    /** Everything added inside is drawn [by] smaller, around the middle [x]. */
    fun shrunk(by: Float, x: Float, add: Scene.() -> Unit) { val old = shrink; shrink = by to x; add(); shrink = old }
    private var shrink: Pair<Float, Float>? = null

    fun path(d: String, fill: Color? = null, stroke: Color? = null, width: Float = 1.5f, alpha: Float = 1f, brush: Brush? = null, mirror: Float? = null) {
        items += Item(PathParser().parsePathString(d).toPath(), brush ?: fill?.let { SolidColor(it) }, stroke, width, alpha, mirror, shrink)
    }
    /** The same shape on both sides of a drawing [wide] units wide. */
    fun both(d: String, wide: Float, fill: Color? = null, stroke: Color? = null, width: Float = 1.5f, alpha: Float = 1f, brush: Brush? = null) { path(d, fill, stroke, width, alpha, brush); path(d, fill, stroke, width, alpha, brush, wide) }
    fun rect(x: Float, y: Float, w: Float, h: Float, r: Float, fill: Color? = null, stroke: Color? = null, width: Float = 1.5f, brush: Brush? = null) {
        val p = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(x, y, x + w, y + h, CornerRadius(r))) }
        items += Item(p, brush ?: fill?.let { SolidColor(it) }, stroke, width, 1f, null, shrink)
    }
    fun circle(x: Float, y: Float, r: Float, fill: Color? = null, stroke: Color? = null, width: Float = 1.5f, brush: Brush? = null) = oval(x, y, r, r, fill, stroke, width, brush)
    fun oval(x: Float, y: Float, rx: Float, ry: Float, fill: Color? = null, stroke: Color? = null, width: Float = 1.5f, brush: Brush? = null) {
        val p = Path().apply { addOval(androidx.compose.ui.geometry.Rect(x - rx, y - ry, x + rx, y + ry)) }
        items += Item(p, brush ?: fill?.let { SolidColor(it) }, stroke, width, 1f, null, shrink)
    }
    /** [y] is the line the words stand on, [x] their middle. */
    fun words(text: String, x: Float, y: Float, size: Float, color: Color, bold: Boolean = false) { words += Words(text, x, y, size, color, bold) }

    fun DrawScope.draw() {
        for (i in items) withTransform({
            i.shrink?.let { (by, x) -> scale(by, by, Offset(x, 0f)) }
            i.mirror?.let { scale(-1f, 1f, Offset(it / 2, 0f)) }
        }) {
            i.fill?.let { drawPath(i.path, it, i.alpha) }
            i.stroke?.let { drawPath(i.path, it, i.alpha, Stroke(i.width, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
        }
    }
}

/** Something in a drawing that opens when it is touched; its [says] is read out and stands in for the drawing. */
internal class Spot(val x: Float, val y: Float, val w: Float, val h: Float, val says: String, val round: Float = 12f, val onClick: () -> Unit)

/** [scene] at the full width of its place, [wide] by [high] units, with its [spots]; [moving] is drawn over it again and again, for what flows, and [over] covers that. */
@Composable
internal fun Drawing(scene: Scene, over: Scene?, wide: Float, high: Float, spots: List<Spot>, modifier: Modifier = Modifier, moving: (DrawScope.() -> Unit)? = null) {
    val measure = rememberTextMeasurer(cacheSize = 64)
    val style: TextStyle = LocalTextStyle.current
    BoxWithConstraints(modifier.fillMaxWidth().aspectRatio(wide / high)) {
        val unit = maxWidth / wide
        Canvas(Modifier.fillMaxSize()) {
            val s = size.width / wide
            scale(s, s, Offset.Zero) { with(scene) { draw() } }
        }
        if (moving != null) Canvas(Modifier.fillMaxSize()) { val s = size.width / wide; scale(s, s, Offset.Zero) { moving() } }
        Canvas(Modifier.fillMaxSize()) {
            val s = size.width / wide
            if (over != null) scale(s, s, Offset.Zero) { with(over) { draw() } }
            for (w in scene.words + over?.words.orEmpty()) {
                val l = measure.measure(w.text, style.copy(color = w.color, fontSize = (w.size * s).toSp(), lineHeight = (w.size * s * 1.2f).toSp(), fontWeight = if (w.bold) FontWeight.Bold else FontWeight.Medium), maxLines = 1, softWrap = false)
                drawText(l, topLeft = Offset(w.x * s - l.size.width / 2f, w.y * s - l.firstBaseline))
            }
        }
        for (p in spots) Box(Modifier.offset(unit * p.x, unit * p.y).size(unit * p.w, unit * p.h).clip(RoundedCornerShape(unit * p.round)).clickable(role = Role.Button, onClick = p.onClick).semantics { contentDescription = p.says })
    }
}

/** Dots that move along [paths]: air going in, exhaust going out. */
internal fun DrawScope.flow(paths: List<Pair<Path, Color>>, phase: Float) {
    for ((p, c) in paths) drawPath(p, c, style = Stroke(4f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 9f), -12f * phase)))
}

// ---------------------------------------------------------------------------------------------------------------- the car from above

/** The car's shape as its right half, front to back: a start, then curves of three points each. */
private class Body(val paint: List<Color>, val out: List<Pair<Float, Float>>, val windshield: List<Pair<Float, Float>>, val roof: List<Pair<Float, Float>>, val rear: List<Pair<Float, Float>>, val truck: Boolean)

private fun half(vararg n: Int) = n.toList().chunked(2).map { it[0].toFloat() to it[1].toFloat() }
private val COUPE = Body(listOf(Color(0xFFDFE3E9), Color(0xFF9AA3B1), Color(0xFF7B8494)),
    half(190, 18, 220, 18, 243, 27, 251, 50, 258, 72, 260, 98, 259, 126, 258, 152, 253, 168, 254, 196, 255, 226, 263, 246, 263, 286, 263, 322, 258, 346, 247, 362, 234, 374, 212, 377, 190, 377),
    half(190, 128, 214, 128, 236, 136, 245, 148, 242, 164, 236, 178, 230, 190, 216, 185, 202, 183, 190, 183), half(190, 183, 202, 183, 216, 185, 230, 190, 234, 212, 234, 238, 229, 260, 216, 263, 202, 264, 190, 264),
    half(190, 264, 202, 264, 216, 263, 229, 260, 236, 276, 241, 296, 243, 312, 226, 321, 206, 323, 190, 323), false)
private val SEDAN = Body(listOf(Color(0xFFFFFFFF), Color(0xFFCCD3DC), Color(0xFFA3ACB9)),
    half(190, 18, 218, 18, 240, 26, 249, 48, 256, 70, 257, 98, 257, 126, 257, 160, 255, 180, 255, 200, 255, 240, 258, 262, 258, 290, 258, 324, 254, 348, 244, 362, 232, 374, 212, 377, 190, 377),
    half(190, 116, 212, 116, 234, 124, 244, 136, 241, 152, 236, 166, 230, 178, 216, 173, 202, 171, 190, 171), half(190, 171, 202, 171, 216, 173, 230, 178, 234, 212, 234, 250, 229, 280, 216, 283, 202, 284, 190, 284),
    half(190, 284, 202, 284, 216, 283, 229, 280, 235, 294, 239, 308, 241, 322, 226, 331, 206, 333, 190, 333), false)
private val PICKUP = Body(listOf(Color(0xFF7FA3CC), Color(0xFF3D648F), Color(0xFF294A70)),
    half(190, 16, 226, 16, 248, 20, 253, 36, 260, 52, 261, 90, 261, 120, 261, 160, 260, 200, 260, 240, 260, 280, 262, 320, 261, 352, 261, 372, 254, 378, 240, 379, 222, 380, 206, 380, 190, 380),
    half(190, 100, 214, 100, 238, 104, 247, 112, 245, 124, 241, 134, 236, 144, 220, 140, 204, 139, 190, 139), half(190, 139, 204, 139, 220, 140, 236, 144, 239, 168, 239, 200, 236, 224, 220, 226, 204, 226, 190, 226),
    half(190, 229, 204, 229, 220, 229, 234, 227, 236, 231, 237, 235, 238, 240, 222, 242, 206, 242, 190, 242), true)

private fun whole(h: List<Pair<Float, Float>>): String {
    fun p(a: Pair<Float, Float>) = "${a.first} ${a.second}"
    fun curves(q: List<Pair<Float, Float>>) = q.drop(1).chunked(3).joinToString("") { "C${p(it[0])} ${p(it[1])} ${p(it[2])}" }
    val left = h.map { 380 - it.first to it.second }.reversed()
    return "M${p(h[0])}${curves(h)}L${p(left[0])}${curves(left)}Z"
}

/** How one wheel is shown: [value] and [unit] as written; [state] 0 = fine, 1 = low but not checked yet, 2 = low. */
internal data class WheelFace(val name: String, val value: String, val note: String, val state: Int)

/** The car from above, its front at the top, with the four pressures around it.  [style] = the vehicle's body style. */
@Composable
internal fun CarFromAbove(style: String, wheels: List<WheelFace>, warn: Color, onWheel: ((Int) -> Unit)?, modifier: Modifier = Modifier) {
    val c = drawColors(warn)
    val scene = remember(style, wheels, c.dark, warn) { carScene(style, wheels, c) }
    Drawing(scene, null, 380f, 288f, if (onWheel == null) emptyList() else wheels.mapIndexed { i, w ->
        val y = (if (i < 2) FRONT else REAR) * SMALL
        Spot(if (i % 2 == 1) 254f else 0f, y - 54, 126f, 106f, "${w.name}: ${w.value} ${w.note}") { onWheel(i) }
    }, modifier.semantics { contentDescription = "The car from above, its front at the top" })
}

private const val SMALL = 0.73f
private const val FRONT = 88f
private const val REAR = 298f

private fun carScene(style: String, wheels: List<WheelFace>, c: DrawColors) = Scene().apply {
    val b = when { Regex("pickup|truck", RegexOption.IGNORE_CASE).containsMatchIn(style) -> PICKUP; Regex("coupe|convertible|roadster", RegexOption.IGNORE_CASE).containsMatchIn(style) -> COUPE; else -> SEDAN }
    val dim = Color.Black.copy(alpha = 0.3f); val thin = Color.Black.copy(alpha = 0.18f)
    val paint = Brush.linearGradient(0f to b.paint[2], 0.16f to b.paint[1], 0.5f to b.paint[0], 0.84f to b.paint[1], 1f to b.paint[2], start = Offset(118f, 0f), end = Offset(262f, 0f))
    val glass = Brush.linearGradient(0f to Color(0xFF4B5A70), 0.5f to Color(0xFF1C2330), 1f to Color(0xFF39465A), start = Offset(120f, 110f), end = Offset(250f, 330f))
    val fy = if (b.truck) 78f else FRONT; val ry = if (b.truck) 306f else REAR; val wx = if (b.truck) 112f else 118f
    shrunk(SMALL, 190f) {
        for (i in 0..11) oval(190f, 202f, 104f - i * 2, 198f - i * 2, fill = Color.Black.copy(alpha = if (c.dark) 0.05f else 0.022f))
        wheels.forEachIndexed { i, w ->
            val x = if (i % 2 == 1) 380 - wx else wx; val y = if (i < 2) fy else ry
            if (w.state == 2) for (k in 0..7) oval(x + if (i % 2 == 1) 6 else -6, y, 38f - k * 3, 60f - k * 3, fill = c.bad.copy(alpha = 0.07f))
            rect(x - 13, y - 31, 26f, 62f, 8f, fill = when (w.state) { 2 -> c.bad; 1 -> c.warn; else -> if (c.dark) Color(0xFF3A4150) else Color(0xFF23272F) }, stroke = Color.Black.copy(alpha = 0.5f), width = 1f)
            path(listOf(-22, -13, -4, 5, 14, 23).joinToString("") { d -> "M${x - 11} ${y + d}h22" }, stroke = Color.White.copy(alpha = 0.2f), width = 2.5f)
        }
    }
    wheels.forEachIndexed { i, w ->
        val right = i % 2 == 1; val x = if (right) 380 - wx else wx; val y = (if (i < 2) fy else ry) * SMALL; val lx = if (right) 340f else 40f
        val edge = 190 + ((if (right) x + 14 else x - 14) - 190) * SMALL
        path("M$edge ${y}H${if (right) lx - 29 else lx + 29}", stroke = when (w.state) { 2 -> c.bad; 1 -> c.warn; else -> c.line }, width = 2f)
        val cy = if (i < 2) y else y - 4; val (a, z) = w.name.split(' '); val ink = when (w.state) { 2 -> c.bad; 1 -> c.warn; else -> c.ink }
        words(a, lx, cy - 24, 14f, c.muted); words(z, lx, cy - 8, 14f, c.muted); words(w.value, lx, cy + 21, if (w.value.length > 2) 25f else 30f, ink, true); words(w.note, lx, cy + 40, 14f, if (w.state == 0) c.muted else ink, w.state > 0)
    }
    shrunk(SMALL, 190f) {
        val my: Int = if (b.truck) 122 else if (b === SEDAN) 140 else 152
        both("M250 ${my}l17 -5q9 -1 9 7q0 9 -8 10l-17 1Z", 380f, fill = b.paint[2], stroke = dim, width = 1f)
        path(whole(b.out), brush = paint, stroke = dim)
        when {
            b.truck -> { both("M240 142L250 118Q253 150 253 178H242Q242 158 240 142ZM242 184H253Q253 210 250 236L240 224Q242 206 242 184Z", 380f, brush = glass, stroke = dim, width = 1f); both("M212 30Q222 60 224 96M242 28Q250 60 250 104", 380f, stroke = thin)
                both("M190 254H242Q247 254 247 260V360Q247 367 240 367H190Z", 380f, fill = Color(0xFF20242C)); both((262..358 step 16).joinToString("") { "M190 ${it}H238" }, 380f, stroke = Color(0xFF3B414D), width = 4f) }
            b === SEDAN -> { both("M234 178L246 144Q250 180 250 216H237Q237 196 234 178ZM237 222H250Q249 262 241 296L233 279Q237 250 237 222Z", 380f, brush = glass, stroke = dim, width = 1f); both("M212 40Q226 74 230 112M254 219H237M222 344Q240 342 250 334", 380f, stroke = thin) }
            else -> { both("M234 190L247 156Q250 200 249 232Q247 256 240 278L233 259Q238 226 234 190Z", 380f, brush = glass, stroke = dim, width = 1f); both("M214 40Q228 82 232 124M255 150Q250 200 256 262M222 334Q240 332 252 322", 380f, stroke = thin); both("M196 188V258", 380f, stroke = thin, alpha = 0.4f) }
        }
        path(whole(b.roof), brush = paint, stroke = thin)
        path(whole(b.windshield), brush = glass, stroke = dim, width = 1f); path(whole(b.rear), brush = glass, stroke = dim, width = 1f)
        val ws = b.windshield[0].second; val rf = b.roof[0].second; val top = b.out[0].second
        path("M158 ${ws + 10}L176 ${ws + 6}L166 ${rf - 4}L154 ${rf - 1}Z", fill = Color.White.copy(alpha = 0.16f))
        path("M168 ${top + 1}H212L206 ${top + 8}H174Z", fill = Color(0xFF20242C))
        both(if (b.truck) "M228 20Q246 22 251 38L238 34Q230 30 228 20Z" else "M222 24Q242 30 249 54Q250 62 248 64Q236 50 224 38Z", 380f, fill = Color(0xFFF6FBFF), stroke = dim, width = 1f)
        both(if (b.truck) "M250 352H260V372Q258 376 250 377Z" else "M257 338Q253 358 240 368L228 371Q244 356 249 338Z", 380f, fill = Color(0xFFC4161C), stroke = dim, width = 1f)
    }
}
