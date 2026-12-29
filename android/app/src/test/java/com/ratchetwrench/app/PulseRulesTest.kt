// PulseRulesTest.kt — the rules behind Pulse's engine map, tires, misfires, fuel split, normal ranges and leak test (D206).  Plain JVM.
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.obd.*
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneOffset

class PulseRulesTest {
    private fun shape(make: String, vararg specs: Pair<String, String>, chosen: String = "") = EngineShape.of(make, mapOf(*specs), chosen)

    @Test fun engineLayoutComesFromTheSpecs() {
        val lexus = shape("Lexus", "engine" to "3.5L V6 (2GR-FSE)", "cylinders" to "6")!!
        assertEquals("V6", lexus.name); assertEquals(listOf(listOf(1, 3, 5), listOf(2, 4, 6)), lexus.banks); assertTrue(lexus.oneRight && lexus.sure)
        val ford = shape("Ford", "engine" to "5.0L V8")!!
        assertEquals(listOf(listOf(1, 2, 3, 4), listOf(5, 6, 7, 8)), ford.banks); assertEquals(2, ford.bankOf(6)); assertEquals(7, ford.other(6)); assertEquals(3, ford.other(4))
        val gm = shape("Chevrolet", "engine" to "6.2L V8")!!
        assertEquals(listOf(1, 3, 5, 7), gm.banks[0]); assertFalse(gm.oneRight)
        val honda = shape("Honda", "engine" to "2.0L In4", "cylinders" to "4", "engine_details" to "In-Line 4")!!
        assertEquals("In-line 4", honda.name); assertEquals(listOf(listOf(1, 2, 3, 4)), honda.banks); assertEquals(1, honda.bankOf(3))
        assertEquals("Flat 4", shape("Subaru", "engine" to "2.5L 4-cyl")!!.name)
        assertEquals("In-line 6", shape("BMW", "cylinders" to "6")!!.name)
        assertEquals("V6", shape("Toyota", "cylinders" to "6")!!.name)
        assertEquals("In-line 4", shape("Mazda", "engine" to "2.5L 4-cyl")!!.name)
        val volvo = shape("Volvo", "engine" to "4.4L V8")!!
        assertFalse("numbers of an unlisted make aren't certain", volvo.sure)
    }

    @Test fun engineLayoutIsAskedWhenTheSpecsDontSay() {
        assertNull(shape("Lexus")); assertNull("could be in line or a V", shape("Volvo", "cylinders" to "6")); assertNull(shape("Ford", "engine" to "Electric"))
        for (c in EngineShape.CHOICES) assertEquals(c, shape("Ford", chosen = c)!!.code)
        assertEquals("the owner's pick goes first", "V8", shape("Ford", "engine" to "3.5L V6", chosen = "V8")!!.name)
    }

    private val warm = mapOf("rpm" to 750.0, "speed" to 0.0, "coolant" to 90.0, "throttle" to 14.0, "ltft1" to 13.0, "stft1" to 6.0, "ltft2" to 1.0, "stft2" to 0.5, "voltage" to 14.1)

    @Test fun normalDependsOnWhatTheEngineIsDoing() {
        assertTrue(LiveRange.outside("ltft1", warm)); assertFalse(LiveRange.outside("ltft2", warm))
        assertFalse("a cold engine isn't judged", LiveRange.outside("ltft1", warm + ("coolant" to 40.0)))
        assertTrue(LiveRange.outside("voltage", warm + ("voltage" to 12.3))); assertFalse("engine off", LiveRange.outside("voltage", warm + mapOf("voltage" to 12.3, "rpm" to 0.0)))
        assertTrue(LiveRange.outside("rpm", warm + ("rpm" to 1_300.0))); assertFalse(LiveRange.outside("rpm", warm + mapOf("rpm" to 2_500.0, "speed" to 90.0)))
        assertEquals("Idling", LiveRange.state(warm)); assertEquals("Driving", LiveRange.state(warm + ("speed" to 30.0))); assertEquals("Engine off", LiveRange.state(mapOf("rpm" to 0.0)))
        assertEquals(19.0, LiveRange.trim(warm, 1)!!, 0.001); assertNull(LiveRange.trim(mapOf("ltft1" to 1.0), 1))
    }

    @Test fun oneOddValueDoesNotMarkAReading() {
        val o = OutsideNow(); val good = warm + ("ltft1" to 2.0)
        assertTrue(o.update(0, warm).isEmpty()); assertTrue(o.update(1_000, good).isEmpty()); assertTrue(o.update(2_000, warm).isEmpty())
        assertEquals(setOf("ltft1"), o.update(5_000, warm))
        assertEquals("stays a while, so the list doesn't jump", setOf("ltft1"), o.update(15_000, good)); assertTrue(o.update(26_000, good).isEmpty())
    }

    private fun tire(label: String, key: String = label.lowercase().filter { it.isLetterOrDigit() }) = Pid(Pids.MAKER, key, label, "kPa", 0, 0, "press", "tires") { null }

    @Test fun tireSensorNames() {
        for ((l, w) in listOf("Front left tire pressure" to 0, "Right front tire pressure" to 1, "Pressure rear left" to 2, "Tire pressure, rear right" to 3)) assertEquals(l, w to true, Tires.wheel(tire(l)))
        for (l in listOf("Tire 3 current pressure", "Tire #3 pressure", "Tire sensor 3 pressure", "Wheel 3 pressure", "Tire pressure, wheel 3")) assertEquals(l, 2 to false, Tires.wheel(tire(l)))
        for (l in listOf("Spare tire pressure", "Front tire pressure set point", "Front left tire pressure, specified", "Rear left inner tire pressure", "Tire 5 pressure", "Front left tire temperature")) assertNull(l, Tires.wheel(tire(l)))
        val four = (1..4).map { tire("Tire $it current pressure") }
        val placed = listOf("Front left", "Front right", "Rear left", "Rear right").map { tire("$it tire pressure") }
        assertEquals(TireSource(four.map { it.key }, false, false), Tires.source(four, emptySet()))
        assertNull("three aren't enough", Tires.source(four.take(3), emptySet()))
        val best = Tires.source(four + placed.shuffled(), emptySet())!!
        assertTrue(best.placed); assertEquals(placed.map { it.key }, best.keys)
        val ford = MakerBook.asks("Ford", "F-150", 2018).flatMap { it.sensors }.map { it.pid }
        assertEquals("a truck's rear wheels are the outer ones", listOf("front left", "front right", "rear left outer", "rear right outer"), Tires.source(ford, emptySet())!!.keys.map { k -> ford.first { it.key == k }.label.substringAfter(", ") })
        assertTrue(Tires.source(four + placed, four.map { it.key }.toSet())!!.sure)
    }

    /** Every pressure sensor in the shipped list that names a wheel is either understood or left out on purpose. */
    @Test fun theShippedListHasUsableSets() {
        val names = PulseRulesTest::class.java.getResourceAsStream("/obd/names.tsv")!!.bufferedReader().readLines().filter { !it.startsWith("#") }.map { it.split('\t') }.filter { it.size == 7 }
        val tires = names.filter { it[5] == "tires" && it[4] == "press" }.map { Pid(Pids.MAKER, it[0], it[1], it[2], 0, 0, it[4], it[5]) { null } }
        val wheels = tires.mapNotNull { p -> Tires.wheel(p)?.first }
        for (w in 0..3) assertTrue("wheel $w", wheels.count { it == w } >= 3)
        assertNotNull(Tires.source(tires, emptySet()))
    }

    private val src = TireSource(listOf("a", "b", "c", "d"), true, true)
    private fun kpa(vararg psi: Double) = listOf("a", "b", "c", "d").zip(psi.map { it / Tires.PSI_PER_KPA }).toMap()

    @Test fun lowTire() {
        assertEquals(35.0, Tires.sticker("35 psi")!!, 0.01); assertEquals(35.0, Tires.sticker("240 kPa (35 psi)")!!, 0.01); assertEquals(34.8, Tires.sticker("240 kPa")!!, 0.1); assertEquals(34.8, Tires.sticker("2.4 bar")!!, 0.1); assertEquals(33.0, Tires.sticker("33")!!, 0.01); assertNull(Tires.sticker("235/40R19"))
        assertEquals(listOf(35.0, 35.0, 38.0, 38.0), Tires.want("35 psi", "38 psi")); assertNull(Tires.want(null, null))
        val want = Tires.want("35 psi", "35 psi")
        assertEquals(1, Tires.low(listOf(35.0, 26.0, 36.0, 35.0), want)); assertNull(Tires.low(listOf(35.0, 29.0, 36.0, 35.0), want))
        assertEquals("without a sticker, against the others", 2, Tires.low(listOf(35.0, 34.0, 26.0, 35.0), null)); assertNull(Tires.low(listOf(26.0, 26.0, 26.0, null), null))
        val v = kpa(35.0, 26.0, 36.0, 0.0); val now = Tires.read(src, TireSetup(), v)
        assertEquals(26.0, now[1]!!, 0.01); assertNull("a sensor that sleeps isn't a flat", now[3])
        assertEquals("sensor b sits at the rear left", 26.0, Tires.read(src, TireSetup(order = listOf(0, 2, 1, 3)), v)[2]!!, 0.01)
        assertTrue(Tires.trusted(src, TireSetup())); assertFalse(Tires.trusted(src.copy(sure = false), TireSetup())); assertFalse(Tires.trusted(src.copy(placed = false), TireSetup())); assertTrue(Tires.trusted(src.copy(sure = false), TireSetup(trusted = true)))
    }

    @Test fun tireSetupIsKept() {
        val s = TireSetup(listOf(0, 2, 1, 3), true, 123, listOf(TireDay(5, listOf(35.0, null, 34.5, 36.0))), src)
        assertEquals(s, TireSetup.parse(s.save())); assertEquals(TireSetup(), TireSetup.parse("")); assertEquals(TireSetup(), TireSetup.parse("0012;y;0;;"))
        assertEquals(TireSetup(), TireSetup.parse(TireSetup().save()))
    }

    @Test fun aSlowLeakIsToldFromColdWeather() {
        val day = 86_400_000L
        fun run(psi: (Int) -> List<Double>) = Tires.days((0..28 step 2).flatMap { d -> val v = kpa(*psi(d).toDoubleArray())
            // the first saved moment of a day has two of them, the next the rest, and later ones are warm
            listOf(d * day + 1 to v.filterKeys { it < "c" }, d * day + 60_000 to v.filterKeys { it >= "c" }, d * day + 3_600_000 to v.mapValues { it.value + 25 }) }, src, TireSetup(), ZoneOffset.UTC)
        val nail = run { d -> val cold = if (d > 14) 2.0 else 0.0; listOf(35.0 - cold, 35.0 - cold - d * 0.3, 36.0 - cold, 35.0 - cold) }
        assertEquals(15, nail.size); assertEquals("cold, not after the drive", 35.0, nail[0].psi[2]!! - 1, 0.01)
        val leak = Tires.leak(nail)!!
        assertEquals(1, leak.wheel); assertEquals(2.1, leak.perWeek, 0.2)
        assertNull("all four fell with the weather", Tires.leak(run { d -> List(4) { 35.0 - d * 0.2 } })); assertNull(Tires.leak(nail.take(3)))
        assertEquals("rotating starts it again", 5, Tires.days((0..9).map { it * day + 1 to kpa(35.0, 35.0, 35.0, 35.0) }, src, TireSetup(since = 5 * day), ZoneOffset.UTC).size)
    }

    @Test fun misfireCountsFromTheCarsOwnTests() {
        assertEquals("06A2", Misfires.request(1)); assertEquals("06A9", Misfires.request(8)); assertEquals("06AD", Misfires.request(12))
        assertEquals(listOf(1, 2, 3, 4, 5, 6), Misfires.listed("46 A0 FE 00 00 01\r\r>")); assertEquals(listOf(1, 2, 3, 4), Misfires.listed("46A0F8000000")); assertTrue(Misfires.listed("NO DATA").isEmpty())
        val reply = "013\r0: 46 A4 0B 24 00 05\r1: 00 00 FF FF A4 0C 24\r2: 00 2E 00 00 FF FF\r\r>"
        assertEquals(46, Misfires.count(3, reply)); assertNull(Misfires.count(2, reply)); assertNull(Misfires.count(3, "7F 06 12"))
        assertEquals(setOf(3), Misfires.bad(mapOf(1 to 0, 2 to 1, 3 to 46, 4 to 0))); assertTrue("a few stray ones", Misfires.bad(mapOf(1 to 0, 2 to 5)).isEmpty())
        assertTrue("all alike is a rough road, not a cylinder", Misfires.bad(mapOf(1 to 20, 2 to 22, 3 to 21, 4 to 19)).isEmpty())
        assertEquals(setOf(3, 12), Misfires.named(listOf("P0303", "P0312", "P0300", "P0420", "P0313")))
        val trips = (0..9).map { i -> DriveTrip(i * 1L, 1, 1, 1.0, null, null, null, null, null, null, listOf(0L to mapOf("rpm" to 900.0), 1L to mapOf(Misfires.key(3) to i * 2.0))) }.reversed()
        assertEquals((2..9).map { it.toLong() to it * 2 }, Misfires.history(trips, 3)); assertTrue(Misfires.history(trips, 1).isEmpty())
        assertTrue("kept apart from the car's readings", Trips.isOwn(Misfires.key(3)))
    }

    private class Car(var c: Double = 90.0) { val rows = ArrayList<Pair<Long, Map<String, Double>>>(); var l = 0.0; var idle = 0.0; var km = 0.0
        fun go(min: Int, kmh: Double, lh: Double, cool: Double = c) { repeat(min) { rows += rows.size * 60_000L to mapOf("rpm" to if (kmh > 0) 1_800.0 else 750.0, "speed" to kmh, "coolant" to cool, "fuel_rate" to lh, "trip_km" to km, "trip_l" to l, "trip_idle" to idle, "trip_top" to kmh); l += lh / 60; km += kmh / 60; if (kmh < 1) idle += 60 } }
    }

    @Test fun whereTheFuelWent() {
        val car = Car().apply { go(6, 30.0, 6.0, 40.0); go(10, 45.0, 6.0); go(10, 0.0, 0.9); go(20, 110.0, 8.0) }
        val t = Trips.of(car.rows).single(); val f = FuelSplit.of(t)!!
        assertEquals("nothing is lost", t.litres!!, f.total, 0.001); assertEquals(100, f.percents.values.sum())
        assertEquals(FuelSplit.Kind.ROAD, f.most)
        assertEquals(0.6, f.litres.getValue(FuelSplit.Kind.WARM), 0.1); assertEquals(1.0, f.litres.getValue(FuelSplit.Kind.TOWN), 0.12); assertEquals(0.15, f.litres.getValue(FuelSplit.Kind.IDLE), 0.03); assertEquals(19 * 8.0 / 60, f.litres.getValue(FuelSplit.Kind.ROAD), 0.15)
        assertEquals(10.0, f.minutes.getValue(FuelSplit.Kind.IDLE), 0.1)
        assertNull("no fuel figure", FuelSplit.of(t.copy(litres = null)))
        val cold = Trips.of(Car().apply { go(5, 0.0, 1.2, 30.0); go(5, 40.0, 6.0) }.rows).single()
        assertEquals("standing still while cold is warming up", 0.0, FuelSplit.of(cold)!!.litres.getValue(FuelSplit.Kind.IDLE), 0.001)
    }

    /** Runs the whole test: [idle] and [fast] are the total trim of each bank (null = a car with one bank). */
    private fun leak(idle: Pair<Double, Double?>, fast: Pair<Double, Double?>): LeakResult {
        val t = LeakTest(); var at = 1_000L; t.start()
        fun v(rpm: Double, x: Pair<Double, Double?>) = mapOf("rpm" to rpm, "speed" to 0.0, "coolant" to 90.0, "ltft1" to x.first - 1, "stft1" to 1.0) + (x.second?.let { mapOf("ltft2" to it, "stft2" to 0.0) } ?: emptyMap())
        while (t.now.step == LeakTest.Step.IDLE) { t.update(at, v(750.0, idle)); at += 500 }
        assertEquals("Press the pedal gently, up to 2,500 rpm.", t.update(at, v(750.0, idle)).wait)
        while (t.now.step == LeakTest.Step.FAST) { t.update(at, v(2_500.0, fast)); at += 500 }
        assertTrue("about a minute, took ${at / 1000} s", at in 40_000..60_000)
        return t.now.result!!
    }

    @Test fun leakTestTellsALeakFromAFuelProblem() {
        val one = leak(19.0 to 1.0, 4.0 to 1.0); assertEquals(listOf(1), one.banks); assertEquals("Most likely an air leak on bank 1", one.title); assertTrue("on that side" in one.text)
        assertEquals(19.0, one.idle[0]!!, 0.01); assertEquals(4.0, one.fast[0]!!, 0.01)
        assertEquals("Most likely an air leak", leak(19.0 to null, 4.0 to null).title); assertEquals(listOf(1, 2), leak(16.0 to 15.0, 3.0 to 4.0).banks)
        assertEquals(LeakResult.Verdict.FUEL, leak(12.0 to 11.0, 18.0 to 17.0).verdict); assertEquals(LeakResult.Verdict.RICH, leak(-14.0 to null, -12.0 to null).verdict); assertEquals(LeakResult.Verdict.FINE, leak(3.0 to 2.0, 1.0 to 1.0).verdict)
        assertEquals(one, LeakResult.parse(one.save())); assertEquals(2, LeakResult.list(one.save() + "|" + leak(3.0 to null, 1.0 to null).save()).size); assertTrue(LeakResult.list("").isEmpty())
    }

    @Test fun leakTestWaitsForTheRightConditions() {
        val t = LeakTest()
        assertNull(t.blocked(warm)); assertEquals("Stop the car and put it in Park.", t.blocked(warm + ("speed" to 20.0))); assertEquals("Let the engine warm up first.", t.blocked(warm + ("coolant" to 50.0)))
        assertEquals("Start the engine first.", t.blocked(warm + ("rpm" to 0.0))); assertTrue("can't run" in t.blocked(mapOf("rpm" to 700.0))!!)
        t.start(); t.update(1_000, warm); t.update(3_000, warm); val part = t.now.part
        assertEquals("moving pauses it", part, t.update(9_000, warm + ("speed" to 20.0)).part, 0f); assertNotNull(t.now.wait)
        t.cancel(); assertEquals(LeakTest.Step.READY, t.now.step); assertTrue(t.now.points.isEmpty())
    }
}
