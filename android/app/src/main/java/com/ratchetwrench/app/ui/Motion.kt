// Motion.kt — one movement for the whole app, so going forward and going back always feel the same:
// a new screen (or a page inside a screen, like Set Up Schedule) slides in from the right as the old one
// eases away to the left; going back slides it out to the right.  Used by the NavHost and by PageTransition.
package com.ratchetwrench.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable

object Motion {
    const val MS = 300

    /** The page coming in: from the right going forward, from the left going back. */
    fun enter(forward: Boolean): EnterTransition =
        slideInHorizontally(tween(MS, easing = FastOutSlowInEasing)) { w -> if (forward) w / 3 else -w / 4 } +
            fadeIn(tween(MS, easing = FastOutSlowInEasing))

    /** The page going away: a little to the left going forward, out to the right going back. */
    fun exit(forward: Boolean): ExitTransition =
        slideOutHorizontally(tween(MS, easing = FastOutSlowInEasing)) { w -> if (forward) -w / 4 else w / 3 } +
            fadeOut(tween(MS, easing = FastOutSlowInEasing))

    fun page(forward: Boolean): ContentTransform = enter(forward) togetherWith exit(forward)
}

/**
 * A page inside a screen (a picker, a set of questions) with the same motion as moving between screens.
 * [depth] says how deep a page is: opening a deeper one moves forward, closing it moves back.
 */
@Composable
fun <T> PageTransition(page: T, depth: (T) -> Int, content: @Composable (T) -> Unit) {
    AnimatedContent(page, transitionSpec = { Motion.page(depth(targetState) >= depth(initialState)) }, label = "page") { content(it) }
}
