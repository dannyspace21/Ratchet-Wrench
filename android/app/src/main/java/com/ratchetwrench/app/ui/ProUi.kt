// ProUi.kt — how Pro shows in the Google Play build (D157, D160): small PRO / FREE tags inside words, and the Pro page.
// The direct build always has Pro, so it shows none of this.
package com.ratchetwrench.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.ratchetwrench.app.BuildConfig
import com.ratchetwrench.app.data.SecureStore
import com.ratchetwrench.app.domain.ProText
import com.ratchetwrench.app.domain.Walkthrough

object Pro {
    /** Tests only: pretend to be this build ("play" / "direct"). */
    @androidx.annotation.VisibleForTesting @Volatile var storeForTests: String? = null
    val isPlay: Boolean get() = (storeForTests ?: BuildConfig.STORE) == "play"
    /** Syncing with a computer is "coming soon" in the Google Play build (D166): shown greyed out, can't be started. */
    val syncSoon: Boolean get() = isPlay
    /** Pulse (OBD-II) is "coming soon" in the Google Play build (D157, D186), for everyone; it will be a Pro feature. */
    val pulseSoon: Boolean get() = isPlay
    /** Has Pro: always in the direct build; in the Play build once bought. */
    fun has(context: android.content.Context): Boolean = !isPlay || SecureStore(context).proUnlocked

    /** Counts changes to Pro, so screens redraw the moment a purchase or a restore lands. */
    val changes = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** Saves Pro on this phone (only Google Play's answer calls this: ProBilling). */
    fun set(context: android.content.Context, on: Boolean) {
        val store = SecureStore(context)
        if (store.proUnlocked != on) { store.proUnlocked = on; changes.value++ }
    }

    /** What the Pro screen shows under its buttons while buying or restoring (D165). */
    sealed interface Status {
        data object Idle : Status
        data object Working : Status
        data object Pending : Status
        data class Message(val text: String) : Status
    }
    val status = kotlinx.coroutines.flow.MutableStateFlow<Status>(Status.Idle)
}

/** Has Pro, redrawn when it changes. */
@Composable
fun hasPro(): Boolean {
    Pro.changes.collectAsState().value
    return Pro.has(LocalContext.current)
}

/** Whether this phone should see Pro tags (the Play build, Pro not bought). */
@Composable
fun showProTags(): Boolean = !hasPro()

val PRO_BG = Color(0xFFFFF1E8)
val PRO_FG = Color(0xFFC2410C)
val FREE_BG = Color(0xFFDCFCE7)
val FREE_FG = Color(0xFF15803D)

/** The small "Coming soon" tag on greyed-out features (computer sync in the Play build, D166). */
@Composable
fun SoonTag(modifier: Modifier = Modifier) {
    Text("COMING SOON", modifier.clip(RoundedCornerShape(50)).background(Color(0xFFE5E7EB)).padding(horizontal = 8.dp, vertical = 2.dp),
        color = Color(0xFF4B5563), fontSize = 10.sp, fontWeight = FontWeight.Bold, lineHeight = 12.sp)
}

/** A small PRO or FREE tag. */
@Composable
fun ProTag(tag: String = "PRO", modifier: Modifier = Modifier) {
    val pro = tag == "PRO"
    Text(tag, modifier.clip(RoundedCornerShape(50)).background(if (pro) PRO_BG else FREE_BG).padding(horizontal = 6.dp, vertical = 1.dp),
        color = if (pro) PRO_FG else FREE_FG, fontSize = 10.sp, fontWeight = FontWeight.Bold, lineHeight = 12.sp)
}

/** Words that may carry Pro marks ({PRO}, {FREE}, [[...]]): drawn with small tags for someone without Pro, plain otherwise. */
@Composable
fun TaggedText(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyLarge, fontWeight: FontWeight? = null) {
    val parts = ProText.parts(text, showProTags())
    if (parts.none { it.tag != null }) { Text(parts.joinToString("") { it.text }, modifier, style = style, fontWeight = fontWeight); return }
    val annotated = buildAnnotatedString {
        parts.forEach { p -> if (p.tag == null) append(p.text) else { append("\u00A0"); appendInlineContent(p.tag, " (${p.tag})") } }
    }
    val inline = mapOf(
        "PRO" to InlineTextContent(Placeholder(3.0.em, 1.25.em, PlaceholderVerticalAlign.TextCenter)) { ProTag("PRO") },
        "FREE" to InlineTextContent(Placeholder(3.6.em, 1.25.em, PlaceholderVerticalAlign.TextCenter)) { ProTag("FREE") },
    )
    Text(annotated, modifier, style = style, fontWeight = fontWeight, inlineContent = inline)
}

/**
 * A feature kept for Pro (D185), in place: a small card naming what is locked, and "See what Pro adds" (the Pro page, with
 * Unlock Pro).  The moment Pro is bought the screen redraws with the feature itself, because callers check [hasPro].
 */
@Composable
fun ProLockedCard(text: String, onSee: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(PRO_BG).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            UiIcon("key", Modifier.size(20.dp), PRO_FG); ProTag("PRO")
        }
        Text(text, color = Color(0xFF431407))
        androidx.compose.material3.TextButton(onSee, Modifier.semantics { contentDescription = Walkthrough.PRO_SEE },
            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            Text(Walkthrough.PRO_SEE, color = PRO_FG, fontWeight = FontWeight.Bold)
        }
    }
}

/** A feature not out yet in the Google Play build (Pulse, D186): greyed card, COMING SOON, and PRO for someone without Pro. */
@Composable
fun ComingSoonCard(text: String, modifier: Modifier = Modifier) {
    val tags = showProTags()
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFFF3F4F6)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SoonTag(); if (tags) ProTag("PRO")
        }
        Text(text, color = Color(0xFF4B5563))
    }
}

/** A whole screen kept for Pro (D185): the Pro page naming what is locked until Pro is bought, then the screen itself. */
@Composable
fun ProGate(nav: androidx.navigation.NavHostController, locked: String, content: @Composable () -> Unit) {
    if (hasPro()) content() else com.ratchetwrench.app.ui.screens.ProScreen(nav, locked)
}

/** The Pro page: what Pro adds, or a thank-you once it's bought.  Its buttons belong to whoever shows it. */
@Composable
fun ProPage(owned: Boolean, modifier: Modifier = Modifier, locked: String? = null) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Opened from a locked feature (D185): say what was tapped first.
        if (locked != null && !owned) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(PRO_BG).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            UiIcon("key", Modifier.size(22.dp), PRO_FG)
            Text(locked, color = Color(0xFF431407), fontWeight = FontWeight.SemiBold)
        }
        Box(Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFF2A2D32)).padding(vertical = 28.dp),
            contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AppLogo(72.dp)
                Text(if (owned) "PRO UNLOCKED" else "PRO", Modifier.clip(RoundedCornerShape(50)).background(if (owned) FREE_BG else PRO_BG)
                    .padding(horizontal = 12.dp, vertical = 4.dp), color = if (owned) FREE_FG else PRO_FG, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
        Text(Walkthrough.PRO_TITLE, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(if (owned) Walkthrough.PRO_OWNED_TEXT else Walkthrough.PRO_TEXT, color = LocalExtra.current.muted)
        Walkthrough.proLines(Pro.syncSoon).forEach { line ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                UiIcon("check", Modifier.size(20.dp), FREE_FG); Text(line)
            }
        }
    }
}
