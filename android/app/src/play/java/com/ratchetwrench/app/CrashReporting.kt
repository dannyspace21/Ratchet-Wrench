// CrashReporting.kt (Google Play build) — Firebase Crashlytics, off until the user agrees (D156).
// The direct build has its own copy of this object that does nothing (src/direct).
package com.ratchetwrench.app

import com.google.firebase.crashlytics.FirebaseCrashlytics

object CrashReporting {
    /** This build can send crash reports, so Settings and the first-launch question show the choice. */
    const val AVAILABLE = true

    /**
     * Turns sending on or off.  Crashlytics remembers the choice itself; until it is first turned on,
     * the manifest keeps collection off (firebase_crashlytics_collection_enabled = false), so nothing
     * is sent before the user agrees.  Turning it off also drops any report not yet sent.
     */
    fun setEnabled(enabled: Boolean) {
        runCatching {
            val c = FirebaseCrashlytics.getInstance()
            c.isCrashlyticsCollectionEnabled = enabled
            if (!enabled) c.deleteUnsentReports()
        }
    }
}
