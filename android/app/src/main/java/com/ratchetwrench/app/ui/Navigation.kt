// Navigation.kt — which screen is shown, and how screens hand results back
// (e.g. the VIN scanner returns the scanned VIN to the vehicle form).
package com.ratchetwrench.app.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.ratchetwrench.app.camera.CaptureScreen
import com.ratchetwrench.app.camera.VinScanScreen
import com.ratchetwrench.app.data.Repository
import com.ratchetwrench.app.ui.screens.EntryDetailScreen
import com.ratchetwrench.app.ui.screens.EntryEditScreen
import com.ratchetwrench.app.ui.screens.GarageScreen
import com.ratchetwrench.app.ui.screens.LoginScreen
import com.ratchetwrench.app.ui.screens.SettingsScreen
import com.ratchetwrench.app.ui.screens.StickerScreen
import com.ratchetwrench.app.ui.screens.VehicleEditScreen
import com.ratchetwrench.app.ui.screens.VehicleScreen
import com.ratchetwrench.app.ui.screens.WelcomeScreen

val LocalRepo = staticCompositionLocalOf<Repository> { error("no repository") }

/** Lets Settings change the theme for the whole app immediately. */
val LocalSetTheme = staticCompositionLocalOf<(String) -> Unit> { {} }

/**
 * Run screen changes (go back / open a screen) on the main thread.  After
 * saving, a coroutine can resume on another thread, and the navigation
 * library throws if it's used off the main thread.
 */
suspend fun onMain(block: () -> Unit) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) { block() }

/** Read a value a child screen handed back, once. */
fun <T> NavHostController.takeResult(key: String): T? =
    currentBackStackEntry?.savedStateHandle?.remove<T>(key)

/** Hand a value back to the previous screen and go back. */
fun NavHostController.returnResult(key: String, value: Any) {
    previousBackStackEntry?.savedStateHandle?.set(key, value)
    popBackStack()
}

@Composable
fun AppRoot() {
    val context = LocalContext.current
    val repo = remember { Repository(context.applicationContext) }
    var theme by remember { mutableStateOf(repo.store.theme) }
    val nav = rememberNavController()
    // First screen: phone-only users and connected users go straight to the
    // garage; a brand-new install shows the welcome choice.  (Installs from
    // before phone-only mode existed are "server" if they have a login.)
    // Decided ONCE per launch (remember): the navigation graph's start screen
    // must not change while the app is running.
    val start = remember {
        when {
            repo.store.mode == "local" -> "garage"
            repo.store.token != null -> { if (repo.store.mode.isEmpty()) repo.store.mode = "server"; "garage" }
            else -> {
                // Brand-new install: nothing is "new" yet, so skip the What's new pop-up.
                repo.store.notesSeenCode = com.ratchetwrench.app.BuildConfig.VERSION_CODE
                // ...and the walkthrough and the new-vehicle tour are shown once (D154).
                repo.store.walkthroughPending = true
                repo.store.vehicleTourPending = true
                repo.store.devNotePending = true   // ...and the "in active development" note in the Garage (D161)
                "welcome"
            }
        }
    }

    // After choosing how to use the app: the walkthrough the first time, the garage otherwise.
    fun afterSetup() {
        if (repo.store.walkthroughPending) nav.navigate("walkthrough?replay=false") { popUpTo(0) }
        else nav.navigate("garage") { popUpTo(0) }
    }

    CompositionLocalProvider(LocalRepo provides repo, LocalSetTheme provides { t: String -> repo.store.theme = t; theme = t }) {
        RatchetTheme(theme) {
            // Text shared from another app ("Share → Ratchet Wrench"): pick the vehicle, then read it.
            val shared by com.ratchetwrench.app.SharedManualText.pending
            androidx.compose.runtime.LaunchedEffect(shared) {
                if (shared != null && repo.store.mode.isNotEmpty()) nav.navigate("share-manual") { launchSingleTop = true }
            }
            val pendingOpen by com.ratchetwrench.app.PendingOpen.route
            androidx.compose.runtime.LaunchedEffect(pendingOpen) {
                val r = pendingOpen
                if (r != null && repo.store.mode.isNotEmpty()) { com.ratchetwrench.app.PendingOpen.route.value = null; nav.navigate(r) { launchSingleTop = true } }
            }
            // The bottom bar (D143, option C) only on the four main screens; inside a vehicle the vehicle has the whole screen.
            val current by nav.currentBackStackEntryAsState()
            val route = current?.destination?.route
            val showBar = route != null && route in TopScreens.ROUTES
            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize()) {
            // Every screen moves the same way: in from the right going forward, back out to the right (Motion.kt).
            NavHost(nav, startDestination = start,
                modifier = androidx.compose.ui.Modifier.weight(1f).then(
                    // the bar below covers the system navigation area, so the screens above it don't leave room for it again
                    if (showBar) androidx.compose.ui.Modifier.consumeWindowInsets(WindowInsets.navigationBars)
                    else androidx.compose.ui.Modifier),
                enterTransition = { Motion.enter(true) }, exitTransition = { Motion.exit(true) },
                popEnterTransition = { Motion.enter(false) }, popExitTransition = { Motion.exit(false) }) {
                page(nav, "welcome") {
                    WelcomeScreen(
                        onPhoneOnly = { repo.store.mode = "local"; afterSetup() },
                        onConnect = { nav.navigate("login") },
                        onRestore = { nav.navigate("restore") },
                    )
                }
                page(nav, "login") {
                    // Hold the scanned QR code in state.  Passing takeResult() straight in gave it for one frame only: the
                    // next frame of the slide-back animation passed null, which cancelled the sign-in before it began, so
                    // the phone never contacted the server and the person had to type the password (D170).
                    val pair = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
                    nav.takeResult<String>("pair")?.let { pair.value = it }
                    LoginScreen(
                        onSignedIn = { theme = repo.store.theme; afterSetup() },
                        onBack = if (nav.previousBackStackEntry != null) ({ nav.safeBack() }) else null,
                        onScanQr = { nav.navigate("scan-pair") },
                        pairPayload = pair.value,
                    )
                }
                page(nav, "scan-pair") {
                    com.ratchetwrench.app.camera.PairScanScreen(onResult = { nav.returnResult("pair", it) }, onCancel = { nav.safeBack() })
                }
                page(nav, "walkthrough?replay={replay}",
                    arguments = listOf(androidx.navigation.navArgument("replay") { type = androidx.navigation.NavType.BoolType; defaultValue = false })) {
                    com.ratchetwrench.app.ui.screens.WalkthroughScreen(nav, it.arguments?.getBoolean("replay") ?: false)
                }
                page(nav, "pro") { com.ratchetwrench.app.ui.screens.ProScreen(nav) }
                page(nav, "vehicle-tour/{id}") { com.ratchetwrench.app.ui.screens.VehicleTourScreen(nav, it.arguments!!.getString("id")!!) }
                page(nav, "setup/{id}?fromTour={fromTour}",
                    arguments = listOf(androidx.navigation.navArgument("fromTour") { type = androidx.navigation.NavType.BoolType; defaultValue = false })) {
                    com.ratchetwrench.app.ui.screens.SetupListScreen(nav, it.arguments!!.getString("id")!!, it.arguments?.getBoolean("fromTour") ?: false)
                }
                page(nav, "garage") { GarageScreen(nav) }
                page(nav, "vehicle/{id}") { VehicleScreen(nav, it.arguments!!.getString("id")!!) }
                page(nav, "crush/{id}") { com.ratchetwrench.app.ui.screens.CrushScreen(nav, it.arguments!!.getString("id")!!) }
                page(nav, "vehicle-edit/{id}") {
                    val id = it.arguments!!.getString("id")!!.takeIf { id -> id != "new" }
                    if (id == null) NewVehicleGate(nav) { VehicleEditScreen(nav, null) } else VehicleEditScreen(nav, id)
                }
                page(nav, "entry-edit/{vehicleId}/{entryId}?type={type}",
                    arguments = listOf(androidx.navigation.navArgument("type") { type = androidx.navigation.NavType.StringType; nullable = true; defaultValue = null })) {
                    EntryEditScreen(nav, it.arguments!!.getString("vehicleId")!!, it.arguments!!.getString("entryId")!!.takeIf { id -> id != "new" },
                        it.arguments!!.getString("type"))
                }
                page(nav, "schedule/{vehicleId}") { com.ratchetwrench.app.ui.ProGate(nav, com.ratchetwrench.app.domain.ProLocks.SCHEDULE) { com.ratchetwrench.app.ui.screens.ScheduleScreen(nav, it.arguments!!.getString("vehicleId")!!) } }
                page(nav, "recall-done/{id}") { com.ratchetwrench.app.ui.screens.RecallDoneScreen(nav, it.arguments!!.getString("id")!!) }
                page(nav, "suggest-feature") { com.ratchetwrench.app.ui.screens.SuggestFeatureScreen(nav) }
                page(nav, "report-bug") { com.ratchetwrench.app.ui.screens.BugReportScreen(nav) }
                page(nav, "shopping") { com.ratchetwrench.app.ui.screens.ShoppingListScreen(nav) }
                page(nav, "shopping-item/new?vehicle={vehicle}") {
                    com.ratchetwrench.app.ui.screens.ShoppingItemScreen(nav, null, it.arguments?.getString("vehicle")?.takeIf { v -> v != "none" })
                }
                page(nav, "shopping-item/{id}") { com.ratchetwrench.app.ui.screens.ShoppingItemScreen(nav, it.arguments!!.getString("id")!!, null) }
                page(nav, "reminder/{id}") { com.ratchetwrench.app.ui.screens.ReminderScreen(nav, it.arguments!!.getString("id")!!) }
                page(nav, "entry/{id}") { EntryDetailScreen(nav, it.arguments!!.getString("id")!!) }
                page(nav, "sticker/{vehicleId}") { StickerScreen(nav, it.arguments!!.getString("vehicleId")!!) }
                page(nav, "report/{vehicleId}") { com.ratchetwrench.app.ui.ProGate(nav, com.ratchetwrench.app.domain.ProLocks.REPORT) { com.ratchetwrench.app.ui.screens.ReportScreen(nav, it.arguments!!.getString("vehicleId")!!) } }
                page(nav, "share-manual") { com.ratchetwrench.app.ui.ProGate(nav, com.ratchetwrench.app.domain.ProLocks.MANUAL) { com.ratchetwrench.app.ui.screens.ShareManualScreen(nav) } }
                page(nav, "carfax/{vehicleId}") { com.ratchetwrench.app.ui.screens.CarfaxScreen(nav, it.arguments!!.getString("vehicleId")!!) }
                page(nav, "warranty/{vehicleId}") { com.ratchetwrench.app.ui.screens.WarrantyScreen(nav, it.arguments!!.getString("vehicleId")!!) }
                page(nav, "manual/{vehicleId}") { com.ratchetwrench.app.ui.ProGate(nav, com.ratchetwrench.app.domain.ProLocks.MANUAL) { com.ratchetwrench.app.ui.screens.ManualScreen(nav, it.arguments!!.getString("vehicleId")!!) } }
                page(nav, "scan-vin") { VinScanScreen(onResult = { vin -> nav.returnResult("vin", vin) }, onCancel = { nav.safeBack() }) }
                page(nav, "capture") { CaptureScreen(onDone = { paths -> nav.returnResult("photos", ArrayList(paths)) }, onCancel = { nav.safeBack() }) }
                page(nav, "codes/{vehicleId}?clear={clear}", arguments = listOf(androidx.navigation.navArgument("clear") { type = androidx.navigation.NavType.LongType; defaultValue = 0L })) {
                    PulseSoonGate(nav) { com.ratchetwrench.app.ui.screens.pulse.TroubleCodesScreen(nav, it.arguments!!.getString("vehicleId")!!, it.arguments?.getLong("clear") ?: 0L) } }
                page(nav, "code/{vehicleId}/{code}") { PulseSoonGate(nav) { com.ratchetwrench.app.ui.screens.pulse.CodeScreen(nav, it.arguments!!.getString("vehicleId")!!, it.arguments!!.getString("code")!!) } }
                page(nav, "leak/{vehicleId}") { PulseSoonGate(nav) { com.ratchetwrench.app.ui.screens.pulse.LeakTestScreen(nav, it.arguments!!.getString("vehicleId")!!) } }
                page(nav, "frodo-reading/{vehicleId}/{key}") { PulseSoonGate(nav) { com.ratchetwrench.app.ui.screens.alpha.FrodoReadingScreen(nav, it.arguments!!.getString("vehicleId")!!, it.arguments!!.getString("key")!!) } }
                // Backup and restore (D158): Back up, Restore, Erase everything.
                page(nav, "backup") { com.ratchetwrench.app.ui.screens.BackupScreen(nav) }
                page(nav, "restore") { com.ratchetwrench.app.ui.screens.RestoreScreen(nav) }
                page(nav, "erase") { com.ratchetwrench.app.ui.screens.EraseScreen(nav) }
                page(nav, "obd-adapter") { PulseSoonGate(nav) { com.ratchetwrench.app.ui.screens.pulse.AdapterScreen(nav) } }
                page(nav, "obd-connection") { PulseSoonGate(nav) { com.ratchetwrench.app.ui.screens.pulse.ConnectionDetailsScreen(nav) } }
                page(nav, "settings") {
                    SettingsScreen(nav, onSignedOut = { nav.navigate("welcome") { popUpTo(0) } })
                }
                // Service Board (D143)
                page(nav, "board") { com.ratchetwrench.app.ui.screens.BoardScreen(nav) }
                page(nav, "job-new") { com.ratchetwrench.app.ui.screens.JobAddScreen(nav) }
                page(nav, "job-log/{key}") { com.ratchetwrench.app.ui.screens.JobLogScreen(nav, it.arguments!!.getString("key")!!) }
            }
            if (showBar) {
                RunBar(nav)
                BottomBar(nav, route!!)
            }
            }
        }
    }
}

/**
 * One screen of the app.  The phone's own Back (button or swipe) does exactly what the arrow does, with the same slide (D188):
 * left to the navigation library, Back runs Android's gesture animation instead, which ended abruptly.  A screen's own
 * BackHandler (steps, unsaved forms) is set up after this one, so it still goes first.
 */
private fun androidx.navigation.NavGraphBuilder.page(nav: NavHostController, route: String,
    arguments: List<androidx.navigation.NamedNavArgument> = emptyList(), content: @Composable (androidx.navigation.NavBackStackEntry) -> Unit) {
    composable(route, arguments) { entry ->
        val current by nav.currentBackStackEntryAsState()
        androidx.activity.compose.BackHandler(current != null && nav.previousBackStackEntry != null) { nav.safeBack() }
        androidx.compose.foundation.text.selection.SelectionContainer { content(entry) }   // any text can be held and copied (CopyText.kt)
    }
}

/**
 * Go back one screen — but never pop the LAST screen (the Garage), which would leave an empty, blank app.  A second quick tap on a Back
 * button that is still on screen while its page slides away used to do exactly that (issue #33).
 */
fun androidx.navigation.NavHostController.safeBack() {
    if (previousBackStackEntry != null) popBackStack()
}

/**
 * Add vehicle in the Google Play build without Pro (D185): the first vehicle is free; with one already in the Garage this
 * is the Pro page instead.  The count is taken once, as the screen opens, so saving the first vehicle never swaps the
 * form for the Pro page under the user's thumb.
 */
@androidx.compose.runtime.Composable
private fun NewVehicleGate(nav: androidx.navigation.NavHostController, content: @androidx.compose.runtime.Composable () -> Unit) {
    val pro = com.ratchetwrench.app.ui.hasPro()
    if (pro) { content(); return }
    val repo = LocalRepo.current
    val count by androidx.compose.runtime.produceState<Int?>(null) { value = repo.db.vehicles().all().size }
    when {
        count == null -> androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize())
        com.ratchetwrench.app.domain.ProLocks.mayAddVehicle(false, count!!) -> content()
        else -> com.ratchetwrench.app.ui.screens.ProScreen(nav, com.ratchetwrench.app.domain.ProLocks.VEHICLES)
    }
}

/** Pulse's own screens in the Google Play build (D186): coming soon, for everyone. */
@androidx.compose.runtime.Composable
private fun PulseSoonGate(nav: androidx.navigation.NavHostController, content: @androidx.compose.runtime.Composable () -> Unit) {
    if (!com.ratchetwrench.app.ui.Pro.pulseSoon) { content(); return }
    androidx.compose.material3.Scaffold(topBar = { com.ratchetwrench.app.ui.TopBar("Pulse", onBack = { nav.safeBack() }) }) { pad ->
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(pad).padding(16.dp)) {
            com.ratchetwrench.app.ui.ComingSoonCard(com.ratchetwrench.app.domain.ProLocks.PULSE)
        }
    }
}
