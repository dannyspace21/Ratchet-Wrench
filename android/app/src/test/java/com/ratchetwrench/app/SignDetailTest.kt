// SignDetailTest.kt — the history behind a health sign, and text that can be copied without closing the app (D202).
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.obd.HealthSigns
import com.ratchetwrench.app.domain.obd.SignDetail
import com.ratchetwrench.app.domain.obd.SwingRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SignDetailTest {
    private fun cruise(volts: Double, speed: Double = 100.0) = mapOf("rpm" to 1800.0, "coolant" to 90.0, "speed" to speed, "load" to 30.0, "o2b1s2_v" to volts)

    @Test fun aSwingShowsItsDriveItsHighestAndItsLowest() {
        val rule = HealthSigns.RULES.first { it.key == "rear1" }
        val day = 1_800_000_000_000L; val min = 60_000L
        val moments = (0..9).map { day + it * min to cruise(0.65) } + (0..9).map { day + 86_400_000L + it * min to cruise(if (it == 4) 0.10 else if (it == 7) 0.85 else 0.6) } +
            (day + 86_400_000L + 11 * min to cruise(0.0, speed = 0.0))   // stopping doesn't count
        val d = SignDetail.of(rule, moments)!!
        assertEquals(20, d.count); assertEquals(10, d.drive.size)
        assertEquals(0.85, d.high.value, 0.0); assertEquals(0.10, d.low.value, 0.0)
        assertEquals(day + 86_400_000L + 4 * min, d.low.at); assertEquals(100.0, d.low.around["speed"]!!, 0.0)
        assertEquals(null, SignDetail.of(rule, emptyList()))
    }

    @Test fun theWidestMinuteOfADriveIsKept() {
        val r = SwingRecorder(""); val key = setOf("o2b1s2_v"); var t = 1_800_000_000_000L
        repeat(20) { t += 2_000; r.add(t, cruise(0.6 + 0.01 * (it % 2)), key) }
        repeat(20) { t += 2_000; r.add(t, cruise(if (it % 4 < 2) 0.1 else 0.8), key) }
        val wide = SwingRecorder.parse(r.save()).single()
        assertEquals(0.7, wide.spread, 0.001); assertEquals(100.0, wide.speed, 0.0)
        assertTrue(wide.points.last().first - wide.points.first().first <= 60_000)
        repeat(40) { t += 2_000; assertFalse("a calmer minute doesn't replace it", r.add(t, cruise(0.6), key)) }
        assertFalse(r.add(t + 2_000, cruise(0.0, speed = 0.0), key))
        assertEquals(r.save(), SwingRecorder(r.save()).save())
        assertTrue(SwingRecorder.parse("nonsense\n;;;").isEmpty())
    }

    /** Frodo's page of one reading (D203). */
    @Test fun aReadingIsSplitInDrivesWithTheWholeCarAtEachMoment() {
        val t = 1_800_000_000_000L; val min = 60_000L
        val first = (0..4).map { t + it * min to mapOf("voltage" to 14.0 + it * 0.1, "speed" to it * 10.0) }
        val second = (0..2).map { t + 3_600_000 + it * min to mapOf("voltage" to 13.0, "speed" to 50.0) }
        val maker = listOf(t + 2 * min - 1 to mapOf("tx_atf" to 80.0))          // saved when it changes, just before the others
        val drives = com.ratchetwrench.app.domain.obd.ReadingHistory.of("voltage", second + maker + first)
        assertEquals(listOf(5, 3), drives.map { it.points.size })
        val d = drives[0]
        assertEquals(14.4, d.high.value, 1e-9); assertEquals(t + 4 * min, d.high.at); assertEquals(14.2, d.average, 1e-9)
        assertEquals(null, d.around(t + min)["tx_atf"]); assertEquals(80.0, d.around(t + 3 * min)["tx_atf"]!!, 0.0); assertEquals(30.0, d.around(t + 3 * min)["speed"]!!, 0.0)
        assertEquals(listOf("speed"), d.others("voltage")); assertEquals(5, d.other("speed").size)
        assertEquals(1, com.ratchetwrench.app.domain.obd.ReadingHistory.of("tx_atf", first + maker).single().points.size)
        assertTrue(com.ratchetwrench.app.domain.obd.ReadingHistory.of("rpm", first).isEmpty())
    }

    /** Drive summaries and a reading many miles ago (D205). */
    @Test fun aReadingNowNextToAThousandMilesAgo() {
        val day = 86_400_000L; val t = 1_800_000_000_000L; val mile = 1.609344
        fun drive(i: Int, coolant: Double, odometer: Double) = (0..9).map { m -> t + i * day + m * 60_000L to mapOf("veh_km" to odometer, "trip_km" to m * 5.0, "coolant" to coolant + m % 2) }
        // 60 days, 30 miles a day; the coolant slowly gets hotter
        val moments = (0..60).flatMap { drive(it, 85.0 + it * 0.1, (40_000 + it * 30) * mile) }
        val stats = com.ratchetwrench.app.domain.obd.ReadingHistory.split(moments).map { com.ratchetwrench.app.domain.obd.DriveStat.of(it) }
        assertEquals(61, stats.size)
        val back = stats.map { it.copy(readings = com.ratchetwrench.app.domain.obd.DriveStat.decode(it.encode())) }
        assertEquals(stats[3].readings.keys, back[3].readings.keys); assertEquals(stats[3].readings["coolant"]!!.average, back[3].readings["coolant"]!!.average, 0.001)
        val c = com.ratchetwrench.app.domain.obd.Compare.of("coolant", back, listOf(500 * mile, 1_000 * mile, 5_000 * mile))
        assertEquals(listOf(500.0, 1_000.0), c.map { Math.round(it.ago / mile).toDouble() })
        assertTrue(c[1].now.average - c[1].then.average in 2.5..4.0)
        // the old drives' snapshots are gone: their summaries stand in, each drive once
        val joined = com.ratchetwrench.app.domain.obd.DriveStat.join(back, stats.takeLast(20))
        assertEquals(61, joined.size)
        assertTrue(com.ratchetwrench.app.domain.obd.DriveStat.missing(back, stats, t + 90 * day).isEmpty())
        assertEquals("the drive under way waits", 60, com.ratchetwrench.app.domain.obd.DriveStat.missing(emptyList(), stats, stats.last().to + 60_000).size)
        // a corrected mileage isn't distance
        val jump = listOf(stats[0], stats[1].copy(vehicleKm = stats[0].vehicleKm!! + 9_000), stats[2].copy(vehicleKm = stats[0].vehicleKm!! + 9_040))
        assertEquals(45.0 + 40.0, com.ratchetwrench.app.domain.obd.Compare.reach(jump), 0.01)
    }

    @Test fun searchingReadingsTakesEveryWordInAnyOrder() {
        val all = com.ratchetwrench.app.domain.obd.Pids.SHOWN
        fun find(q: String) = com.ratchetwrench.app.ui.screens.alpha.searchReadings(all, q).map { it.key }
        assertTrue("o2b1s2_v" in find("sensor 2 O2")); assertTrue("coolant_s1" in find("temperatures coolant")); assertTrue(find("nothing like it").isEmpty())
        assertEquals(all.size, find("  ").size)
    }

    /** Selecting text across two windows closes the app, so every pop-up must come from CopyText.kt, which starts its own area. */
    @Test fun everyPopUpStartsItsOwnSelection() {
        val direct = Regex("androidx\\.compose\\.material3\\.(AlertDialog|BasicAlertDialog|ModalBottomSheet|DropdownMenu|ExposedDropdownMenu\\w*|DatePickerDialog|TooltipBox|\\*)(?!\\w)|androidx\\.compose\\.ui\\.window\\.(Popup|Dialog)(?!\\w)")
        val bad = File("src/main/java").walk().filter { it.extension == "kt" && it.name != "CopyText.kt" }.flatMap { f -> f.readLines().filter { direct.containsMatchIn(it) }.map { "${f.name}: ${it.trim()}" } }.toList()
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }
}
