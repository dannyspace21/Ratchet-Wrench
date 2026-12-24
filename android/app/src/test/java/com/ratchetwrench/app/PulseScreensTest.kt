// PulseScreensTest.kt — Pulse on the phone (D141), driven end to end with the built-in demo adapter: Settings > OBD-II adapter,
// connecting from the Pulse tab, the green light and its quick look, Trouble codes (Add to History, Clear Codes with its warning),
// History > Diagnostics, Metrics, Frodo, the Reminders code card and the Garage line.  A real adapter and car can't run here.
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
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import com.ratchetwrench.app.data.Pulse
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TestApp::class, qualifiers = "w411dp-h891dp-xxhdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class PulseScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @After fun stop() { Pulse.disconnect() }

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

    private fun startWithVehicle() {
        click("Start on this phone"); click("Skip"); com.ratchetwrench.app.data.SecureStore(androidx.test.core.app.ApplicationProvider.getApplicationContext()).vehicleTourPending = false
        waitForText("No vehicles yet")
        click("Add vehicle")
        waitForText("Save vehicle")
        type("Make", "Lexus"); type("Model", "RC 350"); type("Current mileage", "42000")
        click("Save vehicle")
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Save vehicle").fetchSemanticsNodes().isEmpty() }
        waitForText("Add Service")
    }

    /** Settings > OBD-II adapter: choose the demo adapter and check it. */
    private fun chooseDemoAdapter() {
        rule.onAllNodesWithContentDescription("Back")[0].performClick(); rule.waitForIdle()
        click("Settings")
        waitForText("OBD-II adapter"); snap("0-settings")
        click("OBD-II adapter")
        waitForText("Plug in once")
        click("Demo adapter")
        waitForText("In use")
        click("Check adapter")
        waitForText("Adapter answered · 21 values this car reports")
        snap("1-adapter")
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
        waitForText("Connected · Demo adapter")
        waitForText("2 pending codes")
    }

    @Test
    fun connectReadAddToHistoryAndClearCodes() {
        startWithVehicle()
        chooseDemoAdapter()
        connectFromPulseTab()
        waitForText("LIVE READINGS")
        waitForText("Engine speed")
        snap("3-pulse-tab")
        scrollTo("Transmission fluid")                    // a Lexus: the manufacturer's own reading
        scrollTo("O2 bank 1 sensor 2")
        snap("3b-pulse-more")
        // the green light, and its quick look
        rule.waitUntil(15_000) { rule.onAllNodesWithContentDescription("Adapter connected").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithContentDescription("Adapter connected")[0].performClick(); rule.waitForIdle()
        waitForText("Open Pulse"); waitForText("Disconnect"); waitForText("Coolant")
        rule.mainClock.advanceTimeBy(1000); snap("4-quick-look")
        click("Open Pulse")
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Open Pulse").fetchSemanticsNodes().isEmpty() }
        // Trouble codes: one list with meanings and the freeze frame
        scrollTo("2 pending codes"); click("2 pending codes")   // back up: the readings are a long list now
        waitForText("Trouble codes")
        waitForText("P0420"); waitForText("P0171")
        waitForText("Catalytic converter efficiency below threshold (bank 1)")
        snap("5-trouble-codes")
        scrollTo("FREEZE FRAME", substring = true)
        click("Add to History")
        waitForText("In History")
        // Clear Codes always warns first
        rule.onAllNodes(hasText("Clear Codes") and hasClickAction())[0].performClick(); rule.waitForIdle()
        waitForText("The codes and their freeze frames are saved to History first", substring = true)
        snap("6-clear-confirm")
        rule.onAllNodes(hasText("Clear Codes") and hasClickAction()).let { it[it.fetchSemanticsNodes().size - 1] }.performClick(); rule.waitForIdle()
        waitForText("No trouble codes")
        // History > Diagnostics shows the codes (cleared) and the clear
        rule.onAllNodesWithContentDescription("Back")[0].performClick(); rule.waitForIdle()
        click("History")
        click("Diagnostics")
        waitForText("Codes cleared")
        waitForText("P0420 · Catalytic", substring = true)
        rule.waitUntil(15_000) { rule.onAllNodesWithText("Cleared").fetchSemanticsNodes().size >= 2 }
        snap("7-history-diagnostics")
        // Metrics and Frodo count them too
        click("Metrics")
        scrollTo("Times cleared")
        snap("8-metrics")
        click("Frodo")
        waitForText("Will It Work, Frodo?")
        snap("9-frodo")
        // Disconnect: the light goes away
        click("Pulse")
        click("Stop")
        rule.waitUntil(15_000) { rule.onAllNodesWithContentDescription("Adapter connected").fetchSemanticsNodes().isEmpty() }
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
