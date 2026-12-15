// CrashReporting.kt (direct build) — this build sends no crash reports; crashes are kept on the phone
// only (CrashLog in App.kt).  The Google Play build's copy uses Firebase Crashlytics (src/play, D156).
package com.ratchetwrench.app

object CrashReporting {
    const val AVAILABLE = false

    @Suppress("UNUSED_PARAMETER")
    fun setEnabled(enabled: Boolean) {}
}
