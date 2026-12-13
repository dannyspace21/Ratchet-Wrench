// SuggestFeatureScreen.kt — "Suggest a Feature" inside the app (Settings → Feedback & Support).
// Title, Description and an optional "problem or improvement" box.  Send files it
// straight into the project's GitHub Issues with the label user-report
// (data/BugReports.kt, the same relay and the same 1-a-minute / 10-a-day limit as bug
// reports).  If this build can't send, or sending fails, the same suggestion can
// be opened on GitHub instead.
package com.ratchetwrench.app.ui.screens

import com.ratchetwrench.app.ui.safeBack
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.BugReports
import com.ratchetwrench.app.ui.Field
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import com.ratchetwrench.app.ui.TopBar
import com.ratchetwrench.app.ui.onMain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The suggestion as a pre-filled new issue on GitHub (label user-report); nothing is sent from the app. */
fun featureRequestUrl(title: String, description: String, problem: String): String {
    val body = listOf(description.trim(), if (problem.isNotBlank()) "## The problem or improvement it addresses\n${problem.trim()}" else "")
        .filter { it.isNotBlank() }.joinToString("\n\n")
    return android.net.Uri.parse("https://github.com/dannyspace21/Ratchet-Wrench/issues/new").buildUpon()
        .appendQueryParameter("title", "[Feature] ${title.trim()}")
        .appendQueryParameter("labels", "user-report")
        .appendQueryParameter("body", body)
        .build().toString()
}

@Composable
fun SuggestFeatureScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    var title by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var sentAs by rememberSaveable { mutableStateOf<Int?>(null) }
    fun problemWith(): String? = when {
        title.trim().length < 5 -> "Please give your idea a short title."
        description.isBlank() -> "Please describe your idea."
        else -> null
    }
    fun openOnGitHub() {
        runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse(featureRequestUrl(title, description, problem)))) }
    }

    Scaffold(topBar = { TopBar("Suggest a Feature", onBack = { nav.safeBack() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            sentAs?.let { n ->
                Text("Thanks! Your suggestion was sent (#$n).", fontWeight = FontWeight.Bold, color = LocalExtra.current.ok)
                PrimaryButton("Done", "check", Modifier.fillMaxWidth()) { nav.safeBack() }
                return@Column
            }
            Field("Title", title, { title = it.take(200); error = null })
            Field("Description", description, { description = it.take(4000) }, singleLine = false)
            Field("Problem or improvement", problem, { problem = it.take(4000) }, singleLine = false)
            Text("Suggestions are public on GitHub. Don't include personal information (names, addresses, VINs, plates).",
                style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (BugReports.enabled) {
                PrimaryButton(if (sending) "Sending…" else "Send suggestion", "check", Modifier.fillMaxWidth(), enabled = !sending) {
                    problemWith()?.let { error = it; return@PrimaryButton }
                    BugReports.tooSoon(repo.store.bugReportTimes)?.let { error = it; return@PrimaryButton }
                    sending = true
                    scope.launch {
                        val result = runCatching { withContext(Dispatchers.IO) { BugReports.sendSuggestion(title.trim(), description, problem, repo.store.reportClientId) } }
                        onMain {
                            sending = false
                            result.onSuccess { n -> repo.store.bugReportTimes = repo.store.bugReportTimes + System.currentTimeMillis(); sentAs = n }
                                .onFailure { error = "Couldn't send the suggestion (${it.message ?: "no connection"}). Try again, or open it on GitHub below." }
                        }
                    }
                }
                if (error != null) SecondaryButton("Open on GitHub instead", "external", Modifier.fillMaxWidth()) { openOnGitHub() }
            } else {
                Text("Sending from inside the app isn't set up in this version, so this opens the suggestion on GitHub (a free account is needed).",
                    style = MaterialTheme.typography.bodySmall)
                PrimaryButton("Continue on GitHub", "external", Modifier.fillMaxWidth()) {
                    problemWith()?.let { error = it; return@PrimaryButton }
                    openOnGitHub()
                }
            }
        }
    }
}
