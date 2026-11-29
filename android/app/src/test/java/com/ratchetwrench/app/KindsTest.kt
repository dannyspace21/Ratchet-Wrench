// KindsTest.kt — the record classes and which types each offers (issue #18); same expectations as web/tests/kinds.test.mjs.
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.CatalogData
import com.ratchetwrench.app.domain.Kinds
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class KindsTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/catalog.json").isFile }
    private val catalog = Json { ignoreUnknownKeys = true }.decodeFromString(CatalogData.serializer(), File(root, "catalog/catalog.json").readText())
    private fun keys(kind: String, vehicle: String = "car", keep: String? = null) = Kinds.typesFor(catalog, kind, vehicle, keep).map { it.key }

    @Test fun fourClassesWithTheOwnersNames() {
        assertEquals(listOf("maintenance", "repair", "inspection", "expense"), Kinds.ORDER)
        assertEquals("Ownership expense", Kinds.label("expense"))
    }

    @Test fun theOwnersDecisionsAboutWhereTypesBelong() {
        for (t in listOf("registration", "insurance", "detailing")) {
            assertTrue(t, t in keys("expense")); assertFalse(t, t in keys("maintenance")); assertFalse(t, t in keys("repair"))
        }
        assertTrue("scheduled_service" in keys("maintenance") && "scheduled_service" !in keys("repair"))
        assertTrue("recall" in keys("repair") && "recall" !in keys("maintenance"))
        assertTrue("inspection" in keys("inspection") && "emissions" in keys("inspection"))
        assertTrue("brake_pads" in keys("maintenance") && "brake_pads" in keys("repair"))     // a brake job can be either
        assertFalse("parking" in keys("expense") || "tolls" in keys("expense"))              // out of scope
    }

    @Test fun vehicleKindStillFiltersAndAnEditedRecordKeepsItsSavedType() {
        assertFalse("chain_lube" in keys("maintenance", "car"))
        assertTrue("chain_lube" in keys("maintenance", "motorcycle"))
        assertFalse("insurance" in keys("maintenance"))
        assertTrue("insurance" in keys("maintenance", "car", keep = "insurance"))            // old "maintenance insurance" stays editable
    }

    @Test fun unknownClassesFromANewerAppShowAsMaintenance() {
        assertEquals("maintenance", Kinds.known("parking"))
        assertEquals("Maintenance", Kinds.label(null))
    }

    /** "Review my old entries" proposes only the owner's decisions — same shared cases as the web app (catalog/review_tests.json). */
    @Test fun reviewProposalsMatchTheSharedCases() {
        val cases = Json.parseToJsonElement(File(root, "catalog/review_tests.json").readText()).jsonObject["cases"]!!.jsonArray
        assertTrue(cases.size >= 15)
        for (c in cases.map { it.jsonObject }) {
            val expect = c["expect"]!!.let { if (it is kotlinx.serialization.json.JsonNull) null else it.jsonPrimitive.content }
            assertEquals("${c["type_key"]} saved as ${c["kind"]}", expect,
                Kinds.proposeKind(catalog, c["type_key"]!!.jsonPrimitive.content, c["kind"]!!.jsonPrimitive.content))
        }
    }
}
