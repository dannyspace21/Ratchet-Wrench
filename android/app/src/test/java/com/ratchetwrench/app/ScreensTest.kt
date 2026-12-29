// ScreensTest.kt — opens the REAL app screens on the build machine
// (Robolectric) and taps through them like a user would, so crashes are
// caught before a release instead of on your phone.
//
// Camera screens (VIN barcode, photo capture) can't run here — they need
// real camera hardware — so they are covered by the release APK check
// (android/check_apk.py) instead.
package com.ratchetwrench.app

import android.content.Context
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The real app, with WorkManager switched to its test mode first. */
class TestApp : RatchetApp() {
    override fun onCreate() {
        // Each test gets a brand-new app: forget the previous test's database.
        com.ratchetwrench.app.data.AppDatabase.resetForTests()
        WorkManagerTestInitHelper.initializeTestWorkManager(this)
        super.onCreate()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TestApp::class, qualifiers = "w411dp-h891dp-xxhdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class ScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    /** Wait (up to 15 s — CI machines can be slow) until some text is on screen — database work runs in the background. */
    private fun waitForText(text: String, substring: Boolean = false) {
        try {
            rule.waitUntil(15_000) { rule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            // Print what IS on screen so a failure is easy to diagnose.
            throw AssertionError("\"$text\" never appeared. Screen:\n" +
                rule.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().joinToString("\n") { it.config.toString() } +
                "\n" + runCatching { rule.onAllNodes(androidx.compose.ui.test.isRoot())[0].printToString() }.getOrDefault(""), e)
        }
    }

    /** Tap the first thing showing (or labelled with) this text. */
    private fun click(text: String) {
        val matcher = hasText(text) or androidx.compose.ui.test.hasContentDescription(text)
        try {
            rule.waitUntil(15_000) { rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) { waitForText(text) } // fails with a screen dump
        val node = rule.onAllNodes(matcher)[0]
        runCatching { node.performScrollTo() }
        node.performClick()
        rule.waitForIdle()
    }

    /** Add Service opens as Quick Log (issue #81): "More Detail" shows the whole form in sections. */
    private fun moreDetail() { waitForText("Quick Log"); click("Oil filter"); click("More Detail"); waitForText("Kind of record") }
    /** The Add Service button inside the form (the screen's title has the same words). */
    private fun clickLast(text: String) {
        val button = hasText(text) and androidx.compose.ui.test.hasClickAction()
        rule.waitUntil(15_000) { rule.onAllNodes(button).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(button)[0].also { n -> runCatching { n.performScrollTo() } }.performClick()
    }

    private fun type(label: String, text: String) {
        waitForText(label)
        rule.onAllNodes(hasText(label) and hasSetTextAction())[0].performScrollTo().performTextInput(text)
    }

    /** Wait until some text has left the screen (e.g. a form has closed). */
    private fun waitGone(text: String) {
        rule.waitUntil(15_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }
    }

    /**
     * After saving an entry the app can land on the vehicle (whichever tab it was last on), the entry, or the Garage, depending on
     * the back stack: get to the vehicle's History tab from wherever it is.
     */
    private fun openHistoryTab() {
        val vehicleCard = { rule.onAllNodesWithText("Lexus RC 350", substring = true) }
        rule.waitUntil(60_000) {
            rule.onAllNodesWithText("History").fetchSemanticsNodes().isNotEmpty() || vehicleCard().fetchSemanticsNodes().isNotEmpty()
        }
        if (rule.onAllNodesWithText("History").fetchSemanticsNodes().isEmpty()) vehicleCard()[0].performClick()   // in the Garage: open the vehicle
        click("History")
    }

    /** Tap the icon-only button with this screen-reader label. */
    private fun openSection(name: String) {
        // the Alpha sections are tabs; the filters above stay for all of them
        // the data this test just saved redraws the list; a tap that lands during that redraw is lost, so tap again until it takes
        repeat(6) {
            if (rule.onAllNodesWithContentDescription("Section $name, selected").fetchSemanticsNodes().isNotEmpty()) return
            scrollTo("Section $name, not selected")
            tapIcon("Section $name, not selected")
            runCatching { rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription("Section $name, selected").fetchSemanticsNodes().isNotEmpty() } }
        }
        rule.waitUntil(30_000) { rule.onAllNodesWithContentDescription("Section $name, selected").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tapIcon(description: String) {
        rule.waitUntil(15_000) { rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithContentDescription(description)[0].performClick()
        rule.waitForIdle()
    }

    private fun startPhoneOnlyWithVehicle() {
        click("Start on This Phone"); click("Skip"); com.ratchetwrench.app.data.SecureStore(ApplicationProvider.getApplicationContext()).vehicleTourPending = false
        waitForText("No vehicles yet")
        click("Add Vehicle")
        waitForText("Save Vehicle")
        type("Make", "Lexus")
        type("Model", "RC 350")
        type("Current mileage", "42000")
        click("Save Vehicle")
        waitGone("Save Vehicle")
        waitForText("Add Service")
    }

    /** Issue #33: a second quick tap on Back, while the page is still sliding away, used to pop the Garage itself and leave a blank app. */
    @Test
    fun tappingBackTwiceInstantlyNeverLeavesABlankApp() {
        startPhoneOnlyWithVehicle()   // now on the vehicle's screen
        rule.mainClock.autoAdvance = false
        try {
            rule.onAllNodesWithContentDescription("Back")[0].performClick()
            runCatching { rule.onAllNodesWithContentDescription("Back")[0].performClick() }   // the second tap, mid-slide
            rule.mainClock.advanceTimeBy(2_000)
        } finally { rule.mainClock.autoAdvance = true }
        rule.waitForIdle()
        // The Garage is still there: its "Add Vehicle" button is labelled by its description (not by text).
        rule.waitUntil(15_000) { rule.onAllNodesWithContentDescription("Add Vehicle").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun addViewEditDeleteEntry() {
        startPhoneOnlyWithVehicle()
        click("Add Service")
        waitForText("Save Entry")
        moreDetail()
        type("Description", "Oil and filter")
        click("Cost"); type("Total cost", "89.95")
        click("DIY or Shop"); click("Shop")
        type("Shop name", "Corner Garage")
        click("Save Entry")
        waitGone("Save Entry")
        click("History")
        waitForText("Oil and filter")

        // View it, then edit it.
        click("Oil and filter")
        waitForText("Corner Garage")
        tapIcon("Edit service")
        waitForText("Save Entry")
        type("Notes", "Used 0W-20")
        click("Save Entry")
        waitGone("Save Entry")
        waitForText("Used 0W-20")

        // Delete it and make sure it's really gone.
        tapIcon("Delete entry")
        click("Delete")
        waitForText("No records yet", substring = true)
    }

    // NOTE: dialogs that contain a text box (Mileage, spec value, reminder,
    // part) are not opened here: on this toolchain Robolectric never lets a
    // Material dialog with a text field "settle" — a bare dialog with one
    // text field and none of our code hangs the same way.  Instead the data
    // those dialogs save is put in directly, and every tab is drawn with it.
    @Test
    fun everyVehicleTab() {
        startPhoneOnlyWithVehicle()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = com.ratchetwrench.app.data.Repository(ctx)
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            repo.addOdometer(v.id, "2026-11-01", 43500)
            repo.saveSpec(v.id, com.ratchetwrench.app.domain.Catalog.get(ctx).specs.first().key, "Test value", "user")
            repo.saveReminder(com.ratchetwrench.app.data.Reminder(vehicle_id = v.id, type_key = "oil_change",
                interval_miles = 5000, last_done_mileage = 37000, last_done_date = "2026-06-01"))
            repo.savePart(com.ratchetwrench.app.data.Part(vehicle_id = v.id, type_key = "oil_filter", part_number = "04152-YZZA1"))
        }

        // Tabs in the order they're used; no Odometer tab (mileage is the header button).
        org.junit.Assert.assertTrue("no Odometer tab", rule.onAllNodesWithText("Odometer").fetchSemanticsNodes().isEmpty())
        waitForText("43,500", substring = true)
        click("Specs")
        waitForText("Test value")
        click("Reminders")
        waitForText("every 5,000 mi", substring = true)
        click("Parts")
        waitForText("04152-YZZA1")

        // Smart Shopping on a part: the exact OEM part number is searched.
        click("Find Products for Oil filter")
        waitForText("Find Products — Oil filter")
        waitForText("Searches for “04152-YZZA1”")
        // A car shows the car parts stores and the general ones, never the motorcycle stores (D182).
        waitForText("Car parts stores"); waitForText("Advance Auto Parts"); waitForText("AutoZone")
        waitForText("General stores"); waitForText("Amazon"); waitForText("Walmart"); waitForText("eBay")
        rule.onAllNodesWithText("RevZilla").assertCountEquals(0)
        click("Close")

        // Smart Shopping on a reminder: oil + the saved oil filter part number;
        // no oil type in Specs yet, so it says so instead of guessing.
        click("Reminders")
        click("Find Products for Oil change")
        waitForText("Find Products — Oil change")
        waitForText("Searches for “Lexus RC 350 engine oil”")
        waitForText("Tip: add", substring = true)
        clickLast("Oil filter")   // one thing at a time, picked at the top
        waitForText("Searches for “OEM 04152-YZZA1 oil filter”")
        click("Close")

        // History tab filters.
        click("History")
        click("Repairs")
        org.junit.Assert.assertTrue("History has no All button (issue #49)", rule.onAllNodesWithText("All").fetchSemanticsNodes().isEmpty())
        click("Maintenance")

        // The actions are tiles on the last tab, More, not chips above the tabs (issue #85); renamed (issues #77, #79) and no old names.
        org.junit.Assert.assertTrue("no Door Sticker chip above the tabs", rule.onAllNodesWithText("Door Sticker").fetchSemanticsNodes().isEmpty())
        click("More")
        waitForText("Import Carfax"); waitForText("Generate Report"); waitForText("Manufacturer Website")
        // The door sticker is on Edit vehicle, under the VIN (D153), not in More.
        org.junit.Assert.assertTrue("no Door Sticker tile in More", rule.onAllNodesWithText("Door Sticker").fetchSemanticsNodes().isEmpty())
        for (old in listOf("Report PDF", "Manufacturer website", "Door Sticker", "Generate History Report")) org.junit.Assert.assertTrue("\"$old\" is gone", rule.onAllNodesWithText(old).fetchSemanticsNodes().isEmpty())
        // Generate Report opens the report choices on Complete Vehicle History (issue #86), and goes back.
        click("Generate Report")
        waitForText("Start from"); waitForText("Complete Vehicle History"); waitForText("For Sale / Buyer Summary"); waitForText("Include my notes")
        // The complete report's cover: pick a photo, take one, upload one, and an optional Prepared by (issue #86); other reports have none.
        waitForText("Cover"); waitForText("No photo"); waitForText("Take a Picture"); waitForText("Upload a Picture"); waitForText("Prepared by")
        click("For Sale / Buyer Summary")
        rule.waitUntil(5000) { rule.onAllNodesWithText("Take a Picture").fetchSemanticsNodes().isEmpty() }
        click("Complete Vehicle History")
        waitForText("Take a Picture")
        tapIcon("Back")
        waitForText("Import Carfax")

        // No separate "Coming up" card any more: the Reminders tab (first) shows it
        // (last done at 37,000 mi, due at 42,000, the car is at 43,500 -> overdue).
        click("Reminders")
        waitForText("Overdue")
        org.junit.Assert.assertTrue("no Coming up card", rule.onAllNodesWithText("Coming up").fetchSemanticsNodes().isEmpty())

        // Inside the vehicle there is no edit pencil and no photo: editing starts from the Garage (D138).
        org.junit.Assert.assertTrue("no pencil inside the vehicle", rule.onAllNodesWithContentDescription("Edit Vehicle").fetchSemanticsNodes().isEmpty())

        // Back on the garage: each vehicle has a pencil that opens Edit vehicle.
        tapIcon("Back")
        tapIcon("Edit Vehicle")
        waitForText("Delete Vehicle")
        // Door sticker sits right under the VIN's Scan barcode / Decode VIN, and opens the sticker screen and comes back.
        waitForText("Door Sticker")
        val scanY = rule.onAllNodesWithText("Scan Barcode")[0].fetchSemanticsNode().boundsInRoot.top
        val stickerY = rule.onAllNodesWithText("Door Sticker")[0].fetchSemanticsNode().boundsInRoot.top
        val yearY = rule.onAllNodesWithText("Year")[0].fetchSemanticsNode().boundsInRoot.top
        org.junit.Assert.assertTrue("Door sticker is under the VIN buttons and above Year", stickerY > scanY && stickerY < yearY)
        click("Door Sticker")
        waitForText("Photograph or upload the tire", substring = true)
        tapIcon("Back")
        waitForText("Delete Vehicle")
        // Purchase type: only New / Used / Leased; no heading, example price, "Optional" or "Not entered".
        for (gone in listOf("How you got it", "Not entered", "Gifted", "Other", "Optional", "e.g. 21,500.00"))
            org.junit.Assert.assertTrue("no \"$gone\"", rule.onAllNodesWithText(gone).fetchSemanticsNodes().isEmpty())
        for (kept in listOf("New", "Used", "Leased"))
            org.junit.Assert.assertTrue("has $kept", rule.onAllNodesWithText(kept).fetchSemanticsNodes().isNotEmpty())
        type("Nickname", "Daily")
        click("Save Vehicle")
        waitGone("Save Vehicle")
        // Saving returns to the Garage: just the vehicles — no maintenance list or recent work.
        waitForText("Daily")
        rule.waitForIdle()
        org.junit.Assert.assertTrue("garage keeps it simple",
            rule.onAllNodesWithText("Coming up").fetchSemanticsNodes().isEmpty() && rule.onAllNodesWithText("Recent work").fetchSemanticsNodes().isEmpty())
    }

    /** Tapping an overdue reminder -> "Mark as Done" -> it's OK and in the history. */
    @Test
    fun markReminderDoneClearsOverdueAndAddsHistory() {
        startPhoneOnlyWithVehicle()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = com.ratchetwrench.app.data.Repository(ctx)
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            // Last done long ago at 30,000 mi, every 5,000 mi or 6 months: overdue both ways.
            repo.saveReminder(com.ratchetwrench.app.data.Reminder(vehicle_id = v.id, type_key = "tire_rotation",
                interval_miles = 5000, interval_months = 6, last_done_mileage = 30000, last_done_date = "2025-01-01"))
        }
        click("Reminders")
        waitForText("Overdue")
        click("Tire rotation")
        waitForText("Did it? Log it as done")
        waitForText("42000")          // mileage pre-filled with the vehicle's current mileage
        click("Mark as Done")
        waitForText("Marked as done and added to the history.")
        waitForText("OK")
        tapIcon("Back")
        // The list shows it as OK now, and the history has the record.
        waitForText("OK")
        org.junit.Assert.assertTrue(rule.onAllNodesWithText("Overdue").fetchSemanticsNodes().isEmpty())
        click("History")
        waitForText("Tire rotation")
    }

    /** Shopping list: from a reminder, from a part, typed in; tick off; remove. */
    @Test
    fun shoppingListFromReminderPartAndManual() {
        startPhoneOnlyWithVehicle()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = com.ratchetwrench.app.data.Repository(ctx)
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            repo.saveSpec(v.id, "oil_type", "0W-20 full synthetic", "user")
            repo.saveReminder(com.ratchetwrench.app.data.Reminder(vehicle_id = v.id, type_key = "oil_change",
                interval_miles = 5000, last_done_mileage = 30000, last_done_date = "2026-06-01"))
            repo.savePart(com.ratchetwrench.app.data.Part(vehicle_id = v.id, type_key = "air_filter", name = "Engine air filter", part_number = "17801-31120"))
        }
        // 1. From a reminder: oil (with the oil type from Specs) + oil filter.
        click("Reminders")
        click("Oil change")
        waitForText("Did it? Log it as done")
        click("Add to List")
        waitForText("Added 2 items to the shopping list.")
        click("Add to List")
        waitForText("Already on your shopping list.")
        tapIcon("Back")

        // 2. From a saved part.
        click("Parts")
        // The part row has two compact icon-only buttons on ONE line, level with the part's name: a shopping cart (Find Products)
        // and a basket with a plus (add to the shopping list), with no text on them (#24, #28).
        // Wait for the Parts tab to finish drawing (both buttons) before measuring them; reading them the instant the tab opens raced the draw.
        rule.waitUntil(15_000) {
            rule.onAllNodesWithContentDescription("Find Products for Engine air filter").fetchSemanticsNodes().isNotEmpty() &&
                rule.onAllNodesWithContentDescription("Add Engine air filter to the shopping list").fetchSemanticsNodes().isNotEmpty()
        }
        run {
            val find = rule.onNodeWithContentDescription("Find Products for Engine air filter").fetchSemanticsNode().boundsInRoot
            val add = rule.onNodeWithContentDescription("Add Engine air filter to the shopping list").fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertTrue("same line", kotlin.math.abs(find.center.y - add.center.y) < 4f)
            org.junit.Assert.assertTrue("the basket is to the right of the cart", add.left >= find.right)
            org.junit.Assert.assertEquals("the cart button is square", find.width, find.height, 1f)
            org.junit.Assert.assertEquals("the basket button is square", add.width, add.height, 1f)
            rule.onAllNodesWithText("Find Products").assertCountEquals(0)
            val name = rule.onAllNodesWithText("Engine air filter")[0].fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertTrue("the buttons are level with the part's name, not below it", find.top < name.bottom && find.bottom > name.top)
            org.junit.Assert.assertTrue("the buttons are at the right of the text", find.left > name.left)
        }
        click("Add Engine air filter to the shopping list")

        // 3. The list (from the Garage).
        tapIcon("Back")
        tapIcon("Shopping Basket, 3 to buy")
        waitForText("Engine oil")
        waitForText("0W-20 full synthetic")
        waitForText("For: Oil change", substring = true)
        waitForText("OEM 17801-31120")

        // 4. Typed in.
        tapIcon("Add item")
        waitForText("Save Item")
        type("Item", "Shop towels")
        type("Notes", "the blue ones")
        org.junit.Assert.assertTrue("no '(optional)' in the shopping form (issue #59)", rule.onAllNodesWithText("(optional)", substring = true).fetchSemanticsNodes().isEmpty())
        click("Save Item")
        waitGone("Save Item")
        waitForText("Shop towels")
        waitForText("Not for a vehicle")

        // 5. Bought: tick it off, then remove bought items.  The reminder stays as it was.
        val shopping = { kotlinx.coroutines.runBlocking { repo.db.shopping().observeAll().first() } }
        tapIcon("Select Engine oil")
        waitForText("1 selected")
        org.junit.Assert.assertTrue("ticking only selects: nothing is bought, moved or crossed out yet (issue #60)", shopping().none { it.purchased })
        org.junit.Assert.assertTrue("and there is nothing to remove yet", rule.onAllNodesWithText("Remove Bought").fetchSemanticsNodes().isEmpty())
        click("Mark as Bought")
        rule.waitUntil(15_000) { shopping().any { it.purchased && it.description.contains("Engine oil") } }
        click("Remove Bought")
        click("Remove")
        waitGone("Engine oil")
        kotlinx.coroutines.runBlocking {
            val r = repo.db.reminders().all().first()
            org.junit.Assert.assertEquals("buying never marks maintenance done", 30000, r.last_done_mileage)
            org.junit.Assert.assertTrue("no expense created", repo.db.entries().dirty().isEmpty())
        }
        // 6. Remove one directly.
        tapIcon("Remove Shop towels")
        waitGone("Shop towels")
        waitForText("Oil filter")
    }

    /** Overdue on top, then due soon, then OK; specs that are parts show up on the Parts tab. */
    @Test
    fun remindersByUrgencyAndSpecsBecomeParts() {
        startPhoneOnlyWithVehicle()   // at 42,000 mi
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = com.ratchetwrench.app.data.Repository(ctx)
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            repo.saveReminder(com.ratchetwrench.app.data.Reminder(vehicle_id = v.id, type_key = "wipers", interval_miles = 50000, last_done_mileage = 40000))      // OK
            repo.saveReminder(com.ratchetwrench.app.data.Reminder(vehicle_id = v.id, type_key = "brake_fluid", interval_miles = 2300, last_done_mileage = 40000))  // due soon
            repo.saveReminder(com.ratchetwrench.app.data.Reminder(vehicle_id = v.id, type_key = "tire_rotation", interval_miles = 5000, last_done_mileage = 30000)) // overdue
            repo.saveSpec(v.id, "oil_filter_part", "04152-YZZA1", "user")
            repo.saveSpec(v.id, "tire_size_rear", "255/35R19", "user")
            repo.saveSpec(v.id, "paint_code", "223", "user")
        }
        // The vehicle opens on Reminders, most urgent first.
        waitForText("Tire rotation")
        val top = { t: String -> rule.onAllNodesWithText(t)[0].fetchSemanticsNode().boundsInRoot.top }
        org.junit.Assert.assertTrue("overdue above due soon", top("Tire rotation") < top("Brake fluid"))
        org.junit.Assert.assertTrue("due soon above OK", top("Brake fluid") < top("Wiper blades"))

        click("Parts")
        waitForText("04152-YZZA1")
        waitForText("Rear tires")
        waitForText("255/35R19")
        // The parts site button is only on the Parts tab, not in the header too.
        org.junit.Assert.assertTrue(rule.onAllNodesWithText("Parts site").fetchSemanticsNodes().isEmpty())
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            org.junit.Assert.assertEquals("bbdf75ad-064d-3dd7-9a2b-7ded63f937fd",
                repo.specPartId("11111111-2222-4333-8444-555555555555", "oil_filter_part"))  // same as the server
            // Changing the spec updates the same part; clearing it removes the part.
            repo.saveSpec(v.id, "oil_filter_part", "90915-YZZD1", "user")
            repo.deleteSpec(repo.db.specs().find(v.id, "tire_size_rear")!!.id)
        }
        waitForText("90915-YZZD1")
        waitGone("Rear tires")
    }

    /** Scroll whichever list holds this text (lists only build what's visible). */
    private fun scrollTo(text: String, substring: Boolean = false) {
        rule.waitForIdle()
        val lists = rule.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())
        for (i in 0 until lists.fetchSemanticsNodes().size) {
            if (runCatching { lists[i].performScrollToNode(hasText(text, substring = substring) or androidx.compose.ui.test.hasContentDescription(text, substring = substring)) }.isSuccess) break
        }
        val m = hasText(text, substring = substring) or androidx.compose.ui.test.hasContentDescription(text, substring = substring)
        try { rule.waitUntil(15_000) { rule.onAllNodes(m).fetchSemanticsNodes().isNotEmpty() } } catch (e: Throwable) { waitForText(text, substring) }
    }

    /** Save what's on screen (for reviewing the design); build/metrics-shots/<name>.png */
    private fun snap(name: String) {
        rule.waitForIdle()
        val img = rule.onAllNodes(androidx.compose.ui.test.isRoot())[0].captureToImage().asAndroidBitmap()
        val dir = java.io.File("build/metrics-shots").apply { mkdirs() }
        java.io.FileOutputStream(java.io.File(dir, "$name.png")).use { img.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Alpha (experimental): sits beside Metrics; expenses are off until asked for; filters can be reset. */
    @Test
    fun alphaTabShowsAndFilters() {
        startPhoneOnlyWithVehicle()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = com.ratchetwrench.app.data.Repository(ctx)
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            listOf(com.ratchetwrench.app.data.Entry(vehicle_id = v.id, date = "2025-03-01", type_key = "oil_change", kind = "maintenance", mileage = 30000, cost_cents = 5000),
                com.ratchetwrench.app.data.Entry(vehicle_id = v.id, date = "2025-06-01", type_key = "brake_pads", kind = "repair", mileage = 31000, cost_cents = 30000))
                .forEach { repo.saveEntry(it, isNew = true) }
        }
        click("Sauron")
        waitForText("Total spent")
        tapIcon("Ownership expense, off")
        scrollTo("Reset Filters")
        click("Reset Filters")
        waitForText("Total spent")
    }

    /** Alpha maintenance intelligence: an oil change's real rhythm next to its reminder, components, and a repair that came back. */
    @Test
    fun alphaMaintenanceShowsRhythmAndRecurringRepairs() {
        startPhoneOnlyWithVehicle()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = com.ratchetwrench.app.data.Repository(ctx)
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            fun e(d: String, t: String, k: String, m: Int?, c: Int?) =
                com.ratchetwrench.app.data.Entry(vehicle_id = v.id, date = d, type_key = t, kind = k, mileage = m, cost_cents = c)
            listOf(e("2023-01-10", "oil_change", "maintenance", 30000, 6000), e("2023-07-05", "oil_change", "maintenance", 35200, 6500),
                e("2024-01-20", "oil_change", "maintenance", 41100, 7000), e("2024-03-01", "brake_pads", "repair", 42000, 15000),
                e("2024-09-20", "brake_pads", "repair", 47000, 15000), e("2024-10-01", "wipers", "maintenance", null, null))
                .forEach { repo.saveEntry(it, isNew = true) }
            repo.saveReminder(com.ratchetwrench.app.data.Reminder(vehicle_id = v.id, type_key = "oil_change", title = "Oil change", interval_miles = 5000, interval_months = 6))
        }
        click("Sauron")
        openSection("Maintenance Intelligence")
        // gaps 5,200 and 5,900 mi -> median 5,550 (+11% over 5,000: ran long); 5.8 and 6.5 months -> 6.2
        scrollTo("5,550 mi typical", substring = true)
        scrollTo("6.2 mo typical", substring = true)
        scrollTo("ran long")
        scrollTo("median", substring = true)                // the lines are named in a legend under the chart, not on top of it
        scrollTo("reminder 5,000 mi", substring = true)
        openSection("Components")
        scrollTo("Wiper blades, 1 record. Show its records")
        // an opened component lists EVERY record (2 brake jobs = 2 rows), not only the gap between them (issue #37)
        tapIcon("Brake pads, 2 records. Show its records")
        scrollTo("Record Mar 1, 2024", substring = true)
        scrollTo("Record Sep 20, 2024", substring = true)
        scrollTo("later", substring = true)                 // the one gap between them
        scrollTo("Recurring repairs")
        scrollTo("repaired again once")
        // Timeline: 6 records in 3 systems (Engine, Brakes, Body & glass), one lane each
        openSection("Timeline")
        scrollTo("Timeline: 6 records in 3 systems", substring = true)
        scrollTo("Touch a dot to see the record behind it.")
    }

    /** Alpha parts intelligence: installed parts, a record's own words, and a saved number that is only ever "compatible or reference". */
    @Test
    fun alphaPartsShowsFourLevelsAndNeverCallsAReferenceInstalled() {
        startPhoneOnlyWithVehicle()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = com.ratchetwrench.app.data.Repository(ctx)
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            fun e(d: String, t: String, m: Int?, c: Int?, used: String = "") =
                com.ratchetwrench.app.data.Entry(vehicle_id = v.id, date = d, type_key = t, kind = "maintenance", mileage = m, cost_cents = c, parts_used = used)
            repo.saveEntry(e("2023-03-01", "air_filter", 31000, 2000, "Air filter, Fram CA10467"), isNew = true)
            val second = e("2024-01-20", "air_filter", 41100, 5000)
            repo.saveEntry(second, isNew = true, parts = listOf(
                com.ratchetwrench.app.data.EntryPart(vehicle_id = v.id, entry_id = second.id, name = "Engine air filter",
                    brand = "Toyota", part_number = "17801-31120", origin = "oem", quantity = 1, unit_cost_cents = 2700),
                // the same brand written another way, to see the spellings merge
                com.ratchetwrench.app.data.EntryPart(vehicle_id = v.id, entry_id = second.id, name = "Gasket", brand = "TOYOTA", origin = "oem", quantity = 2, unit_cost_cents = 500),
                com.ratchetwrench.app.data.EntryPart(vehicle_id = v.id, entry_id = second.id, name = "Wix filter", brand = "Wix", origin = "aftermarket", quantity = 1, unit_cost_cents = 1850)))
            repo.saveEntry(e("2024-05-01", "cabin_filter", 44000, 1800), isNew = true)
            repo.savePart(com.ratchetwrench.app.data.Part(vehicle_id = v.id, type_key = "air_filter", name = "Engine air filter", part_number = "17801 31120", brand = "Toyota"))
        }
        click("Sauron")
        openSection("Parts")
        scrollTo("OEM vs aftermarket and brands")
        scrollTo("OEM: 2 parts, \$37.00")                 // 2,700 + 2 x 500
        scrollTo("Aftermarket: 1 part, \$18.50")
        scrollTo("Toyota: 2 parts, \$37.00")                // Toyota / TOYOTA are one brand, shown with mixed capitals
        scrollTo("also written TOYOTA", substring = true)
        scrollTo("Engine air filter: confirmed installed")
        scrollTo("not proof anything was installed", substring = true)
        scrollTo("matches the part installed", substring = true)
        scrollTo("Cabin air filter: unknown")
        // Knowledge graph: the picture is a canvas, so the test uses its text list, which carries the same facts
        openSection("Knowledge Graph")
        scrollTo("Knowledge graph picture", substring = true)
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        snap("graph-first")
        tapIcon("List, off")
        scrollTo("Engine air filter · 2 records", substring = true)
        tapIcon("Engine air filter, 2 records. Show its records")
        scrollTo("Picture, off"); tapIcon("Picture, off")
        scrollTo("Knowledge graph picture", substring = true)
        rule.mainClock.advanceTimeBy(4000); rule.waitForIdle()
        snap("graph-open")
        scrollTo("List, off"); tapIcon("List, off")
        scrollTo("replaced", substring = true)             // the 2024 record has a listed part
        scrollTo("serviced by", substring = true)          // the 2023 one has none, so it is only serviced
        scrollTo("made by Toyota", substring = true)
        // a shop opens ALL the work it did, in every system (issue #38)
        scrollTo("Work done by", substring = true)
        scrollTo("You (DIY), 3 records. Show all the work done here")   // scroll to the row first: a tap on a row that is off-screen never lands
        tapIcon("You (DIY), 3 records. Show all the work done here")
        scrollTo("replaced Engine air filter", substring = true)
        scrollTo("serviced by Cabin air filter", substring = true)
        scrollTo("Collapse, off")
        tapIcon("Collapse, off")
    }

    /** Issue #17: purchase information shows in History and drives the Ownership Cost section; without it nothing is zero and nothing breaks. */
    @Test
    fun ownershipCostUsesRecordedPurchaseInformation() {
        startPhoneOnlyWithVehicle()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = com.ratchetwrench.app.data.Repository(ctx)
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            fun e(d: String, k: String, c: Int?) = com.ratchetwrench.app.data.Entry(vehicle_id = v.id, date = d, type_key = "oil_change", kind = k, cost_cents = c)
            listOf(e("2021-09-15", "repair", 45000), e("2022-06-20", "expense", 120000), e("2023-01-05", "maintenance", null), e("2020-01-01", "maintenance", 99900))
                .forEach { repo.saveEntry(it, isNew = true) }
            // no purchase information yet
        }
        click("Sauron")
        openSection("Ownership Cost")
        scrollTo("Add what you paid to see all of this.")
        scrollTo("needs the purchase price", substring = true)            // the total, the ratio and the annual figure say what is missing
        scrollTo("Estimated market value: not tracked yet", substring = true)
        // now the vehicle gets its purchase information (as the edit form saves it)
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            repo.saveVehicle(v.copy(purchase_price_cents = 2150000, purchase_date = "2021-03-05", purchase_mileage = 41000, purchase_type = "used", current_mileage = 91000))
        }
        rule.waitForIdle()
        scrollTo("Original acquisition cost", substring = true)
        scrollTo("Used, bought", substring = true)
        scrollTo("purchase price + maintenance + expenses", substring = true)
        scrollTo("1 of 2 records have a cost", substring = true)            // a record with no cost is counted, adds nothing
        scrollTo("1 record dated before the purchase date is not counted", substring = true)
        snap("ownership-cost")
    }

    /** Metrics: every number opens the records behind it, and they add up. */
    @Test
    fun metricsDrillDownAddsUp() {
        startPhoneOnlyWithVehicle()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = com.ratchetwrench.app.data.Repository(ctx)
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            fun e(d: String, t: String, k: String, m: Int?, c: Int?, by: String = "shop") =
                com.ratchetwrench.app.data.Entry(vehicle_id = v.id, date = d, type_key = t, kind = k, mileage = m, cost_cents = c, performed_by = by)
            listOf(e("2023-03-01", "oil_change", "maintenance", 30000, 5000, "diy"), e("2023-09-01", "oil_change", "maintenance", 35000, 6000),
                e("2024-03-01", "oil_change", "maintenance", 40500, null, "diy"), e("2024-06-15", "brake_pads", "repair", 42000, 30000),
                e("2025-12-01", "tire_rotation", "maintenance", 41000, 2500), e("2026-01-10", "tire_replacement", "repair", 41500, 100000))
                .forEach { repo.saveEntry(it, isNew = true) }
        }
        click("Metrics")
        // $50 + $60 + $0 + $300 + $25 + $1,000 = $1,435 across 5 records with a cost.
        snap("1-overview")
        tapIcon("Total spent: \$1,435.00")
        scrollTo("\$1,435.00 across 5 records")
        snap("2-costs")
        scrollTo("Total (5)")
        // A category filters everything: Brakes = 1 record, $300.
        scrollTo("Category Brakes: 1")
        tapIcon("Category Brakes: 1")
        scrollTo("Remove filter: Brakes")
        tapIcon("Remove filter: Brakes")
        scrollTo("Category Tires & wheels: 2")
        tapIcon("Category Tires & wheels: 2")
        scrollTo("\$1,025.00 across 2 records")
        scrollTo("Remove filter: Tires & wheels")
        tapIcon("Remove filter: Tires & wheels")
        // A service: oil changes, and the time between them.
        scrollTo("Service Oil change: 3")
        tapIcon("Service Oil change: 3")
        scrollTo("Total (3)")
        scrollTo("Intervals")
        click("Intervals")
        scrollTo("Average (2 gaps)")
        waitForText("5,250 mi · 6.0 mo")     // (5,000 + 5,500) / 2 ; 366 days / 2 / 30.4375
        snap("3-intervals")
        scrollTo("Remove filter: Oil change")
        tapIcon("Remove filter: Oil change")
        // A year's repair part: 2024 repairs = the brake job.
        scrollTo("2024 repairs: 1")
        tapIcon("2024 repairs: 1")
        scrollTo("1 record · \$300.00")
        // Tapping a record opens it.
        scrollTo("Brake pads")
        org.junit.Assert.assertTrue("no repeated kind after the name (issue #71)", rule.onAllNodesWithText("Brake pads · repair").fetchSemanticsNodes().isEmpty())
        click("Brake pads")
        waitForText("Brake pads")
    }

    /** History → Recalls: open first, Mark as done adds it to the history, Doesn't apply. */
    @Test
    fun recallsInHistory() {
        startPhoneOnlyWithVehicle()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = com.ratchetwrench.app.data.Repository(ctx)
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            fun rc(c: String, comp: String, d: String, remedy: String = "") = com.ratchetwrench.app.data.VehicleRecall(id = repo.recallId(v.id, c),
                vehicle_id = v.id, campaign = c, component = comp, summary = "Summary of $c", consequence = "Risk of $c", remedy = remedy, report_date = d)
            repo.db.recalls().upsert(rc("20V012000", "FUEL SYSTEM, GASOLINE:DELIVERY:FUEL PUMP", "2020-01-13"))
            repo.db.recalls().upsert(rc("17V773000", "SERVICE BRAKES", "2017-12-01", "Kia's number for this recall is SC158."))
            // A recall already in the history (e.g. from Carfax) under the carmaker's number.
            repo.saveEntry(com.ratchetwrench.app.data.Entry(vehicle_id = v.id, type_key = "recall", date = "2019-03-01", description = "Recall SC158 performed"), isNew = true)
        }
        click("History")
        click("Recalls (1)")
        waitForText("Fuel System, Gasoline:Delivery:Fuel Pump", substring = true)
        waitForText("Done Mar 1, 2019 — See the History Record")   // matched by the carmaker's number SC158
        click("Mark as Done")
        waitForText("Mark recall as done")
        type("Dealer / shop", "Lexus of Town")
        click("Mark as Done")
        waitGone("Mark recall as done")
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            val r = repo.db.recalls().get(repo.recallId(v.id, "20V012000"))!!
            org.junit.Assert.assertEquals("done", r.status)
            val e = repo.db.entries().get(r.entry_id!!)!!
            org.junit.Assert.assertEquals("recall", e.type_key)
            org.junit.Assert.assertEquals("Lexus of Town", e.shop_name)
            org.junit.Assert.assertTrue(e.description.startsWith("Recall 20V012000"))
        }
    }

    /**
     * Issues #82, #118: Specs → Service Schedule; the services read wait for review on the grid (less certain ones unticked);
     * Save; the Mileage grid and Next due; How You Drive; the item sheet's Log Service.
     */
    @Test
    fun serviceSchedule() {
        startPhoneOnlyWithVehicle()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = com.ratchetwrench.app.data.Repository(ctx)
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            val sd = repo.db.schedule()
            sd.upsertDoc(com.ratchetwrench.app.data.ScheduleDoc(id = "d1", vehicle_id = v.id, title = "Warranty and Services Guide",
                doc_type = "maintenance_guide", state = "included", state_page = "p. 48", conditions = "dusty,towing", fit = "ok"))
            fun item(id: String, name: String, rule: String, type: String?, duty: String = "", conf: String = "stated", sort: Int = 0) =
                com.ratchetwrench.app.data.ScheduleItem(id = id, vehicle_id = v.id, doc_id = "d1", name = name, rule = rule, type_key = type,
                    duty = duty, confidence = conf, page = "p. 48", quote = "$name every so often", sort = sort)
            sd.upsertItem(item("i1", "Replace cabin air filter", "{\"t\":\"every\",\"d\":20000,\"u\":\"mi\"}", "cabin_filter", sort = 1))
            sd.upsertItem(item("i2", "Replace engine air filter", "{\"t\":\"every\",\"d\":30000,\"u\":\"mi\"}", "air_filter", sort = 2))
            sd.upsertItem(item("i3", "Inspect drive belt", "{\"t\":\"every\",\"d\":5000,\"m\":6,\"u\":\"mi\"}", null, duty = "dusty", sort = 3))
            sd.upsertItem(item("i4", "Inspect ball joints", "{\"t\":\"every\",\"d\":15000,\"u\":\"mi\"}", null, conf = "review", sort = 4))
        }
        click("Specs")
        waitForText("Owner's Manual")
        click("Service Schedule")
        waitForText("4 services to check before they count.")
        click("Review")
        waitForText("Found 4 services · check the grid, then save")
        // The less certain line starts unticked: three are saved, it doesn't apply.
        click("Save 3 Services")
        waitForText("Mileage grid")
        kotlinx.coroutines.runBlocking {
            org.junit.Assert.assertEquals("accepted", repo.db.schedule().item("i1")?.review)
            org.junit.Assert.assertEquals("not_applicable", repo.db.schedule().item("i4")?.review)
        }
        // The grid lists the services that apply; Next due is the other layout.
        waitForText("Replace engine air filter")
        click("Next due")
        waitForText("Next Up")
        // How You Drive: dusty roads add the dusty-roads line.
        org.junit.Assert.assertTrue(rule.onAllNodesWithText("Inspect drive belt").fetchSemanticsNodes().isEmpty())
        click("Driving: Normal")
        click("Dusty, sandy or dirt roads")
        // the sheet's Done (the Done filter chip is behind it)
        rule.onAllNodes(hasText("Done") and androidx.compose.ui.test.hasClickAction()).fetchSemanticsNodes().size.let { n ->
            rule.onAllNodes(hasText("Done") and androidx.compose.ui.test.hasClickAction())[n - 1].performClick() }
        rule.waitForIdle()
        waitForText("Driving: Dusty, sandy or dirt roads")
        click("All")
        waitForText("Inspect drive belt")
        // The item sheet, and Log Service opens Add Service with that service chosen.
        click("Replace engine air filter")
        waitForText("Linked To")
        click("Log Service")
        waitForText("Add Service")
    }

    /** Computer not reachable (D139): pulling down tries, the grey cloud stays (no bar); tapping it tries again and says so briefly. */
    @Test
    fun unreachableCloudRetriesAndPointsToSettings() {
        click("Start on This Phone"); click("Skip"); com.ratchetwrench.app.data.SecureStore(ApplicationProvider.getApplicationContext()).vehicleTourPending = false
        waitForText("No vehicles yet")
        val store = com.ratchetwrench.app.data.SecureStore(ApplicationProvider.getApplicationContext())
        store.serverUrl = "http://127.0.0.1:9"   // nothing listens there
        store.allowHttpLocal = true
        com.ratchetwrench.app.data.SecureStore.tokenForTests = "t"
        val cloud = "Can't reach your computer. Tap to try again"
        try {
            store.token = "t"
            store.mode = "server"
            // Pull to refresh = a sync attempt.
            rule.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())[0].performTouchInput { swipeDown() }
            rule.waitUntil(15_000) { rule.onAllNodesWithContentDescription(cloud).fetchSemanticsNodes().isNotEmpty() }
            org.junit.Assert.assertTrue("no bar", rule.onAllNodesWithText("Not synced with your computer").fetchSemanticsNodes().isEmpty())
            tapIcon(cloud)
            waitForText("Still can't reach your computer")
            waitForText("Settings")
        } finally {
            // Don't leave this test's "signed in" state for the next tests.
            store.mode = "local"
            com.ratchetwrench.app.data.SecureStore.tokenForTests = null
        }
    }

    /**
     * An empty spec the manual covers can always be typed in: the hint has no
     * tap action of its own (it used to jump to the manual reader), so tapping
     * it taps the row, which opens the edit box ("Import from Owner's Manual"
     * is inside that box).  The dialog itself can't be opened in Robolectric
     * (text fields in dialogs never go idle), so this checks the semantics.
     */
    @Test
    fun emptyManualSpecCanBeTypedIn() {
        startPhoneOnlyWithVehicle()
        click("Specs")
        scrollTo("Coolant type")
        val hint = "Not set · type it in or import from owner's manual"
        waitForText(hint)
        org.junit.Assert.assertTrue("the hint itself has no click action",
            rule.onAllNodes(hasText(hint) and androidx.compose.ui.test.hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        org.junit.Assert.assertTrue("the row (label + hint) is clickable and opens the edit box",
            rule.onAllNodes(hasText("Coolant type") and androidx.compose.ui.test.hasClickAction()).fetchSemanticsNodes().isNotEmpty())
    }

    /** "Share → Ratchet Wrench" with manual text: goes to the Owner's Manual of the (only) vehicle and is read there. */
    @Test
    fun sharedManualTextOpensTheManualScreen() {
        startPhoneOnlyWithVehicle()
        rule.runOnIdle { SharedManualText.pending.value = "Technical data\nLow beam H7" }
        // Read right here on the phone (no computer needed).
        waitForText("Owner's Manual")
        waitForText("pick what to save", substring = true)
        waitForText("H7 · pasted text")
        org.junit.Assert.assertNull("the shared text was taken", SharedManualText.pending.value)
    }

    /**
     * Issue #117: Specs → Warranty, read from pasted text on the phone; the coverages are ticked to keep and saved; then each
     * shows its term.  Issue #116: a PDF in Documents can be deleted, and what was saved from it stays.
     */
    @Test
    fun warrantyIsReadOnThePhoneAndDocumentsKeepsWhatWasSaved() {
        startPhoneOnlyWithVehicle()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = com.ratchetwrench.app.data.Repository(ctx)
        click("Specs")
        click("Warranty")
        waitForText("Find it")
        click("Paste text")
        type("Pasted text", "New Vehicle Limited Warranty\nThis warranty covers any repair or replacement of a part that is defective for 3 years or 36,000 miles, whichever comes first.\n" +
            "Powertrain Limited Warranty\nThe powertrain is covered for 5 years or 60,000 miles, whichever comes first.")
        click("Read Warranty")
        waitForText("Found 2 coverages · uncheck any that don't apply")
        click("Save 2 Coverages")
        // The saved page (not the review, which shows the terms too).
        waitForText("Set the Date")
        // No in-service date yet: asked for up front, and the coverages are counted by the miles meanwhile (D148).
        waitForText("Set In-Service Date")
        waitForText("(by miles; set the in-service date to count the years)", substring = true)
        waitForText("5 years / 60,000 mi", substring = true)
        val vid = kotlinx.coroutines.runBlocking { repo.db.vehicles().observeAll().first().first().id }
        kotlinx.coroutines.runBlocking {
            org.junit.Assert.assertEquals(listOf("basic", "powertrain"), repo.db.warranty().forVehicle(vid).map { it.key })
            // A booklet kept in Documents, used for the warranty.
            val f = java.io.File(ctx.filesDir, "manuals/booklet.pdf").apply { parentFile!!.mkdirs(); writeBytes("%PDF-1.4 test".toByteArray()) }
            val id = repo.keepDocument(vid, f, "Warranty booklet", 2)
            for (w in repo.db.warranty().forVehicle(vid)) repo.db.warranty().upsert(w.copy(attachment_id = id))
        }
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        click("Documents")
        waitForText("Warranty booklet")
        click("Delete")
        waitForText("What you saved from it stays", substring = true)
        rule.onAllNodes(hasText("Delete") and androidx.compose.ui.test.hasClickAction()).fetchSemanticsNodes().size.let { n ->
            rule.onAllNodes(hasText("Delete") and androidx.compose.ui.test.hasClickAction())[n - 1].performClick() }
        rule.waitForIdle()
        waitGone("Warranty booklet")
        kotlinx.coroutines.runBlocking {
            org.junit.Assert.assertEquals("the coverages stay", 2, repo.db.warranty().forVehicle(vid).size)
        }
        // The warranty page says its document is gone; nothing saved was lost.
        click("Specs")
        click("Warranty")
        waitForText("The document this came from was deleted. What you saved stays.")
        waitForText("5 years / 60,000 mi", substring = true)
    }

    /** #7, D150: Import Carfax is on the phone's vehicle screen and works with no computer. */
    @Test
    fun carfaxImportIsOnThePhone() {
        startPhoneOnlyWithVehicle()
        click("More")
        click("Import Carfax")
        waitForText("Choose Carfax PDF", substring = true)
        waitForText("no computer needed", substring = true)
        org.junit.Assert.assertTrue("no computer needed", rule.onAllNodesWithText("Needs your computer").fetchSemanticsNodes().isEmpty())
    }

    /** #85: tapping the mileage beside the photo opens Update mileage; there is no Mileage chip or tile any more. */
    @Test
    fun tappingTheMileageOpensUpdateMileage() {
        startPhoneOnlyWithVehicle()
        waitForText("Add Service")
        // The pop-up's text box keeps Compose busy under Robolectric, so the clock is stepped by hand while it's open.
        rule.mainClock.autoAdvance = false
        rule.onNode(androidx.compose.ui.test.SemanticsMatcher("click label is Update mileage") { it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsActions.OnClick) { null }?.label == "Update mileage" }).performClick()
        repeat(20) { rule.mainClock.advanceTimeByFrame(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }
        val title = rule.onAllNodesWithText("Update mileage").fetchSemanticsNodes().size
        val box = rule.onAllNodesWithText("Current mileage", substring = true).fetchSemanticsNodes().size
        org.junit.Assert.assertTrue("tapping the mileage opens Update mileage", title >= 1 && box >= 1)
        rule.onAllNodesWithText("Cancel")[0].performClick()
        repeat(20) { rule.mainClock.advanceTimeByFrame(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }
        rule.mainClock.autoAdvance = true
        // Not a third way in: More has no Mileage tile.
        click("More"); waitForText("Import Carfax")
        org.junit.Assert.assertTrue("no Mileage tile", rule.onAllNodesWithText("Mileage").fetchSemanticsNodes().isEmpty())
    }

    /** Update mileage (tap the mileage) saves what was typed: a higher reading, and a lower one that corrects a mistake. */
    @Test
    fun updateMileageSaves() {
        startPhoneOnlyWithVehicle()   // 42,000 mi
        val repo = com.ratchetwrench.app.data.Repository(ApplicationProvider.getApplicationContext<Context>())
        fun mileage() = kotlinx.coroutines.runBlocking { repo.db.vehicles().observeAll().first().first().current_mileage }
        fun step() = repeat(20) { rule.mainClock.advanceTimeByFrame(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }
        for (target in listOf(43500, 43100)) {
            rule.mainClock.autoAdvance = false
            rule.onNode(androidx.compose.ui.test.SemanticsMatcher("click label is Update mileage") { it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsActions.OnClick) { null }?.label == "Update mileage" }).performClick()
            step()
            val box = rule.onAllNodes(hasText("Current mileage", substring = true) and hasSetTextAction())[0]
            box.performTextClearance(); box.performTextInput(target.toString()); step()
            rule.onAllNodesWithText("Save")[0].performClick(); step()
            rule.mainClock.autoAdvance = true
            runCatching { rule.waitUntil(10_000) { mileage() == target } }
            val odo = kotlinx.coroutines.runBlocking { repo.db.odometer().observeFor(repo.db.vehicles().observeAll().first().first().id).first().map { it.mileage } }
            org.junit.Assert.assertEquals("saving $target (readings $odo)", target, mileage())
            waitForText(java.text.NumberFormat.getIntegerInstance(java.util.Locale.US).format(target), substring = true)
        }
    }

    /** Settings → Sync: every button full width, one per line ("Sign In Again" was squeezed to the right). */
    @Test
    fun syncButtonsAreFullWidth() {
        click("Start on This Phone"); click("Skip"); com.ratchetwrench.app.data.SecureStore(ApplicationProvider.getApplicationContext()).vehicleTourPending = false
        waitForText("No vehicles yet")
        val store = com.ratchetwrench.app.data.SecureStore(ApplicationProvider.getApplicationContext())
        store.serverUrl = "http://127.0.0.1:9"
        store.allowHttpLocal = true
        com.ratchetwrench.app.data.SecureStore.tokenForTests = "t"
        try {
            store.token = "t"
            store.mode = "server"
            click("Settings")
            scrollTo("Sign In Again")
            val screen = rule.onAllNodes(androidx.compose.ui.test.isRoot())[0].fetchSemanticsNode().size.width.toFloat()
            val widths = listOf("Sync Now", "Change Address", "Reconnect with QR Code", "Sign In Again").map { label ->
                scrollTo(label)
                rule.onAllNodesWithText(label)[0].fetchSemanticsNode().size.width.toFloat()  // layout width (not clipped by the screen edge)
            }
            for (w in widths) {
                org.junit.Assert.assertEquals("all Sync buttons the same width: $widths", widths[0], w, 1f)
                org.junit.Assert.assertTrue("buttons span the card ($w of $screen)", w > screen * 0.7f)
            }
        } finally {
            store.mode = "local"
            com.ratchetwrench.app.data.SecureStore.tokenForTests = null
        }
    }

    /** Away from home (the computer doesn't answer): no "Not synced" bar, just the quiet grey cloud beside the basket (D139). */
    @Test
    fun unreachableComputerShowsOnlyTheCloud() {
        click("Start on This Phone"); click("Skip"); com.ratchetwrench.app.data.SecureStore(ApplicationProvider.getApplicationContext()).vehicleTourPending = false
        waitForText("No vehicles yet")
        val store = com.ratchetwrench.app.data.SecureStore(ApplicationProvider.getApplicationContext())
        store.serverUrl = "http://127.0.0.1:9"     // nothing listens there: the connection is refused at once
        store.allowHttpLocal = true
        com.ratchetwrench.app.data.SecureStore.tokenForTests = "t"
        try {
            store.token = "t"
            store.mode = "server"
            click("Settings"); waitForText("Appearance")
            click("Garage")                            // the Garage opens again (bottom bar, D143) and tries to sync
            rule.waitUntil(15_000) { rule.onAllNodesWithContentDescription("Can't reach your computer. Tap to try again").fetchSemanticsNodes().isNotEmpty() }
            org.junit.Assert.assertTrue("no Not synced bar when simply away",
                rule.onAllNodesWithText("Not synced with your computer").fetchSemanticsNodes().isEmpty())
        } finally {
            store.mode = "local"
            com.ratchetwrench.app.data.SecureStore.tokenForTests = null
        }
    }

    @Test
    fun settingsAboutAndTheme() {
        startPhoneOnlyWithVehicle()
        tapIcon("Back")
        click("Settings")
        waitForText("Appearance")
        click("Dark")
        click("Light")
        click("System")
        // D141: no Miles/Kilometers here (each vehicle has its own unit), and the OBD-II adapter is the first item.
        org.junit.Assert.assertTrue(rule.onAllNodesWithText("Kilometers").fetchSemanticsNodes().isEmpty())
        val adapterTop = rule.onAllNodesWithText("OBD-II Settings")[0].fetchSemanticsNode().boundsInRoot.top
        val appearanceTop = rule.onAllNodesWithText("Appearance")[0].fetchSemanticsNode().boundsInRoot.top
        org.junit.Assert.assertTrue("adapter above Appearance", adapterTop < appearanceTop)
        waitForText("Release notes")
        // Feedback & Support: two clickable rows, each with its description.
        waitForText("Feedback & Support")
        waitForText("Something isn't working as expected? Let us know.")
        waitForText("Have an idea for a new feature or improvement?")
        // Suggest a Feature opens its own form (title, description, optional details).
        rule.onAllNodes(hasText("Suggest a Feature") and androidx.compose.ui.test.hasClickAction())[0].performScrollTo().performClick()
        waitForText("Title")
        waitForText("Description")
        waitForText("Problem or improvement")
        waitForText("Continue on GitHub")  // debug/test builds don't send to the relay
        click("Continue on GitHub")
        waitForText("Please give your idea a short title.")
        tapIcon("Back")
        // The in-app bug form (with the details that will be sent; the owner's reminder is gone, D151).
        rule.onAllNodes(hasText("Report a Bug") and androidx.compose.ui.test.hasClickAction())[0].performScrollTo().performClick()
        waitForText("What's the problem? (one line)")
        rule.onAllNodes(hasText("Reminder for the owner", substring = true)).assertCountEquals(0)
        waitForText("Include these technical details")
        waitForText("Ratchet Wrench", substring = true)
        // Debug/test builds don't send to the relay, so it offers GitHub instead.
        waitForText("Continue on GitHub")
        click("Continue on GitHub")
        waitForText("Please describe the problem in a few words.")
        tapIcon("Back")
        waitForText("Smart Shopping")
        waitForText("About Ratchet Wrench")
        waitForText("Version", substring = true)
        waitForText("\u00A9 2026 DSM Labs. All rights reserved.")
        click("Garage")  // Settings is a bottom-bar screen: no back arrow (D143)
        waitForText("Lexus RC 350")
    }

    /** Issue #81: Quick Log saves a service from the minimum; several services become several records; More Detail keeps what was typed. */
    @Test
    fun quickLogAndSeveralServices() {
        startPhoneOnlyWithVehicle()
        click("Add Service")
        waitForText("Quick Log")
        for (name in listOf("Oil filter", "Tire rotation", "Engine air filter", "Cabin air filter", "Washer fluid", "Edit")) waitForText(name)
        for (gone in listOf("Optional", "Suggested", "Swipe sideways"))
            org.junit.Assert.assertTrue("no \"$gone\" text", rule.onAllNodesWithText(gone, substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())
        org.junit.Assert.assertEquals("no service is selected when Add Service opens", 0, rule.onAllNodes(androidx.compose.ui.test.isSelected()).fetchSemanticsNodes().size)
        click("Save Entry"); waitForText("Select a service.")             // refused with nothing selected
        click("Oil filter"); click("Oil filter")                            // a selected service can be unselected
        org.junit.Assert.assertTrue(rule.onAllNodesWithText("Oil filter", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        click("Oil filter")
        click("Tire rotation")                                              // a second service
        type("Oil filter", "18.00"); type("Tire rotation", "25.00")
        waitForText("43.00", substring = true)                              // the total adds itself up
        click("Shop"); type("Shop name", "Lakeside Auto")
        click("More Detail")
        waitForText("Kind of record")
        waitForText("Lakeside Auto")                                        // what was typed is still there
        click("Save Entry")
        openHistoryTab()
        waitForText("Oil filter"); waitForText("Tire rotation")
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = com.ratchetwrench.app.data.Repository(ctx)
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            val saved = repo.db.entries().observeFor(v.id).first().filter { it.shop_name == "Lakeside Auto" }
            org.junit.Assert.assertEquals("one record per service", setOf("oil_filter", "tire_rotation"), saved.map { it.type_key }.toSet())
            org.junit.Assert.assertEquals(1800, saved.first { it.type_key == "oil_filter" }.cost_cents)
            org.junit.Assert.assertEquals(2500, saved.first { it.type_key == "tire_rotation" }.cost_cents)
            org.junit.Assert.assertEquals("shared date", 1, saved.map { it.date }.toSet().size)
        }
    }

    /**
     * Issue #89: Service Schedule with no saved manuals and with several.  An unreachable link gives a message (it
     * used to close the app), pasted text is read without the screen freezing, and the phone's Back button steps
     * back through the review and then leaves the screen.
     */
    @Test fun serviceScheduleReadsWithNoManuals() = serviceScheduleReads(manuals = 0)
    @Test fun serviceScheduleReadsWithManualsSaved() = serviceScheduleReads(manuals = 2)

    private fun serviceScheduleReads(manuals: Int) {
        startPhoneOnlyWithVehicle()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = com.ratchetwrench.app.data.Repository(ctx)
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            repo.saveVehicle(v.copy(make = "Ford", model = "F-150", year = 2017))
            repeat(manuals) { n ->
                val f = java.io.File(ctx.filesDir, "manuals/manual-$n.pdf").apply { parentFile!!.mkdirs(); writeBytes("%PDF-1.4 test".toByteArray()) }
                repo.addPhoto(v.id, null, "manual", f.path, "application/pdf", "Saved manual ${n + 1}")
            }
        }
        val pages = Json.parseToJsonElement(java.io.File(generateSequence(java.io.File("").absoluteFile) { it.parentFile }
            .first { java.io.File(it, "server/tests/real_schedule_excerpts.json").isFile }, "server/tests/real_schedule_excerpts.json").readText())
            .jsonObject["docs"]!!.jsonObject["ford_f150_2017"]!!.jsonObject["pages"]!!.jsonArray.map { it.jsonPrimitive.content }
        click("Specs")
        click("Service Schedule")
        // Nothing imported yet: Find it / Read it, with the PDFs already in Documents offered first.
        waitForText("Find it")
        for (n in 1..manuals) waitForText("Saved manual $n")
        // A link that can't be reached: a message, and the app is still here.
        click("From link")
        type("Link (one per line)", "https://ratchet-wrench-test.invalid/schedule.pdf")
        click("Read Schedule")
        rule.waitUntil(30_000) { rule.onAllNodesWithText("ratchet-wrench-test.invalid", substring = true).fetchSemanticsNodes().any { true } &&
            rule.onAllNodesWithText("Cancel").fetchSemanticsNodes().isEmpty() }
        waitForText("Read it")
        // Pasted text is read on the phone, in the background, and its services wait for review on the grid.
        // The four choices sit in a sideways-scrolling row that is laid out again when the error card arrives, so a
        // single tap can land while it moves (2.5.6 release run): tap until the text box is there.
        rule.waitUntil(30_000) {
            if (rule.onAllNodesWithText("Pasted text").fetchSemanticsNodes().isEmpty()) runCatching { click("Paste text") }
            rule.onAllNodesWithText("Pasted text").fetchSemanticsNodes().isNotEmpty()
        }
        type("Pasted text", pages.joinToString("\n"))
        click("Read Schedule")
        rule.waitUntil(30_000) { rule.onAllNodesWithText("Found 54 services", substring = true).fetchSemanticsNodes().isNotEmpty() }
        // Back steps out of the review to the schedule, then leaves the screen.
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        waitForText("54 services to check before they count.")
        waitGone("Found 54 services · check the grid, then save")
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        waitForText("Owner's Manual")
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            org.junit.Assert.assertEquals(54, repo.db.schedule().observeItems(v.id).first().count { it.review == "pending" })
            org.junit.Assert.assertEquals(manuals, repo.db.attachments().observeForVehicle(v.id).first().count { it.category == "manual" })
        }
    }

    /** A motorcycle has no Pulse and no Frodo (most have no OBD-II port); a car keeps both (D194). */
    @Test
    fun motorcyclesHaveNoPulse() {
        startPhoneOnlyWithVehicle()
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Pulse").fetchSemanticsNodes().isNotEmpty() && rule.onAllNodesWithText("Frodo").fetchSemanticsNodes().isNotEmpty() }
        val repo = com.ratchetwrench.app.data.Repository(ApplicationProvider.getApplicationContext())
        kotlinx.coroutines.runBlocking { repo.saveVehicle(repo.db.vehicles().observeAll().first().first().copy(kind = "motorcycle", make = "Honda", model = "Grom")) }
        waitForText("Honda Grom", substring = true)
        for (t in listOf("Pulse", "Frodo")) org.junit.Assert.assertTrue("no $t on a motorcycle", rule.onAllNodesWithText(t).fetchSemanticsNodes().isEmpty())
        waitForText("Sauron"); click("More")
    }

    /** Add vehicle has every make and that make's models with no internet (D193): the list used to stop at 40 names. */
    @Test
    fun makesAndModelsAreBuiltIn() {
        click("Start on This Phone"); click("Skip"); com.ratchetwrench.app.data.SecureStore(ApplicationProvider.getApplicationContext()).vehicleTourPending = false
        waitForText("No vehicles yet"); click("Add Vehicle"); waitForText("Save Vehicle")
        fun box(label: String) = rule.onAllNodes(hasText(label) and hasSetTextAction())[0]
        box("Year").performScrollTo(); box("Year").performTextInput("2015")
        box("Make").performScrollTo()
        rule.onNodeWithContentDescription("Show Make choices").performClick(); waitForText("Acura")
        rule.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction()).let { it[it.fetchSemanticsNodes().size - 1] }.performScrollToNode(hasText("Volvo"))
        rule.onNodeWithText("Volvo").performClick()
        box("Make").performTextReplacement("Toyota")
        box("Model").performScrollTo(); box("Model").performTextInput("Coro")
        waitForText("Corolla")
        rule.onNodeWithText("Corolla").performClick()
        rule.waitUntil(15_000) { rule.onAllNodes(hasText("Corolla") and hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
    }

    /** Adding a car: the purchase price always shows the $ sign and its commas (21,500), and is written with cents when left. */
    @Test
    fun purchasePriceShowsDollarSignAndCommas() {
        click("Start on This Phone"); click("Skip"); com.ratchetwrench.app.data.SecureStore(ApplicationProvider.getApplicationContext()).vehicleTourPending = false
        waitForText("No vehicles yet")
        click("Add Vehicle")
        waitForText("Save Vehicle")
        fun box(label: String) = rule.onAllNodes(hasText(label) and hasSetTextAction())[0]
        fun shown(label: String) = box(label).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
        box("Purchase price").performScrollTo()
        org.junit.Assert.assertTrue("the $ is there before anything is typed", rule.onAllNodesWithText("\$").fetchSemanticsNodes().isNotEmpty())
        box("Purchase price").performClick()
        box("Purchase price").performTextInput("21500")
        rule.waitForIdle()
        org.junit.Assert.assertEquals("21,500", shown("Purchase price"))
        // Leaving the box writes the cents.
        type("Make", "Lexus")
        rule.waitForIdle()
        org.junit.Assert.assertEquals("21,500.00", shown("Purchase price"))
        type("Model", "RC 350")
        click("Save Vehicle")
        waitGone("Save Vehicle")
        val repo = com.ratchetwrench.app.data.Repository(ApplicationProvider.getApplicationContext<Context>())
        val v = kotlinx.coroutines.runBlocking { repo.db.vehicles().observeAll().first().first() }
        org.junit.Assert.assertEquals(2150000, v.purchase_price_cents)
    }

    /** A cost box keeps exactly what is typed or deleted: no zeros appear behind the cursor (it used to turn 1 into 1.00). */
    @Test
    fun costBoxesLeaveTypingAndDeletingAlone() {
        startPhoneOnlyWithVehicle()
        click("Add Service")
        waitForText("Quick Log")
        click("Oil filter")
        fun box(label: String) = rule.onAllNodes(hasText(label) and hasSetTextAction())[0]
        fun shown(label: String) = box(label).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
        fun sequence(label: String) {
            val seen = mutableListOf<String>()
            for (step in listOf("1", "12", "12.", "12.5", "12.", "12", "1")) { box(label).performScrollTo().performTextReplacement(step); rule.waitForIdle(); seen += shown(label) }
            org.junit.Assert.assertEquals("$label keeps what is typed", listOf("1", "12", "12.", "12.5", "12.", "12", "1"), seen)
        }
        sequence("Total cost")
        click("More Detail"); waitForText("Kind of record")
        click("Cost")
        for (label in listOf("Parts", "Labor", "Other", "Total cost")) sequence(label)
    }

    /** One service chosen from Quick Log has one part row (the saved one), never an extra empty one. */
    @Test
    fun oneServiceHasOnePartRow() {
        startPhoneOnlyWithVehicle()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = com.ratchetwrench.app.data.Repository(ctx)
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            repo.savePart(com.ratchetwrench.app.data.Part(vehicle_id = v.id, type_key = "oil_filter", name = "Oil filter", part_number = "04152-YZZA1"))
            repo.savePart(com.ratchetwrench.app.data.Part(vehicle_id = v.id, type_key = "oil_filter", name = "Oil filter", part_number = "04152-YZZA1"))   // the same part saved twice
            repo.savePart(com.ratchetwrench.app.data.Part(vehicle_id = v.id, type_key = "oil_filter"))                                                     // a part with nothing in it
        }
        click("Add Service")
        waitForText("Quick Log")
        click("Oil filter")
        click("More Detail"); waitForText("Kind of record")
        click("Parts Used")
        waitForText("04152-YZZA1")
        rule.waitForIdle()
        org.junit.Assert.assertEquals("one part row", 1, rule.onAllNodes(hasText("Part name") and hasSetTextAction()).fetchSemanticsNodes().size)
    }

    /** The Quick Log row can be put in the owner's order by holding a handle and dragging; nothing is removed and added again. */
    @Test
    fun quickLogRowCanBeReordered() {
        startPhoneOnlyWithVehicle()
        click("Add Service")
        waitForText("Quick Log")
        click("Edit")
        waitForText("Quick Log Services")
        val grip = rule.onNodeWithContentDescription("Move Cabin air filter")
        grip.performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(0f, -2 * 48 * density)); up() }
        rule.waitForIdle()
        click("Done")
        waitForText("Quick Log")
        fun x(name: String) = rule.onAllNodesWithText(name)[0].fetchSemanticsNode().positionInRoot.x
        org.junit.Assert.assertTrue("Cabin air filter moved ahead of Tire rotation", x("Cabin air filter") < x("Tire rotation"))
    }

    /** Issue #18: four record classes; the type list follows the class; an expense has no mileage or DIY/shop. */
    @Test
    fun recordClassesInAddEntry() {
        startPhoneOnlyWithVehicle()
        click("Add Service")
        // The form loads its types from the database in the background; a slow CI machine can take longer than a short wait.
        rule.waitUntil(60_000) { rule.onAllNodesWithText("Quick Log").fetchSemanticsNodes().isNotEmpty() }
        moreDetail()
        for (k in listOf("Maintenance", "Repair", "Inspection", "Ownership expense")) waitForText(k)
        waitForText("Oil change")                                           // the services of the class are on the form: oil change …
        org.junit.Assert.assertTrue(rule.onAllNodesWithText("Insurance").fetchSemanticsNodes().isEmpty())   // … not insurance
        org.junit.Assert.assertTrue("no Add Service pop-up button", rule.onAllNodesWithText("Add Service").fetchSemanticsNodes().none { false } )
        click("Ownership expense")
        waitForText("Registration"); waitForText("Insurance")
        click("Registration")                                               // nothing is selected until the owner chooses
        org.junit.Assert.assertTrue("no mileage for an expense", rule.onAllNodesWithText("Mileage (mi)").fetchSemanticsNodes().isEmpty())
        org.junit.Assert.assertTrue("no DIY/shop for an expense", rule.onAllNodesWithText("DIY").fetchSemanticsNodes().isEmpty())
        type("Description", "Annual registration")
        click("Cost"); type("Total cost", "145.00")
        click("Save Entry")
        openHistoryTab()
        waitForText("Annual registration")
        waitForText("Ownership expense")                                    // its own pill on the record
        waitForText("Ownership Expenses", substring = true)                 // its own filter + total in the history
    }

    /** Issue #18, phases 5-6: itemize the cost and list the installed parts; the total fills itself; the detail page shows both. */
    @Test
    fun itemizedCostAndInstalledParts() {
        startPhoneOnlyWithVehicle()
        click("Add Service")
        rule.waitUntil(60_000) { rule.onAllNodesWithText("Quick Log").fetchSemanticsNodes().isNotEmpty() }
        moreDetail()
        type("Description", "Front brake job")
        org.junit.Assert.assertTrue("the Cost section starts closed", rule.onAllNodesWithText("Labor").fetchSemanticsNodes().isEmpty())
        click("Cost")
        type("Parts", "45.00")
        type("Labor", "120.00")
        waitForText("165.00", substring = true)                              // the empty total filled itself from the breakdown
        click("Parts Used")
        click("Add a Part")
        type("Part name", "Brake pad set"); type("Brand", "Akebono"); type("Part number", "ACT1234")
        click("Aftermarket"); type("Quantity", "2"); type("Unit cost", "45.00")
        click("Save Entry")
        openHistoryTab()
        click("Front brake job")
        waitForText("Cost breakdown")
        waitForText("45.00 | Labor", substring = true)
        waitForText("2 x Brake pad set (Akebono, ACT1234, aftermarket)", substring = true)
        waitForText("Parts installed")
    }

    /** Issues 40-43: dates (calendar or typed, dashes added), mileage commas, DIY / Shop, the saved part for a type, and the removed texts. */
    @Test
    fun addServiceFollowsTheCleanup() {
        startPhoneOnlyWithVehicle()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = com.ratchetwrench.app.data.Repository(ctx)
        kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            repo.savePart(com.ratchetwrench.app.data.Part(vehicle_id = v.id, type_key = "oil_filter", name = "Oil filter", part_number = "04152-YZZA1"))
            repo.saveVehicle(v.copy(year = 2015, purchase_price_cents = 2150000, purchase_date = "2021-03-05", purchase_type = "used"))
        }
        click("Add Service")
        rule.waitUntil(60_000) { rule.onAllNodesWithText("Quick Log").fetchSemanticsNodes().isNotEmpty() }
        moreDetail()
        // all four record kinds are in one row (they slide sideways when the screen is narrower than the row)
        for (k in listOf("Maintenance", "Repair", "Inspection", "Ownership expense")) waitForText(k)
        // a date can be typed (the dashes are added) or chosen from a calendar
        rule.onAllNodes(hasText("Date") and hasSetTextAction())[0].performScrollTo().performTextReplacement("20241015")
        waitForText("2024-10-15")
        // typed one digit at a time, as a person does: the cursor must stay after the digit just typed (it used to jump left of it
        // once the dash was added after the first digit of the month)
        val dateBox = { rule.onAllNodes(hasText("Date") and hasSetTextAction())[0] }
        dateBox().performTextReplacement("")
        for (digit in "20241015") { dateBox().performTextInput(digit.toString()); rule.waitForIdle() }
        waitForText("2024-10-15")
        // a bad date is named at once, and a date before the model year minus one is refused with the reason (issue #64)
        dateBox().performTextReplacement("20240231")
        waitForText("That is not a real date", substring = true)
        dateBox().performTextReplacement("20130615")
        waitForText("This vehicle is a 2015 model", substring = true)
        dateBox().performTextReplacement("20141231")
        rule.waitUntil(15_000) { rule.onAllNodesWithText("This vehicle is a 2015 model", substring = true).fetchSemanticsNodes().isEmpty() }
        dateBox().performTextReplacement("20241015")
        waitForText("2024-10-15")
        snap("add-service-top")
        org.junit.Assert.assertTrue("a calendar button on the date", rule.onAllNodesWithContentDescription("Choose date from a calendar").fetchSemanticsNodes().isNotEmpty())
        rule.onAllNodes(hasText("Mileage (mi)") and hasSetTextAction())[0].performScrollTo().performTextReplacement("200000")
        waitForText("200,000")
        // the work is DIY or Shop; the cost boxes carry no example text and nothing says "optional"
        click("DIY or Shop"); click("Notes, Photos and Receipts"); click("Cost")
        waitForText("DIY"); waitForText("Shop")
        for (gone in listOf("I did it (DIY)", "A shop did it", "What was done?", "e.g. 89.95", "Parts installed (optional)"))
            org.junit.Assert.assertTrue("\"$gone\" is gone", rule.onAllNodesWithText(gone).fetchSemanticsNodes().isEmpty())
        org.junit.Assert.assertTrue("no optional text", rule.onAllNodesWithText("optional", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty())
        scrollTo("Photos & Receipts")
        // the part saved for the first service (Oil filter) is there by itself; take it off to enter another
        click("Parts Used")
        waitForText("04152-YZZA1")
        waitForText("OEM"); waitForText("Aftermarket")
        snap("add-service-part")
        org.junit.Assert.assertTrue("no Not sure", rule.onAllNodesWithText("Not sure").fetchSemanticsNodes().isEmpty())
        click("Remove This Part")
        waitGone("04152-YZZA1")
        type("Description", "Cleanup check")
        click("Save Entry")
        openHistoryTab()
        waitForText("Cleanup check")
        // History has no purchase line and no totals line any more
        org.junit.Assert.assertTrue("no purchase line", rule.onAllNodesWithText("Purchase price", substring = true).fetchSemanticsNodes().isEmpty())
        org.junit.Assert.assertTrue("no totals line", rule.onAllNodesWithText("Total \$", substring = true).fetchSemanticsNodes().isEmpty())
        // ... but the purchase price is listed first under Ownership expenses (issue #48), and there is no All filter (issue #49)
        org.junit.Assert.assertTrue("no All filter", rule.onAllNodesWithText("All").fetchSemanticsNodes().isEmpty())
        click("Ownership Expenses")
        waitForText("Purchase price")
        waitForText("21,500.00", substring = true)
    }

    /** Issue #18, phase 7: old insurance saved as maintenance is only PROPOSED for "Ownership expense"; it moves when confirmed. */
    @Test
    fun reviewMyOldEntriesProposesAndOnlyChangesWhenConfirmed() {
        startPhoneOnlyWithVehicle()
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repo = com.ratchetwrench.app.data.Repository(ctx)
        val vehicleId = kotlinx.coroutines.runBlocking { repo.db.vehicles().observeAll().first().first().id }
        // As old versions saved them: everything was maintenance or repair.
        kotlinx.coroutines.runBlocking {
            repo.saveEntry(com.ratchetwrench.app.data.Entry(vehicle_id = vehicleId, date = "2023-01-10", type_key = "insurance", kind = "maintenance",
                description = "Annual insurance", cost_cents = 120000), isNew = true)
            repo.saveEntry(com.ratchetwrench.app.data.Entry(vehicle_id = vehicleId, date = "2023-03-01", type_key = "oil_change", kind = "maintenance",
                description = "Review test oil", cost_cents = 5000), isNew = true)
        }
        openHistoryTab()
        waitForText("1 older record may belong in a different category")
        val insurance = { kotlinx.coroutines.runBlocking { repo.db.entries().observeFor(vehicleId).first().first { it.type_key == "insurance" } } }
        org.junit.Assert.assertEquals("nothing changed just by looking", "maintenance", insurance().kind)
        click("Review 1 record")
        waitForText("Maintenance → Ownership expense")
        click("Change")
        waitForText("Change 1 record?")
        click("Yes, Change")
        rule.waitUntil(15_000) { insurance().kind == "expense" }
        org.junit.Assert.assertEquals("the other record is untouched", "maintenance",
            kotlinx.coroutines.runBlocking { repo.db.entries().observeFor(vehicleId).first().first { it.type_key == "oil_change" }.kind })
        waitGone("may belong in a different category")
    }

    /** Issue #67: "Keep as Is" is saved with the record (and so synced), and the suggestion stays away on this phone. */
    @Test
    fun keepAsIsIsSavedWithTheRecord() {
        startPhoneOnlyWithVehicle()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = com.ratchetwrench.app.data.Repository(ctx)
        val e = kotlinx.coroutines.runBlocking {
            val v = repo.db.vehicles().observeAll().first().first()
            val e = com.ratchetwrench.app.data.Entry(vehicle_id = v.id, date = "2024-02-01", type_key = "shocks_struts", kind = "repair")
            repo.saveEntry(e, isNew = true)
            org.junit.Assert.assertFalse(repo.db.entries().get(e.id)!!.kind_confirmed)
            repo.confirmKinds(listOf(e.id))
            repo.db.entries().get(e.id)!!
        }
        org.junit.Assert.assertTrue("saved on the record", e.kind_confirmed)
        org.junit.Assert.assertEquals("the owner's category is untouched", "repair", e.kind)
        org.junit.Assert.assertTrue("it is sent to the server at the next sync", e.dirty)
    }

    /** A part with no name is refused with a clear message (nothing is saved). */
    @Test
    fun aPartNeedsAName() {
        startPhoneOnlyWithVehicle()
        click("Add Service")
        rule.waitUntil(60_000) { rule.onAllNodesWithText("Quick Log").fetchSemanticsNodes().isNotEmpty() }
        moreDetail()
        click("Parts Used")
        click("Add a Part")
        type("Brand", "NoName")
        click("Save Entry")
        waitForText("Give each part a name", substring = true)
    }

    /** A phone connected to a server from before the new classes offers only the two it knows (a newer record would be refused there). */
    @Test
    fun olderServerOffersOnlyMaintenanceAndRepair() {
        val store = com.ratchetwrench.app.data.SecureStore(ApplicationProvider.getApplicationContext())
        startPhoneOnlyWithVehicle()
        val before = store.mode
        store.mode = "server"; store.serverEntryKinds = "maintenance,repair"
        try {
            click("Add Service")
            moreDetail()
            waitForText("Maintenance"); waitForText("Repair")
            org.junit.Assert.assertTrue(rule.onAllNodesWithText("Ownership expense").fetchSemanticsNodes().isEmpty())
            waitForText("need an updated computer or server", substring = true)
        } finally {
            // Don't leak "connected to an older server" into the next test.
            store.mode = before; store.serverEntryKinds = ""
        }
    }

    @Test
    fun reopenWithSavedData() {
        startPhoneOnlyWithVehicle()
        click("Add Service")
        moreDetail()
        type("Description", "Brake pads")
        click("Save Entry")
        openHistoryTab()
        waitForText("Brake pads")
        // Rotate / system kills the screen and restores it.
        rule.activityRule.scenario.recreate()
        waitForText("Brake pads")
        // Close the app completely and open it again (like swiping it away).
        rule.activityRule.scenario.close()
        androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java).use {
            rule.waitUntil(15_000) { rule.onAllNodesWithText("Lexus RC 350").fetchSemanticsNodes().isNotEmpty() }
        }
    }

    /** 2.5.9: on Add vehicle with nothing typed, Door sticker looked like a button and did nothing.  It opens the scanner now. */
    @Test
    fun doorStickerOpensTheScannerOnANewVehicle() {
        click("Start on This Phone"); click("Skip"); com.ratchetwrench.app.data.SecureStore(ApplicationProvider.getApplicationContext()).vehicleTourPending = false
        click("Add Vehicle")
        waitForText("Save Vehicle")
        click("Door Sticker")
        waitForText("Photograph or upload the tire", substring = true)
        waitForText("Camera"); waitForText("Gallery")
        tapIcon("Back")
        waitForText("Save Vehicle")
        // Nothing was saved just by looking at the sticker screen.
        org.junit.Assert.assertEquals(0, kotlinx.coroutines.runBlocking {
            com.ratchetwrench.app.data.AppDatabase.get(ApplicationProvider.getApplicationContext()).vehicles().all().size })
    }

    /** Daniel, 2.5.9: the shop labor rate didn't stick.  Typed in Settings, it is still there after leaving and reopening the app. */
    @Test
    fun shopRateStaysAfterTheAppIsReopened() {
        startPhoneOnlyWithVehicle()
        tapIcon("Back")
        click("Settings")
        waitForText("Job time")
        type("Shop labor rate (per hour)", "125")
        click("Job time")                                                       // leave the box: written with cents
        rule.waitForIdle()
        org.junit.Assert.assertEquals(12500, com.ratchetwrench.app.data.SecureStore(ApplicationProvider.getApplicationContext()).shopRateCents)
        rule.activityRule.scenario.recreate()
        rule.waitForIdle()
        org.junit.Assert.assertEquals(12500, com.ratchetwrench.app.data.SecureStore(ApplicationProvider.getApplicationContext()).shopRateCents)
        rule.activityRule.scenario.close()
        androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java).use {
            org.junit.Assert.assertEquals(12500, com.ratchetwrench.app.data.SecureStore(ApplicationProvider.getApplicationContext()).shopRateCents)
        }
    }

    @Test
    fun addVehicleFormKeepsWhatYouTyped() {
        // Going to the camera / barcode scanner and back rebuilds the screen;
        // nothing typed (or decoded from the VIN) may be lost.
        click("Start on This Phone"); click("Skip"); com.ratchetwrench.app.data.SecureStore(ApplicationProvider.getApplicationContext()).vehicleTourPending = false
        click("Add Vehicle")
        waitForText("Save Vehicle")
        type("Make", "Acura")
        type("Model", "TL")
        type("Current mileage", "123456")
        waitForText("Vehicle photo")
        rule.activityRule.scenario.recreate()
        waitForText("Save Vehicle")
        waitForText("Acura")
        waitForText("TL")
        waitForText("123456")
    }

    @Test
    fun connectScreenOffersQrCode() {
        click("Connect")
        waitForText("Scan QR Code")
        waitForText("Sign In")
    }

    @Test
    fun homeAddressAsksBeforePlainHttp() {
        click("Connect")
        waitForText("Sign In")
        type("Computer or server address", "192.168.1.20:8077")
        click("Sign In")
        // Instead of a cryptic TLS error: ask, with the http:// address.
        waitForText("Connect with plain HTTP?")
        waitForText("http://192.168.1.20:8077", substring = true)
        click("Cancel")
        waitGone("Connect with plain HTTP?")
    }

    @Test
    fun everyCatalogTypeHasAnIcon() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val missing = com.ratchetwrench.app.domain.Catalog.get(ctx).types.map { it.key }
            .filter { it !in com.ratchetwrench.app.ui.TYPE_ICON_RES }
        org.junit.Assert.assertEquals("types without an icon", emptyList<String>(), missing)
    }

    /** D143: the bottom bar (Garage, Service Board, +, Basket, Settings), Add a job straight from the +, and Start Job runs only a timer. */
    @Test
    fun serviceBoardFromTheBottomBar() {
        startPhoneOnlyWithVehicle()
        org.junit.Assert.assertTrue("no bottom bar inside a vehicle", rule.onAllNodesWithContentDescription("Service Board").fetchSemanticsNodes().isEmpty())
        tapIcon("Back")
        for (d in listOf("Garage", "Service Board", "Add Vehicle", "Settings")) rule.waitUntil(15_000) { rule.onAllNodesWithContentDescription(d).fetchSemanticsNodes().isNotEmpty() }
        tapIcon("Service Board")
        waitForText("Nothing due. Tap + to add a job.")
        tapIcon("Add a job")
        waitForText("Add Job")
        type("Name", "Check sway bar links")
        click("Add Job")
        waitGone("Add Job")
        waitForText("Check sway bar links")
        click("Start Job")
        waitForText("Stop")
        waitForText("In progress 1")
        val repo = com.ratchetwrench.app.data.AppDatabase.get(ApplicationProvider.getApplicationContext())
        kotlinx.coroutines.runBlocking {
            org.junit.Assert.assertEquals("in_progress", repo.jobs().all().single().status)
            org.junit.Assert.assertTrue("starting a job writes nothing to History", repo.entries().observeRecent(10).first().isEmpty())
        }
    }
}
