// BikeScheduleTest.kt — the motorcycle maintenance table reader (D187) gives exactly the server's lines, on real pages of
// four makers' manuals and on made-up layouts (catalog/bike_schedule_reads.json).
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.BikeSchedule
import com.ratchetwrench.app.domain.GridPage
import com.ratchetwrench.app.domain.GridRule
import com.ratchetwrench.app.domain.GridWord
import com.ratchetwrench.app.domain.ScheduleReader
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class BikeScheduleTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/bike_schedule_reads.json").isFile }
    private val cases = Json.parseToJsonElement(File(root, "catalog/bike_schedule_reads.json").readText()).jsonObject["cases"]!!.jsonArray.map { it.jsonObject }
    private fun s(e: JsonElement?) = e!!.jsonPrimitive.content
    private fun d(e: JsonElement) = e.jsonPrimitive.double

    private fun grids(c: JsonObject) = c["grids"]!!.jsonObject.entries.associate { (k, v) ->
        val p = v.jsonObject
        k.toInt() to GridPage(d(p["w"]!!), d(p["h"]!!),
            p["words"]!!.jsonArray.map { it.jsonArray }.map { GridWord(d(it[0]), d(it[1]), d(it[2]), d(it[3]), s(it[4])) },
            p["rules"]!!.jsonArray.map { it.jsonArray }.map { GridRule(d(it[0]), d(it[1]), d(it[2]), d(it[3])) })
    }

    @Test fun readsTheSameLinesAsTheServer() {
        for (c in cases) {
            val name = s(c["name"])
            val (jobs, pages) = BikeSchedule.readGrids(grids(c))
            val want = c["expect"]!!.jsonObject
            val lines = want["jobs"]!!.jsonArray.map { it.jsonObject }
            assertEquals(name, lines.map { s(it["name"]) }, jobs.map { it.name })
            for ((w, j) in lines.zip(jobs)) {
                val at = "$name: ${j.name}"
                assertEquals(at, w["rule"], Json.parseToJsonElement(j.rule.json()))
                assertEquals(at, listOf("verb", "notes", "quote", "job").map { s(w[it]) }, listOf(j.verb, j.notes, j.quote, j.job))
                assertEquals(at, w["sure"]!!.jsonPrimitive.boolean, j.sure)
                assertEquals(at, w["page"]!!.jsonPrimitive.int, j.page)
            }
            assertEquals(name, want["pages"]!!.jsonArray.map { it.jsonPrimitive.int }, pages)
        }
    }

    @Test fun aMotorcyclesTableIsItsSchedule() {
        val grids = grids(cases.first { s(it["name"]).startsWith("Ducati") })
        val pages = List(108) { "" }
        val got = ScheduleReader.readDocument(pages, null, grids, "motorcycle")
        assertEquals("included", got.state)
        assertEquals(40, got.items.size)
        assertEquals("oil_change", got.items[0].typeKey)
        assertEquals("replace", got.items.first { it.name == "Renew the timing belts" }.action)
        assertEquals(40, ScheduleReader.readDocument(pages, null, grids, "car").items.size)       // only because the text has none
        assertEquals("none_found", ScheduleReader.readDocument(pages).state)
    }
}
