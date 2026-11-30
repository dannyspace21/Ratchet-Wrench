// AlphaMaint.kt — Alpha phase 2a (issue #16): Maintenance intelligence, Components and recurring repairs on the phone.
// Every figure comes from AlphaCalc2 (tested against catalog/alpha_phase2_tests.json, shared with the web app).
// Wording for gaps: "needs two records" · "needs two mileages" · "not enough history" · "no reminder set".
package com.ratchetwrench.app.ui.screens.alpha

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.onFocusEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.toSize
import kotlin.math.hypot
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.Reminder
import com.ratchetwrench.app.domain.CatalogData
import com.ratchetwrench.app.domain.alpha.AlphaCalc2
import com.ratchetwrench.app.domain.alpha.ComponentRow
import com.ratchetwrench.app.domain.alpha.RepairWindow
import com.ratchetwrench.app.ui.money
import com.ratchetwrench.app.ui.prettyDate

private fun tenths(t: Int) = "${t / 10}.${t % 10} mo"
private fun tenth1(t: Int) = "${t / 10}.${t % 10}"
private fun signed(p: Int) = (if (p > 0) "+" else if (p < 0) "−" else "") + Math.abs(p) + "%"
private fun commas(n: Int) = "%,d".format(n)

/** The worst of a component's miles and months comparisons, as a short phrase (or null when there is nothing to compare). */
private fun pillOf(r: ComponentRow): Pair<Boolean, String>? {
    if (r.reminder.state != "set") return null
    val s = listOfNotNull(r.reminder.milesCompare?.status, r.reminder.monthsCompare?.status)
    if (s.isEmpty()) return null
    return if ("long" in s) true to "ran long" else if ("early" in s) false to "earlier than planned" else false to "on schedule"
}

@Composable
private fun Pill(c: AlphaColors, text: String, warn: Boolean) {
    androidx.compose.foundation.layout.Box(Modifier.padding(0.dp).then(Modifier)) {
        AText(text, if (warn) c.warn else c.ink3, 11.sp, family = AlphaFonts.mono, modifier = Modifier
            .then(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)))
    }
}

/**
 * The gaps between records as dots on one scale, with the reminder's interval (dashed) and the median (solid).
 * Touching the chart shows WHERE your finger is (a ring and a thin line) and which dot it is closest to; lifting the finger on a dot selects it
 * (its date and value appear below, with an "Open the record" button), and lifting it on empty space selects nothing (issue #36).
 */
@Composable
private fun GapPlot(c: AlphaColors, row: ComponentRow, unit: String, nav: NavHostController, dateOf: (String) -> String, dateLong: (String) -> String) {
    val useMiles = row.gaps.any { it.miles != null && !it.typo }
    val pts = row.gaps.filter { if (useMiles) it.miles != null && !it.typo else true }.map { it to (if (useMiles) it.miles!! else it.months) }
    val rem: Int? = if (row.reminder.state == "set") (if (useMiles) row.reminder.intervalMiles else row.reminder.intervalMonths?.let { it * 10 }) else null
    val med = if (useMiles) row.miles.median else row.months.median
    val lo = (pts.map { it.second } + listOfNotNull(rem)).min(); val hi = (pts.map { it.second } + listOfNotNull(rem)).max()
    val pad = maxOf((hi - lo) * 0.2, hi * 0.05, 1.0)
    val y0 = maxOf(0.0, lo - pad); val y1 = hi + pad
    val desc = "${row.label}: gaps between records" + (med?.let { ", typical " + if (useMiles) "${commas(it)} $unit" else tenths(it) } ?: "")
    fun fmt(v: Double) = if (useMiles) commas(Math.round(v).toInt()) else tenth1(Math.round(v).toInt())
    var touch by remember { mutableStateOf<Offset?>(null) }
    var picked by remember(row.key, pts.size) { mutableStateOf<Int?>(null) }
    // where each dot is, in pixels, for a canvas of this size
    fun dotAt(i: Int, size: androidx.compose.ui.geometry.Size, d: androidx.compose.ui.unit.Density): Offset = with(d) {
        val padL = 52.dp.toPx(); val padR = 28.dp.toPx(); val padT = 14.dp.toPx(); val padB = 24.dp.toPx()
        val w = size.width - padL - padR; val h = size.height - padT - padB
        Offset(padL + if (pts.size < 2) w / 2 else i * w / (pts.size - 1), (padT + h * (1 - (pts[i].second - y0) / (y1 - y0))).toFloat())
    }
    fun nearest(o: Offset, size: androidx.compose.ui.geometry.Size, d: androidx.compose.ui.unit.Density): Pair<Int, Float>? =
        pts.indices.map { it to hypot(dotAt(it, size, d).x - o.x, dotAt(it, size, d).y - o.y) }.minByOrNull { it.second }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(150.dp).clipToBounds().semantics { contentDescription = desc }.pointerInput(pts) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                touch = down.position
                while (true) {
                    val ch = awaitPointerEvent().changes.first()
                    ch.consume()           // the chart owns the touch while it is held, so the page does not scroll up or down under the finger
                    if (!ch.pressed) break
                    touch = ch.position
                }
                val t = touch
                val hit = t?.let { nearest(it, size.toSize(), this) }
                // lifting the finger on (or very close to) a dot selects it; on empty space it selects nothing
                picked = if (hit != null && hit.second < 22.dp.toPx()) hit.first else null
                touch = null
            }
        }) {
            val padL = 52.dp.toPx(); val padR = 28.dp.toPx(); val padT = 14.dp.toPx(); val padB = 24.dp.toPx()
            val w = size.width - padL - padR; val h = size.height - padT - padB
            fun y(v: Double) = (padT + h * (1 - (v - y0) / (y1 - y0))).toFloat()
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 11.sp.toPx(); typeface = android.graphics.Typeface.MONOSPACE }
            fun label(t: String, px: Float, py: Float, color: Color, align: android.graphics.Paint.Align) = drawIntoCanvas { cv ->
                paint.color = color.toArgb(); paint.textAlign = align; cv.nativeCanvas.drawText(t, px, py, paint) }
            for (f in listOf(0.0, 0.5, 1.0)) {
                val v = y0 + (y1 - y0) * f
                drawLine(c.ink3.copy(alpha = 0.18f), Offset(padL, y(v)), Offset(size.width - padR, y(v)), strokeWidth = 1f)
                label(fmt(v), padL - 6.dp.toPx(), y(v) + 4.dp.toPx(), c.ink3, android.graphics.Paint.Align.RIGHT)
            }
            if (rem != null) {
                drawLine(c.warn, Offset(padL, y(rem.toDouble())), Offset(size.width - padR, y(rem.toDouble())), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f)))
            }
            if (med != null) {
                drawLine(c.acc, Offset(padL, y(med.toDouble())), Offset(size.width - padR, y(med.toDouble())), strokeWidth = 1.5.dp.toPx())
            }
            // where the finger is, and the dot it would pick
            val t = touch
            val cand = t?.let { nearest(it, size, this) }?.takeIf { it.second < 40.dp.toPx() }?.first
            if (t != null) {
                drawLine(c.ink3.copy(alpha = 0.5f), Offset(t.x, padT), Offset(t.x, padT + h), strokeWidth = 1.dp.toPx())
                drawCircle(c.acc.copy(alpha = 0.25f), 26.dp.toPx(), t)
                drawCircle(c.acc, 26.dp.toPx(), t, style = Stroke(1.5.dp.toPx()))
            }
            pts.forEachIndexed { i, p ->
                val at = dotAt(i, size, this)
                drawCircle(c.l1, 8.dp.toPx(), at)
                drawCircle(c.acc, 6.dp.toPx(), at)
                if (i == picked) drawCircle(c.ink, 11.dp.toPx(), at, style = Stroke(2.5.dp.toPx()))
                else if (i == cand) drawCircle(c.acc, 11.dp.toPx(), at, style = Stroke(2.dp.toPx()))
            }
            // at most one date label per ~56dp, counted back from the newest so it always has one and the spacing is even
            val dxPx = if (pts.size < 2) Float.MAX_VALUE else w / (pts.size - 1)
            val step = maxOf(1, Math.ceil(56.dp.toPx() / dxPx.toDouble()).toInt())
            pts.forEachIndexed { i, p -> if ((pts.size - 1 - i) % step == 0) label(dateOf(p.first.to), dotAt(i, size, this).x, size.height - 6.dp.toPx(), c.ink3, android.graphics.Paint.Align.CENTER) }
        }
        // what the two lines are, named under the chart so no label can sit on top of another
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (med != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Canvas(Modifier.size(16.dp, 4.dp)) { drawLine(c.acc, Offset(0f, this.size.height / 2), Offset(this.size.width, this.size.height / 2), strokeWidth = 2.dp.toPx()) }
                AText("median " + (if (useMiles) "${commas(med)} $unit" else tenths(med)), c.ink2, 11.5.sp)
            }
            if (rem != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Canvas(Modifier.size(16.dp, 4.dp)) { drawLine(c.warn, Offset(0f, this.size.height / 2), Offset(this.size.width, this.size.height / 2), strokeWidth = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))) }
                AText("reminder " + (if (useMiles) "${commas(rem)} $unit" else tenths(rem)), c.ink2, 11.5.sp)
            }
        }
        val sel = picked
        if (sel == null) AText("Touch a dot to see it. Your finger shows as a ring.", c.ink3, 11.sp)
        else {
            val g = pts[sel].first
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { nav.navigate("entry/${g.to}") }.semantics(mergeDescendants = true) {
                contentDescription = "${dateLong(g.to)}: ${if (useMiles) "${commas(pts[sel].second)} $unit" else tenths(pts[sel].second)} since the previous record. Open the record" },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AText("${dateLong(g.to)} · " + (if (useMiles) "${commas(pts[sel].second)} $unit" else tenths(pts[sel].second)) + " since the previous record", c.ink, 12.5.sp, modifier = Modifier.weight(1f))
                AText("Open the record", c.acc, 12.5.sp)
            }
        }
    }
}

fun LazyListScope.maintenanceItems(
    nav: NavHostController, c: AlphaColors, list: List<Entry>, all: List<Entry>, reminders: List<Reminder>, catalog: CatalogData, unit: String, currency: String,
    winMonths: String, winMiles: String, setMonths: (String) -> Unit, setMiles: (String) -> Unit, section: String,
) {
    val comp = AlphaCalc2.components(list, reminders, catalog)
    val byId = all.associateBy { it.id }
    fun mi(n: Int) = "${commas(n)} $unit"
    fun longDate(id: String) = prettyDate(byId[id]?.date)
    fun shortDate(id: String) = byId[id]?.date?.let { d -> java.time.LocalDate.parse(d).let { "${it.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault())} ’${"%02d".format(it.year % 100)}" } } ?: ""

    // ---- Maintenance intelligence (its own section)
    if (section == "maintenance") item {
        var showAll by rememberSaveable { mutableStateOf(false) }
        val rows = comp.rows.filter { it.n >= 2 || it.reminder.state != "none" }
        AlphaCard(c) {
            AText("Maintenance intelligence", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
            AText("${rows.size} component${if (rows.size == 1) "" else "s"} with repeats or a reminder · based on ${list.size} records in view", c.ink3, 11.sp)
            if (rows.isEmpty()) AText("Nothing repeats yet. Once a service is recorded twice, its rhythm appears here.", c.ink2, 13.sp)
            (if (showAll) rows else rows.take(6)).forEach { r ->
                val pill = pillOf(r)
                Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
                    contentDescription = "${r.label}: ${r.n} record${if (r.n == 1) "" else "s"}" + (pill?.let { ", ${it.second}" } ?: "") }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        AText(r.label, c.ink, 14.sp, FontWeight.Medium, AlphaFonts.head, Modifier.weight(1f))
                        if (pill != null) Pill(c, pill.second, pill.first) else if (r.n < 2) Pill(c, "needs two records", false)
                    }
                    val rem = r.reminder
                    val remText = when (rem.state) {
                        "none" -> "no reminder set"; "several" -> "more than one reminder for this, so no comparison"
                        else -> "reminder every " + listOfNotNull(rem.intervalMiles?.let { mi(it) }, rem.intervalMonths?.let { "$it month${if (it == 1) "" else "s"}" }).joinToString(" / ")
                    }
                    AText("${r.n} record${if (r.n == 1) "" else "s"} · $remText", c.ink3, 12.sp)
                    if (r.n >= 2 && r.months.of > 0) {
                        GapPlot(c, r, unit, nav, ::shortDate, ::longDate)
                        AText(if (r.miles.median != null) "${mi(r.miles.median)} typical (${commas(r.miles.min!!)} – ${commas(r.miles.max!!)})" else "miles: needs two mileages", c.ink, 12.5.sp)
                        AText("${tenths(r.months.median!!)} typical (${tenth1(r.months.min!!)} – ${tenth1(r.months.max!!)})", c.ink, 12.5.sp)
                        rem.milesCompare?.let { AText("miles ${signed(it.pct)} · ${rem.milesLonger!!.longer} of ${rem.milesLonger.of} gaps longer than the reminder", c.ink2, 12.sp) }
                        rem.monthsCompare?.let { AText("months ${signed(it.pct)} · ${rem.monthsLonger!!.longer} of ${rem.monthsLonger.of} gaps longer than the reminder", c.ink2, 12.sp) }
                        val typos = r.gaps.count { it.typo }
                        if (typos > 0) AText("$typos gap${if (typos == 1) "" else "s"} left out: the mileage went down, which looks like a typo", c.warn, 12.sp)
                    }
                }
            }
            if (rows.size > 6) Box44(c, if (showAll) "Show fewer" else "Show all ${rows.size}") { showAll = !showAll }
        }
    }

    // ---- Components (its own section, with the recurring repairs)
    if (section == "components") item {
        var open by rememberSaveable { mutableStateOf("") }
        AlphaCard(c) {
            AText("Components", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
            if (comp.spanDays != null) AText("Frequencies use the whole history in view: ${"%.1f".format(comp.spanDays / 365.25)} years" + (comp.spanMiles?.let { ", ${mi(it)}" } ?: ""), c.ink3, 11.sp)
            if (comp.rows.isEmpty()) AText("Nothing matches these filters.", c.ink2, 13.sp)
            comp.rows.forEach { r ->
                val gapText = when { r.n < 2 -> "needs two records"; r.miles.median != null -> "${mi(r.miles.median)} · ${tenths(r.months.median!!)}"; else -> "${tenths(r.months.median!!)} · needs two mileages" }
                val life = when { !r.wear -> "time between records"; r.n < 2 -> "not enough history"; r.lifetime?.miles != null -> "${mi(r.lifetime.miles)} · ${tenths(r.lifetime.months!!)}"; else -> "${tenths(r.lifetime!!.months!!)} · needs two mileages" }
                val isOpen = open == r.key
                Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { open = if (isOpen) "" else r.key }.semantics(mergeDescendants = true) {
                    contentDescription = "${r.label}, ${r.n} record${if (r.n == 1) "" else "s"}. ${if (isOpen) "Hide" else "Show"} its records" }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        AText(r.label, c.ink, 13.5.sp, FontWeight.Medium, modifier = Modifier.weight(1f))
                        AText(if (r.withCost > 0) money(r.cents.toInt(), currency) else "no cost entered", c.ink2, 12.5.sp)
                    }
                    AText("${r.n} record${if (r.n == 1) "" else "s"} · ${r.perYear?.let { tenth1(it) } ?: "—"} a year · " +
                        (r.per10k?.let { "${tenth1(it)} per 10k $unit" } ?: "needs two mileages"), c.ink3, 11.5.sp)
                    AText("Typical gap: $gapText", c.ink2, 12.sp)
                    AText((if (r.wear) "Lifetime: " else "") + life, c.ink3, 12.sp)
                }
                if (isOpen) Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    // every record of the component, oldest first, with the time and miles between each pair (a component with 2 records has 1 gap)
                    r.ids.forEachIndexed { i, id ->
                        val e = byId[id]
                        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { nav.navigate("entry/$id") }.semantics(mergeDescendants = true) {
                            contentDescription = "Record ${prettyDate(e?.date)}. Open the record" }, verticalAlignment = Alignment.CenterVertically) {
                            AText("${prettyDate(e?.date)} · " + (e?.mileage?.let { mi(it) } ?: "mileage not recorded") + " · " + (e?.cost_cents?.let { money(it, currency) } ?: "no cost entered"), c.acc, 12.sp)
                        }
                        r.gaps.getOrNull(i)?.let { g ->
                            AText("   ↳ ${tenths(g.months)} later" + (when { g.miles == null -> " · needs two mileages"; g.typo -> " · mileage went down (${commas(g.miles)}): left out"; else -> " · ${mi(g.miles)}" }),
                                if (g.typo) c.warn else c.ink3, 11.5.sp)
                        }
                    }
                    if (r.ids.size < 2) AText("Only one record, so there is no gap yet.", c.ink3, 12.sp)
                }
            }
        }
    }

    // ---- Recurring repairs
    if (section == "components") item {
        val w = RepairWindow((winMonths.toIntOrNull() ?: 12).coerceIn(1, 120), (winMiles.toIntOrNull() ?: 12000).coerceIn(100, 200000))
        val rows = AlphaCalc2.recurring(list, catalog, w)
        AlphaCard(c) {
            AText("Recurring repairs", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
            AText("Repair records only · the same component repaired again within ${w.months} month${if (w.months == 1) "" else "s"} or ${commas(w.miles)} $unit, whichever comes first", c.ink3, 11.sp)
            // The keyboard must never cover what is being typed (issue #34): the list leaves room for it (imePadding on the list) and each
            // field scrolls itself into view when it gets focus.
            val scope = rememberCoroutineScope()
            val monthsReq = remember { BringIntoViewRequester() }; val milesReq = remember { BringIntoViewRequester() }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(winMonths, { setMonths(it.filter(Char::isDigit).take(3)) },
                    Modifier.width(110.dp).bringIntoViewRequester(monthsReq).onFocusEvent { if (it.isFocused) scope.launch { delay(300); monthsReq.bringIntoView() } },
                    singleLine = true, label = { Text("Months") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(winMiles, { setMiles(it.filter(Char::isDigit).take(6)) },
                    Modifier.width(140.dp).bringIntoViewRequester(milesReq).onFocusEvent { if (it.isFocused) scope.launch { delay(300); milesReq.bringIntoView() } },
                    singleLine = true, label = { Text(unit.replaceFirstChar { it.uppercase() }) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            if (rows.isEmpty()) AText("No component was repaired again inside this window.", c.ink2, 13.sp)
            rows.forEach { r ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        AText(r.label, c.ink, 14.sp, FontWeight.Medium, AlphaFonts.head, Modifier.weight(1f))
                        Pill(c, "repaired again ${if (r.pairs.size == 1) "once" else "${r.pairs.size} times"}", true)
                    }
                    r.pairs.forEach { p ->
                        val a = byId[p.from]; val b = byId[p.to]
                        val why = listOfNotNull(if (p.byMonths) "${tenths(p.months)} apart" else null, p.miles?.let { "${mi(it)} apart" } ?: "mileage not recorded on both").joinToString(" · ")
                        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { nav.navigate("entry/${p.to}") }.semantics(mergeDescendants = true) {
                            contentDescription = "${r.label}: ${prettyDate(a?.date)} then ${prettyDate(b?.date)}. Open the later record" }, verticalAlignment = Alignment.CenterVertically) {
                            AText("${prettyDate(a?.date)} → ${prettyDate(b?.date)} · $why", c.acc, 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Box44(c: AlphaColors, text: String, onClick: () -> Unit) {
    androidx.compose.foundation.layout.Box(Modifier.heightIn(min = 44.dp).clickable(onClick = onClick), contentAlignment = Alignment.CenterStart) { AText(text, c.acc, 12.5.sp) }
}
