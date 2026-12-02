// The typing rules for dates and mileage (InputFormat.kt) against the same table the web app runs (catalog/input_format_tests.json).
package com.ratchetwrench.app

import com.ratchetwrench.app.ui.formatDateDigits
import com.ratchetwrench.app.ui.groupThousands
import com.ratchetwrench.app.ui.validDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class InputFormatTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/input_format_tests.json").isFile }
    private val t = Json.parseToJsonElement(File(root, "catalog/input_format_tests.json").readText()).jsonObject
    private fun s(o: kotlinx.serialization.json.JsonObject, k: String) = o[k]!!.jsonPrimitive.content

    @Test fun typingADateAddsTheDashes() {
        for (c in t["date_typing"]!!.jsonArray.map { it.jsonObject }) assertEquals("${s(c, "raw")} after ${s(c, "previous")}", s(c, "out"), formatDateDigits(s(c, "raw"), s(c, "previous")))
    }
    @Test fun onlyRealDatesAreValid() {
        for (c in t["valid_dates"]!!.jsonArray.map { it.jsonObject }) assertEquals(s(c, "text"), c["valid"]!!.jsonPrimitive.content.toBoolean(), validDate(s(c, "text")))
    }
    @Test fun mileageGetsThousandsSeparators() {
        for (c in t["thousands"]!!.jsonArray.map { it.jsonObject }) assertEquals(s(c, "text"), s(c, "out"), groupThousands(s(c, "text")))
    }
    @Test fun theCursorStaysAfterTheDigitJustTyped() {
        for (c in t["date_caret"]!!.jsonArray.map { it.jsonObject }) {
            val out = formatDateDigits(s(c, "raw"), s(c, "previous"))
            assertEquals(s(c, "raw"), s(c, "out"), out)
            assertEquals(s(c, "raw") + " cursor at " + s(c, "caret"), c["caret_out"]!!.jsonPrimitive.content.toInt(), com.ratchetwrench.app.ui.dateCaret(s(c, "raw"), c["caret"]!!.jsonPrimitive.content.toInt(), out))
        }
    }
}
