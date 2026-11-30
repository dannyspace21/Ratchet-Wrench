// AlphaTimeline.kt — Alpha phase 2b (issue #16): every record on one time axis, one lane per system, coloured by kind, on the phone.
// The lanes and dots come from AlphaCalc2.timeline (tested against catalog/alpha_phase2_tests.json, shared with the web app).  The time range
// is the filter chips'.  Mileage is shown exactly as recorded and never estimated ("mileage not recorded").  The chart scrolls sideways and
// opens at the newest records; the "Records behind these numbers" list above is the same data as text for screen readers.
package com.ratchetwrench.app.ui.screens.alpha

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.domain.Catalog
import com.ratchetwrench.app.domain.CatalogData
import com.ratchetwrench.app.domain.Kinds
import com.ratchetwrench.app.domain.alpha.AlphaCalc2
import com.ratchetwrench.app.ui.money
import com.ratchetwrench.app.ui.prettyDate
import java.time.LocalDate

private class Dot(val x: Float, val y: Float, val kind: String, val ids: List<String>)

/** Dots in pixels; dots in one lane closer than 10dp share one (it shows how many records it stands for). */
private fun layout(t: com.ratchetwrench.app.domain.alpha.Timeline, widthPx: Float, d: Density): List<Dot> {
    if (t.start == null || t.end == null) return emptyList()
    val padL = with(d) { 132.dp.toPx() }; val padR = with(d) { 16.dp.toPx() }; val padT = with(d) { 10.dp.toPx() }; val lane = with(d) { 40.dp.toPx() }
    val d0 = LocalDate.parse(t.start).toEpochDay(); val d1 = maxOf(LocalDate.parse(t.end!!).toEpochDay(), d0 + 1)
    val gap = with(d) { 10.dp.toPx() }
    val out = ArrayList<Dot>()
    t.lanes.forEachIndexed { li, l ->
        var cur: MutableList<com.ratchetwrench.app.domain.alpha.TimelinePoint>? = null; var cx = 0f
        fun flush() { cur?.let { g -> out.add(Dot(cx, padT + li * lane + lane / 2, g[0].kind, g.map { it.id })) }; cur = null }
        for (p in l.points) {
            val px = padL + (LocalDate.parse(p.date).toEpochDay() - d0).toFloat() / (d1 - d0) * (widthPx - padL - padR)
            if (cur != null && px - cx < gap) cur!!.add(p) else { flush(); cur = mutableListOf(p); cx = px }
        }
        flush()
    }
    return out
}

fun LazyListScope.timelineItem(
    nav: NavHostController, c: AlphaColors, list: List<Entry>, all: List<Entry>, catalog: CatalogData, range: String, today: LocalDate, unit: String, currency: String,
) {
    item {
        val ctx = LocalContext.current
        val t = AlphaCalc2.timeline(list, catalog, range, today)
        val byId = all.associateBy { it.id }
        var selected by rememberSaveable { mutableStateOf(ArrayList<String>()) }
        val ids = selected.filter { id -> list.any { it.id == id } }
        fun nameOf(e: Entry) = e.custom_type.ifBlank { Catalog.typeLabel(ctx, e.type_key) }
        AlphaCard(c) {
            AText("Timeline", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
            AText(if (t.lanes.isEmpty()) "" else "${list.size} record${if (list.size == 1) "" else "s"} in ${t.lanes.size} system${if (t.lanes.size == 1) "" else "s"} · lanes by system, color is the kind · mileage is shown only where recorded", c.ink3, 11.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Kinds.ORDER.forEach { k ->
                    Row(Modifier.heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        androidx.compose.foundation.layout.Box(Modifier.width(9.dp).height(9.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.kind(k)))
                        AText(Kinds.label(k), c.ink2, 12.sp)
                    }
                }
            }
            if (t.lanes.isEmpty()) { AText("Nothing matches these filters.", c.ink3, 13.sp); return@AlphaCard }
            val scroll = rememberScrollState()
            var placed by remember { mutableStateOf(false) }
            LaunchedEffect(scroll.maxValue) { if (!placed && scroll.maxValue > 0) { scroll.scrollTo(scroll.maxValue); placed = true } }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val w = maxOf(maxWidth, 640.dp)
                val h = (10 + t.lanes.size * 40 + 28).dp
                val desc = "Timeline: ${list.size} records in ${t.lanes.size} systems. Touch a dot to see its records below. The records list above has the same information as text."
                Canvas(Modifier.horizontalScroll(scroll).width(w).height(h).semantics { contentDescription = desc }.pointerInput(t, w) {
                    detectTapGestures { o ->
                        val dots = layout(t, size.width.toFloat(), this)
                        val hit = dots.minByOrNull { (it.x - o.x) * (it.x - o.x) + (it.y - o.y) * (it.y - o.y) }
                        if (hit != null && Math.hypot((hit.x - o.x).toDouble(), (hit.y - o.y).toDouble()) < 24.dp.toPx()) selected = ArrayList(hit.ids)
                    }
                }) {
                    val padL = 132.dp.toPx(); val padR = 16.dp.toPx(); val padT = 10.dp.toPx(); val lane = 40.dp.toPx()
                    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 12.sp.toPx() }
                    fun label(s: String, x: Float, y: Float, color: androidx.compose.ui.graphics.Color, align: android.graphics.Paint.Align) =
                        drawIntoCanvas { cv -> paint.color = color.toArgb(); paint.textAlign = align; cv.nativeCanvas.drawText(s, x, y, paint) }
                    val d0 = LocalDate.parse(t.start!!).toEpochDay(); val d1 = maxOf(LocalDate.parse(t.end!!).toEpochDay(), d0 + 1)
                    val y0 = t.start.take(4).toInt(); val y1 = t.end!!.take(4).toInt()
                    val step = maxOf(1, Math.ceil((y1 - y0 + 1) / maxOf(2.0, Math.floor((size.width - padL - padR) / 70.dp.toPx().toDouble()))).toInt())
                    var y = y0
                    while (y <= y1) {
                        val day = LocalDate.of(y, 1, 1).toEpochDay()
                        val x = if (day < d0) padL else padL + (day - d0).toFloat() / (d1 - d0) * (size.width - padL - padR)
                        drawLine(c.ink3.copy(alpha = 0.18f), Offset(x, padT), Offset(x, size.height - 24.dp.toPx()), strokeWidth = 1f)
                        label(y.toString(), x, size.height - 6.dp.toPx(), c.ink3, android.graphics.Paint.Align.CENTER)
                        y += step
                    }
                    t.lanes.forEachIndexed { li, l ->
                        val cy = padT + li * lane + lane / 2
                        drawLine(c.ink3.copy(alpha = 0.18f), Offset(padL, cy), Offset(size.width - padR, cy), strokeWidth = 1f)
                        label(if (l.system.length > 18) l.system.take(17) + "…" else l.system, padL - 10.dp.toPx(), cy + 4.dp.toPx(), c.ink2, android.graphics.Paint.Align.RIGHT)
                    }
                    layout(t, size.width, this).forEach { dot ->
                        val on = ids.isNotEmpty() && ids.size == dot.ids.size && ids.containsAll(dot.ids)
                        val r = (if (dot.ids.size > 1) 8.dp else 6.dp).toPx()
                        drawCircle(c.l1, r + 2.dp.toPx(), Offset(dot.x, dot.y))
                        drawCircle(c.kind(dot.kind), r, Offset(dot.x, dot.y))
                        if (on) drawCircle(c.acc, r + 2.dp.toPx(), Offset(dot.x, dot.y), style = Stroke(2.5.dp.toPx()))
                        if (dot.ids.size > 1) label(dot.ids.size.toString(), dot.x, dot.y + 4.dp.toPx(), androidx.compose.ui.graphics.Color.White, android.graphics.Paint.Align.CENTER)
                    }
                }
            }
            if (ids.isEmpty()) AText("Touch a dot to see the record behind it.", c.ink3, 12.sp)
            else {
                AText("${ids.size} record${if (ids.size == 1) "" else "s"} selected", c.ink3, 11.sp)
                ids.mapNotNull { byId[it] }.forEach { e ->
                    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { nav.navigate("entry/${e.id}") }.semantics(mergeDescendants = true) {
                        contentDescription = "${prettyDate(e.date)}, ${nameOf(e)}, ${Kinds.label(e.kind)}. Open the record" }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        AText("${prettyDate(e.date)} · ${nameOf(e)} · ${Kinds.label(e.kind)}", c.acc, 13.sp)
                        AText((e.mileage?.let { "%,d %s".format(it, unit) } ?: "mileage not recorded") + " · " + (e.cost_cents?.let { money(it, currency) } ?: "no cost"), c.ink2, 12.sp)
                    }
                }
            }
        }
    }
}
