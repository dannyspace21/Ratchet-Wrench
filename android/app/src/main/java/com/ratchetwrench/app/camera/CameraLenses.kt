// CameraLenses.kt — what the phone's cameras offer, as plain functions (tested in CameraLensesTest):
// the lenses it exposes (ultra-wide, main, telephoto, front) and the zoom stops (0.5x, 1x, 2x...).
// Many phones expose one "logical" back camera that switches between its physical lenses as it zooms,
// so the zoom stops are how those phones reach the ultra-wide and telephoto lenses, like the phone's own camera app.
package com.ratchetwrench.app.camera

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

object CameraLenses {
    /** "0.5x", "1x", "2.5x" — always with a point, whatever the phone's language. */
    fun ratioText(r: Float): String {
        val tenths = (r * 10).roundToInt()
        return if (tenths % 10 == 0) "${tenths / 10}x" else String.format(Locale.US, "%.1fx", tenths / 10.0)
    }

    /**
     * Names for the back lenses, given each one's zoom compared with the main lens (sorted widest first):
     * below 1 is the ultra-wide, above 1 a telephoto, and the one nearest 1 is the main lens.
     */
    fun backNames(ratios: List<Float>): List<String> {
        if (ratios.size <= 1) return ratios.map { "Back" }
        val main = ratios.indices.minBy { abs(ratios[it] - 1f) }
        val names = ratios.mapIndexed { i, r ->
            when {
                i == main -> "Main ${ratioText(1f)}"
                r < 1f -> "Ultra-wide ${ratioText(r)}"
                else -> "Telephoto ${ratioText(r)}"
            }
        }
        // Two lenses with the same name (same zoom) get a number.
        return names.mapIndexed { i, n -> if (names.count { it == n } > 1) "$n (${names.take(i + 1).count { it == n }})" else n }
    }

    /** Zoom stops within what the camera can do: its widest (when below 1x), 1x, 2x, 3x, 5x and 10x. */
    fun zoomStops(min: Float, max: Float): List<Float> {
        if (max <= min) return emptyList()
        val stops = mutableListOf<Float>()
        if (min < 0.95f) stops += (min * 10).roundToInt() / 10f
        for (s in listOf(1f, 2f, 3f, 5f, 10f)) if (s >= min - 0.01f && s <= max + 0.01f) stops += s
        return stops.distinct()
    }

    /** The flash setting after this one: Off -> Auto -> On -> Off. */
    fun nextFlash(mode: String): String = when (mode) { "off" -> "auto"; "auto" -> "on"; else -> "off" }
}
