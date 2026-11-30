package com.ratchetwrench.app

import com.ratchetwrench.app.ui.screens.alpha.AlphaCurves
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class AlphaCurvesTest {
    /** The curve between two points must stay between their heights: no invented peak or dip. */
    @Test fun theCurveNeverOvershootsTheData() {
        val rnd = java.util.Random(7)
        repeat(200) {
            val n = 2 + rnd.nextInt(12)
            val xs = FloatArray(n) { it * 10f }
            val ys = FloatArray(n) { if (rnd.nextInt(4) == 0) 0f else rnd.nextFloat() * 100f }
            val segs = AlphaCurves.monotone(xs, ys)
            assertEquals(n - 1, segs.size)
            var px = xs[0]; var py = ys[0]
            for ((i, s) in segs.withIndex()) {
                val lo = min(ys[i], ys[i + 1]) - 1e-3f; val hi = max(ys[i], ys[i + 1]) + 1e-3f
                for (k in 0..20) {
                    val u = k / 20f; val v = 1 - u
                    val y = v * v * v * py + 3 * v * v * u * s.c1y + 3 * v * u * u * s.c2y + u * u * u * s.y
                    assertTrue("overshoot between points $i and ${i + 1}: $y not in [$lo, $hi]", y in lo..hi)
                }
                px = s.x; py = s.y
            }
            assertEquals(xs.last(), px, 1e-3f)
        }
    }

    @Test fun aFlatStretchStaysFlat() {
        val segs = AlphaCurves.monotone(floatArrayOf(0f, 10f, 20f), floatArrayOf(5f, 5f, 5f))
        for (s in segs) { assertEquals(5f, s.c1y, 1e-6f); assertEquals(5f, s.c2y, 1e-6f) }
    }

    @Test fun fewerThanTwoPointsDrawNothing() { assertTrue(AlphaCurves.monotone(floatArrayOf(1f), floatArrayOf(2f)).isEmpty()) }
}
