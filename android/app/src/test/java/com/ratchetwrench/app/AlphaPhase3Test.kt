// AlphaPhase3Test.kt — Alpha phase 3a (parts intelligence) against the hand-checked cases shared with the web app
// (catalog/alpha_phase3_tests.json, made by an independent Python reference).
package com.ratchetwrench.app

import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.EntryPart
import com.ratchetwrench.app.data.Part
import com.ratchetwrench.app.data.Spec
import com.ratchetwrench.app.domain.CatalogData
import com.ratchetwrench.app.domain.alpha.AlphaCalc
import com.ratchetwrench.app.domain.alpha.AlphaCalc3
import com.ratchetwrench.app.domain.alpha.AlphaFilter
import com.ratchetwrench.app.domain.alpha.PartsView
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class AlphaPhase3Test {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/alpha_phase3_tests.json").isFile }
    private val catalog = Json { ignoreUnknownKeys = true }.decodeFromString(CatalogData.serializer(), File(root, "catalog/catalog.json").readText())
    private val t = Json.parseToJsonElement(File(root, "catalog/alpha_phase3_tests.json").readText()).jsonObject
    private val today = LocalDate.parse(t["today"]!!.jsonPrimitive.content)
    private fun s(e: JsonElement?) = e!!.jsonPrimitive.content
    private fun i(e: JsonElement?) = e?.takeIf { it !is JsonNull }?.jsonPrimitive?.int
    private fun str(e: JsonElement?) = e?.takeIf { it !is JsonNull }?.jsonPrimitive?.content

    private val entries = t["entries"]!!.jsonArray.map { it.jsonObject }.map { o ->
        Entry(id = s(o["id"]), vehicle_id = "v", date = s(o["date"]), type_key = s(o["type_key"]), kind = s(o["kind"]), mileage = i(o["mileage"]), cost_cents = i(o["cost_cents"]),
            performed_by = s(o["performed_by"]), shop_name = s(o["shop_name"]), custom_type = str(o["custom_type"]) ?: "", parts_used = str(o["parts_used"]) ?: "",
            deleted_at = str(o["deleted_at"]))
    }
    private val entryParts = t["entry_parts"]!!.jsonArray.map { it.jsonObject }.map { o ->
        EntryPart(id = s(o["id"]), vehicle_id = "v", entry_id = s(o["entry_id"]), name = str(o["name"]) ?: "", brand = str(o["brand"]) ?: "", part_number = str(o["part_number"]) ?: "",
            origin = str(o["origin"]) ?: "unknown", quantity = i(o["quantity"]) ?: 1, unit_cost_cents = i(o["unit_cost_cents"]), deleted_at = str(o["deleted_at"]))
    }
    private val saved = t["saved_parts"]!!.jsonArray.map { it.jsonObject }.map { o ->
        Part(id = s(o["id"]), vehicle_id = "v", type_key = s(o["type_key"]), name = str(o["name"]) ?: "", part_number = str(o["part_number"]) ?: "", brand = str(o["brand"]) ?: "",
            deleted_at = str(o["deleted_at"]))
    }
    private val specs = t["specs"]!!.jsonArray.map { it.jsonObject }.map { o ->
        Spec(id = s(o["id"]), vehicle_id = "v", key = s(o["key"]), value = str(o["value"]) ?: "", source = str(o["source"]) ?: "user", deleted_at = str(o["deleted_at"]))
    }

    private fun n(v: Int?): JsonElement = if (v == null) JsonNull else JsonPrimitive(v)
    private fun nstr(v: String?): JsonElement = if (v == null) JsonNull else JsonPrimitive(v)
    private fun asJson(v: PartsView) = buildJsonObject {
        put("coverage", buildJsonObject { put("records", v.coverage.records); put("withParts", v.coverage.withParts) })
        put("rows", JsonArray(v.rows.map { r ->
            buildJsonObject {
                put("key", r.key); put("label", r.label); put("system", r.system); put("n", r.n)
                put("installed", JsonArray(r.installed.map { p -> buildJsonObject {
                    put("id", p.id); put("entryId", p.entryId); put("date", p.date); put("mileage", n(p.mileage)); put("name", p.name); put("brand", p.brand)
                    put("partNumber", p.partNumber); put("origin", p.origin); put("quantity", p.quantity); put("unitCents", n(p.unitCents)) } }))
                put("mentioned", JsonArray(r.mentioned.map { m -> buildJsonObject { put("entryId", m.entryId); put("date", m.date); put("text", m.text) } }))
                put("reference", JsonArray(r.reference.map { x -> buildJsonObject {
                    put("kind", x.kind); put("id", x.id); put("label", x.label); put("value", x.value); put("brand", x.brand); put("source", x.source)
                    put("matchesInstalled", nstr(x.matchesInstalled)) } }))
                put("level", r.level)
            }
        }))
    }

    @Test fun everyCaseMatchesTheSharedNumbers() {
        for (case in t["cases"]!!.jsonArray.map { it.jsonObject }) {
            val name = s(case["name"]); val fo = case["filter"]!!.jsonObject; val x = case["expect"]!!.jsonObject
            val system = s(fo["system"])
            val f = AlphaFilter(range = s(fo["range"]), kinds = fo["kinds"]!!.jsonObject.mapValues { it.value.jsonPrimitive.boolean }, system = system, by = "all")
            val list = AlphaCalc.filterRecords(entries, f, catalog, today)
            assertEquals(name, x["ids"]!!.jsonArray.map { s(it) }, list.map { it.id }.sorted())
            assertEquals(name, x["parts"], asJson(AlphaCalc3.partsView(list, entryParts, saved, specs, catalog, system)))
        }
    }

    @Test fun aSavedNumberOrASpecIsNeverReportedAsInstalled() {
        val f = AlphaFilter(range = "all", kinds = mapOf("maintenance" to true, "repair" to true, "inspection" to true, "expense" to false), system = "", by = "all")
        val view = AlphaCalc3.partsView(AlphaCalc.filterRecords(entries, f, catalog, today), entryParts, saved, specs, catalog, "")
        val installedIds = entryParts.map { it.id }.toSet()
        for (row in view.rows) {
            row.reference.forEach { assertTrue("a reference row must never carry an installed part's id", it.id !in installedIds) }
            row.installed.forEach { assertTrue(it.id in installedIds) }
        }
        assertEquals(3, view.rows.first { it.key == "oil_filter" }.level)
    }

    @Test fun partNumbersCompareIgnoringSpacesDashesAndCase() {
        assertEquals(AlphaCalc3.normPart("17801-31120"), AlphaCalc3.normPart("17801 31120"))
        assertEquals(AlphaCalc3.normPart("h6 agm"), AlphaCalc3.normPart("H6-AGM"))
        assertTrue(AlphaCalc3.normPart("49000") != AlphaCalc3.normPart("49001"))
    }
}
