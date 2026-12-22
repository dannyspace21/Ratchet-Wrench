// PlayScreenshots.kt — the Google Play listing's phone screenshots, rendered from the REAL app screens (Robolectric draws
// them with Android's own graphics code).  Google Play build look, with Pro bought (no PRO tags).  Opt-in:
//   RW_PLAY_SHOTS=1 ./gradlew :app:testDirectDebugUnitTest --tests '*PlayScreenshots*'
// Saves build/play-shots/*.png at 1079 x 1814 (411 x 691 dp, 420 dpi); tools/play_shots_frame.py adds the Android status bar and
// gesture bar to make 1080 x 1920 (9:16), the size Play recommends.  The vehicles and records are sample data.
package com.ratchetwrench.app

import android.content.Context
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import androidx.test.core.app.ApplicationProvider
import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.Job
import com.ratchetwrench.app.data.Part
import com.ratchetwrench.app.data.Reminder
import com.ratchetwrench.app.data.Repository
import com.ratchetwrench.app.data.SecureStore
import com.ratchetwrench.app.data.ShoppingItem
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.data.VehicleRecall
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TestApp::class, qualifiers = "w411dp-h691dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayScreenshots {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val out = File("build/play-shots").also { it.mkdirs() }

    private fun waitFor(text: String) = rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun tap(text: String) {
        waitFor(text)
        rule.onAllNodes(hasText(text, substring = true) and hasClickAction())[0].also { runCatching { it.performScrollTo() } }.performClick()
        rule.waitForIdle()
    }
    private fun shot(name: String) {
        rule.waitForIdle(); Thread.sleep(400); rule.waitForIdle()
        val img = rule.onAllNodes(isRoot())[0].captureToImage().asAndroidBitmap()
        File(out, "$name.png").outputStream().use { img.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun capture() {
        assumeTrue("set RW_PLAY_SHOTS=1 to render the Play listing screenshots", System.getenv("RW_PLAY_SHOTS") == "1")
        com.ratchetwrench.app.ui.Pro.storeForTests = "play"
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        SecureStore(ctx).proUnlocked = true
        val repo = Repository(ctx)
        try {
            tap("Start on this phone"); tap("Skip")
            SecureStore(ctx).vehicleTourPending = false
            runCatching { tap("Sounds Good") }
            waitFor("No vehicles yet")
            val today = LocalDate.now()
            runBlocking {
                val runner = Vehicle(kind = "car", year = 2019, make = "Toyota", model = "4Runner", trim = "TRD Off-Road", nickname = "4Runner", created_at = java.time.Instant.now().minusSeconds(120).toString(),
                    vin = "JTEBU5JR4K5612345", current_mileage = 86450)
                val duc = Vehicle(kind = "motorcycle", year = 2012, make = "Ducati", model = "Monster 696", nickname = "Monster", current_mileage = 15800, created_at = java.time.Instant.now().minusSeconds(60).toString())
                val civic = Vehicle(kind = "car", year = 2017, make = "Honda", model = "Civic", trim = "Si", nickname = "Civic Si", current_mileage = 64120)
                // Illustrated vehicle photos (src/test/resources/play-shots, drawn from the .svg files there) on the 4Runner and the Ducati.
                fun photo(v: Vehicle, res: String): Vehicle {
                    val f = File(ctx.filesDir, "photos/$res").also { it.parentFile!!.mkdirs() }
                    javaClass.getResourceAsStream("/play-shots/$res")!!.use { i -> f.outputStream().use { i.copyTo(it) } }
                    val id = runBlocking { repo.addPhoto(v.id, null, "vehicle_photo", f.absolutePath, "image/jpeg", "Vehicle photo") }
                    return v.copy(photo_attachment_id = id)
                }
                listOf(photo(runner, "suv.jpg"), photo(duc, "moto.jpg"), civic).forEach { repo.saveVehicle(it) }
                // About 6 years of service history for the 4Runner.
                var seed = 11L
                fun rnd(): Double { seed = (seed * 16807) % 2147483647; return seed / 2147483647.0 }
                val plan = listOf(Triple("oil_change", 5000, 7900), Triple("tire_rotation", 5000, 2500), Triple("air_filter", 15000, 3400),
                    Triple("cabin_filter", 15000, 2900), Triple("brake_pads", 40000, 28500), Triple("wipers", 12000, 3800),
                    Triple("coolant", 50000, 16500), Triple("transfer_case_fluid", 30000, 9500), Triple("differential_fluid", 30000, 12000),
                    Triple("battery", 48000, 21900), Triple("tire_replacement", 50000, 118000))
                val start = today.minusYears(6); val mpd = 84000.0 / (6 * 365)
                for ((type, every, cost) in plan) {
                    var m = every.toDouble()
                    while (m < 84000) {
                        val d = start.plusDays((m / mpd).toLong())
                        val diy = type in listOf("oil_change", "air_filter", "cabin_filter", "wipers", "tire_rotation", "battery") && rnd() < 0.75
                        repo.saveEntry(Entry(vehicle_id = runner.id, type_key = type,
                            kind = "maintenance",
                            date = d.toString(), mileage = 1200 + m.toInt() / 10 * 10, cost_cents = (cost * (0.9 + rnd() * 0.3)).toInt(),
                            performed_by = if (diy) "diy" else "shop", shop_name = if (diy) "" else "Summit Toyota"), isNew = true)
                        m += every * (0.92 + rnd() * 0.2)
                    }
                }
                listOf(Triple("water_pump", 74210, 61850), Triple("tpms_sensor", 52880, 18400), Triple("wheel_bearings", 68400, 42700))
                    .forEach { (type, mi, cost) -> repo.saveEntry(Entry(vehicle_id = runner.id, type_key = type, kind = "repair",
                        date = start.plusDays((mi / mpd).toLong()).toString(), mileage = mi, cost_cents = cost, performed_by = "shop", shop_name = "Summit Toyota"), isNew = true) }
                repo.saveReminder(Reminder(vehicle_id = runner.id, type_key = "oil_change", interval_miles = 5000, interval_months = 6, last_done_mileage = 81900, last_done_date = today.minusMonths(5).toString()))
                repo.saveReminder(Reminder(vehicle_id = runner.id, type_key = "tire_rotation", interval_miles = 5000, last_done_mileage = 82100))
                repo.saveReminder(Reminder(vehicle_id = runner.id, type_key = "brake_fluid", interval_months = 36, last_done_date = today.minusMonths(37).toString()))
                repo.saveReminder(Reminder(vehicle_id = runner.id, type_key = "air_filter", interval_miles = 15000, last_done_mileage = 76000))
                repo.saveReminder(Reminder(vehicle_id = runner.id, type_key = "transfer_case_fluid", interval_miles = 30000, last_done_mileage = 61000))
                repo.saveReminder(Reminder(vehicle_id = civic.id, type_key = "oil_change", interval_miles = 7500, last_done_mileage = 63000))
                listOf(Triple("oil_filter", "Oil filter", "04152-YZZA6"), Triple("air_filter", "Engine air filter", "17801-0P051"),
                    Triple("cabin_filter", "Cabin air filter", "87139-YZZ08"), Triple("brake_pads", "Front brake pads", "04465-35290"),
                    Triple("wipers", "Wiper blade, driver", "85222-35090"), Triple("spark_plugs", "Spark plugs (6)", "90919-01247"),
                    Triple("battery", "Battery", "Group 24F, 650 CCA"))
                    .forEach { (k, n, pn) -> repo.savePart(Part(vehicle_id = runner.id, type_key = k, name = n, part_number = pn, brand = "Toyota")) }
                listOf("engine" to "4.0L V6 (1GR-FE)", "drive_type" to "4WD", "transmission" to "5-speed automatic",
                    "oil_type" to "0W-20 full synthetic", "oil_capacity" to "6.6 qt with filter", "coolant_type" to "Toyota Super Long Life (pink)",
                    "transfer_case_fluid_type" to "75W-90 GL-5", "differential_fluid_type" to "75W-85 GL-5",
                    "tire_size_front" to "265/70R17", "tire_pressure_front" to "32 psi", "tire_pressure_rear" to "32 psi",
                    "lug_nut_torque" to "83 lb-ft", "fuel_capacity" to "23 gal", "battery_group" to "24F")
                    .forEach { (k, v) -> repo.saveSpec(runner.id, k, v, "user") }
                fun rc(c: String, comp: String, d: String, summary: String) = VehicleRecall(id = repo.recallId(runner.id, c), vehicle_id = runner.id,
                    campaign = c, component = comp, summary = summary, report_date = d)
                repo.db.recalls().upsert(rc("21V123000", "FUEL SYSTEM, GASOLINE:DELIVERY:FUEL PUMP", "2021-03-02",
                    "The low-pressure fuel pump may stop working, which can cause the engine to stall while driving."))
                repo.addToShoppingList(listOf(ShoppingItem(vehicle_id = runner.id, description = "Engine oil", spec = "0W-20 full synthetic", quantity = 7),
                    ShoppingItem(vehicle_id = runner.id, description = "Oil filter", part_number = "04152-YZZA6"),
                    ShoppingItem(vehicle_id = runner.id, description = "Engine air filter", part_number = "17801-0P051"),
                    ShoppingItem(vehicle_id = civic.id, description = "Wiper blades", spec = "26 in + 16 in"),
                    ShoppingItem(description = "Nitrile gloves", notes = "large")))
                repo.saveJob(Job(vehicle_id = runner.id, title = "Rotate tires", type_key = "tire_rotation", status = "up"))
                repo.saveJob(Job(vehicle_id = runner.id, title = "Replace engine air filter", type_key = "air_filter", status = "parts"))
                repo.saveJob(Job(vehicle_id = civic.id, title = "Replace wiper blades", type_key = "wipers", status = "up"))
            }
            waitFor("4Runner"); Thread.sleep(1500); shot("01-garage")
            runBlocking {   // a job running for the other screens' timer bar (left out of the Garage, where it would cover the second vehicle)
                repo.saveJob(Job(vehicle_id = repo.db.vehicles().all().first { it.model == "4Runner" }.id, title = "Oil change", type_key = "oil_change",
                    status = "in_progress", started_at = java.time.Instant.now().minusSeconds(23 * 60).toString()))
            }
            tap("4Runner"); waitFor("Reminders"); shot("02-reminders")
            tap("History"); waitFor("Summit Toyota"); shot("03-history")
            tap("Metrics"); waitFor("TOTAL SPENT"); shot("04-metrics")
            tap("Sauron"); Thread.sleep(1500); shot("05-sauron")
            tap("Parts"); waitFor("04152-YZZA6"); shot("06-parts")
            tap("Specs"); Thread.sleep(800); shot("07-specs")
            tap("History"); runCatching { tap("Recalls (1)") }; Thread.sleep(800); shot("08-recalls")
            rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }; rule.waitForIdle()
            rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }; rule.waitForIdle()
            tap("Service Board"); waitFor("In progress"); shot("09-board")
            tap("Basket"); waitFor("Engine oil"); shot("10-basket")
        } finally { com.ratchetwrench.app.ui.Pro.storeForTests = null }
    }

    /** Specs > Service Schedule with a maker's schedule read and accepted (the Ford F-150 manual excerpt the tests use). */
    @Test fun schedule() {
        assumeTrue("set RW_PLAY_SHOTS=1 to render the Play listing screenshots", System.getenv("RW_PLAY_SHOTS") == "1")
        com.ratchetwrench.app.ui.Pro.storeForTests = "play"
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        SecureStore(ctx).proUnlocked = true
        val repo = Repository(ctx)
        try {
            tap("Start on this phone"); tap("Skip")
            SecureStore(ctx).vehicleTourPending = false
            runCatching { tap("Sounds Good") }
            waitFor("No vehicles yet")
            val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "server/tests/real_schedule_excerpts.json").isFile }
            fun pagesOf(key: String) = kotlinx.serialization.json.Json.parseToJsonElement(File(root, "server/tests/real_schedule_excerpts.json").readText())
                .let { it as kotlinx.serialization.json.JsonObject }["docs"].let { it as kotlinx.serialization.json.JsonObject }[key]
                .let { it as kotlinx.serialization.json.JsonObject }["pages"].let { it as kotlinx.serialization.json.JsonArray }
                .map { (it as kotlinx.serialization.json.JsonPrimitive).content }
            val pages = pagesOf("ford_f150_2017")
            runBlocking {
                val f150 = Vehicle(kind = "car", year = 2017, make = "Ford", model = "F-150", trim = "XLT", nickname = "F-150", current_mileage = 62400)
                repo.saveVehicle(f150)
                val doc = repo.readScheduleDocument(f150.id, com.ratchetwrench.app.data.ScheduleIntake.Source(pages))
                repo.db.schedule().itemsOf(doc.id).forEach { repo.db.schedule().upsertItem(it.copy(review = "accepted", dirty = true)) }
                repo.saveScheduleSettings(f150.id, answers = "dipstick=no;drivetrain=4wd;fuel=gasoline;region=other;tires=same_size;turbo=no")
                val lex = Vehicle(kind = "car", year = 2022, make = "Lexus", model = "IS 300", trim = "AWD", nickname = "IS 300", current_mileage = 27300)
                repo.saveVehicle(lex)
                val ldoc = repo.readScheduleDocument(lex.id, com.ratchetwrench.app.data.ScheduleIntake.Source(pagesOf("lexus_mms_22is")))
                repo.db.schedule().itemsOf(ldoc.id).forEach { repo.db.schedule().upsertItem(it.copy(review = "accepted", dirty = true)) }
                repo.saveScheduleSettings(lex.id, answers = "dipstick=no;drivetrain=awd;fuel=gasoline;region=other;tires=same_size;turbo=no")
                for ((type, mi) in listOf("oil_change" to 15100, "oil_change" to 20200, "tire_rotation" to 20200, "oil_change" to 25050, "tire_rotation" to 25050))
                    repo.saveEntry(Entry(vehicle_id = lex.id, type_key = type, kind = "maintenance", mileage = mi,
                        date = LocalDate.now().minusDays(((27300 - mi) / 35).toLong()).toString(), cost_cents = 9000, performed_by = "shop"), isNew = true)
                for ((type, mi) in listOf("oil_change" to 52500, "oil_change" to 60100, "tire_rotation" to 60100, "air_filter" to 30200, "brake_inspection" to 45000))
                    repo.saveEntry(Entry(vehicle_id = f150.id, type_key = type, kind = "maintenance", mileage = mi,
                        date = LocalDate.now().minusDays(((62400 - mi) / 40).toLong()).toString(), cost_cents = 6500, performed_by = "diy"), isNew = true)
            }
            tap("F-150"); tap("Specs"); tap("Service Schedule"); Thread.sleep(2000); shot("11-schedule")
            val lists = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange))
            for (k in 1..3) {
                lists[lists.fetchSemanticsNodes().size - 1].performTouchInput { swipeUp(startY = bottom * 0.85f, endY = bottom * 0.35f, durationMillis = 400) }
                rule.waitForIdle(); Thread.sleep(800); shot("11-schedule-down$k")
            }
            repeat(4) { lists[lists.fetchSemanticsNodes().size - 1].performTouchInput { swipeDown(startY = bottom * 0.2f, endY = bottom * 0.9f, durationMillis = 300) } }
            rule.waitForIdle(); tap("Next due"); Thread.sleep(1500); shot("11-schedule-next")
            repeat(3) { rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }; rule.waitForIdle() }
            tap("IS 300"); tap("Specs"); tap("Service Schedule"); Thread.sleep(2000); shot("12-schedule-is")
            val l2 = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange))
            for (k in 1..2) {
                l2[l2.fetchSemanticsNodes().size - 1].performTouchInput { swipeUp(startY = bottom * 0.85f, endY = bottom * 0.35f, durationMillis = 400) }
                rule.waitForIdle(); Thread.sleep(800); shot("12-schedule-is-down$k")
            }
        } finally { com.ratchetwrench.app.ui.Pro.storeForTests = null }
    }

    /** How a locked Pro feature looks in the Play build without Pro (D167): shots 20-*.  Same opt-in. */
    @Test fun locked() {
        assumeTrue("set RW_PLAY_SHOTS=1 to render the Play listing screenshots", System.getenv("RW_PLAY_SHOTS") == "1")
        com.ratchetwrench.app.ui.Pro.storeForTests = "play"
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        SecureStore(ctx).proUnlocked = false
        val repo = Repository(ctx)
        try {
            tap("Start on this phone"); tap("Skip")
            SecureStore(ctx).vehicleTourPending = false
            runCatching { tap("Sounds Good") }
            waitFor("No vehicles yet")
            runBlocking {
                val v = Vehicle(kind = "car", year = 2019, make = "Toyota", model = "4Runner", trim = "TRD Off-Road", nickname = "4Runner", current_mileage = 86450)
                repo.saveVehicle(v)
                listOf(Triple("oil_change", "2026-06-02", 7900), Triple("tire_rotation", "2026-06-02", 2500), Triple("brake_pads", "2025-11-14", 28500),
                    Triple("air_filter", "2025-08-20", 3400)).forEachIndexed { i, (t, d, c) ->
                    repo.saveEntry(Entry(vehicle_id = v.id, type_key = t, kind = "maintenance", date = d, mileage = 86000 - i * 2100, cost_cents = c,
                        performed_by = if (i % 2 == 0) "diy" else "shop"), isNew = true)
                }
            }
            tap("4Runner"); rule.waitForIdle()
            tap("Metrics"); shot("20-metrics-locked")
            rule.onAllNodes(isRoot())[0].performTouchInput { swipeUp() }; shot("20-metrics-locked-down")
            tap("Sauron"); shot("21-sauron-locked")
            tap("Documents"); shot("22-documents-locked")
            tap("Pulse"); shot("27-pulse-coming-soon")
            tap("More"); shot("23-more-report-tag")
            tap("Generate Report"); shot("24-report-pro-page")
            rule.activity.onBackPressedDispatcher.onBackPressed(); rule.waitForIdle()
            tap("History"); tap("Oil change"); shot("25-record-photos-locked")
            rule.activity.onBackPressedDispatcher.onBackPressed(); rule.activity.onBackPressedDispatcher.onBackPressed(); rule.waitForIdle()
            waitFor("4Runner")
            rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("Add vehicle") or hasText("Add vehicle", substring = true))[0].performClick()
            waitFor("Adding a second vehicle"); shot("26-second-vehicle-pro-page")
        } finally { com.ratchetwrench.app.ui.Pro.storeForTests = null }
    }
}
