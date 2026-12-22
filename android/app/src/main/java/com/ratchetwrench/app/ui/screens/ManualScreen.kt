// ManualScreen.kt — Specs → Owner's Manual (issues #115, #116).
//
// The manual is read ON THE PHONE (a PDF on Android 15+, a link, or pasted text; data/DocReads.kt), in the
// background with progress and Cancel.  The reader PROPOSES the fluid types and capacities, tire sizes, bulbs
// and the rest it found, each with the page and line it came from.  The owner picks / edits / skips each one;
// approved values are saved "From owner's manual" and synced.  The PDF is kept in Documents, and then opens
// here as pages (ManualViewer.kt).
package com.ratchetwrench.app.ui.screens

import com.ratchetwrench.app.ui.safeBack
import com.ratchetwrench.app.ui.PageTransition
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.Api
import com.ratchetwrench.app.data.JsonFormat
import com.ratchetwrench.app.domain.Catalog
import com.ratchetwrench.app.ui.Field
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.TopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/** A value found in the manual: what it says, on which page, in which line. */
data class ManualOption(val value: String, val page: Int, val snippet: String, val where: String = "page $page")

/** One spec on the review screen. */
class ManualProposal(val key: String, val label: String, val current: String?, val options: List<ManualOption>,
                     /** The saved value came from the VIN: the VIN wins over the manual, so it can't be replaced here. */
                     val locked: Boolean = false) {
    var chosen by mutableStateOf(0)
    var value by mutableStateOf(options.firstOrNull()?.value ?: "")
    var keep by mutableStateOf(current.isNullOrBlank() && !locked)
}

object ManualResult {
    /** Parse the server's /manual/scan answer. */
    fun parse(body: String): Triple<Int, Int, List<ManualProposal>> {
        val o = JsonFormat.parseToJsonElement(body).jsonObject
        val specs = o["specs"]?.jsonArray.orEmpty().map { el ->
            val s = el.jsonObject
            ManualProposal(
                key = s["key"]!!.jsonPrimitive.content,
                label = s["label"]?.jsonPrimitive?.contentOrNull ?: "",
                current = s["current"]?.jsonPrimitive?.contentOrNull,
                options = s["options"]?.jsonArray.orEmpty().map { op ->
                    val x = op.jsonObject
                    ManualOption(x["value"]!!.jsonPrimitive.content, x["page"]?.jsonPrimitive?.intOrNull ?: 0, x["snippet"]?.jsonPrimitive?.contentOrNull ?: "",
                    x["where"]?.jsonPrimitive?.contentOrNull ?: "page ${x["page"]?.jsonPrimitive?.intOrNull ?: 0}")
                },
                locked = s["locked"]?.jsonPrimitive?.booleanOrNull == true)
        }.filter { it.options.isNotEmpty() }
        return Triple(o["pages"]?.jsonPrimitive?.intOrNull ?: 0, o["readable_pages"]?.jsonPrimitive?.intOrNull ?: 0, specs)
    }
}

/** Where specs usually are in an owner's manual (same list as the web app). */
val MANUAL_SECTIONS = listOf(
    "Technical data / Specifications", "Capacities / Fluids and lubricants", "Light bulbs",
    "Tires and wheels / Tire pressure", "Wiper blades, Battery, Spark plugs", "Air conditioning (refrigerant)",
)

/** "Share → Ratchet Wrench": which vehicle is this manual text for? */
@Composable
fun ShareManualScreen(nav: NavHostController) {
    val repo = LocalRepo.current
    val vehicles by repo.db.vehicles().observeAll().collectAsState(initial = null)
    Scaffold(topBar = { TopBar("Read manual text", onBack = { com.ratchetwrench.app.SharedManualText.take(); nav.safeBack() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Which vehicle is this owner's manual text for? Next you'll review every value before anything is saved.", color = LocalExtra.current.muted)
            val list = vehicles
            when {
                list == null -> Unit
                list.isEmpty() -> Text("Add a vehicle first, then share the text again.", color = LocalExtra.current.muted)
                list.size == 1 -> LaunchedEffect(Unit) { nav.navigate("manual/${list[0].id}") { popUpTo("share-manual") { inclusive = true } } }
                else -> list.forEach { v ->
                    SecondaryButton(listOfNotNull(v.nickname.ifBlank { null }, listOfNotNull(v.year?.toString(), v.make, v.model).joinToString(" ")).joinToString(" — "),
                        "car", Modifier.fillMaxWidth()) { nav.navigate("manual/${v.id}") { popUpTo("share-manual") { inclusive = true } } }
                }
            }
        }
    }
}

/**
 * Specs → Owner's Manual (issue #116).  Not imported yet: Find it / Read it (DocImport).  After reading: the specs found,
 * each picked and confirmed before it is saved.  Once the manual's PDF is in Documents: it opens in the phone's PDF app
 * (ManualOpener, D148).
 * No Replace: to use another manual, delete this one in Documents and import again.
 */
@Composable
fun ManualScreen(nav: NavHostController, vehicleId: String) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val vehicle by repo.db.vehicles().observe(vehicleId).collectAsState(initial = null)
    val key = com.ratchetwrench.app.data.DocReads.key(vehicleId, "manual")
    val state by com.ratchetwrench.app.data.DocReads.state(key).collectAsState()
    val has = rememberImported(vehicleId)
    val atts by repo.db.attachments().observeForVehicle(vehicleId).collectAsState(initial = emptyList())

    // Text shared from a browser ("Share → Ratchet Wrench"): read it straight away.
    LaunchedEffect(Unit) {
        com.ratchetwrench.app.SharedManualText.take()?.let { text ->
            com.ratchetwrench.app.data.DocReads.start(ctx, repo, vehicleId, "manual", com.ratchetwrench.app.data.DocSource.Text(listOf(text)))
        }
    }
    val v = vehicle ?: return
    val done = state as? com.ratchetwrench.app.data.DocReads.State.Done
    val manual = has.manual?.let { m -> atts.firstOrNull { it.id == m.id } }
    val page = when {
        done != null -> "review"
        manual != null && state !is com.ratchetwrench.app.data.DocReads.State.Running -> "viewer"
        else -> "import"
    }
    PageTransition(page, depth = { if (it == "review") 1 else 0 }) { p ->
        when (p) {
            "review" -> {
                val r = done?.result as? com.ratchetwrench.app.data.DocResult.Manual
                if (r != null) ManualReview(v, r,
                    onDone = { _ ->
                        com.ratchetwrench.app.data.DocReads.clear(key)
                        // Back to Specs, where the saved values are; the PDF opens from the Owner's Manual button (D148).
                        nav.safeBack()
                    },
                    onCancel = { com.ratchetwrench.app.data.DocReads.clear(key) })
            }
            // The phone opens the imported manual in its PDF app (D148); the in-app page viewer stays on the computer.
            "viewer" -> if (manual != null) ManualOpener(nav, manual)
            else -> Scaffold(topBar = { TopBar("Owner's Manual", onBack = { nav.safeBack() }) }) { pad ->
                Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    DocImport(v, "manual", state)
                    if (state !is com.ratchetwrench.app.data.DocReads.State.Running) Text("Specs are usually in: " + MANUAL_SECTIONS.joinToString("; "),
                        style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                }
            }
        }
    }
}

/** The specs a read found: pick and confirm each one; Save keeps the ticked ones "From owner's manual". */
@Composable
private fun ManualReview(v: com.ratchetwrench.app.data.Vehicle, r: com.ratchetwrench.app.data.DocResult.Manual, onDone: (savedPdf: Boolean) -> Unit, onCancel: () -> Unit) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val proposals = remember { mutableStateListOf<ManualProposal>() }
    var ready by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(r) {
        val saved = repo.db.specs().observeFor(v.id).first().associateBy { it.key }
        proposals.clear()
        proposals.addAll(r.specs.map { s ->
            val cur = saved[s.key]?.takeIf { it.value.isNotBlank() }
            ManualProposal(s.key, s.label, cur?.value,
                s.options.map { o -> ManualOption(o.value, o.page, o.snippet, r.where.getOrNull(o.page - 1) ?: "page ${o.page}") },
                locked = cur != null && com.ratchetwrench.app.data.Repository.fromVin(cur.source))
        })
        ready = true
    }
    androidx.activity.compose.BackHandler { onCancel() }
    Scaffold(topBar = { TopBar("Owner's Manual", onBack = onCancel) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (!ready) return@Column
            val more = listOfNotNull(r.also?.schedule?.takeIf { it > 0 }?.let { "$it maintenance item${if (it == 1) "" else "s"}" },
                r.also?.warranty?.takeIf { it > 0 }?.let { "$it warranty coverage${if (it == 1) "" else "s"}" })
            if (more.isNotEmpty()) SectionCard { Text("This manual also has ${more.joinToString(" and ")}. You can check them next, in Specs.") }
            val summary = "${r.readable} of ${r.pages} page${if (r.pages == 1) "" else "s"} read"
            if (proposals.isEmpty()) {
                SectionCard {
                    Text("No specs were found ($summary). Look for the Specifications or Capacities pages and paste them, or enter the values by hand." +
                        if (r.attachmentId != null) " The manual is kept in Documents." else "")
                    PrimaryButton("OK", modifier = Modifier.fillMaxWidth()) { onDone(r.attachmentId != null) }
                }
                return@Column
            }
            Text("Found ${proposals.size} spec${if (proposals.size == 1) "" else "s"} · pick what to save", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("$summary. Each value shows the page and line it came from. Pick the right one and fix it if needed. Specs that already have a value are unticked.",
                style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
            proposals.forEach { p -> ProposalCard(p, Catalog.specLabel(ctx, p.key).takeIf { it != p.key } ?: p.label) }
            status?.let { Text(it, color = LocalExtra.current.repair) }
            val n = proposals.count { it.keep && !it.locked && it.value.isNotBlank() }
            PrimaryButton(if (n == 0) "Save" else "Save $n Spec${if (n == 1) "" else "s"}", "check", Modifier.fillMaxWidth()) {
                val chosen = proposals.filter { it.keep && !it.locked && it.value.isNotBlank() }
                if (chosen.isEmpty()) { status = "Nothing selected to save."; return@PrimaryButton }
                scope.launch {
                    chosen.forEach { repo.saveSpec(v.id, it.key, it.value.trim(), "manual") }
                    onDone(r.attachmentId != null)
                }
            }
            SecondaryButton("Cancel", modifier = Modifier.fillMaxWidth(), onClick = onCancel)
        }
    }
}

@Composable
private fun ProposalCard(p: ManualProposal, label: String) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(p.keep, { p.keep = it }, enabled = !p.locked)
            Column(Modifier.weight(1f)) {
                Text(label, fontWeight = FontWeight.SemiBold)
                if (p.locked) Text("From VIN: ${p.current} — the VIN wins over the manual, so this stays. (You can still change it yourself in Specs.)",
                    style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                else p.current?.takeIf { it.isNotBlank() }?.let { Text("Saved now: $it", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted) }
            }
        }
        p.options.forEachIndexed { i, o ->
            Row(Modifier.fillMaxWidth().clickable { p.chosen = i; p.value = o.value; p.keep = !p.locked }, verticalAlignment = Alignment.Top) {
                RadioButton(p.chosen == i, { p.chosen = i; p.value = o.value; p.keep = !p.locked })
                Column(Modifier.weight(1f).padding(top = 12.dp)) {
                    Text("${o.value} · ${o.where}", fontWeight = FontWeight.SemiBold)
                    Text(o.snippet, style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, color = LocalExtra.current.muted)
                }
            }
        }
        Field("Value to save", p.value, { p.value = it })
    }
}
