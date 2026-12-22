// WalkthroughTest.kt — the first-launch walkthrough, the new-vehicle tour and the setup list (D154).
package com.ratchetwrench.app

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ApplicationProvider
import com.ratchetwrench.app.data.SecureStore
import com.ratchetwrench.app.domain.Walkthrough
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsNotEnabled
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The words and the counting (no screens). */
class WalkthroughWordsTest {
    @Test fun elevenItemsInThreeGroups() {
        assertEquals(listOf(5, 4, 2), Walkthrough.groups.map { it.items.size })
        assertEquals(11, Walkthrough.total)
        assertEquals(11, Walkthrough.items.map { it.key }.toSet().size)
    }
    @Test fun nothingIsBlank() {
        Walkthrough.items.forEach { assertTrue(it.key, it.title.isNotBlank() && it.sub.isNotBlank() && it.more.isNotBlank() && it.where.isNotBlank()) }
        (Walkthrough.cards + Walkthrough.tour + Walkthrough.welcome + Walkthrough.final).forEach { assertTrue(it.title, it.title.isNotBlank() && it.text.isNotBlank()) }
        assertEquals(5, Walkthrough.cards.size)
        assertEquals(8, Walkthrough.tour.size)
    }
    @Test fun frodoAndDoorStickerAreNotMentioned() {
        val all = (Walkthrough.cards + Walkthrough.tour).joinToString(" ") { it.title + " " + it.text }.lowercase()
        assertFalse(all.contains("frodo")); assertFalse(all.contains("door sticker"))
    }
    /** D160: the Pro marks.  With Pro (and in the direct build) the words read as before; without it, tags and Pro-only sentences. */
    @Test fun proMarksShowOnlyWithoutPro() {
        val t = "Import the manual{PRO} and warranty{FREE}.[[ Photos are Pro.{PRO}]]"
        assertEquals("Import the manual and warranty.", com.ratchetwrench.app.domain.ProText.plain(t, showPro = false))
        assertEquals("Import the manual (PRO) and warranty (FREE). Photos are Pro. (PRO)", com.ratchetwrench.app.domain.ProText.plain(t, showPro = true))
        // The walkthrough itself has no marks at all (D188), with or without Pro.
        (Walkthrough.cards + Walkthrough.tour + Walkthrough.welcome + Walkthrough.final).forEach { c ->
            val shown = com.ratchetwrench.app.domain.ProText.plain(c.title + " " + c.text, showPro = true)
            assertFalse(shown, shown.contains('{') || shown.contains('[') || shown.contains("Pro") || shown.contains("PRO") || shown.contains("FREE"))
        }
    }
    @Test fun proItemsCountOnlyWithPro() {
        assertEquals(11, Walkthrough.counted(play = false, pro = true).size)          // direct build: everything
        assertEquals(10, Walkthrough.counted(play = true, pro = true).size)           // Play: no OBD-II until Pulse is on
        assertEquals(8, Walkthrough.counted(play = true, pro = false).size)           // ...and the manual and schedule wait for Pro
        assertEquals(1, Walkthrough.doneCount(setOf("vin", "manual", "obd"), play = true, pro = false))
    }
    @Test fun doneCountIgnoresUnknownKeys() {
        assertEquals(2, Walkthrough.doneCount(setOf("vin", "obd", "nonsense")))
        assertEquals(0, Walkthrough.doneCount(emptySet()))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TestApp::class, qualifiers = "w411dp-h891dp-xxhdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class WalkthroughScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private fun waitForText(text: String, substring: Boolean = false) {
        try { rule.waitUntil(15_000) { rule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() } }
        catch (e: Throwable) {
            throw AssertionError("\"$text\" never appeared. Screen:\n" +
                runCatching { rule.onAllNodes(androidx.compose.ui.test.isRoot()).let { r -> (0 until r.fetchSemanticsNodes().size).joinToString("\n") { r[it].printToString() } } }.getOrDefault(""), e)
        }
    }
    private fun click(text: String) {
        val m = hasText(text) or hasContentDescription(text)
        try { rule.waitUntil(15_000) { rule.onAllNodes(m).fetchSemanticsNodes().isNotEmpty() } } catch (e: Throwable) { waitForText(text) }
        val n = rule.onAllNodes(m)[0]
        runCatching { n.performScrollTo() }
        n.performClick(); rule.waitForIdle()
    }
    private fun store() = SecureStore(ApplicationProvider.getApplicationContext())

    /** A brand-new install: the walkthrough comes after the welcome choice; the last card's "Look around first" opens the Garage. */
    @Test fun walkthroughRunsOnceThenGarage() {
        click("Start on this phone")
        waitForText("A quick look around")
        click("Let’s go")
        waitForText("Your Garage")
        click("Next"); waitForText("Your Vehicle")
        click("Next"); waitForText("Time to Wrench")
        click("Next"); waitForText("Where’s That 10mm?")
        click("Next"); waitForText("Metrics, Metrics, & Metrics")
        click("Next"); waitForText("Time to get your hands dirty!")
        click("Look around first")
        waitForText("No vehicles yet")
        assertFalse(store().walkthroughPending)
    }

    /** D160, Google Play build without Pro: the Pro page comes after Metrics, its "Maybe later" goes on to the last card,
     *  and the setup list tags the manual and schedule, opens the Pro page from them, and doesn't count them. */
    @Test fun playBuildShowsProInTheWalkthroughAndList() {
        com.ratchetwrench.app.ui.Pro.storeForTests = "play"
        try {
            click("Start on this phone")
            click("Let’s go")
            repeat(4) { click("Next") }
            waitForText("Metrics, Metrics, & Metrics")
            assertTrue("no Pro sentence (D188)", rule.onAllNodesWithText("Services by year", substring = true).fetchSemanticsNodes().isEmpty())
            click("Next")
            waitForText(Walkthrough.PRO_TITLE); waitForText(Walkthrough.PRO_BUY); waitForText("Two or more vehicles"); waitForText(Walkthrough.SYNC_SOON_LINE)
            click(Walkthrough.PRO_LATER)
            waitForText("Time to get your hands dirty!")
            click("Add vehicle")
            waitForText("Save vehicle")
            rule.onAllNodes(hasText("Make") and hasSetTextAction())[0].performTextInput("Lexus")
            click("Save vehicle")
            waitForText("Step 1 of 8")
            click("Skip")
            waitForText("of 8 done", substring = true)
            assertTrue("no OBD-II item", rule.onAllNodesWithText("Connect an OBD-II adapter (optional)").fetchSemanticsNodes().isEmpty())
            click("Import the Owner’s Manual")
            click(Walkthrough.PRO_SEE)
            waitForText(Walkthrough.PRO_BUY)
            // D165: the Pro screen has Restore purchase, and a purchase landing turns the page into the thank-you at once.
            waitForText(com.ratchetwrench.app.domain.ProPurchase.RESTORE)
            rule.runOnIdle { com.ratchetwrench.app.ui.Pro.set(androidx.test.core.app.ApplicationProvider.getApplicationContext(), true) }
            waitForText("PRO UNLOCKED")
            assertTrue("buttons gone with Pro", rule.onAllNodesWithText(Walkthrough.PRO_BUY).fetchSemanticsNodes().isEmpty())
        } finally {
            com.ratchetwrench.app.ui.Pro.set(androidx.test.core.app.ApplicationProvider.getApplicationContext(), false)
            com.ratchetwrench.app.ui.Pro.storeForTests = null
        }
    }

    /** D161: after the walkthrough the Garage shows the "in active development" note once; closed, it never comes back. */
    @Test fun garageShowsTheDevelopmentNoteOnce() {
        click("Start on this phone")
        click("Skip")
        waitForText(com.ratchetwrench.app.ui.screens.DEV_NOTE_TEXT)
        click("Sounds Good")
        rule.waitUntil(5_000) { rule.onAllNodesWithText(com.ratchetwrench.app.ui.screens.DEV_NOTE_TEXT).fetchSemanticsNodes().isEmpty() }
        assertFalse(store().devNotePending)
        click("Settings")                                  // away and back: still gone
        click("Garage")
        waitForText("No vehicles yet")
        assertTrue(rule.onAllNodesWithText(com.ratchetwrench.app.ui.screens.DEV_NOTE_TEXT).fetchSemanticsNodes().isEmpty())
    }

    /** D166: in the Google Play build, Settings shows computer sync greyed out as coming soon, and its button can't be pressed. */
    @Test fun playBuildShowsComputerSyncComingSoon() {
        com.ratchetwrench.app.ui.Pro.storeForTests = "play"
        try {
            click("Start on this phone")
            click("Skip")
            click("Open Settings")
            waitForText("Syncing with the Ratchet Wrench desktop app on your computer is coming soon.")
            rule.onNodeWithText("Coming soon").assertIsNotEnabled()
            assertTrue("no live connect button", rule.onAllNodesWithText("Connect to my computer or server").fetchSemanticsNodes().isEmpty())
        } finally { com.ratchetwrench.app.ui.Pro.storeForTests = null }
    }

    /** Its "Open Settings" closes it for good and opens Settings, where Report a Bug and Suggest a Feature are. */
    @Test fun developmentNoteOpensSettings() {
        click("Start on this phone")
        click("Skip")
        click("Open Settings")
        waitForText("Suggest a Feature")
        assertFalse(store().devNotePending)
    }

    /** Skip goes straight to the Garage. */
    @Test fun skipGoesToGarage() {
        click("Start on this phone")
        click("Skip")
        waitForText("No vehicles yet")
        assertFalse(store().walkthroughPending)
    }

    /** The first vehicle opens the tour, then the setup list; "I'll do it later" says where the list lives, and More has it. */
    @Test fun vehicleTourThenSetupList() {
        click("Start on this phone")
        click("Skip")
        waitForText("No vehicles yet")
        click("Add vehicle")
        waitForText("Save vehicle")
        rule.onAllNodes(hasText("Make") and hasSetTextAction())[0].performTextInput("Lexus")
        rule.onAllNodes(hasText("Model") and hasSetTextAction())[0].performTextInput("RC 350")
        click("Save vehicle")
        waitForText("Step 1 of 8")
        click("Next"); waitForText("Step 2 of 8")
        click("Skip")
        waitForText("of ${Walkthrough.total} done", substring = true)
        click("I’ll do it later")
        waitForText(Walkthrough.SETUP_NOTE)
        assertFalse(store().vehicleTourPending)
        click("More")
        waitForText("of ${Walkthrough.total} done", substring = true)
        // D188: Hide takes it out of More; Undo brings it back.
        val shown = { rule.onAllNodesWithText(Walkthrough.LIST_TITLE).fetchSemanticsNodes().isNotEmpty() }
        click("Hide")
        rule.waitUntil(5_000) { !shown() }
        rule.waitUntil(30_000) { rule.onAllNodesWithText(Walkthrough.HIDDEN_NOTE).fetchSemanticsNodes().isNotEmpty() }
        click("Undo")
        rule.waitUntil(5_000) { shown() }
        click("Hide")
        rule.waitUntil(5_000) { !shown() }
    }

    /** D188: the phone's Back returns from a screen to the one before it, like the arrow. */
    @Test fun phoneBackGoesBackOneScreen() {
        click("Start on this phone")
        click("Skip")
        click("Open Settings")
        click("Suggest a Feature")
        waitForText("Description", substring = true)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        waitForText("Enable reminders")
    }
}
