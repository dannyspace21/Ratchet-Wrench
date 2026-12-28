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
import com.ratchetwrench.app.domain.obd.LiveMileage
import com.ratchetwrench.app.domain.obd.LiveWatch
import com.ratchetwrench.app.domain.obd.MakerPids
import com.ratchetwrench.app.domain.obd.MileageAnchor
import com.ratchetwrench.app.domain.obd.SpeedMiles
import com.ratchetwrench.app.domain.obd.ObdException
import com.ratchetwrench.app.domain.obd.ObdLink
import com.ratchetwrench.app.domain.obd.ObdParse
import com.ratchetwrench.app.domain.obd.Pids
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
        // like a real car: refused with the engine running, taken with it off and the ignition on
        assertEquals(false, elm.clearCodes()); assertEquals(2, elm.readCodes().codes.size)
        link.engineOn = false
        assertEquals(0.0, elm.engineSpeed()!!, 0.0)
        assertTrue(elm.clearCodes())
        assertTrue(elm.readCodes().codes.isEmpty()); assertEquals(false, elm.readCodes().milOn)
    }

    /** The demo car behind a notepad that keeps every request, and an adapter or car that can be made to refuse some. */
    private class Spy(val refuse: (String) -> String? = { null }) : ObdLink {
        val car = DemoLink(); val sent = ArrayList<String>()
        override suspend fun send(cmd: String, timeoutMs: Long): String { sent += cmd; return refuse(cmd) ?: car.send(cmd, timeoutMs) }
        override fun close() = car.close()
    }

    @Test fun manyReadingsGoInFewRequestsAndOnlyReadingRequestsAreSent() = runBlocking {
        val spy = Spy(); val elm = Elm327(spy)
        elm.start("Lexus"); elm.learn()
        assertEquals(23, elm.available().size)            // the trims of two sensors that have none are left out
        spy.sent.clear()
        val live = elm.read(elm.available())
        assertEquals(elm.available().map { it.key }, live.keys.toList())
        assertEquals(78.0, live.getValue("atf_pan"), 2.0)
        assertTrue("requests: ${spy.sent}", spy.sent.count { !it.startsWith("AT") } <= 5)
        elm.readCodes()
        assertTrue(spy.sent.toString(), spy.sent.all { it.startsWith("AT") || it.take(2) in setOf("01", "02", "03", "07", "0A", "09", "21") })
        // codes are asked of every computer in the car, not only the one read last
        assertEquals("ATSH7DF", spy.sent.last { it.startsWith("ATSH") })
    }

    @Test fun anAdapterThatCantTakeSeveralReadingsAtOnceStillReadsThemAll() = runBlocking {
        for (answer in listOf("?", "41 0C 0B B8", "NO DATA")) {
            val spy = Spy { c -> if (c.startsWith("01") && c.length > 4) answer else null }
            val elm = Elm327(spy); elm.start("Lexus"); elm.learn()
            assertEquals(answer, 23, elm.read(elm.available()).size)
            spy.sent.clear(); elm.read(elm.available())
            assertTrue("stops trying", spy.sent.none { it.startsWith("01") && it.length > 4 })
        }
        // an adapter that can't address one computer, or an older car that isn't CAN
        for (refused in listOf("ATSH", "ATDPN")) {
            val elm = Elm327(Spy { c -> if (c.startsWith(refused)) "?" else null }); elm.start("Lexus"); elm.learn()
            assertEquals(refused, 21, elm.read(elm.available()).size)
        }
    }

    @Test fun severalReadingsInOneAnswer() {
        val lengths = mapOf(0x0C to 2, 0x0D to 1, 0x05 to 1, 0x42 to 2)
        val a = ObdParse.payloads("00B\r0:410C1AF80D3C\r1:057B4236B00000\r\r>").single()
        assertEquals(11, a.size)   // the padding is gone
        val d = ObdParse.split(a, lengths)
        assertEquals(setOf(0x0C, 0x0D, 0x05, 0x42), d.keys)
        assertEquals(listOf(0x36, 0xB0), d.getValue(0x42).toList())
        assertEquals(setOf(0x0C), ObdParse.split(intArrayOf(0x41, 0x0C, 0x1A, 0xF8, 0x05), lengths).keys)   // cut short: only what is whole
        assertEquals("JTHSE5BC2F5000001", ObdParse.vin("014\r0:4902014A5448\r1:53453542433246\r2:35303030303031\r>"))
        assertNull(ObdParse.vin("NO DATA"))
    }

    @Test fun standardFormulas() {
        fun v(key: String, vararg b: Int) = Pids.byKey.getValue(key).calc(b)
        assertEquals(400.0, v("cat_b1s1", 0x11, 0x30)!!, 0.001)
        assertEquals(1.0, v("o2b1s1_lam", 0x80, 0x00, 0x80, 0x00)!!, 0.001)
        assertEquals(0.45, v("o2b1s2_v", 90, 0xFF)!!, 0.001); assertNull(v("o2b1s2_trim", 90, 0xFF))
        assertEquals(-1.0, v("evap_press", 0xFF, 0xFC)!!, 0.001)
        assertEquals(123456.7, v("odometer", 0x00, 0x12, 0xD6, 0x87)!!, 0.001)
        assertNull(v("coolant_s2", 1, 130, 0)); assertEquals(90.0, v("coolant_s1", 1, 130, 0)!!, 0.001)
        // both ways cars number their oxygen sensors
        assertEquals(0x18, Pids.forCar(setOf(0x13) + (0x14..0x1B)).first { it.key == "o2b2s1_v" }.code)
        assertEquals(0x16, Pids.forCar(setOf(0x1D) + (0x14..0x1B)).first { it.key == "o2b2s1_v" }.code)
    }

    @Test fun transmissionTemperatureOnlyFromAnAnswerThatMakesSense() {
        val toyota = MakerPids.forMake(" LEXUS ")
        assertEquals(listOf("7E1 2182", "7E0 2182", "7E1 21D9", "7E0 21D9"), toyota.map { "${it.computer} ${it.request}" })
        assertEquals(mapOf("atf_pan" to 80.0, "atf_conv" to 85.5), toyota[0].decode("61 82 78 00 7D 80"))
        assertEquals(mapOf("atf_pan" to 80.0), toyota[0].decode("61 82 78 00 00 00"))   // no second sensor
        for (bad in listOf("7F 21 12", "NO DATA", "61 82 00 00 00 00", "61 82 FF FF FF FF", "61 D9 78 00 7D 80", "")) assertTrue(bad, toyota[0].decode(bad).isEmpty())
        assertTrue(MakerPids.forMake("Ford").isEmpty())
    }

    @Test fun mileageFollowsTheCarsOwnCounter() {
        var s = LiveMileage.step(null, 174611, "mi", null, 4741.0, null)
        assertNull("the first reading only pairs them", s.mileage)
        s = LiveMileage.step(s.anchor, 174611, "mi", null, 4742.0, null); assertNull("not a whole mile yet", s.mileage)
        s = LiveMileage.step(s.anchor, 174611, "mi", null, 4743.0, null); assertEquals(174612, s.mileage)
        // 100 km more, some of it driven without the app: counted from the pairing, so rounding never adds up
        s = LiveMileage.step(s.anchor, 174612, "mi", null, 4841.0, null); assertEquals(174611 + 62, s.mileage)
        assertEquals(s.anchor, MileageAnchor.parse(s.anchor.toString()))
        // the owner corrects it, or clears codes: pair again and leave the mileage alone
        val fixed = LiveMileage.step(s.anchor, 174000, "mi", null, 4900.0, null); assertNull(fixed.mileage); assertEquals(174000, fixed.anchor!!.miles)
        val cleared = LiveMileage.step(s.anchor, s.mileage, "mi", null, 3.0, null); assertNull(cleared.mileage); assertEquals(3.0, cleared.anchor!!.counterKm, 0.0)
        // another car's VIN never counts, and without a VIN neither does a huge jump
        assertNull(LiveMileage.step(s.anchor, s.mileage, "mi", 300000.0, 9000.0, false).mileage)
        assertNull(LiveMileage.step(s.anchor, s.mileage, "mi", null, 9000.0, null).mileage)
        assertTrue(LiveMileage.step(s.anchor, s.mileage, "mi", null, 9000.0, true).mileage!! > 177000)
        // a car that reports its odometer: used as it is, and never lowers the mileage
        assertEquals(100100, LiveMileage.step(null, 100000, "km", 100100.4, null, null).mileage)
        assertNull(LiveMileage.step(null, 100000, "km", 99000.0, null, true).mileage)
    }

    @Test fun mileageFollowsTheSpeedWhenTheCarsCountStandsStill() {
        val s = SpeedMiles(); var miles = 174611; var t = 0L
        fun drive(seconds: Int, kmh: Double) { repeat(seconds) { t += 1000; s.add(t, kmh); if (s.due) s.next(miles, "mi")?.let { miles = it } } }
        drive(120, 100.0); assertEquals("the car's own count goes first", 174611, miles)
        drive(1080, 100.0)   // 33.3 km = 20.7 miles in all
        assertEquals(174611 + 20, miles)
        // the part of a mile is kept for the next drive
        val next = SpeedMiles.parse(s.toString()); assertEquals(s.km, next.km, 1e-9); assertEquals(174631, next.seen)
        // a long gap isn't counted, and a mileage the owner changed starts it again
        val before = s.km; t += 60_000; s.add(t, 100.0); assertEquals(before, s.km, 1e-9)
        val fixed = SpeedMiles(6.0, 174631); assertNull(fixed.next(170000, "mi")); assertEquals(0.0, fixed.km, 0.0)
        assertEquals(100006, SpeedMiles(6.2, null).next(100000, "km"))
    }

    @Test fun warningsNeedALimitPassedForAWhile() {
        val w = LiveWatch(); val ok = mapOf("rpm" to 800.0, "coolant" to 95.0, "voltage" to 14.1, "stft1" to 3.0, "ltft1" to 5.0, "atf_pan" to 90.0)
        assertTrue(w.update(0, ok).isEmpty())
        val hot = ok + ("coolant" to 120.0)
        assertTrue("one odd value is not a warning", w.update(1_000, hot).isEmpty()); assertTrue(w.update(2_000, ok).isEmpty())
        assertTrue(w.update(3_000, hot).isEmpty())
        assertEquals(listOf("hot"), w.update(14_000, hot).map { it.key })
        assertTrue(w.update(15_000, ok).isEmpty())
        // low voltage only counts with the engine running
        val low = ok + ("voltage" to 11.8)
        w.update(20_000, low); assertEquals("lowv", w.update(81_000, low).single().key)
        assertTrue(w.update(82_000, low + ("rpm" to 0.0)).isEmpty())
        assertTrue(w.update(200_000, emptyMap()).isEmpty())
        for (a in w.update(300_000, hot)) assertTrue(a.reading in Pids.byKey)
    }

    @Test fun aSnapshotOfEveryReadingFitsWhatTheComputerAccepts() {
        val s = com.ratchetwrench.app.data.ObdSnapshot.of("v1", 1L, Pids.SHOWN.associate { it.key to 12345.678912 })
        assertTrue(s.readings.length in 900..1000)
        assertTrue(Regex("^([a-z0-9_]{1,16}=-?[0-9]+(\\.[0-9]+)?([eE]-?[0-9]+)?(;|$))*$").matches(s.readings))
        assertTrue(s.readings.startsWith("rpm=12345.679;coolant="))
    }

    @Test fun aCarWithHundredsOfReadingsIsSavedInPiecesAndOnlyWhatChanged() {
        val saver = com.ratchetwrench.app.data.SnapshotSaver("v1")
        val maker = (1..300).associate { "mkey%04d".format(it) to it * 1.234 }
        val first = saver.next(60_000L, mapOf("rpm" to 800.0), maker)
        assertTrue(first.size > 3); assertTrue(first.all { it.readings.length <= 1000 })
        assertEquals(maker.keys + "rpm", first.flatMap { it.values() }.map { it.key }.toSet())
        assertEquals(301, first.sumOf { it.values().size })
        assertEquals("the newest one has the main readings", "rpm=800.0", first.maxByOrNull { it.values().first().at }!!.readings)
        val second = saver.next(120_000L, mapOf("rpm" to 800.0), maker + ("mkey0007" to 99.0))
        assertEquals(listOf("mkey0007=99.0", "rpm=800.0"), second.map { it.readings })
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

    @Test fun frodoTiesReadingsAndCodesToThePartsAndSauronsGraphIsUntouched() {
        val g = KGraph(listOf(GNode("veh", "vehicle", "Car"), GNode("sys:Exhaust", "system", "Exhaust"), GNode("cmp:catalytic_converter", "component", "Catalytic converter", records = 1),
            GNode("cmp:air_filter", "component", "Engine air filter", records = 1), GNode("rec:1", "record", "Engine air filter", date = "2026-01-20")),
            listOf(com.ratchetwrench.app.domain.alpha.GEdge("cmp:air_filter", "rec:1", "record", "replaced", false)), GGuard(3000, 5, false))
        val day = { d: String -> java.time.Instant.parse(d + "T00:00:00Z").toEpochMilli() }
        val part = { k: String -> if (k == "battery") FrodoGraph.Part("Battery", "Electrical") else null }
        assertTrue(FrodoGraph.extend(g, emptyList(), emptyMap(), "mi", day, part) === g)
        fun many(from: String, v: Double) = (0 until 12).map { com.ratchetwrench.app.domain.obd.HealthPoint(day(from) + it * 60_000L, v) }
        val x = FrodoGraph.extend(g, listOf(code("P0420"), code("P0420", open = false), code("P0171", open = false)),
            mapOf("trim1" to many("2026-01-15", 12.0) + many("2026-02-01", 3.0), "rest" to many("2026-02-01", 11.9), "hot" to many("2026-02-01", 90.0)), "mi", day, part)
        fun node(id: String) = x.nodes.singleOrNull { it.id == id }
        fun edge(a: String, b: String) = x.edges.singleOrNull { it.from == a && it.to == b }
        assertEquals("Read by Pulse · open", node("ref:dtc:P0420")!!.source)
        assertEquals("Read by Pulse · cleared", node("ref:dtc:P0171")!!.source)
        assertTrue(node("ref:dtc:P0420")!!.title!!.contains("seen 2 times"))
        assertTrue("tied to the catalytic converter", edge("cmp:catalytic_converter", "ref:dtc:P0420")!!.dashed)
        assertEquals("Long fuel trim 3.0%", node("ref:sign:trim1")!!.label); assertEquals("sign", node("ref:sign:trim1")!!.refKind)
        assertTrue(edge("cmp:air_filter", "ref:sign:trim1")!!.dashed)
        assertEquals("12.0% before, 3.0% after", edge("rec:1", "ref:sign:trim1")!!.verb)
        assertEquals("watch", node("ref:sign:rest")!!.refKind)
        assertNotNull("a part without a record joins the graph when its sign is one to watch", edge("sys:Electrical", "cmp:battery"))
        assertNull("a healthy sign without its part stays out", node("ref:sign:hot"))
        assertEquals(5, g.nodes.size)   // the original graph object isn't changed
    }

    @Test fun theVehiclesMileageIsSavedFirstAndIsNotAReading() {
        val s = com.ratchetwrench.app.data.SnapshotSaver("v1").next(1000, mapOf("rpm" to 800.0), emptyMap(), 281000.0)
        assertEquals(listOf("veh_km=281000.0;rpm=800.0"), s.map { it.readings })
        assertEquals(listOf("rpm"), com.ratchetwrench.app.data.ReadingSummary.of(s).map { it.key })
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
        assertEquals(t["pids"]!!.jsonArray.map { r -> r.jsonArray.map { it.jsonPrimitive.content } },
            Pids.SHOWN.map { listOf(it.key, it.label, it.unit, it.decimals.toString(), it.measure, it.group) })
        for (c in t["readings"]!!.jsonArray.map { it.jsonObject }) {
            val p = Pids.byKey.getValue(c["key"]!!.jsonPrimitive.content)
            assertEquals(c.toString(), c["text"]!!.jsonPrimitive.content, Pids.text(p, c["metric"]!!.jsonPrimitive.double, c["unit"]!!.jsonPrimitive.content))
        }
        for (c in t["severity"]!!.jsonArray.map { it.jsonObject })
            assertEquals(c.toString(), c["level"]!!.jsonPrimitive.content, DtcText.severity(c["code"]!!.jsonPrimitive.content, c["status"]!!.jsonPrimitive.content))
    }
}
