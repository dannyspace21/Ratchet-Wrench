// HealthSignsTest.kt — what saved readings say about parts (D190): the same cases as the web (catalog/health_tests.json), and Frodo's graph.
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.obd.HealthPoint
import com.ratchetwrench.app.domain.obd.HealthSigns
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.time.Instant

class HealthSignsTest {
    private val t = Json.parseToJsonElement(File(generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/health_tests.json").isFile },
        "catalog/health_tests.json").readText()).jsonObject
    private fun pointsOf(l: kotlinx.serialization.json.JsonArray): Map<String, List<HealthPoint>> = HealthSigns.points(l.asSequence().map { it.jsonArray }.map { (at, readings) ->
        Instant.parse(at.jsonPrimitive.content).toEpochMilli() to readings.jsonPrimitive.content.split(';').associate { it.substringBefore('=') to it.substringAfter('=').toDouble() } })
    private val points = pointsOf(t["snapshots"]!!.jsonArray)

    @Test fun howEachSignIsNow() {
        val now = HealthSigns.now(points); val want = t["now"]!!.jsonArray.map { it.jsonArray }
        assertEquals(want.map { Triple(it[0].jsonPrimitive.content, it[2].jsonPrimitive.int, it[3].jsonPrimitive.boolean) }, now.map { Triple(it.rule.key, it.count, it.healthy) })
        now.zip(want).forEach { (h, w) -> assertEquals(h.rule.key, w[1].jsonPrimitive.double, h.value, 0.001) }
    }

    @Test fun beforeAndAfterEachService() {
        for (c in t["cases"]!!.jsonArray.map { it.jsonObject }) {
            val got = HealthSigns.changes(c["part"]!!.jsonPrimitive.content,
                c["services"]!!.jsonArray.map { it.jsonArray }.map { (id, d) -> id.jsonPrimitive.content to Instant.parse(d.jsonPrimitive.content + "T00:00:00Z").toEpochMilli() }, points)
            val want = c["changes"]!!.jsonObject
            assertEquals(c.toString(), want.keys, got.keys)
            for ((id, l) in want) l.jsonArray.map { it.jsonArray }.zip(got.getValue(id)).forEach { (w, g) ->
                assertEquals(w[0].jsonPrimitive.content, g.rule.key)
                assertEquals(w[1].jsonPrimitive.double, g.before, 0.001); assertEquals(w[2].jsonPrimitive.double, g.after, 0.001)
            }
        }
    }

    @Test fun aRearO2SensorThatStartsToSwing() {
        val s = t["swing"]!!.jsonObject; val p = pointsOf(s["snapshots"]!!.jsonArray)
        val got = HealthSigns.now(p).filter { it.rule.swing }; val want = s["now"]!!.jsonArray.map { it.jsonArray }
        assertEquals(want.map { Triple(it[0].jsonPrimitive.content, it[2].jsonPrimitive.int, it[3].jsonPrimitive.boolean) }, got.map { Triple(it.rule.key, it.count, it.healthy) })
        assertEquals(want[0][1].jsonPrimitive.double, got[0].value, 0.001)
        val (key, weeks) = s["weekly"]!!.jsonArray; val rule = HealthSigns.RULES.single { it.key == key.jsonPrimitive.content }
        assertEquals(weeks.jsonArray.map { it.jsonPrimitive.double }, HealthSigns.weekly(rule, p.getValue(rule.key)).map { Math.round(it.value * 1000) / 1000.0 })
    }

    @Test fun healthyRangesReadTheSameAsOnTheWeb() {
        for ((k, unit, text) in t["texts"]!!.jsonArray.map { r -> r.jsonArray.map { it.jsonPrimitive.content } })
            assertEquals(text, HealthSigns.range(HealthSigns.RULES.single { it.key == k }, unit))
    }
}
