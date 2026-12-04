// QuickLog.kt — the rules behind Quick Log and the automatic total on Add Service (issue #81).  The web app follows the same rules
// (web/js/entry-details.js); both are checked against catalog/quick_log_tests.json.
package com.ratchetwrench.app.domain

object QuickLog {
    /** The services Quick Log offers when the owner has not changed the list (catalog type keys). */
    val DEFAULT = listOf("oil_filter", "tire_rotation", "air_filter", "cabin_filter", "washer_fluid")

    /** The saved list limited to types valid here (order kept, no repeats); an empty result falls back to the defaults. */
    fun resolve(saved: List<String>?, valid: List<String>): List<String> {
        fun ok(list: List<String>?) = (list ?: emptyList()).filter { it in valid }.distinct()
        return ok(saved).ifEmpty { ok(DEFAULT) }
    }

    /**
     * The total after a cost line changed.  [total] is what the box holds, [auto] the last total filled in by itself, [sum] what the
     * lines add up to now (null when none is filled).  A total typed by hand is never overwritten; one filled in by itself follows the lines.
     */
    fun nextTotal(total: Int?, auto: Int?, sum: Int?): Pair<Int?, Int?> = when {
        sum == null -> if (total != null && total == auto) null to null else total to auto
        total == null || total == auto -> sum to sum
        else -> total to auto
    }

    /** True when the lines add up to something other than the total (the box shows "Use $X" then). */
    fun disagrees(total: Int?, sum: Int?) = total != null && sum != null && total != sum
}
