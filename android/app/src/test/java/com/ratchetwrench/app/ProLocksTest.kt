// ProLocksTest.kt — the Google Play build keeps the Pro features locked until Pro is bought, and opens them all once it is
// (D157, D167).  The direct build always has Pro; its screens are covered unchanged by ScreensTest and the others.
package com.ratchetwrench.app

import android.content.Context
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ApplicationProvider
import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.Repository
import com.ratchetwrench.app.data.SecureStore
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.domain.ProLocks
import com.ratchetwrench.app.ui.Pro
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TestApp::class, qualifiers = "w411dp-h891dp-xxhdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class ProLocksTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @After fun reset() { Pro.storeForTests = null }

    private fun shown(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitForText(text: String) {
        try { rule.waitUntil(15_000) { shown(text) } } catch (e: Throwable) {
            throw AssertionError("\"$text\" never appeared. Screen:\n" + runCatching { rule.onAllNodes(isRoot())[0].printToString() }.getOrDefault(""), e)
        }
    }
    private fun click(text: String) {
        val m = (hasText(text, substring = true) or hasContentDescription(text)) and hasClickAction()
        try { rule.waitUntil(15_000) { rule.onAllNodes(m).fetchSemanticsNodes().isNotEmpty() } } catch (e: Throwable) { waitForText(text) }
        rule.onAllNodes(m)[0].also { runCatching { it.performScrollTo() } }.performClick()
        rule.waitForIdle()
    }
    private fun back() { rule.activity.onBackPressedDispatcher.onBackPressed(); rule.waitForIdle() }

    /** The Play build, Pro bought or not, with one vehicle that has a service record. */
    private fun start(pro: Boolean, vehicles: Int = 1) {
        Pro.storeForTests = "play"
        SecureStore(ctx).proUnlocked = pro
        click("Start on this phone"); click("Skip")
        SecureStore(ctx).vehicleTourPending = false
        runCatching { click("Sounds Good") }
        waitForText("No vehicles yet")
        if (vehicles == 0) return
        val repo = Repository(ctx)
        runBlocking {
            val v = Vehicle(kind = "car", year = 2019, make = "Toyota", model = "4Runner", nickname = "Runner")
            repo.saveVehicle(v)
            repo.saveEntry(Entry(vehicle_id = v.id, type_key = "oil_change", kind = "maintenance", date = "2026-05-01", mileage = 80000, cost_cents = 7900), isNew = true)
        }
        waitForText("Runner")
    }

    @Test fun firstVehicleIsFreeSecondIsPro() {
        assertTrue(ProLocks.mayAddVehicle(pro = false, count = 0))
        assertFalse(ProLocks.mayAddVehicle(pro = false, count = 1))
        assertTrue(ProLocks.mayAddVehicle(pro = true, count = 5))
    }

    /** Without Pro: an empty Garage can add its first vehicle. */
    @Test fun withoutProTheFirstVehicleCanBeAdded() {
        start(pro = false, vehicles = 0)
        click("Add vehicle")
        waitForText("Save")
        assertFalse(shown(ProLocks.VEHICLES))
    }

    /** Without Pro: every Pro feature shows what is locked and leads to Unlock Pro; the free ones still open. */
    @Test fun withoutProTheProFeaturesAreLocked() {
        start(pro = false)
        // A second vehicle: the Pro page, naming why.
        click("Add vehicle")
        waitForText(ProLocks.VEHICLES); waitForText("Unlock Pro")
        back()
        click("Runner")
        // Metrics: totals and By category stay free; the rest is a locked card.
        click("Metrics")
        waitForText("TOTAL SPENT"); waitForText("BY CATEGORY")
        waitForText(ProLocks.METRICS)
        assertFalse("services list locked", shown("MOST FREQUENT SERVICES"))
        assertFalse("records locked", shown("THE RECORDS BEHIND THESE NUMBERS"))
        // Sauron and Documents carry PRO on the tab and a locked card inside.
        click("Sauron"); waitForText(ProLocks.SAURON)
        click("Documents"); waitForText(ProLocks.DOCUMENTS)
        // Generate Report: the Pro page; Import Carfax stays free.
        click("More")
        click("Generate Report")
        waitForText(ProLocks.REPORT); waitForText("Unlock Pro")
        assertFalse(shown("Start from"))
        back()
        click("Import Carfax")
        assertFalse(shown(ProLocks.REPORT))
        back()
        // A service record: notes free, photos and receipts locked.
        click("History")
        click("Oil change")
        waitForText(ProLocks.PHOTOS)
    }

    /** Buying Pro opens everything at once, on the screen that is showing, with no restart. */
    @Test fun buyingProOpensTheLockedScreenInPlace() {
        start(pro = false)
        click("Runner"); click("More"); click("Generate Report")
        waitForText(ProLocks.REPORT)
        rule.runOnIdle { Pro.set(ctx, true) }
        waitForText("Start from")
        assertFalse(shown(ProLocks.REPORT))
    }

    /** With Pro: nothing is locked. */
    @Test fun withProNothingIsLocked() {
        start(pro = true)
        click("Add vehicle")
        waitForText("Save")
        assertFalse(shown(ProLocks.VEHICLES))
        back()
        click("Runner")
        click("Metrics"); waitForText("MOST FREQUENT SERVICES")
        click("Sauron"); assertFalse(shown(ProLocks.SAURON))
        click("Documents"); assertFalse(shown(ProLocks.DOCUMENTS))
        click("More"); click("Generate Report"); waitForText("Start from")
        assertFalse(shown("PRO"))
    }

    /** D168: Pulse is coming soon in the Play build, with or without Pro; Settings shows the adapter greyed out. */
    @Test fun pulseIsComingSoonInThePlayBuild() {
        start(pro = true)
        click("Runner"); click("Pulse")
        waitForText(ProLocks.PULSE)
        assertFalse(shown("Set up adapter"))
        back(); click("Settings")
        waitForText(ProLocks.PULSE_SETTINGS)
    }
}
