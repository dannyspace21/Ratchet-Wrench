// ScheduleTest.kt — the Service Schedule rules on the phone, checked against
// the SAME cases as the web app (catalog/schedule_tests.json).
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.SchedLine
import com.ratchetwrench.app.domain.SchedRecord
import com.ratchetwrench.app.domain.SchedVehicle
import com.ratchetwrench.app.domain.Schedule
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class ScheduleTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/schedule_tests.json").isFile }
    private val cases = Json.parseToJsonElement(File(root, "catalog/schedule_tests.json").readText()).jsonObject["cases"]!!.jsonArray.map { it.jsonObject }
    private fun s(e: JsonElement?) = if (e == null || e is JsonNull) null else e.jsonPrimitive.content
    private fun n(e: JsonElement?) = if (e == null || e is JsonNull) null else e.jsonPrimitive.longOrNull

    private fun lines(c: JsonObject) = c["items"]!!.jsonArray.map { it.jsonObject }.map { o ->
        SchedLine(s(o["id"])!!, s(o["name"]).orEmpty(), s(o["rule"]).orEmpty(), s(o["type_key"]), s(o["review"]).orEmpty(),
            s(o["duty"]).orEmpty(), s(o["applies"]).orEmpty(), n(o["sort"])?.toInt() ?: 0, s(o["deleted_at"]) != null)
    }

    @Test fun dueStateAndOrderMatchTheWebApp() {
        for (c in cases) {
            val v = c["vehicle"]!!.jsonObject
            val history = c["history"]!!.jsonArray.map { it.jsonObject }.map {
                SchedRecord(s(it["type_key"])!!, s(it["date"])!!, n(it["mileage"]), s(it["deleted_at"]) != null)
            }
            val st = c["settings"]!!.jsonObject
            val rows = Schedule.view(lines(c), history, s(st["conditions"]), s(st["answers"]),
                SchedVehicle(n(v["current_mileage"]), s(v["mileage_unit"]) ?: "mi", s(v["purchase_type"]), s(v["purchase_date"])), s(c["today"])!!)
            val want = c["expect"]!!.jsonArray.map { it.jsonObject }.map {
                listOf(s(it["id"]), s(it["state"]), n(it["due_d"]), s(it["due_date"]), n(it["left_d"]), it["check"]!!.jsonPrimitive.boolean, s(it["last"]))
            }
            val got = rows.map { listOf(it.line.id, it.due.state, it.due.dueD, it.due.dueDate, it.due.leftD, it.check, it.due.last?.date) }
            assertEquals(want, got)
        }
    }

    @Test fun questionsMatchTheWebApp() {
        for (c in cases) {
            val want = c["questions"]!!.jsonArray.map { it.jsonObject }.map { s(it["key"]) to s(it["answer"]) }
            assertEquals(want, Schedule.questions(lines(c), s(c["settings"]!!.jsonObject["answers"])))
        }
    }

    @Test fun answersSuggestedBySpecs() {
        assertEquals("awd", Schedule.suggest("drivetrain", mapOf("drive_type" to "AWD/All-Wheel Drive")))
        assertEquals("2wd", Schedule.suggest("drivetrain", mapOf("drive_type" to "4x2")))
        assertEquals("different", Schedule.suggest("tires", mapOf("tire_size_front" to "225/40R18", "tire_size_rear" to "255/35R18")))
        assertEquals(null, Schedule.suggest("fuel", emptyMap()))
        assertEquals("drivetrain=awd;market=x", Schedule.pairsString(mapOf("market" to "x", "drivetrain" to "awd", "tires" to "")))
    }
}
