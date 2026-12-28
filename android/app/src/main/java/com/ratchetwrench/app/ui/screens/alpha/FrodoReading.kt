// FrodoReading.kt — one of Pulse's readings, opened from its graph in Frodo (D203): each drive with every saved value, what else the car
// said at the moment you touch, another reading beside it, and all drives next to each other.
package com.ratchetwrench.app.ui.screens.alpha

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.ObdSnapshot
import com.ratchetwrench.app.data.moments
import com.ratchetwrench.app.domain.obd.Compare
import com.ratchetwrench.app.domain.obd.DriveStat
import com.ratchetwrench.app.domain.obd.Pid
import com.ratchetwrench.app.domain.obd.Pids
import com.ratchetwrench.app.domain.obd.ReadingDrive
import com.ratchetwrench.app.domain.obd.ReadingHistory
import com.ratchetwrench.app.domain.obd.Trips
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.TopBar
import com.ratchetwrench.app.ui.miles
import com.ratchetwrench.app.ui.safeBack
import com.ratchetwrench.app.ui.screens.pulse.TrendChart
import com.ratchetwrench.app.ui.screens.pulse.startOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val CLOCK = DateTimeFormatter.ofPattern("h:mm:ss a", Locale.US)
private fun clock(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(CLOCK)
private fun lasted(d: ReadingDrive) = ((d.to - d.from) / 60_000).let { if (it < 1) "under a minute" else "$it min" }

/** The drives with this reading, and every reading's name (the manufacturer's list is long, so it is looked up off the screen's thread). */
private class History(val pid: Pid?, val drives: List<ReadingDrive>, val names: Map<String, Pid>, val stats: List<DriveStat>)

@Composable
fun FrodoReadingScreen(nav: NavHostController, vehicleId: String, key: String) {
    val repo = LocalRepo.current; val c = alphaColors()
    val vehicle by repo.db.vehicles().observe(vehicleId).collectAsState(initial = null)
    val history by remember(vehicleId, key) {
        combine(repo.db.diag().observeSnapshots(vehicleId), repo.db.diag().observeSavedDrives(vehicleId)) { l, kept -> l to kept }.conflate().map { (l, kept) ->
            val moments = l.moments(); val split = ReadingHistory.split(moments)
            History(Pids.find(key), ReadingHistory.inDrives(key, split), moments.flatMapTo(HashSet()) { it.second.keys }.mapNotNull { k -> Pids.find(k)?.let { k to it } }.toMap(),
                DriveStat.join(kept.map { it.stat() }, split.map { DriveStat.of(it) }))
        }.flowOn(Dispatchers.Default)
    }.collectAsState(initial = null)
    var all by rememberSaveable { mutableStateOf(false) }
    var start by rememberSaveable { mutableStateOf<Long?>(null) }       // the drive shown; null = the newest
    var picked by rememberSaveable { mutableStateOf<Long?>(null) }
    var beside by rememberSaveable { mutableStateOf<String?>(null) }
    val h = history; val p = h?.pid; val unit = vehicle?.mileage_unit ?: "mi"
    Scaffold(topBar = { TopBar(p?.label ?: "Reading", onBack = { nav.safeBack() }) }) { pad ->
        if (h == null || vehicle == null) return@Scaffold
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (p == null || h.drives.isEmpty()) {
                item { AlphaCard(c) { AText("Nothing saved yet", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head); AText("Readings are saved once a minute while the adapter is connected.", c.ink2) } }
                return@LazyColumn
            }
            val state = p.measure.startsWith("pick:")    // on/off, a gear: an average means nothing
            fun show(x: Double) = if (state) x else Pids.show(p, x, unit).first
            fun text(x: Double) = Pids.text(p, x, unit)
            val at = h.drives.indexOfFirst { it.from == start }.takeIf { it >= 0 } ?: h.drives.lastIndex
            val d = h.drives[at]
            fun open(x: ReadingDrive) { start = x.from; picked = null; all = false }
            item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Chip(c, "One drive", !all) { all = false }; Chip(c, "All drives (${h.drives.size})", all) { all = true } } }
            if (all && !state) item(key = "compare") {
                // distances in the owner's unit
                val per = if (unit == "mi") Trips.KM_PER_MILE else 1.0
                val pairs = remember(h, per) { Compare.of(key, h.stats, listOf(500, 1_000, 5_000, 10_000, 25_000, 50_000).map { it * per }) }
                AlphaCard(c) {
                    AText("Now and before", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                    if (pairs.isEmpty()) {
                        val reach = Math.round(Compare.reach(h.stats) / per).toInt()
                        AText("Your readings go back about ${miles(reach, unit)}. From about ${miles(400, unit)} on, this compares now with 500 $unit ago, then with 1,000, 5,000 and more.", c.ink2, 13.sp)
                    } else {
                        val now = pairs.first().now
                        for ((title, s) in listOf("Now" to now) + pairs.map { "About ${miles(Math.round(it.ago / per).toInt(), unit)} ago" to it.then }) Column(Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth()) {
                                AText(title, c.ink2, 13.sp, modifier = Modifier.weight(1f)); AText(text(s.average), c.ink, 15.sp, FontWeight.SemiBold)
                            }
                            AText("low ${text(s.low)} · high ${text(s.high)}", c.ink3, 11.sp)
                        }
                        AText("The big number is the average. Weather and the kind of driving change these too, so look for a difference that stays.", c.ink3, 11.sp)
                    }
                }
            }
            if (all) {
                val series = h.stats.mapNotNull { s -> s.readings[key]?.let { s.from to it } }
                if (series.size > 1 && !state) item {
                    AlphaCard(c) {
                        AText("Average of each drive", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                        TrendChart(series.map { (t, s) -> t to show(s.average) }, "${p.label}, the average of each drive", "Hold or slide on the graph to read a drive.", { graph(p, unit, it) },
                            axes = sides(p, unit, "date"), least = Math.pow(10.0, -p.decimals.toDouble())) { startOf(it) }
                    }
                }
                item {
                    AlphaCard(c) {
                        AText("Every drive", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                        AText("Tap one to open it.", c.ink3, 11.sp)
                        val older = series.count { (t, _) -> t < h.drives.first().from }
                        if (older > 0 && !state) AText("$older older drives are kept as a summary: they are in the graph above.", c.ink3, 11.sp)
                        h.drives.reversed().take(200).forEach { x ->
                            Column(Modifier.fillMaxWidth().clickable { open(x) }.heightIn(min = 48.dp).padding(vertical = 4.dp)) {
                                AText("${startOf(x.from)} · ${lasted(x)}", c.acc, 13.sp)
                                AText(if (state) "${x.points.size} saved" else "low ${text(x.low.value)} · average ${text(x.average)} · high ${text(x.high.value)}", c.ink2, 12.sp)
                            }
                        }
                    }
                }
                return@LazyColumn
            }
            item {
                AlphaCard(c) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            AText("Drive of ${startOf(d.from)}", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                            AText("${lasted(d)} · ${d.points.size} saved, about one a minute", c.ink3, 11.sp)
                        }
                        if (at > 0) Chip(c, "‹", false, desc = "Earlier drive") { open(h.drives[at - 1]) }
                        if (at < h.drives.lastIndex) Chip(c, "›", false, desc = "Later drive") { open(h.drives[at + 1]) }
                    }
                    if (d.points.size > 1) TrendChart(d.points.map { it.at to show(it.value) }, "${p.label} in this drive", "Hold or slide on the graph to see that moment.", { graph(p, unit, it) },
                        least = Math.pow(10.0, -p.decimals.toDouble()), ends = clock(d.points.first().at) to clock(d.points.last().at),
                        mid = clock((d.points.first().at + d.points.last().at) / 2), axes = sides(p, unit, "time of day"), picked = picked, onPick = { picked = it }) { clock(it) }
                    else AText("${text(d.points[0].value)} at ${clock(d.points[0].at)}", c.ink, 15.sp)
                    if (!state) for ((name, x) in listOf("High" to d.high, "Low" to d.low)) Row(Modifier.fillMaxWidth().clickable { picked = x.at }.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                        AText("$name ${text(x.value)}", c.ink, 13.sp, FontWeight.SemiBold, modifier = Modifier.weight(1f)); AText(clock(x.at), c.acc, 12.sp)
                    }
                    if (!state) AText("Average ${text(d.average)}", c.ink2, 12.5.sp)
                }
            }
            picked?.takeIf { it in d.from..d.to }?.let { t ->
                item(key = "moment") {
                    val around = remember(d, t) { d.around(t) }
                    AlphaCard(c) {
                        AText("The car at ${clock(t)}", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                        around[ObdSnapshot.MILEAGE]?.let { AText("At about ${miles(Math.round(if (unit == "mi") it / Trips.KM_PER_MILE else it).toInt(), unit)}", c.ink3, 11.sp) }
                        val shown = around.keys.filter { it in h.names && !Trips.isOwn(it) && it != ObdSnapshot.MILEAGE }
                        ((Pids.SHOWN.map { it.key }.filter { it in shown }) + shown.filter { it !in Pids.byKey }.sortedBy { h.names.getValue(it).label.lowercase() }).forEach { k ->
                            val q = h.names.getValue(k)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                AText(q.label, if (k == key) c.acc else c.ink2, 13.sp, modifier = Modifier.weight(1f)); AText(Pids.text(q, around.getValue(k), unit), c.ink, 13.sp, FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            val others = d.others(key)
            val other = beside?.takeIf { it in others } ?: others.firstOrNull()
            if (other != null && d.points.size > 1) item {
                val q = Pids.byKey.getValue(other)
                AlphaCard(c) {
                    AText("Beside it", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { others.forEach { k -> Chip(c, Pids.byKey.getValue(k).label, k == other) { beside = k } } }
                    TrendChart(d.other(other).map { it.at to Pids.show(q, it.value, unit).first }, "${q.label} in this drive", "The same drive and the same moment as above.", { graph(q, unit, it) },
                        least = Math.pow(10.0, -q.decimals.toDouble()), ends = clock(d.other(other).first().at) to clock(d.other(other).last().at),
                        mid = clock((d.other(other).first().at + d.other(other).last().at) / 2), axes = sides(q, unit, "time of day"), picked = picked, onPick = { t -> picked = d.points.minBy { kotlin.math.abs(it.at - t) }.at }) { clock(it) }
                }
            }
            item(key = "every") { AText("Every reading of this drive", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head) }
            itemsIndexed(d.points, key = { i, _ -> "r$i" }) { _, x ->
                Row(Modifier.fillMaxWidth().clickable { picked = x.at }.heightIn(min = 44.dp).semantics(mergeDescendants = true) { contentDescription = "${clock(x.at)}, ${text(x.value)}" }, verticalAlignment = Alignment.CenterVertically) {
                    AText(clock(x.at), if (x.at == picked) c.acc else c.ink2, 13.sp, modifier = Modifier.weight(1f)); AText(text(x.value), if (x.at == picked) c.acc else c.ink, 13.sp, FontWeight.SemiBold)
                }
            }
        }
    }
}

/** A value already in the owner's unit. */
private fun graph(p: Pid, unit: String, shown: Double) = if (p.measure.startsWith("pick:")) Pids.text(p, shown, unit) else Pids.format(p, shown) + Pids.suffix(Pids.show(p, 0.0, unit).second)

/** What a graph's two sides are. */
private fun sides(p: Pid, unit: String, across: String): String {
    val u = Pids.show(p, 0.0, unit).second
    return "Up the side: ${p.label}" + (if (u.isEmpty() || p.measure.startsWith("pick:")) "" else " in $u") + ". Along the bottom: $across."
}
