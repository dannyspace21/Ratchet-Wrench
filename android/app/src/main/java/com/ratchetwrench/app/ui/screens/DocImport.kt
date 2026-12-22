// DocImport.kt — the one import screen shared by the Owner's Manual, Service Schedule and Warranty (issue #116):
//   1. Find it: what to search for, and a button to the maker's owner website;
//   2. Read it: a PDF already in Documents, a PDF on this phone, links, or pasted text.
// Reading runs in the background (data/DocReads.kt) with the wrench loader, what it is doing, and Cancel.
// Everything is read on this phone: no computer is needed.  Same steps and words as the web app (web/js/views/docs-hub.js).
package com.ratchetwrench.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.Attachment
import com.ratchetwrench.app.data.DocReads
import com.ratchetwrench.app.data.DocSource
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.domain.Catalog
import com.ratchetwrench.app.domain.DocFile
import com.ratchetwrench.app.domain.DocSchedule
import com.ratchetwrench.app.domain.Documents
import com.ratchetwrench.app.domain.Imported
import com.ratchetwrench.app.ui.Field
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.Segmented
import com.ratchetwrench.app.ui.UiIcon
import com.ratchetwrench.app.ui.WrenchLoader
import java.io.File

/** The three documents: title, icon, read button, what to search for, what is found, where to look. */
data class DocKind(val key: String, val title: String, val icon: String, val read: String, val search: String, val finds: String, val where: String)

val DOC_KINDS = listOf(
    DocKind("manual", "Owner's Manual", "book", "Read Manual", "owner's manual",
        "fluid types and capacities, tire sizes and pressures, bulbs and wiper sizes. You check each one before it's saved.",
        "Sign in if asked, then download the PDF, or copy the link to it."),
    DocKind("schedule", "Service Schedule", "calendar", "Read Schedule", "maintenance schedule",
        "every service the maker lists, even ones done only once, with its mileage and time interval. You check them before they count.",
        "The schedule is in the owner's manual or in a separate maintenance guide."),
    DocKind("warranty", "Warranty", "shield", "Read Warranty", "warranty booklet",
        "each coverage (Basic, Powertrain, Corrosion, Emissions…) with its years and miles. You check them before they're saved.",
        "The warranty is in a separate booklet, or in the warranty pages of the owner's manual."),
)

fun docKind(key: String) = DOC_KINDS.first { it.key == key }

/** Is the file there to read: on the computer, or kept on this phone? */
fun Attachment.fileHere(): Boolean = has_file || (localPath?.let { File(it).exists() } == true)

fun Attachment.toDocFile() = DocFile(id, category, content_type, caption, created_at, fileHere(), deleted_at != null)

/** What is imported for a vehicle (Documents.imported, from this phone's records). */
@Composable
fun rememberImported(vehicleId: String): Imported {
    val repo = LocalRepo.current
    val atts by repo.db.attachments().observeForVehicle(vehicleId).collectAsState(initial = emptyList())
    val docs by repo.db.schedule().observeDocs(vehicleId).collectAsState(initial = emptyList())
    val items by repo.db.schedule().observeItems(vehicleId).collectAsState(initial = emptyList())
    val warranty by repo.db.warranty().observeFor(vehicleId).collectAsState(initial = emptyList())
    return remember(atts, docs, items, warranty) {
        Documents.imported(atts.map { it.toDocFile() }, docs.map { DocSchedule(it.id, it.attachment_id, it.doc_type, it.in_use, it.deleted_at != null) },
            items.filter { it.review == "accepted" && it.deleted_at == null }.map { it.doc_id }.toSet(), warranty.map { it.attachment_id })
    }
}

/** The three small tiles at the top of Specs; a green dot means imported (issue #116). */
@Composable
fun DocTiles(nav: NavHostController, v: Vehicle) {
    val has = rememberImported(v.id)
    val x = LocalExtra.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (k in DOC_KINDS) {
            val on = when (k.key) { "manual" -> has.manual != null; "schedule" -> has.schedule; else -> has.warranty }
            Column(Modifier.weight(1f).heightIn(min = 76.dp).clip(RoundedCornerShape(14.dp))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                .clickable(role = Role.Button) { nav.navigate("${k.key}/${v.id}") }
                .semantics { contentDescription = k.title + if (on) ", imported" else ", not imported" }
                .padding(horizontal = 8.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box {
                    UiIcon(k.icon, Modifier.size(22.dp), MaterialTheme.colorScheme.primary)
                    if (on) Box(Modifier.align(Alignment.TopEnd).padding(start = 18.dp).size(9.dp).background(x.ok, CircleShape))
                }
                Text(k.title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2)
            }
        }
    }
}

/** "Also in this document": the maintenance and warranty found in the book that was just read (D187).  [kind]: the screen it is on. */
@Composable
fun AlsoCard(nav: NavHostController, v: Vehicle, kind: String? = null) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val o = DocReads.offer(v.id).collectAsState().value ?: return
    val has = rememberImported(v.id)
    val schedule = o.schedule > 0 && kind != "schedule"
    val warranty = o.warranty > 0 && kind != "warranty"
    val named = o.named.page.isNotEmpty() && !has.warranty
    if (!schedule && !warranty && !named) return
    val pro = com.ratchetwrench.app.ui.hasPro()
    fun check(k: String) { if (k != "schedule" || pro) DocReads.follow(ctx, repo, v.id, k); nav.navigate("$k/${v.id}") }
    SectionCard {
        Text("Also in this document", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (schedule) {
            Text("${o.schedule} maintenance item${if (o.schedule == 1) "" else "s"}")
            PrimaryButton("Check Maintenance", "calendar", Modifier.fillMaxWidth()) { check("schedule") }
        }
        if (warranty) {
            Text("${o.warranty} warranty coverage${if (o.warranty == 1) "" else "s"}")
            PrimaryButton("Check Warranty", "shield", Modifier.fillMaxWidth()) { check("warranty") }
        }
        if (named) {
            Text((if (o.named.names.isNotEmpty()) "It names these warranties: ${o.named.names.joinToString(", ")}." else "It mentions a warranty booklet.") +
                " The years and miles are in the separate booklet (PDF page ${o.named.page}).", color = LocalExtra.current.muted)
            if (kind != "warranty") SecondaryButton("Add the Booklet", "shield", Modifier.fillMaxWidth()) { nav.navigate("warranty/${v.id}") }
        }
        androidx.compose.material3.TextButton({ DocReads.putAway(v.id) }) { Text("Not now") }
    }
}

/** A short line on a saved page whose document was deleted: what was saved stays. */
@Composable
fun GoneLine(onImport: () -> Unit) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("The document this came from was deleted. What you saved stays.", Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
            SecondaryButton("Import a New One", onClick = onImport)
        }
    }
}

/** The reading card: the wrench loader, what it is doing, a bar, and Cancel. */
@Composable
fun ReadingCard(p: DocReads.Progress, onCancel: () -> Unit) {
    SectionCard {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            WrenchLoader(size = 96.dp, contentDescription = "Reading")
            Text(p.text, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            if (p.fraction != null) LinearProgressIndicator(progress = { p.fraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("Keeps going if you leave this screen.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
            SecondaryButton("Cancel", modifier = Modifier.fillMaxWidth(), onClick = onCancel)
        }
    }
}

/**
 * Find it / Read it, or the reading card while a read runs.  [state]: this document's read; the screen shows the
 * review when it is Done.  [onCancelImport]: shown as Cancel under the steps (going back to what was saved).
 */
@Composable
fun DocImport(v: Vehicle, kind: String, state: DocReads.State, onCancelImport: (() -> Unit)? = null) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val k = docKind(kind)
    val key = DocReads.key(v.id, kind)
    if (state is DocReads.State.Running) { ReadingCard(state.progress) { DocReads.cancel(key) }; return }
    val atts by repo.db.attachments().observeForVehicle(v.id).collectAsState(initial = emptyList())
    // PDFs in Documents that can be read here: kept on this phone, or on the computer when connected.
    val saved = atts.filter { it.deleted_at == null && it.content_type == "application/pdf" && it.category == "manual" &&
        (it.localPath?.let { p -> File(p).exists() } == true || (it.has_file && repo.store.mode == "server")) }
        .sortedByDescending { it.created_at }
    // Until the owner picks, a PDF already in Documents is offered first (the list loads a moment after the screen).
    var picked0 by rememberSaveable { mutableStateOf<String?>(null) }
    val how = picked0?.takeIf { it != "saved" || saved.isNotEmpty() } ?: if (saved.isNotEmpty()) "saved" else "pdf"
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var links by rememberSaveable { mutableStateOf("") }
    val pastes = remember { mutableStateListOf("") }
    fun go(src: DocSource) = DocReads.start(ctx, repo, v.id, kind, src)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) go(DocSource.Picked(uri)) }
    val muted = LocalExtra.current.muted

    if (state is DocReads.State.Failed) SectionCard {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
            UiIcon("warning", Modifier.size(20.dp), LocalExtra.current.repair)
            Text(state.message, Modifier.weight(1f))
        }
    }
    val name = listOfNotNull(v.year?.toString(), v.make, v.model).filter { it.isNotBlank() }.joinToString(" ")
    val owners = v.owners_url.ifBlank { Catalog.links(ctx, v.make, v.kind).owners ?: "" }
    SectionCard {
        StepTitle(1, "Find it")
        Text("Search for “$name ${k.search}” on the maker's website. ${k.where}", color = muted)
        if (owners.startsWith("https://")) SecondaryButton("Open ${v.make} owners website", "external", Modifier.fillMaxWidth()) { openLink(ctx, owners) }
        else SecondaryButton("Search the web", "search", Modifier.fillMaxWidth()) {
            openLink(ctx, "https://www.google.com/search?q=" + java.net.URLEncoder.encode("$name ${k.search}", "UTF-8"))
        }
    }
    SectionCard {
        StepTitle(2, "Read it")
        val options = buildList {
            if (saved.isNotEmpty()) add("saved" to "Saved PDF")
            add("pdf" to "Upload PDF"); add("link" to "From link"); add("text" to "Paste text")
        }
        // Four choices can be wider than a small phone: the row slides sideways (no scroll bar).
        Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) { Segmented(options, how) { picked0 = it } }
        val canPdf = com.ratchetwrench.app.data.PdfText.supported
        when (how) {
            "saved" -> {
                saved.forEach { a ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { picked = a.id }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton((picked ?: saved.first().id) == a.id, { picked = a.id })
                        Column(Modifier.weight(1f)) {
                            Text(com.ratchetwrench.app.domain.ManualFiles.title(a.caption).ifBlank { a.original_name.ifBlank { "PDF" } }, fontWeight = FontWeight.SemiBold)
                            Text(listOfNotNull(a.page_count?.let { "$it pages" }, prettyDocDate(a.created_at)).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = muted)
                        }
                    }
                }
                if (!canPdf) Text(PDF_TOO_OLD, style = MaterialTheme.typography.bodySmall, color = muted)
                PrimaryButton(k.read, k.icon, Modifier.fillMaxWidth(), enabled = canPdf) {
                    saved.firstOrNull { it.id == (picked ?: saved.first().id) }?.let { go(DocSource.Saved(it)) }
                }
            }
            "link" -> {
                Field("Link (one per line)", links, { links = it }, singleLine = false, maxLines = 5)
                Text("Some websites block apps from reading their manuals, even when the link opens in your browser. For the best results, download the PDF and upload it here.",
                    style = MaterialTheme.typography.bodySmall, color = muted)
                PrimaryButton(k.read, k.icon, Modifier.fillMaxWidth(), enabled = links.contains("https://")) { go(DocSource.Links(links)) }
            }
            "text" -> {
                pastes.forEachIndexed { i, t ->
                    Field(if (pastes.size == 1) "Pasted text" else "Pasted section ${i + 1}", t,
                        { pastes[i] = it.take(com.ratchetwrench.app.data.ScheduleIntake.MAX_PASTE) }, singleLine = false, maxLines = 8)
                }
                SecondaryButton("Add another section", "plus", Modifier.fillMaxWidth()) { pastes.add("") }
                Text("Works with any manual, including web manuals that only open in a browser: select the pages there, copy, and paste them here.",
                    style = MaterialTheme.typography.bodySmall, color = muted)
                PrimaryButton(k.read, k.icon, Modifier.fillMaxWidth(), enabled = pastes.any { it.isNotBlank() }) { go(DocSource.Text(pastes.toList())) }
            }
            else -> {
                Text(if (canPdf) "Read on this phone, no computer needed, and kept in Documents. Big manuals take longer." else PDF_TOO_OLD,
                    style = MaterialTheme.typography.bodySmall, color = muted)
                PrimaryButton("Choose a PDF…", "upload", Modifier.fillMaxWidth(), enabled = canPdf) { pick.launch(arrayOf("application/pdf")) }
            }
        }
        Text("Finds ${k.finds}", style = MaterialTheme.typography.bodySmall, color = muted)
        if (onCancelImport != null) SecondaryButton("Cancel", modifier = Modifier.fillMaxWidth(), onClick = onCancelImport)
    }
}

const val PDF_TOO_OLD = "This phone's Android version can't read PDF text (it needs Android 15). Use a link to a web manual, paste the text, or read the PDF on your computer."

@Composable
private fun StepTitle(n: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(26.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
            Text("$n", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
        }
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

/** "Dec 12, 2026" from an ISO time. */
fun prettyDocDate(iso: String?): String? = runCatching {
    java.time.Instant.parse(iso).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        .format(java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", java.util.Locale.US))
}.getOrNull()
