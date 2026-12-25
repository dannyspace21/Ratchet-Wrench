// TripsTest.kt — trips out of Pulse's saved snapshots (the same cases as the web, catalog/trip_tests.json), the live trip counter, when
// codes may be cleared, and the help shown with a code (D191).
package com.ratchetwrench.app

import com.ratchetwrench.app.data.DiagCode
import com.ratchetwrench.app.data.Pulse
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.data.WidgetFace
import com.ratchetwrench.app.domain.obd.ClearCheck
import com.ratchetwrench.app.domain.obd.CodeHelp
import com.ratchetwrench.app.domain.obd.HealthSigns
import com.ratchetwrench.app.domain.obd.HealthWords
import com.ratchetwrench.app.domain.obd.TripMeter
import com.ratchetwrench.app.domain.obd.Trips
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId

class TripsTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/trip_tests.json").isFile }
    private val t = Json.parseToJsonElement(File(root, "catalog/trip_tests.json").readText()).jsonObject
    private val trips = Trips.of(t["snapshots"]!!.jsonArray.map { it.jsonArray }.map { (at, r) ->
        Instant.parse(at.jsonPrimitive.content).toEpochMilli() to r.jsonPrimitive.content.split(';').associate { it.substringBefore('=') to it.substringAfter('=').toDouble() } })
    private fun near(what: String, want: Double?, got: Double?) = if (want == null) assertNull(what, got) else assertEquals(what, want, got!!, 0.001)

    @Test fun snapshotsBecomeTripsNewestFirst() {
        val want = t["trips"]!!.jsonArray.map { it.jsonArray }
        assertEquals(want.map { Instant.parse(it[0].jsonPrimitive.content).toEpochMilli() }, trips.map { it.start })
        want.zip(trips).forEach { (w, g) -> listOf(g.minutes.toDouble(), g.km, g.litres, g.idle?.toDouble(), g.top, g.hot, g.atf, g.charge).forEachIndexed { i, x -> near("${w[0]} #$i", w[i + 1].jsonPrimitive.doubleOrNull, x) } }
    }

    @Test fun economyAndWeeks() {
        for (c in t["economy"]!!.jsonArray.map { it.jsonArray.map { x -> x.jsonPrimitive } }) near(c.toString(), c[3].doubleOrNull, Trips.economy(c[0].doubleOrNull!!, c[1].doubleOrNull, c[2].content))
        val want = t["weeks"]!!.jsonArray.map { it.jsonArray }; val got = Trips.weeks(trips, ZoneId.of(t["zone"]!!.jsonPrimitive.content))
        assertEquals(want.map { Instant.parse(it[0].jsonPrimitive.content).toEpochMilli() to it[4].jsonPrimitive.int }, got.map { it.week to it.trips })
        want.zip(got).forEach { (w, g) -> listOf(g.km, g.litres, g.fuelKm).forEachIndexed { i, x -> near("week $i", w[i + 1].jsonPrimitive.doubleOrNull, x) } }
    }

    @Test fun theLiveCounter() {
        val m = TripMeter(); var now = 0L; var trip = emptyMap<String, Double>()
        fun drive(seconds: Int, vararg v: Pair<String, Double>) = repeat(seconds) { now += 1000; trip = m.update(now, mapOf(*v)) }
        assertTrue(m.update(0, mapOf("speed" to 0.0)).isEmpty())            // the engine hasn't run yet
        drive(60, "rpm" to 800.0, "speed" to 0.0, "fuel_rate" to 1.0)
        assertEquals(59.0, trip.getValue(Trips.IDLE), 1.01); assertEquals(0.0, trip.getValue(Trips.KM), 0.0)
        drive(3600, "rpm" to 2000.0, "speed" to 60.0, "fuel_rate" to 6.0)
        assertEquals(60.0, trip.getValue(Trips.KM), 0.1); assertEquals(6.0, trip.getValue(Trips.LITRES), 0.05); assertEquals(60.0, trip.getValue(Trips.TOP), 0.0)
        // a gap in the connection isn't driven distance, and ten minutes with the engine off ends the trip
        now += 5 * 60_000; drive(1, "rpm" to 2000.0, "speed" to 60.0, "fuel_rate" to 6.0)
        assertEquals(60.0, trip.getValue(Trips.KM), 0.1)
        now += 11 * 60_000; drive(1, "rpm" to 2000.0, "speed" to 60.0)
        assertEquals(0.0, trip.getValue(Trips.KM), 0.001)
        // air flow stands in for the fuel rate, but not in a diesel
        assertTrue(Trips.LITRES in TripMeter().update(0, mapOf("rpm" to 900.0, "maf" to 4.0)))
        assertFalse(Trips.LITRES in TripMeter(gasoline = false).update(0, mapOf("rpm" to 900.0, "maf" to 4.0)))
        val live = Trips.live(mapOf(Trips.KM to 20.0, Trips.LITRES to 1.6), mapOf("speed" to 100.0, "fuel_rate" to 7.0), true)
        assertEquals(7.0, live.getValue("now_econ"), 0.001); assertEquals(8.0, live.getValue("trip_econ"), 0.001)
    }

    @Test fun codesAreOnlyClearedWithTheEngineOffAndTheIgnitionOn() {
        assertTrue(ClearCheck.of(true, mapOf("rpm" to 0.0, "speed" to 0.0)).ready)
        assertFalse(ClearCheck.of(true, mapOf("rpm" to 750.0)).ready)
        assertFalse(ClearCheck.of(true, mapOf("rpm" to 0.0, "speed" to 20.0)).ready)      // rolling
        assertFalse(ClearCheck.of(true, emptyMap()).ready)                                // the car doesn't say
        assertFalse(ClearCheck.of(false, mapOf("rpm" to 0.0)).ready)                      // not connected
    }

    @Test fun everyCodeAndSignHasPlainWords() {
        val codes = Json.parseToJsonElement(File(root, "android/app/src/main/assets/dtc_codes.json").readText()).jsonObject.keys
        for (c in codes + listOf("P1234", "C0035", "B1000", "U0100")) CodeHelp.of(c).let { h -> assertTrue(c, h.meaning.isNotBlank() && h.driving.isNotBlank()) }
        assertTrue(CodeHelp.of("P0301").urgent)
        assertEquals("2015 Lexus RC 350 P0301 cylinder 1 misfire detected how to fix", CodeHelp.query(2015, "Lexus", "RC 350", "P0301", "Cylinder 1 misfire detected"))
        for (r in HealthSigns.RULES) HealthWords.of(r.key).let { assertTrue(r.key, it.text.isNotBlank() && it.check.isNotBlank()) }
    }

    @Test fun theWidgetsShowOneThingAtATime() {
        val v = Vehicle(id = "v", make = "Lexus", model = "RC 350", mileage_unit = "mi"); val on = Pulse.State("on", "v")
        val live = mapOf(Trips.KM to 20.0, "trip_econ" to 8.0, "coolant" to 90.0)
        fun face(s: Pulse.State, hot: Boolean = false, light: Boolean = false, ready: Boolean = true) = WidgetFace.of(s, live, hot, light, DiagCode(vehicle_id = "v", code = "P0301", status = "stored", first_seen = "2026-12-01T10:00:00Z", last_seen = "2026-12-01T10:00:00Z", description = "Cylinder 1 misfire"), v, ready)
        assertEquals("setup", face(on, ready = false).mode)
        assertEquals("off", face(Pulse.State()).mode)
        assertEquals("off", face(Pulse.State("on", "another car")).mode)
        assertEquals("connecting", face(Pulse.State("connecting", "v")).mode)
        assertEquals("The car is off", face(Pulse.State("error", "v", carOff = true)).sub)
        face(on, hot = true).let { assertEquals(listOf("on", "12.4 mi", "29.4 mpg", "194°F"), listOf(it.mode, it.trip, it.average, it.coolant)); assertTrue(it.hot) }
        face(on, light = true).let { assertEquals("code", it.mode); assertEquals("P0301 · Cylinder 1 misfire", it.sub) }
    }
}
