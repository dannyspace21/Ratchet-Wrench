// VinFinder.kt — finds a VIN in what the camera reads.
//
//  fromBarcode() — the raw value of a scanned barcode.  VIN barcodes are
//                  sometimes printed with an extra leading "I" (import) or a
//                  trailing check character, so a few variants are tried.
//  fromText()    — text read by on-phone text recognition (the VIN printed on
//                  a sticker, the dashboard plate, a registration card...).
//
// Every VIN has a check digit (9th character) computed from the other 16, so
// a misread almost always fails it.  Text recognition often confuses
// look-alike characters (S/5, B/8, Z/2, G/6, D/0, T/7, A/4); when a 17-character
// run fails the check digit, single look-alike swaps are tried and the result
// is used only if EXACTLY ONE swap makes it valid (ties are broken by the rule
// that the last 5 characters of a major manufacturer's VIN are digits).
package com.ratchetwrench.app.domain

object VinFinder {

    /** Characters text recognition commonly mixes up (both directions). */
    private val LOOK_ALIKES: Map<Char, List<Char>> = listOf('S' to '5', 'B' to '8', 'Z' to '2', 'G' to '6', 'D' to '0', 'T' to '7', 'A' to '4')
        .flatMap { (a, b) -> listOf(a to b, b to a) }
        .groupBy({ it.first }, { it.second })

    /** The model-year character (10th) is never U, Z or 0. */
    private fun plausible(vin: String) = vin[9] !in "UZ0"

    fun fromBarcode(raw: String): String? {
        val clean = raw.uppercase().filter { it.isLetterOrDigit() }
        val candidates = listOf(clean, clean.drop(1), clean.dropLast(1), clean.take(17))
        return candidates.map { Vin.normalize(it) }.firstOrNull { it.length == 17 && Vin.isValid(it) }
    }

    /** A valid VIN for this 17-character run, fixing up to two look-alike characters if needed (one clear winner only). */
    fun repair(run: String): String? {
        if (run.length != 17) return null
        if (Vin.isValid(run) && plausible(run)) return run
        fun pick(fixes: Set<String>): String? =
            fixes.singleOrNull() ?: fixes.filter { v -> v.takeLast(5).all { it.isDigit() } }.singleOrNull()
        val one = mutableSetOf<String>()
        val spots = run.indices.filter { LOOK_ALIKES.containsKey(run[it]) }
        for (i in spots) for (alt in LOOK_ALIKES[run[i]].orEmpty()) {
            val v = run.substring(0, i) + alt + run.substring(i + 1)
            if (Vin.isValid(v) && plausible(v)) one += v
        }
        if (one.isNotEmpty()) return pick(one)
        val two = mutableSetOf<String>()
        for ((n, i) in spots.withIndex()) for (j in spots.drop(n + 1)) for (x in LOOK_ALIKES[run[i]].orEmpty()) for (y in LOOK_ALIKES[run[j]].orEmpty()) {
            val c = run.toCharArray(); c[i] = x; c[j] = y
            val v = String(c)
            if (Vin.isValid(v) && plausible(v)) two += v
        }
        return pick(two)
    }

    /** Words printed next to a VIN ("VIN", "V.I.N.", "Vehicle Identification No.", "Chassis #"), dropped before reading. */
    private val LABELS = Regex("""(?i)\b(?:V\.?\s?I\.?\s?N\.?|VEHICLE|IDENTIFICATION|IDENT|NUMBER|NO\.|NO\b|NUM|CHASSIS|SERIAL)(?=\W|$)|[#:]""")

    private fun tokens(line: String) =
        LABELS.replace(line, " ").split(Regex("[\\s\\-]+")).map { Vin.normalize(it) }.filter { it.isNotEmpty() }

    /** Neighbouring pieces of a line that make exactly 17 characters together ("1HG CM826 33A 004352" -> one stretch). */
    private fun joined(tokens: List<String>): List<String> {
        val out = linkedSetOf<String>()
        for (i in tokens.indices) {
            val b = StringBuilder()
            for (j in i until tokens.size) { b.append(tokens[j]); if (b.length >= 17) break }
            if (b.length == 17) out += b.toString()
        }
        return out.toList()
    }

    /**
     * The 17-character stretches in one line of recognised text that could be a VIN, normalised (I->1, O/Q->0):
     * label words are dropped, pieces printed with spaces are joined back together, and a longer run of characters
     * gives every 17-character window.
     */
    fun runs(line: String): List<String> {
        val t = tokens(line)
        val out = linkedSetOf<String>()
        out += joined(t)
        for (x in t) if (x.length > 17) for (k in 0..x.length - 17) out += x.substring(k, k + 17)
        return out.toList()
    }

    /**
     * All VINs found in recognised text.  Exact, valid VINs anywhere in a line are used; the look-alike repair is
     * only tried on a stretch that is exactly one VIN long (so unrelated text isn't "fixed" into a VIN).
     */
    fun fromText(text: String): List<String> {
        val found = linkedSetOf<String>()
        for (line in text.lines()) {
            val exact = runs(line).filter { Vin.isValid(it) && plausible(it) }
            if (exact.isNotEmpty()) { found += exact; continue }
            for (r in joined(tokens(line))) repair(r)?.let { found += it }
        }
        return found.toList()
    }

    /**
     * Combines the readings of several camera frames: text recognition rarely reads every character right in one
     * frame, but the right character wins at each position over a few frames.  [add] takes one frame's 17-character
     * stretches and returns a VIN once the combined reading is valid (with its check digit, after repair if needed).
     */
    class Votes(private val keep: Int = 12) {
        private val reads = ArrayDeque<String>()

        /** The best reading so far, character by character (for showing what is being read). */
        fun best(): String? {
            if (reads.isEmpty()) return null
            return (0 until 17).map { i -> reads.groupingBy { it[i] }.eachCount().maxBy { it.value }.key }.joinToString("")
        }

        fun add(frameRuns: List<String>): String? {
            for (r in frameRuns) if (r.length == 17) { reads.addLast(r); while (reads.size > keep) reads.removeFirst() }
            if (reads.size < 2) return null
            return best()?.let { repair(it) }
        }

        fun clear() = reads.clear()
    }
}
