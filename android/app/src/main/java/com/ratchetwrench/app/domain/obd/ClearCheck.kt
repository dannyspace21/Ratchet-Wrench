// ClearCheck.kt — when it is safe to clear trouble codes (D191): the engine off and the ignition on, going by the car itself and not by a
// question.  A car refuses, or loses what it has learned, when codes are cleared with the engine running.
package com.ratchetwrench.app.domain.obd

/** What the Clear Codes steps show.  [ready] = the car says the engine is off and answers, so the ignition is on. */
data class ClearCheck(val engineOff: Boolean, val ignitionOn: Boolean, val moving: Boolean) {
    val ready get() = engineOff && ignitionOn

    companion object {
        /** [connected] = the car is answering; [live] = its newest readings (metric).  Without an engine speed nothing is taken for granted. */
        fun of(connected: Boolean, live: Map<String, Double>): ClearCheck {
            val rpm = live["rpm"].takeIf { connected }
            val moving = connected && (live["speed"] ?: 0.0) >= 1
            return ClearCheck(rpm != null && rpm < 1 && !moving, rpm != null && rpm < 1, moving)
        }
    }
}
