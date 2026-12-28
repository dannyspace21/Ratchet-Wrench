// PrivacyLinkTest.kt — Google Play requires a privacy policy link in the app, and About must
// describe what each build sends (the Play build has Crashlytics, the direct build has the GitHub update check).
package com.ratchetwrench.app

import com.ratchetwrench.app.ui.screens.PRIVACY_POLICY_URL
import com.ratchetwrench.app.ui.screens.aboutPrivacyText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PrivacyLinkTest {
    @Test fun policyLinkIsTheGitHubPagesAddressOverHttps() {
        assertEquals("https://dannyspace21.github.io/Ratchet-Wrench/privacy/", PRIVACY_POLICY_URL)
    }

    @Test fun policyPageExistsWhereGitHubPagesServesIt() {
        val page = listOf("../../docs/privacy/index.html", "../docs/privacy/index.html", "docs/privacy/index.html")
            .map(::File).firstOrNull { it.exists() } ?: error("docs/privacy/index.html not found")
        val html = page.readText()
        assertTrue(html.startsWith("<!DOCTYPE html>"))
        assertFalse("placeholder left in the policy", html.contains("[CONTACT EMAIL]") || html.contains("[EFFECTIVE DATE]"))
    }

    @Test fun aboutTextMatchesEachBuild() {
        val play = aboutPrivacyText(play = true)
        assertTrue(play.contains("Crashlytics"))
        assertFalse(play.contains("GitHub"))
        val direct = aboutPrivacyText(play = false)
        assertTrue(direct.contains("GitHub"))
        assertFalse(direct.contains("Crashlytics"))
    }
}
