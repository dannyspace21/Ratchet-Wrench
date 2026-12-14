// BugReports.kt — "Report a Bug" and "Suggest a Feature" from inside the app:
// each is filed straight into the project's GitHub Issues
// (bug: labels bug + user-report; feature: label user-report only).
//
// Only what the person typed, plus the technical details the form shows
// them (and they can switch off), is sent — and only when they press Send.
//
// Reports go to the project's relay (BuildConfig.REPORT_RELAY_URL, a Cloudflare
// Worker: relay/worker.js), which holds the GitHub key and picks the labels.
// No GitHub key is in the app.  The relay checks the same limits again, per
// install (a random id, not tied to the person) and per network address.
package com.ratchetwrench.app.data

import com.ratchetwrench.app.BuildConfig
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

object BugReports {
    /** Can reports be sent from this build? (Debug/test builds open GitHub instead.) */
    val enabled: Boolean get() = BuildConfig.REPORT_RELAY_URL.isNotBlank()

    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    /** No @mentions (they'd notify GitHub users). */
    fun defuse(text: String) = text.replace("@", "@​").replace("<!--", "&lt;!--")

    fun body(whatHappened: String, steps: String, expected: String, details: String): String = buildString {
        appendLine("**Sent from:** Android app"); appendLine()
        appendLine("## What happened"); appendLine(defuse(whatHappened))
        if (steps.isNotBlank()) { appendLine(); appendLine("## Steps to reproduce"); appendLine(defuse(steps)) }
        if (expected.isNotBlank()) { appendLine(); appendLine("## What was expected"); appendLine(defuse(expected)) }
        if (details.isNotBlank()) { appendLine(); appendLine("## Details (added by the app)"); appendLine("```"); appendLine(details.replace("```", "'''")); appendLine("```") }
        appendLine(); append("_Reported from inside Ratchet Wrench._")
    }


    fun featureBody(title: String, description: String, problem: String): String = buildString {
        appendLine("**Sent from:** Android app"); appendLine()
        appendLine("## Suggestion"); appendLine(defuse(description.ifBlank { title }))
        if (problem.isNotBlank()) { appendLine(); appendLine("## The problem or improvement it addresses"); appendLine(defuse(problem)) }
        appendLine(); append("_Suggested from inside Ratchet Wrench._")
    }

    fun featureTitle(title: String) = defuse("[Feature] " + title.replace('\n', ' ').take(120))

    /** At most 1 a minute and 10 a day from this phone.  Returns a reason when not allowed. */
    fun tooSoon(times: List<Long>, now: Long = System.currentTimeMillis()): String? {
        val day = times.filter { now - it < 86_400_000L }
        return when {
            day.isNotEmpty() && now - day.max() < 60_000L -> "Please wait a minute before sending another report."
            day.size >= 10 -> "That's the limit of 10 reports a day from this phone. Thanks for all the help!"
            else -> null
        }
    }

    /** Files the issue; returns its number.  Call off the main thread.  Throws on failure. */
    fun send(summary: String, whatHappened: String, steps: String, expected: String, details: String, client: String): Int {
        val title = defuse("[Bug] " + summary.replace('\n', ' ').take(120))
        return file(title, body(whatHappened.ifBlank { summary }, steps, expected, details), "bug", client)
    }

    /** Files a feature suggestion (label user-report only); returns its number.  Call off the main thread. */
    fun sendSuggestion(title: String, description: String, problem: String, client: String): Int =
        file(featureTitle(title), featureBody(title, description, problem), "feature", client)

    /** What is sent to the relay: the text, which kind it is (the relay picks the labels from it) and the install id. */
    fun relayJson(title: String, body: String, kind: String, client: String): String = JsonObject(mapOf(
        "title" to JsonPrimitive(title), "body" to JsonPrimitive(body.take(60_000)),
        "kind" to JsonPrimitive(kind), "client" to JsonPrimitive(client))).toString()

    private fun file(title: String, body: String, kind: String, clientId: String): Int {
        val req = Request.Builder().url(BuildConfig.REPORT_RELAY_URL)
            .header("Accept", "application/json").header("User-Agent", "RatchetWrench-bug-report")
            .post(relayJson(title, body, kind, clientId).toRequestBody("application/json".toMediaType())).build()
        client.newCall(req).execute().use { res ->
            val text = res.body.string()
            if (res.code == 429) throw ApiException(429, runCatching {
                JsonFormat.parseToJsonElement(text).jsonObject["error"]!!.jsonPrimitive.content }.getOrNull()
                ?: "Please wait a minute before sending another report.")
            if (!res.isSuccessful) throw ApiException(res.code, "The report wasn't accepted (${res.code}).")
            return JsonFormat.parseToJsonElement(text).jsonObject["number"]!!.jsonPrimitive.int
        }
    }
}
