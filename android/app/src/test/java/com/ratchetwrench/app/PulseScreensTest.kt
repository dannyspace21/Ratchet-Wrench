// PulseScreensTest.kt — Pulse on the phone (D141), driven end to end with the built-in demo adapter: Settings > OBD-II Settings,
// connecting from the Pulse tab, the green light and its quick look, Trouble codes (Add to History, one code's page, Clear Codes with its
// engine-off check), Trips and Health, the widgets,
// History > Diagnostics, Frodo, the Reminders code card and the Garage line.  A real adapter and car can't run here.
package com.ratchetwrench.app

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import com.ratchetwrench.app.data.Pulse
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The magnifying glass Android shows over held text needs a real display surface, which these tests don't have. */
@org.robolectric.annotation.Implements(android.widget.Magnifier::class)
class NoMagnifier {
    @org.robolectric.annotation.Implementation fun show(x: Float, y: Float) = Unit
    @org.robolectric.annotation.Implementation fun show(x: Float, y: Float, mx: Float, my: Float) = Unit
    @org.robolectric.annotation.Implementation fun update() = Unit
    @org.robolectric.annotation.Implementation fun dismiss() = Unit
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TestApp::class, qualifiers = "w411dp-h891dp-xxhdpi", shadows = [NoMagnifier::class])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class PulseScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @After fun stop() { Pulse.disconnect(); Pulse.MISFIRE_EVERY_MS = 4_000L; com.ratchetwrench.app.ui.screens.pulse.PulseJump.run { to = ""; leak = null } }

    private fun waitForText(text: String, substring: Boolean = false) {
        try {
            rule.waitUntil(15_000) { rule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            throw AssertionError("\"$text\" never appeared. Screen:\n" +
                runCatching { rule.onAllNodes(androidx.compose.ui.test.isRoot()).let { r -> (0 until r.fetchSemanticsNodes().size).joinToString("\n") { r[it].printToString() } } }.getOrDefault(""), e)
        }
    }

    private fun click(text: String, substring: Boolean = false) {
        val m = hasText(text, substring = substring) or hasContentDescription(text)
        try { rule.waitUntil(15_000) { rule.onAllNodes(m).fetchSemanticsNodes().isNotEmpty() } } catch (e: Throwable) { waitForText(text, substring) }
        val n = rule.onAllNodes(m)[0]
        runCatching { n.performScrollTo() }
        n.performClick()
        rule.waitForIdle()
    }

    private fun scrollTo(text: String, substring: Boolean = false) {
        rule.waitForIdle()
        val lists = rule.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())
        for (i in 0 until lists.fetchSemanticsNodes().size)
            if (runCatching { lists[i].performScrollToNode(hasText(text, substring = substring)) }.isSuccess) break
        waitForText(text, substring)
    }

    /** For reviewing the design: build/pulse-shots/<name>.png */
    private fun snap(name: String) {
        rule.waitForIdle()
        // a sheet or a dialog is its own window: save each one
        val roots = rule.onAllNodes(androidx.compose.ui.test.isRoot())
        val dir = java.io.File("build/pulse-shots").apply { mkdirs() }
        for (i in 0 until roots.fetchSemanticsNodes().size) {
            val img = roots[i].captureToImage().asAndroidBitmap()
            java.io.FileOutputStream(java.io.File(dir, if (i == 0) "$name.png" else "$name-$i.png")).use { img.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun type(label: String, text: String) {
        waitForText(label)
        rule.onAllNodes(hasText(label) and hasSetTextAction())[0].performScrollTo().performTextInput(text)
    }

    /** Hold [text], as on a phone: its first word is selected, and Copy puts it on the clipboard. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    private fun copies(text: String, word: String) {
        val clip = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>().getSystemService(android.content.ClipboardManager::class.java)
        clip.setPrimaryClip(android.content.ClipData.newPlainText("", ""))
        val n = rule.onAllNodes(hasText(text), useUnmergedTree = true)[0]
        runCatching { n.performScrollTo() }
        n.performTouchInput { longClick(androidx.compose.ui.geometry.Offset(4f, height / 2f)) }
        rule.waitForIdle()
        n.performKeyInput { keyDown(androidx.compose.ui.input.key.Key.CtrlLeft); keyDown(androidx.compose.ui.input.key.Key.C); keyUp(androidx.compose.ui.input.key.Key.C); keyUp(androidx.compose.ui.input.key.Key.CtrlLeft) }
        rule.waitForIdle()
        org.junit.Assert.assertEquals("holding \"$text\"", word, clip.primaryClip?.getItemAt(0)?.text?.toString())
    }

    private fun startWithVehicle() {
        click("Start on This Phone"); click("Skip"); com.ratchetwrench.app.data.SecureStore(androidx.test.core.app.ApplicationProvider.getApplicationContext()).vehicleTourPending = false
        waitForText("No vehicles yet")
        click("Add Vehicle")
        waitForText("Save Vehicle")
        type("Make", "Lexus"); type("Model", "RC 350"); type("Current mileage", "42000")
        click("Save Vehicle")
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Save Vehicle").fetchSemanticsNodes().isEmpty() }
        waitForText("Add Service")
    }

    /** Settings > OBD-II Settings: choose the demo adapter and check it. */
    private fun chooseDemoAdapter() {
        rule.onAllNodesWithContentDescription("Back")[0].performClick(); rule.waitForIdle()
        click("Settings")
        waitForText("OBD-II Settings"); snap("0-settings")
        click("OBD-II Settings")
        waitForText("Plug in once")
        // The demo adapter is for tests only (D208): not on the screen, and neither is a switch for the code check.
        for (gone in listOf("Demo adapter", "Check for codes when the car is on")) org.junit.Assert.assertTrue(gone, rule.onAllNodesWithText(gone).fetchSemanticsNodes().isEmpty())
        rule.onAllNodesWithContentDescription("Back")[0].performClick(); rule.waitForIdle()
        com.ratchetwrench.app.data.SecureStore(androidx.test.core.app.ApplicationProvider.getApplicationContext()).apply { obdAddress = "demo"; obdName = "Demo adapter" }
        click("OBD-II Settings")
        click("Check Adapter")
        waitForText("Adapter answered · 21 values this car reports")
        snap("1-adapter")
        click("Open Connection Logs")
        waitForText("Copy All Logs"); waitForText("Last connection"); waitForText("Answer speed"); snap("1b-connection-details")
        click("Copy All Logs"); waitForText("Copied")
        rule.onAllNodesWithContentDescription("Back")[0].performClick(); rule.waitForIdle()
        waitForText("Plug in once")
        rule.onAllNodesWithContentDescription("Back")[0].performClick(); rule.waitForIdle()
        waitForText("Demo adapter")                       // Settings now names the adapter
        click("Garage"); rule.waitForIdle()               // Settings is a main screen: the bottom bar goes back to the Garage (D143)
    }

    private fun connectFromPulseTab() {
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Lexus", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("Lexus", substring = true)[0].performClick(); rule.waitForIdle()
        org.junit.Assert.assertTrue("no light before connecting", rule.onAllNodesWithContentDescription("Adapter connected").fetchSemanticsNodes().isEmpty())
        click("Pulse")
        click("Connect")
        waitForText("All readings"); waitForText("Main")
        waitForText("2 trouble codes", substring = true)
    }

    @Test
    fun connectReadAddToHistoryAndClearCodes() {
        startWithVehicle()
        chooseDemoAdapter()
        connectFromPulseTab()
        // while connected, the connection is behind the green light
        org.junit.Assert.assertTrue(rule.onAllNodesWithText("Connected · Demo adapter").fetchSemanticsNodes().isEmpty())
        waitForText("Engine speed")
        snap("3-pulse-tab")
        click("All, not selected")
        scrollTo("Transmission fluid")                    // a Lexus: the manufacturer's own reading
        scrollTo("O2 bank 1 sensor 2")
        snap("3b-pulse-more")
        // the green light, and its quick look
        rule.waitUntil(15_000) { rule.onAllNodesWithContentDescription("Adapter connected").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithContentDescription("Adapter connected")[0].performClick(); rule.waitForIdle()
        waitForText("Connected · Demo adapter"); waitForText("Open Pulse"); waitForText("Disconnect"); waitForText("Coolant")
        rule.mainClock.advanceTimeBy(1000); snap("4-quick-look")
        click("Open Pulse")
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Open Pulse").fetchSemanticsNodes().isEmpty() }
        // Trouble codes: one list with meanings and the freeze frame
        scrollTo("2 trouble codes"); click("2 trouble codes")   // back up: the readings are a long list now
        waitForText("Trouble codes")
        waitForText("P0420"); waitForText("P0171")
        waitForText("Catalytic converter efficiency below threshold (bank 1)")
        snap("5-trouble-codes")
        scrollTo("FREEZE FRAME", substring = true)
        // one code: what it means, and the search for this car
        scrollTo("P0420"); click("P0420")
        waitForText("Can I keep driving?"); waitForText("Search How to Fix It")
        waitForText("Lexus RC 350 P0420", substring = true)
        snap("5b-code")
        rule.onAllNodesWithContentDescription("Back")[0].performClick(); rule.waitForIdle()
        click("Add to History")
        waitForText("In History")
        // Clear Codes: not while the engine runs
        rule.onAllNodes(hasText("Clear Codes") and hasClickAction())[0].performClick(); rule.waitForIdle()
        waitForText("Turn the engine off first"); waitForText("Engine Off")
        snap("6-engine-off")
        rule.onAllNodesWithContentDescription("Turn the key to ON")[0].performClick()
        waitForText("Ready to clear", substring = true)
        snap("6b-ready")
        rule.onAllNodes(hasText("Clear Codes") and hasClickAction()).let { it[it.fetchSemanticsNodes().size - 1] }.performClick()
        waitForText("Check engine light is off")
        snap("6c-cleared")
        click("See in History")
        // History > Diagnostics shows the codes (cleared) and the clear, which opens
        waitForText("Codes cleared")
        waitForText("P0420 · Catalytic", substring = true)
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Cleared").fetchSemanticsNodes().size >= 2 }
        snap("7-history-diagnostics")
        click("Codes cleared")
        waitForText("Came back?"); waitForText("Work done since")
        snap("7b-clear")
        click("Close")
        // Frodo counts them; Metrics has nothing from Pulse (D192)
        click("Metrics")
        waitForText("No history yet")
        check(rule.onAllNodesWithText("Times cleared").fetchSemanticsNodes().isEmpty()) { "Metrics still shows the Diagnostics card" }
        snap("8-metrics")
        click("Frodo")
        waitForText("Will It Work, Frodo?")
        snap("9-frodo")
        click("Trouble Codes")
        waitForText("When the codes were cleared")
        snap("9b-frodo-codes")
        // Disconnect: the light goes away
        click("Pulse")
        waitForText("Main")
        rule.onAllNodesWithContentDescription("Adapter connected")[0].performClick(); rule.waitForIdle()
        click("Disconnect")
        rule.waitUntil(15_000) { rule.onAllNodesWithContentDescription("Adapter connected").fetchSemanticsNodes().isEmpty() }
    }

    /** Two saved drives and a rear O2 sensor that began to swing: Trips and Health, and the baseline clear with no codes. */
    @Test
    fun tripsHealthAndACleanBaseline() {
        startWithVehicle()
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val db = com.ratchetwrench.app.data.AppDatabase.get(ctx)
        val v = kotlinx.coroutines.runBlocking {
            val v = db.vehicles().all().single(); val now = System.currentTimeMillis()
            for ((d, day) in listOf(10L, 2L).withIndex()) for (m in 0..12) db.diag().putSnapshot(com.ratchetwrench.app.data.ObdSnapshot(vehicle_id = v.id,
                at = java.time.Instant.ofEpochMilli(now - day * 86_400_000 + m * 60_000).toString(),
                readings = "rpm=1800;speed=90;coolant=${60 + m * 3};load=30;voltage=14.1;o2b1s2_v=${if (d == 1) 0.1 + 0.6 * (m % 2) else 0.62};trip_km=${m * 1.5};trip_l=${m * 0.12};trip_idle=30;trip_top=95"))
            v
        }
        chooseDemoAdapter()
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Lexus", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("Lexus", substring = true)[0].performClick(); rule.waitForIdle()
        click("Pulse")
        waitForText("Clear Codes"); waitForText("Add Service")
        click("Trips")
        waitForText("Last trip"); waitForText("Miles driven")
        snap("10-trips")
        click("Last trip")
        waitForText("Your average"); waitForText("Top speed")
        snap("10b-trip")
        click("Close")
        click("Health")
        waitForText("1 thing to keep an eye on"); waitForText("Rear O2 sensor", substring = true)
        snap("11-health")
        rule.onAllNodesWithText("Rear O2 sensor", substring = true)[0].performClick()
        waitForText("Add Reminder")
        snap("11b-sign")
        // what is behind it: the readings, when, and what the car was doing; and its words can be held and copied (D202)
        waitForText("What it is based on"); waitForText("Highest:", substring = true); waitForText("Lowest: 0.1", substring = true); waitForText("Speed 56 mph", substring = true)
        copies("What it is based on", "What")
        runCatching { rule.onAllNodesWithText("Lowest:", substring = true)[0].performScrollTo() }; snap("11c-sign-history")
        click("Close")
        copies("1 thing to keep an eye on", "1")          // the same on a page, after a pop-up was closed
        // Frodo: a reading opens to its drives, its values and the whole car at one moment (D203)
        click("Frodo"); click("Pulse Readings")
        // the list folds into groups; searching finds a reading in any of them, and a star keeps it on top (D204)
        waitForText("Search", substring = true); waitForText("Voltages and oxygen sensors")
        org.junit.Assert.assertTrue("groups start folded", rule.onAllNodesWithContentDescription("Pin O2 bank 1 sensor 2").fetchSemanticsNodes().isEmpty())
        snap("12-frodo-list")
        click("Voltages and oxygen sensors"); rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("Pin O2 bank 1 sensor 2").fetchSemanticsNodes().isNotEmpty() }; snap("12a-frodo-open"); click("Voltages and oxygen sensors")
        rule.onAllNodes(hasSetTextAction())[0].performTextInput("o2 sensor 2")
        waitForText("1 found"); click("Pin O2 bank 1 sensor 2");
        click("Clear search"); waitForText("Pinned")
        click("O2 bank 1 sensor 2")
        waitForText("Drive of", substring = true); waitForText("Up the side: O2 bank 1 sensor 2 in V", substring = true); waitForText("Beside it")
        // holding the graph reads the moment under the finger, and the rest of the car with it
        rule.onAllNodesWithContentDescription("in this drive", substring = true)[0].performTouchInput { longClick(androidx.compose.ui.geometry.Offset(width / 2f, height / 2f)) }
        rule.waitForIdle(); snap("12-frodo-reading")
        scrollTo("The car at", substring = true); scrollTo("One drive")
        click("High", substring = true)
        scrollTo("The car at", substring = true); waitForText("Engine speed"); snap("12b-frodo-moment")
        scrollTo("Every reading of this drive")
        scrollTo("All drives (2)"); click("All drives (2)"); waitForText("Average of each drive"); waitForText("Now and before"); waitForText("Every drive"); snap("12c-frodo-drives")
        rule.onAllNodesWithText("low 0.62", substring = true)[0].performClick(); rule.waitForIdle()
        waitForText("Drive of", substring = true); org.junit.Assert.assertTrue(rule.onAllNodesWithContentDescription("Later drive").fetchSemanticsNodes().isNotEmpty())
        rule.onAllNodesWithContentDescription("Back")[0].performClick(); rule.waitForIdle()
        waitForText("O2 bank 1 sensor 2")                 // back where it was in the list
        click("Pulse"); click("Health"); waitForText("1 thing to keep an eye on")
        // a clear with nothing stored is a clean baseline
        click("Clear Codes")
        waitForText("Turn the engine off first")
        Pulse.lastDemo!!.apply { codesStored.clear(); codesPending.clear() }
        rule.onAllNodesWithContentDescription("Turn the key to ON")[0].performClick()
        waitForText("Ready to clear", substring = true)
        rule.onAllNodes(hasText("Clear Codes") and hasClickAction()).let { it[it.fetchSemanticsNodes().size - 1] }.performClick()
        waitForText("Clean baseline set")
        click("Done")
        val e = kotlinx.coroutines.runBlocking { db.diag().observeEvents(v.id).first() }
        org.junit.Assert.assertEquals(listOf("" to "cleared"), e.map { it.codes to it.kind })
    }

    /** Live's three pages (D206): a reading pinned from its sheet, the engine with a misfiring cylinder, a low tire checked with a gauge, and the leak test. */
    @Test
    fun liveEngineMapTiresAndTheLeakTest() {
        startWithVehicle()
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val db = com.ratchetwrench.app.data.AppDatabase.get(ctx); val store = com.ratchetwrench.app.data.SecureStore(ctx)
        val v = kotlinx.coroutines.runBlocking {
            val v = db.vehicles().all().single(); val repo = com.ratchetwrench.app.data.Repository(ctx); val now = System.currentTimeMillis()
            repo.saveSpec(v.id, "tire_pressure_front", "35 psi", "user"); repo.saveSpec(v.id, "tire_pressure_rear", "35 psi", "user"); repo.saveSpec(v.id, "body_style", "Coupe", "user")
            // eight drives with cylinder 3 getting worse, and warm-up, town and highway fuel in each
            for (d in 8 downTo 1) for (m in 0..12) db.diag().putSnapshot(com.ratchetwrench.app.data.ObdSnapshot(vehicle_id = v.id, at = java.time.Instant.ofEpochMilli(now - d * 3 * 86_400_000L + m * 60_000).toString(),
                readings = "trip_mf1=0;trip_mf3=${if (d > 4) 0 else (5 - d) * 11};trip_km=${m * 1.2};trip_l=${m * 0.11};trip_idle=${if (m > 9) (m - 9) * 60 else 0};trip_top=95;rpm=${if (m > 8) 750 else 1800};speed=${if (m > 8) 0 else if (m > 5) 95 else 40};coolant=${minOf(90, 30 + m * 15)};voltage=14.1;ltft1=${m % 3 + 12};stft1=1"))
            v
        }
        chooseDemoAdapter()
        Pulse.MISFIRE_EVERY_MS = 300
        connectFromPulseTab()
        Pulse.lastDemo!!.misfires = listOf(0, 1, 46, 2, 0, 0)
        // pinning is in the reading's own sheet
        click("All, not selected"); scrollTo("Intake air"); click("Intake air")
        waitForText("Low"); snap("20-reading"); click("Pin to the Top")
        scrollTo("Main"); click("Main, not selected"); waitForText("Pinned"); waitForText("Intake air"); snap("20b-main")
        // the engine: no layout in the specs, so it is asked once
        click("Engine map, not selected")
        waitForText("Which engine does it have?"); snap("21-ask-engine"); click("V6")
        waitForText("Misfires this drive")
        rule.waitUntil(60_000) { rule.onAllNodesWithText("Cylinder 3: 46").fetchSemanticsNodes().isNotEmpty() }
        // cylinders are read one at a time: wait for all six
        rule.waitUntil(60_000) { (1..6).all { n -> rule.onAllNodesWithContentDescription("Cylinder $n, ", substring = true).fetchSemanticsNodes().isNotEmpty() } }
        org.junit.Assert.assertEquals("V6", store.obdEngine(v.id))
        org.junit.Assert.assertTrue("a part the car has no sensor for isn't drawn", rule.onAllNodesWithContentDescription("bank 2 sensor", substring = true).fetchSemanticsNodes().isEmpty())
        snap("22-engine-map")
        rule.onAllNodesWithContentDescription("Coolant:", substring = true)[0].performScrollTo().performClick(); waitForText("Normal right now", substring = true); click("Close")
        rule.onAllNodesWithContentDescription("Cylinder 3, 46 misfires", substring = true)[0].performClick()
        waitForText("Misfiring"); waitForText("Find out if it's the coil"); click("Cylinder 5"); waitForText("The coil is bad"); snap("23-cylinder"); click("Close")
        click("Misfires this drive"); waitForText("Misfires by cylinder"); snap("23b-misfires"); click("Close")
        waitForText("Cylinder 3 ·", substring = true)
        // everything that needs a look is one line
        click("Cylinder 3 ·", substring = true); waitForText("Needs a look"); waitForText("Cylinder 3 is misfiring"); snap("24-looks"); click("Close")
        // tires: this car gives none, so they are measured by hand
        click("Tires, not selected"); waitForText("Tire light on?"); snap("25-tires-none")
        click("Enter Gauge Readings"); for ((w, p) in listOf("Front left" to "35", "Front right" to "26", "Rear left" to "36", "Rear right" to "35")) type(w, p)
        snap("25b-gauge"); click("Save")
        waitForText("Front right tire is low"); waitForText("Add 9 psi to reach 35", substring = true); snap("26-tire-low")
        rule.onAllNodesWithContentDescription("Front right: 26 Low")[0].performScrollTo().performClick(); waitForText("It should be 35 psi, measured cold."); snap("26b-wheel"); click("Close")
        // the leak test
        click("Trips"); waitForText("Where the fuel went"); snap("27-trips-fuel")
        // the demo drive counts as a trip of its own once it is long enough
        click(if (rule.onAllNodesWithText("Last trip").fetchSemanticsNodes().isNotEmpty()) "Last trip" else "This trip"); waitForText("Stop and go", substring = true); type("Fuel price per gallon", "3.29"); waitForText("$", substring = true); snap("27b-trip-fuel"); click("Close")
        click("Health"); waitForText("Cylinder 3 is misfiring"); waitForText("2 things to fix now"); snap("28-health")
        scrollTo("Test for an Air Leak"); click("Test for an Air Leak")
        val t0 = System.currentTimeMillis(); com.ratchetwrench.app.ui.screens.pulse.leakClock = { t0 + (System.currentTimeMillis() - t0) * 15 }
        try {
            waitForText("Leave it idling in Park"); snap("29-leak-start")
            rule.waitUntil(15_000) { rule.onAllNodes(hasText("Start the Test") and androidx.compose.ui.test.isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            click("Start the Test")
            rule.waitUntil(60_000) { rule.onAllNodesWithText("Most likely an air leak").fetchSemanticsNodes().isNotEmpty() }
            snap("29b-leak-result")
        } finally { com.ratchetwrench.app.ui.screens.pulse.leakClock = System::currentTimeMillis }
        click("Show Me Where on the Engine"); waitForText("Look here first", substring = true); snap("30-leak-shown")
        click("Codes"); waitForText("Leak test: most likely an air leak"); snap("31-codes")
        click("Leak test: most likely an air leak"); waitForText("At 2,500 rpm"); click("Close")
    }

    /** Tire sensors that aren't confirmed on this model: nothing is called low until the owner has checked one with a gauge. */
    @Test
    fun tireSensorsAreCheckedOnce() {
        startWithVehicle()
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val db = com.ratchetwrench.app.data.AppDatabase.get(ctx); val store = com.ratchetwrench.app.data.SecureStore(ctx)
        val ask = com.ratchetwrench.app.domain.obd.MakerBook.asks("Lexus", "RC 350", 0).first { a -> a.sensors.count { com.ratchetwrench.app.domain.obd.Tires.wheel(it.pid) != null } == 4 }
        val wheels = ask.sensors.mapNotNull { s -> com.ratchetwrench.app.domain.obd.Tires.wheel(s.pid)?.let { it.first to s.pid.key } }.sortedBy { it.first }.map { it.second }
        val v = kotlinx.coroutines.runBlocking {
            val v = db.vehicles().all().single(); val now = System.currentTimeMillis()
            com.ratchetwrench.app.data.Repository(ctx).run { saveSpec(v.id, "tire_pressure_front", "35 psi", "user"); saveSpec(v.id, "tire_pressure_rear", "35 psi", "user") }
            fun kpa(psi: Double) = psi / com.ratchetwrench.app.domain.obd.Tires.PSI_PER_KPA
            for (d in 40 downTo 1 step 3) db.diag().putSnapshot(com.ratchetwrench.app.data.ObdSnapshot(vehicle_id = v.id, at = java.time.Instant.ofEpochMilli(now - d * 86_400_000L).toString(),
                readings = wheels.mapIndexed { i, k -> "$k=${"%.1f".format(java.util.Locale.US, kpa(if (i == 1) 26.0 + d * 0.22 else 35.0 + (d % 2) * 0.5))}" }.joinToString(";")))
            store.setObdTires(v.id, com.ratchetwrench.app.domain.obd.TireSetup(source = com.ratchetwrench.app.domain.obd.TireSource(wheels, true, false)).save())
            v
        }
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Lexus", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("Lexus", substring = true)[0].performClick(); rule.waitForIdle()
        click("Pulse"); click("Tires, not selected")
        waitForText("Is it really the front right?"); waitForText("Pressure trend"); snap("32-tire-check")
        click("Health"); org.junit.Assert.assertTrue("not a warning yet", rule.onAllNodesWithText("tire is low", substring = true).fetchSemanticsNodes().isEmpty())
        click("Live")
        click("I Checked with a Gauge"); waitForText("Which tire measured lowest?"); snap("32b-which"); click("Rear left")
        waitForText("Rear left tire is low")
        org.junit.Assert.assertEquals(listOf(0, 2, 1, 3), com.ratchetwrench.app.domain.obd.TireSetup.parse(store.obdTires(v.id)).order)
        snap("33-tire-placed")
        rule.onAllNodesWithContentDescription("Rear left:", substring = true)[0].performScrollTo().performClick(); waitForText("a week while the others hold", substring = true); snap("33b-wheel"); click("Close")
        click("Health"); waitForText("Rear left tire is low"); click("Live")
        click("Tires Were Rotated"); waitForText("The trend starts again today.", substring = true); click("Front left"); waitForText("No tire pressures yet")
    }

    /** The two home screen widgets draw in every state, at one row's height. */
    @Test
    fun widgetsFitTheirRow() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val px = ctx.resources.displayMetrics.density
        for (mode in listOf("setup", "off", "connecting", "on", "code")) {
            val f = com.ratchetwrench.app.data.WidgetFace(mode, "Tap to connect", "P0301 · Cylinder 1 misfire detected", "12.4 mi", "29.4 mpg", "264°F", hot = mode == "on", vehicleId = "v")
            for ((name, views, w) in listOf(Triple("wide", com.ratchetwrench.app.data.PulseWidgets.wide(ctx, f), 344), Triple("small", com.ratchetwrench.app.data.PulseWidgets.small(ctx, f), 74))) {
                val view = views.apply(ctx, android.widget.FrameLayout(ctx))
                view.measure(android.view.View.MeasureSpec.makeMeasureSpec((w * px).toInt(), android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec((74 * px).toInt(), android.view.View.MeasureSpec.EXACTLY))
                view.layout(0, 0, view.measuredWidth, view.measuredHeight)
                fun check(x: android.view.View, room: Int) {
                    if (x.visibility != android.view.View.VISIBLE) return
                    org.junit.Assert.assertTrue("$name $mode: ${x.javaClass.simpleName} is ${x.height} of $room", x.top >= 0 && x.bottom <= room)
                    if (x is android.view.ViewGroup) for (i in 0 until x.childCount) check(x.getChildAt(i), x.height)
                }
                check(view, view.height)
                val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
                view.draw(android.graphics.Canvas(bmp))
                java.io.FileOutputStream(java.io.File(java.io.File("build/pulse-shots").apply { mkdirs() }, "w-$name-$mode.png")).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    @Test
    fun openCodesShowUnderAddReminderAndOnTheGarageCard() {
        startWithVehicle()
        chooseDemoAdapter()
        org.junit.Assert.assertTrue("no code line before any code", rule.onAllNodesWithText("pending code", substring = true).fetchSemanticsNodes().isEmpty())
        connectFromPulseTab()
        click("Reminders")
        waitForText("Add Reminder")
        waitForText("P0420 · Catalytic converter efficiency below threshold (bank 1)")
        snap("2-reminders")
        rule.onAllNodesWithContentDescription("Back")[0].performClick(); rule.waitForIdle()
        waitForText("2 pending codes")                    // the Garage card
        snap("0-garage")
    }
}
