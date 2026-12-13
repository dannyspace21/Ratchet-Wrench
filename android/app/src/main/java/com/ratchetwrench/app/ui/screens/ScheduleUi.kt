// ScheduleUi.kt — the Service Schedule (issues #82, #118), the same screens as the web app:
// Find it / Read it (DocImport), the review grid with tick boxes, then two layouts behind a switch —
// the Mileage grid (every service, one column per milestone) and Next due — plus the reminder card for
// the next milestone, How You Drive, Set Up Schedule (one question per screen), the item sheet, the
// documents with their status, and the fit check.  What is due comes from domain/Schedule.kt and
// domain/ScheduleGrid.kt (the same rules as the web app).  Everything is read and works on the phone,
// offline, and syncs.
package com.ratchetwrench.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.domain.Catalog
import com.ratchetwrench.app.data.Api
import com.ratchetwrench.app.ui.PageTransition
import com.ratchetwrench.app.data.PdfText
import com.ratchetwrench.app.data.ScheduleDoc
import com.ratchetwrench.app.data.ScheduleItem
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.domain.GridLine
import com.ratchetwrench.app.domain.SchedLine
import com.ratchetwrench.app.domain.ScheduleGrid
import com.ratchetwrench.app.ui.Segmented
import com.ratchetwrench.app.domain.SchedRecord
import com.ratchetwrench.app.domain.SchedRow
import com.ratchetwrench.app.domain.SchedVehicle
import com.ratchetwrench.app.domain.Schedule
import com.ratchetwrench.app.ui.Field
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.Pill
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.TopBar
import com.ratchetwrench.app.ui.UiIcon
import com.ratchetwrench.app.ui.miles
import com.ratchetwrench.app.ui.prettyDate
import com.ratchetwrench.app.ui.safeBack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.io.File
import java.time.LocalDate

private val STATE_LABEL = mapOf("overdue" to "Overdue", "soon" to "Due Soon", "car" to "Set by Car", "oil" to "With Oil Change",
    "ok" to "Upcoming", "unknown" to "Not Started", "manual" to "See Manual", "done" to "Complete")
private val DOC_TYPE = mapOf("owners_manual" to "Owner's Manual", "maintenance_guide" to "Maintenance Guide", "service_book" to "Service Book", "supplement" to "Supplement")
private val DOC_STATE = mapOf("included" to "Schedule in It", "points_elsewhere" to "Points to Guide", "partial" to "Partly", "none_found" to "None Found")

private fun num(d: Double) = "%,d".format(d.toLong())

/** A rule as the manual states it: (first, then). */
fun scheduleRuleText(rule: String): Pair<String?, String> {
    val r = Schedule.parseRule(rule)
    val u = r.u ?: "mi"
    fun both(d: Double?, m: Int?) = listOfNotNull(d?.let { "${num(it)} $u" }, m?.let { "$it month${if (it == 1) "" else "s"}" }).joinToString(" or ")
    return when (r.t) {
        "every" -> (if (r.fd != null || r.fm != null) both(r.fd, r.fm) else null) to "Every ${both(r.d, r.m)}"
        "points" -> {
            // Short, with the pattern it keeps past the book's last point (D148): "Every 7,500 mi", "At 30,000, 60,000 … then every 30,000 mi".
            fun n(x: Long) = "%,d".format(java.util.Locale.US, x)
            val pts = r.dl.map { it.toLong() }.toSortedSet().toList()
            val gaps = pts.zipWithNext { a, b -> b - a }
            if (gaps.isNotEmpty() && gaps.all { it == gaps[0] }) {
                if (pts[0] == gaps[0]) null to "Every ${n(gaps[0])} $u" else "${n(pts[0])} $u" to "Every ${n(gaps[0])} $u"
            } else {
                val shown = if (pts.size > 4) pts.take(3).joinToString(", ") { n(it) } + " … " + n(pts.last()) else pts.joinToString(", ") { n(it) }
                val period = com.ratchetwrench.app.domain.ScheduleGrid.pointsPeriod(pts)
                null to "At $shown $u" + (period?.let { ", then every ${n(it)} $u" } ?: "")
            }
        }
        "with" -> null to "With every oil change"
        "monitor" -> null to "When the car's maintenance reminder comes on" + (if (r.d != null || r.m != null) ", at most every ${both(r.d, r.m)}" else "")
        else -> null to "As stated in the manual"
    }
}

/** When a line is due, in words (the web app's dueText). */
fun scheduleDueText(r: SchedRow, unit: String): String {
    val d = r.due
    val at = listOfNotNull(d.dueD?.let { "at ${miles(it.toInt(), unit)}" }, d.dueDate?.let { "by ${prettyDate(it)}" }).joinToString(" or ")
    return when (d.state) {
        "overdue" -> if (d.leftD != null && d.leftD < 0) "Overdue by ${miles((-d.leftD).toInt(), unit)}" else "Overdue since ${prettyDate(d.dueDate)}"
        "soon", "ok" -> "Due $at" + (if (d.leftD != null && d.leftD >= 0) " · ${miles(d.leftD.toInt(), unit)} left" else "")
        "car" -> "When the car's maintenance reminder comes on" + (if (at.isNotEmpty()) ", at the latest $at" else "")
        "oil" -> "With every oil change"
        "done" -> "Every scheduled point is done"
        "manual" -> "See the page in the manual"
        else -> "Log it once to start counting"
    }
}

fun ScheduleItem.toLine() = SchedLine(id, name, rule, type_key, review, duty, applies, sort, deleted_at != null)
fun Vehicle.toSched() = SchedVehicle(current_mileage?.toLong(), mileage_unit, purchase_type, purchase_date)

@Composable
private fun statePill(state: String) {
    val x = LocalExtra.current
    val label = STATE_LABEL[state] ?: state
    when (state) {
        "overdue" -> Pill(label, x.repairSoft, x.repair)
        "soon" -> Pill(label, x.warnSoft, x.warn)
        "ok", "done" -> Pill(label, x.okSoft, x.ok)
        "car", "oil" -> Pill(label, x.inspectSoft, x.inspect)
        else -> Pill(label, MaterialTheme.colorScheme.surfaceVariant, x.muted)
    }
}

@Composable
private fun stateColor(state: String): Color {
    val x = LocalExtra.current
    return when (state) { "overdue" -> x.repair; "soon" -> x.warn; "ok", "done" -> x.ok; "car", "oil" -> x.inspect; else -> x.muted }
}

/** The Service Schedule button's pill on Specs: how many items are overdue or due soon. */
@Composable
fun ScheduleCountPill(v: Vehicle) {
    val repo = LocalRepo.current
    val items by repo.db.schedule().observeItems(v.id).collectAsState(initial = emptyList())
    val settings by repo.db.schedule().observeSettings(v.id).collectAsState(initial = null)
    val history by repo.db.entries().observeFor(v.id).collectAsState(initial = emptyList())
    if (items.isEmpty()) return
    val rows = Schedule.view(items.map { it.toLine() }, history.map { SchedRecord(it.type_key, it.date, it.mileage?.toLong(), it.deleted_at != null) },
        settings?.conditions, settings?.answers, v.toSched(), LocalDate.now().toString())
    val over = rows.count { it.due.state == "overdue" }
    val soon = rows.count { it.due.state == "soon" }
    val x = LocalExtra.current
    if (over > 0) Pill("$over Overdue", x.repairSoft, x.repair) else if (soon > 0) Pill("$soon Soon", x.warnSoft, x.warn)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleScreen(nav: NavHostController, vehicleId: String) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    val v = repo.db.vehicles().observe(vehicleId).collectAsState(initial = null).value
    val docs by repo.db.schedule().observeDocs(vehicleId).collectAsState(initial = emptyList())
    val items by repo.db.schedule().observeItems(vehicleId).collectAsState(initial = emptyList())
    val settings by repo.db.schedule().observeSettings(vehicleId).collectAsState(initial = null)
    val history by repo.db.entries().observeFor(vehicleId).collectAsState(initial = emptyList())
    val vehicles by repo.db.vehicles().observeAll().collectAsState(initial = emptyList())
    val key = com.ratchetwrench.app.data.DocReads.key(vehicleId, "schedule")
    val read by com.ratchetwrench.app.data.DocReads.state(key).collectAsState()
    val has = rememberImported(vehicleId)
    var sheet by remember { mutableStateOf<String?>(null) }          // item:<id> | drive | docs | fit:<id>
    var mode by rememberSaveable { mutableStateOf("list") }          // list | setup | review
    var reviewDoc by rememberSaveable { mutableStateOf<String?>(null) }
    var importing by rememberSaveable { mutableStateOf(false) }
    var layout by rememberSaveable { mutableStateOf("grid") }        // grid | next (issue #118)
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    // A read that finished: its services open for review, or it says why there are none.
    LaunchedEffect(read) {
        val r = ((read as? com.ratchetwrench.app.data.DocReads.State.Done)?.result as? com.ratchetwrench.app.data.DocResult.Schedule) ?: return@LaunchedEffect
        com.ratchetwrench.app.data.DocReads.clear(key)
        val d = r.doc
        val n = repo.db.schedule().itemsOf(d.id).count { it.review == "pending" }
        error = when {
            d.fit == "mismatch" -> "${d.title.ifBlank { "This document" }} is for a different vehicle, so its items aren't used."
            n > 0 -> null
            d.state == "points_elsewhere" -> "${d.title.ifBlank { "This document" }} puts the schedule in another document" + (if (d.points_to.isNotBlank()) ": ${d.points_to}" else "") + ". Read that one too."
            repo.db.schedule().itemsOf(d.id).isNotEmpty() -> "Everything in it was already checked."
            else -> "No maintenance schedule was found in ${d.title.ifBlank { "it" }}."
        }
        if (n > 0 && d.fit != "mismatch") { reviewDoc = d.id; mode = "review"; importing = false }
    }
    // The services due at the next milestone go to Reminders by themselves (also done whenever the mileage changes).
    LaunchedEffect(v?.current_mileage, items.size) { runCatching { repo.addDueReminders(vehicleId) } }
    if (v == null) return
    val unit = v.mileage_unit
    val inUse = docs.filter { it.in_use }
    val useItems = items.filter { i -> inUse.any { it.id == i.doc_id } }
    val pending = useItems.filter { it.review == "pending" }
    val accepted = useItems.any { it.review == "accepted" }
    val qs = Schedule.questions(useItems.map { it.toLine() }, settings?.answers)
    val rows = Schedule.view(useItems.map { it.toLine() }, history.map { SchedRecord(it.type_key, it.date, it.mileage?.toLong(), it.deleted_at != null) },
        settings?.conditions, settings?.answers, v.toSched(), LocalDate.now().toString())
    val shown = Schedule.shown(useItems.map { it.toLine() }, settings?.conditions, settings?.answers)
    val byId = items.associateBy { it.id }
    val reviewing = reviewDoc?.let { id -> docs.firstOrNull { it.id == id } }
    val reviewItems = items.filter { it.doc_id == reviewDoc && it.review == "pending" }
    val reading = read is com.ratchetwrench.app.data.DocReads.State.Running

    // Set Up Schedule and the review are pages inside this screen: they slide in and out like screens do,
    // and the phone's Back button steps back through them (Motion.kt).
    val page = when {
        mode == "setup" && qs.isNotEmpty() -> "setup"
        mode == "review" && reviewing != null && reviewItems.isNotEmpty() -> "review"
        importing || reading || (!accepted && pending.isEmpty()) -> "import"
        else -> "list"
    }
    PageTransition(page, depth = { if (it == "list" || it == "import") 0 else 1 }) { p ->
        when (p) {
        // (a page sliding away can be drawn once more after its last item is gone, so each one checks it has something)
        "setup" -> if (qs.isNotEmpty()) SetUpSchedule(v, qs, inUse, onDone = { mode = "list" })
        "review" -> if (reviewing != null && reviewItems.isNotEmpty()) ScheduleReview(v, reviewing, reviewItems, onDone = { mode = "list"; reviewDoc = null })
        "import" -> Scaffold(topBar = { TopBar("Service Schedule", onBack = { if (importing && accepted) importing = false else nav.safeBack() }) }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                error?.let { e -> SectionCard { Text(e, color = LocalExtra.current.repair) } }
                val pointer = inUse.firstOrNull { it.state == "points_elsewhere" }
                if (pointer != null && !reading) GuideNeeded(pointer, items, onAdd = null)
                DocImport(v, "schedule", read, onCancelImport = if (importing && accepted) ({ importing = false }) else null)
            }
        }
        else -> Scaffold(topBar = { TopBar("Service Schedule", onBack = { nav.safeBack() }) }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            busy?.let { b -> item { SectionCard { Text(b); LinearProgressIndicator(Modifier.fillMaxWidth()) } } }
            error?.let { e -> item { SectionCard { Text(e, color = LocalExtra.current.repair) } } }
            if (has.goneSchedule) item { GoneLine { importing = true; error = null } }
            for (d in docs.filter { it.fit == "mismatch" }) item(key = "mm-" + d.id) {
                SectionCard {
                    Text("${d.title.ifBlank { "A document" }} doesn't match this vehicle. Its items aren't used.", fontWeight = FontWeight.SemiBold)
                    SecondaryButton("Review", modifier = Modifier.fillMaxWidth()) { sheet = "fit:" + d.id }
                }
            }
            val hasSchedule = inUse.any { it.state == "included" || it.state == "partial" }
            val pointer = inUse.firstOrNull { it.state == "points_elsewhere" || (it.state == "partial" && it.points_to.isNotBlank()) }
            if (pointer != null && !hasSchedule) item { GuideNeeded(pointer, items) { importing = true; error = null } }
            if (pending.isNotEmpty()) item {
                SectionCard {
                    Text("${pending.size} service${if (pending.size == 1) "" else "s"} to check before ${if (pending.size == 1) "it counts" else "they count"}.")
                    PrimaryButton("Review", modifier = Modifier.fillMaxWidth()) { reviewDoc = pending.first().doc_id; mode = "review" }
                }
            } else if (qs.any { it.second == null }) item {
                SectionCard {
                    val n = qs.count { it.second == null }
                    Text("$n question${if (n == 1) "" else "s"} about this vehicle decide which items apply.")
                    PrimaryButton("Set Up Schedule", modifier = Modifier.fillMaxWidth()) { mode = "setup" }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Segmented(listOf("grid" to "Mileage grid", "next" to "Next due"), layout) { layout = it }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val pages = inUse.map { it.state_page }.filter { it.isNotBlank() }
                        Text("From ${inUse.joinToString(", ") { it.title.ifBlank { DOC_TYPE[it.doc_type] ?: "the document" } }.ifBlank { "no document" }}" +
                            (if (pages.isNotEmpty()) ", ${pages.joinToString(", ")}" else "") + " · ",
                            style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted, modifier = Modifier.weight(1f, fill = false))
                        TextButton({ sheet = "docs" }) { Text("Source") }
                    }
                }
            }
            if (shown.isNotEmpty()) item { RemindCard(v, shown) }
            if (layout == "grid") {
                item {
                    if (shown.isEmpty()) Text("No accepted items yet.", color = LocalExtra.current.muted, modifier = Modifier.fillMaxWidth().padding(12.dp))
                    else SectionCard {
                        ScheduleGridView(shown.map { byId[it.id] }.filterNotNull(), unit, v.current_mileage?.toLong())
                        Text("A dot: due at that mileage. The highlighted column is your next milestone; faded ones are behind you" +
                            (v.current_mileage?.let { " (${miles(it, unit)} now)." } ?: "."), style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                    }
                }
            } else if (rows.isNotEmpty()) {
                val next = rows.firstOrNull { it.due.state in setOf("overdue", "soon", "ok") }
                val due = { r: SchedRow -> r.due.state == "overdue" || r.due.state == "soon" }
                val f = filter ?: if (rows.any { it !== next && due(it) }) "due" else "all"
                val conds = inUse.flatMap { it.conditions.split(",") }.filter { it.isNotBlank() }.distinct()
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        for ((k, label) in listOf("due" to "Due", "all" to "All", "done" to "Done"))
                            FilterChip(selected = f == k, onClick = { filter = k }, label = { Text(label) })
                    }
                }
                if (conds.isNotEmpty()) item {
                    val on = (settings?.conditions ?: "").split(",").filter { it.isNotBlank() }
                    val label = when (on.size) { 0 -> "Normal"; 1 -> Schedule.CONDITIONS.firstOrNull { it.first == on[0] }?.second ?: on[0]; else -> "${on.size} conditions" }
                    SecondaryButton("Driving: $label", "chevron_down") { sheet = "drive" }
                }
                if (next != null) item { NextUp(next, v, unit) { sheet = "item:" + next.line.id } }
                val list = rows.filter { it !== next && when (f) { "due" -> due(it); "done" -> it.due.last != null || it.due.state == "done"; else -> true } }
                if (list.isEmpty()) item {
                    Text(when (f) { "due" -> if (next != null) "Nothing else is due." else "Nothing is due."; "done" -> "Nothing logged yet."; else -> "No accepted items yet." },
                        color = LocalExtra.current.muted, modifier = Modifier.fillMaxWidth().padding(12.dp))
                }
                items(list, key = { "row-" + it.line.id }) { r ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                        .clickable { sheet = "item:" + r.line.id }.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(10.dp).background(stateColor(r.due.state), CircleShape))
                        Column(Modifier.weight(1f)) {
                            Text(r.line.name, fontWeight = FontWeight.SemiBold)
                            Text(scheduleDueText(r, unit) + if (r.check) " · Check it applies" else "", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                        }
                        statePill(r.due.state)
                    }
                }
            } else item { Text("No accepted items yet.", color = LocalExtra.current.muted, modifier = Modifier.fillMaxWidth().padding(12.dp)) }
        }
    }
        }
    }

    val s = sheet ?: return
    val close = { sheet = null }
    when {
        s.startsWith("item:") -> {
            val it = byId[s.removePrefix("item:")] ?: return
            val r = rows.firstOrNull { x -> x.line.id == it.id } ?: return
            ItemSheet(it, r, docs, unit, close, onLog = { close(); nav.navigate("entry-edit/${vehicleId}/new?type=${it.type_key}") })
        }
        s == "drive" -> DrivingSheet(inUse.flatMap { it.conditions.split(",") }.filter { it.isNotBlank() }.distinct(), useItems, settings?.conditions ?: "", close) { c ->
            scope.launch { repo.saveScheduleSettings(vehicleId, conditions = c) }; close()
        }
        s == "docs" -> DocumentsSheet(docs, close, onFit = { d -> sheet = "fit:" + d.id }, onRemove = { d -> scope.launch { repo.removeScheduleDoc(d) } })
        s.startsWith("fit:") -> {
            val d = docs.firstOrNull { it.id == s.removePrefix("fit:") } ?: return
            FitSheet(d, vehicles.filter { it.id != vehicleId && it.deleted_at == null }, close, onAdd = { close(); importing = true; error = null }) { target ->
                close(); busy = "Moving the document…"
                scope.launch {
                    try { repo.moveScheduleDoc(d, target); busy = null } catch (e: Exception) { busy = null; error = e.message }
                }
            }
        }
    }
}

/** The next milestone's services: added to Reminders by themselves from 3,000 mi (5,000 km) before it (issue #118). */
@Composable
private fun RemindCard(v: Vehicle, shown: List<SchedLine>) {
    val mileage = v.current_mileage?.toLong() ?: return
    val unit = if (v.mileage_unit == "km") "km" else "mi"
    val g = ScheduleGrid.grid(shown.map { GridLine(it.id, it.rule, it.typeKey) }, unit, mileage)
    val next = g.next ?: return
    val due = shown.filter { next in (g.hits[it.id] ?: emptyList()) }
    if (due.isEmpty()) return
    val away = next - mileage
    val lead = ScheduleGrid.LEAD.getValue(unit)
    val near = away <= lead
    val x = LocalExtra.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if (near) x.okSoft else MaterialTheme.colorScheme.surfaceVariant)
        .padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            UiIcon("bell", Modifier.size(20.dp), if (near) x.ok else MaterialTheme.colorScheme.primary)
            Text("${miles(next.toInt(), unit)} service is coming up", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        }
        Text("${miles(away.toInt(), unit)} away", style = MaterialTheme.typography.bodySmall, color = x.muted)
        Text(due.joinToString(" · ") { it.name })
        Text(if (near) "Added to Reminders. They also show on the Service Board under Coming up."
             else "From ${miles(lead.toInt(), unit)} before a milestone, its services are added to Reminders by themselves.",
            style = MaterialTheme.typography.bodySmall, color = x.muted)
    }
}

/**
 * The mileage grid (issue #118): every service down the side (that column stays put), one column per milestone,
 * a dot where it is due.  The next milestone's column is highlighted and the ones behind are faded; it opens on the
 * next one and slides sideways with a finger (no scroll bar).  [checks]: tick boxes for the review.
 */
@Composable
fun ScheduleGridView(lines: List<ScheduleItem>, unit: String, mileage: Long?, checks: androidx.compose.runtime.snapshots.SnapshotStateMap<String, Boolean>? = null) {
    val g = remember(lines, unit, mileage) { ScheduleGrid.grid(lines.map { GridLine(it.id, it.rule, it.type_key) }, unit, mileage) }
    val scroll = rememberScrollState()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val cell = 52.dp
    val head = 46.dp
    val rowH = 60.dp
    // The "Now" marker goes before the first milestone past the vehicle's mileage (D148).
    val here = if (mileage != null) g.cols.indexOfFirst { it > mileage } else -1
    val markerW = 44.dp
    // Open scrolled to the marker, with one milestone behind it in view.  Wait until the grid is laid out: scrolling
    // before that is clamped to 0, which is why the phone used to open at the start.
    LaunchedEffect(here, g.cols.size) {
        if (here > 1) {
            androidx.compose.runtime.snapshotFlow { scroll.maxValue }.first { it > 0 && it != Int.MAX_VALUE }
            scroll.scrollTo(with(density) { (cell * (here - 1)).roundToPx() })
        }
    }
    val nowColor = MaterialTheme.colorScheme.primary
    val x = LocalExtra.current
    val hl = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
    fun past(p: Long) = mileage != null && p <= mileage
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.width(if (checks != null) 168.dp else 140.dp)) {
            Box(Modifier.height(head), contentAlignment = Alignment.CenterStart) { Text("Service", style = MaterialTheme.typography.labelMedium, color = x.muted) }
            for (l in lines) {
                val (first, then) = scheduleRuleText(l.rule)
                Row(Modifier.height(rowH).fillMaxWidth().then(if (checks != null) Modifier.clickable { checks[l.id] = !(checks[l.id] ?: false) } else Modifier),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (checks != null) androidx.compose.material3.Checkbox(checks[l.id] ?: false, { checks[l.id] = it })
                    Column(Modifier.weight(1f).padding(end = 6.dp)) {
                        Text(l.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text(if (first != null) "First $first, then ${then.replaceFirstChar { it.lowercase() }}" else then,
                            style = MaterialTheme.typography.labelSmall, color = x.muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Row(Modifier.weight(1f).horizontalScroll(scroll)) {
            for ((i, p) in g.cols.withIndex()) {
                if (i == here && mileage != null) {
                    Column(Modifier.width(markerW).semantics { contentDescription = "Now, ${miles(mileage.toInt(), unit)}" },
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Column(Modifier.height(head), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Now", style = MaterialTheme.typography.labelMedium, color = nowColor, fontWeight = FontWeight.Bold)
                            Text(ScheduleGrid.colText(mileage), style = MaterialTheme.typography.labelSmall, color = nowColor)
                        }
                        Box(Modifier.width(2.dp).height(rowH * lines.size).background(nowColor))
                    }
                }
                val now = p == g.next
                Column(Modifier.width(cell).background(if (now) hl else Color.Transparent).alpha(if (past(p) && !now) 0.45f else 1f),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Column(Modifier.height(head), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(ScheduleGrid.colText(p), style = MaterialTheme.typography.labelMedium, fontWeight = if (now) FontWeight.Bold else FontWeight.Normal)
                        if (now) Text("next", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }
                    for (l in lines) {
                        Box(Modifier.height(rowH).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            if (g.hits[l.id]?.contains(p) == true) Box(Modifier.size(12.dp).background(MaterialTheme.colorScheme.primary, CircleShape)
                                .semantics { contentDescription = "${l.name} at ${miles(p.toInt(), unit)}" })
                        }
                    }
                }
            }
        }
    }
}

/** After reading: the services found, as the grid with tick boxes; Save accepts the ticked ones, the rest don't apply. */
@Composable
private fun ScheduleReview(v: Vehicle, doc: ScheduleDoc, pending: List<ScheduleItem>, onDone: () -> Unit) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    val checks = remember(doc.id) { androidx.compose.runtime.mutableStateMapOf<String, Boolean>().apply { pending.forEach { put(it.id, it.confidence == "stated") } } }
    var busy by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler { onDone() }
    Scaffold(topBar = { TopBar("Service Schedule", onBack = onDone) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Found ${pending.size} service${if (pending.size == 1) "" else "s"} · check the grid, then save", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Untick anything that doesn't apply to this vehicle. Lines read with less certainty start unticked: check them against ${doc.title.ifBlank { "the document" }}${if (doc.state_page.isNotBlank()) ", ${doc.state_page}" else ""}.",
                style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
            SectionCard { ScheduleGridView(pending, v.mileage_unit, v.current_mileage?.toLong(), checks) }
            val n = checks.values.count { it }
            PrimaryButton(if (n == 0) "Save Schedule" else "Save $n Service${if (n == 1) "" else "s"}", "check", Modifier.fillMaxWidth(), enabled = !busy) {
                busy = true
                scope.launch { repo.saveScheduleReview(doc, pending.associate { it.id to (checks[it.id] ?: false) }); onDone() }
            }
            SecondaryButton("Later", modifier = Modifier.fillMaxWidth(), onClick = onDone)
        }
    }
}

@Composable
private fun NextUp(r: SchedRow, v: Vehicle, unit: String, onOpen: () -> Unit) {
    val last = r.due.last
    val pct = if (last?.mileage != null && r.due.dueD != null && v.current_mileage != null && r.due.dueD > last.mileage)
        ((v.current_mileage - last.mileage).toFloat() / (r.due.dueD - last.mileage)).coerceIn(0f, 1f) else null
    val c = stateColor(r.due.state)
    Column(Modifier.fillMaxWidth().border(1.dp, c.copy(alpha = 0.5f), RoundedCornerShape(18.dp)).clickable(onClick = onOpen).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Next Up", style = MaterialTheme.typography.labelMedium, color = LocalExtra.current.muted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(r.line.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            statePill(r.due.state)
        }
        Text(scheduleDueText(r, unit))
        if (pct != null) LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth().height(8.dp), color = c)
    }
}

@Composable
private fun Quote(item: ScheduleItem, docs: List<ScheduleDoc>) {
    if (item.quote.isBlank()) return
    val doc = docs.firstOrNull { it.id == item.doc_id }
    QuoteBox(item.quote, listOfNotNull(doc?.title?.ifBlank { null } ?: "Manual", item.page.ifBlank { null }).joinToString(" · "))
}

@Composable
private fun QuoteBox(text: String, cite: String) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp)).padding(12.dp)) {
        Text("“$text”", style = MaterialTheme.typography.bodyMedium)
        Text(cite, style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, color = LocalExtra.current.muted, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(96.dp))
        Text(value, modifier = Modifier.weight(1f))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ItemSheet(it: ScheduleItem, r: SchedRow, docs: List<ScheduleDoc>, unit: String, onClose: () -> Unit, onLog: () -> Unit) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var linking by remember { mutableStateOf(false) }
    var confirmNa by remember { mutableStateOf(false) }
    val types = Catalog.get(ctx).types
    val (first, then) = scheduleRuleText(it.rule)
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(it.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(scheduleDueText(r, unit))
            if (first != null) Fact("First", first)
            Fact(if (first != null) "Then" else "When", then)
            Fact("Last Done", r.due.last?.let { l -> prettyDate(l.date) + (l.mileage?.let { m -> " · ${miles(m.toInt(), unit)}" } ?: "") } ?: "Not logged")
            Fact("Linked To", types.firstOrNull { t -> t.key == it.type_key }?.label ?: "Not linked")
            Quote(it, docs)
            if (it.type_key != null) PrimaryButton("Log Service", "plus", Modifier.fillMaxWidth(), onClick = onLog)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Change Link", modifier = Modifier.weight(1f)) { linking = true }
                SecondaryButton("Doesn't Apply", modifier = Modifier.weight(1f)) { confirmNa = true }
            }
        }
    }
    if (linking) {
        var pick by remember { mutableStateOf(it.type_key) }
        AlertDialog(onDismissRequest = { linking = false }, title = { Text("Change Link") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text("Records of this service count as doing the item.", color = LocalExtra.current.muted)
                    (listOf<Pair<String?, String>>(null to "Not linked") + types.filter { t -> "maintenance" in t.kinds || t.key == it.type_key }
                        .sortedBy { t -> t.label }.map { t -> t.key to t.label }).forEach { (k, label) ->
                        Row(Modifier.fillMaxWidth().selectable(pick == k, role = Role.RadioButton) { pick = k }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(pick == k, null); Spacer(Modifier.width(8.dp)); Text(label)
                        }
                    }
                }
            },
            confirmButton = { TextButton({ scope.launch { repo.saveScheduleItem(it.copy(type_key = pick)) }; linking = false }) { Text("Save") } },
            dismissButton = { TextButton({ linking = false }) { Text("Cancel") } })
    }
    if (confirmNa) AlertDialog(onDismissRequest = { confirmNa = false }, title = { Text("Doesn't Apply?") },
        text = { Text("“${it.name}” won't be shown for this vehicle. It stays in Source, where you can accept it again.") },
        confirmButton = { TextButton({ scope.launch { repo.saveScheduleItem(it.copy(review = "not_applicable")) }; confirmNa = false; onClose() }) { Text("Doesn't Apply") } },
        dismissButton = { TextButton({ confirmNa = false }) { Text("Cancel") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DrivingSheet(conds: List<String>, items: List<ScheduleItem>, current: String, onClose: () -> Unit, onDone: (String) -> Unit) {
    var on by remember { mutableStateOf(current.split(",").filter { it.isNotBlank() }.toSet()) }
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("How You Drive", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("Turn on what you primarily do. The manual's extra items for that driving are added.", color = LocalExtra.current.muted)
            for ((k, label) in Schedule.CONDITIONS.filter { it.first in conds }) {
                val n = items.count { it.review == "accepted" && (it.duty == k || (it.duty == "special" && k != "severe")) }
                Row(Modifier.fillMaxWidth().clickable { on = if (k in on) on - k else on + k }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(k in on, null); Spacer(Modifier.width(8.dp))
                    Text(label, Modifier.weight(1f))
                    if (n > 0) Text("+$n item${if (n == 1) "" else "s"}", color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                }
            }
            PrimaryButton("Done", modifier = Modifier.fillMaxWidth()) { onDone(Schedule.CONDITIONS.map { it.first }.filter { it in on }.joinToString(",")) }
        }
    }
}

@Composable
private fun SetUpSchedule(v: Vehicle, qs: List<Pair<String, String?>>, inUse: List<ScheduleDoc>, onDone: () -> Unit) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    val specs by repo.db.specs().observeFor(v.id).collectAsState(initial = emptyList())
    val specMap = specs.associate { it.key to it.value }
    var i by rememberSaveable { mutableStateOf(0) }
    var answers by rememberSaveable { mutableStateOf(qs.mapNotNull { (k, a) -> a?.let { "$k=$it" } }.joinToString(";")) }
    val (key, _) = qs[i.coerceAtMost(qs.size - 1)]
    val q = Schedule.QUESTIONS.getValue(key)
    val markets = inUse.flatMap { it.markets.split("\n") }.filter { it.isNotBlank() }.distinct()
    val options = if (key == "market") markets.map { Schedule.slug(it) to it } + ("unsure" to "Not sure") else q.options
    val hint = Schedule.suggest(key, specMap)
    val map = Schedule.parsePairs(answers)
    var pick by remember(key) { mutableStateOf(map[key] ?: hint ?: "") }
    fun finish() { scope.launch { repo.saveScheduleSettings(v.id, answers = answers) }; onDone() }
    androidx.activity.compose.BackHandler { if (i > 0) i-- else onDone() }
    Scaffold(topBar = { TopBar("Set Up Schedule", onBack = { if (i > 0) i-- else onDone() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LinearProgressIndicator(progress = { (i + 1f) / qs.size }, modifier = Modifier.fillMaxWidth())
            Text("Question ${i + 1} of ${qs.size}", color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
            Text(q.q, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(q.why, color = LocalExtra.current.muted)
            for ((value, label) in options) {
                Row(Modifier.fillMaxWidth().border(1.dp, if (pick == value) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                    .selectable(pick == value, role = Role.RadioButton) { pick = value }.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(pick == value, null); Spacer(Modifier.width(8.dp))
                    Text(label, Modifier.weight(1f))
                    if (value == hint) Pill("From Specs", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.primary)
                }
            }
            Text("Not sure keeps the items, marked to check.", color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
            PrimaryButton(if (i == qs.size - 1) "Done" else "Next", modifier = Modifier.fillMaxWidth()) {
                if (pick.isNotEmpty()) answers = Schedule.pairsString(Schedule.parsePairs(answers) + (key to pick))
                if (i == qs.size - 1) finish() else i++
            }
        }
    }
}

@Composable
private fun GuideNeeded(doc: ScheduleDoc, items: List<ScheduleItem>, onAdd: (() -> Unit)?) {
    val x = LocalExtra.current
    val monitor = items.firstOrNull { it.doc_id == doc.id && Schedule.parseRule(it.rule).t == "monitor" }
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Maintenance Guide", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Pill("Guide Needed", x.warnSoft, x.warn)
        }
        Text("The ${doc.title.ifBlank { "manual" }} puts the schedule in another document" + (if (doc.points_to.isNotBlank()) ": ${doc.points_to}." else "."))
        if (doc.state_quote.isNotBlank()) QuoteBox(doc.state_quote, listOf(doc.title, doc.state_page).filter { it.isNotBlank() }.joinToString(" · "))
        if (monitor != null) Text("Until then: ${monitor.name} — ${scheduleRuleText(monitor.rule).second}.", color = x.muted, style = MaterialTheme.typography.bodySmall)
        if (onAdd != null) PrimaryButton("Read the Guide", "book", Modifier.fillMaxWidth(), onClick = onAdd)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DocumentsSheet(docs: List<ScheduleDoc>, onClose: () -> Unit, onFit: (ScheduleDoc) -> Unit, onRemove: (ScheduleDoc) -> Unit) {
    val x = LocalExtra.current
    var removing by remember { mutableStateOf<ScheduleDoc?>(null) }
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Schedule Documents", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            for (d in docs) {
                Row(Modifier.fillMaxWidth().clickable(enabled = d.fit == "mismatch") { onFit(d) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    UiIcon("book", Modifier.size(22.dp), MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f)) {
                        Text(d.title.ifBlank { DOC_TYPE[d.doc_type] ?: "Document" }, fontWeight = FontWeight.SemiBold)
                        Text(listOf(DOC_TYPE[d.doc_type] ?: "", d.models, d.years, d.state_page).filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = x.muted)
                    }
                    when {
                        d.fit == "mismatch" -> Pill("Doesn't Fit", x.repairSoft, x.repair)
                        d.state == "included" -> Pill(DOC_STATE.getValue(d.state), x.okSoft, x.ok)
                        d.state == "none_found" -> Pill(DOC_STATE.getValue(d.state), MaterialTheme.colorScheme.surfaceVariant, x.muted)
                        else -> Pill(DOC_STATE[d.state] ?: d.state, x.warnSoft, x.warn)
                    }
                    androidx.compose.material3.IconButton({ removing = d }) { UiIcon("trash", description = "Remove ${d.title.ifBlank { "document" }}") }
                }
            }
            Text("Schedule in It: the schedule is in this document. Points to Guide: it names another document that has it. Partly: some items, and it points elsewhere for the rest. None Found: no schedule in it. Doesn't Fit: it is for a different model or year.",
                style = MaterialTheme.typography.bodySmall, color = x.muted)
            Text("To use a different document, delete its file in Documents and import the new one.", style = MaterialTheme.typography.bodySmall, color = x.muted)
        }
    }
    removing?.let { d ->
        AlertDialog(onDismissRequest = { removing = null }, title = { Text("Remove Document?") },
            text = { Text("Its items leave the schedule. Your service records stay.") },
            confirmButton = { TextButton({ onRemove(d); removing = null }) { Text("Remove") } },
            dismissButton = { TextButton({ removing = null }) { Text("Cancel") } })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FitSheet(doc: ScheduleDoc, others: List<Vehicle>, onClose: () -> Unit, onAdd: () -> Unit, onMove: (String) -> Unit) {
    val x = LocalExtra.current
    var choosing by remember { mutableStateOf(false) }
    val rows = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(doc.fit_note.ifBlank { "[]" }).jsonArray.map { it.jsonObject } }.getOrDefault(emptyList())
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Guide Doesn't Match", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("${doc.title.ifBlank { "This document" }} is for a different vehicle. Its items aren't used for this one.")
            Row { Text("", Modifier.width(64.dp)); Text("Guide", Modifier.weight(1f), fontWeight = FontWeight.Bold); Text("Your Car", Modifier.weight(1f), fontWeight = FontWeight.Bold); Text("", Modifier.width(24.dp)) }
            for (r in rows) {
                val ok = r["ok"]?.jsonPrimitive?.booleanOrNull
                Row {
                    Text(r["field"]?.jsonPrimitive?.content ?: "", Modifier.width(64.dp), color = x.muted)
                    Text(r["doc"]?.jsonPrimitive?.content ?: "", Modifier.weight(1f))
                    Text(r["car"]?.jsonPrimitive?.content ?: "", Modifier.weight(1f))
                    Text(if (ok == false) "✕" else if (ok == true) "✓" else "–", Modifier.width(24.dp), color = if (ok == false) x.repair else x.ok, fontWeight = FontWeight.Bold)
                }
            }
            PrimaryButton("Add a Different Guide", "plus", Modifier.fillMaxWidth(), onClick = onAdd)
            if (others.isNotEmpty()) SecondaryButton("Keep for Another Vehicle", modifier = Modifier.fillMaxWidth()) { choosing = true }
        }
    }
    if (choosing) AlertDialog(onDismissRequest = { choosing = false }, title = { Text("Keep for Another Vehicle") },
        text = {
            Column {
                Text("It is checked against that vehicle, and its items wait there for review.", color = x.muted)
                others.forEach { v ->
                    TextButton({ choosing = false; onMove(v.id) }, Modifier.fillMaxWidth()) {
                        Text(v.nickname.ifBlank { listOfNotNull(v.year?.toString(), v.make, v.model).joinToString(" ") })
                    }
                }
            }
        },
        confirmButton = {}, dismissButton = { TextButton({ choosing = false }) { Text("Cancel") } })
}
