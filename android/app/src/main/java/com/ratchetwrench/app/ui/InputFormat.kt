// InputFormat.kt — the typing rules for dates and mileage, as plain functions (and the mileage display transformation), checked against
// the same table of cases as the web app (catalog/input_format_tests.json; web/js/inputs.js).
package com.ratchetwrench.app.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import java.time.LocalDate

/**
 * A date as you type it: digits only, with the dashes put in for you (20241015 -> 2024-10-15).  [previous] is the text before this keystroke:
 * deleting just the dash would be put straight back, so it deletes the digit before it instead.
 */
fun formatDateDigits(raw: String, previous: String = ""): String {
    var digits = raw.filter { it.isDigit() }.take(8)
    val before = previous.filter { it.isDigit() }.take(8)
    if (raw.length < previous.length && digits == before && digits.isNotEmpty()) digits = digits.dropLast(1)
    return buildString { digits.forEachIndexed { i, ch -> if (i == 4 || i == 6) append('-'); append(ch) } }
}

/**
 * Where the cursor goes after [formatDateDigits] changed the text: just after the same number of digits it was after before.  (Handing the
 * new text to the box must not leave the cursor where it was, or after the year and one digit of the month it would sit left of that digit.)
 */
fun dateCaret(raw: String, selStart: Int, formatted: String): Int {
    val want = minOf(raw.take(selStart.coerceIn(0, raw.length)).count { it.isDigit() }, formatted.count { it.isDigit() })
    var pos = 0; var seen = 0
    while (pos < formatted.length && seen < want) { if (formatted[pos].isDigit()) seen++; pos++ }
    return pos
}

/** Is this exactly a real calendar date written YYYY-MM-DD (not before 1886)? */
fun validDate(text: String?): Boolean {
    if (text == null || !Regex("""^\d{4}-\d{2}-\d{2}$""").matches(text)) return false
    val d = runCatching { LocalDate.parse(text) }.getOrNull() ?: return false
    return d.year >= 1886
}

/** Digits with thousands separators: "200000" -> "200,000" (anything that is not a digit is ignored). */
fun groupThousands(text: String): String {
    val digits = text.filter { it.isDigit() }
    return buildString { digits.forEachIndexed { i, ch -> if (i > 0 && (digits.length - i) % 3 == 0) append(','); append(ch) } }
}

/** Shows the digits typed into a mileage box with thousands separators; the box itself keeps only the digits. */
object ThousandsTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val shown = groupThousands(raw)
        // a separator goes before character i when the digits after it (including it) come in threes
        fun commasUpTo(offset: Int) = (1..minOf(offset, raw.length - 1)).count { (raw.length - it) % 3 == 0 }
        val map = object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = offset + commasUpTo(offset)
            override fun transformedToOriginal(offset: Int): Int {
                var best = 0
                for (i in 0..raw.length) if (originalToTransformed(i) <= offset) best = i
                return best
            }
        }
        return TransformedText(AnnotatedString(shown), map)
    }
}
