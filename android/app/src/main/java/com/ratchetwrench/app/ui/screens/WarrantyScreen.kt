// WarrantyScreen.kt — Specs → Warranty (issue #117).  Not imported yet: Find it / Read it.  After reading: the
// coverages found (each with its years and miles), ticked to keep, and the in-service date they count from.  Saved:
// one card per coverage with how much is left by date or mileage, whichever comes first, and Active or Ended,
// worked out fresh every time from today's date and the vehicle's mileage.  Read and kept on the phone (no computer).
package com.ratchetwrench.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.DocReads
import com.ratchetwrench.app.data.DocResult
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.data.WarrantyItem
import com.ratchetwrench.app.domain.FoundCoverage
import com.ratchetwrench.app.domain.Warranty
import com.ratchetwrench.app.ui.DateField
import com.ratchetwrench.app.ui.Field
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.PageTransition
import com.ratchetwrench.app.ui.Pill
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.TopBar
import com.ratchetwrench.app.ui.miles
import com.ratchetwrench.app.ui.safeBack
import kotlinx.coroutines.launch
import java.time.LocalDate

/** The in-service date a warranty counts from: the purchase date of a vehicle bought new (web/js/warranty.js inService). */
fun inServiceDate(v: Vehicle): String? = if (v.purchase_type == "new" && !v.purchase_date.isNullOrEmpty()) v.purchase_date else null

private fun usDate(iso: String?): String = runCatching {
    LocalDate.parse(iso).format(java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", java.util.Locale.US))
}.getOrDefault(iso ?: "")

@Composable
fun WarrantyScreen(nav: NavHostController, vehicleId: String) {
    val repo = LocalRepo.current
    val v = repo.db.vehicles().observe(vehicleId).collectAsState(initial = null).value
    val items by repo.db.warranty().observeFor(vehicleId).collectAsState(initial = emptyList())
    val key = DocReads.key(vehicleId, "warranty")
    val state by DocReads.state(key).collectAsState()
    val has = rememberImported(vehicleId)
    var importing by rememberSaveable { mutableStateOf(false) }
    if (v == null) return
    val done = (state as? DocReads.State.Done)?.result as? DocResult.Warranty
    val page = when {
        done != null -> "review"
        items.isNotEmpty() && !importing && state !is DocReads.State.Running && state !is DocReads.State.Failed -> "saved"
        else -> "import"
    }
    PageTransition(page, depth = { if (it == "review") 1 else 0 }) { p ->
        when (p) {
            "review" -> if (done != null) WarrantyReview(v, items, done,
                onDone = { DocReads.clear(key); importing = false }, onCancel = { DocReads.clear(key) })
            "saved" -> Scaffold(topBar = { TopBar("Warranty", onBack = { nav.safeBack() }) }) { pad ->
                Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (has.goneWarranty) GoneLine { importing = true }
                    AlsoCard(nav, v, "warranty")
                    WarrantySaved(v, items)
                }
            }
            else -> Scaffold(topBar = { TopBar("Warranty", onBack = { if (importing) importing = false else nav.safeBack() }) }) { pad ->
                Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (state !is DocReads.State.Running) AlsoCard(nav, v, "warranty")
                    DocImport(v, "warranty", state, onCancelImport = if (importing && items.isNotEmpty()) ({ importing = false; DocReads.clear(key) }) else null)
                }
            }
        }
    }
}

/** Where the coverages count from: the saved one, else the purchase date of a vehicle bought new. */
private fun startOf(v: Vehicle, items: List<WarrantyItem>): Pair<String?, Int> {
    val first = items.firstOrNull()
    val ins = inServiceDate(v)
    return (first?.start_date ?: ins) to (first?.start_mileage ?: if (ins != null) v.purchase_mileage ?: 0 else 0)
}

@Composable
private fun WarrantySaved(v: Vehicle, items: List<WarrantyItem>) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    val (start, startMi) = startOf(v, items)
    var editing by remember { mutableStateOf(false) }
    val unit = v.mileage_unit
    // Without the in-service date the years can't be counted: ask for it up front (D148).
    if (start == null && items.any { (it.months ?: 0) > 0 }) {
        val x = LocalExtra.current
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(x.warnSoft).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Set the in-service date", fontWeight = FontWeight.Bold)
            Text("Warranties count from the day the vehicle was first sold (its in-service date). Until it's set, coverage is counted by the miles only, and a coverage with years only shows as Unknown.",
                style = MaterialTheme.typography.bodySmall)
            PrimaryButton("Set In-Service Date", "calendar", Modifier.fillMaxWidth()) { editing = true }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(listOfNotNull(if (start != null) "In service ${usDate(start)}" else "In-service date not set",
            v.current_mileage?.let { "${miles(it, unit)} now" }).joinToString(" · "), Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
        TextButton({ editing = true }) { Text(if (start != null) "Change" else "Set the date") }
    }
    items.forEach { CoverageCard(v, it.name, it.months, it.distance?.toLong(), it.unit, it.start_date ?: start, it.start_mileage ?: startMi, it.page) }
    Text("Each coverage counts from the in-service date and mileage, and ends at whichever of its years or miles comes first. Kept up to date as the miles and years go by.",
        style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
    if (editing) StartDialog(v, start, startMi, onClose = { editing = false }) { d, m -> scope.launch { repo.setWarrantyStart(v.id, d, m) }; editing = false }
}

/** One coverage: name, Active/Ended, its term, a bar of how much is left, and when it ends. */
@Composable
private fun CoverageCard(v: Vehicle, name: String, months: Int?, distance: Long?, distUnit: String, start: String?, startMi: Int, page: String,
                         check: (@Composable () -> Unit)? = null) {
    val x = LocalExtra.current
    val unit = v.mileage_unit
    val s = Warranty.status(months, distance, distUnit, start, startMi.toLong(), LocalDate.now().toString(), v.current_mileage?.toLong(), unit)
    SectionCard {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            check?.invoke()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    when (s.state) {
                        "active" -> Pill("Active", x.okSoft, x.ok)
                        "ended" -> Pill("Ended", x.repairSoft, x.repair)
                        else -> Pill("Unknown", MaterialTheme.colorScheme.surfaceVariant, x.muted)
                    }
                }
                Text(Warranty.termText(months, distance, distUnit) + if (page.isNotBlank()) " · p. $page" else "",
                    style = MaterialTheme.typography.bodySmall, color = x.muted)
                // Ended: a full red bar; near the end: orange; otherwise green (D148).
                LinearProgressIndicator(progress = { if (s.state == "ended") 1f else (s.left ?: 0.0).toFloat() },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                    color = when { s.state == "ended" -> x.repair; s.near -> x.warn; s.state == "active" -> x.ok; else -> x.muted },
                    trackColor = MaterialTheme.colorScheme.surfaceVariant)
                val ends = listOfNotNull(s.endsDate?.let { usDate(it) }, s.endsD?.let { "at ${miles(it.toInt(), unit)}" })
                Text(when (s.state) {
                    "active" -> "Ends ${ends.joinToString(" or ")}" + (if (ends.size > 1) ", whichever comes first" else "") +
                        if (s.needsDate) " (by miles; set the in-service date to count the years)" else ""
                    "ended" -> "Ended " + if (s.endedBy == "distance") "at ${miles(s.endsD?.toInt(), unit)}" else usDate(s.endsDate)
                    else -> "Set the in-service date to count it"
                }, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun StartDialog(v: Vehicle, start: String?, startMi: Int, onClose: () -> Unit, onSave: (String?, Int) -> Unit) {
    var date by remember { mutableStateOf(start ?: "") }
    var mi by remember { mutableStateOf(startMi.toString()) }
    AlertDialog(onDismissRequest = onClose, title = { Text("In-Service Date") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Warranties count from the day the vehicle was first sold or put in service, and its mileage then.",
                    style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                DateField("In-service date", date, { date = it }, modelYear = v.year)
                Field("Mileage then (${v.mileage_unit})", mi, { mi = it.filter { c -> c.isDigit() }.take(7) }, numeric = true, thousands = true)
            }
        },
        confirmButton = { TextButton({ onSave(date.takeIf { runCatching { LocalDate.parse(it) }.isSuccess }, mi.toIntOrNull() ?: 0) }) { Text("Save") } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } })
}

/** After reading: the coverages found, each ticked to keep, and the date and mileage they count from. */
@Composable
private fun WarrantyReview(v: Vehicle, have: List<WarrantyItem>, r: DocResult.Warranty, onDone: () -> Unit, onCancel: () -> Unit) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    val (start0, mi0) = startOf(v, have)
    var date by remember { mutableStateOf(start0 ?: "") }
    var mi by remember { mutableStateOf(mi0.toString()) }
    val keep = remember { mutableStateListOf(*Array(r.found.size) { true }) }
    var busy by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler { onCancel() }
    Scaffold(topBar = { TopBar("Warranty", onBack = onCancel) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (r.found.isEmpty()) {
                SectionCard {
                    Text(if (r.readable == 0) "This document has no readable text (it may be a scan of paper pages). Paste the coverage pages instead."
                         else "No warranty coverages with years or miles were found in it. Try the warranty booklet's coverage pages, or paste them.")
                    PrimaryButton("OK", modifier = Modifier.fillMaxWidth(), onClick = onCancel)
                }
                return@Column
            }
            Text("Found ${r.found.size} coverage${if (r.found.size == 1) "" else "s"} · uncheck any that don't apply", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            DateField("In-service date", date, { date = it }, modelYear = v.year, hint = "The day the vehicle was first sold or put in service")
            Field("Mileage then (${v.mileage_unit})", mi, { mi = it.filter { c -> c.isDigit() }.take(7) }, numeric = true, thousands = true)
            val start = date.takeIf { runCatching { LocalDate.parse(it) }.isSuccess }
            r.found.forEachIndexed { i, c: FoundCoverage ->
                Column(Modifier.clip(RoundedCornerShape(18.dp)).clickable { keep[i] = !keep[i] }) {
                    CoverageCard(v, c.name, c.months, c.distance, c.unit, start, mi.toIntOrNull() ?: 0, c.page) {
                        Checkbox(keep[i], { keep[i] = it })
                    }
                }
            }
            val n = keep.count { it }
            PrimaryButton(if (n == 0) "Save Warranty" else "Save $n Coverage${if (n == 1) "" else "s"}", "check", Modifier.fillMaxWidth(), enabled = n > 0 && !busy) {
                busy = true
                scope.launch {
                    repo.saveWarranty(v.id, r.attachmentId, r.found.filterIndexed { i, _ -> keep[i] }, start, mi.toIntOrNull() ?: 0)
                    onDone()
                }
            }
            SecondaryButton("Cancel", modifier = Modifier.fillMaxWidth(), onClick = onCancel)
        }
    }
}
