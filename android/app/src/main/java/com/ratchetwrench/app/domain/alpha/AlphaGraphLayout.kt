// AlphaGraphLayout.kt — the knowledge graph's picture (issue #16, phase 4) on the phone: the same small built-in force-directed layout as the
// web app (web/js/alpha/graph-layout.js), no library.  Connected nodes pull together and others push apart; it starts from a fixed seed (a ring
// of systems around the vehicle, every other node near its parent), runs a fixed number of steps, resolves overlaps, and stops: the same picture
// every visit.  A node that already has a place (prev) keeps it as the starting point, so opening a component moves little.  Checked by
// properties (repeatable, finite, no overlaps, connected things closer than unrelated things), not by exact positions.
// [spacing] (default 1) spreads everything out (the "Tidy" button uses a bigger number on a cluttered picture).
package com.ratchetwrench.app.domain.alpha

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class LNode(val id: String, val kind: String)
data class LEdge(val from: String, val to: String, val type: String)
data class Pt(val x: Double, val y: Double)
data class LBounds(val minX: Double, val minY: Double, val maxX: Double, val maxY: Double)
data class LayoutResult(val pos: Map<String, Pt>, val bounds: LBounds)

object AlphaGraphLayout {
    val NODE_R = mapOf("vehicle" to 20.0, "system" to 13.0, "component" to 10.0, "record" to 6.0, "part" to 7.0, "brand" to 7.0, "provider" to 7.0, "ref" to 7.0)
    private val REST = mapOf("contains" to 95.0, "record" to 60.0, "installed" to 46.0, "madeby" to 46.0, "doneby" to 72.0, "ref" to 56.0, "worked" to 110.0)
    private val RANK = mapOf("vehicle" to 0, "system" to 1, "component" to 2, "record" to 3, "part" to 4, "brand" to 5, "provider" to 6, "ref" to 7)

    private fun hash(s: String): Int { var h = -2128831035; for (ch in s) { h = h xor ch.code; h *= 16777619 }; return h }
    private fun rand(seed: Int): Double {
        var t = seed + 0x6d2b79f5
        t = (t xor (t ushr 15)) * (t or 1)
        t = t xor (t + (t xor (t ushr 7)) * (t or 61))
        return ((t xor (t ushr 14)).toLong() and 0xFFFFFFFFL) / 4294967296.0
    }

    fun layout(nodes: List<LNode>, edges: List<LEdge>, prev: Map<String, Pt> = emptyMap(), seed: Int = 20260101, steps: Int = 260, spacing: Double = 1.0): LayoutResult {
        val sp = spacing
        val list = nodes.sortedWith(compareBy<LNode>({ RANK.getValue(it.kind) }, { it.id }))
        val idx = list.withIndex().associate { it.value.id to it.index }
        val n = list.size
        val x = DoubleArray(n); val y = DoubleArray(n); val vx = DoubleArray(n); val vy = DoubleArray(n)
        val parentOf = HashMap<String, String>()
        for (e in edges) {
            val a = idx[e.from]; val b = idx[e.to]
            if (a == null || b == null) continue
            val cur = parentOf[e.to]
            if (cur == null || idx.getValue(cur) > a) parentOf[e.to] = e.from
        }
        val systems = list.filter { it.kind == "system" }
        list.forEachIndexed { i, node ->
            val p = prev[node.id]
            if (p != null) { x[i] = p.x; y[i] = p.y; return@forEachIndexed }
            when (node.kind) {
                "vehicle" -> { x[i] = 0.0; y[i] = 0.0 }
                "system" -> { val k = systems.indexOf(node); val a = 2 * PI * k / maxOf(1, systems.size) - PI / 2; x[i] = 170 * sp * cos(a); y[i] = 170 * sp * sin(a) }
                else -> {
                    val par = parentOf[node.id]?.let { idx[it] }
                    val bx = if (par == null) 0.0 else x[par]; val by = if (par == null) 0.0 else y[par]
                    val a = rand(hash(node.id) xor seed) * 2 * PI; val d = (40 + rand(hash(node.id) xor (seed + 1)) * 30) * sp
                    x[i] = bx + d * cos(a); y[i] = by + d * sin(a)
                }
            }
        }
        val e2 = edges.mapNotNull { e -> val a = idx[e.from]; val b = idx[e.to]; if (a == null || b == null) null else Triple(a, b, (REST[e.type] ?: 60.0) * sp) }
        val r = DoubleArray(n) { NODE_R[list[it].kind] ?: 7.0 }
        for (step in 0 until steps) {
            val alpha = 1 - step.toDouble() / steps * 0.97
            for (i in 0 until n) for (j in i + 1 until n) {
                var dx = x[i] - x[j]; var dy = y[i] - y[j]; var d2 = dx * dx + dy * dy
                if (d2 < 0.01) { dx = rand(i * 7919 + j) - 0.5; dy = rand(j * 104729 + i) - 0.5; d2 = dx * dx + dy * dy + 0.01 }
                val d = sqrt(d2); val f = min(6.0 * sp, (2600 * sp * sp * (r[i] + r[j]) / 20) / d2)
                vx[i] += dx / d * f * alpha; vy[i] += dy / d * f * alpha; vx[j] -= dx / d * f * alpha; vy[j] -= dy / d * f * alpha
            }
            for ((a, b, rest) in e2) {
                val dx = x[b] - x[a]; val dy = y[b] - y[a]; val d = sqrt(dx * dx + dy * dy).let { if (it == 0.0) 0.001 else it }; val f = 0.07 * (d - rest)
                vx[a] += dx / d * f * alpha; vy[a] += dy / d * f * alpha; vx[b] -= dx / d * f * alpha; vy[b] -= dy / d * f * alpha
            }
            for (i in 0 until n) {
                vx[i] -= x[i] * 0.004 * alpha; vy[i] -= y[i] * 0.004 * alpha
                vx[i] *= 0.82; vy[i] *= 0.82
                x[i] += vx[i]; y[i] += vy[i]
            }
        }
        for (pass in 0 until 60) {
            var moved = false
            for (i in 0 until n) for (j in i + 1 until n) {
                val dx = x[i] - x[j]; val dy = y[i] - y[j]; val d = sqrt(dx * dx + dy * dy); val minD = r[i] + r[j] + 6 * sp
                if (d < minD) {
                    val ux = if (d > 0.001) dx / d else 1.0; val uy = if (d > 0.001) dy / d else 0.0; val push = (minD - d) / 2 + 0.01
                    x[i] += ux * push; y[i] += uy * push; x[j] -= ux * push; y[j] -= uy * push; moved = true
                }
            }
            if (!moved) break
        }
        var minX = Double.POSITIVE_INFINITY; var minY = Double.POSITIVE_INFINITY; var maxX = Double.NEGATIVE_INFINITY; var maxY = Double.NEGATIVE_INFINITY
        val pos = LinkedHashMap<String, Pt>()
        list.forEachIndexed { i, node ->
            pos[node.id] = Pt(x[i], y[i])
            minX = min(minX, x[i] - r[i]); maxX = maxOf(maxX, x[i] + r[i]); minY = min(minY, y[i] - r[i]); maxY = maxOf(maxY, y[i] + r[i])
        }
        return LayoutResult(pos, if (n == 0) LBounds(-1.0, -1.0, 1.0, 1.0) else LBounds(minX, minY, maxX, maxY))
    }
}
