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
import androidx.compose.material3.AlertDialog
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
    var job by remember { mutableStateOf<Job?>(null) }
    // The animation shows while this is true.  Cancel clears it at once: the work stops in the background
    // and nothing is saved or opened after Cancel.
    var building by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val chosen = sections.split(",").filter { it.isNotBlank() }
    val datesOk = range != "custom" || ((from.isBlank() || validDate(from)) && (to.isBlank() || validDate(to)))

    fun start() {
        val v = vehicle ?: return
        val q = ReportConfig.query(preset, chosen, photos, notes, range, from, to, cat)
        val cfg = ReportConfig.fromQuery(q, cat)
        val onPhone: suspend () -> String = {
            LocalReport.createAndSave(ctx, v, repo.store.currency, cfg) { n, total -> done = n to total }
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
            Segmented(listOf("all" to "All photos", "none" to "No photos"), photos) { photos = it }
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
