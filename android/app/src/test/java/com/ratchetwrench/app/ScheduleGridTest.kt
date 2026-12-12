// ScheduleGridTest.kt — the Service Schedule's mileage grid and the reminders it adds (issue #118), checked against the
// SAME cases as the web app and the server (catalog/schedule_grid_tests.json).
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.GridLine
import com.ratchetwrench.app.domain.SchedLine
import com.ratchetwrench.app.domain.ScheduleGrid
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ScheduleGridTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/schedule_grid_tests.json").isFile }
    private val cases = Json.parseToJsonElement(File(root, "catalog/schedule_grid_tests.json").readText()).jsonObject["cases"]!!.jsonArray.map { it.jsonObject }
    private fun s(e: JsonElement?) = if (e == null || e is JsonNull) null else e.jsonPrimitive.content

    @Test fun gridMatchesTheWebAppAndServer() {
        for (c in cases) {
            val lines = c["items"]!!.jsonArray.map { it.jsonObject }.map { GridLine(s(it["id"])!!, s(it["rule"]).orEmpty(), s(it["type_key"])) }
            val unit = s(c["unit"])!!
            val mileage = c["mileage"]?.jsonPrimitive?.longOrNull
            val g = ScheduleGrid.grid(lines, unit, mileage)
            val e = c["expect"]!!.jsonObject
            val name = s(c["name"])
            assertEquals(name, e["step"]!!.jsonPrimitive.long, g.step)
            assertEquals(name, e["cols"]!!.jsonArray.map { it.jsonPrimitive.long }, g.cols)
            assertEquals(name, e["next"]?.jsonPrimitive?.longOrNull, g.next)
            val hits = e["hits"]!!.jsonObject
            for ((id, cols) in hits) assertEquals("$name: $id", cols.jsonArray.map { it.jsonPrimitive.long }, g.hits[id])
            assertEquals(name, e["remind"]!!.jsonArray.map { it.jsonPrimitive.content }, ScheduleGrid.remindNow(g, unit, mileage))
        }
    }

    /** The reminders added from 3,000 mi before the milestone: same ids as the computer, never twice, never over the owner's own. */
    @Test fun dueRemindersUseTheComputersIdsAndRespectTheOwner() {
        val oil = SchedLine("oil", "Engine oil and filter", "{\"t\":\"every\",\"d\":7500,\"m\":12,\"u\":\"mi\"}", "oil_change", "accepted")
        val plugs = SchedLine("plugs", "Spark plugs", "{\"t\":\"points\",\"d\":[105000],\"u\":\"mi\"}", "spark_plugs", "accepted")
        val lines = listOf(oil, plugs)
        assertTrue(ScheduleGrid.dueReminders(lines, "mi", 64000, emptySet(), emptySet()).isEmpty())   // 3,500 mi away: not yet
        val due = ScheduleGrid.dueReminders(lines, "mi", 64800, emptySet(), emptySet())
        assertEquals(listOf("oil"), due.map { it.itemId })
        val r = due[0]
        assertEquals(java.util.UUID.nameUUIDFromBytes("ratchet-wrench:schedule-reminder:oil".toByteArray()).toString(), r.id)
        assertEquals(7500L, r.interval); assertEquals(60000L, r.lastDone); assertEquals(12, r.months)
        assertEquals("From the Service Schedule: due at 67,500 mi.", r.notes)
        // Deleted by the owner (its id is known), or the owner has an oil change reminder already: left alone.
        assertTrue(ScheduleGrid.dueReminders(lines, "mi", 64800, setOf(r.id), emptySet()).isEmpty())
        assertTrue(ScheduleGrid.dueReminders(lines, "mi", 64800, emptySet(), setOf("oil_change")).isEmpty())
        // A once-only service: the interval is the milestone itself.
        val p = ScheduleGrid.dueReminders(lines, "mi", 103000, emptySet(), setOf("oil_change")).single()
        assertEquals("plugs", p.itemId); assertEquals(105000L, p.interval); assertEquals(0L, p.lastDone)
    }

    @Test fun columnHeadings() {
        assertEquals("7.5k", ScheduleGrid.colText(7500)); assertEquals("30k", ScheduleGrid.colText(30000)); assertEquals("500", ScheduleGrid.colText(500))
    }
}
