// VehicleScreens.kt — one vehicle (tabs) and the add/edit vehicle form.
package com.ratchetwrench.app.ui.screens

import com.ratchetwrench.app.ui.moneyInputText
import com.ratchetwrench.app.ui.dateBlock
import com.ratchetwrench.app.ui.safeBack
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import com.ratchetwrench.app.ui.parseMoney
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.Api
import com.ratchetwrench.app.data.JsonFormat
import com.ratchetwrench.app.data.Nhtsa
import com.ratchetwrench.app.data.Part
import com.ratchetwrench.app.data.Reminder
import com.ratchetwrench.app.data.Spec
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.domain.Catalog
import com.ratchetwrench.app.domain.VehicleModels
import com.ratchetwrench.app.report.LocalReport
import com.ratchetwrench.app.domain.Reminders
import com.ratchetwrench.app.domain.Vin
import com.ratchetwrench.app.ui.DateField
import com.ratchetwrench.app.ui.validDate
import com.ratchetwrench.app.ui.Field
import com.ratchetwrench.app.ui.KindPill
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.Pill
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.Segmented
import com.ratchetwrench.app.ui.StatusPill
import com.ratchetwrench.app.ui.TopBar
import com.ratchetwrench.app.ui.TypeBadge
import com.ratchetwrench.app.ui.UiIcon
import com.ratchetwrench.app.ui.miles
import com.ratchetwrench.app.ui.money
import com.ratchetwrench.app.ui.prettyDate
import com.ratchetwrench.app.ui.takeResult
import com.ratchetwrench.app.ui.screens.pulse.diagnosticsItems
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDate

// In the order you use them: what's due, what fits, what was done, the specs.
// (Mileage is updated by tapping the mileage beside the photo; no separate tab.)
// "More" (last) holds the things you do now and then: Carfax, report, manufacturer site (issue #85, D134).
// The door sticker is read from Edit vehicle, right under the VIN (D153).
// Pulse (the OBD-II adapter) and Frodo (Sauron's test copy that also uses Pulse's readings) come right after Sauron (D141).
// Documents (issue #116) comes right after Specs: every file read there, with Open and Delete.
// Frodo is a test area: the Google Play build leaves it out (Daniel, D157).
/** Tabs kept for Pro in the Google Play build (D157, D185): a PRO tag on the tab, and a locked card inside. */
private val PRO_TABS = setOf("Sauron", "Documents")

@Composable
private fun LockedTab(nav: NavHostController, text: String) {
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        com.ratchetwrench.app.ui.ProLockedCard(text, { nav.navigate("pro") })
    }
}

/** A vehicle's tabs.  Motorcycles have no Pulse and no Frodo (Pulse's test area): most have no OBD-II port (Daniel, D194). */
private fun vehicleTabs(kind: String) = listOf("Reminders", "Parts", "History", "Metrics", "Sauron", "Pulse", "Frodo", "Specs", "Documents", "More")
    .filter { it != "Frodo" || !com.ratchetwrench.app.ui.Pro.isPlay }
    .filter { kind != "motorcycle" || it !in setOf("Pulse", "Frodo") }

/** Opens a web link in the phone's browser. */
fun openLink(context: Context, url: String) {
    if (!url.startsWith("https://")) return
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Download the history report PDF into Downloads and open it. */
suspend fun downloadReport(context: Context, v: Vehicle, query: Map<String, String> = emptyMap()): String = withContext(Dispatchers.IO) {
    // The report choices (issue #86) go as query parameters; none = the complete report.
    val q = query.entries.joinToString("&") { (k, x) -> "$k=" + java.net.URLEncoder.encode(x, "UTF-8") }
    // Interruptible: Cancel on the report screen stops the download right away.
    val bytes = kotlinx.coroutines.runInterruptible { Api(com.ratchetwrench.app.data.SecureStore(context)).bytes("/api/vehicles/${v.id}/report.pdf" + (if (q.isEmpty()) "" else "?$q")) }
    coroutineContext.ensureActive()  // cancelled: nothing is saved or opened
    val name = (v.fullName().ifBlank { v.displayName() }).replace(Regex("[^A-Za-z0-9]+"), "-") + "-history.pdf"
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, name)
        put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
        put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("Could not save the file.")
    resolver.openOutputStream(uri)!!.use { it.write(bytes) }
    values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
    resolver.update(uri, values, null, null)
    withContext(Dispatchers.Main) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
    "Saved to Downloads: $name"
}

@Composable
fun VehicleScreen(nav: NavHostController, id: String) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val vehicle by repo.db.vehicles().observe(id).collectAsState(initial = null)
    var tab by rememberSaveable { mutableStateOf(0) }
    var savedKind by rememberSaveable { mutableStateOf<String?>(null) }
    // After Add Service saves, show History on the kind just saved (issue #87).
    nav.takeResult<String>("savedKind")?.let { savedKind = it; tab = vehicleTabs("car").indexOf("History") }
    var showMileage by remember { mutableStateOf(false) }
    var showQuick by remember { mutableStateOf(false) }
    // Scrolling down hides the header (mileage) and the Add Service button so the list gets the room; scrolling up brings them back (D143).
    // The title bar with the back arrow and the tabs stay.
    var headerShown by remember { mutableStateOf(true) }
    val hideOnScroll = remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                if (available.y < -6f) headerShown = false else if (available.y > 6f) headerShown = true
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }
    val v = vehicle ?: return
    val tabs = vehicleTabs(v.kind)
    if (tab > tabs.lastIndex) tab = 0   // the vehicle was changed to a motorcycle: it has fewer tabs
    // The first time a vehicle is opened on a new install: the tour of its tabs (D154).  Shown once.
    androidx.compose.runtime.LaunchedEffect(v.id) {
        if (repo.store.vehicleTourPending) { repo.store.vehicleTourPending = false; nav.navigate("vehicle-tour/${v.id}") }
    }
    // "I'll do it later" on the setup list: say where the list lives.
    var setupNoteTick by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    nav.takeResult<Boolean>("setupNote")?.let { setupNoteTick++ }
    androidx.compose.runtime.LaunchedEffect(setupNoteTick) {
        if (setupNoteTick > 0) {
            val r = snack.showSnackbar(com.ratchetwrench.app.domain.Walkthrough.SETUP_NOTE, actionLabel = "Show me", duration = androidx.compose.material3.SnackbarDuration.Long)
            if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) tab = tabs.size - 1
        }
    }
    // The setup list can ask for a tab or the mileage box.
    androidx.compose.runtime.LaunchedEffect(com.ratchetwrench.app.ui.screens.VehicleTabRequest.tab, com.ratchetwrench.app.ui.screens.VehicleTabRequest.mileage) {
        com.ratchetwrench.app.ui.screens.VehicleTabRequest.tab?.let { t -> tabs.indexOf(t).takeIf { it >= 0 }?.let { tab = it } }
        if (com.ratchetwrench.app.ui.screens.VehicleTabRequest.mileage) showMileage = true
        com.ratchetwrench.app.ui.screens.VehicleTabRequest.tab = null
        com.ratchetwrench.app.ui.screens.VehicleTabRequest.mileage = false
    }
    androidx.compose.runtime.LaunchedEffect(com.ratchetwrench.app.ui.screens.VehicleTabRequest.kind) {
        com.ratchetwrench.app.ui.screens.VehicleTabRequest.kind?.let { savedKind = it; tab = tabs.indexOf("History"); headerShown = true }
        com.ratchetwrench.app.ui.screens.VehicleTabRequest.kind = null
    }
    val onPulse = tabs.getOrNull(tab) == "Pulse" && !com.ratchetwrench.app.ui.Pro.pulseSoon
    val links = Catalog.links(ctx, v.make, v.kind)
    val ownersUrl = v.owners_url.ifBlank { links.owners ?: "" }

    Scaffold(
        // The full vehicle as the title; editing starts from the Garage pencil (D138).
        // A soft green light at the right while the OBD-II adapter is connected to this vehicle; nothing otherwise (D141).
        topBar = { TopBar(v.fullName().ifBlank { v.displayName() }, onBack = { nav.safeBack() }) {
            if ("Pulse" in tabs && !com.ratchetwrench.app.ui.Pro.pulseSoon) com.ratchetwrench.app.ui.screens.pulse.PulseLight(v.id) { showQuick = true }
        } },
        snackbarHost = { SnackbarHost(snack) },
        // Add Service at the bottom, in easy reach (D143: the vehicle has no bottom bar, it gets this button instead).
        floatingActionButton = {
            AnimatedVisibility(headerShown,
                enter = androidx.compose.animation.scaleIn() + androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.scaleOut() + androidx.compose.animation.fadeOut()) {
                // On Pulse, Clear Codes sits beside it (D191): orange when there are codes to clear, and there without any, for a clean baseline.
                androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (onPulse) {
                    val clear = com.ratchetwrench.app.ui.screens.pulse.rememberClearCodes(nav, v) { savedKind = "diagnostics"; tab = tabs.indexOf("History") }
                    val codes by repo.db.diag().observeCodes(v.id).collectAsState(initial = emptyList())
                    val lit = codes.any { it.open }
                    val ink = if (lit) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                    androidx.compose.material3.ExtendedFloatingActionButton(onClick = clear, containerColor = if (lit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface, contentColor = ink) {
                        UiIcon("engine", tint = ink)
                        androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
                        Text("Clear Codes")
                    }
                }
                // The content overload keeps "Add Service" readable by screen readers (the icon+text overload drops the text).
                androidx.compose.material3.ExtendedFloatingActionButton(onClick = { nav.navigate("entry-edit/$id/new") }) {
                    UiIcon("plus", tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
                    Text("Add Service")
                }
                }
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).nestedScroll(hideOnScroll)) {
            // Compact header: the mileage (tap to update); no photo (D138).  Add Service is the button at the bottom (D143).
            AnimatedVisibility(headerShown) {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Tapping the mileage opens Update mileage (no separate button; issue #85).
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Update mileage") { showMileage = true }.padding(vertical = 4.dp)) {
                        Text(miles(v.current_mileage, v.mileage_unit), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        // No VIN line here (D139): it's in Specs and Edit vehicle.
                    }
                }
                // (The action chips moved to the More tab, the last one.)
                // (No "Coming up" card: Reminders is the first tab and lists the same things.)
            }
            }
            val locked = !com.ratchetwrench.app.ui.hasPro()
            PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 16.dp, containerColor = MaterialTheme.colorScheme.background) {
                tabs.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i; headerShown = true }, text = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(t, fontWeight = FontWeight.SemiBold)
                        if (locked && (t in PRO_TABS || (t == "Pulse" && com.ratchetwrench.app.ui.Pro.pulseSoon))) com.ratchetwrench.app.ui.ProTag("PRO")
                    }
                }) }
            }
            when (tabs.getOrNull(tab)) {
                "Reminders" -> RemindersTab(nav, v)
                "Parts" -> PartsTab(v)
                "History" -> HistoryTab(nav, v, savedKind) { savedKind = null }
                "Metrics" -> MetricsTab(nav, v)
                "Sauron" -> if (locked) LockedTab(nav, com.ratchetwrench.app.domain.ProLocks.SAURON) else com.ratchetwrench.app.ui.screens.alpha.AlphaTab(nav, v)
                "Pulse" -> if (com.ratchetwrench.app.ui.Pro.pulseSoon) Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    com.ratchetwrench.app.ui.ComingSoonCard(com.ratchetwrench.app.domain.ProLocks.PULSE)
                } else com.ratchetwrench.app.ui.screens.pulse.PulseTab(nav, v)
                "Frodo" -> com.ratchetwrench.app.ui.screens.alpha.AlphaTab(nav, v, frodo = true)
                "Specs" -> SpecsTab(nav, v)
                "Documents" -> if (locked) LockedTab(nav, com.ratchetwrench.app.domain.ProLocks.DOCUMENTS) else DocumentsTab(v)
                else -> MoreTab(v, ownersUrl, snack, onOpen = { nav.navigate(it) }, onWebsite = { openLink(ctx, ownersUrl) })
            }
        }
    }
    if (showQuick) com.ratchetwrench.app.ui.screens.pulse.PulseQuickSheet(v,
        onOpenPulse = { showQuick = false; tab = tabs.indexOf("Pulse") }, onOpenCodes = { showQuick = false; nav.navigate("codes/${v.id}") }, onDismiss = { showQuick = false })
    if (showMileage) {
        var text by remember { mutableStateOf(v.current_mileage?.toString() ?: "") }
        AlertDialog(onDismissRequest = { showMileage = false }, title = { Text("Update mileage") },
            text = { Field("Current mileage (${v.mileage_unit})", text, { text = it.filter { c -> c.isDigit() } }, numeric = true, thousands = true) },
            confirmButton = { TextButton({
                text.filter { it.isDigit() }.toIntOrNull()?.let { m -> scope.launch { repo.setCurrentMileage(v.id, m) } }
                showMileage = false
            }) { Text("Save") } },
            dismissButton = { TextButton({ showMileage = false }) { Text("Cancel") } })
    }
}

@Composable
private fun HistoryTab(nav: NavHostController, v: Vehicle, showKind: String? = null, onShown: () -> Unit = {}) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val entries by repo.db.entries().observeFor(v.id).collectAsState(initial = emptyList())
    val recalls by repo.db.recalls().observeFor(v.id).collectAsState(initial = emptyList())
    val diagCodes by repo.db.diag().observeCodes(v.id).collectAsState(initial = emptyList())
    val diagEvents by repo.db.diag().observeEvents(v.id).collectAsState(initial = emptyList())
    // Diagnostics (Pulse) sits beside Inspections once there is an adapter or anything to show.
    var clearShown by remember { mutableStateOf<com.ratchetwrench.app.data.DiagEvent?>(null) }
    clearShown?.let { com.ratchetwrench.app.ui.screens.pulse.ClearDetails(v, it) { clearShown = null } }
    val hasDiag = repo.store.obdAddress.isNotEmpty() || diagCodes.any { it.in_history } || diagEvents.isNotEmpty()
    var filter by rememberSaveable { mutableStateOf("") }
    androidx.compose.runtime.LaunchedEffect(showKind) { if (showKind != null) { filter = showKind; onShown() } }
    val scope = rememberCoroutineScope()
    // No "All": every record is under its own kind, and "All" never included the recalls.  Only kinds with records get a button (plus the two
    // everyone uses, and Ownership expenses when a purchase price was entered, since the price is listed there).
    val hasPrice = v.purchase_price_cents != null
    val kindKeys = com.ratchetwrench.app.domain.Kinds.ORDER.filter { k -> k == "maintenance" || k == "repair" || entries.any { it.kind == k } || (k == "expense" && hasPrice) }
    // The first time, the first kind that has records.
    val active = if (filter == "recalls" || (filter == "diagnostics" && hasDiag) || filter in kindKeys) filter else com.ratchetwrench.app.domain.Kinds.ORDER.firstOrNull { k -> entries.any { it.kind == k } } ?: "maintenance"
    val shown = entries.filter { it.kind == active }
    val recallRows = com.ratchetwrench.app.domain.Recalls.sorted(recalls, entries, LocalDate.now())
    val openRecalls = recallRows.count { it.second.status == "open" }
    var recallStatus by remember { mutableStateOf<String?>(null) }
    fun refreshRecalls() {
        recallStatus = "Checking NHTSA for recalls…"
        scope.launch {
            val msg = runCatching { repo.refreshRecalls(v) }.fold(
                { n -> if (n > 0) "$n new recall${if (n == 1) "" else "s"} found." else "Checked NHTSA just now." },
                { it.message ?: "Couldn't reach NHTSA." })
            com.ratchetwrench.app.ui.onMain { recallStatus = msg }
        }
    }
    // Look up recalls once when the vehicle is opened (only year/make/model are sent).
    androidx.compose.runtime.LaunchedEffect(v.id, v.year, v.make, v.model) { if (v.year != null && v.make.isNotBlank() && v.model.isNotBlank()) refreshRecalls() }
    // "Review my old entries" (issue #18, phase 7): proposals only — nothing moves until the owner confirms.
    var dismissedIds by remember { mutableStateOf(repo.store.reviewDismissed) }
    var reviewOpen by rememberSaveable { mutableStateOf(false) }
    val ticked = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    var confirmChange by remember { mutableStateOf<List<Pair<com.ratchetwrench.app.data.Entry, String>>?>(null) }
    val catalogForReview = Catalog.get(ctx)
    val proposals = entries.mapNotNull { e -> com.ratchetwrench.app.domain.Kinds.proposeKind(catalogForReview, e.type_key, e.kind)?.let { e to it } }
        .filter { it.first.id !in dismissedIds && !it.first.kind_confirmed }
    fun nameOf(e: com.ratchetwrench.app.data.Entry) = e.custom_type.ifBlank { Catalog.typeLabel(ctx, e.type_key) }
    fun keepAsIs(ids: List<String>) {
        // saved with the record, so the server and every other device agree (issue #67); the local list stays as the fallback
        repo.store.reviewDismissed = repo.store.reviewDismissed + ids; dismissedIds = repo.store.reviewDismissed; ticked.removeAll(ids.toSet())
        scope.launch { repo.confirmKinds(ids) }
    }
    // Records kept on this phone before that was saved with them: send it once.
    androidx.compose.runtime.LaunchedEffect(entries.size) { repo.confirmKinds(entries.filter { it.id in dismissedIds && !it.kind_confirmed }.map { it.id }) }
    LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (active != "recalls" && active != "diagnostics" && proposals.isNotEmpty()) item {
            SectionCard {
                Text("${proposals.size} older record${if (proposals.size == 1) "" else "s"} may belong in a different category", fontWeight = FontWeight.Bold)
                Text("These were saved under a different category than the one you've chosen. Nothing changes without your approval.",
                    color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                SecondaryButton(if (reviewOpen) "Hide the list" else "Review ${proposals.size} record${if (proposals.size == 1) "" else "s"}", null, Modifier.fillMaxWidth()) { reviewOpen = !reviewOpen }
                if (reviewOpen) {
                    proposals.forEach { (e, to) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Checkbox(e.id in ticked, { on -> if (on) ticked.add(e.id) else ticked.remove(e.id) },
                                Modifier.semantics { contentDescription = "Select ${nameOf(e)}" })
                            Column(Modifier.weight(1f)) {
                                Text(nameOf(e), fontWeight = FontWeight.SemiBold)
                                Text("${prettyDate(e.date)} · ${money(e.cost_cents, repo.store.currency)}", color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                                Text("${com.ratchetwrench.app.domain.Kinds.label(e.kind)} → ${com.ratchetwrench.app.domain.Kinds.label(to)}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SecondaryButton("Change", null, Modifier.weight(1f)) { confirmChange = listOf(e to to) }
                            SecondaryButton("Keep as is", null, Modifier.weight(1f)) { keepAsIs(listOf(e.id)) }
                        }
                    }
                    PrimaryButton("Change the ticked records (${ticked.size})", "check", Modifier.fillMaxWidth(), enabled = ticked.isNotEmpty()) {
                        confirmChange = proposals.filter { it.first.id in ticked }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryButton("Tick all", null, Modifier.weight(1f)) { ticked.clear(); ticked.addAll(proposals.map { it.first.id }) }
                        SecondaryButton("Keep all as they are", null, Modifier.weight(1f)) { keepAsIs(proposals.map { it.first.id }) }
                    }
                }
            }
        }
        item {
            Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState())) {
                val plain = kindKeys.map { it to com.ratchetwrench.app.domain.Kinds.PLURAL.getValue(it) }
                val at = plain.indexOfFirst { it.first == "inspection" }.let { if (it >= 0) it + 1 else plain.indexOfFirst { p -> p.first == "repair" } + 1 }
                val kindOptions = if (hasDiag) plain.take(at) + ("diagnostics" to "Diagnostics") + plain.drop(at) else plain
                Segmented(kindOptions + ("recalls" to if (openRecalls > 0) "Recalls ($openRecalls)" else "Recalls"), active) { filter = it }
            }
        }
        if (active == "recalls") { recallItems(nav, v, recallRows, repo, recallStatus) { refreshRecalls() }; return@LazyColumn }
        if (active == "diagnostics") { diagnosticsItems(nav, v, diagCodes, diagEvents) { clearShown = it }; return@LazyColumn }
        // The purchase price is part of what owning the vehicle cost: listed first under Ownership expenses, only when it was entered.
        if (active == "expense" && v.purchase_price_cents != null) item {
            val how = mapOf("new" to "Bought new", "used" to "Bought used", "leased" to "Leased", "gifted" to "Gifted", "other" to "Acquired")[v.purchase_type]
            val facts = listOfNotNull(v.purchase_date?.let { "${how ?: "Acquired"} ${prettyDate(it)}" } ?: how, v.purchase_mileage?.let { miles(it, v.mileage_unit) }).joinToString(" · ")
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(14.dp).semantics(mergeDescendants = true) {
                contentDescription = "Purchase price ${money(v.purchase_price_cents, repo.store.currency)}. $facts" }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Purchase price", fontWeight = FontWeight.Bold)
                    if (facts.isNotBlank()) Text(facts, color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                }
                Text(money(v.purchase_price_cents, repo.store.currency), fontWeight = FontWeight.SemiBold)
            }
        }
        if (shown.isEmpty() && !(active == "expense" && v.purchase_price_cents != null)) item { Text("No records yet. Tap “Add Service”.", color = LocalExtra.current.muted) }
        items(shown, key = { it.id }) { e ->
            ListRow(onClick = { nav.navigate("entry/${e.id}") }) {
                TypeBadge(e.type_key, e.kind)
                Column(Modifier.weight(1f)) {
                    Text(e.custom_type.ifBlank { if (e.type_key == "custom" && e.description.isNotBlank()) e.description else Catalog.typeLabel(ctx, e.type_key) }, fontWeight = FontWeight.Bold)
                    if (e.description.isNotBlank()) Text(e.description, maxLines = 2)
                    Text(listOfNotNull(prettyDate(e.date), e.mileage?.let { miles(it, v.mileage_unit) }, if (e.performed_by == "shop") e.shop_name.ifBlank { "Shop" } else "DIY",
                        // how long a DIY job took (D143), from the Service Board timer or typed in
                        if (e.performed_by != "shop") com.ratchetwrench.app.domain.JobTime.durText(e.minutes).takeIf { it.isNotEmpty() }?.let { "took $it" } else null)
                        .joinToString(" · "), color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                }
                Column(horizontalAlignment = Alignment.End) { KindPill(e.kind); Text(money(e.cost_cents, repo.store.currency), fontWeight = FontWeight.SemiBold) }
            }
        }
    }
    confirmChange?.let { rows ->
        AlertDialog(onDismissRequest = { confirmChange = null }, title = { Text("Change ${rows.size} record${if (rows.size == 1) "" else "s"}?") },
            text = { Text(rows.take(6).joinToString("; ") { (e, to) -> "${nameOf(e)} (${prettyDate(e.date)}): ${com.ratchetwrench.app.domain.Kinds.label(e.kind)} → ${com.ratchetwrench.app.domain.Kinds.label(to)}" } +
                (if (rows.size > 6) "; …and ${rows.size - 6} more" else "") +
                ". Only their kind changes; everything else stays. Totals move too: Ownership expenses are counted separately from maintenance cost.") },
            confirmButton = { TextButton({
                confirmChange = null
                scope.launch { rows.forEach { (e, to) -> repo.saveEntry(e.copy(kind = to), isNew = false) }; ticked.removeAll(rows.map { it.first.id }.toSet()) }
            }) { Text("Yes, change") } },
            dismissButton = { TextButton({ confirmChange = null }) { Text("Cancel") } })
    }
}

/** Colour + text for a spec's source label. */
@Composable
fun SourcePill(source: String) {
    val x = LocalExtra.current
    // Labels come from the shared catalog, so they match the web app.
    val label = Catalog.get(LocalContext.current).spec_sources[source] ?: "Unverified"
    when (source) {
        "vin", "provider", "carfax" -> Pill(label, MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurface)
        "sticker" -> Pill(label, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
        "manual" -> Pill(label, MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
        "user" -> Pill(label, x.okSoft, x.ok)
        else -> Pill(label, x.warnSoft, x.warn)
    }
}

@Composable
private fun SpecsTab(nav: NavHostController, v: Vehicle) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val specs by repo.db.specs().observeFor(v.id).collectAsState(initial = emptyList())
    val byKey = specs.associateBy { it.key }
    var editing by remember { mutableStateOf<Pair<String, Spec?>?>(null) }
    val carOnly = setOf("power_steering_fluid_type", "differential_fluid_type", "seating_capacity", "wiper_size_driver", "wiper_size_passenger", "tire_size_spare", "tire_pressure_spare", "front_differential_fluid_type", "transfer_case_fluid_type", "washer_fluid_capacity", "ac_refrigerant", "towing_capacity", "payload_capacity", "bulb_fog", "battery_group")
    val bikeOnly = setOf("fork_oil_type", "chain_size", "sprocket_front", "sprocket_rear", "chain_slack", "front_axle_torque", "rear_axle_torque", "drain_bolt_torque", "valve_clearance_intake", "valve_clearance_exhaust", "idle_speed", "brake_pad_wear_limit",
      "clutch_fluid_type", "fork_oil_capacity", "fork_oil_level", "final_drive_oil_type", "final_drive_oil_capacity", "primary_oil_type", "primary_oil_capacity", "battery_type", "tread_depth_min", "brake_pad_front", "brake_pad_rear", "brake_caliper_front", "brake_caliper_rear", "brake_disc_front", "brake_disc_rear", "brake_disc_limit_front", "brake_disc_limit_rear", "chain_wear_limit", "chain_lube_type", "belt_deflection", "clutch_lever_play", "throttle_play")
    val fromManual = Catalog.get(ctx).manual_specs.toSet()
    val defs = Catalog.get(ctx).specs.filter { byKey.containsKey(it.key) || (if (v.kind == "motorcycle") it.key !in carOnly else it.key !in bikeOnly) }
    LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { DocTiles(nav, v); AlsoCard(nav, v) } }
        // Paint code known but no colour name: suggest one from the curated table.
        val code = byKey["paint_code"]?.value
        val colour = if (!code.isNullOrBlank() && byKey["paint_color"]?.value.isNullOrBlank())
            com.ratchetwrench.app.domain.Paint.name(Catalog.get(ctx).paint_codes, v.make, code) else null
        if (colour != null) item {
            SectionCard {
                Text("Paint code $code on a ${v.make} is $colour.")
                SecondaryButton("Use it", "check") { scope.launch { repo.saveSpec(v.id, "paint_color", colour, "user") } }
            }
        }
        // VIN, year, make, model, trim are part of the vehicle (and its title); edited with Edit vehicle.
        item { Text("VEHICLE", style = MaterialTheme.typography.labelMedium, color = LocalExtra.current.muted, modifier = Modifier.padding(top = 10.dp)) }
        items(listOf("VIN" to v.vin, "Year" to v.year?.toString(), "Make" to v.make, "Model" to v.model, "Trim" to v.trim), key = { "veh-" + it.first }) { (label, value) ->
            ListRow(onClick = { nav.navigate("vehicle-edit/${v.id}") }) {
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                    if (value.isNullOrBlank()) Text("Unknown", fontStyle = FontStyle.Italic, color = LocalExtra.current.muted)
                    else Text(value, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        defs.groupBy { it.group }.forEach { (group, list) ->
            item { Text(group.uppercase(), style = MaterialTheme.typography.labelMedium, color = LocalExtra.current.muted, modifier = Modifier.padding(top = 10.dp)) }
            items(list, key = { it.key }) { d ->
                val s = byKey[d.key]
                ListRow(onClick = { editing = d.key to s }) {
                    Column(Modifier.weight(1f)) {
                        Text(d.label, style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                        if (s?.value.isNullOrBlank()) {
                            // Tapping the row opens the edit box (type it in); the box also offers the manual.
                            if (d.key in fromManual) Text("Not set · type it in or import from owner's manual", fontStyle = FontStyle.Italic,
                                color = LocalExtra.current.muted)
                            else Text("Unknown", fontStyle = FontStyle.Italic, color = LocalExtra.current.muted)
                        }
                        else Text(s.value, fontWeight = FontWeight.SemiBold)
                    }
                    if (s != null && s.value.isNotBlank()) SourcePill(s.source)
                }
            }
        }
    }
    editing?.let { (key, s) ->
        var value by remember(key) { mutableStateOf(s?.value ?: "") }
        var unverified by remember(key) { mutableStateOf(s?.source == "unverified") }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text(Catalog.specLabel(ctx, key)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field("Value", value, { value = it }, hint = Catalog.get(ctx).specs.firstOrNull { it.key == key }?.hint?.ifBlank { null })
                    Segmented(listOf("user" to "Entered by me", "unverified" to "Unverified"), if (unverified) "unverified" else "user") { unverified = it == "unverified" }
                    if (key in fromManual) TextButton({ editing = null; nav.navigate("manual/${v.id}") }) { Text("Import from owner's manual") }
                }
            },
            confirmButton = { TextButton({
                scope.launch { if (value.isBlank() && s != null) repo.deleteSpec(s.id) else if (value.isNotBlank()) repo.saveSpec(v.id, key, value.trim(), if (unverified) "unverified" else "user") }
                editing = null
            }) { Text("Save") } },
            dismissButton = { TextButton({ editing = null }) { Text("Cancel") } })
    }
}

@Composable
private fun RemindersTab(nav: NavHostController, v: Vehicle) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val rems by repo.db.reminders().observeFor(v.id).collectAsState(initial = emptyList())
    val openCodes = repo.db.diag().observeCodes(v.id).collectAsState(initial = emptyList()).value.count { it.open }
    var creating by remember { mutableStateOf(false) }
    val shopCtx = com.ratchetwrench.app.ui.rememberShopContext(v)
    val shopOn = com.ratchetwrench.app.ui.shoppingOn()
    var shopping by remember { mutableStateOf<Pair<String, List<com.ratchetwrench.app.domain.ShopItem>>?>(null) }
    fun shopItems(r: Reminder) = if (shopOn) com.ratchetwrench.app.domain.Shopping.itemsFor(r.type_key, shopCtx, Catalog.get(ctx)) else emptyList()
    LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { PrimaryButton("Add Reminder", "plus") { creating = true } }
        // Pulse: open trouble codes, just under the button (the code and what it means; no readings).
        if (openCodes > 0 && v.kind != "motorcycle") item { com.ratchetwrench.app.ui.screens.pulse.ReminderCodesCard(nav, v) }
        if (rems.isEmpty()) item { Text("Example: oil change every 5,000 ${v.mileage_unit} or 6 months, whichever comes first.", color = LocalExtra.current.muted) }
        // Overdue first, then due soon, then everything in good standing.
        items(Reminders.byUrgency(rems, v.current_mileage), key = { it.id }) { r ->
            val st = Reminders.status(r, v.current_mileage)
            // Tap: the reminder's page (Mark as done, Edit schedule, Find Products).
            ListRow(onClick = { nav.navigate("reminder/${r.id}") }) {
                TypeBadge(r.type_key, "neutral")
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(r.title.ifBlank { Catalog.typeLabel(ctx, r.type_key) }, fontWeight = FontWeight.Bold)
                    Text(st.describe(v.mileage_unit), color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                    Text(listOfNotNull(r.interval_miles?.let { "every %,d %s".format(it, v.mileage_unit) }, r.interval_months?.let { "every $it months" }).joinToString(" or "),
                        color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                    // Smart Shopping: only reminders with something to buy get the button
                    // (under the text, so the reminder's name keeps its room).
                    val items = shopItems(r)
                    val name = r.title.ifBlank { Catalog.typeLabel(ctx, r.type_key) }
                    if (items.isNotEmpty()) SecondaryButton("Find Products", "cart", Modifier.padding(top = 4.dp).semantics { contentDescription = "Find Products for $name" }) { shopping = "Find Products — $name" to items }
                }
                StatusPill(st.status)
            }
        }
    }
    if (creating) ReminderEditor(v, null) { creating = false }
    shopping?.let { (title, items) -> com.ratchetwrench.app.ui.ShoppingDialog(title, items, v.kind) { shopping = null } }
}

/**
 * Add or edit a reminder's schedule ("every N miles or M months") and when it
 * was last done.  Used for "Add reminder" and by the reminder page's
 * "Edit schedule".
 */
@Composable
fun ReminderEditor(v: Vehicle, r: Reminder?, onClose: () -> Unit) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    var type by remember(r) { mutableStateOf(r?.type_key ?: "oil_change") }
    var miles by remember(r) { mutableStateOf(r?.interval_miles?.toString() ?: "") }
    var months by remember(r) { mutableStateOf(r?.interval_months?.toString() ?: "") }
    var lastDate by remember(r) { mutableStateOf(r?.last_done_date ?: "") }
    var lastMiles by remember(r) { mutableStateOf(r?.last_done_mileage?.toString() ?: "") }
    AlertDialog(onDismissRequest = onClose, title = { Text(if (r == null) "New reminder" else "Edit schedule") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TypeDropdown(v.kind, type) { type = it }
                Field("Every … ${v.mileage_unit}", miles, { miles = it.filter { c -> c.isDigit() } }, numeric = true, thousands = true)
                Field("Every … months", months, { months = it }, numeric = true)
                DateField("Last done", lastDate, { lastDate = it }, modelYear = v.year)
                Field("Last done (${v.mileage_unit})", lastMiles, { lastMiles = it.filter { c -> c.isDigit() } }, numeric = true, thousands = true)
            }
        },
        confirmButton = { TextButton({
            val date = lastDate.trim().takeIf { runCatching { LocalDate.parse(it) }.isSuccess }
            val base = r ?: Reminder(vehicle_id = v.id)
            scope.launch {
                repo.saveReminder(base.copy(type_key = type, interval_miles = miles.filter { it.isDigit() }.toIntOrNull(),
                    interval_months = months.filter { it.isDigit() }.toIntOrNull(), last_done_date = date, last_done_mileage = lastMiles.filter { it.isDigit() }.toIntOrNull()))
            }
            onClose()
        }, enabled = lastDate.isBlank() || dateBlock(lastDate.trim(), v.year).isEmpty()) { Text("Save") } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } })
}

/** The More tab: the things you do now and then, as tiles two to a row (issue #85). No Mileage tile: tap the mileage beside the photo. */
/**
 * Documents (issue #116): every file the owner gave the app for this vehicle — manuals, warranty booklets, maintenance
 * guides, the Carfax report, photos — with what it is used for, Open and Delete.  Deleting a file never deletes what was
 * saved from it: the specs, schedule, reminders and warranty stay, and Specs offers the import again.
 */
@Composable
private fun DocumentsTab(v: Vehicle) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val atts by repo.db.attachments().observeForVehicle(v.id).collectAsState(initial = emptyList())
    val docs by repo.db.schedule().observeDocs(v.id).collectAsState(initial = emptyList())
    val warranty by repo.db.warranty().observeFor(v.id).collectAsState(initial = emptyList())
    val files = atts.filter { it.deleted_at == null && it.category != "vehicle_photo" && it.fileHere() }.sortedByDescending { it.created_at }
    val used = com.ratchetwrench.app.domain.Documents.uses(files.map { it.toDocFile() },
        docs.map { com.ratchetwrench.app.domain.DocSchedule(it.id, it.attachment_id, it.doc_type, it.in_use, it.deleted_at != null) }, warranty.map { it.attachment_id })
    var deleting by remember { mutableStateOf<com.ratchetwrench.app.data.Attachment?>(null) }
    var opening by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    val x = LocalExtra.current
    val entries by repo.db.entries().observeFor(v.id).collectAsState(initial = emptyList())
    fun name(a: com.ratchetwrench.app.data.Attachment): String {
        // A job photo saved before photos were named for their job: show the job, date and mileage instead of a code.
        val e = a.entry_id?.let { id -> entries.firstOrNull { it.id == id } }
        if (e != null && com.ratchetwrench.app.domain.Documents.isCodeName(a.caption)) {
            val job = if (e.type_key == "custom" && e.custom_type.isNotBlank()) e.custom_type.trim() else Catalog.typeLabel(ctx, e.type_key)
            return com.ratchetwrench.app.domain.Documents.jobPhotoName(job, e.date, e.mileage, v.mileage_unit)
        }
        return com.ratchetwrench.app.domain.Documents.name(a.caption, a.original_name, used[a.id])
    }
    fun size(n: Int) = if (n >= 1_048_576) "%.1f MB".format(java.util.Locale.US, n / 1_048_576.0) else "${maxOf(1, n / 1024)} KB"
    fun open(a: com.ratchetwrench.app.data.Attachment) {
        opening = a.id; note = null
        scope.launch {
            try {
                val f = withContext(Dispatchers.IO) { com.ratchetwrench.app.data.DocCache.get(ctx, repo.store, a) }
                val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, a.content_type)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Open").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: android.content.ActivityNotFoundException) { note = "No app on this phone opens this kind of file." }
            catch (e: Exception) { note = e.message ?: "The file couldn't be opened." }
            finally { opening = null }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        note?.let { SectionCard { Text(it, color = x.repair) } }
        if (files.isEmpty()) {
            Text("No documents yet. PDFs you read in Specs (the owner's manual, the schedule, the warranty), your Carfax report and photos show up here.",
                color = x.muted, modifier = Modifier.padding(8.dp))
        }
        files.forEach { a ->
            val pdf = a.content_type == "application/pdf"
            val u = used[a.id].orEmpty()
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    UiIcon(if (pdf) "report" else "image", Modifier.size(24.dp), MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f)) {
                        Text(name(a), fontWeight = FontWeight.SemiBold)
                        Text(listOfNotNull(if (pdf) "PDF" else "Photo", a.page_count?.let { "$it pages" }, a.size_bytes.takeIf { it > 0 }?.let { size(it) },
                            prettyDocDate(a.created_at)?.let { "Added $it" }).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = x.muted)
                    }
                }
                if (u.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (k in listOf("manual", "schedule", "warranty")) if (k in u) com.ratchetwrench.app.ui.Pill(docKind(k).title, x.inspectSoft, x.inspect)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton(if (opening == a.id) "Opening…" else "Open", "external", Modifier.weight(1f), enabled = opening == null) { open(a) }
                    SecondaryButton("Delete", "trash", Modifier.weight(1f)) { deleting = a }
                }
            }
        }
    }
    deleting?.let { a ->
        val u = used[a.id].orEmpty()
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete “${name(a)}”?") },
            text = { Text("The file is erased from this phone" + (if (repo.store.mode == "server") " and your computer" else "") +
                (if (u.isNotEmpty()) ". What you saved from it stays: the specs, schedule, reminders and warranty from it are kept. You can import a new one any time, and it updates them where needed." else ".")) },
            confirmButton = { TextButton({ deleting = null; scope.launch { repo.deleteDocument(a.id) } }) { Text("Delete", color = x.repair) } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } })
    }
}

@Composable
private fun MoreTab(v: Vehicle, ownersUrl: String, snack: androidx.compose.material3.SnackbarHostState, onOpen: (String) -> Unit, onWebsite: () -> Unit) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    var hidden by remember(v.id) { mutableStateOf(repo.store.setupHidden(v.id)) }
    val setup = rememberSetupState(v)
    val tiles = buildList {
        add(Triple("Import Carfax", "carfax", "Add service records from a Carfax PDF") to { onOpen("carfax/${v.id}") })
        add(Triple("Generate Report{PRO}", "download", "History report as a PDF") to { onOpen("report/${v.id}") })
        if (ownersUrl.isNotBlank()) add(Triple("Manufacturer Website", "factory", "${v.make.ifBlank { "Manufacturer" }} owners site") to onWebsite)
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // First: the setup list and how far along it is (D154), until everything is done or the owner hides it (D188).
        if (!hidden && setup.count < setup.total)
            MoreTile(com.ratchetwrench.app.domain.Walkthrough.LIST_TITLE, "checklist", "${setup.count} of ${setup.total} done",
                wide = true, modifier = Modifier.fillMaxWidth(), action = "Hide" to {
                    repo.store.setSetupHidden(v.id, true); hidden = true
                    scope.launch {
                        val r = snack.showSnackbar(com.ratchetwrench.app.domain.Walkthrough.HIDDEN_NOTE, actionLabel = "Undo", duration = androidx.compose.material3.SnackbarDuration.Long)
                        if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) { repo.store.setSetupHidden(v.id, false); hidden = false }
                    }
                }) { onOpen("setup/${v.id}") }
        tiles.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // An odd last tile spans the row.
                pair.forEach { (t, onClick) -> MoreTile(t.first, t.second, t.third, wide = pair.size == 1, modifier = Modifier.weight(1f), onClick = onClick) }
            }
        }
    }
}

@Composable
private fun MoreTile(title: String, icon: String, hint: String, wide: Boolean, modifier: Modifier, action: Pair<String, () -> Unit>? = null, onClick: () -> Unit) {
    val brand = MaterialTheme.colorScheme.primary
    androidx.compose.material3.OutlinedCard(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(16.dp),
        colors = androidx.compose.material3.CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        val iconBox = @Composable {
            androidx.compose.foundation.layout.Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(brand.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center) { UiIcon(icon, Modifier.size(22.dp), brand) }
        }
        val words = @Composable {
            // A {PRO} mark draws a small tag in the Play build without Pro (D185), and nothing otherwise.
            com.ratchetwrench.app.ui.TaggedText(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
        }
        if (wide) Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            iconBox(); Column(Modifier.weight(1f)) { words() }
            action?.let { (label, act) -> TextButton(act) { Text(label) } }
        } else Column(Modifier.padding(14.dp).heightIn(min = 118.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { iconBox(); words() }
    }
}

/** A simple type chooser (dropdown) used in dialogs. */
@Composable
fun TypeDropdown(kind: String, selected: String, onSelect: (String) -> Unit) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    Column {
        SecondaryButton(Catalog.typeLabel(ctx, selected), "chevron_down", Modifier.fillMaxWidth()) { open = true }
        androidx.compose.material3.DropdownMenu(open, { open = false }) {
            Catalog.typesFor(ctx, kind).forEach { t ->
                androidx.compose.material3.DropdownMenuItem(text = { Text(t.label) }, leadingIcon = { TypeBadge(t.key, "neutral", 32.dp) },
                    onClick = { onSelect(t.key); open = false })
            }
        }
    }
}

@Composable
private fun PartsTab(v: Vehicle) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val parts by repo.db.parts().observeFor(v.id).collectAsState(initial = emptyList())
    var editing by remember { mutableStateOf<Part?>(null) }
    val partsUrl = v.parts_url.ifBlank { Catalog.links(ctx, v.make, v.kind).parts ?: "" }
    val shopCtx = com.ratchetwrench.app.ui.rememberShopContext(v)
    val shopOn = com.ratchetwrench.app.ui.shoppingOn()
    var shopping by remember { mutableStateOf<Pair<String, List<com.ratchetwrench.app.domain.ShopItem>>?>(null) }
    LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Add part", "plus") { editing = Part(vehicle_id = v.id, type_key = "oil_filter") }
                if (partsUrl.isNotBlank()) SecondaryButton("${v.make.ifBlank { "Official" }} parts", "external") { openLink(ctx, partsUrl) }
            }
        }
        items(parts, key = { it.id }) { p ->
            ListRow(onClick = { editing = p }) {
                TypeBadge(p.type_key, "neutral")
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(p.name.ifBlank { Catalog.typeLabel(ctx, p.type_key) }, fontWeight = FontWeight.Bold)
                    Text(p.part_number.ifBlank { "No part number yet" }, fontWeight = FontWeight.SemiBold)
                    if (p.notes.isNotBlank()) Text(p.notes, color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                }
                // The two actions sit at the right of the part, centred with its text (not on a line of their own below it, issue #28).
                // They are small icon-only buttons (shopping cart = Find Products), so the part's name keeps its room.
                val partName = p.name.ifBlank { Catalog.typeLabel(ctx, p.type_key) }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Smart Shopping: search this part (its exact part number when saved).
                    if (shopOn) com.ratchetwrench.app.ui.IconOnlyButton("cart", "Find Products for $partName", size = 44.dp) {
                        val (q, exact) = com.ratchetwrench.app.domain.Shopping.partQuery(p.part_number, p.name, Catalog.typeLabel(ctx, p.type_key), shopCtx)
                        shopping = "Find Products — $partName" to listOf(com.ratchetwrench.app.domain.ShopItem(partName, q, exact, null,
                            p.part_number.trim().ifEmpty { null }, com.ratchetwrench.app.domain.Shopping.vehicleOf(shopCtx)))
                    }
                    // Put it on the shopping list (once): a shopping basket with a plus (the owner's choice), no text.
                    com.ratchetwrench.app.ui.IconOnlyButton("basket_plus", "Add $partName to the shopping list", size = 44.dp) {
                        scope.launch {
                            val added = repo.addToShoppingList(listOf(com.ratchetwrench.app.data.ShoppingItem(vehicle_id = v.id, part_id = p.id,
                                type_key = p.type_key, description = partName, part_number = p.part_number)))
                            com.ratchetwrench.app.ui.onMain {
                                android.widget.Toast.makeText(ctx, if (added == 0) "Already on your shopping list" else "Added to the shopping list",
                                    android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
        }
    }
    shopping?.let { (title, items) -> com.ratchetwrench.app.ui.ShoppingDialog(title, items, v.kind) { shopping = null } }
    editing?.let { p ->
        var type by remember(p.id) { mutableStateOf(p.type_key) }
        var name by remember(p.id) { mutableStateOf(p.name) }
        var number by remember(p.id) { mutableStateOf(p.part_number) }
        var brand by remember(p.id) { mutableStateOf(p.brand) }
        var notes by remember(p.id) { mutableStateOf(p.notes) }
        val exists = parts.any { it.id == p.id }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text(if (exists) "Edit part" else "Add part") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TypeDropdown(v.kind, type) { type = it }
                    Field("Name", name, { name = it })
                    Field("OEM part number", number, { number = it })
                    Field("Brand", brand, { brand = it })
                    Field("Notes", notes, { notes = it }, singleLine = false)
                }
            },
            confirmButton = { TextButton({ scope.launch { repo.savePart(p.copy(type_key = type, name = name, part_number = number, brand = brand, notes = notes)) }; editing = null }) { Text("Save") } },
            dismissButton = {
                Row {
                    if (exists) TextButton({ scope.launch { repo.deletePart(p.id) }; editing = null }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    TextButton({ editing = null }) { Text("Cancel") }
                }
            })
    }
}

// ===========================================================================
// Add / edit vehicle, with VIN barcode scanning and VIN decoding
// ===========================================================================
@Composable
fun VehicleEditScreen(nav: NavHostController, id: String?) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    // Saveable: going to the barcode scanner or camera and back must NEVER
    // reload the saved vehicle over what you typed, or drop VIN-decoded specs.
    var loaded by rememberSaveable { mutableStateOf(id == null) }
    var base by remember { mutableStateOf(Vehicle(mileage_unit = repo.store.distanceUnit)) }
    var kind by rememberSaveable { mutableStateOf("car") }
    var vin by rememberSaveable { mutableStateOf("") }
    var year by rememberSaveable { mutableStateOf("") }
    var make by rememberSaveable { mutableStateOf("") }
    var model by rememberSaveable { mutableStateOf("") }
    var trim by rememberSaveable { mutableStateOf("") }
    var nick by rememberSaveable { mutableStateOf("") }
    var mileage by rememberSaveable { mutableStateOf("") }
    var unit by rememberSaveable { mutableStateOf(repo.store.distanceUnit) }
    var decodedRaw by rememberSaveable { mutableStateOf(ArrayList<String>()) }  // "key\u0001value"
    val decodedSpecs: List<Pair<String, String>> = decodedRaw.map { it.substringBefore('\u0001') to it.substringAfter('\u0001') }
    // What the VIN lookup said about itself (plain sentences) and a corrected VIN to offer, if there is a safe one.
    var vinNotes by remember { mutableStateOf<List<String>>(emptyList()) }
    var vinFix by remember { mutableStateOf<String?>(null) }
    // Read from the door sticker before the vehicle was saved: kept here and saved with it ("key\u0001value", photo paths).
    var stickerRaw by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    var stickerPhotos by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    fun setDecoded(list: List<Pair<String, String>>) { decodedRaw = ArrayList(list.map { "${it.first}\u0001${it.second}" }) }
    // How it was acquired (issue #17): all optional; empty means "not entered", never zero.
    val moneySymbol = remember { runCatching { java.util.Currency.getInstance(repo.store.currency).symbol }.getOrDefault("$") }
    var buyPrice by rememberSaveable { mutableStateOf("") }
    var buyDate by rememberSaveable { mutableStateOf("") }
    var buyMiles by rememberSaveable { mutableStateOf("") }
    var buyType by rememberSaveable { mutableStateOf("") }
    var photoPath by rememberSaveable { mutableStateOf<String?>(null) }
    var savedPhoto by rememberSaveable { mutableStateOf<String?>(null) }  // a new vehicle's photo, saved before the door sticker
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val pickPhoto = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val path = withContext(Dispatchers.IO) { copyIntoApp(ctx, uri) }
            repo.store.tracePhoto("gallery photo copied: ${path != null}")
            path?.let { photoPath = it }
        }
    }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var modelsNote by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(id) {
        if (id != null && !loaded) {
            repo.db.vehicles().get(id)?.let { v ->
                base = v; kind = v.kind; vin = v.vin; year = v.year?.toString() ?: ""; make = v.make; model = v.model; trim = v.trim
                nick = v.nickname; mileage = v.current_mileage?.toString() ?: ""; unit = v.mileage_unit
                buyPrice = moneyInputText(v.purchase_price_cents); buyDate = v.purchase_date ?: ""
                buyMiles = v.purchase_mileage?.toString() ?: ""; buyType = v.purchase_type
            }
            loaded = true
        }
    }
    // A VIN coming back from the barcode scanner, or a photo from the camera.
    nav.takeResult<String>("vin")?.let { vin = it }
    nav.takeResult<ArrayList<String>>(STICKER_SPECS)?.let { stickerRaw = it }
    nav.takeResult<ArrayList<String>>(STICKER_PHOTOS)?.let { stickerPhotos = it }
    nav.takeResult<ArrayList<String>>("photos")?.let { list ->
        repo.store.tracePhoto("camera returned ${list.size} photo(s); first exists=${list.firstOrNull()?.let { java.io.File(it).exists() }}")
        list.firstOrNull()?.let { photoPath = it }
    }
    // Model suggestions for the chosen make (and year): the built-in list at once, then with what NHTSA has now (D193).
    LaunchedEffect(make, year, kind) {
        modelsNote = null
        if (make.isBlank()) { models = emptyList(); return@LaunchedEffect }
        val y = year.toIntOrNull()?.takeIf { it in 1900..2100 }
        val builtIn = withContext(Dispatchers.IO) { VehicleModels.of(VehicleModels.get(ctx), make, y, kind) }
        models = builtIn
        kotlinx.coroutines.delay(500)
        val live = withContext(Dispatchers.IO) { runCatching { Nhtsa.models(VehicleModels.nhtsaMake(VehicleModels.get(ctx), make), y, kind) }.getOrNull() }
        if (live != null) models = VehicleModels.join(builtIn, live)
        modelsNote = when {
            live == null && builtIn.isNotEmpty() -> "Couldn't check NHTSA for newer models. This is the built-in list."
            live == null -> "Couldn't reach NHTSA for this make. Type the model."
            else -> null
        }
    }

    if (vinNotes.isNotEmpty()) {
        val fix = vinFix
        AlertDialog(onDismissRequest = { vinNotes = emptyList(); vinFix = null }, title = { Text("About this VIN") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                vinNotes.forEach { Text(it) }
                Text("Fields it did find were filled in; boxes you had already filled were left alone.", style = MaterialTheme.typography.bodySmall)
                if (fix != null) Text("Did you mean $fix?", fontWeight = FontWeight.Bold)
            } },
            confirmButton = { TextButton({ if (fix != null) vin = fix; vinNotes = emptyList(); vinFix = null }) { Text(if (fix != null) "Use $fix" else "OK") } },
            dismissButton = if (fix != null) ({ TextButton({ vinNotes = emptyList(); vinFix = null }) { Text("Keep mine") } }) else null)
    }
    val canSave = (make.isNotBlank() || nick.isNotBlank()) && (buyDate.isBlank() || dateBlock(buyDate.trim(), year.toIntOrNull()).isEmpty())
    /** Save what is on the form.  Also used before the door sticker on a new vehicle (the sticker is kept with it). */
    suspend fun persist(): Vehicle {
        // Start from the saved vehicle (never a blank one); a new vehicle saved once for the door sticker is found by its id.
        val start = repo.db.vehicles().get(id ?: base.id) ?: base
        // A new photo becomes the vehicle's photo (replacing the old one, which stays in the photo list).
        val newPhoto = photoPath?.let { repo.addPhoto(start.id, null, "vehicle_photo", it, mimeFor(it), "Vehicle photo") }
        val v = start.copy(kind = kind, vin = Vin.normalize(vin).take(17), year = year.toIntOrNull(), make = make.trim(), model = model.trim(),
            trim = trim.trim(), nickname = nick.trim(), current_mileage = mileage.toIntOrNull(), mileage_unit = unit,
            photo_attachment_id = newPhoto ?: start.photo_attachment_id,
            purchase_price_cents = parseMoney(buyPrice), purchase_date = buyDate.trim().takeIf { validDate(it) }, purchase_mileage = buyMiles.toIntOrNull(),
            purchase_type = buyType)
        repo.saveVehicle(v)
        for ((k, value) in decodedSpecs) repo.saveSpec(v.id, k, value, "vin")
        for (raw in stickerRaw) repo.saveSpec(v.id, raw.substringBefore('\u0001'), raw.substringAfter('\u0001'), "sticker")
        for (p in stickerPhotos) repo.addPhoto(v.id, null, "sticker", p, "image/jpeg", "Door sticker")
        newPhoto?.let { repo.store.tracePhoto("saved new vehicle photo ${it.take(8)} as the vehicle's photo") }
        // Saved: not again on the next save (a second save must not add the photo twice or put the VIN's specs over the sticker's).
        com.ratchetwrench.app.ui.onMain {
            if (photoPath != null) savedPhoto = photoPath; photoPath = null; setDecoded(emptyList()); base = v
            stickerRaw = ArrayList(); stickerPhotos = ArrayList()
        }
        return v
    }
    Scaffold(topBar = { TopBar(if (id == null) "Add vehicle" else "Edit vehicle", onBack = { nav.safeBack() }) }, snackbarHost = { SnackbarHost(snack) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Segmented(listOf("car" to "Car", "motorcycle" to "Motorcycle"), kind) { kind = it }
            Field("VIN", vin, { vin = it.uppercase().take(17) }, hint = if (vin.length == 17 && !Vin.isValid(Vin.normalize(vin))) "Check digit doesn't match — double-check (normal for some non-US vehicles)" else "17 characters")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Scan barcode", "barcode") { nav.navigate("scan-vin") }
                SecondaryButton("Decode VIN", "search") {
                    scope.launch {
                        try {
                            // Connected: ask the computer/server first (it also checks a paid spec
                            // service if one is set up).  If the computer can't be reached (away from
                            // home, computer off), decode directly with NHTSA instead (issue #3).
                            val res = if (repo.store.mode != "server") null else withContext(Dispatchers.IO) {
                                runCatching {
                                    JsonFormat.parseToJsonElement(Api(repo.store).send("POST", "/api/vin/decode", JsonObject(mapOf("vin" to JsonPrimitive(vin))))).jsonObject
                                }.getOrElse { e -> if (e is com.ratchetwrench.app.data.ApiException && e.status in 400..499 && e.status != 401) throw e else null }
                            }
                            if (res != null) {
                                val veh = res["vehicle"]!!.jsonObject
                                val notes = res["warnings"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
                                // A partial answer only fills empty boxes: what you typed is never replaced by it.
                                val keep = notes.isNotEmpty()
                                veh["year"]?.jsonPrimitive?.content?.let { if (!keep || year.isBlank()) year = it }
                                veh["make"]?.jsonPrimitive?.content?.let { if (!keep || make.isBlank()) make = it }
                                veh["model"]?.jsonPrimitive?.content?.let { if (!keep || model.isBlank()) model = it }
                                veh["trim"]?.jsonPrimitive?.content?.let { if (!keep || trim.isBlank()) trim = it }
                                veh["kind"]?.jsonPrimitive?.content?.let { kind = it }
                                setDecoded(res["specs"]!!.jsonArray.map { it.jsonObject["key"]!!.jsonPrimitive.content to it.jsonObject["value"]!!.jsonPrimitive.content })
                                vinNotes = notes
                                vinFix = res["suggested_vin"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
                            } else {
                                // Phone only, or the computer didn't answer: ask NHTSA directly (only the VIN is sent).
                                val r = withContext(Dispatchers.IO) { Nhtsa.decode(vin) }
                                val keep = r.warning != null
                                r.year?.let { if (!keep || year.isBlank()) year = it.toString() }
                                r.make?.let { if (!keep || make.isBlank()) make = it }
                                r.model?.let { if (!keep || model.isBlank()) model = it }
                                r.trim?.let { if (!keep || trim.isBlank()) trim = it }
                                r.kind?.let { kind = it }
                                setDecoded(r.specs.toList())
                                vinNotes = listOfNotNull(r.warning)
                                vinFix = r.suggestedVin
                            }
                            snack.showSnackbar("Filled from VIN. ${decodedSpecs.size} spec(s) will be saved as “From VIN”. Check them before saving.")
                        } catch (e: Exception) {
                            snack.showSnackbar(if (e is com.ratchetwrench.app.data.ApiException) "Couldn't decode this VIN: ${e.message}"
                                else "Couldn't reach the NHTSA VIN service — check the phone's internet connection. (${e.message})")
                        }
                    }
                }
            }
            // Door sticker, right under the VIN (D153): the tire size and pressures are read from it while you're at the door.
            // Always works: before the vehicle can be saved (no make or nickname yet) the sticker is read now and kept with
            // the form, so it's saved with the vehicle (and its VIN fills the VIN box).
            SecondaryButton("Door sticker", "sticker", Modifier.fillMaxWidth()) {
                when {
                    id != null -> nav.navigate("sticker/$id")
                    canSave -> scope.launch { val v = persist(); com.ratchetwrench.app.ui.onMain { nav.navigate("sticker/${v.id}") } }
                    else -> nav.navigate("sticker/$NEW_VEHICLE")
                }
            }
            Text(if (stickerRaw.isNotEmpty()) "${stickerRaw.size} value${if (stickerRaw.size == 1) "" else "s"} read from the door sticker. They're saved with the vehicle."
                else "Read the VIN, tire size and pressures from the sticker in the driver's door jamb.",
                style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
            Field("Year", year, { year = it.filter { c -> c.isDigit() }.take(4) }, numeric = true)
            com.ratchetwrench.app.ui.SuggestField("Make", make, { make = it }, Catalog.makeNames(ctx, kind))
            com.ratchetwrench.app.ui.SuggestField("Model", model, { model = it }, models,
                hint = modelsNote)
            Field("Trim", trim, { trim = it })
            Field("Nickname", nick, { nick = it })
            Field("Current mileage", mileage, { mileage = it.filter { c -> c.isDigit() } }, numeric = true, thousands = true)
            Segmented(listOf("mi" to "Miles", "km" to "Kilometers"), unit) { unit = it }
            Field("Purchase price", buyPrice, { buyPrice = it }, money = moneySymbol)
            DateField("Purchase date", buyDate, { buyDate = it }, modelYear = year.toIntOrNull())
            Field("Mileage when bought", buyMiles, { buyMiles = it.filter { c -> c.isDigit() } }, numeric = true, thousands = true)
            // New / Used / Leased, none picked until tapped; tap the picked one again to clear it.
            // An older "gifted" / "other" stays as saved unless one of these is tapped (D138).
            Segmented(listOf("new" to "New", "used" to "Used", "leased" to "Leased"), buyType) { buyType = if (it == buyType) "" else it }
            // Vehicle photo: taking or choosing one never clears anything you typed.
            Text("Vehicle photo", fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (photoPath ?: savedPhoto)?.let { com.ratchetwrench.app.ui.PhotoThumb(com.ratchetwrench.app.data.Attachment(id = it, localPath = it), 64.dp) }
                SecondaryButton("Camera", "camera") { nav.navigate("capture") }
                SecondaryButton("Gallery", "image") {
                    pickPhoto.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
            }
            PrimaryButton("Save vehicle", "check", Modifier.fillMaxWidth(), enabled = canSave) {
                scope.launch {
                    val v = persist()
                    com.ratchetwrench.app.ui.onMain {
                        nav.safeBack()
                        if (id == null) nav.navigate("vehicle/${v.id}")
                    }
                }
            }
            if (id != null) RedDeleteButton("Delete vehicle", Modifier.fillMaxWidth()) { confirmDelete = true }
        }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Delete vehicle?") },
        text = { Text("This deletes the vehicle and all of its records and photos.") },
        // The crusher deletes it (CrushScreen.kt, D164).
        confirmButton = { TextButton({ confirmDelete = false; nav.navigate("crush/${id!!}") }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } })
}

