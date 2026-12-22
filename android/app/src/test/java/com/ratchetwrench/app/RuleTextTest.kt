// RuleTextTest.kt — how a schedule line listed at set mileages reads: the shared cases in catalog/rule_text_tests.json,
// the same ones web/tests/rule-text.test.mjs runs.
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.ScheduleGrid
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class RuleTextTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/rule_text_tests.json").isFile }

    @Test fun sharedCases() {
        val cases = Json.parseToJsonElement(File(root, "catalog/rule_text_tests.json").readText()).jsonObject["cases"]!!.jsonArray
        for (c in cases.map { it.jsonObject }) {
            val first = c["first"]!!.let { if (it is JsonNull) null else it.jsonPrimitive.content }
            val got = ScheduleGrid.pointsText(c["d"]!!.jsonArray.map { it.jsonPrimitive.long }, c["m"]!!.jsonArray.map { it.jsonPrimitive.long }, "mi", c["em"]?.jsonPrimitive?.intOrNull)
            assertEquals(c["name"]!!.jsonPrimitive.content, first to c["then"]!!.jsonPrimitive.content, got)
        }
    }
}
