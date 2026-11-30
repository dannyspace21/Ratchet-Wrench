// AlphaPhase2Test.kt — Alpha phase 2 against the hand-checked cases shared with the web app (catalog/alpha_phase2_tests.json).
package com.ratchetwrench.app

import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.Reminder
import com.ratchetwrench.app.domain.CatalogData
import com.ratchetwrench.app.domain.alpha.AlphaCalc
import com.ratchetwrench.app.domain.alpha.AlphaCalc2
import com.ratchetwrench.app.domain.alpha.AlphaFilter
import com.ratchetwrench.app.domain.alpha.Compare
import com.ratchetwrench.app.domain.alpha.Components
import com.ratchetwrench.app.domain.alpha.Longer
import com.ratchetwrench.app.domain.alpha.RecurringRepair
import com.ratchetwrench.app.domain.alpha.RepairWindow
import com.ratchetwrench.app.domain.alpha.Stat
import com.ratchetwrench.app.domain.alpha.Timeline
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.time.LocalDate

class AlphaPhase2Test {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/alpha_phase2_tests.json").isFile }
    private val catalog = Json { ignoreUnknownKeys = true }.decodeFromString(CatalogData.serializer(), File(root, "catalog/catalog.json").readText())
    private val t = Json.parseToJsonElement(File(root, "catalog/alpha_phase2_tests.json").readText()).jsonObject
    private val today = LocalDate.parse(t["today"]!!.jsonPrimitive.content)
    private fun s(e: JsonElement?) = e!!.jsonPrimitive.content
    private fun i(e: JsonElement?) = e?.takeIf { it !is JsonNull }?.jsonPrimitive?.int
    private fun str(e: JsonElement?) = e?.takeIf { it !is JsonNull }?.jsonPrimitive?.content

    private val entries = t["entries"]!!.jsonArray.map { it.jsonObject }.map { o ->
        Entry(id = s(o["id"]), vehicle_id = "v", date = s(o["date"]), type_key = s(o["type_key"]), kind = s(o["kind"]), mileage = i(o["mileage"]),
            cost_cents = i(o["cost_cents"]), performed_by = s(o["performed_by"]), shop_name = s(o["shop_name"]),
            custom_type = str(o["custom_type"]) ?: "", deleted_at = str(o["deleted_at"]))
    }
    private val reminders = t["reminders"]!!.jsonArray.map { it.jsonObject }.map { o ->
        Reminder(id = s(o["id"]), vehicle_id = "v", type_key = s(o["type_key"]), interval_miles = i(o["interval_miles"]), interval_months = i(o["interval_months"]),
            enabled = o["enabled"]?.jsonPrimitive?.boolean ?: true, deleted_at = str(o["deleted_at"]))
    }

    private fun n(v: Int?): JsonElement = if (v == null) JsonNull else JsonPrimitive(v)
    private fun stat(x: Stat) = buildJsonObject { put("median", n(x.median)); put("min", n(x.min)); put("max", n(x.max)); put("of", x.of) }
    private fun cmp(x: Compare?): JsonElement = if (x == null) JsonNull else buildJsonObject { put("status", x.status); put("pct", x.pct) }
    private fun lng(x: Longer?): JsonElement = if (x == null) JsonNull else buildJsonObject { put("longer", x.longer); put("of", x.of) }

    /** The shape the reference writes; optional fields are left out when absent (as the reference does). */
    private fun asJson(c: Components) = buildJsonObject {
        put("spanDays", n(c.spanDays)); put("spanMiles", n(c.spanMiles))
        put("rows", JsonArray(c.rows.map { r ->
            buildJsonObject {
                put("key", r.key); put("label", r.label); put("n", r.n); put("cents", r.cents); put("withCost", r.withCost)
                put("ids", JsonArray(r.ids.map { JsonPrimitive(it) }))
                put("gaps", JsonArray(r.gaps.map { g -> buildJsonObject { put("from", g.from); put("to", g.to); put("miles", n(g.miles)); put("months", g.months); put("typo", g.typo) } }))
                put("miles", stat(r.miles)); put("months", stat(r.months)); put("wear", r.wear)
                put("perYear", n(r.perYear)); put("per10k", n(r.per10k))
                put("lifetime", if (r.lifetime == null) JsonNull else buildJsonObject { put("miles", n(r.lifetime.miles)); put("months", n(r.lifetime.months)) })
                put("reminder", buildJsonObject {
                    put("state", r.reminder.state)
                    if (r.reminder.state == "set") {
                        put("intervalMiles", n(r.reminder.intervalMiles)); put("intervalMonths", n(r.reminder.intervalMonths))
                        r.reminder.milesCompare?.let { put("milesCompare", cmp(it)) }; r.reminder.milesLonger?.let { put("milesLonger", lng(it)) }
                        r.reminder.monthsCompare?.let { put("monthsCompare", cmp(it)) }; r.reminder.monthsLonger?.let { put("monthsLonger", lng(it)) }
                    }
                })
            }
        }))
    }

    private fun asJson(list: List<RecurringRepair>) = JsonArray(list.map { r ->
        buildJsonObject {
            put("key", r.key); put("label", r.label)
            put("pairs", JsonArray(r.pairs.map { p -> buildJsonObject { put("from", p.from); put("to", p.to); put("days", p.days); put("months", p.months); put("miles", n(p.miles)); put("byMonths", p.byMonths); put("byMiles", p.byMiles) } }))
            put("ids", JsonArray(r.ids.map { JsonPrimitive(it) }))
        }
    })

    private fun asJson(t: Timeline) = buildJsonObject {
        put("start", if (t.start == null) JsonNull else JsonPrimitive(t.start)); put("end", if (t.end == null) JsonNull else JsonPrimitive(t.end))
        put("lanes", JsonArray(t.lanes.map { l ->
            buildJsonObject {
                put("system", l.system); put("count", l.count)
                put("points", JsonArray(l.points.map { p -> buildJsonObject { put("id", p.id); put("date", p.date); put("kind", p.kind); put("mileage", n(p.mileage)); put("cents", p.cents) } }))
            }
        }))
    }

    @Test fun everyCaseMatchesTheSharedNumbers() {
        for (case in t["cases"]!!.jsonArray.map { it.jsonObject }) {
            val name = s(case["name"]); val fo = case["filter"]!!.jsonObject; val x = case["expect"]!!.jsonObject; val w = case["window"]!!.jsonObject
            val f = AlphaFilter(range = s(fo["range"]), kinds = fo["kinds"]!!.jsonObject.mapValues { it.value.jsonPrimitive.boolean }, system = "", by = "all")
            val list = AlphaCalc.filterRecords(entries, f, catalog, today)
            assertEquals(name, x["ids"]!!.jsonArray.map { s(it) }, list.map { it.id }.sorted())
            assertEquals(name, x["components"], asJson(AlphaCalc2.components(list, reminders, catalog)))
            assertEquals(name, x["recurring"], asJson(AlphaCalc2.recurring(list, catalog, RepairWindow(w["months"]!!.jsonPrimitive.int, w["miles"]!!.jsonPrimitive.int))))
            assertEquals(name, x["timeline"], asJson(AlphaCalc2.timeline(list, catalog, f.range, today)))
        }
    }

    @Test fun calendarMonthsAndTenths() {
        assertEquals("2024-02-29", AlphaCalc2.addMonths("2024-01-31", 1))
        assertEquals("2023-02-28", AlphaCalc2.addMonths("2023-01-31", 1))
        assertEquals("2025-03-01", AlphaCalc2.addMonths("2024-03-01", 12))
        assertEquals("2025-02-15", AlphaCalc2.addMonths("2024-11-15", 3))
        assertEquals(58, AlphaCalc2.monthsTenths("2023-01-10", "2023-07-05"))
        assertEquals(0, AlphaCalc2.monthsTenths("2024-01-01", "2024-01-01"))
    }
}
