// UnicodeRegex.kt — regexes that treat \s \d \w \b as Unicode, on every platform.
//
// The Python reader (server/app/manual_specs.py) is Unicode-aware, and the phone's copy must give identical
// results.  On the JVM (unit tests) that needs the inline flag (?U).  Android's own regex engine (ICU) rejects
// "(?U)" with PatternSyntaxException ("Syntax error ... near index 3") — it is ALREADY Unicode-aware, so there
// the plain pattern is the right one.  This is what crashed 1.0.47 whenever a screen that uses Shopping or the
// manual reader was opened.  Never write "(?U)" in a Regex literal; use uRegex().
package com.ratchetwrench.app.domain

import java.util.regex.PatternSyntaxException

fun uRegex(pattern: String, ignoreCase: Boolean = false): Regex {
    val options = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
    return try {
        Regex("(?U)$pattern", options)
    } catch (e: PatternSyntaxException) {
        Regex(pattern, options) // Android (ICU): Unicode by default
    }
}
