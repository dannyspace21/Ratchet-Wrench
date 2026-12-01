// Node names on the knowledge graph (AlphaGraphLabels.kt), the same checks as web/tests/graphlabels.test.mjs at a phone's and a desktop's pixel size:
// most nodes are named, no name overlaps another name or a bubble, names stay inside the frame, the selected node is always named.
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.alpha.AlphaGraphSim
import com.ratchetwrench.app.domain.alpha.GraphLabels
import com.ratchetwrench.app.domain.alpha.GraphSim
import com.ratchetwrench.app.domain.alpha.LEdge
import com.ratchetwrench.app.domain.alpha.LNode
import com.ratchetwrench.app.domain.alpha.LabelItem
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class AlphaGraphLabelsTest {
    private val prio = mapOf("vehicle" to 2, "system" to 3, "provider" to 4, "component" to 5, "part" to 6, "record" to 7)
    private fun base(k: String) = if (k == "vehicle") 12f else if (k in setOf("system", "component", "provider")) 10.5f else 9.5f

    /** Six systems, five components each (four records each): three systems and six components opened, fitted into a w x h frame. */
    private fun scene(w: Float, h: Float, density: Float): List<LabelItem> {
        val nodes = ArrayList<LNode>(); val edges = ArrayList<LEdge>()
        nodes.add(LNode("veh", "vehicle")); for (s in 0 until 3) nodes.add(LNode("p$s", "provider"))
        val sysIds = (0 until 6).map { "s$it" }
        val recsOf = HashMap<String, List<String>>(); val compsOf = HashMap<String, List<String>>()
        for (sid in sysIds) { nodes.add(LNode(sid, "system")); edges.add(LEdge("veh", sid, "contains")); val cl = ArrayList<String>()
            for (c in 0 until 5) { val cid = "${sid}c$c"; nodes.add(LNode(cid, "component")); edges.add(LEdge(sid, cid, "contains")); cl.add(cid)
                val rl = ArrayList<String>(); for (r in 0 until 4) { val rid = "${cid}r$r"; nodes.add(LNode(rid, "record")); edges.add(LEdge(cid, rid, "record")); edges.add(LEdge(rid, "p${(c + r) % 3}", "doneby")); rl.add(rid) }
                recsOf[cid] = rl }
            compsOf[sid] = cl }
        val openComp = sysIds.take(3).flatMap { compsOf.getValue(it).take(2) }
        fun view(openSys: List<String>, oc: List<String>): Pair<List<LNode>, List<LEdge>> {
            val keep = HashSet<String>(listOf("veh") + sysIds)
            for (s in openSys) keep.addAll(compsOf.getValue(s))
            for (c in oc) { keep.add(c); for (r in recsOf.getValue(c)) { keep.add(r); edges.filter { it.from == r && it.type == "doneby" }.forEach { e -> keep.add(e.to) } } }
            return nodes.filter { it.id in keep } to edges.filter { it.from in keep && it.to in keep }
        }
        val sim = GraphSim(); val a = view(sysIds, emptyList()); sim.setGraph(a.first, a.second); sim.settle()
        val b = view(sysIds, openComp); sim.setGraph(b.first, b.second, spacing = 1 + max(0, b.first.size - 14) / 60.0, focus = openComp[0]); sim.settle()
        val bb = sim.bounds(); val k = min(min(w / (bb.maxX - bb.minX + 120).toFloat(), h / (bb.maxY - bb.minY + 150).toFloat()), 1.6f)
        val ox = w / 2 - ((bb.minX + bb.maxX) / 2).toFloat() * k; val oy = h / 2 - ((bb.minY + bb.maxY) / 2).toFloat() * k
        return sim.nodes.map { n -> LabelItem(n.id, n.x.toFloat() * k + ox, n.y.toFloat() * k + oy, max(AlphaGraphSim.NODE_R.getValue(n.kind).toFloat() * k, 4 * density), n.kind,
            if (n.kind == "record") "Mar 13, 2024" else n.id, if (n.kind == "record") "Mar 13" else n.id.take(8), prio[n.kind] ?: 8) }
    }

    private fun check(w: Float, h: Float, density: Float) {
        val items = scene(w, h, density)
        val res = GraphLabels.place(items, w, h, { t, fs -> t.length * fs * 0.56f }, { k -> base(k) * density })
        val named = res.spots.size.toDouble() / items.size
        assertTrue("${res.spots.size} of ${items.size} named", named >= 0.7)
        for (it in items.filter { it.kind in setOf("vehicle", "system", "component", "provider") }) assertTrue("${it.id} (${it.kind}) is unnamed", it.id in res.spots)
        val labels = res.boxes.filterIndexed { i, _ -> res.owner[i] == null }
        for (i in labels.indices) { val a = labels[i]
            assertTrue("a label leaves the frame", a[0] >= 0 && a[2] <= w && a[1] >= 0 && a[3] <= h)
            for (j in i + 1 until labels.size) { val b = labels[j]; assertTrue("two labels overlap", !(a[0] < b[2] && a[2] > b[0] && a[1] < b[3] && a[3] > b[1])) } }
    }

    @Test fun phoneSizedFrameNamesMostNodesWithoutOverlap() = check(1000f, 1350f, 2.6f)
    @Test fun desktopSizedFrameNamesMostNodesWithoutOverlap() = check(820f, 520f, 1f)

    @Test fun theSelectedNodeIsAlwaysNamed() {
        val items = scene(300f, 200f, 1f); val sel = items[3]
        val forced = items.map { if (it.id == sel.id) LabelItem(it.id, it.x, it.y, it.r, it.kind, it.text, it.short, 0, true) else it }
        assertTrue(GraphLabels.place(forced, 300f, 200f, { t, fs -> t.length * fs * 0.56f }, { base(it) }).spots.containsKey(sel.id))
    }
}
