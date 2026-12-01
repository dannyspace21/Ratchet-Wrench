// AlphaGraphSim.kt — the knowledge graph's layout engine on the phone (issue #16): the SAME persistent, incremental force simulation as the web
// app (web/js/alpha/graph-sim.js), no library.  Opening or closing something does not lay the graph out again: nodes that stay keep their place,
// new nodes are seeded in a fan around their parent facing away from the rest of the picture, and only the neighbourhood of the change is
// warmed, so far-away clusters stay where they were.  An opened node asks for personal space that grows with what it holds, so neighbours
// are pushed aside smoothly; each system is a cluster centre that holds its members in a radius that grows with its size.  tick() is called a
// few times per frame; the simulation cools and SETTLES, then the caller stops calling it (no endless motion, no battery drain).  Dragging a node
// pins it.  Nodes never overlap after a step.  Deterministic (no random numbers except a hash of the node id).
// Checked by properties (AlphaGraphSimTest): no overlap, locality, repeatable open/close, pinned nodes stay, settles within a step limit, speed.
package com.ratchetwrench.app.domain.alpha

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class LNode(val id: String, val kind: String)
data class LEdge(val from: String, val to: String, val type: String)
data class Pt(val x: Double, val y: Double)
data class LBounds(val minX: Double, val minY: Double, val maxX: Double, val maxY: Double)

object AlphaGraphSim {
    val NODE_R = mapOf("vehicle" to 20.0, "system" to 13.0, "component" to 10.0, "record" to 6.0, "part" to 7.0, "brand" to 7.0, "provider" to 7.0, "ref" to 7.0)
    const val ALPHA_MIN = 0.03
}

class SimNode(val id: String, var kind: String, var x: Double, var y: Double, val r: Double) {
    var vx = 0.0; var vy = 0.0; var heat = 1.0; var pad = 0.0; var pinned = false; var anchor = false
    var fx: Double? = null; var fy: Double? = null
}
private class SimEdge(val a: SimNode, val b: SimNode, val type: String, val rest: Double)

class GraphSim {
    var nodes = ArrayList<SimNode>(); private set
    var byId = HashMap<String, SimNode>(); private set
    private var edges = ArrayList<SimEdge>()
    private var adj = HashMap<String, ArrayList<String>>()
    private var cluster = HashMap<String, String?>()
    private var parent = HashMap<String, String>()
    private var members = HashMap<String, Int>()
    var alpha = 0.0; private set
    private var spacing = 1.0
    var ticks = 0; private set

    val settled: Boolean get() = alpha < AlphaGraphSim.ALPHA_MIN
    val size: Int get() = nodes.size
    fun pos(id: String): Pt? = byId[id]?.let { Pt(it.x, it.y) }
    fun clusterOf(id: String): String? = cluster[id]
    fun parentOf(id: String): String? = parent[id]
    val pinnedCount: Int get() = nodes.count { it.pinned }

    companion object {
        private val REST = mapOf("contains" to 95.0, "record" to 58.0, "installed" to 44.0, "madeby" to 46.0, "doneby" to 78.0, "ref" to 54.0, "worked" to 110.0)
        private val RANK = mapOf("vehicle" to 0, "system" to 1, "component" to 2, "record" to 3, "part" to 4, "brand" to 5, "provider" to 6, "ref" to 7)
        private val DOWN = setOf("contains", "record", "installed", "ref")
        private const val DECAY = 0.025
        private fun hash(s: String): Long { var h = 2166136261L.toInt(); for (ch in s) { h = h xor ch.code; h *= 16777619 }; return h.toLong() and 0xFFFFFFFFL }
        private fun rand(seed: Long): Double {
            var t = ((seed + 0x6d2b79f5L) and 0xFFFFFFFFL).toInt()
            t = (t xor (t ushr 15)) * (t or 1)
            t = t xor (t + (t xor (t ushr 7)) * (t or 61))
            return ((t xor (t ushr 14)).toLong() and 0xFFFFFFFFL) / 4294967296.0
        }
    }

    /**
     * Give the simulation the nodes and lines that are on screen now.  [focus]: what was just opened or closed (what to make room around);
     * [spacing]: how roomy to be; [fresh]: forget every position; [reheatAll]: warm everything and let go of pinned nodes (Tidy up).
     */
    fun setGraph(newNodes: List<LNode>, newEdges: List<LEdge>, spacing: Double? = null, focus: String? = null, fresh: Boolean = false, reheatAll: Boolean = false) {
        if (spacing != null) this.spacing = spacing
        if (fresh) { nodes = ArrayList(); byId = HashMap() }
        val wanted = newNodes.associateBy { it.id }
        val keep = ArrayList(nodes.filter { it.id in wanted })
        val removed = nodes.size - keep.size
        val had = keep.map { it.id }.toHashSet()
        val added = newNodes.filter { it.id !in had }.sortedWith(compareBy<LNode> { RANK[it.kind] ?: 9 }.thenBy { it.id })
        nodes = keep; byId = HashMap(keep.associateBy { it.id })
        adj = HashMap(); for (n in newNodes) adj[n.id] = ArrayList(); parent = HashMap()
        for (e in newEdges) {
            if (e.from !in wanted || e.to !in wanted) continue
            adj.getValue(e.from).add(e.to); adj.getValue(e.to).add(e.from)
            if (e.type in DOWN && e.to !in parent) parent[e.to] = e.from
        }
        cluster = HashMap()
        fun clusterFor(id: String, depth: Int): String? {
            if (cluster.containsKey(id)) return cluster[id]
            val n = wanted.getValue(id)
            val c = when {
                n.kind == "system" -> id
                n.kind != "vehicle" && n.kind != "brand" && n.kind != "provider" && depth < 8 && parent.containsKey(id) -> clusterFor(parent.getValue(id), depth + 1)
                else -> null
            }
            cluster[id] = c; return c
        }
        for (n in newNodes) clusterFor(n.id, 0)
        val systems = newNodes.filter { it.kind == "system" }.sortedBy { it.id }
        val veh = byId["veh"]; val cx = veh?.x ?: 0.0; val cy = veh?.y ?: 0.0
        val addedSet = added.map { it.id }.toHashSet()
        fun anchorOf(id: String): String? = parent[id]?.takeIf { it in byId } ?: adj[id].orEmpty().firstOrNull { it in byId }
        for (n in added) {
            var x = 0.0; var y = 0.0; var ok = false
            if (n.kind == "vehicle") { ok = true }
            else if (n.kind == "system") {
                val k = systems.indexOfFirst { it.id == n.id }; val a = 2 * PI * k / max(1, systems.size) - PI / 2
                x = 170 * this.spacing * cos(a); y = 170 * this.spacing * sin(a); ok = true
            } else {
                val anchor = anchorOf(n.id)
                if (anchor != null) {
                    val p = byId.getValue(anchor)
                    val sibs = added.filter { m -> (parent[m.id] == anchor) || (parent[m.id] == null && adj[m.id].orEmpty().firstOrNull { it in byId } == anchor) }
                    val i = sibs.indexOfFirst { it.id == n.id }; val m = sibs.size
                    val base = atan2z(p.y - cy, p.x - cx); val arc = min(2.6, 0.55 * m)
                    val a = if (m == 1) base + (rand(hash(n.id)) - 0.5) * 0.4 else base + (i - (m - 1) / 2.0) * (arc / (m - 1))
                    val rest = REST.getValue("record") * this.spacing; val rad = rest * (0.8 + 0.04 * min(m, 12))
                    x = p.x + rad * cos(a); y = p.y + rad * sin(a); ok = true
                }
            }
            if (!ok) { val a = rand(hash(n.id)) * 2 * PI; x = 60 * cos(a); y = 60 * sin(a) }
            val node = SimNode(n.id, n.kind, x, y, AlphaGraphSim.NODE_R[n.kind] ?: 7.0)
            if (n.kind == "vehicle") { node.anchor = true; node.fx = 0.0; node.fy = 0.0 }
            nodes.add(node); byId[n.id] = node
        }
        for (n in nodes) n.kind = wanted.getValue(n.id).kind
        edges = ArrayList(newEdges.filter { it.from in wanted && it.to in wanted }.map { SimEdge(byId.getValue(it.from), byId.getValue(it.to), it.type, (REST[it.type] ?: 60.0) * this.spacing) })
        members = HashMap(); for ((id, c) in cluster) if (c != null && id != c) members[c] = (members[c] ?: 0) + 1
        val kids = HashMap<String, Int>(); for (e in edges) if (e.type in DOWN) kids[e.a.id] = (kids[e.a.id] ?: 0) + 1
        for (nd in nodes) nd.pad = when (nd.kind) { "system" -> 6 + 5 * sqrt((members[nd.id] ?: 0).toDouble()); "component" -> 3.2 * sqrt((kids[nd.id] ?: 0).toDouble()); else -> 0.0 }
        if (had.isEmpty() && removed == 0) { for (n in nodes) n.heat = 1.0; alpha = 1.0 }
        else if (added.isNotEmpty() || removed > 0 || reheatAll) {
            if (reheatAll) { for (n in nodes) { n.heat = 1.0; n.pinned = false; if (!n.anchor) { n.fx = null; n.fy = null } }; alpha = 1.0 }
            else warmAround(focus ?: if (added.isNotEmpty()) (parent[added[0].id] ?: added[0].id) else null, if (added.isNotEmpty()) 1.0 else 0.55)
            for (n in added) byId.getValue(n.id).heat = 1.0
        }
        if (addedSet.isEmpty()) Unit
    }
    private fun atan2z(y: Double, x: Double): Double { val a = kotlin.math.atan2(y, x); return if (a == 0.0) -PI / 2 else a }

    /** Warm the neighbourhood of a node by distance; the rest of the graph barely moves. */
    fun warmAround(focusId: String?, a: Double) {
        val dist = HashMap<String, Int>(); val q = ArrayList<String>()
        if (focusId != null && focusId in byId) { dist[focusId] = 0; q.add(focusId) }
        var i = 0
        while (i < q.size) { for (m in adj[q[i]].orEmpty()) if (m !in dist) { dist[m] = dist.getValue(q[i]) + 1; q.add(m) }; i++ }
        val fc = if (focusId != null) cluster[focusId] else null
        for (n in nodes) {
            val d = dist[n.id]
            var h = when { d == null -> 0.06; d <= 1 -> 1.0; d == 2 -> 0.6; d == 3 -> 0.35; else -> 0.1 }
            if (fc != null && cluster[n.id] == fc) h = max(h, 0.6)
            if (n.kind == "system") h = max(h, 0.3)
            n.heat = max(n.heat * 0.5, h)
        }
        alpha = max(alpha, a)
    }

    /** Put a node where the user dragged it and keep it there; its neighbours ease around it. */
    fun pinNode(id: String, x: Double, y: Double) {
        val n = byId[id] ?: return
        n.x = x; n.y = y; n.fx = x; n.fy = y; n.vx = 0.0; n.vy = 0.0; n.pinned = true
        warmAround(id, 0.3)
    }
    fun unpinAll() { for (n in nodes) { n.pinned = false; if (!n.anchor) { n.fx = null; n.fy = null } } }

    /** One step.  Returns true while the picture is still moving. */
    fun tick(): Boolean {
        if (settled) return false
        val n = nodes.size; val a = alpha; val sp = spacing
        val ax = DoubleArray(n); val ay = DoubleArray(n)
        val idx = HashMap<String, Int>(); for ((i, nd) in nodes.withIndex()) idx[nd.id] = i
        for (i in 0 until n) {
            val A = nodes[i]
            for (j in i + 1 until n) {
                val B = nodes[j]
                if (A.heat < 0.12 && B.heat < 0.12) continue
                var dx = A.x - B.x; var dy = A.y - B.y; var d2 = dx * dx + dy * dy
                if (d2 > 90000) continue
                if (d2 < 0.01) { dx = rand((i * 7919 + j).toLong()) - 0.5; dy = rand((j * 104729L + i)) - 0.5; d2 = dx * dx + dy * dy + 0.01 }
                val d = sqrt(d2); val f = min(6 * sp, (130 * sp * sp * (A.r + B.r + A.pad + B.pad)) / d2) * a
                val fx = dx / d * f; val fy = dy / d * f
                ax[i] += fx * A.heat; ay[i] += fy * A.heat; ax[j] -= fx * B.heat; ay[j] -= fy * B.heat
            }
        }
        for (e in edges) {
            val i = idx.getValue(e.a.id); val j = idx.getValue(e.b.id)
            val dx = e.b.x - e.a.x; val dy = e.b.y - e.a.y; val d = sqrt(dx * dx + dy * dy).let { if (it == 0.0) 0.001 else it }; val f = 0.07 * (d - e.rest) * a
            ax[i] += dx / d * f * e.a.heat; ay[i] += dy / d * f * e.a.heat; ax[j] -= dx / d * f * e.b.heat; ay[j] -= dy / d * f * e.b.heat
        }
        for (i in 0 until n) {
            val A = nodes[i]; val c = cluster[A.id]
            if (c != null && c != A.id) {
                val S = byId.getValue(c); val dx = S.x - A.x; val dy = S.y - A.y; val d = sqrt(dx * dx + dy * dy).let { if (it == 0.0) 0.001 else it }
                val maxR = (70 + 24 * sqrt((members[c] ?: 1).toDouble())) * sp
                val f = (0.012 * d + (if (d > maxR) 0.06 * (d - maxR) else 0.0)) * a
                ax[i] += dx / d * f * A.heat; ay[i] += dy / d * f * A.heat
            }
            ax[i] -= A.x * 0.003 * a * A.heat; ay[i] -= A.y * 0.003 * a * A.heat
        }
        var moved = 0.0
        for (i in 0 until n) {
            val A = nodes[i]
            val fx = A.fx; val fy = A.fy
            if (fx != null && fy != null) { A.x = fx; A.y = fy; A.vx = 0.0; A.vy = 0.0; continue }
            A.vx = (A.vx + ax[i]) * 0.82; A.vy = (A.vy + ay[i]) * 0.82
            A.x += A.vx; A.y += A.vy; moved = max(moved, abs(A.vx) + abs(A.vy))
            A.heat = max(0.05, A.heat * 0.992)
        }
        collide()
        alpha *= 1 - DECAY; ticks++
        if (moved < 0.015 && alpha < 0.35) alpha = 0.0
        return !settled
    }

    /** Run until settled (or a step limit): the first picture appears already arranged. */
    fun settle(limit: Int = 400): Int { var i = 0; while (tick() && i++ < limit) { /* keep stepping */ }; return i }

    /** Nodes never overlap: a spatial grid finds close pairs; the warmer node (freer to move) gives way more. */
    private fun collide() {
        val cell = 44.0; val grid = HashMap<Long, ArrayList<Int>>()
        fun key(gx: Int, gy: Int) = gx.toLong() * 100003L + gy.toLong()
        for (i in nodes.indices) grid.getOrPut(key(floor(nodes[i].x / cell).toInt(), floor(nodes[i].y / cell).toInt())) { ArrayList() }.add(i)
        for (pass in 0 until 3) {
            var any = false
            for (i in nodes.indices) {
                val A = nodes[i]; val gx = floor(A.x / cell).toInt(); val gy = floor(A.y / cell).toInt()
                for (ox in -1..1) for (oy in -1..1) for (j in grid[key(gx + ox, gy + oy)].orEmpty()) {
                    if (j <= i) continue
                    val B = nodes[j]; val dx = A.x - B.x; val dy = A.y - B.y; val d = sqrt(dx * dx + dy * dy); val min = A.r + B.r + 5
                    if (d >= min) continue
                    val ux = if (d > 0.001) dx / d else 1.0; val uy = if (d > 0.001) dy / d else 0.0; val push = min - d + 0.01
                    val wa = if (A.fx != null) 0.0 else A.heat + 0.1; val wb = if (B.fx != null) 0.0 else B.heat + 0.1; val w = (wa + wb).let { if (it == 0.0) 1.0 else it }
                    A.x += ux * push * (wa / w); A.y += uy * push * (wa / w); B.x -= ux * push * (wb / w); B.y -= uy * push * (wb / w); any = true
                }
            }
            if (!any) break
        }
    }

    fun bounds(): LBounds {
        if (nodes.isEmpty()) return LBounds(-1.0, -1.0, 1.0, 1.0)
        var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        for (n in nodes) { minX = min(minX, n.x - n.r); maxX = max(maxX, n.x + n.r); minY = min(minY, n.y - n.r); maxY = max(maxY, n.y + n.r) }
        return LBounds(minX, minY, maxX, maxY)
    }
}
