// The phone picks the same records, title, dates and sections as the computer for every set of
// report choices (issue #86).  Cases: catalog/report_filter_tests.json (made-up records).
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.CatalogData
import com.ratchetwrench.app.domain.ReportConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class ReportConfigTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/report_filter_tests.json").isFile }
    private val cat = Json { ignoreUnknownKeys = true }.decodeFromString(CatalogData.serializer(), File(root, "catalog/catalog.json").readText()).report

    @Test fun sameChoicesAsTheComputer() {
        val doc = Json.parseToJsonElement(File(root, "catalog/report_filter_tests.json").readText()).jsonObject
        val today = LocalDate.parse(doc["today"]!!.jsonPrimitive.content)
        val entries = doc["entries"]!!.jsonArray.map { it.jsonObject }.sortedBy { it["date"]!!.jsonPrimitive.content }
        for (c0 in doc["cases"]!!.jsonArray) {
            val c = c0.jsonObject
            val name = c["name"]!!.jsonPrimitive.content
            val q = c["query"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }
            val cfg = ReportConfig.fromQuery(q, cat, today)
            val ids = entries.filter { cfg.includes(it["kind"]!!.jsonPrimitive.content, it["date"]!!.jsonPrimitive.content) }.map { it["id"]!!.jsonPrimitive.content }
            assertEquals(name, c["ids"]!!.jsonArray.map { it.jsonPrimitive.content }, ids)
            assertEquals(name, c["title"]!!.jsonPrimitive.content, cfg.title)
            assertEquals(name, (c["from"] as? JsonNull)?.let { null } ?: c["from"]!!.jsonPrimitive.contentOrNull, cfg.from?.toString())
            assertEquals(name, (c["to"] as? JsonNull)?.let { null } ?: c["to"]!!.jsonPrimitive.contentOrNull, cfg.to?.toString())
            assertEquals(name, c["sections"]!!.jsonArray.map { it.jsonPrimitive.content }, cfg.sections)
            assertEquals(name, c["photos"]!!.jsonPrimitive.content, cfg.photos)
            assertEquals(name, c["notes"]!!.jsonPrimitive.boolean, cfg.notes)
            assertEquals(name, c["front_matter"]!!.jsonPrimitive.boolean, cfg.frontMatter)
            assertEquals(name, c["cover"]!!.jsonPrimitive.contentOrNull, if (cfg.frontMatter) cfg.cover else null)
            // Chosen photos and documents: same as the computer.
            val photoIds = doc["photos"]!!.jsonArray.map { it.jsonObject }
                .filter { it["entry"]!!.jsonPrimitive.content in ids && cfg.photoOk(it["id"]!!.jsonPrimitive.content) }.map { it["id"]!!.jsonPrimitive.content }
            assertEquals(name, c["photo_ids"]!!.jsonArray.map { it.jsonPrimitive.content }, photoIds)
            val plan = cfg.planDocuments(doc["documents"]!!.jsonArray.map { it.jsonObject }
                .map { it["id"]!!.jsonPrimitive.content to it["pages"]!!.jsonPrimitive.contentOrNull?.toInt() }, cat.documents)
            assertEquals(name, c["docs"]!!.jsonArray.map { it.jsonObject }.map { com.ratchetwrench.app.domain.DocPlan(
                it["id"]!!.jsonPrimitive.content, it["mode"]!!.jsonPrimitive.content, it["pages"]!!.jsonPrimitive.content.toInt()) }, plan)
        }
    }

    @Test fun untouchedChoicesSendNothingSoTheReportIsUnchanged() {
        val full = cat.presets.first { it.key == "complete" }
        assertTrue(ReportConfig.query("complete", full.sections, full.photos, full.notes, "all", "", "", cat).isEmpty())
        val sale = ReportConfig.query("sale", cat.presets.first { it.key == "sale" }.sections, "all", false, "all", "", "", cat)
        assertEquals("sale", sale["preset"]); assertEquals("0", sale["notes"])
        // What the screen sends reads back as the same choices.
        val back = ReportConfig.fromQuery(sale, cat)
        assertEquals(listOf("summary", "specs", "maintenance", "repair", "inspection", "parts"), back.sections)
        // Chosen photos and documents are sent, and read back the same.
        val full2 = cat.presets.first { it.key == "complete" }
        val withDocs = ReportConfig.query("complete", full2.sections, "selected", true, "all", "", "", cat, listOf("p1"), listOf("d1" to "att", "d2" to "ref", "d3" to ""))
        assertEquals("p1", withDocs["photo_ids"]); assertEquals("att:d1,ref:d2", withDocs["docs"])
        val read = ReportConfig.fromQuery(withDocs, cat)
        assertTrue(read.photoOk("p1") && !read.photoOk("p2"))
        assertEquals(listOf("d1" to "att", "d2" to "ref"), read.docs)
    }

    @Test fun wrenchMotionMatchesTheWebTiming() {
        val m = com.ratchetwrench.app.ui.WrenchMotion
        assertEquals(0f, m.at(m.TURN, 0f), 0.01f)
        assertEquals(60f, m.at(m.TURN, .40f), 0.01f)   // turned
        assertEquals(-32f, m.at(m.LIFT, .60f), 0.01f)  // slid up
        assertEquals(60f, m.at(m.BOLT, .90f), 0.01f)   // the bolt stays turned
        assertEquals(0f, m.at(m.LIFT, 1f), 0.01f)      // back at the start
        assertEquals(30f, m.at(m.TURN, .20f), 0.5f)    // ease-in-out is symmetric
    }
}
