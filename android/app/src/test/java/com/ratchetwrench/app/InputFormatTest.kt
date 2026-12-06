// The typing rules for dates and mileage (InputFormat.kt) against the same table the web app runs (catalog/input_format_tests.json).
package com.ratchetwrench.app

import com.ratchetwrench.app.ui.dateProblem
import com.ratchetwrench.app.ui.earliestDate
import com.ratchetwrench.app.ui.formatDateDigits
import com.ratchetwrench.app.ui.groupThousands
import com.ratchetwrench.app.ui.groupMoney
import com.ratchetwrench.app.ui.moneyDigits
import com.ratchetwrench.app.ui.moneyFinal
import com.ratchetwrench.app.ui.moneyInputText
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
    @Test fun theEarliestDateIsTheModelYearMinusOne() {
        for (c in t["earliest_dates"]!!.jsonArray.map { it.jsonObject })
            assertEquals(c.toString(), c["earliest"]!!.let { if (it is kotlinx.serialization.json.JsonNull) null else it.jsonPrimitive.content },
                earliestDate(c["year"]!!.let { if (it is kotlinx.serialization.json.JsonNull) null else it.jsonPrimitive.content.toInt() }))
    }
    @Test fun badDatesAreNamedAtOnce() {
        fun str(c: kotlinx.serialization.json.JsonObject, k: String) = c[k]!!.let { if (it is kotlinx.serialization.json.JsonNull) null else it.jsonPrimitive.content }
        for (c in t["date_problems"]!!.jsonArray.map { it.jsonObject })
            assertEquals(c.toString(), str(c, "problem"), dateProblem(str(c, "text"), str(c, "min"), str(c, "max")))
    }
    @Test fun mileageGetsThousandsSeparators() {
        for (c in t["thousands"]!!.jsonArray.map { it.jsonObject }) assertEquals(s(c, "text"), s(c, "out"), groupThousands(s(c, "text")))
        for (c in t["money_typing"]!!.jsonArray.map { it.jsonObject }) {
            assertEquals(s(c, "text"), s(c, "out"), moneyDigits(s(c, "text")))
            assertEquals(s(c, "text"), s(c, "shown"), groupMoney(s(c, "text")))
        }
        for (c in t["money_final"]!!.jsonArray.map { it.jsonObject }) assertEquals(s(c, "text"), s(c, "out"), moneyFinal(s(c, "text")))
        // Amounts put into a box are the same whatever the phone's language (never "21500,00").
        val was = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            assertEquals("21500.00", moneyInputText(2150000)); assertEquals("0.05", moneyInputText(5)); assertEquals("", moneyInputText(null))
        } finally { java.util.Locale.setDefault(was) }
    }
    @Test fun theCursorStaysAfterTheDigitJustTyped() {
        for (c in t["date_caret"]!!.jsonArray.map { it.jsonObject }) {
            val out = formatDateDigits(s(c, "raw"), s(c, "previous"))
            assertEquals(s(c, "raw"), s(c, "out"), out)
            assertEquals(s(c, "raw") + " cursor at " + s(c, "caret"), c["caret_out"]!!.jsonPrimitive.content.toInt(), com.ratchetwrench.app.ui.dateCaret(s(c, "raw"), c["caret"]!!.jsonPrimitive.content.toInt(), out))
        }
    }
}
