// ShoppingTest.kt — Smart Shopping search building on the phone, checked
// against the SAME cases the web app is tested with
// (catalog/shopping_tests.json), so Android and web can never drift apart.
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.CatalogData
import com.ratchetwrench.app.domain.ListLine
import com.ratchetwrench.app.domain.Retailer
import com.ratchetwrench.app.domain.ShopContext
import com.ratchetwrench.app.domain.ShopItem
import com.ratchetwrench.app.domain.ShopTarget
import com.ratchetwrench.app.domain.ShopVehicle
import com.ratchetwrench.app.domain.Shopping
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ShoppingTest {
    private val json = Json { ignoreUnknownKeys = true }
    // Unit tests run from android/app; the shared files live in /catalog.
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/catalog.json").isFile }
    private val catalog = json.decodeFromString(CatalogData.serializer(), File(root, "catalog/catalog.json").readText())
    private val cases = json.parseToJsonElement(File(root, "catalog/shopping_tests.json").readText()).jsonObject

    private fun str(e: JsonElement?) = if (e == null || e is JsonNull) null else e.jsonPrimitive.content

    private fun ctx(name: String): ShopContext {
        val c = cases["vehicles"]!!.jsonObject[name]!!.jsonObject
        val v = c["vehicle"]!!.jsonObject
        return ShopContext(
            year = v["year"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.intOrNull,
            make = str(v["make"]).orEmpty(), model = str(v["model"]).orEmpty(),
            specs = c["specs"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content },
            parts = c["parts"]!!.jsonArray.map { p ->
                val o = p.jsonObject
                Triple(str(o["type_key"])!!, str(o["part_number"]).orEmpty(), str(o["updated_at"]).orEmpty())
            })
    }

    @Test fun reminderSearchesMatchSharedCases() {
        for (case in cases["reminders"]!!.jsonArray) {
            val o = case.jsonObject
            val expected = o["items"]!!.jsonArray.map {
                val i = it.jsonObject
                ShopItem(str(i["label"])!!, str(i["query"])!!, i["exact"]!!.jsonPrimitive.booleanOrNull!!, str(i["hint"]))
            }
            // (items also carry partNumber / vehicle for RockAuto: checked in the RockAuto tests below)
            assertEquals("${str(o["vehicle"])} / ${str(o["type_key"])}", expected,
                Shopping.itemsFor(str(o["type_key"])!!, ctx(str(o["vehicle"])!!), catalog).map { it.copy(partNumber = null, vehicle = null) })
        }
    }

    @Test fun shoppingListLinesMatchSharedCases() {
        for (case in cases["list_items"]!!.jsonArray) {
            val o = case.jsonObject
            val expected = o["items"]!!.jsonArray.map {
                val i = it.jsonObject
                ListLine(str(i["description"])!!, str(i["part_number"])!!, str(i["spec"])!!, str(i["type_key"])!!)
            }
            assertEquals("${str(o["vehicle"])} / ${str(o["type_key"])}", expected,
                Shopping.listItemsFor(str(o["type_key"])!!, str(o["name"])!!, ctx(str(o["vehicle"])!!), catalog))
        }
    }

    @Test fun shoppingListSearchesMatchSharedCases() {
        for (case in cases["list_queries"]!!.jsonArray) {
            val o = case.jsonObject
            val i = o["item"]!!.jsonObject
            assertEquals(str(o["query"])!! to o["exact"]!!.jsonPrimitive.booleanOrNull!!,
                Shopping.listItemQuery(str(i["description"])!!, str(i["part_number"])!!, str(i["spec"])!!, ctx(str(o["vehicle"])!!)))
        }
    }

    @Test fun partSearchesPreferExactPartNumber() {
        for (case in cases["parts"]!!.jsonArray) {
            val o = case.jsonObject
            val p = o["part"]!!.jsonObject
            val got = Shopping.partQuery(str(p["part_number"]).orEmpty(), str(p["name"]).orEmpty(), str(o["type_label"])!!, ctx(str(o["vehicle"])!!))
            assertEquals(str(o["query"])!! to o["exact"]!!.jsonPrimitive.booleanOrNull!!, got)
        }
    }

    @Test fun retailerLinksComeFromTheCatalogAndMatchTheWeb() {
        val byKey = catalog.retailers.associateBy { it.key }
        for (case in cases["urls"]!!.jsonArray) {
            val o = case.jsonObject
            assertEquals(str(o["url"]), Shopping.retailerUrl(byKey.getValue(str(o["retailer"])!!), str(o["query"])!!))
        }
    }

    @Test fun affiliateLinksOnlyWhenConfiguredApprovedAndAllowed() {
        for (case in cases["affiliates"]!!.jsonArray) {
            val o = case.jsonObject
            val retailer = json.decodeFromJsonElement(Retailer.serializer(), o["retailer"]!!)
            val url = Shopping.retailerUrl(retailer, str(o["query"])!!, str(o["platform"]), o["allowed"]!!.jsonPrimitive.booleanOrNull!!)
            assertEquals(str(o["name"]), str(o["url"]), url)
            // A commission can never change what is searched for.
            val plain = Shopping.searchUrl(retailer, str(o["query"])!!)
            org.junit.Assert.assertTrue(url.startsWith(plain) || url.contains(Shopping.encode(plain)))
        }
        // The shipped catalog has no affiliate tracking switched on, on any platform.
        for (r in catalog.retailers) for (p in listOf("web", "desktop", "android")) {
            assertFalse(r.key, r.affiliate.enabled)
            assertEquals(Shopping.searchUrl(r, "oil filter"), Shopping.retailerUrl(r, "oil filter", p))
        }
    }

    @Test fun preferredRetailerFirstAndTurnedOffHidden() {
        assertEquals(listOf("advance_auto", "amazon", "ebay", "rockauto", "autozone", "oreilly", "napa", "revzilla", "partzilla", "cyclegear"),
            Shopping.activeRetailers(catalog, setOf("walmart"), "advance_auto").map { it.key })
        assertEquals(11, catalog.retailers.size)
    }

    @Test fun storesFitTheVehicle() {
        for (case in cases["stores_by_kind"]!!.jsonArray) {
            val o = case.jsonObject
            val off = o["disabled"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet()
            val stores = Shopping.retailersFor(catalog, str(o["kind"]), off, str(o["preferred"]))
            assertEquals(str(o["name"]), o["keys"]!!.jsonArray.map { it.jsonPrimitive.content }, stores.map { it.key })
            assertEquals(str(o["name"]), o["groups"]!!.jsonArray.map { g -> str(g.jsonArray[0]) to g.jsonArray[1].jsonArray.map { it.jsonPrimitive.content } },
                Shopping.storeGroups(stores).map { (k, l) -> k to l.map { it.key } })
        }
    }

    @Test fun knownPartNumberIsSearchedOnItsOwnWhereTheStoreSellsByNumber() {
        for (case in cases["part_number_urls"]!!.jsonArray) {
            val o = case.jsonObject
            val r = catalog.retailers.first { it.key == str(o["retailer"]) }
            assertEquals(str(o["url"]), Shopping.searchUrl(r, str(o["query"])!!, ShopTarget(str(o["part_number"]), null)))
        }
    }

    // ---- RockAuto (issue #20): same cases as the web app ------------------------------------------------------
    private val rockauto get() = catalog.retailers.first { it.key == "rockauto" }
    private fun vehicle(o: JsonElement?): ShopVehicle? = if (o == null || o is JsonNull) null else o.jsonObject.let {
        ShopVehicle(it["year"]?.takeIf { y -> y !is JsonNull }?.jsonPrimitive?.intOrNull, str(it["make"]).orEmpty(), str(it["model"]).orEmpty())
    }
    private fun target(o: JsonElement?): ShopTarget? = if (o == null || o is JsonNull) null else o.jsonObject.let { ShopTarget(str(it["part_number"]), vehicle(it["vehicle"])) }

    @Test fun rockautoIsRegisteredLikeTheOthers() {
        assertEquals(listOf("amazon", "walmart", "ebay", "advance_auto", "rockauto", "autozone", "oreilly", "napa", "revzilla", "partzilla", "cyclegear"), catalog.retailers.map { it.key })
        val r = rockauto
        assertEquals("RockAuto", r.name); assertTrue(r.enabled); assertEquals("cart", r.icon)
        assertTrue(Regex("#[0-9a-fA-F]{6}").matches(r.color))
        assertTrue(r.part_search_url.startsWith("https://www.rockauto.com/") && "{q}" in r.part_search_url)
        assertTrue(r.catalog_url.startsWith("https://www.rockauto.com/") && r.search_url.startsWith("https://www.rockauto.com/"))
        assertFalse("no affiliate tracking", r.affiliate.enabled); assertTrue(r.affiliate.params.isEmpty())
    }

    @Test fun rockautoLinksMatchSharedCases() {
        for (case in cases["rockauto"]!!.jsonObject["urls"]!!.jsonArray) {
            val o = case.jsonObject
            val name = str(o["name"])!!; val q = str(o["query"])!!; val t = target(o["target"])
            assertEquals(name, str(o["kind"]), Shopping.searchKind(rockauto, q, t))
            assertEquals(name, str(o["url"]), Shopping.searchUrl(rockauto, q, t))
            assertEquals(name, rockauto.notes[str(o["kind"])], Shopping.searchNote(rockauto, q, t))
            for (p in listOf("web", "desktop", "android")) assertEquals("$name $p", str(o["url"]), Shopping.retailerUrl(rockauto, q, p, true, t))
        }
    }

    @Test fun itemsCarryThePartNumberAndVehicleRockautoNeeds() {
        for (case in cases["rockauto"]!!.jsonObject["item_targets"]!!.jsonArray) {
            val o = case.jsonObject
            val expected = o["items"]!!.jsonArray.map { val i = it.jsonObject; Triple(str(i["label"]), str(i["part_number"]), vehicle(i["vehicle"])) }
            val got = Shopping.itemsFor(str(o["type_key"])!!, ctx(str(o["vehicle"])!!), catalog).map { Triple(it.label, it.partNumber, it.vehicle) }
            assertEquals("${str(o["vehicle"])} / ${str(o["type_key"])}", expected, got)
        }
    }

    @Test fun otherRetailersIgnoreThePartNumberAndVehicle() {
        val t = ShopTarget("04152-YZZA1", ShopVehicle(2015, "Lexus", "RC 350"))
        for (r in catalog.retailers.filter { it.part_search_url.isEmpty() }) {
            assertEquals(r.key, "search", Shopping.searchKind(r, "oil filter", t))
            assertEquals(r.key, Shopping.searchUrl(r, "oil filter"), Shopping.searchUrl(r, "oil filter", t))
            assertEquals(r.key, null, Shopping.searchNote(r, "oil filter", t))
        }
    }

    @Test fun partNumberDetectionAndRockautoSpelling() {
        assertEquals("04152-YZZA1", Shopping.asPartNumber(" 04152-YZZA1 ")); assertEquals("FL-2127", Shopping.asPartNumber("FL-2127"))
        assertEquals(null, Shopping.asPartNumber("oil filter")); assertEquals(null, Shopping.asPartNumber("tires")); assertEquals(null, Shopping.asPartNumber("123"))
        assertEquals("range+rover+sport", Shopping.slug("  Range Rover (Sport) "))
    }

    @Test fun rockautoCanBeTurnedOffInSettings() {
        assertTrue(Shopping.activeRetailers(catalog, emptySet(), null).any { it.key == "rockauto" })
        assertFalse(Shopping.activeRetailers(catalog, setOf("rockauto"), null).any { it.key == "rockauto" })
        assertEquals(listOf("amazon", "walmart", "ebay", "advance_auto", "autozone", "oreilly", "napa", "revzilla", "partzilla", "cyclegear"), Shopping.activeRetailers(catalog, setOf("rockauto"), null).map { it.key })
        assertEquals("rockauto", Shopping.activeRetailers(catalog, emptySet(), "rockauto").first().key)
    }
}
