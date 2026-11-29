// EntryDetailTest.kt — an entry's cost breakdown and installed parts are written the same way on the phone, the web app and the
// computer's PDF report (shared cases: catalog/entry_detail_tests.json); and the sums never treat "not itemized" as zero.
package com.ratchetwrench.app

import com.ratchetwrench.app.data.EntryPart
import com.ratchetwrench.app.domain.EntryDetails
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class EntryDetailTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/entry_detail_tests.json").isFile }
    private val cases = Json.parseToJsonElement(File(root, "catalog/entry_detail_tests.json").readText()).jsonObject
    private fun i(e: JsonElement?) = if (e == null || e is JsonNull) null else e.jsonPrimitive.int
    private fun s(e: JsonElement?) = e!!.jsonPrimitive.content
    /** The reports write "$1,234.56" for USD and "CAD 45.00" for any other currency. */
    private fun fmt(cur: String): (Int) -> String = { c -> (if (cur == "USD") "$" else "$cur ") + "%,.2f".format(java.util.Locale.US, c / 100.0) }

    @Test fun breakdownLinesMatchTheSharedCases() {
        for (c in cases["breakdown"]!!.jsonArray.map { it.jsonObject })
            assertEquals(s(c["line"]), EntryDetails.breakdownLine(i(c["parts"]), i(c["labor"]), i(c["other"]), fmt(s(c["currency"]))))
    }

    @Test fun partLinesMatchTheSharedCases() {
        for (c in cases["parts"]!!.jsonArray.map { it.jsonObject })
            assertEquals(s(c["line"]), EntryDetails.partLine(s(c["name"]), s(c["brand"]), s(c["part_number"]), s(c["origin"]), i(c["quantity"])!!, i(c["unit"]), fmt(s(c["currency"]))))
    }

    @Test fun notItemizedIsNeverZero() {
        assertNull(EntryDetails.sum(null, null, null))
        assertEquals(0, EntryDetails.sum(0, null))
        assertEquals(16500, EntryDetails.sum(4500, 12000, null))
        assertNull(EntryDetails.partsTotal(emptyList()))
        val p = { q: Int, u: Int? -> EntryPart(vehicle_id = "v", entry_id = "e", name = "x", quantity = q, unit_cost_cents = u) }
        assertEquals(9350, EntryDetails.partsTotal(listOf(p(2, 4500), p(1, 350), p(3, null))))
    }
}
