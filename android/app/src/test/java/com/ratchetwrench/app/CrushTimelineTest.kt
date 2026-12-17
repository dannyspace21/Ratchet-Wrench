// CrushTimelineTest.kt — the vehicle crusher (D164): sides squeeze first, then a FIXED-size top platen drops between them.
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.CrushTimeline
import com.ratchetwrench.app.domain.CrushTimeline.Caption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrushTimelineTest {
    private val sizes = listOf(CrushTimeline.CAR, CrushTimeline.MOTORCYCLE)
    private fun times() = (0..CrushTimeline.END.toInt() step 5).map { it.toFloat() }

    @Test fun platenNeverChangesSize() {
        for (s in sizes) for (t in times()) {
            val f = CrushTimeline.at(t, s)
            assertEquals("platen width at $t", s.cube, f.platen, 0f)
            assertEquals("platen position at $t", 160 - s.cube / 2, f.platenLeft, 0f)
        }
    }

    @Test fun platenFitsExactlyBetweenTheWallsOnceTheyAreIn() {
        for (s in sizes) for (t in times().filter { it >= CrushTimeline.DROP && it < CrushTimeline.LIFT }) {
            val f = CrushTimeline.at(t, s)
            assertEquals(f.platenLeft, f.left, 0.01f)
            assertEquals(f.platenLeft + f.platen, f.right, 0.01f)
        }
    }

    @Test fun sidesFinishBeforeTheTopMoves() {
        for (s in sizes) {
            for (t in times().filter { it <= CrushTimeline.DROP }) assertEquals("top stays up at $t", 30f, CrushTimeline.at(t, s).top, 0f)
            val done = CrushTimeline.at(CrushTimeline.DROP, s)
            assertEquals(s.cube, done.right - done.left, 0.01f)
        }
    }

    @Test fun endsAsACubeOnTheFloor() {
        for (s in sizes) {
            val f = CrushTimeline.at(CrushTimeline.CRUNCH, s)
            assertEquals(s.cube, f.w, 0.01f); assertEquals(s.cube, f.h, 0.01f)
            assertEquals(CrushTimeline.FLOOR - s.cube, f.top, 0.01f)
            assertEquals(Caption.CRUNCH, f.caption)
        }
    }

    @Test fun nothingPassesThroughAWall() {
        for (s in sizes) for (t in times().filter { it < CrushTimeline.LIFT }) {
            val f = CrushTimeline.at(t, s)
            assertTrue("vehicle inside the walls at $t", f.w <= f.right - f.left + 0.01f)
            assertTrue("vehicle under the platen at $t", CrushTimeline.FLOOR - f.h >= f.top - 0.01f)
        }
    }

    @Test fun cubeIsShovedOutOfSight() {
        for (s in sizes) {
            val f = CrushTimeline.at(CrushTimeline.GONE, s)
            assertTrue(f.cubeX - s.cube / 2 > 320f)
            assertEquals(Caption.GONE, f.caption)
            val end = CrushTimeline.at(CrushTimeline.END, s)
            assertEquals(0f, end.gate, 0.01f)
        }
    }
}
