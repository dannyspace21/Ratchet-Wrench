// AlphaGraph.kt — Alpha phase 4 (issue #16): the vehicle knowledge graph on the phone.  One picture of the car as connected facts: systems,
// components, the records that serviced them, installed parts, brands and who did the work.  Every line comes from something you saved
// (AlphaCalc4, tested against catalog/alpha_phase4_tests.json, shared with the web app); a part that only might fit is drawn dashed and called
// "compatible (not verified)", and a record only "replaced" something when a part was listed on it.  Records start collapsed under their
// component (tap a component to open it).  The same graph is always available as a text list, and every node's details are text.
// The picture is the same small built-in force layout as the web app (AlphaGraphLayout): the same picture on every visit.
package com.ratchetwrench.app.ui.screens.alpha

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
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
import com.ratchetwrench.app.domain.alpha.AlphaGraphLayout
import com.ratchetwrench.app.domain.alpha.GEdge
import com.ratchetwrench.app.domain.alpha.GNode
import com.ratchetwrench.app.domain.alpha.LEdge
import com.ratchetwrench.app.domain.alpha.LNode
import com.ratchetwrench.app.domain.alpha.LBounds
import com.ratchetwrench.app.domain.alpha.Pt
import com.ratchetwrench.app.ui.money
import com.ratchetwrench.app.ui.prettyDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

private val KIND_NAME = mapOf("vehicle" to "Vehicle", "system" to "System", "component" to "Component", "record" to "Record", "part" to "Installed part",
    "brand" to "Brand", "provider" to "Provider", "ref" to "Compatible or reference")

private fun clip(t: String, n: Int) = if (t.length > n) t.take(n - 1) + "…" else t

fun LazyListScope.graphItem(
    nav: NavHostController, c: AlphaColors, list: List<Entry>, entryParts: List<EntryPart>, saved: List<Part>, specs: List<Spec>, catalog: CatalogData,
    system: String, vehicleLabel: String, unit: String, currency: String,
) {
    item {
        val view = AlphaCalc3.partsView(list, entryParts, saved, specs, catalog, system)
        val graph = AlphaCalc4.buildGraph(list, view, vehicleLabel, catalog)
        val byId = graph.nodes.associateBy { it.id }
        val out = graph.edges.groupBy { it.from }; val inn = graph.edges.groupBy { it.to }
        var mode by rememberSaveable { mutableStateOf("picture") }
        var expandedRaw by rememberSaveable { mutableStateOf(ArrayList<String>()) }
        var selected by rememberSaveable { mutableStateOf("") }
        val expanded = expandedRaw.filter { it in byId }.toSet()
        val sel = selected.takeIf { it in byId } ?: ""
        fun toggle(id: String) { expandedRaw = ArrayList(if (id in expanded) expanded - id else expanded + id); selected = id }
        fun pick(id: String) { val n = byId[id]; if (n != null && n.kind == "component" && (n.records ?: 0) > 0 && !graph.guard.applied) toggle(id) else selected = id }

        // what is on screen: the structure always; records and what hangs on them only under an opened component
        val shown = HashSet<String>(graph.nodes.filter { it.kind in setOf("vehicle", "system", "component", "ref") }.map { it.id })
        for (cid in expanded) for (e in out[cid].orEmpty()) if (e.type == "record") {
            shown.add(e.to)
            for (f in out[e.to].orEmpty()) { shown.add(f.to); for (g in out[f.to].orEmpty()) shown.add(g.to) }
        }
        val vNodes = graph.nodes.filter { it.id in shown }; val vEdges = graph.edges.filter { it.from in shown && it.to in shown }
        val key = vNodes.joinToString("|") { it.id }

        var positions by remember { mutableStateOf<Map<String, Pt>>(emptyMap()) }
        var bounds by remember { mutableStateOf<LBounds?>(null) }
        var laidKey by remember { mutableStateOf("") }
        var size by remember { mutableStateOf(IntSize.Zero) }
        var scale by remember { mutableStateOf(1f) }
        var off by remember { mutableStateOf(Offset.Zero) }
        var fitted by remember { mutableStateOf(false) }

        fun fit(b: LBounds, s: IntSize) {
            if (s.width == 0) return
            val bw = (b.maxX - b.minX + 120).toFloat(); val bh = (b.maxY - b.minY + 100).toFloat()
            val k = min(min(s.width / bw, s.height / bh), 1.6f)
            scale = k; off = Offset(s.width / 2f - ((b.minX + b.maxX) / 2).toFloat() * k, s.height / 2f - ((b.minY + b.maxY) / 2).toFloat() * k)
        }
        // lay out again only when the set of things on screen changed (opening a component), off the main thread
        LaunchedEffect(key) {
            if (key == laidKey || vNodes.size < 2) return@LaunchedEffect
            val prev = positions
            val res = withContext(Dispatchers.Default) { AlphaGraphLayout.layout(vNodes.map { LNode(it.id, it.kind) }, vEdges.map { LEdge(it.from, it.to, it.type) }, prev, steps = if (prev.isNotEmpty()) 140 else 260) }
            positions = res.pos; bounds = res.bounds; laidKey = key
            val offScreen = size.width > 0 && res.pos.values.any { p -> val x = p.x.toFloat() * scale + off.x; val y = p.y.toFloat() * scale + off.y; x < 16 || x > size.width - 16 || y < 16 || y > size.height - 16 }
            if (!fitted || offScreen) { fit(res.bounds, size); fitted = size.width > 0 }
        }
        LaunchedEffect(size) { if (!fitted && size.width > 0) bounds?.let { fit(it, size); fitted = true } }

        val dark = c.l0.luminance() < 0.4f
        val sysColor = if (dark) Color(0xFF8AA0BE) else Color(0xFF5A6B86)
        val oemColor = if (dark) Color(0xFF4ADE80) else Color(0xFF16A34A)
        val aftColor = if (dark) Color(0xFFFB923C) else Color(0xFFEA580C)
        val brandColor = if (dark) Color(0xFFA78BFA) else Color(0xFF7C3AED)
        val provColor = if (dark) Color(0xFF94A3B8) else Color(0xFF64748B)
        fun colorOf(n: GNode): Color = when (n.kind) {
            "vehicle" -> c.acc; "system" -> sysColor; "component" -> c.maint
            "record" -> c.kind(n.rkind ?: "maintenance")
            "part" -> when (n.origin) { "oem" -> oemColor; "aftermarket" -> aftColor; else -> c.ink3 }
            "brand", "ref" -> brandColor; else -> provColor
        }

        AlphaCard(c) {
            AText("Knowledge graph", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
            val records = graph.nodes.count { it.kind == "record" }
            AText(if (graph.nodes.size < 2) "" else "${graph.nodes.count { it.kind == "component" }} components · " +
                (if (graph.guard.applied) "${graph.guard.total} things in all" else "$records record${if (records == 1) "" else "s"} in view") + " · every line comes from something you saved", c.ink3, 11.sp)
            if (graph.nodes.size < 2) { AText("Nothing matches these filters.", c.ink2, 13.sp); return@AlphaCard }
            AText(if (graph.guard.applied) "This history is large (${graph.guard.total} things), so the graph shows systems and components only. Narrow the time range or the system and the records come back."
                else "Tap a component to open its records. Dashed lines are compatible part numbers and specs: not verified, and not proof anything was installed.", c.ink3, 11.5.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(c, "Picture", mode == "picture") { mode = "picture" }
                Chip(c, "List", mode == "list") { mode = "list" }
                if (mode == "picture") {
                    Chip(c, "Zoom out", false) { scale = max(0.3f, scale / 1.25f) }
                    Chip(c, "Zoom in", false) { scale = min(4f, scale * 1.25f) }
                    Chip(c, "Fit", false) { bounds?.let { fit(it, size) } }
                }
            }
            if (mode == "picture") {
                val near = if (sel.isEmpty()) emptySet() else (out[sel].orEmpty().map { it.to } + inn[sel].orEmpty().map { it.from }).toSet()
                val desc = "Knowledge graph picture: ${graph.nodes.count { it.kind == "system" }} systems, ${graph.nodes.count { it.kind == "component" }} components. " +
                    "Drag to move, pinch to zoom, tap a node for its details. The List view has the same information as text."
                Canvas(Modifier.fillMaxWidth().height(380.dp).onSizeChanged { size = it }.semantics { contentDescription = desc }
                    .pointerInput(Unit) { detectTransformGestures { centroid, pan, zoom, _ ->
                        val ns = (scale * zoom).coerceIn(0.3f, 4f); val f = ns / scale
                        off = Offset((off.x - centroid.x) * f + centroid.x + pan.x, (off.y - centroid.y) * f + centroid.y + pan.y); scale = ns } }
                    .pointerInput(positions, scale, off, key) {
                        detectTapGestures { o ->
                            val hit = vNodes.mapNotNull { n -> positions[n.id]?.let { p -> n to hypot(p.x.toFloat() * scale + off.x - o.x, p.y.toFloat() * scale + off.y - o.y) } }.minByOrNull { it.second }
                            if (hit != null && hit.second < 26.dp.toPx()) pick(hit.first.id)
                        } }) {
                    if (positions.isEmpty()) return@Canvas
                    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textAlign = android.graphics.Paint.Align.CENTER }
                    fun sx(p: Pt) = p.x.toFloat() * scale + off.x
                    fun sy(p: Pt) = p.y.toFloat() * scale + off.y
                    for (e in vEdges) {
                        val a = positions[e.from] ?: continue; val b = positions[e.to] ?: continue
                        val hot = sel.isNotEmpty() && (e.from == sel || e.to == sel)
                        drawLine(if (hot) c.ink else c.line2, Offset(sx(a), sy(a)), Offset(sx(b), sy(b)), strokeWidth = (if (hot) 2.dp else 1.dp).toPx(),
                            pathEffect = if (e.dashed) PathEffect.dashPathEffect(floatArrayOf(10f, 10f)) else null)
                        if (hot) drawIntoCanvas { cv -> paint.color = c.ink2.toArgb(); paint.textSize = 9.sp.toPx(); cv.nativeCanvas.drawText(e.verb, (sx(a) + sx(b)) / 2, (sy(a) + sy(b)) / 2 - 3.dp.toPx(), paint) }
                    }
                    for (n in vNodes) {
                        val p = positions[n.id] ?: continue
                        val r = max(AlphaGraphLayout.NODE_R.getValue(n.kind).toFloat() * scale, 4.dp.toPx())
                        val col = colorOf(n); val isSel = n.id == sel
                        if (n.kind == "ref") { drawCircle(c.l1, r, Offset(sx(p), sy(p))); drawCircle(col, r, Offset(sx(p), sy(p)), style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f)))) }
                        else { drawCircle(c.l1, r + 2.dp.toPx(), Offset(sx(p), sy(p))); drawCircle(col, r, Offset(sx(p), sy(p))) }
                        if (isSel) drawCircle(c.acc, r + 4.dp.toPx(), Offset(sx(p), sy(p)), style = Stroke(2.5.dp.toPx()))
                        if (n.kind == "component" && (n.records ?: 0) > 0 && !graph.guard.applied) drawIntoCanvas { cv ->
                            paint.color = Color(0xFF04231A).toArgb(); paint.textSize = 10.sp.toPx(); cv.nativeCanvas.drawText(if (n.id in expanded) "−" else n.records.toString(), sx(p), sy(p) + 3.5.dp.toPx(), paint) }
                        if (n.kind in setOf("vehicle", "system", "component") || isSel || n.id in near) drawIntoCanvas { cv ->
                            paint.color = c.ink.toArgb(); paint.textSize = (if (n.kind == "vehicle") 12.sp else 10.5.sp).toPx(); cv.nativeCanvas.drawText(clip(n.label, 24), sx(p), sy(p) + r + 13.dp.toPx(), paint) }
                    }
                }
            } else {
                // the same graph as text
                graph.nodes.filter { it.kind == "system" }.forEach { s ->
                    val comps = out[s.id].orEmpty().map { byId.getValue(it.to) }
                    AText("${s.label} · ${comps.size} component${if (comps.size == 1) "" else "s"}", c.ink, 13.5.sp, FontWeight.Medium, AlphaFonts.head)
                    comps.forEach { cn ->
                        val open = cn.id in expanded && !graph.guard.applied
                        Column(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { if (!graph.guard.applied && (cn.records ?: 0) > 0) toggle(cn.id) else selected = cn.id }
                            .semantics(mergeDescendants = true) { contentDescription = "${cn.label}, ${cn.records} records. ${if (open) "Hide" else "Show"} its records" }.padding(start = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            AText("${if (open) "▾" else "▸"} ${cn.label} · ${cn.records} record${if (cn.records == 1) "" else "s"}" + ((cn.parts ?: 0).takeIf { it > 0 }?.let { " · $it installed part${if (it == 1) "" else "s"}" } ?: ""), c.ink, 13.sp)
                        }
                        if (open) Column(Modifier.padding(start = 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            out[cn.id].orEmpty().filter { it.type == "record" }.forEach { e ->
                                val r = byId.getValue(e.to); val prov = out[r.id].orEmpty().firstOrNull { it.type == "doneby" }?.let { byId[it.to]?.label } ?: "—"
                                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { nav.navigate("entry/${r.entryId}") }.semantics(mergeDescendants = true) {
                                    contentDescription = "${e.verb} ${prettyDate(r.date)}. Open the record" }, verticalAlignment = Alignment.CenterVertically) {
                                    AText("${e.verb} ${prettyDate(r.date)} · " + (r.mileage?.let { "%,d %s".format(it, unit) } ?: "mileage not recorded") + " · done by $prov", c.acc, 12.sp)
                                }
                                out[r.id].orEmpty().filter { it.type == "installed" }.forEach { pe ->
                                    val p = byId.getValue(pe.to); val b = out[p.id].orEmpty().firstOrNull { it.type == "madeby" }?.let { byId[it.to]?.label }
                                    AText("   installed ${p.label}" + (if (!p.partNumber.isNullOrBlank()) " (${p.partNumber})" else "") + " · " +
                                        (when (p.origin) { "oem" -> "OEM"; "aftermarket" -> "aftermarket"; else -> "origin not recorded" }) + (if (b != null) " · made by $b" else ""), c.ink2, 11.5.sp)
                                }
                            }
                            out[cn.id].orEmpty().filter { it.type == "ref" }.forEach { e -> val r = byId.getValue(e.to); AText("${e.verb}: ${r.label} · ${r.title}", c.ink3, 11.5.sp) }
                        }
                    }
                }
            }
            // the details of the selected node, as text
            val n = byId[sel]
            if (n == null) AText("Pick a node to see what it is and what it is connected to.", c.ink3, 12.sp)
            else {
                val outs = out[sel].orEmpty(); val ins = inn[sel].orEmpty()
                AText("${KIND_NAME.getValue(n.kind)}: ${n.label}", c.ink, 14.sp, FontWeight.Medium, AlphaFonts.head)
                when (n.kind) {
                    "vehicle" -> AText("${graph.nodes.count { it.kind == "system" }} systems and ${graph.nodes.count { it.kind == "component" }} components in view.", c.ink2, 12.sp)
                    "system" -> AText("Contains: " + outs.joinToString(", ") { byId.getValue(it.to).label }, c.ink2, 12.sp)
                    "component" -> {
                        AText("${n.records} record${if (n.records == 1) "" else "s"} in view · ${n.parts} installed part${if (n.parts == 1) "" else "s"}", c.ink2, 12.sp)
                        outs.filter { it.type == "record" }.forEach { e -> val r = byId.getValue(e.to)
                            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { nav.navigate("entry/${r.entryId}") }.semantics(mergeDescendants = true) { contentDescription = "${e.verb} ${prettyDate(r.date)}. Open the record" }, verticalAlignment = Alignment.CenterVertically) {
                                AText("${e.verb} ${prettyDate(r.date)} · " + (r.mileage?.let { "%,d %s".format(it, unit) } ?: "mileage not recorded"), c.acc, 12.sp) } }
                        outs.filter { it.type == "ref" }.forEach { e -> val r = byId.getValue(e.to); AText("${e.verb}: ${r.label} · ${r.title}", c.ink3, 11.5.sp) }
                        if (graph.guard.applied) AText("Records are hidden because this history is large; narrow the time range or the system to see them.", c.ink3, 11.5.sp)
                    }
                    "record" -> {
                        AText("${n.rkind} · ${prettyDate(n.date)} · " + (n.mileage?.let { "%,d %s".format(it, unit) } ?: "mileage not recorded") + " · " + (n.cents?.let { money(it, currency) } ?: "no cost entered"), c.ink2, 12.sp)
                        ins.firstOrNull { it.type == "record" }?.let { AText("${it.verb} ${byId.getValue(it.from).label}", c.ink2, 12.sp) }
                        outs.firstOrNull { it.type == "doneby" }?.let { AText("Done by ${byId.getValue(it.to).label}", c.ink2, 12.sp) }
                        outs.filter { it.type == "installed" }.forEach { AText("Installed ${byId.getValue(it.to).label}", c.ink2, 12.sp) }
                        Row(Modifier.heightIn(min = 44.dp).clickable { nav.navigate("entry/${n.entryId}") }, verticalAlignment = Alignment.CenterVertically) { AText("Open the record", c.acc, 12.5.sp) }
                    }
                    "part" -> {
                        AText((when (n.origin) { "oem" -> "OEM"; "aftermarket" -> "aftermarket"; else -> "origin not recorded" }) + " · qty ${n.quantity} · " + (n.unitCents?.let { money(it * (n.quantity ?: 1), currency) } ?: "cost not entered"), c.ink2, 12.sp)
                        val b = outs.firstOrNull { it.type == "madeby" }
                        AText((if (!n.partNumber.isNullOrBlank()) n.partNumber else "no part number") + (if (b != null) " · made by ${byId.getValue(b.to).label}" else " · brand not entered"), c.ink2, 12.sp)
                    }
                    "brand" -> { AText("${ins.size} installed part${if (ins.size == 1) "" else "s"}", c.ink2, 12.sp); if (n.variants.orEmpty().isNotEmpty()) AText("also written ${n.variants!!.joinToString(", ")}", c.ink3, 11.5.sp) }
                    "provider" -> { AText("${n.records} record${if (n.records == 1) "" else "s"}", c.ink2, 12.sp); if (n.variants.orEmpty().isNotEmpty()) AText("also written ${n.variants!!.joinToString(", ")}", c.ink3, 11.5.sp) }
                    "ref" -> {
                        AText("Compatible (not verified), not proof anything was installed.", c.ink, 12.sp, FontWeight.Medium)
                        AText("${n.title} · " + (if (n.refKind == "saved") "saved on the Parts tab" else catalog.spec_sources[n.source] ?: n.source.orEmpty()), c.ink2, 12.sp)
                        if (n.matchesInstalled != null) AText("Equals the number of an installed part.", c.acc, 12.sp)
                    }
                }
            }
        }
    }
}
