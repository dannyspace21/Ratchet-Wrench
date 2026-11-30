// CarfaxScreen.kt — Import a Carfax report (Documents → Import Carfax on the web app).
//
// Reading a Carfax PDF needs the text AND where it sits on the page, which is
// done by your computer (Ratchet Wrench's sandboxed PDF reader).  So here:
//   1. choose the Carfax PDF on this phone,
//   2. it goes to YOUR computer only, which proposes the service records,
//   3. you review every record (nothing is saved until you press Save),
//   4. the approved records are saved there and synced back to this phone.
// Away from home / computer off: the screen says so — nothing is lost, and the
// import can be done later.  (The phone can't read Carfax's two-column layout by itself.)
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
import com.ratchetwrench.app.data.Api
import com.ratchetwrench.app.data.JsonFormat
import com.ratchetwrench.app.domain.Catalog
import com.ratchetwrench.app.sync.SyncEngine
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.SectionCard
import com.ratchetwrench.app.ui.TopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/** One proposed service record on the review screen. */
class CarfaxRow(val raw: JsonObject) {
    val date = raw["date"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val mileage = raw["mileage"]?.jsonPrimitive?.intOrNull
    val typeKey = raw["type_key"]?.jsonPrimitive?.contentOrNull ?: "custom"
    val description = raw["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val shop = raw["shop_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val duplicate = raw["duplicate"]?.jsonPrimitive?.booleanOrNull == true
    var keep by mutableStateOf((raw["suggested"]?.jsonPrimitive?.booleanOrNull ?: true) && !duplicate)

    /** The record as the server's /carfax/apply expects it (only the fields it knows). */
    fun toApply(): JsonObject = JsonObject(raw.filterKeys { it in APPLY_FIELDS })

    companion object {
        val APPLY_FIELDS = setOf("date", "mileage", "type_key", "custom_type", "kind", "description", "shop_name", "performed_by", "notes", "cost_cents")

        /** The server's /carfax/parse answer -> rows. */
        fun parse(body: String): List<CarfaxRow> =
            (JsonFormat.parseToJsonElement(body).jsonObject["entries"] as? JsonArray).orEmpty().map { CarfaxRow((it as JsonElement).jsonObject) }
    }
}

@Composable
fun CarfaxScreen(nav: NavHostController, vehicleId: String) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val server = repo.store.mode == "server"
    val vehicle by repo.db.vehicles().observe(vehicleId).collectAsState(initial = null)
    val unit = vehicle?.mileage_unit ?: "mi"
    val rows = remember { mutableStateListOf<CarfaxRow>() }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var updateOdometer by remember { mutableStateOf(true) }
    var updateReminders by remember { mutableStateOf(true) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true; status = "Sending the report to your computer to be read…"
        scope.launch {
            var file: File? = null
            try {
                file = withContext(Dispatchers.IO) {
                    File(ctx.cacheDir, "carfax-upload.pdf").also { out -> ctx.contentResolver.openInputStream(uri)!!.use { i -> out.outputStream().use { i.copyTo(it) } } }
                }
                val body = withContext(Dispatchers.IO) { Api(repo.store).postForm("/api/vehicles/$vehicleId/carfax/parse", emptyList(), file) }
                rows.clear(); rows.addAll(CarfaxRow.parse(body))
                status = if (rows.isEmpty()) "No service records were found in this PDF." else null
            } catch (e: Exception) {
                status = "Couldn't read the report: " + (if (e is java.io.IOException && e !is com.ratchetwrench.app.data.ApiException)
                    "your computer isn't reachable right now. Try again at home with the computer on." else e.message)
            } finally { file?.delete(); busy = false }
        }
    }

    Scaffold(topBar = { TopBar("Import Carfax", onBack = { nav.safeBack() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Pick your Carfax report (PDF). Your computer reads it and proposes the service records; you check each one before anything is saved.",
                color = LocalExtra.current.muted)
            if (!server) {
                SectionCard {
                    Text("Needs your computer", fontWeight = FontWeight.SemiBold)
                    Text("Carfax reports are read by Ratchet Wrench on your computer (they have two columns that need its PDF reader). Connect this phone to your computer in Settings, or use the web or desktop app: Documents → Import Carfax. The records then sync to this phone.",
                        color = LocalExtra.current.muted)
                }
            } else if (rows.isEmpty()) {
                SectionCard {
                    PrimaryButton("Choose Carfax PDF…", "upload", Modifier.fillMaxWidth(), enabled = !busy) { pick.launch(arrayOf("application/pdf")) }
                    Text("The file goes only to your own computer and is kept with the vehicle's documents.", style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
                }
            }
            status?.let { Text(it, color = LocalExtra.current.muted) }
            if (rows.isNotEmpty()) {
                Text("${rows.size} records found — untick anything you don't want", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                rows.forEach { r ->
                    SectionCard {
                        Row(Modifier.fillMaxWidth().clickable { r.keep = !r.keep }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(r.keep, { r.keep = it })
                            Column(Modifier.weight(1f)) {
                                Text(Catalog.typeLabel(ctx, r.typeKey) + " — " + r.description, fontWeight = FontWeight.SemiBold)
                                Text(listOfNotNull(r.date, r.mileage?.let { "%,d $unit".format(it) },
                                    r.shop.ifBlank { null }, if (r.duplicate) "already in your history" else null).joinToString(" · "),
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
                PrimaryButton("Save selected", "check", Modifier.fillMaxWidth(), enabled = !busy && rows.any { it.keep }) {
                    busy = true; status = "Saving…"
                    scope.launch {
                        try {
                            val body = JsonObject(mapOf("entries" to JsonArray(rows.filter { it.keep }.map { it.toApply() }),
                                "update_odometer" to JsonPrimitive(updateOdometer), "update_reminders" to JsonPrimitive(updateReminders)))
                            withContext(Dispatchers.IO) { Api(repo.store).send("POST", "/api/vehicles/$vehicleId/carfax/apply", body) }
                            // Bring the new records to this phone right away (if that fails, the next sync will).
                            runCatching { withContext(Dispatchers.IO) { SyncEngine(ctx).run() } }
                            nav.safeBack()
                        } catch (e: Exception) { status = "Couldn't save: ${e.message}"; busy = false }
                    }
                }
                SecondaryButton("Cancel", modifier = Modifier.fillMaxWidth()) { nav.safeBack() }
            }
        }
    }
}
