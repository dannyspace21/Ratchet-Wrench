// JobTimeTest.kt — the Service Board and job time (D143) follow the same shared cases as the web app (catalog/job_time_tests.json).
package com.ratchetwrench.app

import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.Job
import com.ratchetwrench.app.data.Reminder
import com.ratchetwrench.app.data.VehicleRecall
import com.ratchetwrench.app.domain.JobTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.time.Instant

class JobTimeTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/job_time_tests.json").isFile }
    private val cases = Json.parseToJsonElement(File(root, "catalog/job_time_tests.json").readText()).jsonObject
    private fun list(k: String) = cases[k]!!.jsonArray.map { it.jsonObject }
    private fun i(e: JsonElement?) = if (e == null || e is JsonNull) null else e.jsonPrimitive.int
    private fun s(e: JsonElement?) = if (e == null || e is JsonNull) null else e.jsonPrimitive.content
    private val label: (String) -> String = { it }

    @Test fun durationText() {
        for (c in list("duration")) assertEquals(c.toString(), s(c["text"]), JobTime.durText(i(c["minutes"])))
    }

    @Test fun hoursAndMinutesBoxes() {
        for (c in list("join")) assertEquals(c.toString(), i(c["minutes"]), JobTime.join(s(c["h"])!!, s(c["m"])!!))
        assertEquals("1" to "55", JobTime.split(115)); assertEquals("" to "", JobTime.split(null))
    }

    @Test fun theRunningTimer() {
        for (c in list("clock")) {
            val now = Instant.parse(s(c["now"])).toEpochMilli()
            assertEquals(c.toString(), s(c["text"]), JobTime.clockText(s(c["started"])!!, now))
            assertEquals(c.toString(), i(c["minutes"]), JobTime.timerMinutes(s(c["started"])!!, now))
        }
    }

    private fun entry(o: JsonObject) = Entry(vehicle_id = "v1", date = s(o["date"]) ?: "2026-01-01", performed_by = s(o["performed_by"]) ?: "diy",
        minutes = i(o["minutes"]), cost_cents = i(o["cost_cents"]), parts_cost_cents = i(o["parts_cost_cents"]), deleted_at = s(o["deleted_at"]))

    @Test fun diyHoursPartsAndWhatAShopWouldCharge() {
        for (c in list("diy")) {
            val d = JobTime.diy(c["entries"]!!.jsonArray.map { entry(it.jsonObject) }, i(c["rate_cents"]))
            val name = s(c["name"])
            assertEquals(name, i(c["jobs"]), d.jobs)
            assertEquals(name, i(c["minutes"]), d.minutes)
            assertEquals(name, i(c["parts_cents"]), d.partsCents)
            assertEquals(name, i(c["saved_cents"]), d.savedCents)
            assertEquals(name, i(c["shop_cents"]), d.shopCents)
        }
    }

    @Test fun theBoardColumns() {
        for (c in list("board")) {
            val reminders = c["reminders"]!!.jsonArray.map { it.jsonObject }.map { r ->
                Reminder(id = s(r["id"])!!, vehicle_id = s(r["vehicle_id"])!!, type_key = s(r["type_key"])!!, title = s(r["title"]) ?: "",
                    enabled = r["enabled"]?.jsonPrimitive?.boolean ?: true) to s(r["due"]!!.jsonObject["status"])!!
            }
            val recalls = c["recalls"]!!.jsonArray.map { it.jsonObject }.map { r ->
                VehicleRecall(id = s(r["id"])!!, vehicle_id = s(r["vehicle_id"])!!, campaign = s(r["campaign"])!!, component = s(r["component"]) ?: "",
                    status = s(r["status"])!!, park_it = r["park_it"]?.jsonPrimitive?.boolean ?: false)
            }
            val jobs = c["jobs"]!!.jsonArray.map { it.jsonObject }.map { j ->
                Job(id = s(j["id"])!!, vehicle_id = s(j["vehicle_id"])!!, title = s(j["title"])!!, type_key = s(j["type_key"]) ?: "custom",
                    reminder_id = s(j["reminder_id"]), recall_id = s(j["recall_id"]), status = s(j["status"])!!, started_at = s(j["started_at"]),
                    done_at = s(j["done_at"]), deleted_at = s(j["deleted_at"]))
            }
            val cols = JobTime.columns(jobs, reminders, recalls, Instant.parse(s(c["now"])).toEpochMilli(), label)
            fun keys(k: String) = c[k]!!.jsonArray.map { it.jsonPrimitive.content }
            val name = s(c["name"])
            assertEquals(name, keys("up"), cols.up.map { it.key })
            assertEquals(name, keys("parts"), cols.parts.map { it.key })
            assertEquals(name, keys("in_progress"), cols.inProgress.map { it.key })
            assertEquals(name, keys("done"), cols.done.map { it.key })
        }
    }
}
