// WrenchLoader.kt — the "working" animation (issue #86): the app's wrench icon (icons/ui/wrench.svg)
// sits on a bolt, turns it, slides up off it and goes back to where it started; the bolt stays turned.
// 2.4 s per loop.  Same drawing and timing as brand/wrench-loader.svg and web/js/wrench-loader.js.
// Show it only while the work runs.  With animations turned off on the phone it stays still.
package com.ratchetwrench.app.ui

import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

object WrenchMotion {
    const val LOOP_MS = 2400
    const val WRENCH = "M20.5 7a5 5 0 0 1-6.6 4.7l-7.3 7.3a2.1 2.1 0 0 1-3-3l7.3-7.3A5 5 0 0 1 17 2.5l-3 3 .5 3.5 3.5.5z"
    val LIFT = listOf(0f to 0f, .40f to 0f, .55f to -32f, .80f to -32f, .95f to 0f, 1f to 0f)
    val TURN = listOf(0f to 0f, .40f to 60f, .55f to 60f, .80f to 0f, 1f to 0f)
    val BOLT = listOf(0f to 0f, .40f to 60f, 1f to 60f)

    /** CSS "ease-in-out" between each pair of key points, like the web and the SVG. */
    fun at(keys: List<Pair<Float, Float>>, t: Float): Float {
        val i = keys.indexOfLast { it.first <= t }.coerceIn(0, keys.size - 2)
        val (t0, v0) = keys[i]
        val (t1, v1) = keys[i + 1]
        val f = if (t1 > t0) ((t - t0) / (t1 - t0)).coerceIn(0f, 1f) else 1f
        return v0 + (v1 - v0) * easeInOut(f)
    }

    /** cubic-bezier(.42, 0, .58, 1), solved for x by bisection. */
    private fun easeInOut(x: Float): Float {
        var lo = 0f; var hi = 1f; var u = x
        repeat(20) {
            u = (lo + hi) / 2
            val bx = 3 * (1 - u) * (1 - u) * u * .42f + 3 * (1 - u) * u * u * .58f + u * u * u
            if (bx < x) lo = u else hi = u
        }
        return 3 * (1 - u) * u * u + u * u * u
    }
}

@Composable
fun WrenchLoader(modifier: Modifier = Modifier, size: Dp = 160.dp, contentDescription: String = "Working") {
    val ctx = LocalContext.current
    val still = remember { runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false) }
    val t by rememberInfiniteTransition(label = "wrench").animateFloat(0f, 1f,
        infiniteRepeatable(tween(WrenchMotion.LOOP_MS, easing = LinearEasing)), label = "loop")
    val wrench = remember { PathParser().parsePathString(WrenchMotion.WRENCH).toPath() }
    val washer = MaterialTheme.colorScheme.surfaceVariant
    val boltColor = MaterialTheme.colorScheme.onSurfaceVariant
    val brand = MaterialTheme.colorScheme.primary
    val face = MaterialTheme.colorScheme.surface
    Canvas(modifier.size(size).semantics { this.contentDescription = contentDescription }) {
        val p = if (still) 0f else t
        val pivot = Offset(130f, 90f)
        scale(this.size.minDimension / 200f, pivot = Offset.Zero) {
            drawCircle(washer, 27f, pivot)
            rotate(WrenchMotion.at(WrenchMotion.BOLT, p), pivot) {
                val hex = Path().apply {
                    for (k in 0 until 6) {
                        val a = Math.toRadians(15.0 + 60 * k)
                        val x = 130f + 15.5f * cos(a).toFloat(); val y = 90f + 15.5f * sin(a).toFloat()
                        if (k == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    close()
                }
                drawPath(hex, boltColor)
            }
            translate(0f, WrenchMotion.at(WrenchMotion.LIFT, p)) {
                rotate(WrenchMotion.at(WrenchMotion.TURN, p), pivot) {
                    translate(15.9f, 39.6f) {
                        scale(7f, pivot = Offset.Zero) {
                            drawPath(wrench, face)
                            drawPath(wrench, brand, style = Stroke(1.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                    }
                }
            }
        }
    }
}
