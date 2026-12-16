// ProBilling.kt (direct build) — this build always has Pro, so there is nothing to buy and no billing code.
// The Google Play build's copy buys and restores Pro through Google Play (src/play, D164).
package com.ratchetwrench.app

import android.app.Activity
import android.content.Context

object ProBilling {
    const val AVAILABLE = false

    @Suppress("UNUSED_PARAMETER")
    fun refresh(context: Context, tell: Boolean = false) {}

    @Suppress("UNUSED_PARAMETER")
    fun buy(activity: Activity) {}
}
