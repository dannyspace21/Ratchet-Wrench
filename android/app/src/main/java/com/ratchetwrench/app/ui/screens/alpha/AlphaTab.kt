// AlphaTab.kt — the "Alpha" tab on a vehicle (issue #16): an experimental analytics view beside the Metrics tab.
// Phase 1: Overview, Spending and Records.  It only READS the vehicle's own records; example data exists nowhere in the app.
// Every number comes from one filtered list (domain/alpha/AlphaCalc.kt, the same rules as the web app), so a figure and the records behind
// it can never disagree.  Wording for gaps is the same everywhere: "no cost entered" · "not itemized" · "needs two mileages" · "based on N of M records".
package com.ratchetwrench.app.ui.screens.alpha

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.ratchetwrench.app.ui.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.domain.Catalog
import com.ratchetwrench.app.domain.Kinds
import com.ratchetwrench.app.domain.Recalls
import com.ratchetwrench.app.domain.alpha.AlphaCalc
import com.ratchetwrench.app.domain.alpha.AlphaFilter
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.money
import com.ratchetwrench.app.ui.prettyDate
import java.time.LocalDate

private val RANGES = listOf("all" to "All time", "5y" to "5 years", "2y" to "2 years", "1y" to "12 months")

@Composable
internal fun AText(text: String, color: Color, size: TextUnit = 13.sp, weight: FontWeight = FontWeight.Normal, family: FontFamily = AlphaFonts.text,
                  modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) =
    Text(text, color = color, fontSize = size, fontWeight = weight, fontFamily = family, modifier = modifier, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

@Composable
internal fun AlphaCard(c: AlphaColors, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(c.l1).border(1.dp, c.line, RoundedCornerShape(4.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
}

@Composable
internal fun Chip(c: AlphaColors, text: String, on: Boolean, dot: Color? = null, desc: String? = null, onClick: () -> Unit) {
    // A 44dp touch target around a smaller visible chip.
    Box(Modifier.heightIn(min = 44.dp).clickable(onClick = onClick).semantics { contentDescription = desc ?: "$text, ${if (on) "on" else "off"}" }, contentAlignment = Alignment.Center) {
        Row(Modifier.clip(RoundedCornerShape(50)).background(if (on) c.hi else Color.Transparent).border(1.dp, if (on) Color.Transparent else c.line2, RoundedCornerShape(50))
            .padding(horizontal = 11.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (dot != null) Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            AText(text, if (on) c.ink else c.ink2, 12.5.sp)
        }
    }
}

@Composable
private fun Picker(c: AlphaColors, label: String, options: List<Pair<String, String>>, value: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Box(Modifier.heightIn(min = 44.dp).clickable { open = true }.semantics { contentDescription = "$label: ${options.firstOrNull { it.first == value }?.second ?: ""}" }, contentAlignment = Alignment.Center) {
            Row(Modifier.clip(RoundedCornerShape(4.dp)).background(c.l2).border(1.dp, c.line2, RoundedCornerShape(4.dp)).padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AText(options.firstOrNull { it.first == value }?.second ?: label, c.ink, 12.5.sp); AText("▾", c.ink3, 12.5.sp)
            }
        }
        DropdownMenu(open, { open = false }) { options.forEach { (k, t) -> DropdownMenuItem(text = { Text(t) }, onClick = { open = false; onPick(k) }) } }
    }
}

@Composable
internal fun Sparkline(values: List<Long>, c: AlphaColors) {
    Canvas(Modifier.fillMaxWidth().height(28.dp)) {
        if (values.size < 2) return@Canvas
        val mx = values.max().coerceAtLeast(1L).toFloat()
        val xs = FloatArray(values.size) { it * size.width / (values.size - 1) }
        val ys = FloatArray(values.size) { size.height - 3.dp.toPx() - values[it] / mx * (size.height - 6.dp.toPx()) }
        val line = curve(xs, ys)
        val fill = Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
        drawPath(fill, Brush.verticalGradient(listOf(c.acc.copy(alpha = c.fade0), Color.Transparent)))
        drawPath(line, c.acc, style = Stroke(1.6.dp.toPx()))
    }
}

private fun curve(xs: FloatArray, ys: FloatArray): Path = Path().apply {
    moveTo(xs[0], ys[0]); AlphaCurves.monotone(xs, ys).forEach { cubicTo(it.c1x, it.c1y, it.c2x, it.c2y, it.x, it.y) }
}

/** A smooth stacked area per quarter; touching or dragging picks a quarter (read out below the chart). */
@Composable
private fun StackedChart(c: AlphaColors, buckets: List<com.ratchetwrench.app.domain.alpha.QuarterBucket>, series: List<String>, picked: Int?, onPick: (Int?) -> Unit, fmt: (Long) -> String) {
    val n = buckets.size
    fun sumAt(b: com.ratchetwrench.app.domain.alpha.QuarterBucket) = series.sumOf { b.cents.getValue(it) }
    var max = (buckets.maxOfOrNull { sumAt(it) } ?: 1L).coerceAtLeast(1L).toDouble()
    val nice = Math.pow(10.0, Math.floor(Math.log10(max))); max = Math.ceil(max / nice) * nice
    val desc = "Spending per quarter by kind of record, stacked. Touch a point to read that quarter."
    fun indexAt(x: Float, left: Float, width: Float): Int = if (n < 2) 0 else Math.round((x - left) / (width / (n - 1))).coerceIn(0, n - 1)
    Canvas(Modifier.fillMaxWidth().height(220.dp).semantics { contentDescription = desc }
        .pointerInput(n) { detectTapGestures { o -> onPick(indexAt(o.x, 44.dp.toPx(), size.width - 44.dp.toPx() - 8.dp.toPx())) } }
        .pointerInput(n) { detectDragGestures(onDragStart = { o -> onPick(indexAt(o.x, 44.dp.toPx(), size.width - 44.dp.toPx() - 8.dp.toPx())) },
            onDrag = { ch, _ -> onPick(indexAt(ch.position.x, 44.dp.toPx(), size.width - 44.dp.toPx() - 8.dp.toPx())) }) }) {
        val padL = 44.dp.toPx(); val padR = 8.dp.toPx(); val padT = 8.dp.toPx(); val padB = 22.dp.toPx()
        val w = size.width - padL - padR; val hgt = size.height - padT - padB
        fun x(i: Int) = padL + if (n < 2) 0f else i * w / (n - 1)
        fun y(v: Double) = (padT + hgt - v / max * hgt).toFloat()
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = c.ink3.toArgb(); textSize = 10.sp.toPx() }
        for (g in 0..4) {
            val v = max * g / 4; val gy = y(v)
            drawLine(c.ink3.copy(alpha = 0.18f), Offset(padL, gy), Offset(size.width - padR, gy), strokeWidth = 1f)
            drawIntoCanvas { cv -> paint.textAlign = android.graphics.Paint.Align.RIGHT; cv.nativeCanvas.drawText(fmt(v.toLong()), padL - 6.dp.toPx(), gy + 4.dp.toPx(), paint) }
        }
        drawIntoCanvas { cv -> paint.textAlign = android.graphics.Paint.Align.CENTER
            buckets.forEachIndexed { i, b -> if (b.q == 1) cv.nativeCanvas.drawText(b.year.toString(), x(i), size.height - 4.dp.toPx(), paint) } }
        val base = DoubleArray(n)
        series.forEach { k ->
            val col = c.kind(k)
            val tx = FloatArray(n) { x(it) }; val ty = FloatArray(n) { y(base[it] + buckets[it].cents.getValue(k)) }
            val by = FloatArray(n) { y(base[it]) }
            val top = curve(tx, ty)
            val area = Path().apply {
                addPath(top); lineTo(tx[n - 1], by[n - 1])
                val rx = FloatArray(n) { tx[n - 1 - it] }; val ry = FloatArray(n) { by[n - 1 - it] }
                AlphaCurves.monotone(rx, ry).forEach { cubicTo(it.c1x, it.c1y, it.c2x, it.c2y, it.x, it.y) }
                close()
            }
            drawPath(area, Brush.verticalGradient(listOf(col.copy(alpha = c.fade0), col.copy(alpha = c.fade1)), startY = padT, endY = padT + hgt))
            drawPath(top, col, style = Stroke(1.8.dp.toPx()))
            for (i in 0 until n) base[i] += buckets[i].cents.getValue(k).toDouble()
        }
        if (picked != null && picked in 0 until n) drawLine(c.ink3, Offset(x(picked), padT), Offset(x(picked), padT + hgt), strokeWidth = 1.dp.toPx())
    }
}

@Composable
internal fun Bar(c: AlphaColors, name: String, cents: Long, max: Long, amount: String, selected: Boolean = false, dimmed: Boolean = false, onClick: (() -> Unit)? = null) {
    val m = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Row(Modifier.fillMaxWidth().heightIn(min = if (onClick != null) 44.dp else 28.dp).then(m).semantics(mergeDescendants = true) { contentDescription = "$name: $amount" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AText(name, if (dimmed) c.ink3 else c.ink, 12.5.sp, modifier = Modifier.width(96.dp), maxLines = 2)
        Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(2.dp)).background(c.l2)) {
            Box(Modifier.fillMaxWidth((cents.toFloat() / max.coerceAtLeast(1)).coerceIn(0f, 1f)).height(10.dp).clip(RoundedCornerShape(2.dp))
                .background(Brush.horizontalGradient(if (selected) listOf(c.expense, c.repair) else listOf(c.acc, c.acc2)).let { if (dimmed) Brush.horizontalGradient(listOf(c.line2, c.line2)) else it }))
        }
        AText(amount, c.ink, 12.5.sp, modifier = Modifier.width(72.dp))
    }
}

@Composable
/**
 * Sauron, or with [frodo] its test area "Will It Work, Frodo?" (D141): the same sections, plus Pulse Readings and Trouble Codes, and
 * Pulse's codes and readings in the knowledge graph.  It is Sauron's test area for Pulse data: what Daniel approves there moves to Sauron
 * (D189).  Until then Sauron only has the Diagnostics card on the overview.
 */
fun AlphaTab(nav: NavHostController, v: Vehicle, frodo: Boolean = false) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val catalog = Catalog.get(ctx)
    val c = alphaColors()
    // null until the records have loaded: drawing the "No history yet" page in the meantime made the list forget where you were
    // when you came back from a record (issue #32).
    val loaded by repo.db.entries().observeFor(v.id).collectAsState(initial = null)
    val entries = loaded ?: emptyList()
    val recalls by repo.db.recalls().observeFor(v.id).collectAsState(initial = emptyList())
    val reminders by repo.db.reminders().observeFor(v.id).collectAsState(initial = emptyList())
    val entryParts by repo.db.entryParts().observeForVehicle(v.id).collectAsState(initial = emptyList())
    val savedParts by repo.db.parts().observeFor(v.id).collectAsState(initial = emptyList())
    val specs by repo.db.specs().observeFor(v.id).collectAsState(initial = emptyList())
    val diagCodes by repo.db.diag().observeCodes(v.id).collectAsState(initial = emptyList())
    val diagEvents by repo.db.diag().observeEvents(v.id).collectAsState(initial = emptyList())
    // Remembered: the saved readings can be thousands of rows, so the query isn't restarted on every redraw.
    val readingsFlow = remember(v.id, frodo) { if (frodo) repo.db.diag().observeReadings(v.id) else kotlinx.coroutines.flow.flowOf(emptyList()) }
    val loadedReadings by readingsFlow.collectAsState(initial = null)
    val readings = loadedReadings ?: emptyList()
    // what the readings say about the parts, for the knowledge graph
    val healthFlow = remember(v.id, frodo) { if (frodo) repo.db.diag().observeHealth(v.id) else kotlinx.coroutines.flow.flowOf(emptyMap()) }
    val health by healthFlow.collectAsState(initial = emptyMap())
    val recordingSince by remember(v.id) { repo.db.diag().observeRecordingSince(v.id) }.collectAsState(initial = null)
    var clearShown by remember { mutableStateOf<com.ratchetwrench.app.data.DiagEvent?>(null) }
    clearShown?.let { com.ratchetwrench.app.ui.screens.pulse.ClearDetails(v, it) { clearShown = null } }
    val services = if (frodo) entries.filter { it.kind != "expense" }.map { (it.custom_type.ifBlank { Catalog.typeLabel(ctx, it.type_key) }) to it } else emptyList()
    val insight = remember(health, services, v.mileage_unit) { insights(health, services, v.mileage_unit) }
    val obdData = frodo && (readings.isNotEmpty() || diagCodes.isNotEmpty() || diagEvents.isNotEmpty())
    val cur = repo.store.currency
    val today = LocalDate.now()
    var range by rememberSaveable { mutableStateOf("all") }
    var system by rememberSaveable { mutableStateOf("") }
    var by by rememberSaveable { mutableStateOf("all") }
    var kMaint by rememberSaveable { mutableStateOf(true) }
    var kRepair by rememberSaveable { mutableStateOf(true) }
    var kInspect by rememberSaveable { mutableStateOf(true) }
    var kExpense by rememberSaveable { mutableStateOf(false) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    var section by rememberSaveable { mutableStateOf("overview") }   // which Alpha section (tab) is showing; the filters above stay for all of them
    var winMonths by rememberSaveable { mutableStateOf("12") }
    var winMiles by rememberSaveable { mutableStateOf("12000") }
    val hidden = remember { mutableStateListOf<String>() }
    var picked by remember { mutableStateOf<Int?>(null) }
    val listState = rememberLazyListState()
    // Pulse Readings (D204): kept while a reading is open, so Back returns to the same place
    var find by rememberSaveable { mutableStateOf("") }
    var openGroups by rememberSaveable { mutableStateOf("") }
    var pins by remember { mutableStateOf(repo.store.obdPins) }
    fun flip(l: List<String>, x: String) = if (x in l) l - x else l + x
    val readingsView = ReadingsView(find, { find = it }, openGroups.split(',').toSet(), { openGroups = flip(openGroups.split(',').filter { g -> g.isNotEmpty() }, it).joinToString(",") },
        pins, { pins = flip(pins, it); repo.store.obdPins = pins })
    val scope = rememberCoroutineScope()

    fun fmt(cents: Long) = money(cents.toInt(), cur)
    fun plain(cents: Long) = fmt(cents).replace(Regex("[.,]00(?=\\D*$)"), "")
    val kindsOn = mapOf("maintenance" to kMaint, "repair" to kRepair, "inspection" to kInspect, "expense" to kExpense)
    val f = AlphaFilter(range, kindsOn, system, by)
    val list = AlphaCalc.filterRecords(entries, f, catalog, today)
    fun nameOf(e: Entry) = e.custom_type.ifBlank { Catalog.typeLabel(ctx, e.type_key) }
    fun resetAll() { range = "all"; system = ""; by = "all"; kMaint = true; kRepair = true; kInspect = true; kExpense = false }

    if (loaded == null || loadedReadings == null) { androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(c.l0)); return }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().background(c.l0).imePadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // ---- the sections: a sub-menu directly under the Alpha tab (the filters below stay for every one of them)
        if (frodo) frodoHeader(c)
        if (entries.isNotEmpty() || obdData) item {
            // one connected box, the same as History's filter (issue #50); it slides sideways when wider than the screen
            val sauron = listOf("overview" to "Overview", "spending" to "Spending", "workshop" to "Workshop Time", "ownership" to "Ownership Cost", "maintenance" to "Maintenance Intelligence", "graph" to "Knowledge Graph", "timeline" to "Timeline", "components" to "Components", "parts" to "Parts")
            val sections = if (frodo) sauron.take(1) + listOf("pulse" to "Pulse Readings", "codes" to "Trouble Codes") + sauron.drop(1) else sauron
            val barScroll = rememberScrollState()
            val perItem = with(androidx.compose.ui.platform.LocalDensity.current) { 130.dp.toPx() }
            androidx.compose.runtime.LaunchedEffect(section) { barScroll.animateScrollTo((sections.indexOfFirst { it.first == section }.coerceAtLeast(0) * perItem).toInt()) }
            Row(Modifier.fillMaxWidth().horizontalScroll(barScroll)) {
                com.ratchetwrench.app.ui.Segmented(sections, section,
                    describe = { name, on -> "Section $name, ${if (on) "selected" else "not selected"}" }) { section = it }
            }
        }
        if (frodo && section == "pulse") { pulseReadingsItems(c, readings, v.mileage_unit, readingsView) { nav.navigate("frodo-reading/${v.id}/$it") }; return@LazyColumn }
        if (frodo && section == "codes") { troubleCodesItems(nav, c, v.id, diagCodes, diagEvents, v.mileage_unit, v.current_mileage, services, recordingSince) { clearShown = it }; return@LazyColumn }
        if (entries.isEmpty()) {
            if (obdData && section == "overview") diagnosticsCard(nav, c, v.id, diagCodes, diagEvents)
            item {
                AlphaCard(c) {
                    AText("No history yet", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                    AText((if (frodo) "Frodo" else "Sauron") + " builds its charts from your records. Add a maintenance, repair, inspection or expense and it appears here.", c.ink2, 13.sp)
                    Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(4.dp)).background(c.acc).clickable { nav.navigate("entry-edit/${v.id}/new") }.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                        AText("Add Service", c.accInk, 14.sp, FontWeight.SemiBold)
                    }
                }
            }
            return@LazyColumn
        }
        // ---- filters
        item {
            Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RANGES.forEach { (k, t) -> Chip(c, t, range == k) { range = k } }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip(c, "Maintenance", kMaint, c.maint) { kMaint = !kMaint }
                    Chip(c, "Repair", kRepair, c.repair) { kRepair = !kRepair }
                    Chip(c, "Inspection", kInspect, c.inspect) { kInspect = !kInspect }
                    Chip(c, "Ownership expense", kExpense, c.expense) { kExpense = !kExpense }
                }
                val systems = entries.map { AlphaCalc.systemOf(it.type_key, catalog) }.distinct().sorted()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Picker(c, "System", listOf("" to "All systems") + systems.map { it to it }, system) { system = it }
                    Picker(c, "Who did the work", listOf("all" to "DIY & Shop", "diy" to "DIY only", "shop" to "Shop only"), by) { by = it }
                }
            }
        }
        val chips = buildList {
            if (range != "all") add("Time: ${RANGES.first { it.first == range }.second}" to { range = "all" })
            if (system.isNotEmpty()) add("System: $system" to { system = "" })
            if (by != "all") add((if (by == "diy") "DIY only" else "Shop only") to { by = "all" })
            if (kExpense) add("Including ownership expenses" to { kExpense = false })
        }
        if (chips.isNotEmpty()) item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                chips.forEach { (t, undo) ->
                    Row(Modifier.heightIn(min = 44.dp).clickable(onClick = undo).semantics { contentDescription = "Remove $t" }, verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.clip(RoundedCornerShape(4.dp)).background(c.l2).border(1.dp, c.line2, RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AText(t, c.ink, 12.sp); AText("×", c.ink3, 12.sp)
                        }
                    }
                }
                Box(Modifier.heightIn(min = 44.dp).clickable { resetAll() }.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) { AText("Reset Filters", c.acc, 12.sp) }
            }
        }
        // ---- KPIs
        if (section == "overview") {
        val tot = AlphaCalc.totals(list)
        val cpm = AlphaCalc.costPerMile(list)
        val up = list.filter { Kinds.known(it.kind) != "expense" }
        val years = AlphaCalc.byYear(list); val upYears = AlphaCalc.byYear(up)
        val openRecalls = Recalls.sorted(recalls, entries, today).count { it.second.status == "open" }
        // (+1 for the Diagnostics card when it shows, +1 for Frodo's title card and its reading cards)
        val recordsIndex = 6 + (if (chips.isNotEmpty()) 1 else 0) + (if (diagCodes.isNotEmpty() || diagEvents.isNotEmpty()) 1 else 0) + (if (frodo) 1 else 0) + insight.size
        item {
            val tiles = listOf(
                Triple("Total spent", fmt(tot.cents), "${tot.count} record${if (tot.count == 1) "" else "s"} in view") to years.map { it.cents },
                Triple("Cost per mile", cpm.perMile?.let { money(Math.round(it).toInt(), cur) } ?: "—",
                    if (cpm.perMile == null) "needs two mileages" else "upkeep over ${"%,d".format(cpm.miles)} ${v.mileage_unit} (expenses not included)") to upYears.map { it.cents },
                Triple("Records", tot.count.toString(), "${tot.withCost} with a cost · ${tot.count - tot.withCost} no cost entered") to years.map { it.count.toLong() },
                Triple("Open recalls", openRecalls.toString(), if (openRecalls > 0) "check with the dealer" else "none open") to emptyList<Long>(),
            )
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                tiles.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { (t, spark) ->
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(4.dp)).background(c.l1).border(1.dp, c.line, RoundedCornerShape(4.dp))
                                .clickable { scope.launch { listState.animateScrollToItem(recordsIndex) } }
                                .semantics(mergeDescendants = true) { contentDescription = "${t.first}: ${t.second}. ${t.third}" }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                AText(t.first, c.ink2, 12.sp, FontWeight.Medium, AlphaFonts.head)
                                AText(t.second, c.ink, 22.sp, FontWeight.Medium, AlphaFonts.head)
                                AText(t.third, c.ink3, 11.sp)
                                Sparkline(spark, c)
                            }
                        }
                    }
                }
            }
        }
        if (v.kind != "motorcycle") diagnosticsCard(nav, c, v.id, diagCodes, diagEvents)   // no Pulse on motorcycles (D194)
        if (frodo) insightItems(c, insight, health, diagCodes, diagEvents, services, v.mileage_unit) { nav.navigate("frodo-reading/${v.id}/$it") }
        // ---- spending over time
        item {
            val buckets = AlphaCalc.quarters(list, range, today)
            val shown = Kinds.ORDER.filter { kindsOn[it] == true && it !in hidden }
            AlphaCard(c) {
                AText("Spending over time", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                AText("Per quarter · ${list.size} of ${entries.size} records match the filters · a record with no cost is counted, and adds $0", c.ink3, 11.sp)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Kinds.ORDER.filter { kindsOn[it] == true }.forEach { k ->
                        Row(Modifier.heightIn(min = 44.dp).clickable { if (k in hidden) hidden.remove(k) else hidden.add(k) }.semantics { contentDescription = "${Kinds.label(k)}, ${if (k in hidden) "hidden" else "shown"}. Tap to toggle" },
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(Modifier.width(10.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(if (k in hidden) c.line2 else c.kind(k)))
                            AText(Kinds.label(k), if (k in hidden) c.ink3 else c.ink2, 12.sp)
                        }
                    }
                }
                if (buckets.isEmpty()) AText("Nothing matches these filters.", c.ink3, 13.sp)
                else {
                    StackedChart(c, buckets, shown, picked, { picked = it }, ::plain)
                    val b = picked?.let { buckets.getOrNull(it) }
                    AText(if (b == null) "Touch the chart to read a quarter." else "Q${b.q} ${b.year} · " + shown.joinToString(" · ") { "${Kinds.label(it)} ${fmt(b.cents.getValue(it))}" } +
                        " · ${b.n} record${if (b.n == 1) "" else "s"}", c.ink2, 12.sp)
                }
            }
        }
        // ---- by system
        item {
            val rows = AlphaCalc.bySystem(AlphaCalc.filterRecords(entries, f, catalog, today, setOf("system")), catalog)
            val mx = rows.maxOfOrNull { it.cents } ?: 1L
            AlphaCard(c) {
                AText("Spending by system", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                AText("Tap a system to filter everything", c.ink3, 11.sp)
                if (rows.isEmpty()) AText("Nothing matches these filters.", c.ink3, 13.sp)
                rows.forEach { r -> Bar(c, r.system, r.cents, mx, fmt(r.cents), selected = system == r.system, dimmed = system.isNotEmpty() && system != r.system) { system = if (system == r.system) "" else r.system } }
            }
        }
        // ---- records
        item {
            val rows = list.sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.mileage ?: -1 })
            AlphaCard(c) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    AText("Records behind these numbers", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head, Modifier.weight(1f))
                    AText("${rows.size} record${if (rows.size == 1) "" else "s"}", c.ink3, 11.sp)
                }
                if (rows.isEmpty()) AText("Nothing matches these filters.", c.ink3, 13.sp)
                (if (showAll) rows else rows.take(8)).forEach { e ->
                    val k = Kinds.known(e.kind)
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { nav.navigate("entry/${e.id}") }.semantics(mergeDescendants = true) { contentDescription = "${nameOf(e)}, ${prettyDate(e.date)}, ${Kinds.label(k)}" },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(c.kind(k)))
                        Column(Modifier.weight(1f)) {
                            AText("${nameOf(e)} · ${if (e.performed_by == "shop") e.shop_name.ifBlank { "Shop" } else "DIY"}", c.ink, 13.sp, maxLines = 1)
                            AText("${prettyDate(e.date)} · ${Kinds.label(k)}", c.ink3, 11.sp)
                        }
                        AText(if (e.cost_cents == null) "no cost" else money(e.cost_cents, cur), c.ink, 12.5.sp)
                    }
                }
                if (rows.size > 8) Box(Modifier.heightIn(min = 44.dp).clickable { showAll = !showAll }, contentAlignment = Alignment.CenterStart) { AText(if (showAll) "Show Fewer" else "Show All ${rows.size}", c.acc, 12.5.sp) }
            }
        }
        }
        // ---- spending section
        // ---- Workshop Time (D143): what the Service Board's timer recorded on DIY jobs (all records, like the web).
        if (section == "workshop") {
            val labelOf: (String) -> String = { k -> Catalog.typeLabel(ctx, k) }
            val sys = com.ratchetwrench.app.domain.JobTime.bySystem(entries) { k -> catalog.types.firstOrNull { it.key == k }?.category }
            if (sys.isEmpty()) item {
                AlphaCard(c) {
                    AText("Workshop Time", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                    AText("No timed DIY jobs yet. Time a job on the Service Board, or enter Time to complete on a DIY record, and your hours appear here.", c.ink2, 13.sp)
                }
            } else {
                val tr = com.ratchetwrench.app.domain.JobTime.trends(entries, labelOf)
                item {
                    AlphaCard(c) {
                        AText("Getting faster", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                        AText("Jobs you have timed at least twice", c.ink3, 12.sp)
                        if (tr.isEmpty()) AText("Time the same job twice to see if you are getting faster.", c.ink2, 13.sp)
                        tr.forEach { t ->
                            val d: (Int) -> String = { com.ratchetwrench.app.domain.JobTime.durText(it) }
                            val word = when { t.change < 0 -> "${d(-t.change)} faster"; t.change > 0 -> "${d(t.change)} slower"; else -> "same time" }
                            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Column(Modifier.weight(1f)) {
                                    AText(t.name, c.ink, 13.sp, FontWeight.Medium)
                                    AText("${t.times.size} times · first ${d(t.times.first().second)} · last ${d(t.times.last().second)}", c.ink3, 12.sp)
                                }
                                AText(word, if (t.change < 0) c.acc else c.ink2, 13.sp, FontWeight.SemiBold)
                            }
                        }
                    }
                }
                item {
                    val max = sys.maxOf { it.second }.toLong()
                    AlphaCard(c) {
                        AText("Hours by system", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                        sys.forEach { (name, m) -> Bar(c, name, m.toLong(), max, com.ratchetwrench.app.domain.JobTime.durText(m)) }
                    }
                }
                item {
                    val months = com.ratchetwrench.app.domain.JobTime.byMonth(entries, today.year)
                    val top = (months.maxOrNull() ?: 0).coerceAtLeast(1)
                    AlphaCard(c) {
                        AText("Hours by month, ${today.year}", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                        AText(com.ratchetwrench.app.domain.JobTime.durText(months.sum()).ifEmpty { "none yet" }, c.ink3, 12.sp)
                        Row(Modifier.fillMaxWidth().height(110.dp).semantics { contentDescription = "Hours worked each month of ${today.year}" },
                            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
                            months.forEachIndexed { i, m ->
                                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.BottomCenter) {
                                        Box(Modifier.fillMaxWidth().fillMaxHeight((m.toFloat() / top).coerceAtLeast(0.02f))
                                            .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)).background(Brush.verticalGradient(listOf(c.acc, c.acc2))))
                                    }
                                    AText("JFMAMJJASOND"[i].toString(), c.ink3, 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (section == "spending") {
        item {
            val kinds = AlphaCalc.byKind(list); val kmax = kinds.maxOfOrNull { it.cents } ?: 1L
            AlphaCard(c) {
                AText("By kind of record", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                if (kinds.isEmpty()) AText("Nothing matches these filters.", c.ink3, 13.sp)
                kinds.forEach { Bar(c, "${Kinds.label(it.kind)} (${it.count})", it.cents, kmax, fmt(it.cents)) }
            }
        }
        item {
            val d = AlphaCalc.diyShop(list)
            AlphaCard(c) {
                AText("DIY & Shop", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { AText("DIY · ${d.diy.count} record${if (d.diy.count == 1) "" else "s"}", c.ink2, 13.sp); AText(fmt(d.diy.cents), c.ink, 13.sp, FontWeight.SemiBold) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { AText("Shop · ${d.shop.count} record${if (d.shop.count == 1) "" else "s"}", c.ink2, 13.sp); AText(fmt(d.shop.cents), c.ink, 13.sp, FontWeight.SemiBold) }
            }
        }
        item {
            val pv = AlphaCalc.providers(list).take(5); val pmax = pv.maxOfOrNull { it.cents } ?: 1L
            AlphaCard(c) {
                AText("Top service providers", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                AText("Shop records in view", c.ink3, 11.sp)
                if (pv.isEmpty()) AText("No shop records in view.", c.ink3, 13.sp)
                pv.forEach { Bar(c, "${it.name} (${it.count})", it.cents, pmax, fmt(it.cents)) }
            }
        }
        item {
            val pl = AlphaCalc.partsLabor(list); val pm = maxOf(pl.parts, pl.labor, pl.other, 1L)
            AlphaCard(c) {
                AText("Parts and labor", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                if (pl.itemized > 0) AText("based on ${pl.itemized} of ${pl.of} records (only itemized ones)", c.ink3, 11.sp)
                if (pl.itemized == 0) AText("None of these records has its cost broken down. Fill in Parts, Labor and Other when you add or edit a record and they appear here.", c.ink2, 13.sp)
                else { Bar(c, "Parts", pl.parts, pm, fmt(pl.parts)); Bar(c, "Labor", pl.labor, pm, fmt(pl.labor)); Bar(c, "Other", pl.other, pm, fmt(pl.other)) }
            }
        }
        }
        // ---- the other sections
        maintenanceItems(nav, c, list, entries, reminders, catalog, v.mileage_unit, cur, winMonths, winMiles, { winMonths = it }, { winMiles = it }, section)
        if (section == "ownership") ownershipItems(nav, c, v, entries, today, cur)
        if (section == "timeline") timelineItem(nav, c, list, entries, catalog, range, today, v.mileage_unit, cur)
        if (section == "parts") partsItems(nav, c, list, entryParts, savedParts, specs, catalog, system, v.mileage_unit, cur)
        if (section == "graph") graphItem(nav, c, list, entryParts, savedParts, specs, catalog, system, by, v.displayName(), v.mileage_unit, cur,
            extend = if (!frodo) null else { g ->
                com.ratchetwrench.app.domain.obd.FrodoGraph.extend(g, diagCodes, health, v.mileage_unit,
                    dayStart = { d -> runCatching { LocalDate.parse(d.take(10)).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull() },
                    part = { k -> catalog.types.firstOrNull { it.key == k }?.takeIf { system.isEmpty() || it.category == system }
                        ?.let { com.ratchetwrench.app.domain.obd.FrodoGraph.Part(it.label, it.category) } })
            })
    }
}
