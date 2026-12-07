// ReportScreen.kt — Generate Report (issue #86): the report choices, then the PDF.
// It opens on "Complete Vehicle History", so Generate straight away gives the same full report as
// before.  Connected: the computer builds it; phone only (or the computer can't be reached): this
// phone builds it.  While it builds, the wrench turns, the line says what it is doing, and Cancel stops it.
package com.ratchetwrench.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NavHostController
import com.ratchetwrench.app.domain.Catalog
import com.ratchetwrench.app.domain.ReportConfig
import com.ratchetwrench.app.report.LocalReport
import com.ratchetwrench.app.ui.DateField
import com.ratchetwrench.app.ui.Field
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.takeResult
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.Segmented
import com.ratchetwrench.app.ui.TopBar
import com.ratchetwrench.app.ui.WrenchLoader
import com.ratchetwrench.app.ui.safeBack
import com.ratchetwrench.app.ui.validDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReportScreen(nav: NavHostController, vehicleId: String) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val vehicle by repo.db.vehicles().observe(vehicleId).collectAsState(initial = null)
    val cat = remember { Catalog.get(ctx).report }
    val first = cat.presets.first()
    var preset by rememberSaveable { mutableStateOf(first.key) }
    var sections by rememberSaveable { mutableStateOf(first.sections.joinToString(",")) }
    var photos by rememberSaveable { mutableStateOf(first.photos) }
    var notes by rememberSaveable { mutableStateOf(first.notes) }
    var range by rememberSaveable { mutableStateOf("all") }
    var from by rememberSaveable { mutableStateOf("") }
    var to by rememberSaveable { mutableStateOf("") }
    // Chosen photos (ids, comma-separated; empty until "Choose photos" is picked = all ticked) and documents ("id:mode,...").
    var photoIds by rememberSaveable { mutableStateOf<String?>(null) }
    var docChoices by rememberSaveable { mutableStateOf("") }
    val files by repo.db.attachments().observeForVehicle(vehicleId).collectAsState(initial = emptyList())
    val records by repo.db.entries().observeFor(vehicleId).collectAsState(initial = emptyList())
    val docRules = remember { Catalog.get(ctx).report.documents }
    val pics = files.filter { it.entry_id != null && it.deleted_at == null && it.content_type.startsWith("image/") }
    val docs = files.filter { it.deleted_at == null && it.category in docRules.categories }.sortedWith(compareBy({ it.created_at }, { it.id }))
    val ticked = photoIds?.split(",")?.filter { it.isNotBlank() }?.toSet() ?: pics.map { it.id }.toSet()
    val docMode = docChoices.split(",").filter { ":" in it }.associate { it.substringBefore(":") to it.substringAfter(":") }
    // Cover (complete report only): one of the vehicle's photos, a new one (camera or gallery), or none.
    // null = the vehicle's own photo.  "Prepared by" is kept for next time and shared with the account.
    var coverChoice by rememberSaveable { mutableStateOf<String?>(null) }
    var preparedBy by rememberSaveable { mutableStateOf(repo.store.reportName) }
    val coverPics = files.filter { it.deleted_at == null && it.content_type.startsWith("image/") && it.category !in setOf("receipt", "manual", "carfax", "sticker") }
        .sortedBy { if (it.id == vehicle?.photo_attachment_id) 0 else 1 }
    val own = vehicle?.photo_attachment_id?.takeIf { id -> coverPics.any { it.id == id } }
    val coverPicked = coverChoice ?: own ?: "none"
    fun addCover(path: String) = scope.launch {
        coverChoice = repo.addPhoto(vehicleId, null, "photo", path, mimeFor(path), "Report cover")
    }
    nav.takeResult<ArrayList<String>>("photos")?.firstOrNull()?.let { addCover(it) }
    val pickCover = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { copyIntoApp(ctx, uri) }?.let { addCover(it) }
                ?: snack.showSnackbar("Could not add that picture.")
        }
    }
    var job by remember { mutableStateOf<Job?>(null) }
    // The animation shows while this is true.  Cancel clears it at once: the work stops in the background
    // and nothing is saved or opened after Cancel.
    var building by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val chosen = sections.split(",").filter { it.isNotBlank() }
    val datesOk = range != "custom" || ((from.isBlank() || validDate(from)) && (to.isBlank() || validDate(to)))

    fun start() {
        val v = vehicle ?: return
        val q = ReportConfig.query(preset, chosen, photos, notes, range, from, to, cat,
            photoIds = pics.map { it.id }.filter { it in ticked }, docs = docs.mapNotNull { d -> docMode[d.id]?.let { d.id to it } },
            cover = if (preset == "complete" && coverPicked != (own ?: "none")) coverPicked else "")
        val cfg = ReportConfig.fromQuery(q, cat)
        if (preset == "complete") {
            val name = preparedBy.trim().replace(Regex("\\s+"), " ").take(120)
            if (name != repo.store.reportName) { repo.store.reportName = name; repo.store.reportNameDirty = true }
        }
        val onPhone: suspend () -> String = {
            LocalReport.createAndSave(ctx, v, repo.store.currency, cfg, preparedBy = repo.store.reportName) { n, total -> done = n to total }
        }
        done = null
        job?.cancel()
        building = true
        job = scope.launch {
            val msg = try {
                if (repo.store.mode == "server") {
                    try { downloadReport(ctx, v, q) }
                    catch (e: java.io.IOException) {
                        ensureActive()  // a cancelled download is not "computer unreachable"
                        onPhone() + " (made on this phone — your computer wasn't reachable)"
                    }
                } else onPhone()
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { "Could not create the report: ${e.message ?: e.javaClass.simpleName}" }
            building = false
            snack.showSnackbar(msg)
        }
    }
    fun cancel() { building = false; job?.cancel(); job = null }

    Scaffold(topBar = { TopBar("Generate Report", onBack = { cancel(); nav.safeBack() }) }, snackbarHost = { SnackbarHost(snack) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Start from", fontWeight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (p in cat.presets) FilterChip(preset == p.key, {
                    preset = p.key; sections = p.sections.joinToString(","); photos = p.photos; notes = p.notes
                }, label = { Text(p.label) })
            }
            if (preset == "complete") {
                Text("Cover", fontWeight = FontWeight.Bold)
                Text("The complete report starts with a cover, a contents page and \"About this report\" at the end.", style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CoverTile(coverPicked == "none", "no photo", { coverChoice = "none" }) {
                        androidx.compose.foundation.layout.Box(Modifier.size(84.dp), contentAlignment = Alignment.Center) { Text("No photo") }
                    }
                    for (a in coverPics) CoverTile(coverPicked == a.id, if (a.id == own) "vehicle photo" else a.caption.ifBlank { "photo" }, { coverChoice = a.id }) {
                        com.ratchetwrench.app.ui.PhotoThumb(a, size = 84.dp, showPending = false)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("Take a picture", "camera") { nav.navigate("capture") }
                    SecondaryButton("Upload a picture", "image") {
                        pickCover.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                }
                Field("Prepared by", preparedBy, { preparedBy = it.take(120) }, Modifier.fillMaxWidth(), hint = "Your name or business (optional)")
            }
            Text("Include", fontWeight = FontWeight.Bold)
            for (s in cat.sections) Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(s.key in chosen, { on -> sections = cat.sections.map { it.key }.filter { if (it == s.key) on else it in chosen }.joinToString(",") })
                Text(s.label)
            }
            Text("Dates", fontWeight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (r in cat.ranges) FilterChip(range == r.key, { range = r.key }, label = { Text(r.label) })
            }
            if (range == "custom") {
                DateField("From", from, { from = it }, Modifier.fillMaxWidth())
                DateField("To (empty = today)", to, { to = it }, Modifier.fillMaxWidth())
            }
            Text("Photos", fontWeight = FontWeight.Bold)
            Segmented(listOfNotNull("all" to "All", if (pics.isNotEmpty()) "selected" to "Choose" else null, "none" to "None"), photos) { photos = it }
            if (photos == "selected") {
                // Thumbnails grouped by the record they belong to; tap to tick or untick.
                for (e in records.filter { r -> pics.any { it.entry_id == r.id } }) {
                    Text("${com.ratchetwrench.app.ui.prettyDate(e.date)} · ${e.custom_type.ifBlank { Catalog.typeLabel(ctx, e.type_key) }}",
                        style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (a in pics.filter { it.entry_id == e.id }) {
                            val on = a.id in ticked
                            androidx.compose.foundation.layout.Box(Modifier
                                .border(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                                .clip(RoundedCornerShape(8.dp))
                                .alpha(if (on) 1f else 0.45f)
                                .toggleable(on, role = Role.Checkbox) { now ->
                                    photoIds = pics.map { it.id }.filter { if (it == a.id) now else it in ticked }.joinToString(",")
                                }
                                .semantics { contentDescription = (if (on) "Included: " else "Left out: ") + a.caption.ifBlank { "photo" } }) {
                                com.ratchetwrench.app.ui.PhotoThumb(a, size = 84.dp, showPending = false)
                            }
                        }
                    }
                }
            }
            if (docs.isNotEmpty()) {
                Text("Supporting documents", fontWeight = FontWeight.Bold)
                Text("Attached pages: up to ${docRules.pages_per_document} per document and ${docRules.pages_total} in all.",
                    style = MaterialTheme.typography.bodySmall)
                for (d in docs) {
                    Text(d.caption.ifBlank { d.original_name }.ifBlank { docRules.categories[d.category] ?: "Document" } +
                        "  ·  ${docRules.categories[d.category]}" + (d.page_count?.let { "  ·  $it page${if (it == 1) "" else "s"}" } ?: ""))
                    val mode = docMode[d.id] ?: ""
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for ((value, label) in listOf("" to "Leave out", "ref" to "List it", "att" to "Attach pages")) {
                            FilterChip(mode == value, {
                                docChoices = (docMode + (d.id to value)).filterValues { it.isNotEmpty() }.entries.joinToString(",") { "${it.key}:${it.value}" }
                            }, label = { Text(label) })
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(notes, { notes = it })
                Text("Include my notes")
            }
            PrimaryButton("Generate", "download", Modifier.fillMaxWidth(), enabled = vehicle != null && datesOk && !building) { start() }
        }
    }

    // Shown only while the report builds; it goes away when the report is done, fails or is cancelled.
    if (building) {
        AlertDialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text("Generating your report") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    WrenchLoader(contentDescription = "Generating your report")
                    Text("Generating your report…", style = MaterialTheme.typography.bodyMedium)
                    val d = done
                    if (d != null && d.second > 0) LinearProgressIndicator({ d.first.toFloat() / d.second }, Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton({ cancel() }) { Text("Cancel") } })
    }
}

/** One cover choice: a photo (or "No photo"); the picked one has the brand-coloured border. */
@Composable
private fun CoverTile(on: Boolean, label: String, onPick: () -> Unit, content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.Box(Modifier
        .border(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
        .clip(RoundedCornerShape(8.dp))
        .selectable(on, role = Role.RadioButton, onClick = onPick)
        .semantics { contentDescription = (if (on) "Cover: " else "Use as cover: ") + label },
        contentAlignment = Alignment.Center) { content() }
}
