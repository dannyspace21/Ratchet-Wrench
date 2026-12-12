// ObdTest.kt — Pulse (D141): reading ELM327 replies, decoding trouble codes, the demo adapter, merging reads into saved codes,
// and Frodo's graph additions.  All on the build machine; nothing here needs a car.
package com.ratchetwrench.app

import com.ratchetwrench.app.data.DiagCode
import com.ratchetwrench.app.data.DiagMerge
import com.ratchetwrench.app.domain.alpha.GGuard
import com.ratchetwrench.app.domain.alpha.GNode
import com.ratchetwrench.app.domain.alpha.KGraph
import com.ratchetwrench.app.domain.obd.CodeRead
import com.ratchetwrench.app.domain.obd.DemoLink
import com.ratchetwrench.app.domain.obd.DtcText
import com.ratchetwrench.app.domain.obd.Elm327
import com.ratchetwrench.app.domain.obd.FoundCode
import com.ratchetwrench.app.domain.obd.FrodoGraph
import com.ratchetwrench.app.domain.obd.ObdException
import com.ratchetwrench.app.domain.obd.ObdParse
import com.ratchetwrench.app.domain.obd.Pids
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Locale

class ObdTest {
    @Test fun troubleCodeBytesDecodeToTheirLetterAndDigits() {
        assertEquals("P0133", ObdParse.dtc(0x01, 0x33))
        assertEquals("P0420", ObdParse.dtc(0x04, 0x20))
        assertEquals("C0123", ObdParse.dtc(0x41, 0x23))
        assertEquals("B0100", ObdParse.dtc(0x81, 0x00))
        assertEquals("U0100", ObdParse.dtc(0xC1, 0x00))
        assertEquals("P2A00", ObdParse.dtc(0x2A, 0x00))
        assertNull("00 00 is padding", ObdParse.dtc(0, 0))
    }

    @Test fun codesFromCanOlderCarsAndLongReplies() {
        assertEquals(listOf("P0133", "P0301"), ObdParse.codes("43 02 01 33 03 01\r\r>", 0x43))                      // CAN: count byte first
        assertEquals(listOf("P0133", "P0301", "P0420"), ObdParse.codes("43 01 33 03 01 00 00\r43 04 20 00 00 00 00\r>", 0x43))  // older: no count
        assertEquals(listOf("P0133", "P0301", "P0420", "P0171"), ObdParse.codes("00A\r0: 43 04 01 33 03 01\r1: 04 20 01 71 00 00\r>", 0x43))
        assertEquals(listOf("P0171"), ObdParse.codes("SEARCHING...\r47 01 01 71\r>", 0x47))
        assertEquals(emptyList<String>(), ObdParse.codes("43 00\r>", 0x43))
        assertEquals(emptyList<String>(), ObdParse.codes("NO DATA\r>", 0x43))
        assertEquals(emptyList<String>(), ObdParse.codes("47 01 01 71", 0x43))   // a reply to another request is ignored
    }

    @Test fun liveReadingsAndWhatTheCarSupports() {
        assertEquals(1726.0, ObdParse.reading(Pids.byKey.getValue("rpm"), "41 0C 1A F8\r\r>")!!, 0.001)
        assertEquals(60.0, ObdParse.reading(Pids.byKey.getValue("speed"), "SEARCHING...\r41 0D 3C\r\r>")!!, 0.001)
        assertEquals(14.1, ObdParse.reading(Pids.byKey.getValue("voltage"), "410E\r41 42 37 14")!!, 0.001)   // headers off, spaces optional
        assertNull(ObdParse.reading(Pids.byKey.getValue("rpm"), "NO DATA"))
        assertNull(ObdParse.reading(Pids.byKey.getValue("rpm"), "41 0C 1A"))   // too short: not a reading
        val s = ObdParse.supported(0x00, "41 00 BE 3F B8 13")
        assertTrue(0x0C in s && 0x0D in s && 0x05 in s && 0x20 in s)
        assertFalse(0x02 in s)
        assertEquals(true to 2, ObdParse.monitorStatus("41 01 82 07 65 04"))
        assertEquals("P0420", ObdParse.freezeCode("42 02 00 04 20"))
    }

    @Test fun valuesShowInTheVehiclesOwnUnitsAndNeverTheDeviceNumberFormat() {
        val coolant = Pids.byKey.getValue("coolant"); val speed = Pids.byKey.getValue("speed")
        assertEquals("194°F", Pids.text(coolant, 90.0, "mi"))
        assertEquals("90°C", Pids.text(coolant, 90.0, "km"))
        assertEquals("62 mph", Pids.text(speed, 100.0, "mi"))
        assertEquals("100 km/h", Pids.text(speed, 100.0, "km"))
        val was = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)   // writes 1.726 and 14,1
            assertEquals("1,726 rpm", Pids.text(Pids.byKey.getValue("rpm"), 1726.0, "mi"))
            assertEquals("14.1 V", Pids.text(Pids.byKey.getValue("voltage"), 14.1, "mi"))
        } finally { Locale.setDefault(was) }
    }

    @Test fun codeWordsFromTheListOrTheirFamily() {
        val cat = mapOf("P0420" to "Catalytic converter efficiency below threshold (bank 1)")
        assertEquals("Catalytic converter efficiency below threshold (bank 1)", DtcText.describe("p0420", cat))
        assertTrue(DtcText.describe("P1234", cat).contains("manufacturer"))
        assertTrue(DtcText.describe("P0399", cat).startsWith("Engine or transmission code, ignition or misfire"))
        assertTrue(DtcText.describe("U0999", cat).startsWith("Network"))
    }

    @Test fun theDemoAdapterConnectsReadsAndClears() = runBlocking {
        val link = DemoLink()
        val elm = Elm327(link)
        elm.start()
        val keys = elm.available().map { it.key }
        assertTrue(keys.containsAll(listOf("rpm", "coolant", "voltage", "speed", "fuel", "oil")))
        val live = elm.read(elm.available())
        assertTrue("idle rpm", live.getValue("rpm") in 600.0..900.0)
        val read = elm.readCodes()
        assertEquals(listOf(FoundCode("P0171", "pending"), FoundCode("P0420", "stored")), read.codes.sortedBy { it.code })
        assertEquals(true, read.milOn)
        assertEquals(83.0, read.freeze.getValue("P0420").getValue("coolant"), 0.001)
        assertEquals(2140.0, read.freeze.getValue("P0420").getValue("rpm"), 0.001)
        assertTrue(elm.clearCodes())
        assertTrue(elm.readCodes().codes.isEmpty())
    }

    @Test fun aCarThatIsOffGivesAPlainMessage() = runBlocking {
        val link = DemoLink().apply { carOn = false }
        try { Elm327(link).start(); fail("should not connect") }
        catch (e: ObdException) { assertTrue(e.message!!, e.message!!.contains("ignition")) }
    }

    private fun code(c: String, status: String = "stored", open: Boolean = true) =
        DiagCode(vehicle_id = "v1", code = c, status = status, description = c, first_seen = "2026-01-01T00:00:00Z", last_seen = "2026-01-01T00:00:00Z",
            cleared_at = if (open) null else "2026-01-02T00:00:00Z")

    @Test fun readsMergeIntoSavedCodes() {
        val now = "2026-03-01T10:00:00Z"
        // first read: both codes are new, with the freeze frame kept on the one that has it
        val first = DiagMerge.merge("v1", emptyList(), CodeRead(listOf(FoundCode("P0420", "stored"), FoundCode("P0171", "pending")),
            mapOf("P0420" to mapOf("rpm" to 2140.0)), true), now, 48210) { "words for $it" }
        assertEquals(listOf("P0420", "P0171"), first.new.map { it.code })
        assertEquals("rpm=2140.0", first.new[0].freeze)
        assertEquals(48210, first.new[0].mileage)
        assertEquals("words for P0420", first.new[0].description)
        // second read: P0171 became stored, P0420 went away by itself, nothing is new
        val open = first.save
        val second = DiagMerge.merge("v1", open, CodeRead(listOf(FoundCode("P0171", "stored")), emptyMap(), true), "2026-03-02T10:00:00Z", 48300) { it }
        assertTrue(second.new.isEmpty())
        val p0171 = second.save.single { it.code == "P0171" }; val p0420 = second.save.single { it.code == "P0420" }
        assertEquals("stored", p0171.status); assertTrue(p0171.open); assertEquals(open.single { it.code == "P0171" }.id, p0171.id)
        assertFalse(p0420.open); assertEquals("car", p0420.cleared_by)
    }

    @Test fun frodoAddsCodesAndReadingsToTheGraphAndSauronsGraphIsUntouched() {
        val g = KGraph(listOf(GNode("veh", "vehicle", "Car"), GNode("sys:Exhaust", "system", "Exhaust"),
            GNode("cmp:catalytic_converter", "component", "Catalytic converter", records = 1)), emptyList(), GGuard(3000, 3, false))
        assertTrue(FrodoGraph.extend(g, emptyList(), emptyMap(), "mi") === g)
        val x = FrodoGraph.extend(g, listOf(code("P0420"), code("P0420", open = false), code("P0171", open = false)), mapOf("coolant" to (90.0 to 12)), "mi")
        val ids = x.nodes.map { it.id }
        assertTrue(ids.containsAll(listOf("sys:Diagnostics", "cmp:obd_codes", "ref:dtc:P0420", "ref:dtc:P0171", "cmp:obd_live", "ref:obd:coolant")))
        assertEquals("Read by Pulse · open", x.nodes.single { it.id == "ref:dtc:P0420" }.source)
        assertEquals("Read by Pulse · cleared", x.nodes.single { it.id == "ref:dtc:P0171" }.source)
        assertTrue(x.nodes.single { it.id == "ref:dtc:P0420" }.title!!.contains("seen 2 times"))
        assertTrue("tied to the catalytic converter", x.edges.any { it.from == "cmp:catalytic_converter" && it.to == "ref:dtc:P0420" && it.dashed })
        assertEquals("Coolant 194°F", x.nodes.single { it.id == "ref:obd:coolant" }.label)
        assertEquals(3, g.nodes.size)   // the original graph object isn't changed
    }

    @Test fun everyListedCodeIsWellFormed() {
        val text = java.io.File("src/main/assets/dtc_codes.json").readText()
        val map = kotlinx.serialization.json.Json.parseToJsonElement(text).let { it as kotlinx.serialization.json.JsonObject }
        assertTrue(map.size > 150)
        for ((k, v) in map) {
            assertTrue(k, Regex("^[PCBU][0-3][0-9A-F]{3}$").matches(k))
            assertTrue(k, (v as kotlinx.serialization.json.JsonPrimitive).content.isNotBlank())
        }
    }

    /** D142: the phone and the web show a reading, and rate a code, the same way (catalog/pulse_tests.json, also run by web/tests/pulse.test.mjs). */
    @Test fun readingTextAndSeverityMatchTheWeb() {
        val root = generateSequence(java.io.File("").absoluteFile) { it.parentFile }.first { java.io.File(it, "catalog/pulse_tests.json").isFile }
        val t = kotlinx.serialization.json.Json.parseToJsonElement(java.io.File(root, "catalog/pulse_tests.json").readText()).jsonObject
        for (c in t["readings"]!!.jsonArray.map { it.jsonObject }) {
            val p = Pids.byKey.getValue(c["key"]!!.jsonPrimitive.content)
            assertEquals(c.toString(), c["text"]!!.jsonPrimitive.content, Pids.text(p, c["metric"]!!.jsonPrimitive.double, c["unit"]!!.jsonPrimitive.content))
        }
        for (c in t["severity"]!!.jsonArray.map { it.jsonObject })
            assertEquals(c.toString(), c["level"]!!.jsonPrimitive.content, DtcText.severity(c["code"]!!.jsonPrimitive.content, c["status"]!!.jsonPrimitive.content))
    }
}
