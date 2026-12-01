// Ownership Cost Analysis (issue #17): the phone's figures against the same hand-checked cases the web app runs
// (catalog/alpha_phase5_tests.json, made by an independent Python reference), plus the data-integrity promises.
package com.ratchetwrench.app

import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.domain.alpha.AlphaCalc5
import com.ratchetwrench.app.domain.alpha.OwnVehicle
import com.ratchetwrench.app.domain.alpha.Ownership
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class AlphaPhase5Test {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/alpha_phase5_tests.json").isFile }
    private val doc = Json.parseToJsonElement(File(root, "catalog/alpha_phase5_tests.json").readText()).jsonObject
    private val today = LocalDate.parse(doc["today"]!!.jsonPrimitive.content)
    private fun i(e: JsonElement?) = e?.takeIf { it !is JsonNull }?.jsonPrimitive?.int
    private fun l(e: JsonElement?) = e?.takeIf { it !is JsonNull }?.jsonPrimitive?.long
    private fun s(e: JsonElement?) = e?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
    private val cases = doc["cases"]!!.jsonArray.map { it.jsonObject }
    private fun vehicle(o: JsonObject) = o["vehicle"]!!.jsonObject.let { v -> OwnVehicle(i(v["purchase_price_cents"]), s(v["purchase_date"]), i(v["purchase_mileage"]), i(v["current_mileage"])) }
    private fun entries(o: JsonObject) = o["entries"]!!.jsonArray.map { it.jsonObject }.map { e ->
        Entry(id = s(e["id"])!!, vehicle_id = "v", date = s(e["date"])!!, kind = s(e["kind"])!!, type_key = "oil_change", cost_cents = i(e["cost_cents"])) }
    private fun run(o: JsonObject) = AlphaCalc5.ownership(vehicle(o), entries(o), today)
    private fun byName(prefix: String) = cases.first { s(it["name"])!!.startsWith(prefix) }

    private fun check(name: String, got: Ownership, x: JsonObject) {
        fun blk(k: String, b: com.ratchetwrench.app.domain.alpha.OwnBlock) { val e = x[k]!!.jsonObject
            assertEquals("$name $k cents", e["cents"]!!.jsonPrimitive.long, b.cents); assertEquals("$name $k costed", e["n_costed"]!!.jsonPrimitive.int, b.nCosted); assertEquals("$name $k total", e["n_total"]!!.jsonPrimitive.int, b.nTotal) }
        assertEquals("$name price", i(x["price"]), got.price); assertEquals("$name date", s(x["purchase_date"]), got.purchaseDate)
        assertEquals("$name before", x["before_purchase"]!!.jsonPrimitive.int, got.before)
        blk("maintenance", got.maintenance); blk("expenses", got.expenses)
        assertEquals("$name recorded", x["recorded_spend"]!!.jsonPrimitive.long, got.recorded); assertEquals("$name total", l(x["total"]), got.total)
        assertEquals("$name ratio", l(x["ratio_bp"]), got.ratioBp); assertEquals("$name ratio reason", s(x["ratio_reason"]), got.ratioReason)
        assertEquals("$name days", l(x["days_owned"]), got.daysOwned); assertEquals("$name days reason", s(x["days_reason"]), got.daysReason)
        assertEquals("$name annual", l(x["annual"]), got.annual); assertEquals("$name annual reason", s(x["annual_reason"]), got.annualReason)
        assertEquals("$name miles", i(x["miles_since"]), got.milesSince); assertEquals("$name miles reason", s(x["miles_reason"]), got.milesReason)
        assertEquals("$name per1000", l(x["per_1000"]), got.per1000); assertEquals("$name calendar", x["by_calendar_year"]!!.jsonPrimitive.content.toBoolean(), got.byCalendarYear)
        val tr = x["trend"]!!.jsonArray.map { it.jsonObject }
        assertEquals("$name trend length", tr.size, got.trend.size)
        tr.forEachIndexed { k, t -> assertEquals("$name trend $k year", t["year"]!!.jsonPrimitive.int, got.trend[k].year)
            assertEquals("$name trend $k maintenance", t["maintenance_cents"]!!.jsonPrimitive.long, got.trend[k].maintenanceCents)
            assertEquals("$name trend $k expense", t["expense_cents"]!!.jsonPrimitive.long, got.trend[k].expenseCents) }
    }

    @Test fun everyCaseMatchesTheSharedExpectations() { for (c in cases) check(s(c["name"])!!, run(c), c["expect"]!!.jsonObject) }

    @Test fun anUnknownPriceIsNeverZero() {
        val r = run(byName("no purchase information"))
        assertNull(r.price); assertNull(r.total); assertNull(r.ratioBp); assertNull(r.annual); assertTrue(r.recorded > 0)
    }

    @Test fun aGiftPriceOfZeroIsARealPrice() {
        val r = run(byName("a gift")); assertEquals(r.recorded, r.total); assertNull(r.ratioBp); assertEquals("price_zero", r.ratioReason)
    }

    @Test fun everyReasonCodeHasWords() {
        val codes = HashSet<String>()
        for (c in cases) for (k in listOf("ratio_reason", "days_reason", "annual_reason", "miles_reason")) s(c["expect"]!!.jsonObject[k])?.let { codes.add(it) }
        for (code in codes) assertTrue("no words for $code", AlphaCalc5.REASONS.containsKey(code))
    }

    @Test fun twoVehiclesAreWorkedOutIndependently() {
        assertNotEquals(run(byName("everything entered")).total, run(byName("no purchase information")).total)
    }
}
