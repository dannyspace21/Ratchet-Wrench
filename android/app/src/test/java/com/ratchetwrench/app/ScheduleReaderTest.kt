// ScheduleReaderTest.kt — the phone's document reader (domain/ScheduleReader.kt)
// must read the same real manuals the same way as the server (server/app/schedules.py).
// The expected output is catalog/schedule_reads.json, made by the server reader from
// the pages in server/tests/real_schedule_excerpts.json.
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.ScheduleReader
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class ScheduleReaderTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "catalog/schedule_reads.json").isFile }
    private val expected = Json.parseToJsonElement(File(root, "catalog/schedule_reads.json").readText())
        .jsonObject["docs"]!!.jsonObject
    private val excerpts = Json.parseToJsonElement(File(root, "server/tests/real_schedule_excerpts.json").readText())
        .jsonObject["docs"]!!.jsonObject

    private fun str(o: JsonObject, k: String): String = o[k]?.jsonPrimitive?.contentOrNull ?: ""

    private fun itemJson(i: ScheduleReader.Item): JsonObject = buildJsonObject {
        put("name", i.name)
        put("action", i.action)
        put("rule", Json.parseToJsonElement(i.rule.json()))
        put("duty", i.duty)
        put("applies", i.applies)
        put("page", i.page)
        put("quote", i.quote)
        put("confidence", i.confidence)
        put("type_key", i.typeKey?.let { JsonPrimitive(it) } ?: JsonNull)
        put("notes", i.notes)
        put("sort", i.sort)
    }

    @Test fun realManualsReadLikeTheServer() {
        for ((key, want0) in expected) {
            val want = want0.jsonObject
            val ex = excerpts[key]!!.jsonObject
            val pages = ex["pages"]!!.jsonArray.map { it.jsonPrimitive.content }
            val numbers = ex["numbers"]?.jsonArray?.map { it.jsonPrimitive.int }

            val got = ScheduleReader.readDocument(pages, numbers)

            assertEquals("$key title", str(want, "title"), got.title)
            assertEquals("$key doc_type", str(want, "doc_type"), got.docType)
            assertEquals("$key models", str(want, "models"), got.models)
            assertEquals("$key years", str(want, "years"), got.years)
            assertEquals("$key market", str(want, "market"), got.market)
            assertEquals("$key edition", str(want, "edition"), got.edition)
            assertEquals("$key identity", str(want, "identity"), got.identity)
            assertEquals("$key pages", want["pages"]!!.jsonPrimitive.int, got.pages)
            assertEquals("$key state", str(want, "state"), got.state)
            assertEquals("$key state_page", str(want, "state_page"), got.statePage)
            assertEquals("$key state_quote", str(want, "state_quote"), got.stateQuote)
            assertEquals("$key points_to", str(want, "points_to"), got.pointsTo)
            assertEquals("$key conditions", str(want, "conditions"), got.conditions)
            assertEquals("$key markets", str(want, "markets"), got.markets)

            val wantItems: List<JsonElement> = want["items"]!!.jsonArray.toList()
            val gotItems = got.items.map { itemJson(it) as JsonElement }
            assertEquals("$key item count", wantItems.size, gotItems.size)
            for (i in wantItems.indices) {
                assertEquals("$key item $i", wantItems[i], gotItems[i])
            }
        }
    }
}
