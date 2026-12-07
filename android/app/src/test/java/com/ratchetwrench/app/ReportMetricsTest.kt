// The phone's "Costs & metrics" figures match the computer's (issue #86).
// Cases: catalog/report_metrics_tests.json (made-up records).
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.CatalogData
import com.ratchetwrench.app.domain.ReportMetrics
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class ReportMetricsTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/report_metrics_tests.json").isFile }
    private val cat = Json { ignoreUnknownKeys = true }.decodeFromString(CatalogData.serializer(), File(root, "catalog/catalog.json").readText())

    private fun rows(t: ReportMetrics.Tally) = JsonArray(t.row().map { JsonPrimitive(it) })

    /** The same shape as report_metrics.as_json on the computer. */
    private fun asJson(m: ReportMetrics.Result): JsonElement = JsonObject(mapOf(
        "by_kind" to JsonObject(m.byKind.toSortedMap().mapValues { rows(it.value) }),
        "service" to rows(m.service),
        "expense" to rows(m.expense),
        "by_group" to JsonArray(m.byGroup.map { (k, _, t) -> JsonArray(listOf(JsonPrimitive(k)) + rows(t)) }),
        "by_year" to JsonArray(m.byYear.map { (y, t) -> JsonArray(listOf(JsonPrimitive(y)) + rows(t)) }),
        "miles" to (m.miles?.let { JsonArray(listOf(JsonPrimitive(it.low), JsonPrimitive(it.high), JsonPrimitive(it.readings))) } ?: JsonNull),
        "per_mile" to JsonObject(m.perMileTenthsCent?.let { mapOf("tenths_cent" to JsonPrimitive(it)) } ?: mapOf("reason" to JsonPrimitive(m.perMileReason))),
        "per_year" to JsonObject(m.perYearCents?.let { mapOf("cents" to JsonPrimitive(it)) } ?: mapOf("reason" to JsonPrimitive(m.perYearReason))),
        "repeats" to JsonArray(m.repeats.map { JsonArray(listOf(JsonPrimitive(it.typeKey), JsonPrimitive(it.count), JsonArray(it.days.map { d -> JsonPrimitive(d.toString()) }))) }),
    ))

    /** Numbers compare by value (the file says 4500, Kotlin may say 4500 as a Long). */
    private fun norm(e: JsonElement): Any? = when (e) {
        is JsonNull -> null
        is JsonPrimitive -> e.longOrNull ?: e.contentOrNull
        is JsonArray -> e.map { norm(it) }
        is JsonObject -> e.mapValues { norm(it.value) }
    }

    @Test fun sameFiguresAsTheComputer() {
        val cases = Json.parseToJsonElement(File(root, "catalog/report_metrics_tests.json").readText()).jsonObject["cases"]!!.jsonArray
        assertTrue(cases.size >= 5)
        for (c0 in cases) {
            val c = c0.jsonObject
            val recs = c["records"]!!.jsonArray.map { it.jsonObject }.map {
                ReportMetrics.Rec(it["kind"]!!.jsonPrimitive.content, it["type_key"]!!.jsonPrimitive.content,
                    LocalDate.parse(it["date"]!!.jsonPrimitive.content), it["mileage"]!!.jsonPrimitive.longOrNull?.toInt(),
                    it["cost_cents"]!!.jsonPrimitive.longOrNull)
            }
            assertEquals(c["name"]!!.jsonPrimitive.content, norm(c["expect"]!!), norm(asJson(ReportMetrics.compute(recs, cat))))
        }
    }
}
