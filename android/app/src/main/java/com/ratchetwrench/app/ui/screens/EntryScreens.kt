// EntryScreens.kt — add/edit a maintenance or repair entry (with photos),
// and view one entry.  Works fully offline: photos are kept in the app's
// private storage and uploaded by the background sync later.
package com.ratchetwrench.app.ui.screens

import com.ratchetwrench.app.ui.moneyInputText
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

/** Rename a photo in the app's folder to [base] (plus " (2)"… when taken).  If it can't be renamed it keeps its name. */
fun renameJobPhoto(file: File, base: String): File {
    val dir = file.parentFile ?: return file
    if (!file.isFile) return file
    val name = com.ratchetwrench.app.domain.Documents.uniqueFileName(base, file.extension.lowercase()) { File(dir, it).exists() }
    val dest = File(dir, name)
    return if (file.renameTo(dest)) dest else file
}

fun mimeFor(path: String) = when (path.substringAfterLast('.').lowercase()) {
    "png" -> "image/png"; "heic", "heif" -> "image/heic"; "pdf" -> "application/pdf"; else -> "image/jpeg"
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
                    *(if (e.performed_by != "shop" && (e.minutes ?: 0) > 0) arrayOf("Took" to com.ratchetwrench.app.domain.JobTime.durText(e.minutes)) else emptyArray()),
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
            if (atts.isEmpty()) {
                if (com.ratchetwrench.app.ui.hasPro()) Text("None yet — tap Edit to add some.", color = LocalExtra.current.muted)
                else com.ratchetwrench.app.ui.ProLockedCard(com.ratchetwrench.app.domain.ProLocks.PHOTOS, { nav.navigate("pro") })
            }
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
@kotlinx.serialization.Serializable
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
            moneyInputText(p.unit_cost_cents), p.notes)
    }
}
