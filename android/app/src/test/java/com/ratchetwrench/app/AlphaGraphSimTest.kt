// The knowledge graph's incremental layout engine (AlphaGraphSim.kt), the same properties as web/tests/graphsim.test.mjs, on deterministic
// graphs of about 12 / 50 / 150 / 300 nodes: no overlap, locality (opening one thing leaves far clusters where they were), repeated open/close,
// pinned nodes stay put, the simulation settles inside a step limit, and stays fast.
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.alpha.GraphSim
import com.ratchetwrench.app.domain.alpha.LEdge
import com.ratchetwrench.app.domain.alpha.LNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class AlphaGraphSimTest {
    private class Synth(val nodes: List<LNode>, val edges: List<LEdge>, val sys: List<String>, val comps: Map<String, List<String>>, val recs: Map<String, List<String>>)

    private fun synth(systems: Int = 6, comps: Int = 3, recs: Int = 3, shops: Int = 3): Synth {
        val nodes = ArrayList<LNode>(); val edges = ArrayList<LEdge>(); val sys = ArrayList<String>()
        val cm = LinkedHashMap<String, List<String>>(); val rm = LinkedHashMap<String, List<String>>()
        nodes.add(LNode("veh", "vehicle")); for (s in 0 until shops) nodes.add(LNode("p$s", "provider"))
        for (s in 0 until systems) {
            val sid = "s$s"; nodes.add(LNode(sid, "system")); edges.add(LEdge("veh", sid, "contains")); sys.add(sid)
            val cl = ArrayList<String>()
            for (c in 0 until comps) {
                val cid = "${sid}c$c"; nodes.add(LNode(cid, "component")); edges.add(LEdge(sid, cid, "contains")); cl.add(cid)
                val rl = ArrayList<String>()
                for (r in 0 until recs) { val rid = "${cid}r$r"; nodes.add(LNode(rid, "record")); edges.add(LEdge(cid, rid, "record")); edges.add(LEdge(rid, "p${(s + c + r) % shops}", "doneby")); rl.add(rid) }
                rm[cid] = rl
            }
            cm[sid] = cl
        }
        return Synth(nodes, edges, sys, cm, rm)
    }
    private fun view(g: Synth, openSys: Collection<String>, openComp: Collection<String>): Pair<List<LNode>, List<LEdge>> {
        val keep = HashSet<String>(); keep.add("veh"); keep.addAll(g.sys)
        for (s in openSys) keep.addAll(g.comps.getValue(s))
        for (c in openComp) { keep.add(c); for (r in g.recs.getValue(c)) { keep.add(r); g.edges.filter { it.from == r && it.type == "doneby" }.forEach { keep.add(it.to) } } }
        return g.nodes.filter { it.id in keep } to g.edges.filter { it.from in keep && it.to in keep }
    }
    private fun openAll(g: Synth) = view(g, g.sys, g.comps.values.flatten())
    private fun overlaps(sim: GraphSim): Int { val n = sim.nodes; var bad = 0; for (i in n.indices) for (j in i + 1 until n.size) if (hypot(n[i].x - n[j].x, n[i].y - n[j].y) < n[i].r + n[j].r - 0.5) bad++; return bad }
    private fun dist(a: com.ratchetwrench.app.domain.alpha.Pt, b: com.ratchetwrench.app.domain.alpha.Pt) = hypot(a.x - b.x, a.y - b.y)
    private fun GraphSim.set(v: Pair<List<LNode>, List<LEdge>>, focus: String? = null) = setGraph(v.first, v.second, focus = focus)

    @Test fun firstLayerThenEverythingOpenNeverOverlapsAndSettles() {
        for ((s, c, r) in listOf(Triple(2, 2, 2), Triple(5, 3, 3), Triple(6, 5, 5), Triple(8, 6, 5))) {
            val g = synth(s, c, r); val sim = GraphSim()
            sim.set(view(g, emptyList(), emptyList())); sim.settle(); assertEquals(0, overlaps(sim)); assertTrue(sim.settled)
            val all = openAll(g); sim.set(all, "s0"); val steps = sim.settle(600)
            assertTrue("${all.first.size} nodes did not settle ($steps steps)", steps < 600)
            assertEquals("${all.first.size} nodes overlap", 0, overlaps(sim))
            for (n in sim.nodes) assertTrue(n.x.isFinite() && n.y.isFinite())
        }
    }

    @Test fun deterministicAcrossRuns() {
        val g = synth(5, 3, 3)
        fun run(): List<Pair<String, Pair<Double, Double>>> { val s = GraphSim(); s.set(view(g, emptyList(), emptyList())); s.settle(); s.set(view(g, listOf("s1"), listOf("s1c0")), "s1c0"); s.settle(); return s.nodes.map { it.id to (it.x to it.y) } }
        assertEquals(run(), run())
    }

    @Test fun openingOneComponentLeavesTheFarClusterAndSeedsNewNodesNearTheirParent() {
        val g = synth(6, 4, 4); val sim = GraphSim()
        sim.set(view(g, g.sys, emptyList())); sim.settle()
        val before = sim.nodes.associate { it.id to com.ratchetwrench.app.domain.alpha.Pt(it.x, it.y) }
        sim.set(view(g, g.sys, listOf("s0c0")), "s0c0")
        for (n in sim.nodes) if (n.id.startsWith("s0c0r")) assertTrue("${n.id} seeded far from its component", dist(sim.pos(n.id)!!, sim.pos("s0c0")!!) < 120)
        sim.settle()
        val far = before.keys.filter { sim.clusterOf(it) == "s3" }
        val farMax = far.maxOf { dist(before.getValue(it), sim.pos(it)!!) }
        assertTrue("far cluster moved $farMax", farMax < 60)
        assertEquals(0, overlaps(sim))
    }

    @Test fun openCloseOpenAgainReturnsToATidyPictureAndKeepsWhatNeverChanged() {
        val g = synth(6, 4, 4); val sim = GraphSim(); val a = view(g, g.sys, emptyList())
        sim.set(a); sim.settle(); val base = sim.nodes.associate { it.id to com.ratchetwrench.app.domain.alpha.Pt(it.x, it.y) }
        repeat(4) {
            sim.set(view(g, g.sys, listOf("s2c1", "s2c2")), "s2c1"); sim.settle(); assertEquals(0, overlaps(sim))
            sim.set(a, "s2"); sim.settle(); assertEquals(0, overlaps(sim))
        }
        for ((id, p) in base) assertTrue("$id drifted ${dist(p, sim.pos(id)!!)}", dist(p, sim.pos(id)!!) < 110)
    }

    @Test fun aDraggedNodeStaysWhereItWasPut() {
        val g = synth(5, 3, 3); val sim = GraphSim(); sim.set(view(g, g.sys, emptyList())); sim.settle()
        sim.pinNode("s1c1", 250.0, -120.0); sim.settle(); assertEquals(com.ratchetwrench.app.domain.alpha.Pt(250.0, -120.0), sim.pos("s1c1"))
        sim.set(view(g, g.sys, listOf("s0c0", "s1c0")), "s1c0"); sim.settle()
        assertEquals(com.ratchetwrench.app.domain.alpha.Pt(250.0, -120.0), sim.pos("s1c1")); assertEquals(1, sim.pinnedCount); assertEquals(0, overlaps(sim))
        sim.unpinAll(); assertEquals(0, sim.pinnedCount)
    }

    @Test fun settledMeansDone() {
        val g = synth(4, 3, 2); val sim = GraphSim(); sim.set(openAll(g)); sim.settle()
        assertFalse(sim.tick()); val p = sim.nodes.map { it.x to it.y }; sim.tick(); assertEquals(p, sim.nodes.map { it.x to it.y })
    }

    @Test fun membersStayNearerTheirOwnSystem() {
        val g = synth(6, 4, 3); val sim = GraphSim(); sim.set(openAll(g)); sim.settle()
        var wrong = 0; var total = 0
        for (n in sim.nodes) {
            val c = sim.clusterOf(n.id); if (c == null || c == n.id || n.kind == "provider") continue; total++
            val own = hypot(n.x - sim.byId.getValue(c).x, n.y - sim.byId.getValue(c).y)
            if (g.sys.any { s -> s != c && hypot(n.x - sim.byId.getValue(s).x, n.y - sim.byId.getValue(s).y) < own * 0.8 }) wrong++
        }
        assertTrue("$wrong/$total members sit nearer another system", wrong.toDouble() / total < 0.1)
    }

    @Test fun aThreeHundredNodeStepIsFast() {
        val g = synth(8, 6, 5); val sim = GraphSim(); val a = openAll(g); sim.set(a); assertTrue(a.first.size >= 280)
        sim.tick() // warm up the JIT
        val t0 = System.nanoTime(); var n = 0; while (n < 60 && sim.tick()) n++
        val per = (System.nanoTime() - t0) / 1e6 / maxOf(1, n)
        assertTrue("$per ms per step", per < 25)
    }
}
