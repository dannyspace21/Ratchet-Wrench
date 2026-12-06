// ScheduleUi.kt — the Service Schedule (issue #82), the same screens as the web app:
// Next Up and the due items, How You Drive, Set Up Schedule (one question per
// screen), Check Items (one at a time, with the page text), the item sheet,
// the documents with their status, and the fit check.  What is due comes from
// domain/Schedule.kt (the same rules as the web app).  Documents are read by
// the computer; everything else works offline and syncs.
package com.ratchetwrench.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.ratchetwrench.app.domain.SchedLine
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
        "points" -> null to "At ${r.dl.joinToString(", ") { num(it) }} $u"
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
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val v = repo.db.vehicles().observe(vehicleId).collectAsState(initial = null).value
    val docs by repo.db.schedule().observeDocs(vehicleId).collectAsState(initial = emptyList())
    val items by repo.db.schedule().observeItems(vehicleId).collectAsState(initial = emptyList())
    val settings by repo.db.schedule().observeSettings(vehicleId).collectAsState(initial = null)
    val history by repo.db.entries().observeFor(vehicleId).collectAsState(initial = emptyList())
    val vehicles by repo.db.vehicles().observeAll().collectAsState(initial = emptyList())
    var sheet by remember { mutableStateOf<String?>(null) }          // item:<id> | drive | docs | fit:<id> | add
    var mode by rememberSaveable { mutableStateOf("list") }          // list | setup | check
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    if (v == null) return
    val unit = v.mileage_unit
    val inUse = docs.filter { it.in_use }
    val useItems = items.filter { i -> inUse.any { it.id == i.doc_id } }
    val pending = useItems.filter { it.review == "pending" }
    val qs = Schedule.questions(useItems.map { it.toLine() }, settings?.answers)
    val rows = Schedule.view(useItems.map { it.toLine() }, history.map { SchedRecord(it.type_key, it.date, it.mileage?.toLong(), it.deleted_at != null) },
        settings?.conditions, settings?.answers, v.toSched(), LocalDate.now().toString())
    val byId = items.associateBy { it.id }

    /** Read a document on this phone: [load] gets its text (a PDF, a saved manual, a link or pasted text). */
    fun read(load: suspend () -> com.ratchetwrench.app.data.ScheduleIntake.Source) {
        busy = "Reading the document…"; error = null; sheet = null
        reading?.cancel()
        reading = scope.launch {
            try {
                val d = repo.readScheduleDocument(vehicleId, load())
                val n = repo.db.schedule().itemsOf(d.id).count { it.review == "pending" }
                busy = null
                error = when {
                    d.fit == "mismatch" -> "${d.title.ifBlank { "The document" }} doesn't match this vehicle."
                    d.state == "points_elsewhere" -> null
                    d.state == "none_found" -> "No schedule was found in ${d.title.ifBlank { "the document" }}."
                    else -> null
                }
                if (n > 0 && d.fit != "mismatch") mode = "check"
            } catch (e: kotlinx.coroutines.CancellationException) {
                busy = null; throw e
            } catch (e: Throwable) {
                // Anything that goes wrong is said on the screen; it never closes the app (issue #89).
                busy = null; error = e.message?.takeIf { it.isNotBlank() } ?: "The document couldn't be read."
            } finally { reading = null }
        }
    }

    // Set Up Schedule and Check Items are pages inside this screen: they slide in and out like screens do,
    // and the phone's Back button steps back through them (Motion.kt).
    val page = when { mode == "setup" && qs.isNotEmpty() -> "setup"; mode == "check" && pending.isNotEmpty() -> "check"; else -> "list" }
    PageTransition(page, depth = { if (it == "list") 0 else 1 }) { p ->
        when (p) {
        // (a page sliding away can be drawn once more after its last item is gone, so each one checks it has something)
        "setup" -> if (qs.isNotEmpty()) SetUpSchedule(v, qs, inUse, onDone = { mode = "list" })
        "check" -> if (pending.isNotEmpty()) CheckItems(pending, docs, onDone = { mode = "list" })
        else -> Scaffold(topBar = { TopBar("Service Schedule", onBack = { nav.safeBack() }) }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            busy?.let { b -> item { SectionCard {
                Text(b); LinearProgressIndicator(Modifier.fillMaxWidth())
                // A long read can be stopped (leaving the screen stops it too).
                if (reading != null) TextButton({ reading?.cancel(); reading = null; busy = null }) { Text("Cancel") }
            } } }
            error?.let { e -> item { SectionCard { Text(e, color = LocalExtra.current.repair) } } }
            if (docs.isEmpty()) {
                item {
                    SectionCard {
                        Text("No Schedule Yet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("Add the owner's manual or the maintenance guide. Each item it lists is checked by you before it counts.", color = LocalExtra.current.muted)
                        PrimaryButton("Add Document", "plus", Modifier.fillMaxWidth()) { sheet = "add" }
                    }
                }
                return@LazyColumn
            }
            for (d in docs.filter { it.fit == "mismatch" }) item(key = "mm-" + d.id) {
                SectionCard {
                    Text("${d.title.ifBlank { "A document" }} doesn't match this vehicle. Its items aren't used.", fontWeight = FontWeight.SemiBold)
                    SecondaryButton("Review", modifier = Modifier.fillMaxWidth()) { sheet = "fit:" + d.id }
                }
            }
            val hasSchedule = inUse.any { it.state == "included" || it.state == "partial" }
            val pointer = inUse.firstOrNull { it.state == "points_elsewhere" || (it.state == "partial" && it.points_to.isNotBlank()) }
            if (pointer != null && !hasSchedule) item { GuideNeeded(pointer, items) { sheet = "add" } }
            if (pending.isNotEmpty()) item {
                SectionCard {
                    Text("${pending.size} item${if (pending.size == 1) "" else "s"} to check against the pages they came from.")
                    PrimaryButton("Check Items", modifier = Modifier.fillMaxWidth()) { mode = "check" }
                }
            } else if (qs.any { it.second == null }) item {
                SectionCard {
                    val n = qs.count { it.second == null }
                    Text("$n question${if (n == 1) "" else "s"} about this vehicle decide which items apply.")
                    PrimaryButton("Set Up Schedule", modifier = Modifier.fillMaxWidth()) { mode = "setup" }
                }
            }
            if (rows.isNotEmpty()) {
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
                val shown = rows.filter { it !== next && when (f) { "due" -> due(it); "done" -> it.due.last != null || it.due.state == "done"; else -> true } }
                if (shown.isEmpty()) item {
                    Text(when (f) { "due" -> if (next != null) "Nothing else is due." else "Nothing is due."; "done" -> "Nothing logged yet."; else -> "No accepted items yet." },
                        color = LocalExtra.current.muted, modifier = Modifier.fillMaxWidth().padding(12.dp))
                }
                items(shown, key = { "row-" + it.line.id }) { r ->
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
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    Text("From ${inUse.joinToString(", ") { it.title.ifBlank { DOC_TYPE[it.doc_type] ?: "Document" } }.ifBlank { "no document" }} · ",
                        style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                    TextButton({ sheet = "docs" }) { Text("Source") }
                }
            }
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
        s == "docs" -> DocumentsSheet(docs, close, onAdd = { sheet = "add" }, onFit = { d -> sheet = "fit:" + d.id }, onRemove = { d -> scope.launch { repo.removeScheduleDoc(d) } })
        s.startsWith("fit:") -> {
            val d = docs.firstOrNull { it.id == s.removePrefix("fit:") } ?: return
            FitSheet(d, vehicles.filter { it.id != vehicleId && it.deleted_at == null }, close, onAdd = { sheet = "add" }) { target ->
                close(); busy = "Moving the document…"
                scope.launch {
                    try { repo.moveScheduleDoc(d, target); busy = null } catch (e: Exception) { busy = null; error = e.message }
                }
            }
        }
        s == "add" -> AddDocumentSheet(vehicleId, close, onRead = { load -> read(load) })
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

private fun readAsRows(it: ScheduleItem): List<Pair<String, String>> {
    val (first, then) = scheduleRuleText(it.rule)
    val cond = if (it.duty == "special") "Special driving conditions" else Schedule.CONDITIONS.firstOrNull { c -> c.first == it.duty }?.second
    val ap = Schedule.parsePairs(it.applies).map { (k, v) -> Schedule.QUESTIONS[k]?.options?.firstOrNull { o -> o.first == v }?.second ?: v.replace('_', ' ') }
    return listOfNotNull("Item" to it.name, first?.let { f -> "First" to f }, (if (first != null) "Then" else "When") to then,
        cond?.let { c -> "Only When" to c }, ap.takeIf { a -> a.isNotEmpty() }?.let { a -> "Only For" to a.joinToString(", ") })
}

@Composable
private fun CheckItems(pending: List<ScheduleItem>, docs: List<ScheduleDoc>, onDone: () -> Unit) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    // The list shrinks as items are accepted: the first one waiting is always shown.
    val it = pending.first()
    val total = remember { pending.size }
    val stated = pending.filter { p -> p.confidence == "stated" }
    var editing by remember(it.id) { mutableStateOf(false) }
    androidx.activity.compose.BackHandler { onDone() }
    Scaffold(topBar = { TopBar("Check Items", onBack = onDone) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LinearProgressIndicator(progress = { (total - pending.size + 1f) / total.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
            Text("${total - pending.size + 1} of $total" + if (it.confidence == "review") " · Read with less certainty" else "",
                color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
            Quote(it, docs)
            Text("Read As", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            readAsRows(it).forEach { (k, v) -> Fact(k, v) }
            PrimaryButton("Accept", "check", Modifier.fillMaxWidth()) { scope.launch { repo.saveScheduleItem(it.copy(review = "accepted")) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Edit", modifier = Modifier.weight(1f)) { editing = true }
                SecondaryButton("Doesn't Apply", modifier = Modifier.weight(1f)) { scope.launch { repo.saveScheduleItem(it.copy(review = "not_applicable")) } }
            }
            if (stated.size > 1) TextButton({ scope.launch { stated.forEach { s -> repo.saveScheduleItem(s.copy(review = "accepted")) } } }, Modifier.fillMaxWidth()) {
                Text("Accept All Stated (${stated.size})")
            }
        }
    }
    if (editing) EditItemDialog(it, onClose = { editing = false })
}

@Composable
private fun EditItemDialog(it: ScheduleItem, onClose: () -> Unit) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    val r = Schedule.parseRule(it.rule)
    val every = r.t == "every"
    var name by remember { mutableStateOf(it.name) }
    var dist by remember { mutableStateOf(r.d?.toLong()?.toString() ?: "") }
    var months by remember { mutableStateOf(r.m?.toString() ?: "") }
    AlertDialog(onDismissRequest = onClose, title = { Text("Edit Item") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Item", name, { name = it })
                if (every) {
                    Field("Every (${r.u ?: "mi"})", dist, { s -> dist = s.filter { c -> c.isDigit() } }, numeric = true)
                    Field("Every (Months)", months, { s -> months = s.filter { c -> c.isDigit() } }, numeric = true)
                }
            }
        },
        confirmButton = {
            TextButton({
                val d = dist.toLongOrNull()?.takeIf { x -> x > 0 }; val m = months.toIntOrNull()?.takeIf { x -> x > 0 }
                if (every && d == null && m == null) return@TextButton
                val rule = if (!every) it.rule else ruleJson(it.rule, d, m)
                scope.launch { repo.saveScheduleItem(it.copy(name = name.ifBlank { it.name }, rule = rule, review = "accepted", confidence = "stated")) }
                onClose()
            }) { Text("Accept") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } })
}

/** The rule with a new distance and months (other fields kept). */
fun ruleJson(raw: String, d: Long?, m: Int?): String {
    val o = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(raw).jsonObject.toMutableMap() }.getOrDefault(mutableMapOf())
    if (d != null) o["d"] = kotlinx.serialization.json.JsonPrimitive(d) else o.remove("d")
    if (m != null) o["m"] = kotlinx.serialization.json.JsonPrimitive(m) else o.remove("m")
    return kotlinx.serialization.json.JsonObject(o).toString()
}

@Composable
private fun GuideNeeded(doc: ScheduleDoc, items: List<ScheduleItem>, onAdd: () -> Unit) {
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
        PrimaryButton("Add Guide", "plus", Modifier.fillMaxWidth(), onClick = onAdd)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DocumentsSheet(docs: List<ScheduleDoc>, onClose: () -> Unit, onAdd: () -> Unit, onFit: (ScheduleDoc) -> Unit, onRemove: (ScheduleDoc) -> Unit) {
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
            PrimaryButton("Add Document", "plus", Modifier.fillMaxWidth(), onClick = onAdd)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddDocumentSheet(vehicleId: String, onClose: () -> Unit, onRead: (suspend () -> com.ratchetwrench.app.data.ScheduleIntake.Source) -> Unit) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val atts by repo.db.attachments().observeForVehicle(vehicleId).collectAsState(initial = emptyList())
    // A saved manual can be read here if its file is on this phone; otherwise the computer sends it when it's connected.
    val saved = atts.filter { a ->
        a.category == "manual" && a.deleted_at == null &&
            (a.localPath?.let { File(it).exists() } == true || repo.store.mode == "server")
    }
    var link by remember { mutableStateOf("") }
    var pasted by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val f = withContext(Dispatchers.IO) {
                File(ctx.cacheDir, "schedule-upload.pdf").also { out -> ctx.contentResolver.openInputStream(uri)!!.use { i -> out.outputStream().use { i.copyTo(it) } } }
            }
            onRead { com.ratchetwrench.app.data.ScheduleIntake.fromPdf(f) }
        }
    }
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.imePadding().padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Add Document", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("The owner's manual, or the separate maintenance or warranty guide some makers use. It's read on this phone, so no computer is needed.", color = LocalExtra.current.muted)
            for (a in saved) SecondaryButton(a.caption.ifBlank { "Owner's Manual" }, "book", Modifier.fillMaxWidth()) {
                onRead {
                    val local = a.localPath?.let { File(it) }?.takeIf { it.exists() }
                    val f = local ?: withContext(Dispatchers.IO) {
                        File(ctx.cacheDir, "schedule-saved.pdf").also { it.writeBytes(Api(repo.store).bytes("/api/attachments/${a.id}/file")) }
                    }
                    try { com.ratchetwrench.app.data.ScheduleIntake.fromSaved(f, a.caption.ifBlank { "Owner's Manual" }) }
                    finally { if (local == null) f.delete() }
                }
            }
            val canPdf = com.ratchetwrench.app.data.PdfText.supported
            PrimaryButton("Upload PDF", "upload", Modifier.fillMaxWidth(), enabled = canPdf) { pick.launch(arrayOf("application/pdf")) }
            if (!canPdf) {
                Text("This phone's Android version can't read PDF text (it needs Android 15). Read a link to the manual, or paste its text below.", color = LocalExtra.current.muted)
            }
            Field("Link to the document", link, { link = it }, hint = "Public https links only")
            SecondaryButton("Read Link", "link", Modifier.fillMaxWidth(), enabled = link.startsWith("https://")) {
                onRead {
                    // The engine size (when known) picks which engine's pages to read first in a big web manual.
                    val prefer = repo.db.specs().find(vehicleId, "displacement_l")?.value?.trim()?.toDoubleOrNull()?.let { "%.1f".format(java.util.Locale.US, it) }
                    com.ratchetwrench.app.data.ScheduleIntake.fromLinks(link.trim(), ctx.cacheDir, prefer)
                }
            }
            Field("Or paste the schedule text", pasted, { pasted = it.take(com.ratchetwrench.app.data.ScheduleIntake.MAX_PASTE) }, singleLine = false,
                maxLines = 8, hint = "Copy the maintenance table from the document")
            SecondaryButton("Read Pasted Text", "report", Modifier.fillMaxWidth(), enabled = pasted.isNotBlank()) {
                onRead { com.ratchetwrench.app.data.ScheduleIntake.fromText(pasted) }
            }
        }
    }
}

/** Owner's Manual and Service Schedule, side by side at the top of Specs (issue #82). */
@Composable
fun SpecsDuo(nav: NavHostController, v: Vehicle) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        DuoButton("Owner's Manual", "book", Modifier.weight(1f)) { nav.navigate("manual/${v.id}") }
        DuoButton("Service Schedule", "calendar", Modifier.weight(1f), pill = { ScheduleCountPill(v) }) { nav.navigate("schedule/${v.id}") }
    }
}

@Composable
private fun DuoButton(text: String, icon: String, modifier: Modifier, pill: @Composable () -> Unit = {}, onClick: () -> Unit) {
    Column(modifier.heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
        .clickable(role = Role.Button, onClick = onClick).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            UiIcon(icon, Modifier.size(20.dp), MaterialTheme.colorScheme.primary); Spacer(Modifier.width(8.dp))
            Text(text, fontWeight = FontWeight.Bold)
        }
        pill()
    }
}
