// AlphaCurves.kt — a smooth curve through chart points that never overshoots them (monotone cubic, Fritsch–Carlson).
// Between two data points the line never rises above the higher or dips below the lower one, so a chart can't show a peak or dip that
// isn't in the data.  Pure maths (no drawing), tested in AlphaCurvesTest; the web app has the same algorithm in alpha/charts.js.
package com.ratchetwrench.app.ui.screens.alpha

import kotlin.math.sqrt

/** One cubic Bézier piece: two control points and the end point (the start is the previous piece's end). */
data class CurveSeg(val c1x: Float, val c1y: Float, val c2x: Float, val c2y: Float, val x: Float, val y: Float)

object AlphaCurves {
    fun monotone(xs: FloatArray, ys: FloatArray): List<CurveSeg> {
        val n = xs.size
        if (n < 2) return emptyList()
        val dx = FloatArray(n - 1) { xs[it + 1] - xs[it] }
        val m = FloatArray(n - 1) { if (dx[it] == 0f) 0f else (ys[it + 1] - ys[it]) / dx[it] }
        val t = FloatArray(n)
        t[0] = m[0]; t[n - 1] = m[n - 2]
        for (i in 1 until n - 1) t[i] = if (m[i - 1] * m[i] <= 0f) 0f else (m[i - 1] + m[i]) / 2f
        for (i in 0 until n - 1) {
            if (m[i] == 0f) { t[i] = 0f; t[i + 1] = 0f; continue }
            val a = t[i] / m[i]; val b = t[i + 1] / m[i]; val q = a * a + b * b
            if (q > 9f) { val k = 3f / sqrt(q); t[i] = k * a * m[i]; t[i + 1] = k * b * m[i] }
        }
        return (0 until n - 1).map { i ->
            val h = dx[i] / 3f
            CurveSeg(xs[i] + h, ys[i] + t[i] * h, xs[i + 1] - h, ys[i + 1] - t[i + 1] * h, xs[i + 1], ys[i + 1])
        }
    }
}
