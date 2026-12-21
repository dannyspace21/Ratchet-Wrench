// CrushTimeline.kt — where everything in the vehicle crusher is at each moment (Edit vehicle > Delete vehicle, D164).
//
// The order Daniel asked for: the side walls close in and squeeze the vehicle first; only then does the top platen drop
// between them and crush it down into a cube.  The platen is ONE fixed size: exactly the gap the walls close to (it
// never shrinks as it comes down).  Then the right wall lifts, the left wall shoves the cube off the side, and the
// screen goes back to the Garage.  Pure maths so it is unit tested (CrushTimelineTest); ui/screens/CrushScreen.kt draws it.
// The scene is 320 × 260 units with the floor at y = 220.  Times are in milliseconds at normal speed.
package com.ratchetwrench.app.domain

import kotlin.math.PI
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

object CrushTimeline {
    const val FLOOR = 220f
    const val WALLS_IN = 300f       // walls start closing in
    const val SQUEEZE = 700f        // walls touch and squeeze
    const val DROP = 1500f          // squeeze done: the top platen drops
    const val PRESS = 1700f         // platen touches and presses down
    const val CRUNCH = 2050f        // fully crushed: shake, sparks, strong buzz
    const val LIFT = 2400f          // right wall lifts, platen goes back up
    const val PUSH = 2800f          // left wall shoves the cube
    const val GONE = 3500f
    const val END = 4300f           // back to the Garage

    /** [w] × [h] is the vehicle, [cube] the side of the cube it becomes; [bulge] is how much taller it gets as the sides squeeze. */
    data class Size(val w: Float, val h: Float, val cube: Float, val bulge: Float)
    val CAR = Size(220f, 78f, 80f, 1.32f)
    val MOTORCYCLE = Size(200f, 112f, 66f, 1.12f)
    fun size(kind: String?) = if (kind == "motorcycle") MOTORCYCLE else CAR

    enum class Caption { NONE, SQUEEZE, CRUSH, CRUNCH, CUBED, OFF, GONE }

    /**
     * One moment.  [left]/[right] are the inner faces of the side walls; [right] wall is lifted by [gate] (negative = up).
     * [top] is the platen's lower face; the platen spans [platenLeft] to [platenLeft] + [platen].  [w] × [h] is the
     * vehicle's (or cube's) size now.  [crumple] goes 0 to 1.  [cubeX] is the cube's centre, [cubeTilt] in degrees.
     */
    data class Frame(val left: Float, val right: Float, val gate: Float, val top: Float, val platenLeft: Float, val platen: Float,
                     val w: Float, val h: Float, val vehicleAlpha: Float, val cubeAlpha: Float, val crumple: Float,
                     val cubeX: Float, val cubeTilt: Float, val shake: Float, val caption: Caption)

    private val SHAKE = floatArrayOf(-14f, 12f, -9f, 7f, -4f, 0f)   // the breaker bar's crack shake, 60 ms a step

    private fun clamp(x: Float) = x.coerceIn(0f, 1f)
    private fun seg(t: Float, a: Float, b: Float) = clamp((t - a) / (b - a))
    private fun lerp(a: Float, b: Float, p: Float) = a + (b - a) * p
    fun ease(p: Float) = if (p < .5f) 4 * p * p * p else 1 - (-2 * p + 2).pow(3) / 2
    private fun easeIn(p: Float) = p * p
    private fun easeOut(p: Float) = 1 - (1 - p) * (1 - p)
    /** A hydraulic press: steady, with small stalls where the metal resists. */
    private fun press(p: Float) = clamp(ease(p) - 0.025f * sin(p * PI * 7).toFloat() * (1 - p))

    fun at(t: Float, s: Size): Frame {
        val c = s.cube; val hb = s.h * s.bulge
        val platenLeft = 160 - c / 2
        var left = 8f; var right = 312f; var top = 30f; var gate = 0f
        var w = s.w; var h = s.h; var crumple = 0f; var va = 1f; var ca = 0f
        var cubeX = 160f; var tilt = 0f; var shake = 0f; var cap = Caption.NONE
        when {
            t < WALLS_IN -> Unit
            t < SQUEEZE -> { val p = ease(seg(t, WALLS_IN, SQUEEZE)); left = lerp(8f, 160 - s.w / 2, p); right = lerp(312f, 160 + s.w / 2, p) }
            t < DROP -> {
                val p = press(seg(t, SQUEEZE, DROP))
                w = lerp(s.w, c, p); h = lerp(s.h, hb, p); left = 160 - w / 2; right = 160 + w / 2; crumple = .56f * p; cap = Caption.SQUEEZE
            }
            t < CRUNCH -> {
                w = c; h = hb; left = 160 - c / 2; right = 160 + c / 2; crumple = .56f; cap = Caption.CRUSH
                if (t < PRESS) top = lerp(30f, FLOOR - hb, easeIn(seg(t, DROP, PRESS)))
                else {
                    val p = press(seg(t, PRESS, CRUNCH))
                    h = lerp(hb, c, p); top = FLOOR - h; crumple = .56f + .44f * p
                    val q = seg(t, 1850f, CRUNCH); va = 1 - q; ca = q
                }
            }
            else -> {
                w = c; h = c; va = 0f; ca = 1f; crumple = 1f; left = 160 - c / 2; right = 160 + c / 2; top = FLOOR - c
                if (t < LIFT) { shake = SHAKE.getOrElse(((t - CRUNCH) / 60).toInt()) { 0f } * .7f; cap = Caption.CRUNCH }
                else {
                    val p = ease(seg(t, LIFT, PUSH))
                    gate = -260 * p; top = lerp(FLOOR - c, 30f, p); left = lerp(160 - c / 2, 160 - c / 2 - 16, p)
                    if (p > .6f) right = 312f
                    cap = Caption.CUBED
                }
                if (t >= PUSH) {
                    left = lerp(160 - c / 2 - 16, 196f, easeIn(seg(t, PUSH, 3150f)))
                    var cubeLeft = max(160 - c / 2, left)
                    if (t >= 3150f) {
                        val sp = seg(t, 3150f, 3480f)
                        cubeLeft = 196 + 170 * (1 - (1 - sp).pow(1.6f)); left = 196 + 8 * easeOut(seg(t, 3150f, 3300f)); tilt = 9 * sp
                    }
                    if (t >= 3350f) left = lerp(204f, 8f, ease(seg(t, 3350f, 3950f)))
                    cubeX = cubeLeft + c / 2; cap = Caption.OFF
                    gate = if (t < 3700f) -260f else lerp(-260f, 0f, ease(seg(t, 3700f, 4100f)))
                }
                if (t >= GONE) cap = Caption.GONE
            }
        }
        return Frame(left, right, gate, top, platenLeft, c, w, h, va, ca, crumple, cubeX, tilt, shake, cap)
    }
}
