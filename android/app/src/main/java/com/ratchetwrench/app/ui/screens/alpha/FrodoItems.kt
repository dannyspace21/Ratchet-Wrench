// FrodoItems.kt — "Will It Work, Frodo?" (D141): Sauron's test copy.  Frodo shows everything Sauron shows, plus what Pulse knows:
// the saved readings (Pulse Readings), every trouble code and clear (Trouble Codes), and both in the knowledge graph.
// Sauron itself only gains the Diagnostics card on its overview (codes found, open, times cleared), because History feeds it.
package com.ratchetwrench.app.ui.screens.alpha

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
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
import com.ratchetwrench.app.data.Telemetry
import com.ratchetwrench.app.domain.obd.Pids
import com.ratchetwrench.app.ui.miles
import com.ratchetwrench.app.ui.prettyDate
import com.ratchetwrench.app.ui.screens.pulse.diagSummary

private val CODE = Color(0xFFF97316)

/** The card at the top of Frodo that says what it is. */
fun LazyListScope.frodoHeader(c: AlphaColors) {
    item {
        AlphaCard(c) {
            AText("Will It Work, Frodo?", c.ink, 18.sp, FontWeight.SemiBold, AlphaFonts.head)
            AText("Sauron's test copy: the same views, plus what Pulse reads from the car (saved readings and trouble codes), in the charts and the knowledge graph. Sauron itself isn't changed.", c.ink2, 12.5.sp)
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
            val facts = listOfNotNull(s.lastCleared?.let { "last cleared ${prettyDate(it.take(10))}" }, s.mostFrequent?.takeIf { it.second > 1 }?.let { "${it.first} seen ${it.second} times" })
            if (facts.isNotEmpty()) AText(facts.joinToString(" · "), c.ink2, 12.sp)
        }
    }
}

/** Frodo's "Pulse Readings": each saved reading over time (min, average, newest) with a small chart. */
fun LazyListScope.pulseReadingsItems(c: AlphaColors, telemetry: List<Telemetry>, unit: String) {
    if (telemetry.isEmpty()) {
        item {
            AlphaCard(c) {
                AText("No readings saved yet", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                AText("Connect the adapter on the Pulse tab. While it's connected, a reading of each value is saved every minute and shows here.", c.ink2, 13.sp)
            }
        }
        return
    }
    val byKey = telemetry.groupBy { it.key }
    val first = telemetry.minOf { it.at }; val last = telemetry.maxOf { it.at }
    item {
        AText("${telemetry.size} readings saved · ${prettyDate(java.time.Instant.ofEpochMilli(first).toString().take(10))} to ${prettyDate(java.time.Instant.ofEpochMilli(last).toString().take(10))}", c.ink3, 11.sp)
    }
    for (p in Pids.ALL) {
        val rows = byKey[p.key] ?: continue
        item(key = "pr-${p.key}") {
            val vals = rows.sortedBy { it.at }.map { Pids.show(p, it.value, unit).first }
            val u = Pids.show(p, 0.0, unit).second
            fun f(x: Double) = Pids.format(p, x) + (if (u == "%" || u.startsWith("°")) u else " $u")
            AlphaCard(c) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    AText(p.label, c.ink, 15.sp, FontWeight.Medium, AlphaFonts.head, Modifier.weight(1f))
                    AText(f(vals.last()), c.ink, 15.sp, FontWeight.SemiBold)
                }
                AText("low ${f(vals.min())} · average ${f(vals.average())} · high ${f(vals.max())} · ${vals.size} saved", c.ink3, 11.sp)
                // Sparkline takes whole numbers: scale by 10 so a decimal value (volts) still draws its shape.
                val lo = vals.min()
                Sparkline(vals.takeLast(240).map { Math.round((it - lo) * 10 + 1) }, c)
            }
        }
    }
}

/** Frodo's "Trouble Codes": every code ever read (newest first) and each clear, as a timeline. */
fun LazyListScope.troubleCodesItems(nav: NavHostController, c: AlphaColors, vehicleId: String, codes: List<DiagCode>, events: List<DiagEvent>, unit: String) {
    if (codes.isEmpty() && events.isEmpty()) {
        item {
            AlphaCard(c) {
                AText("No trouble codes read yet", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                AText("Codes the adapter reads, and each time they're cleared, show here as a timeline.", c.ink2, 13.sp)
            }
        }
        return
    }
    item {
        val rows: List<Pair<String, Any>> = (codes.map { it.first_seen to it } + events.map { it.at to it }).sortedByDescending { it.first }
        AlphaCard(c) {
            AText("Codes over time", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
            rows.forEach { (at, x) ->
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { nav.navigate("codes/$vehicleId") }, verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (x) {
                        is DiagCode -> {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(if (x.open) CODE else c.ink3))
                            Column(Modifier.weight(1f)) {
                                AText("${x.code} · ${x.description}", c.ink, 13.sp, maxLines = 2)
                                AText(listOfNotNull(prettyDate(at.take(10)), x.mileage?.let { miles(it, unit) }, if (x.open) "open" else (if (x.cleared_by == "car") "went away" else "cleared") + " " + prettyDate(x.cleared_at?.take(10))).joinToString(" · "), c.ink3, 11.sp)
                            }
                        }
                        is DiagEvent -> {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(c.acc))
                            Column(Modifier.weight(1f)) {
                                AText("Codes cleared" + if (x.codes.isNotBlank()) ": ${x.codes.replace(",", ", ")}" else "", c.ink, 13.sp)
                                AText(listOfNotNull(prettyDate(at.take(10)), x.mileage?.let { miles(it, unit) }).joinToString(" · "), c.ink3, 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
