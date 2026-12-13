// CarfaxScreen.kt — Import a Carfax report, on the phone (Documents → Import Carfax on the web app).
//
// Everything happens on this phone, with or without the computer (D150):
//   1. choose the Carfax PDF,
//   2. the phone reads it (data/PdfLayoutReader.kt + domain/CarfaxReader.kt, the same rules as the computer) in the
//      background, with the wrench loader and Cancel,
//   3. you review every record (nothing is saved until you press Save),
//   4. the ticked records, odometer readings and reminders are saved here and the PDF is kept with the vehicle's
//      documents; all of it goes to the computer at the next sync.
package com.ratchetwrench.app.ui.screens

import com.ratchetwrench.app.ui.safeBack
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.PdfLayoutReader
import com.ratchetwrench.app.data.Repository
import com.ratchetwrench.app.domain.Catalog
import com.ratchetwrench.app.domain.CarfaxReader
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.TopBar
import com.ratchetwrench.app.ui.WrenchLoader
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** One proposed service record on the review screen: ticked = suggested and not already in the History. */
class CarfaxRow(val p: Repository.CarfaxProposal) {
    val entry get() = p.entry
    val duplicate get() = p.duplicate
    var keep by mutableStateOf(p.entry.suggested && !p.duplicate)
}

@Composable
fun CarfaxScreen(nav: NavHostController, vehicleId: String) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val vehicle by repo.db.vehicles().observe(vehicleId).collectAsState(initial = null)
    val unit = vehicle?.mileage_unit ?: "mi"
    val rows = remember { mutableStateListOf<CarfaxRow>() }
    var status by remember { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf<String?>(null) }      // what the phone is doing while it reads
    var fraction by remember { mutableStateOf<Float?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var saving by remember { mutableStateOf(false) }
    var kept by remember { mutableStateOf<File?>(null) }            // the chosen PDF, kept with the documents on Save
    var pageCount by remember { mutableStateOf<Int?>(null) }
    var updateOdometer by remember { mutableStateOf(true) }
    var updateReminders by remember { mutableStateOf(true) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        status = null; rows.clear(); reading = "Opening the report…"; fraction = null
        job = scope.launch {
            val file = File(ctx.cacheDir, "carfax-${System.currentTimeMillis()}.pdf")
            try {
                withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)!!.use { i -> file.outputStream().use { i.copyTo(it) } } }
                val pages = PdfLayoutReader.read(ctx, file) { done, total ->
                    reading = "Reading page ${done + 1} of $total…"; fraction = done.toFloat() / total
                }
                reading = "Finding the service records…"; fraction = null
                val found = withContext(Dispatchers.Default) { CarfaxReader.read(pages).second }
                rows.addAll(repo.carfaxProposals(vehicleId, found).map { CarfaxRow(it) })
                kept?.delete(); kept = file; pageCount = pages.size
                status = if (rows.isEmpty()) "No service records were found in this PDF. Is it a Carfax report?" else null
            } catch (e: CancellationException) {
                file.delete(); status = "Stopped. Nothing was saved."
            } catch (e: Exception) {
                file.delete(); status = "Couldn't read the report: ${e.message ?: "unknown error"}"
            } finally { reading = null; job = null }
        }
    }

    Scaffold(topBar = { TopBar("Import Carfax", onBack = { job?.cancel(); nav.safeBack() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Choose your Carfax report and Ratchet Wrench will read it on this phone and suggest service records to import.",
                color = LocalExtra.current.muted)
            val r = reading
            if (r != null) {
                SectionCard {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        WrenchLoader(size = 96.dp, contentDescription = "Reading")
                        Text(r, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                        val f = fraction
                        if (f != null) LinearProgressIndicator(progress = { f.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                        SecondaryButton("Cancel", modifier = Modifier.fillMaxWidth()) { job?.cancel() }
                    }
                }
            } else if (rows.isEmpty()) {
                SectionCard {
                    PrimaryButton("Choose Carfax PDF…", "upload", Modifier.fillMaxWidth(), enabled = !saving) { pick.launch(arrayOf("application/pdf")) }
                    Text("Read on this phone; no computer needed. The PDF is kept with this vehicle's documents.",
                        style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                }
            }
            status?.let { Text(it, color = LocalExtra.current.muted) }
            if (rows.isNotEmpty() && reading == null) {
                Text("${rows.size} records found — untick anything you don't want", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                rows.forEach { row ->
                    val e = row.entry
                    SectionCard {
                        Row(Modifier.fillMaxWidth().clickable { row.keep = !row.keep }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(row.keep, { row.keep = it })
                            Column(Modifier.weight(1f)) {
                                Text(Catalog.typeLabel(ctx, e.typeKey) + " — " + e.description, fontWeight = FontWeight.SemiBold)
                                Text(listOfNotNull(e.date, e.mileage?.let { String.format(java.util.Locale.US, "%,d %s", it, unit) },
                                    e.shopName.ifBlank { null }, if (row.duplicate) "already in your history" else null).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().clickable { updateOdometer = !updateOdometer }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(updateOdometer, { updateOdometer = it }); Text("Add the odometer readings")
                }
                Row(Modifier.fillMaxWidth().clickable { updateReminders = !updateReminders }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(updateReminders, { updateReminders = it }); Text("Bring reminders up to date")
                }
                PrimaryButton("Save selected", "check", Modifier.fillMaxWidth(), enabled = !saving && rows.any { it.keep }) {
                    saving = true; status = "Saving…"
                    scope.launch {
                        try {
                            repo.applyCarfax(vehicleId, rows.filter { it.keep }.map { it.entry }, updateOdometer, updateReminders)
                            kept?.let { f -> repo.keepCarfax(vehicleId, f, pageCount); f.delete() }
                            kept = null
                            nav.safeBack()
                        } catch (e: Exception) { status = "Couldn't save: ${e.message}"; saving = false }
                    }
                }
                SecondaryButton("Cancel", modifier = Modifier.fillMaxWidth()) { kept?.delete(); nav.safeBack() }
            }
        }
    }
}
