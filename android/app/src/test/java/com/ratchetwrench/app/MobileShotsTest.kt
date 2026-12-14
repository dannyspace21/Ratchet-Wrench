// MobileShotsTest.kt — screenshots of the real phone screens with a realistic made-up history, for the
// mobile review (issue #85).  Skipped in normal runs; run with RW_SHOTS=<folder> to write the PNGs there.
package com.ratchetwrench.app

import android.content.Context
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import com.ratchetwrench.app.data.AppDatabase
import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.Part
import com.ratchetwrench.app.data.Reminder
import com.ratchetwrench.app.data.Spec
import kotlinx.coroutines.runBlocking
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TestApp::class, qualifiers = "w393dp-h852dp-xxhdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class MobileShotsTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val out: String? = System.getenv("RW_SHOTS")

    private fun wait(text: String) = rule.waitUntil(15_000) {
        rule.onAllNodes(hasText(text, substring = true) or hasContentDescription(text)).fetchSemanticsNodes().isNotEmpty()
    }
    private fun click(text: String) {
        wait(text)
        val n = rule.onAllNodes(hasText(text) or hasContentDescription(text))[0]
        runCatching { n.performScrollTo() }
        n.performClick(); rule.waitForIdle()
    }
    private fun shot(name: String, scrolls: Int = 0) {
        rule.waitForIdle(); Thread.sleep(300); rule.waitForIdle()
        save(name)
        for (i in 1..scrolls) {
            runCatching { rule.onAllNodes(isRoot())[0].performTouchInput { swipeUp(startY = bottom * 0.85f, endY = bottom * 0.15f) } }
            rule.waitForIdle(); save("$name-${i + 1}")
        }
    }
    private fun save(name: String) {
        val bmp = rule.onAllNodes(isRoot())[0].captureToImage().asAndroidBitmap()
        File(out!!, "$name.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun phoneScreens() {
        Assume.assumeTrue(out != null)
        click("Start on this phone"); click("Skip"); com.ratchetwrench.app.data.SecureStore(ApplicationProvider.getApplicationContext()).vehicleTourPending = false; wait("No vehicles yet"); shot("p00-garage-empty")
        click("Add vehicle"); wait("Save vehicle"); shot("p01-add-vehicle")
        rule.onAllNodes(hasText("Make") and hasSetTextAction())[0].performTextInput("Lexus")
        rule.onAllNodes(hasText("Model") and hasSetTextAction())[0].performTextInput("RC 350")
        rule.onAllNodes(hasText("Year") and hasSetTextAction())[0].performTextInput("2015")
        rule.onAllNodes(hasText("Current mileage") and hasSetTextAction())[0].performTextInput("48210")
        click("Save vehicle"); wait("Add Service")
        // A realistic made-up history: three years of records, reminders, parts and specs.
        val db = AppDatabase.get(ApplicationProvider.getApplicationContext<Context>())
        runBlocking {
            val v = db.vehicles().all().first()
            val rows = listOf(
                Triple("maintenance", "oil_change", Triple("2023-01-10", 40000, 4599)), Triple("maintenance", "tire_rotation", Triple("2023-03-02", 41200, 2500)),
                Triple("maintenance", "oil_change", Triple("2023-07-12", 43100, 4899)), Triple("repair", "brake_pads", Triple("2023-10-03", 44000, 61240)),
                Triple("inspection", "inspection", Triple("2024-01-05", 44800, 3500)), Triple("maintenance", "engine_air_filter", Triple("2024-02-11", 45100, 2899)),
                Triple("maintenance", "oil_change", Triple("2024-03-01", 45600, null)), Triple("expense", "registration", Triple("2024-05-15", null, 9000)),
                Triple("repair", "battery", Triple("2024-08-20", 46700, 18999)), Triple("maintenance", "oil_change", Triple("2024-09-01", 47000, 5100)),
                Triple("maintenance", "cabin_air_filter", Triple("2025-02-03", 47600, 2199)), Triple("maintenance", "oil_change", Triple("2025-06-14", 48200, 5299)),
            )
            for ((kind, type, d) in rows) db.entries().upsert(Entry(vehicle_id = v.id, kind = kind, type_key = type, date = d.first, mileage = d.second,
                cost_cents = d.third, performed_by = if (kind == "repair") "shop" else "diy", shop_name = if (kind == "repair") "Corner Garage" else "",
                description = if (type == "brake_pads") "Front pads and rotors resurfaced" else ""))
            db.reminders().upsert(Reminder(vehicle_id = v.id, type_key = "oil_change", title = "Oil change", interval_miles = 5000, interval_months = 6, last_done_date = "2025-06-14", last_done_mileage = 48200))
            db.reminders().upsert(Reminder(vehicle_id = v.id, type_key = "tire_rotation", title = "Tire rotation", interval_miles = 7500, interval_months = 12, last_done_date = "2023-03-02", last_done_mileage = 41200))
            db.reminders().upsert(Reminder(vehicle_id = v.id, type_key = "brake_fluid", title = "Brake fluid flush", interval_months = 36, last_done_date = "2022-11-01"))
            db.parts().upsert(Part(vehicle_id = v.id, type_key = "oil_filter", name = "Oil filter (cartridge)", brand = "Toyota", part_number = "04152-YZZA1"))
            db.parts().upsert(Part(vehicle_id = v.id, type_key = "engine_air_filter", name = "Engine air filter", brand = "Denso", part_number = "143-3537"))
            for ((k, value) in listOf("engine_oil" to "0W-20", "oil_capacity" to "6.0 qt", "tire_size_front" to "235/40R19", "tire_pressure_front" to "36 psi"))
                db.specs().upsert(Spec(vehicle_id = v.id, key = k, value = value, source = "sticker"))
        }
        rule.waitForIdle()
        shot("p02-vehicle-reminders", scrolls = 2)
        for ((tab, name) in listOf("Parts" to "p03-parts", "History" to "p04-history", "Metrics" to "p05-metrics", "Sauron" to "p06-sauron", "Specs" to "p07-specs", "More" to "p07b-more")) {
            runCatching { click(tab); shot(name, scrolls = 2) }.onFailure { println("SHOT FAILED $name: ${it.message}") }
        }
        runCatching { click("History"); click("Front pads and rotors resurfaced"); shot("p08-entry-detail", scrolls = 1); rule.activity.onBackPressedDispatcher.onBackPressed() }
            .onFailure { println("SHOT FAILED entry: ${it.message}") }
        runCatching { click("Add Service"); wait("Quick Log"); shot("p09-add-service", scrolls = 1); click("Oil filter"); click("More Detail"); shot("p10-add-service-detail", scrolls = 3)
            rule.activity.onBackPressedDispatcher.onBackPressed() }.onFailure { println("SHOT FAILED add: ${it.message}") }
        runCatching { click("More"); click("Generate Report"); wait("Start from"); shot("p11-report", scrolls = 2); rule.activity.onBackPressedDispatcher.onBackPressed() }
            .onFailure { println("SHOT FAILED report: ${it.message}") }
        runCatching { click("Back"); shot("p12-garage", scrolls = 1) }.onFailure { println("SHOT FAILED garage: ${it.message}") }
        runCatching { click("Settings"); shot("p13-settings", scrolls = 2) }.onFailure { println("SHOT FAILED settings: ${it.message}") }
    }

    /** D139: the Garage away from home (the computer doesn't answer): just the grey cloud beside the basket. */
    @Test fun awayFromHome() {
        Assume.assumeTrue(out != null)
        click("Start on this phone"); click("Skip"); com.ratchetwrench.app.data.SecureStore(ApplicationProvider.getApplicationContext()).vehicleTourPending = false; wait("No vehicles yet")
        click("Add vehicle"); wait("Save vehicle")
        rule.onAllNodes(hasText("Make") and hasSetTextAction())[0].performTextInput("Lexus")
        rule.onAllNodes(hasText("Model") and hasSetTextAction())[0].performTextInput("RC 350")
        rule.onAllNodes(hasText("Year") and hasSetTextAction())[0].performTextInput("2015")
        rule.onAllNodes(hasText("Current mileage") and hasSetTextAction())[0].performTextInput("48210")
        click("Save vehicle"); wait("Add Service"); shot("s02-vehicle-header")
        val store = com.ratchetwrench.app.data.SecureStore(ApplicationProvider.getApplicationContext())
        store.serverUrl = "http://127.0.0.1:9"; store.allowHttpLocal = true
        com.ratchetwrench.app.data.SecureStore.tokenForTests = "t"
        try {
            store.token = "t"; store.mode = "server"
            click("Back")
            wait("Can't reach your computer. Tap to try again"); shot("s01-garage-away")
            click("Can't reach your computer. Tap to try again"); wait("Still can't reach your computer"); shot("s03-garage-retry")
        } finally { store.mode = "local"; com.ratchetwrench.app.data.SecureStore.tokenForTests = null }
    }
}
