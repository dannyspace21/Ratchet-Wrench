// AlphaGraph.kt — Alpha phase 4 (issue #16): the vehicle knowledge graph on the phone.  One picture of the car as connected facts: systems,
// components, the records that serviced them, installed parts, brands and who did the work.  Every line comes from something you saved
// (AlphaCalc4, tested against catalog/alpha_phase4_tests.json, shared with the web app); a part that only might fit is drawn dashed and called
// "compatible (not verified)", and a record only "replaced" something when a part was listed on it.
// It opens with the first layer only: the vehicle and its systems (Engine, Suspension, ...).  Tap a system to see its components, a component
// to see its records (and with them the shops and parts); tap a shop to draw lines to every component it worked on, with how many jobs.
// Opening something does NOT lay the picture out again: the running simulation (AlphaGraphSim) keeps what stays, seeds what is new beside its parent
// and warms only the neighbourhood.  Nodes can be dragged and stay where they are put; Tidy up lets go and re-settles with more room; Collapse goes back to the first layer.  The same graph is always available as a text list, and every node's details are text.
// The picture is the same persistent, cooling simulation as the web app (AlphaGraphSim): it settles, then nothing runs.
package com.ratchetwrench.app.ui.screens.alpha

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.EntryPart
import com.ratchetwrench.app.data.Part
import com.ratchetwrench.app.data.Spec
import com.ratchetwrench.app.domain.CatalogData
import com.ratchetwrench.app.domain.alpha.AlphaCalc3
import com.ratchetwrench.app.domain.alpha.AlphaCalc4
import com.ratchetwrench.app.domain.alpha.AlphaGraphSim
import com.ratchetwrench.app.domain.alpha.GraphLabels
import com.ratchetwrench.app.domain.alpha.GraphSim
import com.ratchetwrench.app.domain.alpha.LabelItem
import com.ratchetwrench.app.domain.alpha.LabelSpot
import com.ratchetwrench.app.domain.alpha.GEdge
import com.ratchetwrench.app.domain.alpha.GNode
import com.ratchetwrench.app.domain.alpha.KGraph
import com.ratchetwrench.app.domain.alpha.LBounds
import com.ratchetwrench.app.domain.alpha.LEdge
import com.ratchetwrench.app.domain.alpha.LNode
import com.ratchetwrench.app.ui.money
import com.ratchetwrench.app.ui.prettyDate
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

private val KIND_NAME = mapOf("vehicle" to "Vehicle", "system" to "System", "component" to "Component", "record" to "Record", "part" to "Installed part",
    "brand" to "Brand", "provider" to "Shop", "ref" to "Compatible or reference")

/** Frodo only: what Pulse adds to the graph, by refKind. */
private val PULSE_NAME = mapOf("sign" to "Health sign", "watch" to "Health sign to watch", "dtc" to "Trouble code")
private fun kindOf(n: GNode) = PULSE_NAME[n.refKind] ?: KIND_NAME.getValue(n.kind)

private fun clip(t: String, n: Int) = if (t.length > n) t.take(n - 1) + "…" else t

/** One label on the picture; labels are placed in priority order and one that would sit on an earlier label is left out. */
private class Lbl(val text: String, val sp: Float, val x: Float, val y: Float, val prio: Int, val force: Boolean = false, val edge: Boolean = false)

fun LazyListScope.graphItem(
    nav: NavHostController, c: AlphaColors, list: List<Entry>, entryParts: List<EntryPart>, saved: List<Part>, specs: List<Spec>, catalog: CatalogData,
    system: String, by: String, vehicleLabel: String, unit: String, currency: String,
    /** Frodo only (D141): adds Pulse's codes and readings to the graph.  Sauron passes nothing and its graph is unchanged. */
    extend: ((KGraph) -> KGraph)? = null,
) {
    item {
        val view = AlphaCalc3.partsView(list, entryParts, saved, specs, catalog, system)
        val base = AlphaCalc4.buildGraph(list, view, vehicleLabel, catalog)
        val built = extend?.invoke(base) ?: base
        // With "DIY only" every record is yours, so a "You (DIY)" node would say what the filter already says: leave it out.
        val graph = if (by == "diy") built.copy(nodes = built.nodes.filter { it.id != "prov:you" }, edges = built.edges.filter { it.from != "prov:you" && it.to != "prov:you" }) else built
        val byId = graph.nodes.associateBy { it.id }
        val out = graph.edges.groupBy { it.from }; val inn = graph.edges.groupBy { it.to }
        var mode by rememberSaveable { mutableStateOf("picture") }
        var sysRaw by rememberSaveable { mutableStateOf(ArrayList<String>()) }
        var compRaw by rememberSaveable { mutableStateOf(ArrayList<String>()) }
        var provRaw by rememberSaveable { mutableStateOf(ArrayList<String>()) }
        var selected by rememberSaveable { mutableStateOf("") }
        var refocus by remember { mutableStateOf("") }
        val expSys = sysRaw.filter { it in byId }.toSet(); val expComp = compRaw.filter { it in byId }.toSet(); val expProv = provRaw.filter { it in byId }.toSet()
        val sel = selected.takeIf { it in byId } ?: ""
        fun flip(id: String, set: Set<String>, put: (ArrayList<String>) -> Unit) { put(ArrayList(if (id in set) set - id else set + id)); selected = id; refocus = id }
        fun pick(id: String) {
            val n = byId[id] ?: return
            when {
                n.kind == "system" -> flip(id, expSys) { sysRaw = it }
                n.kind == "component" && (n.records ?: 0) > 0 && !graph.guard.applied -> flip(id, expComp) { compRaw = it }
                n.kind == "provider" -> flip(id, expProv) { provRaw = it }
                else -> selected = id
            }
        }
        fun recordsOf(provId: String) = inn[provId].orEmpty().filter { it.type == "doneby" }.mapNotNull { byId[it.from] }
        fun componentOf(recId: String) = inn[recId].orEmpty().firstOrNull { it.type == "record" }?.let { byId[it.from] }
        fun nameOf(n: GNode) = if (n.kind == "record") prettyDate(n.date) else n.label

        // what is on screen: the first layer always; the rest only under whatever is opened
        val shown = HashSet<String>(graph.nodes.filter { it.kind in setOf("vehicle", "system") }.map { it.id })
        val comps = HashSet<String>(expComp)
        for (s in expSys) for (e in out[s].orEmpty()) if (e.type == "contains") comps.add(e.to)
        val recs = HashSet<String>()
        for (cid in expComp) for (e in out[cid].orEmpty()) if (e.type == "record") recs.add(e.to)
        for (cid in comps) { shown.add(cid); for (e in out[cid].orEmpty()) if (e.type == "ref") shown.add(e.to) }
        for (r in recs) { shown.add(r); for (f in out[r].orEmpty()) { shown.add(f.to); for (g in out[f.to].orEmpty()) shown.add(g.to) } }
        // a shop you opened (it shows once a record it did is open): lines to every component it worked on, with how many jobs.  Worked out from the
        // records; the components open without all their records, so nothing floods the picture.
        val worked = ArrayList<GEdge>()
        for (p in expProv) if (p in shown) {
            val per = recordsOf(p).mapNotNull { r -> componentOf(r.id)?.id }.groupingBy { it }.eachCount()
            for ((cid, n) in per) { shown.add(cid); for (e in out[cid].orEmpty()) if (e.type == "ref") shown.add(e.to); worked.add(GEdge(p, cid, "worked", "$n job${if (n == 1) "" else "s"}", false)) }
        }
        val vNodes = graph.nodes.filter { it.id in shown }; val vEdges = graph.edges.filter { it.from in shown && it.to in shown } + worked

        val sim = remember { GraphSim() }
        var frame by remember { mutableIntStateOf(0) }
        var kick by remember { mutableIntStateOf(0) }
        var size by remember { mutableStateOf(IntSize.Zero) }
        var scale by remember { mutableStateOf(1f) }
        var off by remember { mutableStateOf(Offset.Zero) }
        var goal by remember { mutableStateOf<Triple<Float, Float, Float>?>(null) }
        var userCam by remember { mutableStateOf(false) }
        var boost by remember { mutableStateOf(1.0) }
        var tidyN by remember { mutableIntStateOf(0) }
        val applied = remember { intArrayOf(0) }
        var shownLabels by remember { mutableStateOf<Map<String, LabelSpot>>(emptyMap()) }
        var shownEdges by remember { mutableStateOf<Set<String>>(emptySet()) }
        val key = vNodes.joinToString("|") { it.id } + "|" + vEdges.size
        val density = LocalDensity.current
        fun spPx(v: Float) = v * density.density * density.fontScale

        fun fitGoal(b: LBounds, s: IntSize): Triple<Float, Float, Float>? {
            if (s.width == 0) return null
            val bw = (b.maxX - b.minX + 120).toFloat(); val bh = (b.maxY - b.minY + 150).toFloat()   // extra room below: labels sit under their nodes
            val k = min(min(s.width / bw, s.height / bh), 1.6f * density.density)   // the zoom limit is in dp: a phone has ~2.6 pixels per dp
            return Triple(k, s.width / 2f - ((b.minX + b.maxX) / 2).toFloat() * k, s.height / 2f - ((b.minY + b.maxY) / 2).toFloat() * k)
        }
        // the graph can't be dragged out of its frame: at least a part of it always stays in view
        fun clamp(o: Offset, k: Float): Offset {
            if (size.width == 0 || sim.size == 0) return o
            val b = sim.bounds(); val keep = 90f
            var x = o.x; var y = o.y
            val left = b.minX.toFloat() * k + x; val right = b.maxX.toFloat() * k + x; val top = b.minY.toFloat() * k + y; val bottom = b.maxY.toFloat() * k + y
            if (right < keep) x += keep - right; if (left > size.width - keep) x -= left - (size.width - keep)
            if (bottom < keep) y += keep - bottom; if (top > size.height - keep) y -= top - (size.height - keep)
            return Offset(x, y)
        }
        fun pathTo(id: String): List<String> { val p = arrayListOf(id); var cur = id; for (i in 0 until 8) { val up = sim.parentOf(cur) ?: break; p.add(0, up); cur = up }; return p }
        val nearSel = if (sel.isEmpty()) emptySet() else (out[sel].orEmpty().map { it.to } + inn[sel].orEmpty().map { it.from }).toSet()
        /**
         * Every node is named.  Labels are placed in priority order (the selected node, its neighbours, then vehicle, systems, shops,
         * components, then the rest), each trying four spots around its node (below, above, right, left), then a shorter form of its
         * name; nothing is ever drawn on top of another label or another node.  Only a label with no free spot at all is left out
         * (zoom in or select the node to see it).  Re-chosen when the picture settles, the zoom changes or the selection changes, and
         * kept as an offset from its node, so labels move with their nodes and don't jump around.
         */
        // The naming step is called from long-lived places (the layout loop, gestures), and the Compose compiler caches a reference to a local
        // function, so it must never read the node list it was created with: these always hold what is on screen now.
        val nodesNow by rememberUpdatedState(vNodes); val edgesNow by rememberUpdatedState(vEdges)
        val selNow by rememberUpdatedState(sel); val nearNow by rememberUpdatedState(nearSel)
        fun chooseLabels() {
            val dp1 = density.density
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            fun prio(n: GNode) = if (n.id == selNow) 0 else if (n.id in nearNow) 1 else when (n.kind) { "vehicle" -> 2; "system" -> 3; "provider" -> 4; "component" -> 5; "part" -> 6; "record" -> 7; else -> 8 }
            val items = nodesNow.mapNotNull { n -> val p = sim.byId[n.id] ?: return@mapNotNull null
                val major = n.kind in setOf("vehicle", "system", "component", "provider")
                LabelItem(n.id, p.x.toFloat() * scale + off.x, p.y.toFloat() * scale + off.y, max(AlphaGraphSim.NODE_R.getValue(n.kind).toFloat() * scale, 4 * dp1), n.kind,
                    clip(nameOf(n), if (major) 24 else 20), clip(nameOf(n), 11), prio(n), n.id == selNow) }
            val res = GraphLabels.place(items, size.width.toFloat(), size.height.toFloat(), { t, fs -> paint.textSize = fs; paint.measureText(t) },
                { k -> spPx(if (k == "vehicle") 12f else if (k in setOf("system", "component", "provider")) 10.5f else 9.5f) })
            // the selected node's own lines name themselves, but only where there is room
            val es = HashSet<String>(); paint.textSize = spPx(9f)
            if (selNow.isNotEmpty()) for (e in edgesNow) if ((e.from == selNow || e.to == selNow) && es.size < 8) {
                val a = sim.byId[e.from] ?: continue; val b = sim.byId[e.to] ?: continue
                val mx = ((a.x + b.x) / 2).toFloat() * scale + off.x; val my = ((a.y + b.y) / 2).toFloat() * scale + off.y - 10 * dp1
                val w = paint.measureText(e.verb); val box = floatArrayOf(mx - w / 2, my, mx + w / 2, my + spPx(9f) * 1.25f)
                if (res.hits(box, "")) continue
                (res.boxes as ArrayList).add(box); (res.owner as ArrayList).add(null); es.add("${e.from}>${e.to}>${e.type}")
            }
            shownLabels = res.spots; shownEdges = es
        }
        val chooseNow by rememberUpdatedState(::chooseLabels)
        // The simulation: opening or closing something does NOT lay the picture out again.  The running simulation keeps what stays, seeds what is new
        // beside its parent and warms only the neighbourhood; a few steps per frame until it settles, then the loop ends and nothing runs.
        LaunchedEffect(key, size, tidyN, kick) {
            if (vNodes.size < 2 || size.width == 0) return@LaunchedEffect
            val first = sim.size == 0
            val sp = min(2.0, 1.0 + max(0, vNodes.size - 14) / 60.0) * boost
            sim.setGraph(vNodes.map { LNode(it.id, it.kind) }, vEdges.map { LEdge(it.from, it.to, it.type) }, spacing = sp, focus = refocus.ifEmpty { sel.ifEmpty { null } },
                reheatAll = tidyN != applied[0])
            applied[0] = tidyN; refocus = ""
            if (first) { sim.settle(); fitGoal(sim.bounds(), size)?.let { scale = it.first; off = Offset(it.second, it.third) }; userCam = false }
            chooseNow(); frame++
            while (true) {
                withFrameNanos { }
                var moving = false
                for (i in 0 until 3) { moving = sim.tick(); if (!moving) break }
                if (!userCam) goal = fitGoal(sim.bounds(), size)
                goal?.let { g ->
                    scale += (g.first - scale) * 0.22f; off = Offset(off.x + (g.second - off.x) * 0.22f, off.y + (g.third - off.y) * 0.22f)
                    if (abs(g.first - scale) * 100 + abs(g.second - off.x) + abs(g.third - off.y) < 0.4f) { scale = g.first; off = Offset(g.second, g.third); if (!moving) goal = null }
                }
                frame++
                if (!moving && goal == null) break
            }
            if (!userCam) off = clamp(off, scale)
            chooseNow(); frame++
        }
        LaunchedEffect(sel) { if (sim.size > 0) { chooseNow(); frame++ } }

        fun climbTo(id: String) {
            val n = byId[id] ?: return
            when (n.kind) {
                "vehicle" -> { sysRaw = ArrayList(); compRaw = ArrayList(); provRaw = ArrayList() }
                "system" -> { compRaw = ArrayList(compRaw.filter { byId[it]?.system != n.label }); provRaw = ArrayList() }
                "component" -> provRaw = ArrayList()
            }
            selected = id; refocus = id
        }

        val dark = c.l0.luminance() < 0.4f
        val sysColor = if (dark) Color(0xFF8AA0BE) else Color(0xFF5A6B86)
        val oemColor = if (dark) Color(0xFF4ADE80) else Color(0xFF16A34A)
        val aftColor = if (dark) Color(0xFFFB923C) else Color(0xFFEA580C)
        val brandColor = if (dark) Color(0xFFA78BFA) else Color(0xFF7C3AED)
        val provColor = if (dark) Color(0xFF94A3B8) else Color(0xFF64748B)
        fun colorOf(n: GNode): Color = when (n.kind) {
            "ref" -> when (n.refKind) { "sign" -> c.acc2; "watch" -> c.warn; "dtc" -> aftColor; else -> brandColor }
            "vehicle" -> c.acc; "system" -> sysColor; "component" -> c.maint
            "record" -> c.kind(n.rkind ?: "maintenance")
            "part" -> when (n.origin) { "oem" -> oemColor; "aftermarket" -> aftColor; else -> c.ink3 }
            "brand" -> brandColor; else -> provColor
        }

        AlphaCard(c) {
            if (graph.nodes.size < 2) { AText("Nothing matches these filters.", c.ink2, 13.sp); return@AlphaCard }
            // the legend, like the other charts
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                val pulse = listOf("sign" to c.acc2, "watch" to c.warn, "dtc" to aftColor).filter { (k, _) -> graph.nodes.any { it.refKind == k } }.map { (k, col) -> col to PULSE_NAME.getValue(k) }
                (listOf(c.acc to "Vehicle", sysColor to "System", c.maint to "Component / maintenance", c.repair to "Repair", c.inspect to "Inspection", oemColor to "OEM part",
                    aftColor to "Aftermarket part", brandColor to "Brand", provColor to "Shop") + pulse).forEach { (col, name) ->
                    Row(Modifier.heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(Modifier.size(9.dp).clip(CircleShape).background(col)); AText(name, c.ink2, 11.sp)
                    }
                }
                Row(Modifier.heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Canvas(Modifier.size(16.dp, 9.dp)) { drawLine(brandColor, Offset(0f, this.size.height / 2), Offset(this.size.width, this.size.height / 2), strokeWidth = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))) }
                    AText("Compatible or spec (dashed, not verified)", c.ink2, 11.sp)
                }
            }
            if (graph.guard.applied) AText("This history is large (${graph.guard.total} things), so the graph shows systems and components only. Narrow the time range or the system and the records come back.", c.ink3, 11.5.sp)
            // the buttons wrap onto more lines instead of scrolling sideways, so Tidy up and Collapse are always in sight
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(c, "Picture", mode == "picture") { mode = "picture" }
                Chip(c, "List", mode == "list") { mode = "list" }
                if (mode == "picture") {
                    Chip(c, "Zoom out", false) { scale = max(0.1f, scale / 1.25f); userCam = true; goal = null; off = clamp(off, scale); chooseNow(); frame++ }
                    Chip(c, "Zoom in", false) { scale = min(4f, scale * 1.25f); userCam = true; goal = null; off = clamp(off, scale); chooseNow(); frame++ }
                    Chip(c, "Fit", false) { userCam = false; kick++ }
                    Chip(c, "Tidy up", false) { boost = min(boost * 1.3, 2.4); userCam = false; tidyN++ }
                }
                Chip(c, "Collapse", false) { sysRaw = ArrayList(); compRaw = ArrayList(); provRaw = ArrayList(); selected = ""; boost = 1.0; userCam = false }
            }
            if (mode == "picture") {
                val near = nearSel
                // where the selected node sits (vehicle > system > component > record); each step climbs back up and closes what is below it
                val trail = if (sel.isEmpty() || sim.size == 0) emptyList() else pathTo(sel).filter { it in byId }
                if (trail.size >= 2) @OptIn(ExperimentalLayoutApi::class) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.Center) {
                    trail.forEachIndexed { i, id ->
                        val last = i == trail.size - 1
                        if (i > 0) AText("›", c.ink3, 13.sp)
                        if (last) AText(clip(nameOf(byId.getValue(id)), 22), c.ink, 12.5.sp, FontWeight.Medium)
                        else Box(Modifier.heightIn(min = 44.dp).clickable { climbTo(id) }.semantics { contentDescription = "Back up to ${nameOf(byId.getValue(id))}" }, contentAlignment = Alignment.Center) {
                            AText(clip(nameOf(byId.getValue(id)), 22), c.acc, 12.5.sp) }
                    }
                }
                val desc = "Knowledge graph picture: ${graph.nodes.count { it.kind == "system" }} systems, ${graph.nodes.count { it.kind == "component" }} components. " +
                    "Drag a node to move it and it stays there, drag the background to pan, pinch to zoom, tap a node for its details. The List view has the same information as text."
                val pickNow by rememberUpdatedState({ id: String -> pick(id) })
                Canvas(Modifier.fillMaxWidth().height(520.dp).clipToBounds().onSizeChanged { size = it }.semantics { contentDescription = desc }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            // hit-test the simulation's own nodes: this block never restarts, so it must not capture the node list of the first composition
                            val hit = sim.nodes.map { p -> p.id to hypot(p.x.toFloat() * scale + off.x - down.position.x, p.y.toFloat() * scale + off.y - down.position.y) }
                                .minByOrNull { it.second }?.takeIf { it.second < 26.dp.toPx() }?.first
                            if (hit != null) {
                                // a drag moves the node and pins it where it is let go; a tap (almost no movement) opens or selects it
                                var moved = false
                                while (true) {
                                    val ev = awaitPointerEvent(); val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) { if (!moved) pickNow(hit); break }
                                    if (!moved && (ch.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                                    if (moved) { ch.consume(); sim.pinNode(hit, ((ch.position.x - off.x) / scale).toDouble(), ((ch.position.y - off.y) / scale).toDouble()); userCam = true; goal = null; kick++ }
                                }
                            } else {
                                do {
                                    val ev = awaitPointerEvent()
                                    val zoom = ev.calculateZoom(); val pan = ev.calculatePan(); val centroid = ev.calculateCentroid(useCurrent = false)
                                    if ((zoom != 1f || pan != Offset.Zero) && centroid != Offset.Unspecified) {
                                        val ns = (scale * zoom).coerceIn(0.1f, 4f); val f = ns / scale
                                        off = clamp(Offset((off.x - centroid.x) * f + centroid.x + pan.x, (off.y - centroid.y) * f + centroid.y + pan.y), ns); scale = ns
                                        userCam = true; goal = null; frame++
                                        ev.changes.forEach { if (it.positionChanged()) it.consume() }
                                    }
                                } while (ev.changes.any { it.pressed })
                                chooseNow(); frame++
                            }
                        } }) {
                    @Suppress("UNUSED_EXPRESSION") frame   // redraw on every simulation frame
                    if (sim.size == 0) return@Canvas
                    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textAlign = android.graphics.Paint.Align.CENTER }
                    fun sx(x: Double) = x.toFloat() * scale + off.x
                    fun sy(y: Double) = y.toFloat() * scale + off.y
                    val trailSet = if (sel.isEmpty()) emptySet() else pathTo(sel).toSet()
                    // soft outlines around each open system's group of things
                    val groups = HashMap<String, ArrayList<com.ratchetwrench.app.domain.alpha.SimNode>>()
                    for (nd in sim.nodes) { val cl = sim.clusterOf(nd.id); if (cl != null) groups.getOrPut(cl) { ArrayList() }.add(nd) }
                    for ((cl, ms) in groups) if (ms.size > 3 && cl in byId) {
                        val mx = ms.sumOf { it.x } / ms.size; val my = ms.sumOf { it.y } / ms.size
                        val rr = (ms.maxOf { hypot(it.x - mx, it.y - my) + it.r } + 16).toFloat() * scale
                        val fade = sel.isNotEmpty() && ms.none { it.id in trailSet }
                        drawCircle(colorOf(byId.getValue(cl)).copy(alpha = if (fade) 0.04f else 0.09f), rr, Offset(sx(mx), sy(my)))
                        drawCircle(colorOf(byId.getValue(cl)).copy(alpha = 0.35f), rr, Offset(sx(mx), sy(my)), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 10f))))
                    }
                    // lines: curved (lines between different groups bow out), the selected node's lines and the way back to the vehicle stand out, the rest fade
                    for (e in vEdges) {
                        val a = sim.byId[e.from] ?: continue; val b = sim.byId[e.to] ?: continue
                        val onTrail = e.from in trailSet && e.to in trailSet && (sim.parentOf(e.to) == e.from || sim.parentOf(e.from) == e.to)
                        val strong = (sel.isNotEmpty() && (e.from == sel || e.to == sel)) || onTrail
                        val cross = sim.clusterOf(e.from) != sim.clusterOf(e.to) && e.type != "contains"
                        val dx = b.x - a.x; val dy = b.y - a.y
                        val bend = (if (cross) 0.22 else 0.05) * (if ((e.from + e.to).fold(0) { h, ch -> h * 31 + ch.code } and 1 == 1) 1 else -1)
                        val qx = (a.x + b.x) / 2 - dy * bend; val qy = (a.y + b.y) / 2 + dx * bend
                        val path = androidx.compose.ui.graphics.Path().apply { moveTo(sx(a.x), sy(a.y)); quadraticTo(sx(qx), sy(qy), sx(b.x), sy(b.y)) }
                        drawPath(path, (if (strong) c.ink else c.line2).copy(alpha = if (sel.isNotEmpty() && !strong) 0.22f else 1f),
                            style = Stroke((if (strong) 2.dp else if (e.type == "worked") 1.6.dp else 1.dp).toPx(),
                                pathEffect = if (e.dashed) PathEffect.dashPathEffect(floatArrayOf(10f, 10f)) else if (e.type == "worked") PathEffect.dashPathEffect(floatArrayOf(2f, 12f)) else null))
                        if ("${e.from}>${e.to}>${e.type}" in shownEdges) drawIntoCanvas { cv ->
                            paint.textSize = 9.sp.toPx(); paint.color = c.ink2.toArgb()
                            cv.nativeCanvas.drawText(e.verb, sx((a.x + 2 * qx + b.x) / 4), sy((a.y + 2 * qy + b.y) / 4) - 3.dp.toPx(), paint) }
                    }
                    for (n in vNodes) {
                        val p = sim.byId[n.id] ?: continue
                        val r = max(AlphaGraphSim.NODE_R.getValue(n.kind).toFloat() * scale, 4.dp.toPx())
                        val col = colorOf(n); val isSel = n.id == sel
                        val center = Offset(sx(p.x), sy(p.y))
                        val faded = sel.isNotEmpty() && !isSel && n.id !in near && n.id !in trailSet
                        if (n.kind == "ref" && n.refKind !in PULSE_NAME) { drawCircle(c.l1, r, center); drawCircle(col, r, center, style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f)))) }
                        else { drawCircle(c.l1.copy(alpha = if (faded) 0.45f else 1f), r + 2.dp.toPx(), center); drawCircle(col.copy(alpha = if (faded) 0.45f else 1f), r, center) }
                        if (p.pinned) drawCircle(c.ink, r + 2.dp.toPx(), center, style = Stroke(1.5.dp.toPx()))
                        if (isSel) drawCircle(c.acc, r + 4.dp.toPx(), center, style = Stroke(2.5.dp.toPx()))
                        val count = when (n.kind) { "system" -> out[n.id].orEmpty().count { it.type == "contains" }; "component" -> if (graph.guard.applied) 0 else n.records ?: 0; "provider" -> n.records ?: 0; else -> 0 }
                        val open = n.id in expSys || n.id in expComp || n.id in expProv
                        if (count > 0) drawIntoCanvas { cv -> paint.color = (if (col.luminance() > 0.45f) Color(0xFF04231A) else Color.White).toArgb(); paint.textSize = 10.sp.toPx(); paint.style = android.graphics.Paint.Style.FILL; cv.nativeCanvas.drawText(if (open) "−" else count.toString(), center.x, center.y + 3.5.dp.toPx(), paint) }
                        shownLabels[n.id]?.let { l -> drawIntoCanvas { cv ->
                            paint.textSize = l.size; paint.color = c.ink.toArgb()
                            paint.textAlign = when (l.align) { -1 -> android.graphics.Paint.Align.LEFT; 1 -> android.graphics.Paint.Align.RIGHT; else -> android.graphics.Paint.Align.CENTER }
                            // a halo in the background colour keeps the text readable where it crosses a line
                            paint.style = android.graphics.Paint.Style.STROKE; paint.strokeWidth = 3.dp.toPx(); paint.color = c.l1.toArgb()
                            cv.nativeCanvas.drawText(l.text, center.x + l.dx, center.y + l.dy, paint)
                            paint.style = android.graphics.Paint.Style.FILL; paint.color = c.ink.toArgb()
                            cv.nativeCanvas.drawText(l.text, center.x + l.dx, center.y + l.dy, paint)
                            paint.textAlign = android.graphics.Paint.Align.CENTER } }
                    }
                }
            } else {
                // the same graph as text
                @androidx.compose.runtime.Composable
                fun recordLine(verb: String, r: GNode, withComponent: Boolean) {
                    val prov = out[r.id].orEmpty().firstOrNull { it.type == "doneby" }?.let { byId[it.to]?.label } ?: "—"
                    val comp = if (withComponent) componentOf(r.id)?.label?.let { "$it " } ?: "" else ""
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { nav.navigate("entry/${r.entryId}") }.semantics(mergeDescendants = true) {
                        contentDescription = "$verb $comp${prettyDate(r.date)}. Open the record" }, verticalAlignment = Alignment.CenterVertically) {
                        AText("$verb $comp${prettyDate(r.date)} · " + (r.mileage?.let { "%,d %s".format(it, unit) } ?: "mileage not recorded") + " · done by $prov", c.acc, 12.sp)
                    }
                    out[r.id].orEmpty().filter { it.type == "installed" }.forEach { pe ->
                        val p = byId.getValue(pe.to); val b = out[p.id].orEmpty().firstOrNull { it.type == "madeby" }?.let { byId[it.to]?.label }
                        AText("   installed ${p.label}" + (if (!p.partNumber.isNullOrBlank()) " (${p.partNumber})" else "") + " · " +
                            (when (p.origin) { "oem" -> "OEM"; "aftermarket" -> "aftermarket"; else -> "origin not recorded" }) + (if (b != null) " · made by $b" else ""), c.ink2, 11.5.sp)
                    }
                }
                graph.nodes.filter { it.kind == "system" }.forEach { s ->
                    val cs = out[s.id].orEmpty().filter { it.type == "contains" }.map { byId.getValue(it.to) }
                    AText("${s.label} · ${cs.size} component${if (cs.size == 1) "" else "s"}", c.ink, 13.5.sp, FontWeight.Medium, AlphaFonts.head)
                    cs.forEach { cn ->
                        val open = (cn.id in expComp || expProv.any { p -> recordsOf(p).any { componentOf(it.id)?.id == cn.id } }) && !graph.guard.applied
                        Column(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { if (!graph.guard.applied && (cn.records ?: 0) > 0) flip(cn.id, expComp) { compRaw = it } else selected = cn.id }
                            .semantics(mergeDescendants = true) { contentDescription = "${cn.label}, ${cn.records} records. ${if (open) "Hide" else "Show"} its records" }.padding(start = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            AText("${if (open) "▾" else "▸"} ${cn.label} · ${cn.records} record${if (cn.records == 1) "" else "s"}" + ((cn.parts ?: 0).takeIf { it > 0 }?.let { " · $it installed part${if (it == 1) "" else "s"}" } ?: ""), c.ink, 13.sp)
                        }
                        if (open) Column(Modifier.padding(start = 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            out[cn.id].orEmpty().filter { it.type == "record" }.forEach { e -> recordLine(e.verb, byId.getValue(e.to), false) }
                            out[cn.id].orEmpty().filter { it.type == "ref" }.forEach { e -> val r = byId.getValue(e.to); AText("${e.verb}: ${r.label} · ${r.title}", c.ink3, 11.5.sp) }
                        }
                    }
                }
                val provs = graph.nodes.filter { it.kind == "provider" }
                if (provs.isNotEmpty()) {
                    AText("Work done by · ${provs.size} shop${if (provs.size == 1) "" else "s"} or DIY", c.ink, 13.5.sp, FontWeight.Medium, AlphaFonts.head)
                    provs.forEach { p ->
                        val open = p.id in expProv
                        Column(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { flip(p.id, expProv) { provRaw = it } }.semantics(mergeDescendants = true) {
                            contentDescription = "${p.label}, ${p.records} records. ${if (open) "Hide" else "Show"} all the work done here" }.padding(start = 10.dp)) {
                            AText("${if (open) "▾" else "▸"} ${p.label} · ${p.records} record${if (p.records == 1) "" else "s"}", c.ink, 13.sp)
                        }
                        if (open) Column(Modifier.padding(start = 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            recordsOf(p.id).forEach { r -> inn[r.id].orEmpty().firstOrNull { it.type == "record" }?.let { e -> recordLine(e.verb, r, true) } }
                        }
                    }
                }
            }
            // the details of the selected node, as text
            val n = byId[sel]
            if (n == null) AText("Pick a node to see what it is and what it is connected to.", c.ink3, 12.sp)
            else {
                val outs = out[sel].orEmpty(); val ins = inn[sel].orEmpty()
                AText(if (n.kind == "record") "Record: ${n.label}, ${prettyDate(n.date)}" else "${kindOf(n)}: ${n.label}", c.ink, 14.sp, FontWeight.Medium, AlphaFonts.head)
                when (n.kind) {
                    "vehicle" -> AText("${graph.nodes.count { it.kind == "system" }} systems and ${graph.nodes.count { it.kind == "component" }} components in view. Tap a system to open it.", c.ink2, 12.sp)
                    "system" -> AText("Components: " + outs.filter { it.type == "contains" }.joinToString(", ") { byId.getValue(it.to).let { x -> "${x.label} (${x.records})" } }, c.ink2, 12.sp)
                    "component" -> {
                        AText("${n.records} record${if (n.records == 1) "" else "s"} in view · ${n.parts} installed part${if (n.parts == 1) "" else "s"}", c.ink2, 12.sp)
                        outs.filter { it.type == "record" }.forEach { e -> val r = byId.getValue(e.to)
                            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { nav.navigate("entry/${r.entryId}") }.semantics(mergeDescendants = true) { contentDescription = "${e.verb} ${prettyDate(r.date)}. Open the record" }, verticalAlignment = Alignment.CenterVertically) {
                                AText("${e.verb} ${prettyDate(r.date)} · " + (r.mileage?.let { "%,d %s".format(it, unit) } ?: "mileage not recorded"), c.acc, 12.sp) } }
                        outs.filter { it.type == "ref" }.forEach { e -> val r = byId.getValue(e.to); AText("${e.verb}: ${r.label} · ${r.title}", c.ink3, 11.5.sp) }
                        if (graph.guard.applied) AText("Records are hidden because this history is large; narrow the time range or the system to see them.", c.ink3, 11.5.sp)
                    }
                    "record" -> {
                        AText("${n.rkind} · " + (n.mileage?.let { "%,d %s".format(it, unit) } ?: "mileage not recorded") + " · " + (n.cents?.let { money(it, currency) } ?: "no cost entered"), c.ink2, 12.sp)
                        ins.firstOrNull { it.type == "record" }?.let { AText("${it.verb} ${byId.getValue(it.from).label}", c.ink2, 12.sp) }
                        outs.firstOrNull { it.type == "doneby" }?.let { AText("Done by ${byId.getValue(it.to).label}", c.ink2, 12.sp) }
                        outs.filter { it.type == "installed" }.forEach { AText("Installed ${byId.getValue(it.to).label}", c.ink2, 12.sp) }
                        outs.filter { it.type == "change" }.forEach { AText("Since this service: ${byId.getValue(it.to).key} ${it.verb}", c.ink, 12.sp, FontWeight.Medium) }
                        Row(Modifier.heightIn(min = 44.dp).clickable { nav.navigate("entry/${n.entryId}") }, verticalAlignment = Alignment.CenterVertically) { AText("Open the record", c.acc, 12.5.sp) }
                    }
                    "part" -> {
                        AText((when (n.origin) { "oem" -> "OEM"; "aftermarket" -> "aftermarket"; else -> "origin not recorded" }) + " · qty ${n.quantity} · " + (n.unitCents?.let { money(it * (n.quantity ?: 1), currency) } ?: "cost not entered"), c.ink2, 12.sp)
                        val b = outs.firstOrNull { it.type == "madeby" }
                        AText((if (!n.partNumber.isNullOrBlank()) n.partNumber else "no part number") + (if (b != null) " · made by ${byId.getValue(b.to).label}" else " · brand not entered"), c.ink2, 12.sp)
                    }
                    "brand" -> { AText("${ins.size} installed part${if (ins.size == 1) "" else "s"}", c.ink2, 12.sp); if (n.variants.orEmpty().isNotEmpty()) AText("also written ${n.variants!!.joinToString(", ")}", c.ink3, 11.5.sp) }
                    "provider" -> {
                        val bySystem = recordsOf(sel).groupingBy { componentOf(it.id)?.system ?: "Other" }.eachCount()
                        AText("${n.records} record${if (n.records == 1) "" else "s"}" + (if (n.variants.orEmpty().isNotEmpty()) " · also written ${n.variants!!.joinToString(", ")}" else ""), c.ink2, 12.sp)
                        AText("Work in: " + bySystem.entries.joinToString(", ") { "${it.key} (${it.value})" }, c.ink2, 12.sp)
                        AText(if (sel in expProv) "Tap the shop again to hide where it worked." else "Tap the shop again to draw lines to every component it worked on.", c.ink3, 11.5.sp)
                    }
                    "ref" -> if (n.refKind in PULSE_NAME) {
                        AText(n.title.orEmpty(), c.ink, 12.sp)
                        AText(n.source.orEmpty(), c.ink3, 11.5.sp)
                        ins.filter { it.type == "change" }.forEach { e -> val r = byId.getValue(e.from)
                            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { nav.navigate("entry/${r.entryId}") }.semantics(mergeDescendants = true) { contentDescription = "${r.label} ${prettyDate(r.date)}: ${e.verb}. Open the record" }, verticalAlignment = Alignment.CenterVertically) {
                                AText("${r.label}, ${prettyDate(r.date)}: ${e.verb}", c.acc, 12.sp) } }
                    } else {
                        AText("Compatible (not verified), not proof anything was installed.", c.ink, 12.sp, FontWeight.Medium)
                        AText("${n.title} · " + (if (n.refKind == "saved") "saved on the Parts tab" else catalog.spec_sources[n.source] ?: n.source.orEmpty()), c.ink2, 12.sp)
                        if (n.matchesInstalled != null) AText("Equals the number of an installed part.", c.acc, 12.sp)
                    }
                }
            }
        }
    }
}
