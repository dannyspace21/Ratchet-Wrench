// BoardScreens.kt — the Service Board on the phone (D143): Coming up, Get parts, In progress, Done.
// One column at a time (a phone is narrow) and buttons on each card instead of dragging.
// Only Done changes anything else: it writes the History record, resets the reminder, marks a recall fixed and takes the
// used parts off the Basket.  In progress only runs a timer.  Everything works offline and syncs later (Repository).
package com.ratchetwrench.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.ratchetwrench.app.ui.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import com.ratchetwrench.app.ui.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.ratchetwrench.app.ui.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import com.ratchetwrench.app.ui.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.EntryPart
import com.ratchetwrench.app.data.Job
import com.ratchetwrench.app.data.ShoppingItem
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.domain.Catalog
import com.ratchetwrench.app.domain.JobTime
import com.ratchetwrench.app.domain.Reminders
import com.ratchetwrench.app.domain.Shopping
import com.ratchetwrench.app.ui.DateField
import com.ratchetwrench.app.ui.Field
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.PageTransition
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.Segmented
import com.ratchetwrench.app.ui.TopBar
import com.ratchetwrench.app.ui.UiIcon
import com.ratchetwrench.app.ui.miles
import com.ratchetwrench.app.ui.money
import com.ratchetwrench.app.ui.moneyFinal
import com.ratchetwrench.app.ui.moneyInputText
import com.ratchetwrench.app.ui.onMain
import com.ratchetwrench.app.ui.parseMoney
import com.ratchetwrench.app.ui.rememberShopContext
import com.ratchetwrench.app.ui.safeBack
import kotlinx.coroutines.launch
import java.time.LocalDate

private val COLUMNS = listOf("up" to "Coming up", "parts" to "Get parts", "in_progress" to "In progress", "done" to "Done")

/** Everything the board needs, read from the phone's database (so it works away from the computer). */
private class BoardData(
    val vehicles: List<Vehicle>, val columns: JobTime.Columns, val shopping: List<ShoppingItem>, val entries: List<Entry>,
    val label: (String) -> String,
) {
    val byId = vehicles.associateBy { it.id }
    fun all() = columns.up + columns.parts + columns.inProgress + columns.done
}

@Composable
private fun rememberBoard(): BoardData? {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val vehicles by repo.db.vehicles().observeAll().collectAsState(initial = null)
    val jobs by repo.db.jobs().observeAll().collectAsState(initial = null)
    val reminders by repo.db.reminders().observeAll().collectAsState(initial = emptyList())
    val recalls by repo.db.recalls().observeAll().collectAsState(initial = emptyList())
    val shopping by repo.db.shopping().observeAll().collectAsState(initial = emptyList())
    val entries by repo.db.entries().observeAll().collectAsState(initial = emptyList())
    val vs = vehicles ?: return null
    val js = jobs ?: return null
    val catalog = Catalog.get(ctx)
    val label: (String) -> String = { k -> catalog.types.firstOrNull { it.key == k }?.label ?: "Custom / other" }
    val live = vs.associateBy { it.id }
    val today = LocalDate.now()
    val withStatus = reminders.filter { it.vehicle_id in live }.map { it to Reminders.status(it, live[it.vehicle_id]?.current_mileage, today).status }
    val cols = JobTime.columns(js.filter { it.vehicle_id in live }, withStatus, recalls.filter { it.vehicle_id in live }, System.currentTimeMillis(), label)
    return BoardData(vs, cols, shopping, entries, label)
}

private fun dueText(c: JobTime.Card, v: Vehicle?): String {
    val r = c.reminder
    val rc = c.recall
    return when {
        rc != null -> if (rc.park_it) "Open recall · don't drive it" else "Open recall · the dealer fixes it free"
        r != null && v != null -> {
            val s = Reminders.status(r, v.current_mileage)
            when (s.status) { "overdue" -> "Overdue · "; "due_soon" -> "Due soon · "; else -> "" } + s.describe(v.mileage_unit)
        }
        else -> "Added by you"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoardScreen(nav: NavHostController) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var col by rememberSaveable { mutableStateOf("up") }
    var vehicleFilter by rememberSaveable { mutableStateOf("all") }
    var open by remember { mutableStateOf<String?>(null) }      // the card whose details are open (its key)
    // The timers tick once a second while a job is running.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val data = rememberBoard()
    val running = data?.columns?.inProgress?.isNotEmpty() == true
    LaunchedEffect(running) { while (running) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(1000) } }
    fun say(text: String) { scope.launch { snack.showSnackbar(text) } }

    Scaffold(topBar = { TopBar("Service Board", onBack = if (com.ratchetwrench.app.ui.openedFromInside(nav)) ({ nav.safeBack() }) else null) },
        snackbarHost = { SnackbarHost(snack) }) { pad ->
        val d = data
        if (d == null) { Box(Modifier.fillMaxSize().padding(pad)); return@Scaffold }
        val shown: (JobTime.Card) -> Boolean = { vehicleFilter == "all" || it.vehicleId == vehicleFilter }
        val lists = mapOf("up" to d.columns.up.filter(shown), "parts" to d.columns.parts.filter(shown),
            "in_progress" to d.columns.inProgress.filter(shown), "done" to d.columns.done.filter(shown))
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (d.vehicles.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(vehicleFilter == "all", { vehicleFilter = "all" }, label = { Text("All vehicles") })
                d.vehicles.forEach { v -> FilterChip(vehicleFilter == v.id, { vehicleFilter = v.id }, label = { Text(v.displayName()) }) }
            }
            // One column at a time; the tabs say how many cards each has.
            val index = COLUMNS.indexOfFirst { it.first == col }.coerceAtLeast(0)
            PrimaryScrollableTabRow(selectedTabIndex = index, edgePadding = 16.dp, containerColor = MaterialTheme.colorScheme.background) {
                COLUMNS.forEachIndexed { i, (key, title) ->
                    Tab(selected = i == index, onClick = { col = key }, text = { Text("$title ${lists[key]?.size ?: 0}", fontWeight = FontWeight.SemiBold) })
                }
            }
            // The columns move like pages (Motion.kt): forward to the right, back to the left.
            PageTransition(col, depth = { k -> COLUMNS.indexOfFirst { it.first == k } }) { page ->
                val cards = lists[page].orEmpty()
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        Text(when (page) {
                            "up" -> "Due soon or overdue, from your reminders and recalls, and jobs you add."
                            "parts" -> "Parts to buy. Ticking one here ticks it in the Basket."
                            "in_progress" -> "A timer runs. Nothing else changes until you tap Done."
                            else -> "Logged to History in the last 30 days."
                        }, color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                    }
                    if (cards.isEmpty()) item {
                        Text(when (page) {
                            "up" -> "Nothing due. Tap + to add a job."
                            "parts" -> "No parts to get."
                            "in_progress" -> "No job running. Tap Start job on a card."
                            else -> "Nothing logged from the board yet."
                        }, color = LocalExtra.current.muted, modifier = Modifier.padding(vertical = 12.dp))
                    }
                    items(cards, key = { it.key }) { c ->
                        BoardCard(c, d, now, onOpen = {
                            val entryId = c.job?.takeIf { it.status == "done" }?.entry_id
                            if (entryId != null) nav.navigate("entry/$entryId") else open = c.key
                        }, onStart = { scope.launch { repo.moveJob(c, "in_progress"); onMain { col = "in_progress" }; say("Timer started.") } },
                            onStop = { scope.launch { c.job?.let { repo.stopJob(it) }; say("Timer stopped and cleared.") } },
                            onDone = { nav.navigate("job-log/${c.key}") },
                            onParts = { open = c.key })
                    }
                }
            }
        }
    }
    val card = open?.let { k -> data?.all()?.firstOrNull { it.key == k } }
    if (open != null && card == null) open = null
    if (card != null && data != null) JobSheet(card, data, onClose = { open = null },
        onStart = { scope.launch { repo.moveJob(card, "in_progress"); onMain { open = null; col = "in_progress" } } },
        onGetParts = { lines -> scope.launch { val n = repo.getPartsFor(card, lines); onMain { open = null; col = "parts" }
            say(if (n > 0) "$n part${if (n == 1) "" else "s"} added to the Basket." else "Moved to Get parts.") } },
        onLog = { open = null; nav.navigate("job-log/${card.key}") },
        onRemove = { scope.launch { card.job?.let { repo.deleteJob(it.id) }; onMain { open = null }; say("Removed from the board.") } })
}

@Composable
private fun BoardCard(c: JobTime.Card, d: BoardData, now: Long, onOpen: () -> Unit, onStart: () -> Unit, onStop: () -> Unit, onDone: () -> Unit, onParts: () -> Unit) {
    val repo = LocalRepo.current
    val x = LocalExtra.current
    val v = d.byId[c.vehicleId]
    val status = c.job?.status ?: "up"
    Card(Modifier.fillMaxWidth().clickable(onClickLabel = if (status == "done") "Open in History" else "Open ${c.title}", onClick = onOpen),
        shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, if (c.recall != null) x.repair else MaterialTheme.colorScheme.outline)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(v?.displayName() ?: "", color = x.muted, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (c.recall != null) com.ratchetwrench.app.ui.Pill("Recall", x.repairSoft, x.repair)
            }
            Text(c.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            when (status) {
                "in_progress" -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                    Text(c.job?.started_at?.let { JobTime.clockText(it, now) } ?: "", fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
                }
                "done" -> {
                    val e = d.entries.firstOrNull { it.id == c.job?.entry_id }
                    val bits = listOfNotNull("Logged", e?.let { if (it.performed_by == "shop") "Shop" else JobTime.durText(it.minutes).ifEmpty { "DIY" } },
                        e?.cost_cents?.let { money(it, repo.store.currency) })
                    Text(bits.joinToString(" · "), color = x.ok, fontWeight = FontWeight.SemiBold)
                }
                else -> {
                    val due = dueText(c, v)
                    Text(due, color = when { c.recall != null || due.startsWith("Overdue") -> x.repair; due.startsWith("Due soon") -> x.warn; else -> x.muted },
                        style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                }
            }
            if (status == "parts" && c.job != null) {
                val items = JobTime.jobItems(c.job, d.shopping)
                if (items.isNotEmpty()) {
                    val have = items.count { it.purchased }
                    Text("$have of ${items.size} parts", color = x.muted, style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(progress = { have.toFloat() / items.size }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
                }
            }
            if (status == "up" || status == "parts") JobTime.usual(d.entries, c.vehicleId, c.typeKey, c.title, d.label)?.let {
                Text("You usually take ${JobTime.durText(it)}", color = x.muted, style = MaterialTheme.typography.bodySmall)
            }
            // Buttons instead of dragging (a phone is narrow).
            when (status) {
                "in_progress" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("Stop", null, Modifier.weight(1f)) { onStop() }
                    PrimaryButton("Done", "check", Modifier.weight(1f)) { onDone() }
                }
                "up", "parts" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (c.recall != null) PrimaryButton("Mark Fixed", "check", Modifier.weight(1f)) { onDone() }
                    else {
                        SecondaryButton(if (status == "up") "Get Parts" else "Parts", "basket", Modifier.weight(1f)) { onParts() }
                        PrimaryButton("Start Job", "timer", Modifier.weight(1f)) { onStart() }
                    }
                }
                else -> {}
            }
        }
    }
}

/** A card's details: when it's due, how long it usually takes, its parts (tick = you have it, the same as the Basket). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JobSheet(c: JobTime.Card, d: BoardData, onClose: () -> Unit, onStart: () -> Unit, onGetParts: (List<ShoppingItem>) -> Unit,
                     onLog: () -> Unit, onRemove: () -> Unit) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val x = LocalExtra.current
    val v = d.byId[c.vehicleId] ?: return
    val status = c.job?.status ?: "up"
    val shopCtx = rememberShopContext(v)
    var newPart by remember { mutableStateOf("") }
    var confirmRemove by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp).imePadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(c.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("${v.displayName()} · ${miles(v.current_mileage, v.mileage_unit)}", color = x.muted)
            Text(dueText(c, v), fontWeight = FontWeight.SemiBold)
            c.reminder?.let { r ->
                val every = listOfNotNull(r.interval_miles?.let { "every %,d %s".format(it, v.mileage_unit) }, r.interval_months?.let { "every $it months" }).joinToString(" or ")
                if (every.isNotEmpty()) Text(every.replaceFirstChar { it.uppercase() }, color = x.muted, style = MaterialTheme.typography.bodySmall)
            }
            JobTime.usual(d.entries, c.vehicleId, c.typeKey, c.title, d.label)?.let {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    UiIcon("timer", Modifier.size(18.dp), x.muted); Text("You usually take ${JobTime.durText(it)}.", color = x.muted)
                }
            }
            c.recall?.summary?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            c.job?.notes?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (c.recall == null) {
                Text("Parts", fontWeight = FontWeight.Bold)
                val job = c.job
                val items = if (job != null) JobTime.jobItems(job, d.shopping) else emptyList()
                if (job == null || status == "up" && items.isEmpty()) Text("Get Parts adds what this job usually needs to the Basket.", color = x.muted, style = MaterialTheme.typography.bodySmall)
                items.forEach { i ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Checkbox(i.purchased, { on -> scope.launch { repo.setPurchased(i.id, on) } },
                            Modifier.semantics { contentDescription = "Have ${i.description}" })
                        Column(Modifier.weight(1f)) {
                            Text(i.description)
                            if (i.part_number.isNotBlank()) Text(i.part_number, color = x.muted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (job != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) { Field("Add a part", newPart, { newPart = it.take(200) }) }
                        TextButton({ val t = newPart.trim(); if (t.isNotEmpty()) { newPart = ""; scope.launch { repo.addJobPart(job, t) } } }) { Text("Add") }
                    }
                    if (items.isNotEmpty()) Text("Ticked means you have it. The Basket shows the same list.", color = x.muted, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (status == "up" && c.recall == null) SecondaryButton("Get Parts", "basket", Modifier.fillMaxWidth()) {
                val catalog = Catalog.get(ctx)
                onGetParts(Shopping.listItemsFor(c.typeKey, c.title, shopCtx, catalog).map {
                    ShoppingItem(vehicle_id = v.id, type_key = it.type_key, description = it.description, part_number = it.part_number, spec = it.spec)
                })
            }
            if (c.recall != null) PrimaryButton("Mark Fixed", "check", Modifier.fillMaxWidth()) { onLog() }
            else PrimaryButton("Start Job", "timer", Modifier.fillMaxWidth()) { onStart() }
            if (c.job != null && c.reminder == null && c.recall == null) TextButton({ confirmRemove = true }, Modifier.fillMaxWidth()) {
                Text("Remove from the board", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (confirmRemove) AlertDialog(onDismissRequest = { confirmRemove = false }, title = { Text("Remove this job?") },
        text = { Text("It comes off the board. Its parts stay in the Basket.") },
        confirmButton = { TextButton({ confirmRemove = false; onRemove() }) { Text("Remove", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ confirmRemove = false }) { Text("Cancel") } })
}

/** Add a job: straight to the form, no menu (D143).  It starts in Coming up. */
@Composable
fun JobAddScreen(nav: NavHostController) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val vehicles by repo.db.vehicles().observeAll().collectAsState(initial = null)
    var vehicleId by rememberSaveable { mutableStateOf<String?>(null) }
    var typeKey by rememberSaveable { mutableStateOf("custom") }
    var name by rememberSaveable { mutableStateOf("") }
    var notes by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val vs = vehicles ?: return
    val catalog = Catalog.get(ctx)
    Scaffold(topBar = { TopBar("Add a Job", onBack = { nav.safeBack() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (vs.isEmpty()) {
                Text("Add a vehicle first.", color = LocalExtra.current.muted)
                PrimaryButton("Add Vehicle", "plus", Modifier.fillMaxWidth()) { nav.navigate("vehicle-edit/new") }
                return@Column
            }
            val chosen = vs.firstOrNull { it.id == vehicleId } ?: vs.first()
            JobPicker("Vehicle", chosen.displayName(), vs.map { it.id to it.displayName() }) { vehicleId = it }
            val types = catalog.types.filter { it.key != "recall" && it.key != "custom" && (it.applies_to == "both" || it.applies_to == chosen.kind) }
            JobPicker("What", if (typeKey == "custom") "Something else (name it below)" else types.firstOrNull { it.key == typeKey }?.label ?: typeKey,
                listOf("custom" to "Something else (name it below)") + types.map { it.key to it.label }) { typeKey = it }
            if (typeKey == "custom") Field("Name", name, { name = it.take(128) }, hint = "For example: front end clunk, check sway bar links")
            Field("Notes", notes, { notes = it.take(5000) }, singleLine = false)
            Text("It starts in Coming up. Add its parts from the card.", color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            PrimaryButton("Add Job", "plus", Modifier.fillMaxWidth()) {
                val title = if (typeKey == "custom") name.trim() else types.firstOrNull { it.key == typeKey }?.label ?: ""
                if (title.isEmpty()) { error = "Name the job."; return@PrimaryButton }
                scope.launch {
                    repo.saveJob(Job(vehicle_id = chosen.id, title = title, type_key = typeKey, notes = notes.trim()))
                    onMain { nav.safeBack() }
                }
            }
        }
    }
}

/** A read-only box that opens a list to choose from. */
@Composable
private fun JobPicker(label: String, shown: String, options: List<Pair<String, String>>, onPick: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedTextField(shown, {}, readOnly = true, label = { com.ratchetwrench.app.ui.NoCopy { Text(label) } }, singleLine = true,
            trailingIcon = { UiIcon("chevron_down") }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
        // The whole box opens the list (a read-only text box would otherwise take the tap).
        Box(Modifier.matchParentSize().clip(RoundedCornerShape(14.dp)).clickable(onClickLabel = "Choose ${label.lowercase()}") { expanded = true })
        com.ratchetwrench.app.ui.DropdownMenu(expanded, { expanded = false }, modifier = Modifier.heightIn(max = 360.dp)) {
            options.forEach { (value, text) -> DropdownMenuItem(text = { Text(text) }, onClick = { onPick(value); expanded = false }) }
        }
    }
}

/** One part on the log form: from the job's Basket items (ticked = used) or added here. */
private data class LogPart(val itemId: String?, val name: String, val cost: String, val used: Boolean = true)

/**
 * Done: log the job to History (D143).  Date, mileage, DIY or Shop, the time (from the timer, editable), the parts used and
 * what they cost, labor for a shop, notes and the total.  Saving writes the record, resets the reminder, marks a recall fixed,
 * takes the used parts off the Basket and keeps the time for Metrics and Sauron.
 */
@Composable
fun JobLogScreen(nav: NavHostController, key: String) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val loaded = rememberBoard()
    // The card as it was when the form opened: once saved it moves to Done (and a reminder's card gets a new key), so it is kept here.
    var frozen by remember { mutableStateOf<JobTime.Card?>(null) }
    if (frozen == null && loaded != null) frozen = loaded.all().firstOrNull { it.key == key }
    val data = loaded ?: return
    val card = frozen
    if (card == null) { LaunchedEffect(Unit) { nav.safeBack() }; return }
    val v = data.byId[card.vehicleId] ?: return
    val isRecall = card.recall != null
    val symbol = remember { runCatching { java.util.Currency.getInstance(repo.store.currency).symbol }.getOrDefault("$") }
    var date by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var mileage by rememberSaveable { mutableStateOf(v.current_mileage?.toString() ?: "") }
    var by by rememberSaveable { mutableStateOf(if (isRecall) "shop" else "diy") }
    val started = card.job?.started_at
    val first = remember { JobTime.split(started?.let { JobTime.timerMinutes(it) }) }
    var tHours by rememberSaveable { mutableStateOf(first.first) }
    var tMins by rememberSaveable { mutableStateOf(first.second) }
    var labor by rememberSaveable { mutableStateOf("") }
    var shopName by rememberSaveable { mutableStateOf("") }
    var notes by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val parts = remember {
        mutableStateListOf<LogPart>().also { list ->
            card.job?.let { j -> JobTime.jobItems(j, data.shopping).forEach { list.add(LogPart(it.id, it.description, "")) } }
        }
    }
    fun partsCents(): Int? = parts.filter { it.used && it.name.isNotBlank() }.mapNotNull { parseMoney(it.cost) }.takeIf { it.isNotEmpty() }?.sum()
    fun laborCents(): Int? = if (by == "shop") parseMoney(labor) else null
    fun totalCents(): Int? = if (partsCents() == null && laborCents() == null) null else (partsCents() ?: 0) + (laborCents() ?: 0)

    Scaffold(topBar = { TopBar(if (isRecall) "Mark Recall Fixed" else "Log to History", onBack = { nav.safeBack() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(card.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(v.displayName(), color = LocalExtra.current.muted)
            DateField("Date", date, { date = it }, modelYear = v.year, max = LocalDate.now().toString())
            Field("Mileage (${v.mileage_unit})", mileage, { mileage = it.filter { c -> c.isDigit() } }, numeric = true, thousands = true)
            Text("Who did the work", fontWeight = FontWeight.Bold)
            Segmented(listOf("diy" to "DIY", "shop" to "Shop"), by) { by = it }
            if (by == "diy") TimeBoxes(tHours, tMins, { tHours = it }, { tMins = it },
                hint = if (started != null) "From the timer. Change it if you need to." else null)
            else {
                Field("Shop name", shopName, { shopName = it.take(128) })
                Field("Labor", labor, { labor = it }, money = symbol)
            }
            if (!isRecall) {
                Text("Parts used", fontWeight = FontWeight.Bold)
                if (parts.isEmpty()) Text("No parts listed. Add any you used.", color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                parts.forEachIndexed { i, p ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Checkbox(p.used, { parts[i] = p.copy(used = it) }, Modifier.semantics { contentDescription = "Used ${p.name.ifBlank { "this part" }}" })
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (p.itemId != null) Text(p.name, fontWeight = FontWeight.SemiBold)
                            else Field("Part name", p.name, { parts[i] = p.copy(name = it.take(200)) })
                            Field("Cost", p.cost, { parts[i] = p.copy(cost = it) }, money = symbol)
                        }
                    }
                }
                SecondaryButton("Add a Part", "plus", Modifier.fillMaxWidth()) { parts.add(LogPart(null, "", "")) }
            }
            Field("Notes", notes, { notes = it.take(5000) }, singleLine = false)
            SectionCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Total", fontWeight = FontWeight.Bold)
                    Text(totalCents()?.let { money(it, repo.store.currency) } ?: "—", fontWeight = FontWeight.Bold)
                }
                Text("Saving will:", color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                listOfNotNull("Add it to ${v.displayName()}'s History",
                    card.reminder?.let { "Reset the reminder" }, card.recall?.let { "Mark the recall fixed" },
                    if (parts.any { it.used && it.itemId != null }) "Take the used parts off the Basket" else null,
                    if (by == "diy") "Keep the time for Metrics and Sauron" else null).forEach {
                    Text("✓ $it", style = MaterialTheme.typography.bodySmall)
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            PrimaryButton("Save to History", "check", Modifier.fillMaxWidth(), enabled = !saving) {
                if (runCatching { LocalDate.parse(date.trim()) }.isFailure) { error = "Enter the date as YYYY-MM-DD."; return@PrimaryButton }
                com.ratchetwrench.app.ui.dateBlock(date.trim(), v.year).let { if (it.isNotEmpty()) { error = it; return@PrimaryButton } }
                saving = true
                val catalog = Catalog.get(ctx)
                val typeKey = if (isRecall) "recall" else card.typeKey.ifBlank { "custom" }
                val kind = if (isRecall) "repair" else catalog.types.firstOrNull { it.key == typeKey }?.kinds?.firstOrNull() ?: "maintenance"
                val used = parts.filter { it.used && it.name.isNotBlank() }
                val pc = partsCents(); val lc = laborCents()
                val e = Entry(vehicle_id = v.id, kind = kind, type_key = typeKey, custom_type = if (typeKey == "custom") card.title.take(64) else "",
                    date = date.trim(), mileage = mileage.toIntOrNull(), description = card.title.take(500), cost_cents = totalCents(),
                    parts_cost_cents = pc, labor_cost_cents = lc, performed_by = by, shop_name = if (by == "shop") shopName.trim() else "",
                    notes = notes, minutes = if (by == "diy") JobTime.join(tHours, tMins) else null)
                val entryParts = used.map { p -> EntryPart(vehicle_id = v.id, entry_id = e.id, name = p.name.trim().take(200), quantity = 1, unit_cost_cents = parseMoney(p.cost)) }
                scope.launch {
                    runCatching { repo.logJob(card, e, entryParts, used.mapNotNull { it.itemId }) }
                        .onSuccess { onMain { nav.safeBack() } }
                        .onFailure { t -> onMain { saving = false; error = t.message ?: "Couldn't save." } }
                }
            }
        }
    }
}

/** Time to complete, in hours and minutes (D143).  Blank boxes = not timed. */
@Composable
fun TimeBoxes(hours: String, minutes: String, onHours: (String) -> Unit, onMinutes: (String) -> Unit, hint: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Time to complete", fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { Field("Hours", hours, { onHours(it.filter { c -> c.isDigit() }.take(4)) }, numeric = true) }
            Box(Modifier.weight(1f)) { Field("Minutes", minutes, { onMinutes(it.filter { c -> c.isDigit() }.take(4)) }, numeric = true) }
        }
        Text(hint ?: "The Service Board timer fills this in. Metrics and Sauron use it.", color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
    }
}
