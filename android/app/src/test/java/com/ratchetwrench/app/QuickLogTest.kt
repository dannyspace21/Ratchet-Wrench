// QuickLogTest.kt — Quick Log's service row and the automatic total follow the same shared cases as the web app (catalog/quick_log_tests.json).
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.QuickLog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class QuickLogTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/quick_log_tests.json").isFile }
    private val cases = Json.parseToJsonElement(File(root, "catalog/quick_log_tests.json").readText()).jsonObject
    private fun i(e: JsonElement?) = if (e == null || e is JsonNull) null else e.jsonPrimitive.int
    private fun strings(e: JsonElement?) = if (e == null || e is JsonNull) null else e.jsonArray.map { it.jsonPrimitive.content }

    @Test fun theTotalFollowsTheLinesUnlessTypedByHand() {
        for (c in cases["next_total"]!!.jsonArray.map { it.jsonObject }) {
            val r = c["result"]!!.jsonObject
            assertEquals(c.toString(), i(r["total"]) to i(r["auto"]), QuickLog.nextTotal(i(c["total"]), i(c["auto"]), i(c["sum"])))
        }
    }

    @Test fun aTotalThatDisagreesIsFlagged() {
        for (c in cases["disagrees"]!!.jsonArray.map { it.jsonObject })
            assertEquals(c.toString(), c["result"]!!.jsonPrimitive.boolean, QuickLog.disagrees(i(c["total"]), i(c["sum"])))
    }

    @Test fun theRowKeepsTheOwnersOrderAndFallsBackToTheDefaults() {
        assertEquals(strings(cases["default"]), QuickLog.DEFAULT)
        for (c in cases["resolve"]!!.jsonArray.map { it.jsonObject })
            assertEquals(c.toString(), strings(c["result"]), QuickLog.resolve(strings(c["saved"]), strings(c["valid"])!!))
    }
}
