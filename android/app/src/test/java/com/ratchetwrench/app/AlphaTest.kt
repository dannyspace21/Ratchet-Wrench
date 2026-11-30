// AlphaTest.kt — the Alpha tab's numbers against the hand-checked cases shared with the web app (catalog/alpha_tests.json).
package com.ratchetwrench.app

import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.domain.CatalogData
import com.ratchetwrench.app.domain.alpha.AlphaCalc
import com.ratchetwrench.app.domain.alpha.AlphaFilter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class AlphaTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/alpha_tests.json").isFile }
    private val catalog = Json { ignoreUnknownKeys = true }.decodeFromString(CatalogData.serializer(), File(root, "catalog/catalog.json").readText())
    private val t = Json.parseToJsonElement(File(root, "catalog/alpha_tests.json").readText()).jsonObject
    private val today = LocalDate.parse(t["today"]!!.jsonPrimitive.content)
    private fun s(e: JsonElement?) = e!!.jsonPrimitive.content
    private fun i(e: JsonElement?) = e?.takeIf { it !is JsonNull }?.jsonPrimitive?.int
    private val entries = t["entries"]!!.jsonArray.map { it.jsonObject }.map { o ->
        Entry(id = s(o["id"]), vehicle_id = "v", date = s(o["date"]), type_key = s(o["type_key"]), kind = s(o["kind"]), mileage = i(o["mileage"]),
            cost_cents = i(o["cost_cents"]), performed_by = s(o["performed_by"]), shop_name = s(o["shop_name"]),
            parts_cost_cents = i(o["parts_cost_cents"]), labor_cost_cents = i(o["labor_cost_cents"]), other_cost_cents = i(o["other_cost_cents"]),
            deleted_at = o["deleted_at"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content)
    }

    private fun filterOf(o: JsonObject) = AlphaFilter(range = s(o["range"]), kinds = o["kinds"]!!.jsonObject.mapValues { it.value.jsonPrimitive.boolean },
        system = s(o["system"]), by = s(o["by"]))

    @Test fun everyCaseMatchesTheSharedNumbers() {
        for (case in t["cases"]!!.jsonArray.map { it.jsonObject }) {
            val name = s(case["name"]); val f = filterOf(case["filter"]!!.jsonObject); val x = case["expect"]!!.jsonObject
            val list = AlphaCalc.filterRecords(entries, f, catalog, today)
            assertEquals(name, x["ids"]!!.jsonArray.map { s(it) }, list.map { it.id })
            val tt = x["totals"]!!.jsonObject; val tot = AlphaCalc.totals(list)
            assertEquals(name, listOf(tt["count"]!!.jsonPrimitive.int.toLong(), tt["cents"]!!.jsonPrimitive.long, tt["withCost"]!!.jsonPrimitive.int.toLong()),
                listOf(tot.count.toLong(), tot.cents, tot.withCost.toLong()))
            assertEquals(name, x["bySystem"]!!.jsonArray.map { it.jsonObject }.map { Triple(s(it["system"]), it["count"]!!.jsonPrimitive.int, it["cents"]!!.jsonPrimitive.long) },
                AlphaCalc.bySystem(list, catalog).map { Triple(it.system, it.count, it.cents) })
            assertEquals(name, x["byKind"]!!.jsonArray.map { it.jsonObject }.map { Triple(s(it["kind"]), it["count"]!!.jsonPrimitive.int, it["cents"]!!.jsonPrimitive.long) },
                AlphaCalc.byKind(list).map { Triple(it.kind, it.count, it.cents) })
            assertEquals(name, x["quarters"]!!.jsonArray.map { it.jsonObject }.map { b -> listOf(s(b["key"]), b["maintenance"]!!.jsonPrimitive.long, b["repair"]!!.jsonPrimitive.long,
                b["inspection"]!!.jsonPrimitive.long, b["expense"]!!.jsonPrimitive.long, b["n"]!!.jsonPrimitive.long) },
                AlphaCalc.quarters(list, f.range, today).map { b -> listOf(b.key, b.cents.getValue("maintenance"), b.cents.getValue("repair"), b.cents.getValue("inspection"),
                    b.cents.getValue("expense"), b.n.toLong()) })
            assertEquals(name, x["byYear"]!!.jsonArray.map { it.jsonObject }.map { Triple(it["year"]!!.jsonPrimitive.int, it["count"]!!.jsonPrimitive.int, it["cents"]!!.jsonPrimitive.long) },
                AlphaCalc.byYear(list).map { Triple(it.year, it.count, it.cents) })
            val cpm = x["costPerMile"]!!.jsonObject; val got = AlphaCalc.costPerMile(list)
            assertEquals(name, cpm["cents"]!!.jsonPrimitive.long, got.cents); assertEquals(name, cpm["miles"]!!.jsonPrimitive.int, got.miles)
            val pm = cpm["perMile"]!!.let { if (it is JsonNull) null else it.jsonPrimitive.double }
            if (pm == null) assertNull(name, got.perMile) else assertEquals(name, pm, got.perMile!!, 1e-9)
            val ds = x["diyShop"]!!.jsonObject; val dsGot = AlphaCalc.diyShop(list)
            assertEquals(name, listOf(ds["diy"]!!.jsonObject["count"]!!.jsonPrimitive.int, ds["shop"]!!.jsonObject["count"]!!.jsonPrimitive.int), listOf(dsGot.diy.count, dsGot.shop.count))
            assertEquals(name, listOf(ds["diy"]!!.jsonObject["cents"]!!.jsonPrimitive.long, ds["shop"]!!.jsonObject["cents"]!!.jsonPrimitive.long), listOf(dsGot.diy.cents, dsGot.shop.cents))
            assertEquals(name, x["providers"]!!.jsonArray.map { it.jsonObject }.map { Triple(s(it["name"]), it["count"]!!.jsonPrimitive.int, it["cents"]!!.jsonPrimitive.long) },
                AlphaCalc.providers(list).map { Triple(it.name, it.count, it.cents) })
            val pl = x["partsLabor"]!!.jsonObject; val plGot = AlphaCalc.partsLabor(list)
            assertEquals(name, listOf(pl["itemized"]!!.jsonPrimitive.long, pl["of"]!!.jsonPrimitive.long, pl["parts"]!!.jsonPrimitive.long, pl["labor"]!!.jsonPrimitive.long, pl["other"]!!.jsonPrimitive.long),
                listOf(plGot.itemized.toLong(), plGot.of.toLong(), plGot.parts, plGot.labor, plGot.other))
        }
    }

    @Test fun anUnknownTypeIsOtherAndInteriorIsItsOwnSystem() {
        assertEquals("Other", AlphaCalc.systemOf("a_type_from_the_future", catalog))
        assertEquals("Interior", AlphaCalc.systemOf("seat_upholstery", catalog))
        assertTrue(AlphaFilter().kinds["expense"] == false)
    }
}
