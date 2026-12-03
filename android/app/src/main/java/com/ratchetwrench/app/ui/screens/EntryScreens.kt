// EntryScreens.kt — add/edit a maintenance or repair entry (with photos),
// and view one entry.  Works fully offline: photos are kept in the app's
// private storage and uploaded by the background sync later.
package com.ratchetwrench.app.ui.screens

import com.ratchetwrench.app.ui.dateBlock
import com.ratchetwrench.app.ui.safeBack
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.Attachment
import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.domain.Catalog
import com.ratchetwrench.app.ui.DateField
import com.ratchetwrench.app.ui.Field
import com.ratchetwrench.app.ui.KindPill
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.PhotoThumb
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.Segmented
import com.ratchetwrench.app.ui.TopBar
import com.ratchetwrench.app.ui.TypeBadge
import com.ratchetwrench.app.ui.UiIcon
import com.ratchetwrench.app.ui.miles
import com.ratchetwrench.app.ui.money
import com.ratchetwrench.app.ui.parseMoney
import com.ratchetwrench.app.ui.prettyDate
import com.ratchetwrench.app.ui.takeResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.UUID

/** Copy a picked gallery image into the app's private photo folder. */
fun copyIntoApp(context: Context, uri: Uri): String? = try {
    val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
    val ext = when { mime.contains("png") -> "png"; mime.contains("hei") -> "heic"; mime.contains("pdf") -> "pdf"; else -> "jpg" }
    val dir = File(context.filesDir, "photos").apply { mkdirs() }
    val out = File(dir, "${UUID.randomUUID()}.$ext")
    context.contentResolver.openInputStream(uri)!!.use { input -> out.outputStream().use { input.copyTo(it) } }
    com.ratchetwrench.app.camera.Photos.uprightJpeg(out) // turn sideways photos upright
    out.absolutePath
} catch (e: Exception) { null }

fun mimeFor(path: String) = when (path.substringAfterLast('.').lowercase()) {
    "png" -> "image/png"; "heic", "heif" -> "image/heic"; "pdf" -> "application/pdf"; else -> "image/jpeg"
}

@Composable
fun EntryEditScreen(nav: NavHostController, vehicleId: String, entryId: String?) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val vehicle by repo.db.vehicles().observe(vehicleId).collectAsState(initial = null)
    var existing by remember { mutableStateOf<Entry?>(null) }
    var kind by rememberSaveable { mutableStateOf("maintenance") }
    var type by rememberSaveable { mutableStateOf("oil_change") }
    var custom by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var mileage by rememberSaveable { mutableStateOf("") }
    var desc by rememberSaveable { mutableStateOf("") }
    var parts by rememberSaveable { mutableStateOf("") }
    var cost by rememberSaveable { mutableStateOf("") }
    // Optional breakdown of the total (issue #18): a total typed by hand with no breakdown is always fine.
    var partsCost by rememberSaveable { mutableStateOf("") }
    var laborCost by rememberSaveable { mutableStateOf("") }
    var otherCost by rememberSaveable { mutableStateOf("") }
    var showBreakdown by rememberSaveable { mutableStateOf(false) }
    var autoTotal by rememberSaveable { mutableStateOf("") }      // the last total the breakdown filled in; a hand-typed total is never overwritten
    // The parts installed in this entry (what the owner says went in).  Saveable: typed parts survive turning the phone.
    val installed = rememberSaveable(saver = androidx.compose.runtime.saveable.listSaver(
        save = { list -> list.map { it.encode() } }, restore = { saved -> saved.map { PartDraft.decode(it) }.toMutableStateList() })) { mutableStateListOf<PartDraft>() }
    var by by rememberSaveable { mutableStateOf("diy") }
    var shop by rememberSaveable { mutableStateOf("") }
    var notes by rememberSaveable { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var system by rememberSaveable { mutableStateOf("") }
    // Saveable: attached photos survive turning the phone.
    val photos = rememberSaveable(saver = androidx.compose.runtime.saveable.listSaver(save = { it.toList() }, restore = { it.toMutableStateList() })) { mutableStateListOf<String>() }
    var error by remember { mutableStateOf<String?>(null) }
    // The part already identified for the chosen type (Parts tab) appears under Parts installed by itself, ready to keep or remove.
    val savedParts by repo.db.parts().observeFor(vehicleId).collectAsState(initial = null)
    var autoFor by rememberSaveable { mutableStateOf("") }      // the type the automatic part was last filled in for

    LaunchedEffect(entryId) {
        if (entryId != null && existing == null) repo.db.entries().get(entryId)?.let { e ->
            existing = e; kind = e.kind; type = e.type_key; custom = e.custom_type; date = e.date; mileage = e.mileage?.toString() ?: ""
            desc = e.description; parts = e.parts_used; cost = e.cost_cents?.let { "%.2f".format(it / 100.0) } ?: ""; by = e.performed_by
            shop = e.shop_name; notes = e.notes
            fun c(v: Int?) = v?.let { "%.2f".format(it / 100.0) } ?: ""
            partsCost = c(e.parts_cost_cents); laborCost = c(e.labor_cost_cents); otherCost = c(e.other_cost_cents)
            showBreakdown = listOf(e.parts_cost_cents, e.labor_cost_cents, e.other_cost_cents).any { it != null }
            if (installed.isEmpty()) installed.addAll(repo.db.entryParts().forEntry(e.id).map { PartDraft.of(it) })
        } else if (entryId == null && mileage.isEmpty()) mileage = repo.db.vehicles().get(vehicleId)?.current_mileage?.toString() ?: ""
    }
    nav.takeResult<ArrayList<String>>("photos")?.let { photos.addAll(it) }
    val pickGallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        scope.launch { uris.forEach { u -> withContext(Dispatchers.IO) { copyIntoApp(ctx, u) }?.let { photos.add(it) } } }
    }
    val v = vehicle ?: return
    // A new entry offers the saved part for the chosen type; a part you have started editing is never replaced, and a new type
    // replaces only the parts that were filled in automatically.
    LaunchedEffect(type, savedParts, kind) {
        val saved = savedParts ?: return@LaunchedEffect
        if (entryId != null || kind == "expense" || autoFor == type) return@LaunchedEffect
        autoFor = type
        installed.removeAll { it.auto }
        saved.filter { it.type_key == type }.take(3).forEach { p -> installed.add(PartDraft(name = p.name, brand = p.brand, partNumber = p.part_number, auto = true)) }
    }
    // The record class decides which types are offered; a record being edited keeps its saved type even if the class
    // wouldn't normally offer it (old records are never reclassified on their own).
    val catalogData = Catalog.get(ctx)
    val keepType = existing?.type_key
    val classTypes = com.ratchetwrench.app.domain.Kinds.typesFor(catalogData, kind, v.kind, keepType)
    val systems = classTypes.map { it.category }.distinct()
    val types = classTypes.filter { (system.isBlank() || it.category == system) && (search.isBlank() || it.label.contains(search, true) || it.category.contains(search, true)) }
    val expense = kind == "expense"
    // Moving to another class: if the chosen type isn't offered there, move to that class's first type.
    fun chooseKind(k: String) {
        kind = k; system = ""
        val offered = com.ratchetwrench.app.domain.Kinds.typesFor(catalogData, k, v.kind, keepType)
        if (offered.none { it.key == type }) offered.firstOrNull()?.let { type = it.key }
    }

    // the currency symbol shows in front of every cost field as you type (issue #35)
    val moneySymbol = remember { runCatching { java.util.Currency.getInstance(repo.store.currency).symbol }.getOrDefault("$") }
    Scaffold(topBar = { TopBar(if (entryId == null) "Add Service" else "Edit Service", onBack = { nav.safeBack() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(v.displayName(), color = LocalExtra.current.muted)
            Text("Kind of record", fontWeight = FontWeight.Bold)
            // One row; when the four class names are wider than the screen the row slides sideways.
            // Against an older server only the classes it knows are offered (a record of another class would be refused there).
            val usable = repo.store.usableEntryKinds().let { u -> if (kind in u) u else u + kind }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Segmented(usable.map { it to com.ratchetwrench.app.domain.Kinds.label(it) }, kind) { chooseKind(it) }
            }
            if (usable.size < com.ratchetwrench.app.domain.Kinds.ORDER.size)
                Text("Inspections and Ownership expenses need an updated computer or server — update it to use them.",
                    color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
            Text("Type", fontWeight = FontWeight.Bold)
            if (systems.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.FilterChip(system.isBlank(), { system = "" }, label = { Text("All systems") })
                systems.forEach { s -> androidx.compose.material3.FilterChip(system == s, { system = if (system == s) "" else s }, label = { Text(s) }) }
            }
            Field("Search types", search, { search = it })
            Box(Modifier.fillMaxWidth().height(300.dp)) {
                LazyVerticalGrid(GridCells.Adaptive(96.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(types, key = { it.key }) { t ->
                        val on = t.key == type
                        Column(Modifier.clip(RoundedCornerShape(14.dp))
                            .border(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                            .clickable { type = t.key }.heightIn(min = 96.dp).padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            TypeBadge(t.key, if (on) kind else "neutral", 40.dp)
                            Text(t.label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2)
                        }
                    }
                }
            }
            if (type == "custom") Field("Custom type name", custom, { custom = it })
            DateField("Date", date, { date = it }, modelYear = v.year)
            // An ownership expense isn't work done at a mileage by DIY or a shop: those fields are hidden (saved values are kept).
            if (!expense) Field("Mileage (${v.mileage_unit})", mileage, { mileage = it.filter { c -> c.isDigit() } }, numeric = true, thousands = true)
            Field("Description", desc, { desc = it })
            Field("Total cost", cost, { cost = it }, numeric = false, prefix = moneySymbol)
            // Break the total down (optional): when it is empty, the total fills itself from the breakdown.
            TextButton({ showBreakdown = !showBreakdown }) { Text(if (showBreakdown) "Hide the cost breakdown" else "Break down the cost (optional)") }
            if (showBreakdown) {
                fun refill() {
                    val sum = com.ratchetwrench.app.domain.EntryDetails.sum(parseMoney(partsCost), parseMoney(laborCost), parseMoney(otherCost))
                    if (sum != null && (cost.isBlank() || cost == autoTotal)) { autoTotal = "%.2f".format(sum / 100.0); cost = autoTotal }
                }
                Field("Parts", partsCost, { partsCost = it; refill() }, numeric = false, prefix = moneySymbol)
                Field("Labor", laborCost, { laborCost = it; refill() }, numeric = false, prefix = moneySymbol)
                Field("Other", otherCost, { otherCost = it; refill() }, numeric = false, prefix = moneySymbol)
                Text("Leave these empty if you only know the total. When the total is empty it is filled in for you — you can still change it.",
                    color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
            }
            if (!expense) Segmented(listOf("diy" to "DIY", "shop" to "Shop"), by) { by = it }
            if (!expense && by == "shop") Field("Shop name", shop, { shop = it })
            if (!expense) {
                Text("Parts installed", fontWeight = FontWeight.Bold)
                installed.forEachIndexed { i, d ->
                    Column(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp)).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Field("Part name", d.name, { installed[i] = d.copy(name = it, auto = false) })
                        Field("Brand", d.brand, { installed[i] = d.copy(brand = it, auto = false) })
                        Field("Part number", d.partNumber, { installed[i] = d.copy(partNumber = it, auto = false) })
                        // OEM or aftermarket; neither highlighted = not recorded
                        Segmented(listOf("oem" to "OEM", "aftermarket" to "Aftermarket"), d.origin) { installed[i] = d.copy(origin = it, auto = false) }
                        Field("Quantity", d.qty, { installed[i] = d.copy(qty = it.filter { c -> c.isDigit() }, auto = false) }, numeric = true)
                        Field("Unit cost", d.unit, { installed[i] = d.copy(unit = it, auto = false) }, numeric = false, prefix = moneySymbol)
                        SecondaryButton("Remove this part", "trash", Modifier.fillMaxWidth()) { installed.removeAt(i) }
                    }
                }
                val total = com.ratchetwrench.app.domain.EntryDetails.partsTotal(installed.map { it.toPart(v.id, "") })
                if (total != null) Text("Parts add up to ${money(total, repo.store.currency)} (quantity × unit cost) — type it in the cost breakdown if you want it there.",
                    color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                SecondaryButton("Add a part", "plus", Modifier.fillMaxWidth()) { installed.add(PartDraft()) }
                Field("Parts used", parts, { parts = it }, singleLine = false)
            }
            Field("Notes", notes, { notes = it }, singleLine = false)
            Text("Photos & Receipts", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Camera", "camera") { nav.navigate("capture") }
                SecondaryButton("Gallery", "image") { pickGallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            }
            if (photos.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                photos.forEach { p ->
                    Box {
                        PhotoThumb(Attachment(id = p, localPath = p, content_type = mimeFor(p)), 88.dp)
                        IconButton({ photos.remove(p); File(p).delete() }, Modifier.align(Alignment.TopEnd)) { UiIcon("x", description = "Remove photo") }
                    }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            PrimaryButton("Save entry", "check", Modifier.fillMaxWidth()) {
                if (runCatching { LocalDate.parse(date.trim()) }.isFailure) { error = "Enter the date as YYYY-MM-DD."; return@PrimaryButton }
                dateBlock(date.trim(), v.year).let { if (it.isNotEmpty()) { error = it; return@PrimaryButton } }
                val listed = if (expense) null else installed.filter { it.hasContent() }
                if (listed != null && listed.any { it.name.isBlank() }) { error = "Give each part a name (or remove it)."; return@PrimaryButton }
                scope.launch {
                    val e = (existing ?: Entry(vehicle_id = v.id, date = date.trim())).copy(
                        kind = kind, type_key = type, custom_type = if (type == "custom") custom.trim() else "", date = date.trim(),
                        // An ownership expense isn't work done at a mileage: a new one carries none (an old record keeps the one it had).
                        mileage = if (kind == "expense") existing?.mileage else mileage.toIntOrNull(), description = desc.trim(), parts_used = parts, cost_cents = parseMoney(cost),
                        parts_cost_cents = parseMoney(partsCost), labor_cost_cents = parseMoney(laborCost), other_cost_cents = parseMoney(otherCost),
                        performed_by = by, shop_name = if (by == "shop") shop.trim() else "", notes = notes)
                    repo.saveEntry(e, isNew = existing == null, parts = listed?.map { it.toPart(v.id, e.id) })
                    for (p in photos) repo.addPhoto(v.id, e.id, if (mimeFor(p) == "application/pdf") "receipt" else "photo", p, mimeFor(p), File(p).nameWithoutExtension.take(40))
                    com.ratchetwrench.app.ui.onMain { nav.safeBack() }
                }
            }
        }
    }
}

@Composable
fun EntryDetailScreen(nav: NavHostController, id: String) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val entry by repo.db.entries().observe(id).collectAsState(initial = null)
    val atts by repo.db.attachments().observeForEntry(id).collectAsState(initial = emptyList())
    val installedParts by repo.db.entryParts().observeForEntry(id).collectAsState(initial = emptyList())
    var confirm by remember { mutableStateOf(false) }
    val e = entry ?: return
    val vehicle by repo.db.vehicles().observe(e.vehicle_id).collectAsState(initial = null)
    val unit = vehicle?.mileage_unit ?: "mi"

    Scaffold(topBar = {
        TopBar(e.custom_type.ifBlank { Catalog.typeLabel(ctx, e.type_key) }, onBack = { nav.safeBack() }) {
            IconButton({ nav.navigate("entry-edit/${e.vehicle_id}/${e.id}") }) { UiIcon("edit", description = "Edit service") }
            IconButton({ confirm = true }) { UiIcon("trash", description = "Delete entry") }
        }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TypeBadge(e.type_key, e.kind, 56.dp)
                Column { Text(vehicle?.displayName() ?: "", color = LocalExtra.current.muted); KindPill(e.kind) }
            }
            SectionCard {
                listOf("Date" to prettyDate(e.date), "Mileage" to miles(e.mileage, unit), "Cost" to money(e.cost_cents, repo.store.currency),
                    "Done by" to (if (e.performed_by == "shop") e.shop_name.ifBlank { "Shop" } else "DIY"),
                    "Source" to (if (e.source == "carfax") "Imported from Carfax" else "Entered by me")).forEach { (k, value) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(k, color = LocalExtra.current.muted); Text(value, fontWeight = FontWeight.SemiBold) }
                }
            }
            if (e.parts_cost_cents != null || e.labor_cost_cents != null || e.other_cost_cents != null) SectionCard {
                Text("Cost breakdown", fontWeight = FontWeight.Bold)
                Text(com.ratchetwrench.app.domain.EntryDetails.breakdownLine(e.parts_cost_cents, e.labor_cost_cents, e.other_cost_cents) { money(it, repo.store.currency) })
                Text("The total above is what reports and Metrics use.", color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
            }
            if (installedParts.isNotEmpty()) SectionCard {
                Text("Parts installed", fontWeight = FontWeight.Bold)
                installedParts.forEach { p -> Text("• " + com.ratchetwrench.app.domain.EntryDetails.partLine(p) { money(it, repo.store.currency) }) }
            }
            if (e.description.isNotBlank() || e.parts_used.isNotBlank() || e.notes.isNotBlank()) SectionCard {
                if (e.description.isNotBlank()) { Text("Description", fontWeight = FontWeight.Bold); Text(e.description) }
                if (e.parts_used.isNotBlank()) { Text("Parts used", fontWeight = FontWeight.Bold); Text(e.parts_used) }
                if (e.notes.isNotBlank()) { Text("Notes", fontWeight = FontWeight.Bold); Text(e.notes) }
            }
            Text("Photos & Receipts (${atts.size})", fontWeight = FontWeight.Bold)
            if (atts.isEmpty()) Text("None yet — tap Edit to add some.", color = LocalExtra.current.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                atts.forEach { PhotoThumb(it, 104.dp) }
            }
            if (atts.any { !it.has_file }) Text("Photos marked with ↑ will upload when you're online.", color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Delete entry?") }, text = { Text("The entry and its photos will be deleted.") },
        confirmButton = { TextButton({
            // Delete FIRST, then leave: leaving the screen cancels its scope,
            // which could otherwise cancel the delete before it runs.
            confirm = false
            scope.launch { repo.deleteEntry(e.id); com.ratchetwrench.app.ui.onMain { nav.safeBack() } }
        }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } })
}


/** A part as typed in the form (all text, so it survives turning the phone). */
data class PartDraft(
    val id: String = "", val name: String = "", val brand: String = "", val partNumber: String = "", val origin: String = "unknown",
    val qty: String = "", val unit: String = "", val notes: String = "",   // an empty quantity means 1 (so typing "2" gives 2, not "21")
    val auto: Boolean = false,   // filled in by itself from the part saved for the chosen type; stays true until the owner changes it
) {
    fun hasContent() = listOf(name, brand, partNumber, notes, unit).any { it.isNotBlank() }
    fun toPart(vehicleId: String, entryId: String) = com.ratchetwrench.app.data.EntryPart(
        id = id.ifBlank { com.ratchetwrench.app.data.newId() }, vehicle_id = vehicleId, entry_id = entryId, name = name.trim(), brand = brand.trim(),
        part_number = partNumber.trim(), origin = origin, quantity = (qty.toIntOrNull() ?: 1).coerceIn(1, 999),
        unit_cost_cents = parseMoney(unit), notes = notes)
    fun encode(): String = listOf(id, name, brand, partNumber, origin, qty, unit, notes, if (auto) "1" else "0").joinToString("\u001F")
    companion object {
        fun decode(s: String): PartDraft = s.split("\u001F").let { PartDraft(it[0], it[1], it[2], it[3], it[4], it[5], it[6], it[7], it.getOrNull(8) == "1") }
        fun of(p: com.ratchetwrench.app.data.EntryPart) = PartDraft(p.id, p.name, p.brand, p.part_number, p.origin, p.quantity.toString(),
            p.unit_cost_cents?.let { "%.2f".format(it / 100.0) } ?: "", p.notes)
    }
}
