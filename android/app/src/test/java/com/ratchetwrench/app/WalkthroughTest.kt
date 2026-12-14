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
    }
}
