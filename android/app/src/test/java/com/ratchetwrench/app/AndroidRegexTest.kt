// AndroidRegexTest.kt — guards against the 1.0.47 crash ("PatternSyntaxException ... (?U)\s+").
//
// Unit tests run on the desktop JVM, which accepts the inline flag (?U); Android's regex engine (ICU) rejects it,
// so a "(?U)" Regex passes every test here and crashes the phone the first time the code runs.  Unicode-aware
// patterns must be built with uRegex() (domain/UnicodeRegex.kt), which falls back on Android.
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.uRegex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AndroidRegexTest {
    @Test fun noSourceFileWritesTheUnicodeFlagDirectly() {
        val root = File("src/main/java")
        assertTrue("run from the app module", root.isDirectory)
        val offenders = root.walkTopDown().filter { it.extension == "kt" && it.name != "UnicodeRegex.kt" }
            .filter { f -> f.readLines().any { l -> (l.contains("(?U)") || l.contains("UNICODE_CHARACTER_CLASS")) && !l.trimStart().startsWith("//") && !l.trimStart().startsWith("*") } }
            .map { it.name }.toList()
        // The 2.1.1 crash (issue #89) was Pattern.UNICODE_CHARACTER_CLASS — the same flag written another way.
        assertEquals("these files use the (?U) / UNICODE_CHARACTER_CLASS flag, which crashes on Android — use uRegex(): $offenders", emptyList<String>(), offenders)
    }

    @Test fun recallLookupAcceptsEveryRealisticMakeAndModelName() {   // issue #70: a name with a slash, bracket or accent was thought "missing"
        for (n in listOf("Lexus", "RC 350", "RC 350 F Sport", "F-150 (Lightning)", "C/K 1500", "Série 3", "Mercedes-Benz", "Ram 1500, Classic"))
            assertTrue(n, com.ratchetwrench.app.data.Nhtsa.makeOk.matches(n))
        for (n in listOf("", "a\nb", "x".repeat(61))) assertTrue(n, !com.ratchetwrench.app.data.Nhtsa.makeOk.matches(n))
    }

    @Test fun uRegexIsUnicodeAware() {
        assertTrue(uRegex("""\s+""").matches("   "))       // no-break and em space count as whitespace
        assertTrue(uRegex("""\bcapacit""", true).containsMatchIn("Fluid CAPACITIES"))
        assertEquals(listOf("5W", "30"), uRegex("""(0W|5W)-(\d{2})""").find("5W-30")!!.groupValues.drop(1))
    }
}
