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

    /** Selecting text across two windows closes the app, so every pop-up must come from CopyText.kt, which starts its own area. */
    @Test fun everyPopUpStartsItsOwnSelection() {
        val direct = Regex("androidx\\.compose\\.material3\\.(AlertDialog|BasicAlertDialog|ModalBottomSheet|DropdownMenu|ExposedDropdownMenu\\w*|DatePickerDialog|TooltipBox|\\*)(?!\\w)|androidx\\.compose\\.ui\\.window\\.(Popup|Dialog)(?!\\w)")
        val bad = File("src/main/java").walk().filter { it.extension == "kt" && it.name != "CopyText.kt" }.flatMap { f -> f.readLines().filter { direct.containsMatchIn(it) }.map { "${f.name}: ${it.trim()}" } }.toList()
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }
}
