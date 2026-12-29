// EngineMap.kt — the engine from above on Pulse > Live (D206), drawn for this vehicle's own layout: its rows of cylinders, their numbers, and only
// the sensors the car has.  Red is outside normal for what the engine is doing (LiveRange).
package com.ratchetwrench.app.ui.screens.pulse

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.ratchetwrench.app.domain.obd.EngineShape
import com.ratchetwrench.app.domain.obd.LiveRange
import com.ratchetwrench.app.domain.obd.Pid
import com.ratchetwrench.app.domain.obd.Pids

internal object EngineParts {
    /** Short and long fuel trim of a bank together.  Not something the car says by itself, so it isn't in the list of readings. */
    private val TRIM = (1..2).associate { b -> "trim$b" to Pid(Pids.MAKER, "trim$b", "Total fuel trim, bank $b", "%", 0, 1, "", "fuel") { null } }
    fun pid(key: String, twoBanks: Boolean = true): Pid? = TRIM[key]?.let { if (twoBanks) it else it.copy(label = "Total fuel trim") } ?: Pids.byKey[key]

    /** The readings with the total trims added. */
    fun withTrims(v: Map<String, Double>): Map<String, Double> = v + (1..2).mapNotNull { b -> LiveRange.trim(v, b)?.let { "trim$b" to it } }

    /** The sensor before the catalyst: most newer cars have a wide one (lambda), others a voltage. */
    fun front(bank: Int, has: (String) -> Boolean) = listOf("o2b${bank}s1_lam", "o2b${bank}s1_v", "o2b${bank}s1_wv").firstOrNull(has)
    fun rear(bank: Int, has: (String) -> Boolean) = listOf("o2b${bank}s2_v", "o2b${bank}s2_lam", "o2b${bank}s2_wv").firstOrNull(has)
}

/**
 * [values] = the readings with [EngineParts.withTrims]; [has] = the car gives this reading.  [outside] = the readings outside normal.
 * [bad] = cylinders that misfire.  [leak] = the banks where a leak test found air getting in.  [running] = the engine turns, so things flow.
 */
@Composable
internal fun EngineDrawing(shape: EngineShape, values: Map<String, Double>, has: (String) -> Boolean, unit: String, outside: Set<String>, running: Boolean, misfires: Map<Int, Int>, bad: Set<Int>, leak: List<Int>, warn: Color,
                           onPart: (Pid) -> Unit, onCylinder: ((Int) -> Unit)?, modifier: Modifier = Modifier) {
    val c = drawColors(warn)
    val plan = remember(shape, has(EngineParts.front(2, has) ?: ""), has(EngineParts.rear(2, has) ?: ""), has(EngineParts.rear(1, has) ?: ""), has("atf_pan"), has("oil"), has("maf"), has("map")) { EnginePlan(shape, has) }
    val dirty = (1..2).filter { "trim$it" in outside || "ltft$it" in outside }
    val still = remember(plan, dirty, bad, leak, c.dark) { plan.engine(c, dirty, bad, leak) }
    val words = plan.boxes.map { b -> EngineParts.pid(b.key)!!.let { p -> values[b.key]?.let { Pids.text(p, it, unit) } ?: "–" } }
    val scene = remember(still, words, outside) { Scene().apply {
        plan.boxes.forEachIndexed { i, b ->
            val out = b.key in outside
            rect(b.x - b.w / 2, b.y, b.w, 46f, 12f, fill = if (out) c.badSoft else c.card, stroke = if (out) c.bad else c.line, width = if (out) 2f else 1.5f)
            words(b.label, b.x, b.y + 18, 13f, c.muted); words(words[i], b.x, b.y + 38, if (words[i].length > 8) 15f else 17f, if (out) c.bad else c.ink, true)
        }
    } }
    val spots = plan.boxes.mapIndexed { i, b -> val p = EngineParts.pid(b.key, shape.banks.size > 1)!!; Spot(b.x - b.w / 2, b.y, b.w, 46f, "${p.label}: ${words[i]}${if (b.key in outside) ", outside normal" else ""}") { onPart(p) } } +
        if (onCylinder == null) emptyList() else plan.cylinders.map { (n, x, y) -> val r = minOf(21f, plan.gap / 2); Spot(x - r, y - r, 2 * r, 2 * r, "Cylinder $n" + (misfires[n]?.let { ", $it misfires" } ?: "") + if (n in bad) ", misfiring" else "", r) { onCylinder(n) } }
    val air = remember(plan, c.dark) { plan.flows(c) }
    val moving: (androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit)? = if (!running) null else {
        val phase by rememberInfiniteTransition(label = "flow").animateFloat(0f, 1f, infiniteRepeatable(tween(1_000, easing = LinearEasing)), label = "flow")
        ({ flow(air, phase) })
    }
    Drawing(still, scene, 330f, plan.high, spots, modifier.semantics { contentDescription = "The engine from above, ${shape.name}" }, moving)
}

internal class EnginePlan(private val shape: EngineShape, private val has: (String) -> Boolean) {
    class Part(val key: String, val x: Float, val y: Float, val label: String, val w: Float = 86f)
    val row = shape.banks.size == 1
    private val per = shape.banks.maxOf { it.size }
    /** From one cylinder to the next. */
    val gap: Float = if (row) if (per > 1) minOf(50f, 158f / (per - 1)) else 50f else when { per <= 3 -> 50f; per == 4 -> 42f; per == 5 -> 36f; else -> 32f }
    private val radius = minOf(15f, gap / 2 - 2.5f)
    private val top = 100f
    private val xs = (0 until per).map { 167f + (it - (per - 1) / 2f) * gap }
    private val ys = (0 until per).map { top + it * gap }
    private val last = ys.last()
    private val cy = last + 50
    val high = if (row) 386f else cy + 114
    /** Which bank is drawn on the right and on the left. */
    private val right = if (shape.oneRight) 1 else 2
    private val left = 3 - right
    /** Number, x and y.  A row stands sideways in most cars, with cylinder 1 at the belts, on the right. */
    val cylinders: List<Triple<Int, Float, Float>> = if (row) shape.banks[0].reversed().mapIndexed { i, n -> Triple(n, xs[i], 172f) }
        else shape.banks[right - 1].mapIndexed { i, n -> Triple(n, 237f, ys[i]) } + shape.banks[left - 1].mapIndexed { i, n -> Triple(n, 93f, ys[i]) }

    private val fluid = if (has("atf_pan")) "atf_pan" to "Trans fluid" else "oil" to "Engine oil"
    val boxes: List<Part> = buildList {
        val air = if (has("maf")) "maf" to "Air flow" else "map" to "Air pressure"
        if (row) {
            add(Part(air.first, 60f, 6f, air.second)); add(Part("load", 284f, 6f, "Load")); add(Part("trim1", 48f, 84f, "Fuel trim")); add(Part("coolant", 284f, 216f, "Coolant")); add(Part(fluid.first, 48f, 216f, fluid.second))
            EngineParts.front(1, has)?.let { add(Part(it, 252f, 276f, "Front O2")) }; EngineParts.rear(1, has)?.let { add(Part(it, 252f, 332f, "Rear O2")) }
        } else {
            add(Part(air.first, 165f, 2f, air.second)); add(Part("trim$left", 50f, 16f, "Trim, bank $left", 94f)); add(Part("trim$right", 280f, 16f, "Trim, bank $right", 94f))
            for ((b, x) in listOf(left to 46f, right to 284f)) { EngineParts.front(b, has)?.let { add(Part(it, x, cy - 24, "Front O2")) }; EngineParts.rear(b, has)?.let { add(Part(it, x, cy + 58, "Rear O2")) } }
            add(Part("coolant", 165f, last + 30, "Coolant")); add(Part(fluid.first, 165f, last + 84, fluid.second))
        }
    }.filter { it.key == "coolant" || has(it.key) }

    /** A second catalyst is only drawn when the car has a sensor for it: many V engines join both sides into one. */
    private fun catalyst(bank: Int) = bank == 1 || EngineParts.rear(2, has) != null || EngineParts.rear(1, has) == null

    fun engine(c: DrawColors, dirty: List<Int>, bad: Set<Int>, leak: List<Int>) = Scene().apply {
        fun metal(x: Float, w: Float) = Brush.linearGradient(0f to c.metal[2], 0.22f to c.metal[1], 0.5f to c.metal[0], 0.78f to c.metal[1], 1f to c.metal[2], start = Offset(x, 0f), end = Offset(x + w, 0f))
        fun cat(x: Float, y: Float) { rect(x - 17, y, 34f, 48f, 13f, brush = metal(x - 17, 34f), stroke = c.pipe, width = 3f); path("M${x - 9} ${y + 14}h18m-18 10h18m-18 10h18", stroke = c.pipe, width = 2f) }
        fun cover(x: Float, y: Float, w: Float, h: Float, r: Float, b: Boolean) = rect(x, y, w, h, r, fill = if (b) c.badSoft else c.soft, stroke = if (b) c.bad else c.line, width = 2f)
        fun leaking(x: Float, y: Float) { circle(x, y, 9f, fill = c.bad.copy(alpha = 0.25f)); circle(x, y, 14f, stroke = c.bad, width = 3f) }
        if (row) {
            val x0 = xs.first(); val x1 = xs.last(); val b = 1 in dirty
            path(xs.joinToString("") { x -> "M$x 200V228Q$x 240 ${x + (167 - x) * 0.35f} 246L167 262" } + "M167 256V382", stroke = c.pipe, width = 10f)
            cat(167f, 284f)
            rect(x0 - 34, 136f, x1 - x0 + 68, 72f, 14f, brush = metal(x0 - 34, x1 - x0 + 68), stroke = c.metal[2]); rect(x1 + 36, 146f, 12f, 52f, 4f, fill = c.metal[2])
            path("M4 146H54V198H4Q-2 172 4 146Z", brush = metal(0f, 54f), stroke = c.metal[2]); path("M16 150v44m12-44v44m12-44v44", stroke = c.metal[2])
            cover(x0 - 24, 148f, x1 - x0 + 48, 48f, 12f, b)
            path("M167 0V76", stroke = c.metal[1], width = 30f); rect(x0 - 26, 62f, x1 - x0 + 52, 38f, 19f, brush = metal(x0 - 26, x1 - x0 + 52), stroke = c.metal[2])
            path(xs.joinToString("") { "M$it 100V148" }, stroke = if (b) c.bad else c.air, width = 9f, alpha = 0.85f)
            if (leak.isNotEmpty()) leaking(x1, 122f)
        } else {
            fun side(s: Int, bank: Int) {
                val x = 165f + s * 72; val o = 165f + s * 126; val b = bank in dirty
                path(ys.joinToString("") { y -> "M${x + s * 24} ${y}H${o - s * 14}Q$o $y $o ${y + 14}" } + "M$o ${top + 12}V${cy + 58}Q$o ${cy + 78} ${165 + s * 62} ${cy + 84}V$high", stroke = c.pipe, width = 10f)
                if (catalyst(bank)) cat(o, cy)
                rect(x - 31, top - 32, 62f, last - top + 64, 15f, brush = metal(x - 31, 62f), stroke = c.metal[2]); cover(x - 23, top - 24, 46f, last - top + 48, 13f, b)
                path(ys.joinToString("") { y -> "M165 ${y}H${x - s * 24}" }, stroke = if (b) c.bad else c.air, width = 9f, alpha = 0.85f)
            }
            path("M128 ${last + 26}H202L194 ${high - 30}Q165 ${high - 18} 136 ${high - 30}Z", brush = metal(128f, 74f), stroke = c.metal[2])
            side(-1, left); side(1, right)
            path("M118 58H212", stroke = c.metal[2], width = 9f); path("M165 0V60", stroke = c.metal[1], width = 30f)
            rect(143f, 52f, 44f, last - 24, 20f, brush = metal(143f, 44f), stroke = c.metal[2])
            for (b in leak) leaking(if (b == right) 202f else 128f, ys[per / 2] + if (per > 1) -gap / 2 else 0f)
        }
        for ((n, x, y) in cylinders) {
            val b = n in bad
            if (b) circle(x, y, radius + 6, fill = c.bad.copy(alpha = 0.3f))
            circle(x, y, if (b) radius + 2 else radius, fill = if (b) c.bad else c.card, stroke = if (b) c.badSoft else c.good, width = 2.5f)
            words("$n", x, y + 5, if (radius < 14) 12f else 14f, if (b) (if (c.dark) Color(0xFF2A0C0C) else Color.White) else c.ink, true)
        }
    }

    fun flows(c: DrawColors): List<Pair<Path, Color>> = (if (row) listOf("M167 52V80M167 80H${xs.first()}M167 80H${xs.last()}" to c.air, "M167 262V382" to c.muted)
        else listOf("M165 50V${last + 8}" to c.air, "M39 ${top + 20}V${cy + 56}M291 ${top + 20}V${cy + 56}" to c.muted)).map { (d, k) -> PathParser().parsePathString(d).toPath() to k }
}
