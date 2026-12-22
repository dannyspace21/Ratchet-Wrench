// WarrantyTest.kt — the warranty reader and how much of each coverage is left (issue #117), checked against the SAME
// cases as the web app and the server (catalog/warranty_tests.json).
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.Warranty
import com.ratchetwrench.app.domain.WarrantyReader
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class WarrantyTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/warranty_tests.json").isFile }
    private val all = Json.parseToJsonElement(File(root, "catalog/warranty_tests.json").readText()).jsonObject
    private fun s(e: JsonElement?) = if (e == null || e is JsonNull) null else e.jsonPrimitive.content

    @Test fun readerFindsTheSameCoveragesAsTheServer() {
        for (c in all["read"]!!.jsonArray.map { it.jsonObject }) {
            val found = WarrantyReader.find(c["pages"]!!.jsonArray.map { it.jsonPrimitive.content })
            val want = c["expect"]!!.jsonArray.map { it.jsonObject }
            val name = s(c["name"])
            assertEquals(name, want.map { s(it["key"]) }, found.map { it.key })
            for ((w, f) in want.zip(found)) {
                assertEquals(name, s(w["name"]), f.name)
                assertEquals(name, w["months"]!!.jsonPrimitive.intOrNull, f.months)
                assertEquals(name, w["distance"]?.jsonPrimitive?.longOrNull, f.distance)
                assertEquals(name, s(w["unit"]).orEmpty(), f.unit)
                assertEquals(name, s(w["page"]), f.page)
            }
        }
    }

    @Test fun warrantiesNamedWithoutTheirLength() {
        for (c in all["named"]!!.jsonArray.map { it.jsonObject }) {
            val got = WarrantyReader.namedOnly(c["pages"]!!.jsonArray.map { it.jsonPrimitive.content })
            val want = c["expect"]!!.jsonObject
            assertEquals(s(c["name"]), want["names"]!!.jsonArray.map { it.jsonPrimitive.content }, got.names)
            assertEquals(s(c["name"]), s(want["page"]), got.page)
        }
    }

    @Test fun statusMatchesTheWebApp() {
        for (c in all["status"]!!.jsonArray.map { it.jsonObject }) {
            val i = c["item"]!!.jsonObject; val x = c["ctx"]!!.jsonObject; val e = c["expect"]!!.jsonObject
            val st = Warranty.status(i["months"]?.jsonPrimitive?.intOrNull, i["distance"]?.jsonPrimitive?.longOrNull, s(i["unit"]).orEmpty(),
                s(x["start_date"]), x["start_mileage"]?.jsonPrimitive?.longOrNull, s(x["today"])!!, x["mileage"]?.jsonPrimitive?.longOrNull, s(x["unit"]) ?: "mi")
            val label = c.toString().take(120)
            assertEquals(label, s(e["state"]), st.state)
            assertEquals(label, s(e["ends_date"]), st.endsDate)
            assertEquals(label, e["ends_d"]?.jsonPrimitive?.longOrNull, st.endsD)
            assertEquals(label, e["left"]?.jsonPrimitive?.doubleOrNull, st.left)
            assertEquals(label, s(e["ended_by"]), st.endedBy)
            assertEquals(label, e["needs_date"]!!.jsonPrimitive.boolean, st.needsDate)
            assertEquals(label, e["near"]!!.jsonPrimitive.boolean, st.near)
        }
    }

    @Test fun termText() {
        assertEquals("5 years / 60,000 mi", Warranty.termText(60, 60000, "mi"))
        assertEquals("15 years, any miles", Warranty.termText(180, null, ""))
        assertEquals("18 months / 20,000 km", Warranty.termText(18, 20000, "km"))
    }
}
