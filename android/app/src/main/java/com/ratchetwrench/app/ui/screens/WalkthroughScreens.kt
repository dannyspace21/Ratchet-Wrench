// WalkthroughScreens.kt — the first-launch walkthrough (A), the new-vehicle tour (D) and the setup list (D154).
// The words are in domain/Walkthrough.kt (same as docs/walkthrough/text.js).  Pictures are drawn app screens in
// res/drawable-nodpi/walk_*_l / _d (made by docs/walkthrough/build_app_assets.cjs).  Everything is on this phone: no server needed.
package com.ratchetwrench.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.R
import com.ratchetwrench.app.domain.Walkthrough
import com.ratchetwrench.app.sync.ReminderWorker
import com.ratchetwrench.app.ui.AppLogo
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.Motion
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.TopBar
import com.ratchetwrench.app.ui.UiIcon
import com.ratchetwrench.app.ui.safeBack

private val BRAND = Color(0xFFEA580C)

/** The picture for one screen, light or dark.  [name]: garage, board, basket, reminders, parts, history, metrics, specs, documents, more. */
private fun pic(name: String, dark: Boolean): Int = when (name) {
    "garage" -> if (dark) R.drawable.walk_garage_d else R.drawable.walk_garage_l
    "board" -> if (dark) R.drawable.walk_board_d else R.drawable.walk_board_l
    "basket" -> if (dark) R.drawable.walk_basket_d else R.drawable.walk_basket_l
    "reminders" -> if (dark) R.drawable.walk_reminders_d else R.drawable.walk_reminders_l
    "parts" -> if (dark) R.drawable.walk_parts_d else R.drawable.walk_parts_l
    "history" -> if (dark) R.drawable.walk_history_d else R.drawable.walk_history_l
    "metrics" -> if (dark) R.drawable.walk_metrics_d else R.drawable.walk_metrics_l
    "specs" -> if (dark) R.drawable.walk_specs_d else R.drawable.walk_specs_l
    "documents" -> if (dark) R.drawable.walk_documents_d else R.drawable.walk_documents_l
    else -> if (dark) R.drawable.walk_more_d else R.drawable.walk_more_l
}

@Composable
private fun isDark() = MaterialTheme.colorScheme.background.luminance() < 0.5f

/** A drawn phone screen, 1:2, with an optional orange ring ([x, y, w, h] as fractions of the picture). */
@Composable
private fun PhonePicture(name: String, description: String, ring: FloatArray? = null, modifier: Modifier = Modifier) {
    val dark = isDark()
    Box(modifier.clip(RoundedCornerShape(18.dp)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(18.dp))) {
        Image(painterResource(pic(name, dark)), contentDescription = description, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        if (ring != null) Canvas(Modifier.fillMaxSize()) {
            val pad = 3.dp.toPx()
            drawRoundRect(BRAND, Offset(ring[0] * size.width - pad, ring[1] * size.height - pad),
                Size(ring[2] * size.width + 2 * pad, ring[3] * size.height + 2 * pad), CornerRadius(10.dp.toPx()), style = Stroke(3.dp.toPx()))
        }
    }
}

@Composable
private fun Dots(count: Int, at: Int) {
    Row(Modifier.semantics { contentDescription = "Step ${at + 1} of $count" }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(count) { i -> Box(Modifier.size(if (i == at) 9.dp else 7.dp).clip(CircleShape).background(if (i == at) BRAND else MaterialTheme.colorScheme.outline)) }
    }
}

// =====================================================================================================================
// First launch (A)
// =====================================================================================================================

/** Seven cards: a welcome, one card for each area, and a last card that leads into adding the first vehicle. */
@Composable
fun WalkthroughScreen(nav: NavHostController, replay: Boolean) {
    val repo = LocalRepo.current
    var page by rememberSaveable { mutableIntStateOf(0) }
    val ctx = LocalContext.current
    // The Google Play build has a Pro page between the area cards and the last card (D160).
    val play = com.ratchetwrench.app.ui.Pro.isPlay
    val owned = com.ratchetwrench.app.ui.hasPro()
    val proPage = if (play) 6 else -1
    val last = if (play) 7 else 6
    fun finish(addVehicle: Boolean) {
        repo.store.walkthroughPending = false
        if (replay) {
            nav.safeBack()
            if (addVehicle) nav.navigate("vehicle-edit/new")
        } else {
            nav.navigate("garage") { popUpTo(0) }
            if (addVehicle) nav.navigate("vehicle-edit/new")
        }
    }
    BackHandler { if (page > 0) page-- else finish(false) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (page < last) TextButton({ finish(false) }) { Text("Skip") } else Spacer(Modifier.height(48.dp))
            }
            AnimatedContent(page, Modifier.weight(1f), transitionSpec = { Motion.page(targetState >= initialState) }, label = "walk") { p ->
                if (p == proPage) com.ratchetwrench.app.ui.ProPage(owned) else WalkCard(if (p == last) 6 else p)
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.Center) { Dots(last + 1, page) }
            if (page == proPage && !owned) {
                ProBuyButtons(restore = false) { page++ }
            } else if (page < last) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (page > 0) SecondaryButton("Back", null, Modifier.weight(1f)) { page-- }
                    PrimaryButton(if (page == 0) "Let’s go" else "Next", null, Modifier.weight(1f)) { page++ }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PrimaryButton("Add vehicle", "plus", Modifier.fillMaxWidth()) { finish(true) }
                    TextButton({ finish(false) }, Modifier.fillMaxWidth()) { Text(Walkthrough.LOOK_AROUND) }
                }
            }
        }
    }
}

@Composable
private fun WalkCard(p: Int) {
    when (p) {
        0 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
            Box(Modifier.size(112.dp).clip(RoundedCornerShape(26.dp)).background(Color.White).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(26.dp)),
                contentAlignment = Alignment.Center) { AppLogo(88.dp) }
            Text(Walkthrough.WELCOME_TITLE, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(Walkthrough.WELCOME_TAG, color = LocalExtra.current.muted, textAlign = TextAlign.Center)
            Image(painterResource(R.drawable.walk_car), null, Modifier.fillMaxWidth().heightIn(max = 150.dp))
            Text(Walkthrough.welcome.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(Walkthrough.welcome.text, textAlign = TextAlign.Center)
        }
        in 1..5 -> {
            val card = Walkthrough.cards[p - 1]
            val name = listOf("garage", "reminders", "board", "basket", "metrics")[p - 1]
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(0.46f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    PhonePicture(name, "Picture of the ${card.title} screen", modifier = Modifier.fillMaxHeight().aspectRatio(0.5f))
                }
                Column(Modifier.weight(0.54f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.ratchetwrench.app.ui.TaggedText(card.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    com.ratchetwrench.app.ui.TaggedText(card.text)
                }
            }
        }
        else -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(0.42f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(18.dp)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Image(painterResource(R.drawable.walk_truck), null, Modifier.fillMaxWidth().heightIn(max = 130.dp).padding(horizontal = 16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(34.dp).clip(CircleShape).background(BRAND), contentAlignment = Alignment.Center) { UiIcon("camera", Modifier.size(18.dp), Color.White) }
                        Text(Walkthrough.FINAL_ART, fontWeight = FontWeight.Bold)
                    }
                    Text(Walkthrough.FINAL_ART_SUB, color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                }
            }
            Column(Modifier.weight(0.58f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(Walkthrough.final.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                com.ratchetwrench.app.ui.TaggedText(Walkthrough.final.text)
            }
        }
    }
}

// =====================================================================================================================
// New vehicle (D): a tour of the tabs
// =====================================================================================================================

/** Ring around the current tab, as fractions of the 360×720 picture: x, y, w, h. */
private val RINGS: List<FloatArray?> = listOf(
    null,
    floatArrayOf(0.0167f, 0.1272f, 0.2787f, 0.0637f),   // Reminders
    floatArrayOf(0.2954f, 0.1272f, 0.1758f, 0.0637f),   // Parts
    floatArrayOf(0.1924f, 0.1272f, 0.2143f, 0.0637f),   // History
    floatArrayOf(0.2309f, 0.1272f, 0.4317f, 0.0637f),   // Metrics and Sauron (the two are for metrics)
    floatArrayOf(0.1979f, 0.1272f, 0.1944f, 0.0637f),   // Specs
    floatArrayOf(0.3923f, 0.1272f, 0.2926f, 0.0637f),   // Documents
    floatArrayOf(0.6849f, 0.1272f, 0.1749f, 0.0637f),   // More
)
private val TOUR_PICS = listOf("reminders", "reminders", "parts", "history", "metrics", "specs", "documents", "more")

/** Eight steps over drawn pictures of the vehicle's tabs; the last step (and Skip) leads to the setup list. */
@Composable
fun VehicleTourScreen(nav: NavHostController, vehicleId: String) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    val last = Walkthrough.tour.size - 1
    fun toList() { nav.navigate("setup/$vehicleId?fromTour=true") { popUpTo("vehicle-tour/{id}") { inclusive = true } } }
    BackHandler { if (step > 0) step-- else toList() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Step ${step + 1} of ${last + 1}", color = LocalExtra.current.muted, modifier = Modifier.weight(1f))
                TextButton({ toList() }) { Text("Skip") }
            }
            AnimatedContent(step, Modifier.weight(1f), transitionSpec = { Motion.page(targetState >= initialState) }, label = "tour") { s ->
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(0.5f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        PhonePicture(TOUR_PICS[s], "Picture of the vehicle page: ${com.ratchetwrench.app.domain.ProText.plain(Walkthrough.tour[s].title, false)}", RINGS[s], Modifier.fillMaxHeight().aspectRatio(0.5f))
                    }
                    Column(Modifier.weight(0.5f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        com.ratchetwrench.app.ui.TaggedText(Walkthrough.tour[s].title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        com.ratchetwrench.app.ui.TaggedText(Walkthrough.tour[s].text)
                    }
                }
            }
            if (step == last && com.ratchetwrench.app.ui.showProTags())
                TextButton({ nav.navigate("pro") }, Modifier.fillMaxWidth()) { Text(Walkthrough.PRO_SEE) }
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (step > 0) SecondaryButton("Back", null, Modifier.weight(1f)) { step-- }
                PrimaryButton(if (step == last) "Set up my vehicle" else "Next", null, Modifier.weight(1f)) { if (step == last) toList() else step++ }
            }
        }
    }
}

// =====================================================================================================================
// The setup list (D): in More, with progress
// =====================================================================================================================

/** The setup list asks the vehicle page to show a tab or the mileage box; the vehicle page reads this and clears it. */
object VehicleTabRequest {
    var tab by mutableStateOf<String?>(null)
    var mileage by mutableStateOf(false)
    /** History, on this kind of record ("diagnostics"). */
    var kind by mutableStateOf<String?>(null)
}

/** Bumped when a hand-ticked row changes, so every screen showing the progress updates. */
private object SetupTicks { var version by mutableIntStateOf(0) }

class SetupState(val done: Set<String>, val auto: Set<String>, /** Leaves the OBD-II item out. */ val play: Boolean, val pro: Boolean, val toggle: (String) -> Unit) {
    val count: Int get() = Walkthrough.doneCount(done, play, pro)
    val total: Int get() = Walkthrough.counted(play, pro).size
    /** A Pro item someone without Pro sees: tagged, opens the Pro page, not counted. */
    fun locked(item: Walkthrough.Item): Boolean = item.pro && !pro
}

/** What is done for one vehicle: found from its records, plus rows ticked by hand. */
@Composable
fun rememberSetupState(v: com.ratchetwrench.app.data.Vehicle): SetupState {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val entries by repo.db.entries().observeFor(v.id).collectAsState(initial = emptyList())
    val parts by repo.db.parts().observeFor(v.id).collectAsState(initial = emptyList())
    val imp = rememberImported(v.id)
    val ticks = remember(v.id, SetupTicks.version) { repo.store.setupTicks(v.id) }
    val auto = buildSet {
        if (v.vin.isNotBlank()) add("vin")
        if (imp.manual != null) add("manual")
        if (imp.schedule) add("schedule")
        if (imp.warranty) add("warranty")
        if (entries.any { it.source == "carfax" && it.deleted_at == null }) add("carfax")
        if ((v.current_mileage ?: 0) > 0) add("mileage")
        if (entries.any { it.source == "manual" && it.deleted_at == null }) add("service")
        if (parts.any { it.deleted_at == null }) add("part")
        if (ReminderWorker.canNotify(ctx)) add("notifications")
        if (repo.store.obdAddress.isNotEmpty()) add("obd")
    }
    // No OBD-II adapter on the list in the Play build, or for a motorcycle (D194).
    return SetupState(auto + ticks, auto, com.ratchetwrench.app.ui.Pro.isPlay || v.kind == "motorcycle", com.ratchetwrench.app.ui.hasPro()) { key ->
        val now = repo.store.setupTicks(v.id)
        repo.store.setSetupTicks(v.id, if (key in now) now - key else now + key)
        SetupTicks.version++
    }
}

@Composable
fun SetupListScreen(nav: NavHostController, vehicleId: String, fromTour: Boolean) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val vehicle by repo.db.vehicles().observe(vehicleId).collectAsState(initial = null)
    val v = vehicle ?: return
    val st = rememberSetupState(v)
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    fun later() {
        if (fromTour) nav.previousBackStackEntry?.savedStateHandle?.set("setupNote", true)
        nav.safeBack()
    }
    fun jump(tab: String? = null, mileage: Boolean = false) { VehicleTabRequest.tab = tab; VehicleTabRequest.mileage = mileage; nav.safeBack() }
    fun doIt(key: String) = when (key) {
        "vin" -> nav.navigate("vehicle-edit/$vehicleId")
        "manual" -> jump("Specs")
        "carfax" -> nav.navigate("carfax/$vehicleId")
        "schedule" -> nav.navigate("schedule/$vehicleId")
        "warranty" -> nav.navigate("warranty/$vehicleId")
        "mileage" -> jump(mileage = true)
        "service" -> nav.navigate("entry-edit/$vehicleId/new")
        "reminder" -> jump("Reminders")
        "part" -> jump("Parts")
        "notifications" -> nav.navigate("settings")
        else -> nav.navigate("obd-adapter")
    }
    BackHandler { later() }
    Scaffold(topBar = { TopBar(Walkthrough.LIST_TITLE, onBack = { later() }) },
        // Always in reach (not at the end of the list): after the tour the list can wait.
        bottomBar = { if (fromTour) Surface(color = MaterialTheme.colorScheme.background, shadowElevation = 8.dp) {
            PrimaryButton("I’ll do it later", null, Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)) { later() }
        } }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        Image(painterResource(R.drawable.walk_car), null, Modifier.weight(1f).heightIn(max = 70.dp))
                        Image(painterResource(R.drawable.walk_truck), null, Modifier.weight(1f).heightIn(max = 70.dp))
                        Image(painterResource(R.drawable.walk_bike), null, Modifier.weight(1f).heightIn(max = 70.dp))
                    }
                    Text("${st.count} of ${st.total} done", fontWeight = FontWeight.Bold)
                    LinearProgressIndicator(progress = { st.count.toFloat() / st.total }, Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)), color = BRAND)
                }
            }
            Walkthrough.groups.forEach { g ->
                item(key = "g-" + g.title) {
                    Column(Modifier.padding(top = 8.dp)) {
                        Text(g.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(g.sub, color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
                g.items.filter { i -> i in Walkthrough.itemsFor(st.play) }.forEach { it ->
                    item(key = it.key) {
                        val done = it.key in st.done
                        androidx.compose.material3.OutlinedCard(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(),
                            colors = androidx.compose.material3.CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                            Column(Modifier.fillMaxWidth()) {
                                Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open == it.key) "Close" else "Open") { open = if (open == it.key) null else it.key }.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Box(Modifier.size(28.dp).clip(CircleShape).background(if (done) BRAND else Color.Transparent)
                                        .border(2.dp, if (done) BRAND else MaterialTheme.colorScheme.outline, CircleShape)
                                        .semantics { contentDescription = if (done) "Done" else "Not done yet" }, contentAlignment = Alignment.Center) {
                                        if (done) UiIcon("check", Modifier.size(16.dp), Color.White)
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(it.title, Modifier.weight(1f, fill = false), fontWeight = FontWeight.SemiBold)
                                            if (st.locked(it)) com.ratchetwrench.app.ui.ProTag()
                                        }
                                        Text(it.sub, color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                                    }
                                    UiIcon(if (open == it.key) "chevron_down" else "chevron_right", Modifier.size(20.dp), LocalExtra.current.muted)
                                }
                                AnimatedVisibility(open == it.key) {
                                    Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(it.more, style = MaterialTheme.typography.bodyMedium)
                                        Text(it.where, color = BRAND, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (st.locked(it)) PrimaryButton(Walkthrough.PRO_SEE, null, Modifier.weight(1f)) { nav.navigate("pro") }
                                            else if (!done) PrimaryButton("Do this now", null, Modifier.weight(1f)) { doIt(it.key) }
                                            if (it.key !in st.auto && !st.locked(it)) SecondaryButton(if (it.key in st.done) "Not done" else "Mark done", null, Modifier.weight(1f)) { st.toggle(it.key) }
                                        }
                                        it.link?.let { url -> SecondaryButton("Open carfax.com", "external", Modifier.fillMaxWidth()) { openLink(ctx, url) } }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// =====================================================================================================================
// Settings → Help: see the walkthrough again, or open the setup list
// =====================================================================================================================

@Composable
fun HelpCard(nav: NavHostController) {
    val repo = LocalRepo.current
    val vehicles by repo.db.vehicles().observeAll().collectAsState(initial = emptyList())
    var message by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    com.ratchetwrench.app.ui.SectionCard {
        Text("Help", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        SupportRow("lightbulb", "Show walkthrough again", "A quick look around the app.") { nav.navigate("walkthrough?replay=true") }
        androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        SupportRow("checklist", "Getting started", "The list for setting up a vehicle.") {
            when (vehicles.size) {
                0 -> message = "Add a vehicle first."
                1 -> nav.navigate("setup/${vehicles[0].id}")
                else -> picking = true
            }
        }
        message?.let { Text(it, color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall) }
    }
    if (picking) androidx.compose.material3.AlertDialog(onDismissRequest = { picking = false }, title = { Text("Which vehicle?") },
        text = { Column { vehicles.forEach { veh -> TextButton({ picking = false; nav.navigate("setup/${veh.id}") }, Modifier.fillMaxWidth()) { Text(veh.displayName()) } } } },
        confirmButton = {}, dismissButton = { TextButton({ picking = false }) { Text("Cancel") } })
}


// =====================================================================================================================
// The Pro page on its own (Google Play build): from the tour's "See what Pro adds" and the setup list's Pro items
// =====================================================================================================================

@Composable
fun ProScreen(nav: NavHostController, locked: String? = null) {
    val owned = com.ratchetwrench.app.ui.hasPro()
    Scaffold(topBar = { TopBar(Walkthrough.PRO_TITLE, onBack = { nav.safeBack() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 20.dp, vertical = 8.dp).navigationBarsPadding()) {
            com.ratchetwrench.app.ui.ProPage(owned, Modifier.weight(1f), locked)
            if (!owned) ProBuyButtons(restore = true, modifier = Modifier.padding(top = 10.dp)) { nav.safeBack() }
        }
    }
}

/**
 * Unlock Pro (Google Play's own payment sheet), Maybe later, and on the Pro screen Restore purchase (D165).
 * While Play works it shows the wrench loader; a pending payment or a problem is a line of text, never a crash.
 */
@Composable
fun ProBuyButtons(restore: Boolean, modifier: Modifier = Modifier, later: () -> Unit) {
    val ctx = LocalContext.current
    val status by com.ratchetwrench.app.ui.Pro.status.collectAsState()
    DisposableEffect(Unit) { onDispose { if (com.ratchetwrench.app.ui.Pro.status.value !is com.ratchetwrench.app.ui.Pro.Status.Pending) com.ratchetwrench.app.ui.Pro.status.value = com.ratchetwrench.app.ui.Pro.Status.Idle } }
    val working = status == com.ratchetwrench.app.ui.Pro.Status.Working
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (val s = status) {
            com.ratchetwrench.app.ui.Pro.Status.Working -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { com.ratchetwrench.app.ui.WrenchLoader(size = 56.dp) }
            com.ratchetwrench.app.ui.Pro.Status.Pending -> Text(com.ratchetwrench.app.domain.ProPurchase.PENDING_TEXT, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            is com.ratchetwrench.app.ui.Pro.Status.Message -> Text(s.text, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            com.ratchetwrench.app.ui.Pro.Status.Idle -> Unit
        }
        PrimaryButton(Walkthrough.PRO_BUY, null, Modifier.fillMaxWidth()) {
            if (working) return@PrimaryButton
            val activity = ctx.findActivity()
            if (!com.ratchetwrench.app.ProBilling.AVAILABLE || activity == null)
                com.ratchetwrench.app.ui.Pro.status.value = com.ratchetwrench.app.ui.Pro.Status.Message(com.ratchetwrench.app.domain.ProPurchase.NO_PLAY)
            else com.ratchetwrench.app.ProBilling.buy(activity)
        }
        TextButton(later, Modifier.fillMaxWidth()) { Text(Walkthrough.PRO_LATER) }
        if (restore) TextButton({ if (!working) com.ratchetwrench.app.ProBilling.refresh(ctx, tell = true) }, Modifier.fillMaxWidth()) {
            Text(com.ratchetwrench.app.domain.ProPurchase.RESTORE)
        }
        Text(Walkthrough.PRO_PAYMENT, Modifier.fillMaxWidth(), color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
    }
}

private tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}
