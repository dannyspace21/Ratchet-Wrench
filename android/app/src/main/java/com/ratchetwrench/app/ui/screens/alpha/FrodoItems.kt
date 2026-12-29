// FrodoItems.kt — "Will It Work, Frodo?" (D141): Sauron's test copy.  Frodo shows everything Sauron shows, plus what Pulse knows:
// the saved readings (Pulse Readings), every trouble code and clear (Trouble Codes), and both in the knowledge graph.
// Sauron itself only gains the Diagnostics card on its overview (codes found, open, times cleared), because History feeds it.
package com.ratchetwrench.app.ui.screens.alpha

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.stateDescription
import com.ratchetwrench.app.domain.obd.Pid
import com.ratchetwrench.app.ui.NoCopy
import com.ratchetwrench.app.ui.UiIcon
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.DiagCode
import com.ratchetwrench.app.data.DiagEvent
import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.ReadingSummary
import com.ratchetwrench.app.data.isoMillis
import com.ratchetwrench.app.domain.obd.HealthPoint
import com.ratchetwrench.app.domain.obd.HealthSigns
import com.ratchetwrench.app.domain.obd.FrodoGraph
import com.ratchetwrench.app.domain.obd.Pids
import com.ratchetwrench.app.ui.miles
import com.ratchetwrench.app.ui.prettyDate
import com.ratchetwrench.app.ui.screens.pulse.ChartLegend
import com.ratchetwrench.app.ui.screens.pulse.Lane
import com.ratchetwrench.app.ui.screens.pulse.LaneDot
import com.ratchetwrench.app.ui.screens.pulse.LanesChart
import com.ratchetwrench.app.ui.screens.pulse.Mark
import com.ratchetwrench.app.ui.screens.pulse.TrendChart
import com.ratchetwrench.app.ui.screens.pulse.clearedWhat
import com.ratchetwrench.app.ui.screens.pulse.diagSummary
import com.ratchetwrench.app.ui.screens.pulse.prettyDay
import com.ratchetwrench.app.ui.screens.pulse.shortDay

private val CODE = Color(0xFFF97316)

/** The card at the top of Frodo that says what it is. */
fun LazyListScope.frodoHeader(c: AlphaColors) {
    item {
        AlphaCard(c) {
            AText("Will It Work, Frodo?", c.ink, 18.sp, FontWeight.SemiBold, AlphaFonts.head)
            AText("Sauron's test area: the same views, with what Pulse reads from the car (saved readings and trouble codes) in the charts and the knowledge graph. Sauron itself isn't changed.", c.ink2, 12.5.sp)
        }
    }
}

/** Sauron's and Frodo's overview: Diagnostics from History (codes found, open, times cleared).  Nothing when there are none. */
fun LazyListScope.diagnosticsCard(nav: NavHostController, c: AlphaColors, vehicleId: String, codes: List<DiagCode>, events: List<DiagEvent>) {
    if (codes.isEmpty() && events.isEmpty()) return
    item {
        val s = diagSummary(codes, events)
        AlphaCard(c, Modifier.clickable { nav.navigate("codes/$vehicleId") }) {
            AText("Diagnostics", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
            AText("From Pulse: trouble codes found and cleared", c.ink3, 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf("Codes found" to s.found, "Open" to s.open, "Times cleared" to s.clears).forEach { (l, n) ->
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = "$l: $n" }) {
                        AText(n.toString(), if (l == "Open" && n > 0) CODE else c.ink, 22.sp, FontWeight.Medium, AlphaFonts.head)
                        AText(l, c.ink3, 11.sp)
                    }
                }
            }
            val facts = listOfNotNull(s.lastCleared?.let { "last cleared ${prettyDay(it)}" }, s.mostFrequent?.takeIf { it.second > 1 }?.let { "${it.first} seen ${it.second} times" })
            if (facts.isNotEmpty()) AText(facts.joinToString(" · "), c.ink2, 12.sp)
        }
    }
}

/** One card of Frodo's overview: a reading that says something about a part, and what it did. */
data class Insight(val title: String, val sub: String, val rule: HealthSigns.Rule, val text: String)

private fun dayMs(date: String) = java.time.LocalDate.parse(date).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

/**
 * Frodo's overview (D191): what a sign did around a service, and the signs outside their healthy range.  Two numbers side by side, never a
 * claim that one caused the other.  The two newest changes, then what to watch.
 */
fun insights(points: Map<String, List<HealthPoint>>, services: List<Pair<String, Entry>>, unit: String): List<Insight> {
    if (points.isEmpty()) return emptyList()
    val byId = services.associateBy { it.second.id }
    val changed = services.groupBy { it.second.type_key }.flatMap { (part, l) -> HealthSigns.changes(part, l.map { it.second.id to dayMs(it.second.date) }, points).flatMap { (id, x) -> x.map { byId.getValue(id) to it } } }
        .sortedByDescending { it.first.second.date }.take(2)
    fun t(r: HealthSigns.Rule, x: Double) = HealthSigns.text(r, x, unit)
    return changed.map { (s, x) -> Insight("${x.rule.label} since ${s.first}", prettyDate(s.second.date), x.rule, "${t(x.rule, x.before)} in the two weeks before, ${t(x.rule, x.after)} in the last two weeks.") } +
        HealthSigns.now(points).filter { !it.healthy }.map { Insight("${it.rule.label}: keep an eye on it", "Last two weeks", it.rule, "Now ${t(it.rule, it.value)}, ${HealthSigns.range(it.rule, unit)}.") }
}

/** Those cards, each with the reading's weekly graph and what happened to its part marked on it. */
fun LazyListScope.insightItems(c: AlphaColors, cards: List<Insight>, points: Map<String, List<HealthPoint>>, codes: List<DiagCode>, events: List<DiagEvent>, services: List<Pair<String, Entry>>, unit: String, onOpen: (String) -> Unit) {
    for ((i, card) in cards.withIndex()) item(key = "insight-$i-${card.rule.key}") {
        val r = card.rule; val p = Pids.byKey.getValue(r.reading); val symbol = Pids.show(p, 0.0, unit).second
        val weekly = remember(points) { HealthSigns.weekly(r, points[r.key].orEmpty()) }
        fun about(code: String) = FrodoGraph.relatedComponents(code).any { it in r.parts }
        val from = weekly.firstOrNull()?.at ?: 0L
        val marks = (codes.filter { about(it.code) }.map { Mark(isoMillis(it.first_seen) ?: 0L, "${it.code} found", CODE) } +
            events.filter { e -> e.codes.split(',').any { it.isNotEmpty() && about(it) } }.map { Mark(isoMillis(it.at) ?: 0L, "Cleared", c.acc, hollow = true) } +
            services.filter { it.second.type_key in r.parts }.map { Mark(dayMs(it.second.date), it.first, c.maint) }).filter { it.at >= from }.sortedBy { it.at }
        AlphaCard(c) {
            AText(card.title, c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
            AText(card.sub, c.ink3, 11.sp)
            TrendChart(weekly.map { it.at to Pids.show(p, it.value, unit).first }, "${r.label} by week", "Touch the graph to read a week.", { Pids.format(p, it) + Pids.suffix(symbol) },
                suffix = if (symbol == "%") "%" else if (symbol.startsWith("°")) "°" else "", least = Math.pow(10.0, -p.decimals.toDouble()), marks = marks,
                limits = listOfNotNull(r.low, r.high).map { Pids.show(p, it, unit).first }) { "Week of ${shortDay(it)}" }
            ChartLegend(marks.map { it.copy(name = "${it.name}, ${shortDay(it.at)}") }, HealthSigns.range(r, unit))
            AText(card.text, c.ink2, 12.5.sp)
            AText("See Every Reading ›", c.acc, 13.sp, FontWeight.SemiBold, modifier = Modifier.fillMaxWidth().clickable { onOpen(r.reading) }.heightIn(min = 44.dp).padding(vertical = 12.dp))
        }
    }
}

/** What Pulse Readings shows: the words searched for, the open groups and the pinned readings (the same pins as Pulse's Live page). */
class ReadingsView(val query: String, val onQuery: (String) -> Unit, val open: Set<String>, val onToggle: (String) -> Unit, val pins: List<String>, val onPin: (String) -> Unit)

/** The readings whose name or heading has every word of [query]. */
fun searchReadings(shown: List<Pid>, query: String): List<Pid> {
    val titles = Pids.GROUPS.toMap(); val words = query.lowercase().split(' ').filter { it.isNotBlank() }
    return shown.filter { p -> val name = "${p.label} ${titles[p.group].orEmpty()}".lowercase(); words.all { it in name } }
}

/** "Pulse Readings" in Frodo (D204): a search box that stays at the top, the pinned readings, then a group for each part of the car that folds.
 *  Tapping a reading opens it (FrodoReading.kt). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun LazyListScope.pulseReadingsItems(c: AlphaColors, readings: List<ReadingSummary>, unit: String, view: ReadingsView, onOpen: (String) -> Unit) {
    if (readings.isEmpty()) {
        item {
            AlphaCard(c) {
                AText("No readings saved yet", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                AText("Connect the adapter on the Pulse tab. While it's connected, a reading of each value is saved every minute and shows here.", c.ink2, 13.sp)
            }
        }
        return
    }
    val byKey = readings.associateBy { it.key }
    val first = readings.minOf { it.firstAt }; val last = readings.maxOf { it.lastAt }
    // the standard readings in their usual order, then the manufacturer's by name, all under the Pulse tab's headings
    val shown = Pids.SHOWN.filter { it.key in byKey } + readings.mapNotNull { it.pid }.filter { it.key !in Pids.byKey }.sortedBy { it.label.lowercase() }
    stickyHeader(key = "find") {
        Box(Modifier.fillMaxWidth().background(c.l0).padding(vertical = 4.dp)) {
            OutlinedTextField(view.query, view.onQuery, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(12.dp),
                label = { NoCopy { Text("Search ${shown.size} readings") } }, leadingIcon = { UiIcon("search") },
                trailingIcon = if (view.query.isEmpty()) null else ({ IconButton({ view.onQuery("") }) { UiIcon("x", description = "Clear search") } }))
        }
    }
    fun rows(at: String, l: List<Pid>) { for (p in l) item(key = "$at-${p.key}") { ReadingRow(c, p, byKey.getValue(p.key), unit, p.key in view.pins, { view.onPin(p.key) }) { onOpen(p.key) } } }
    if (view.query.isNotBlank()) {
        val found = searchReadings(shown, view.query)
        item(key = "found") { AText(if (found.isEmpty()) "No reading has that name." else "${found.size} found", c.ink3, 12.sp) }
        rows("f", found)
        return
    }
    val pinned = view.pins.mapNotNull { k -> shown.firstOrNull { it.key == k } }
    if (pinned.isNotEmpty()) { item(key = "pinned") { AText("Pinned", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head) }; rows("p", pinned) }
    item(key = "all") {
        Column {
            AText("All ${shown.size} readings", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
            AText("${readings.sumOf { it.count }} values saved · ${prettyDate(java.time.Instant.ofEpochMilli(first).toString().take(10))} to ${prettyDate(java.time.Instant.ofEpochMilli(last).toString().take(10))}", c.ink3, 11.sp)
        }
    }
    for ((group, title) in Pids.GROUPS) {
        val l = shown.filter { it.group == group }
        if (l.isEmpty()) continue
        val on = group in view.open
        item(key = "pg-$group") {
            AlphaCard(c, Modifier.clickable(onClickLabel = if (on) "Fold" else "Unfold") { view.onToggle(group) }.semantics(mergeDescendants = true) { stateDescription = if (on) "Open" else "Folded" }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        AText(title, c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                        AText(l.take(3).joinToString(", ") { it.label } + if (l.size > 3) " …" else "", c.ink3, 11.sp, maxLines = 1)
                    }
                    AText(l.size.toString(), c.ink2, 13.sp)
                    val turn by animateFloatAsState(if (on) 180f else 0f, label = "fold")
                    Box(Modifier.rotate(turn)) { UiIcon("chevron_down") }
                }
            }
        }
        if (on) rows("g", l)
    }
}

/** One reading on one line: its name, the shape of its newest values, the last one, and a star that pins it. */
@Composable
private fun ReadingRow(c: AlphaColors, p: Pid, r: ReadingSummary, unit: String, pinned: Boolean, onPin: () -> Unit, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Open ${p.label}", onClick = onOpen).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AText(p.label, c.ink, 14.sp, modifier = Modifier.weight(1f), maxLines = 2)
        // Sparkline takes whole numbers: stretch the range to 1000 steps so a sensor that moves by hundredths still draws its shape.
        val lo = r.recent.min(); val span = (r.recent.max() - lo).takeIf { it > 0 } ?: 1.0
        Box(Modifier.width(62.dp)) { Sparkline(r.recent.map { Math.round((it - lo) / span * 1000 + 1) }, c) }
        AText(Pids.text(p, r.latest, unit), c.ink, 14.sp, FontWeight.SemiBold, maxLines = 1)
        Box(Modifier.size(44.dp).clickable(onClickLabel = if (pinned) "Unpin" else "Pin", onClick = onPin).semantics { contentDescription = if (pinned) "Unpin ${p.label}" else "Pin ${p.label}" }, contentAlignment = Alignment.Center) {
            AText(if (pinned) "★" else "☆", if (pinned) c.acc else c.ink3, 18.sp)
        }
    }
}

/** Frodo's "Trouble Codes": every code ever read (newest first) and each clear, as a timeline. */
fun LazyListScope.troubleCodesItems(nav: NavHostController, c: AlphaColors, vehicleId: String, codes: List<DiagCode>, events: List<DiagEvent>, unit: String, current: Int?, services: List<Pair<String, Entry>>, since: String?, onClear: (DiagEvent) -> Unit) {
    if (codes.isEmpty() && events.isEmpty()) {
        item {
            AlphaCard(c) {
                AText("No trouble codes read yet", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                AText("Codes the adapter reads, and each time they're cleared, show here as a timeline.", c.ink2, 13.sp)
            }
        }
        return
    }
    // when each code was found and cleared, next to the work done, on one line (D191)
    item {
        val at = { iso: String -> isoMillis(iso) ?: 0L }
        val start = (codes.map { at(it.first_seen) } + events.map { at(it.at) } + listOfNotNull(since?.let(at))).filter { it > 0 }.minOrNull() ?: return@item
        val end = maxOf(System.currentTimeMillis(), start + 86_400_000)
        val lanes = remember(codes, events, services) { listOf(
            Lane("Codes found", CODE, codes.map { LaneDot(at(it.first_seen), "${it.code} · ${it.description}", it.mileage) }),
            Lane("Codes cleared", c.acc, events.map { LaneDot(at(it.at), "Codes cleared: " + clearedWhat(it).replaceFirstChar { x -> if (it.codes.isBlank()) x.lowercaseChar() else x }, it.mileage) }),
            Lane("Services", c.maint, services.map { (name, e) -> LaneDot(java.time.LocalDate.parse(e.date).atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(), name, e.mileage) }.filter { it.at in start..end })) }
        var picked by remember(lanes) { mutableStateOf<LaneDot?>(null) }
        AlphaCard(c) {
            AText("When the codes were cleared", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
            val driven = events.maxByOrNull { it.at }?.mileage?.let { m -> current?.let { it - m } }?.takeIf { it >= 0 }
            AText(listOfNotNull("${events.size} clear${if (events.size == 1) "" else "s"}", driven?.let { "${miles(it, unit)} since the last one" }).joinToString(" · "), c.ink3, 11.sp)
            LanesChart(lanes, start, end, picked) { picked = it }
            val p = picked
            if (p == null) AText("Touch a dot to see what it is.", c.ink3, 12.sp)
            else Column {
                AText(p.title, c.acc, 13.sp)
                AText(listOfNotNull(prettyDay(java.time.Instant.ofEpochMilli(p.at).toString()), p.mileage?.let { miles(it, unit) }).joinToString(" · "), c.ink2, 12.sp)
            }
        }
    }
    item {
        val rows: List<Pair<String, Any>> = (codes.map { it.first_seen to it } + events.map { it.at to it }).sortedByDescending { it.first }
        AlphaCard(c) {
            AText("Codes over time", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
            rows.forEach { (at, x) ->
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { if (x is DiagEvent) onClear(x) else nav.navigate("code/$vehicleId/${(x as DiagCode).code}") }, verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (x) {
                        is DiagCode -> {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(if (x.open) CODE else c.ink3))
                            Column(Modifier.weight(1f)) {
                                AText("${x.code} · ${x.description}", c.ink, 13.sp, maxLines = 2)
                                AText(listOfNotNull(prettyDay(at), x.mileage?.let { miles(it, unit) }, if (x.open) "open" else (if (x.cleared_by == "car") "went away" else "cleared") + " " + prettyDay(x.cleared_at.orEmpty())).joinToString(" · "), c.ink3, 11.sp)
                            }
                        }
                        is DiagEvent -> {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(c.acc))
                            Column(Modifier.weight(1f)) {
                                AText("Codes cleared: " + clearedWhat(x), c.ink, 13.sp)
                                AText(listOfNotNull(prettyDay(at), x.mileage?.let { miles(it, unit) }).joinToString(" · "), c.ink3, 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
