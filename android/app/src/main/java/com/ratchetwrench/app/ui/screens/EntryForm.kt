// EntryForm.kt — Add / Edit Service (issues #18, #81).
//
// Add Service opens as Quick Log: pick one or more services, a date, the mileage, what it cost, who did it.  "More Detail" shows the
// whole form in sections (Basic Details, Parts Used, Cost, DIY or Shop, Notes, Photos and Receipts) and keeps everything typed.
// Every selected service is saved as its own ordinary record (same date, mileage, DIY or Shop and notes; its own parts, cost and
// photos), so History, reports and sync are unchanged.  Editing a record keeps it one service; "Add Service" there creates new
// records beside it.  The web app does the same (web/js/views/entry-form.js).
package com.ratchetwrench.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.customActions
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.Api
import com.ratchetwrench.app.data.Attachment
import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.domain.Catalog
import com.ratchetwrench.app.domain.EntryDetails
import com.ratchetwrench.app.domain.Kinds
import com.ratchetwrench.app.domain.QuickLog
import com.ratchetwrench.app.domain.TypeDef
import com.ratchetwrench.app.ui.moneyInputText
import com.ratchetwrench.app.ui.DateField
import com.ratchetwrench.app.ui.Field
import com.ratchetwrench.app.ui.PageTransition
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.PhotoThumb
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.Segmented
import com.ratchetwrench.app.ui.TopBar
import com.ratchetwrench.app.ui.TypeBadge
import com.ratchetwrench.app.ui.UiIcon
import com.ratchetwrench.app.ui.dateBlock
import com.ratchetwrench.app.ui.money
import com.ratchetwrench.app.ui.parseMoney
import com.ratchetwrench.app.ui.safeBack
import com.ratchetwrench.app.ui.takeResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate

/** One service of the visit as typed in the form (all text, so it survives leaving the screen for the camera). */
@Serializable
data class ServiceDraft(
    val key: String,
    val custom: String = "",
    val cost: String = "", val parts: String = "", val labor: String = "", val other: String = "",
    val autoTotal: String = "",          // the last total filled in by itself; a hand-typed total is never overwritten
    val autoParts: String = "",          // the last Parts amount filled in from the listed parts' prices
    val autoFor: String = "",            // the type the automatic parts were last filled in for
    val rows: List<PartDraft> = emptyList(),
    val photos: List<String> = emptyList(),
    val existingId: String? = null,
) {
    private fun cents(s: String) = parseMoney(s)
    private fun fmt(c: Int?) = moneyInputText(c)
    fun lines() = EntryDetails.sum(cents(parts), cents(labor), cents(other))
    fun total() = cents(cost)

    /** The total after a cost line changed (see [QuickLog.nextTotal]). */
    fun withLines(): ServiceDraft {
        val (t, a) = QuickLog.nextTotal(cents(cost), cents(autoTotal), lines())
        // Only a total worked out from the lines is written into the box; what is being typed stays exactly as typed ("1." stays "1.").
        return copy(cost = if (t == cents(cost)) cost else fmt(t), autoTotal = fmt(a))
    }

    /** Parts cost follows the listed parts' prices until it is typed by hand. */
    fun withParts(): ServiceDraft {
        val sum = EntryDetails.partsTotal(rows.map { it.toPart("", "") })
        val cur = cents(parts)
        val next = when {
            sum != null && (cur == null || cur == cents(autoParts)) -> copy(parts = fmt(sum), autoParts = fmt(sum))
            sum == null && cur != null && cur == cents(autoParts) -> copy(parts = "", autoParts = "")
            else -> this
        }
        return next.withLines()
    }

    fun hasData() = rows.any { it.hasContent() } || listOf(cost, parts, labor, other).any { it.isNotBlank() } || photos.isNotEmpty()
}

private val draftJson = Json { ignoreUnknownKeys = true }
private val draftSaver = listSaver<SnapshotStateList<ServiceDraft>, String>(
    save = { list -> list.map { draftJson.encodeToString(it) } },
    restore = { saved -> saved.map { draftJson.decodeFromString<ServiceDraft>(it) }.toMutableStateList() })

/** A collapsible section; which ones are open is remembered (a comma-separated list of ids). */
@Composable
private fun FormSection(id: String, title: String, summary: String, open: String, setOpen: (String) -> Unit, content: @Composable () -> Unit) {
    val isOpen = id in open.split(',')
    Column(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))) {
        Row(Modifier.fillMaxWidth().clickable { setOpen(if (isOpen) open.split(',').filter { it != id && it.isNotBlank() }.joinToString(",") else "$open,$id") }
            .heightIn(min = 52.dp).padding(horizontal = 14.dp).semantics { contentDescription = "$title${if (summary.isNotBlank()) ", $summary" else ""}, ${if (isOpen) "expanded" else "collapsed"}" },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (summary.isNotBlank()) Text(summary, color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                Text(if (isOpen) "▾" else "▸", color = LocalExtra.current.muted)
            }
        }
        if (isOpen) Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

/** One service on the form: its icon and name; the border and a tick show it is selected. */
@Composable
private fun ServiceTile(t: TypeDef, on: Boolean, onClick: () -> Unit) {
    Column(Modifier.width(96.dp).clip(RoundedCornerShape(14.dp))
        .border(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
        .clickable { onClick() }
        .heightIn(min = 92.dp).padding(8.dp)
        .semantics { contentDescription = "${t.label}${if (on) ", selected" else ""}" },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TypeBadge(t.key, if (on) "maintenance" else "neutral", 36.dp)
        Text(t.label + if (on) " ✓" else "", style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2)
    }
}

/** Edit the Quick Log row, as a screen: take services off, add others from the app's own types, or go back to the usual five. */
@Composable
private fun QuickRowEditor(types: List<TypeDef>, current: List<String>, onDone: (List<String>?) -> Unit) {
    var list by remember { mutableStateOf(current) }
    var search by remember { mutableStateOf("") }
    fun label(k: String) = types.firstOrNull { it.key == k }?.label ?: k
    val found = if (search.isBlank()) emptyList() else types.filter { it.key !in list && (it.label.contains(search, true) || it.category.contains(search, true)) }.take(8)
    androidx.activity.compose.BackHandler { onDone(null) }
    Scaffold(topBar = { TopBar("Quick Log Services", onBack = { onDone(null) }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Shown in this order. Hold the handle and drag to move a service.", color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
            val rowPx = with(androidx.compose.ui.platform.LocalDensity.current) { 48.dp.toPx() }
            fun move(k: String, by: Int) {
                val i = list.indexOf(k); val j = i + by
                if (i < 0 || j !in list.indices) return
                list = list.toMutableList().also { java.util.Collections.swap(it, i, j) }
            }
            var dragging by remember { mutableStateOf<String?>(null) }
            list.forEach { k ->
                androidx.compose.runtime.key(k) {
                    var acc by remember { mutableStateOf(0f) }
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (dragging == k) Modifier.background(MaterialTheme.colorScheme.surfaceVariant) else Modifier),
                        verticalAlignment = Alignment.CenterVertically) {
                        // Hold the handle and drag the row up or down; the accessibility actions do the same without dragging.
                        Box(Modifier.size(48.dp)
                            .semantics {
                                contentDescription = "Move ${label(k)}"
                                customActions = listOf(
                                    androidx.compose.ui.semantics.CustomAccessibilityAction("Move up") { move(k, -1); true },
                                    androidx.compose.ui.semantics.CustomAccessibilityAction("Move down") { move(k, 1); true })
                            }
                            .pointerInput(k) {
                                detectDragGestures(
                                    onDragStart = { dragging = k; acc = 0f },
                                    onDragEnd = { dragging = null }, onDragCancel = { dragging = null },
                                    onDrag = { change, d ->
                                        change.consume(); acc += d.y
                                        while (acc > rowPx / 2 && list.indexOf(k) < list.lastIndex) { move(k, 1); acc -= rowPx }
                                        while (acc < -rowPx / 2 && list.indexOf(k) > 0) { move(k, -1); acc += rowPx }
                                    })
                            }, contentAlignment = Alignment.Center) { UiIcon("grip", Modifier.size(22.dp)) }
                        Text(label(k), Modifier.weight(1f))
                        IconButton({ list = list - k }, enabled = list.size > 1) { UiIcon("x", description = "Remove ${label(k)}") }
                    }
                }
            }
            Field("Add a service", search, { search = it })
            found.forEach { t ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(t.label)
                    TextButton({ list = list + t.key; search = "" }, modifier = Modifier.semantics { contentDescription = "Add ${t.label}" }) { Text("Add") }
                }
            }
            PrimaryButton("Done", null, Modifier.fillMaxWidth().padding(top = 12.dp)) { onDone(list) }
            SecondaryButton("Reset", null, Modifier.fillMaxWidth()) { onDone(emptyList()) }
        }
    }
}

@Composable
fun EntryEditScreen(nav: NavHostController, vehicleId: String, entryId: String?, presetType: String? = null) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val vehicle by repo.db.vehicles().observe(vehicleId).collectAsState(initial = null)
    var existing by remember { mutableStateOf<Entry?>(null) }
    var kind by rememberSaveable { mutableStateOf("maintenance") }
    var quick by rememberSaveable { mutableStateOf(entryId == null) }
    var open by rememberSaveable { mutableStateOf(if (entryId == null) "basic" else "basic,parts,cost,by,notes") }
    var date by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var mileage by rememberSaveable { mutableStateOf("") }
    var desc by rememberSaveable { mutableStateOf("") }
    var legacyParts by rememberSaveable { mutableStateOf("") }
    var by by rememberSaveable { mutableStateOf("diy") }
    var shop by rememberSaveable { mutableStateOf("") }
    var notes by rememberSaveable { mutableStateOf("") }
    // Time to complete (D143): DIY only, hours and minutes; blank = not timed.  The Service Board fills it from its timer.
    var tHours by rememberSaveable { mutableStateOf("") }
    var tMins by rememberSaveable { mutableStateOf("") }
    val services = rememberSaveable(saver = draftSaver) { mutableStateListOf<ServiceDraft>() }
    var photoTarget by rememberSaveable { mutableStateOf(0) }
    var picker by remember { mutableStateOf<String?>(null) }      // "quick": the Quick Log row editor
    // A new entry starts with no service selected: services[0] then only holds what was typed (cost, mileage) until one is chosen.
    var chosen by rememberSaveable { mutableStateOf(entryId != null) }
    var svcSearch by rememberSaveable { mutableStateOf("") }
    var quickKeys by remember { mutableStateOf(repo.store.quickServices) }
    var error by remember { mutableStateOf<String?>(null) }
    var removeAsk by remember { mutableStateOf<Int?>(null) }
    // The parts already identified for the chosen type (Parts tab) appear under Parts Used by themselves, ready to keep or remove.
    val savedParts by repo.db.parts().observeFor(vehicleId).collectAsState(initial = null)

    LaunchedEffect(entryId) {
        if (entryId != null && existing == null) repo.db.entries().get(entryId)?.let { e ->
            existing = e; kind = e.kind; date = e.date; mileage = e.mileage?.toString() ?: ""
            desc = e.description; legacyParts = e.parts_used; by = e.performed_by; shop = e.shop_name; notes = e.notes
            com.ratchetwrench.app.domain.JobTime.split(e.minutes).let { (h, m) -> tHours = h; tMins = m }
            fun c(v: Int?) = moneyInputText(v)
            if (services.isEmpty()) services.add(ServiceDraft(key = e.type_key, custom = e.custom_type, cost = c(e.cost_cents), parts = c(e.parts_cost_cents),
                labor = c(e.labor_cost_cents), other = c(e.other_cost_cents), rows = repo.db.entryParts().forEntry(e.id).map { PartDraft.of(it) }, existingId = e.id, autoFor = e.type_key))
        } else if (entryId == null && mileage.isEmpty()) mileage = repo.db.vehicles().get(vehicleId)?.current_mileage?.toString() ?: ""
    }
    nav.takeResult<ArrayList<String>>("photos")?.let { got -> if (photoTarget in services.indices) services[photoTarget] = services[photoTarget].let { it.copy(photos = it.photos + got) } }
    val pickGallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris: List<Uri> ->
        val target = photoTarget
        scope.launch { uris.forEach { u -> withContext(Dispatchers.IO) { copyIntoApp(ctx, u) }?.let { p -> if (target in services.indices) services[target] = services[target].let { it.copy(photos = it.photos + p) } } } }
    }
    val v = vehicle ?: return
    val catalogData = Catalog.get(ctx)
    val keepType = existing?.type_key
    fun validTypes(k: String = kind) = Kinds.typesFor(catalogData, k, v.kind, keepType)
    fun label(key: String) = catalogData.types.firstOrNull { it.key == key }?.label ?: key
    LaunchedEffect(v.id) {
        if (entryId == null && services.isEmpty()) services.add(ServiceDraft(key = validTypes().firstOrNull()?.key ?: "custom"))
        // Log Service from the Service Schedule (issue #82) starts with that service chosen.
        if (entryId == null && !chosen && presetType != null && validTypes().any { it.key == presetType }) { services[0] = services[0].copy(key = presetType); chosen = true }
    }
    // New services offer the part saved for their type; a part you have started editing is never replaced.
    LaunchedEffect(savedParts, services.map { it.key }.joinToString(","), kind, chosen) {
        val saved = savedParts ?: return@LaunchedEffect
        if (!chosen) return@LaunchedEffect
        if (kind == "expense") return@LaunchedEffect
        for (i in services.indices) {
            val d = services[i]
            if (d.existingId != null || d.autoFor == d.key) continue
            // A saved part with nothing in it, or the same part saved twice, is not offered.
            val auto = saved.filter { it.type_key == d.key && (it.name.isNotBlank() || it.brand.isNotBlank() || it.part_number.isNotBlank()) }
                .distinctBy { listOf(it.name, it.brand, it.part_number).joinToString("|") { t -> t.trim().lowercase() } }.take(3).map { PartDraft(name = it.name, brand = it.brand, partNumber = it.part_number, auto = true) }
            services[i] = d.copy(rows = d.rows.filter { !it.auto } + auto, autoFor = d.key).withParts()
        }
    }
    val expense = kind == "expense"
    val multi = chosen && services.size > 1
    fun canRemove() = services.size > 1 || services.firstOrNull()?.existingId == null
    fun selectKey(k: String) {
        if (!chosen && services.isNotEmpty()) { services[0] = services[0].copy(key = k, autoFor = ""); chosen = true }
        else services.add(ServiceDraft(key = k))
    }
    fun unselect(i: Int) {
        if (i !in services.indices) return
        if (services.size > 1) services.removeAt(i)
        else if (services[0].existingId == null) { services[0] = services[0].copy(rows = emptyList(), autoFor = "", parts = "", autoParts = "", photos = emptyList()); chosen = false }
    }
    fun chooseKind(k: String) {
        kind = k
        val ok = validTypes(k).map { it.key }.toSet()
        if (entryId == null) {
            // Nothing is chosen for the owner: services this kind doesn't offer are dropped, and none are put in their place.
            var i = services.size - 1
            while (i >= 0) { if (services[i].key !in ok) unselect(i); i-- }
        }
        var i = 0
        while (i < services.size) { if (services[i].key !in ok && services.size > 1) services.removeAt(i) else i++ }
        if (services.isNotEmpty() && services[0].key !in ok) validTypes(k).firstOrNull()?.let { services[0] = services[0].copy(key = it.key) }
    }
    fun total(): Int? = EntryDetails.sum(*services.map { it.total() }.toTypedArray())
    val moneySymbol = remember { runCatching { java.util.Currency.getInstance(repo.store.currency).symbol }.getOrDefault("$") }
    fun nameOf(d: ServiceDraft) = if (d.key == "custom" && d.custom.isNotBlank()) d.custom.trim() else label(d.key)

    @Composable fun CostFields(i: Int, withLines: Boolean, title: String) {
        val d = services[i]
        val sum = d.lines()
        Field(title, d.cost, { s -> services[i] = d.copy(cost = s, autoTotal = if (parseMoney(s) != parseMoney(d.autoTotal)) "" else d.autoTotal).withLines() }, money = moneySymbol)
        if (withLines) {
            Field("Parts", d.parts, { services[i] = d.copy(parts = it, autoParts = "").withLines() }, money = moneySymbol)
            Field("Labor", d.labor, { services[i] = d.copy(labor = it).withLines() }, money = moneySymbol)
            Field("Other", d.other, { services[i] = d.copy(other = it).withLines() }, money = moneySymbol)
            if (QuickLog.disagrees(d.total(), sum)) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("The lines add up to ${money(sum!!, repo.store.currency)}. ", color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                TextButton({ services[i] = d.copy(cost = moneyInputText(sum), autoTotal = moneyInputText(sum)) }) { Text("Use ${money(sum, repo.store.currency)}") }
            }
        }
    }
    @Composable fun ServiceHead(d: ServiceDraft) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TypeBadge(d.key, kind, 32.dp); Text(nameOf(d), fontWeight = FontWeight.Bold)
    }

    fun save() {
        if (runCatching { LocalDate.parse(date.trim()) }.isFailure) { error = "Enter the date as YYYY-MM-DD."; return }
        dateBlock(date.trim(), v.year).let { if (it.isNotEmpty()) { error = it; return } }
        if (!chosen) { error = "Select a service."; return }
        for (d in services) if (!expense && d.rows.any { it.hasContent() && it.name.isBlank() }) { error = "Give each part a name (or remove it)."; return }
        val minutes = if (by == "diy" && !expense) com.ratchetwrench.app.domain.JobTime.join(tHours, tMins) else null
        scope.launch {
            for ((si, d) in services.withIndex()) {
                val base = if (d.existingId != null) existing!! else Entry(vehicle_id = v.id, date = date.trim())
                val listed = if (expense) null else d.rows.filter { it.hasContent() }
                val e = base.copy(
                    kind = kind, type_key = d.key, custom_type = if (d.key == "custom") d.custom.trim() else "", date = date.trim(),
                    // An ownership expense isn't work done at a mileage: a new one carries none (an old record keeps the one it had).
                    mileage = if (kind == "expense") base.mileage else mileage.toIntOrNull(), description = desc.trim(),
                    parts_used = if (d.existingId != null) legacyParts else "", cost_cents = parseMoney(d.cost),
                    parts_cost_cents = parseMoney(d.parts), labor_cost_cents = parseMoney(d.labor), other_cost_cents = parseMoney(d.other),
                    performed_by = by, shop_name = if (by == "shop") shop.trim() else "", notes = notes,
                    // the time goes on the first service only, so a visit's time isn't counted twice
                    minutes = if (si == 0) minutes else if (d.existingId != null) base.minutes else null)
                repo.saveEntry(e, isNew = d.existingId == null, parts = listed?.map { it.toPart(v.id, e.id) })
                // Each photo is named for the job, the date and the mileage ("Oil change 2026-12-13 85000 mi.jpg").
                val job = com.ratchetwrench.app.domain.Documents.jobPhotoName(nameOf(d), e.date, e.mileage, v.mileage_unit)
                for (p in d.photos) {
                    val kept = withContext(Dispatchers.IO) { renameJobPhoto(File(p), job) }
                    repo.addPhoto(v.id, e.id, if (mimeFor(p) == "application/pdf") "receipt" else "photo", kept.path, mimeFor(p), kept.nameWithoutExtension, kept.name)
                }
            }
            // A new record: tell the vehicle screen to open History on this kind, so the record is in view (issue #87).
            com.ratchetwrench.app.ui.onMain {
                if (entryId == null) nav.previousBackStackEntry?.savedStateHandle?.set("savedKind", kind)
                nav.safeBack()
            }
        }
    }

    // The pickers replace the form while they are open (the form's state is kept).
    // The Quick Log picker is a page inside this screen: it slides in and out like a screen (Motion.kt).
    PageTransition(if (picker == "quick") "quick" else "form", depth = { if (it == "form") 0 else 1 }) { page ->
    if (page == "quick") {
        run { QuickRowEditor(validTypes(), QuickLog.resolve(quickKeys, validTypes().map { it.key })) { r ->
            picker = null
            if (r != null) { repo.store.quickServices = r; repo.store.quickDirty = true; quickKeys = r; scope.launch(Dispatchers.IO) {   // best effort now; if it fails the next sync sends it
                runCatching {
                    if (repo.store.serverHas("quick_services")) {
                        Api(repo.store).send("PUT", "/api/auth/settings", kotlinx.serialization.json.JsonObject(mapOf("quick_services" to kotlinx.serialization.json.JsonPrimitive(r.joinToString(",")))))
                        repo.store.quickDirty = false
                    }
                }
            } }   // an empty list is Reset: the usual five
        } }
    } else {

    Scaffold(topBar = { TopBar(if (entryId == null) "Add Service" else "Edit Service", onBack = { nav.safeBack() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (quick) "Quick Log" else v.displayName(), color = LocalExtra.current.muted)
            if (services.isEmpty()) return@Column
            val customs: @Composable () -> Unit = {
                if (chosen) services.forEachIndexed { i, d ->
                    if (d.key == "custom") Field(if (multi) "Custom type name (${i + 1})" else "Custom type name", d.custom, { services[i] = d.copy(custom = it) })
                }
            }
            if (quick) {
                // Quick Log: the services (one row that slides sideways), date, mileage, cost, who did it and a note.
                val keys = QuickLog.resolve(quickKeys, validTypes().map { it.key })
                val shownKeys = keys + (if (chosen) services.map { it.key }.filter { it !in keys } else emptyList())
                Text("Service", fontWeight = FontWeight.Bold)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    shownKeys.forEach { k ->
                        val on = chosen && services.any { it.key == k }
                        FilterChip(on, {
                            if (on) unselect(services.indexOfFirst { it.key == k }) else selectKey(k)
                        }, label = { Text(label(k)) })
                    }
                    AssistChip({ picker = "quick" }, label = { Text("Edit") })
                }
                customs()
                DateField("Date", date, { date = it }, modelYear = v.year)
                Field("Mileage (${v.mileage_unit})", mileage, { mileage = it.filter { c -> c.isDigit() } }, numeric = true, thousands = true)
                if (!multi) CostFields(0, false, "Total cost")
                else {
                    Text("Cost", fontWeight = FontWeight.Bold)
                    services.indices.forEach { i -> CostFields(i, false, label(services[i].key)) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Total"); Text(total()?.let { money(it, repo.store.currency) } ?: "—", fontWeight = FontWeight.Bold) }
                }
                Segmented(listOf("diy" to "DIY", "shop" to "Shop"), by) { by = it }
                if (by == "shop") Field("Shop name", shop, { shop = it })
                if (by == "diy" && !expense) TimeBoxes(tHours, tMins, { tHours = it }, { tMins = it })
                Field("Notes", notes, { notes = it }, singleLine = false)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                PrimaryButton("Save Entry", "check", Modifier.fillMaxWidth()) { save() }
                SecondaryButton("More Detail", null, Modifier.fillMaxWidth()) { quick = false }
            } else {
                val partsCount = services.sumOf { it.rows.size }
                FormSection("basic", "Basic Details", "", open, { open = it }) {
                    Text("Kind of record", fontWeight = FontWeight.Bold)
                    // One row; when the four class names are wider than the screen the row slides sideways.
                    // Against an older server only the classes it knows are offered (a record of another class would be refused there).
                    val usable = repo.store.usableEntryKinds().let { u -> if (kind in u) u else u + kind }
                    Row(Modifier.horizontalScroll(rememberScrollState())) { Segmented(usable.map { it to Kinds.label(it) }, kind) { chooseKind(it) } }
                    if (usable.size < Kinds.ORDER.size)
                        Text("Inspections and Ownership expenses need an updated computer or server — update it to use them.",
                            color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                    // The services of this kind are right here: one tap selects, one tap unselects.
                    Text(if (chosen) "Services (${services.size} selected)" else "Services", fontWeight = FontWeight.Bold)
                    if (chosen && entryId == null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        services.forEachIndexed { i, d ->
                            AssistChip({ if (d.hasData()) removeAsk = i else unselect(i) }, label = { Text(nameOf(d)) },
                                trailingIcon = { UiIcon("x", Modifier.size(16.dp), description = "Remove ${nameOf(d)}") })
                        }
                    }
                    Field("Search services", svcSearch, { svcSearch = it })
                    val types = validTypes()
                    val q = svcSearch.trim()
                    val usual = if (q.isEmpty() && entryId == null) QuickLog.resolve(quickKeys, types.map { it.key }).mapNotNull { k -> types.firstOrNull { it.key == k } } else emptyList()
                    val rest = types.filter { t -> t !in usual && (q.isEmpty() || t.label.contains(q, true) || t.category.contains(q, true)) }
                    val groups = (if (usual.isNotEmpty()) listOf("Quick Log" to usual) else emptyList()) + rest.map { it.category }.distinct().map { c -> c to rest.filter { it.category == c } }
                    if (groups.isEmpty()) Text("No matching services.", color = LocalExtra.current.muted)
                    groups.forEach { (cat, list) ->
                        Text(cat.uppercase(), color = LocalExtra.current.muted, style = MaterialTheme.typography.labelSmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = 3) {
                            list.forEach { t ->
                                val on = chosen && services.any { it.key == t.key }
                                ServiceTile(t, on) {
                                    if (entryId != null) { if (services.isNotEmpty()) services[0] = services[0].copy(key = t.key) }   // editing changes the record's one service
                                    else if (on) { val i = services.indexOfFirst { it.key == t.key }; if (services[i].hasData()) removeAsk = i else unselect(i) }
                                    else selectKey(t.key)
                                }
                            }
                        }
                    }
                    customs()
                    DateField("Date", date, { date = it }, modelYear = v.year)
                    // An ownership expense isn't work done at a mileage by DIY or a shop: those fields are hidden (saved values are kept).
                    if (!expense) Field("Mileage (${v.mileage_unit})", mileage, { mileage = it.filter { c -> c.isDigit() } }, numeric = true, thousands = true)
                    Field("Description", desc, { desc = it })
                }
                if (!expense) FormSection("parts", "Parts Used", if (partsCount > 0) "$partsCount part${if (partsCount == 1) "" else "s"}" else "", open, { open = it }) {
                    if (legacyParts.isNotBlank() || existing?.parts_used?.isNotBlank() == true) Field("Parts used (as typed before)", legacyParts, { legacyParts = it }, singleLine = false)
                    services.forEachIndexed { i, d ->
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (multi) ServiceHead(d)
                            d.rows.forEachIndexed { r, p ->
                                fun set(np: PartDraft, follow: Boolean = false) { services[i] = d.copy(rows = d.rows.toMutableList().also { it[r] = np.copy(auto = false) }).let { if (follow) it.withParts() else it } }
                                Column(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Field("Part name", p.name, { set(p.copy(name = it)) })
                                    Field("Brand", p.brand, { set(p.copy(brand = it)) })
                                    Field("Part number", p.partNumber, { set(p.copy(partNumber = it)) })
                                    // OEM or aftermarket; neither highlighted = not recorded
                                    Segmented(listOf("oem" to "OEM", "aftermarket" to "Aftermarket"), p.origin) { set(p.copy(origin = it)) }
                                    Field("Quantity", p.qty, { set(p.copy(qty = it.filter { c -> c.isDigit() }), true) }, numeric = true)
                                    Field("Unit cost", p.unit, { set(p.copy(unit = it), true) }, money = moneySymbol)
                                    SecondaryButton("Remove this part", "trash", Modifier.fillMaxWidth()) { services[i] = d.copy(rows = d.rows.toMutableList().also { it.removeAt(r) }).withParts() }
                                }
                            }
                            SecondaryButton("Add a part", "plus", Modifier.fillMaxWidth()) { services[i] = d.copy(rows = d.rows + PartDraft()) }
                        }
                    }
                }
                FormSection("cost", "Cost", total()?.let { "Total ${money(it, repo.store.currency)}" } ?: "", open, { open = it }) {
                    if (!multi) CostFields(0, true, "Total cost")
                    else {
                        services.indices.forEach { i ->
                            ServiceHead(services[i])
                            CostFields(i, true, "Subtotal")
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Total"); Text(total()?.let { money(it, repo.store.currency) } ?: "—", fontWeight = FontWeight.Bold) }
                    }
                }
                if (!expense) FormSection("by", "DIY or Shop", if (by == "shop") shop.trim().ifBlank { "Shop" } else "DIY", open, { open = it }) {
                    Segmented(listOf("diy" to "DIY", "shop" to "Shop"), by) { by = it }
                    if (by == "shop") Field("Shop name", shop, { shop = it })
                    if (by == "diy") TimeBoxes(tHours, tMins, { tHours = it }, { tMins = it })
                }
                val fileCount = services.sumOf { it.photos.size }
                val photosLocked = !com.ratchetwrench.app.ui.hasPro()
                FormSection("notes", "Notes, Photos and Receipts", if (fileCount > 0) "$fileCount file${if (fileCount == 1) "" else "s"}" else "", open, { open = it }) {
                    Field("Notes", notes, { notes = it }, singleLine = false)
                    // Photos and receipts are Pro in the Google Play build (D157, D185); notes stay free.
                    if (photosLocked) com.ratchetwrench.app.ui.ProLockedCard(com.ratchetwrench.app.domain.ProLocks.PHOTOS, { nav.navigate("pro") })
                    if (!photosLocked || services.any { it.photos.isNotEmpty() }) services.forEachIndexed { i, d ->
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (multi) ServiceHead(d)
                            Text("Photos & Receipts", fontWeight = FontWeight.Bold)
                            if (!photosLocked) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SecondaryButton("Camera", "camera", Modifier.semantics { contentDescription = if (multi) "Camera for ${nameOf(d)}" else "Camera" }) { photoTarget = i; nav.navigate("capture") }
                                SecondaryButton("Gallery", "image", Modifier.semantics { contentDescription = if (multi) "Gallery for ${nameOf(d)}" else "Gallery" }) { photoTarget = i; pickGallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                            }
                            if (d.photos.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                d.photos.forEach { p ->
                                    Box {
                                        PhotoThumb(Attachment(id = p, localPath = p, content_type = mimeFor(p)), 88.dp)
                                        IconButton({ services[i] = d.copy(photos = d.photos - p); File(p).delete() }, Modifier.align(Alignment.TopEnd)) { UiIcon("x", description = "Remove photo") }
                                    }
                                }
                            }
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                PrimaryButton("Save Entry", "check", Modifier.fillMaxWidth()) { save() }
            }
        }
    }

    removeAsk?.let { i ->
        AlertDialog(onDismissRequest = { removeAsk = null }, title = { Text("Remove service?") }, text = { Text("Its parts, costs and files on this form are discarded.") },
            confirmButton = { TextButton({ unselect(i); removeAsk = null }) { Text("Remove", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ removeAsk = null }) { Text("Cancel") } })
    }
    }
    }
}
