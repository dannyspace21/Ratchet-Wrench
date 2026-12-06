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

/** The earliest date a vehicle's records can have (issue #64): the model year minus one (a 2026 car can have a 2025 record). null when the year is unknown. */
fun earliestDate(year: Int?): String? = if (year != null && year >= 1886) "${year - 1}-01-01" else null

/**
 * What is wrong with a date as typed, or "": "incomplete", "not_real", "too_early" (before [min]) or "future" (after [max]).
 * Shared cases with the web app: catalog/input_format_tests.json (date_problems).
 */
fun dateProblem(text: String?, min: String? = null, max: String? = null): String {
    val v = text.orEmpty()
    return when {
        v.isEmpty() -> ""
        v.length < 10 -> "incomplete"
        !validDate(v) -> "not_real"
        min != null && v < min -> "too_early"
        max != null && v > max -> "future"
        else -> ""
    }
}

/** The sentence for a [dateProblem] (same words as the web app); "" when there is no problem. [modelYear] names the vehicle's year for "too_early". */
fun dateProblemText(problem: String, modelYear: Int? = null): String = when (problem) {
    "incomplete" -> "Finish the date as YYYY-MM-DD."
    "not_real" -> "That is not a real date. Use YYYY-MM-DD, for example 2024-10-15."
    "too_early" -> if (modelYear != null) "This vehicle is a $modelYear model, so dates before ${modelYear - 1} aren't possible." else "That date is too early."
    "future" -> "That date is in the future."
    else -> ""
}

/** Why a date can't be saved for a vehicle of this model year, or "" when it can (empty is not a problem here: the caller decides if a date is required). */
fun dateBlock(date: String, modelYear: Int?): String = dateProblemText(dateProblem(date, earliestDate(modelYear)), modelYear)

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

/**
 * A money box as typed: digits and one decimal point, at most two decimals, no leading zeros ("$1,234.567" -> "1234.56").
 * Shared cases with the web app: catalog/input_format_tests.json (money_typing).
 */
fun moneyDigits(text: String): String {
    val b = StringBuilder(); var dot = false; var decimals = 0
    for (ch in text) when {
        ch == '.' && !dot -> { dot = true; b.append('.') }
        ch.isDigit() && !dot -> b.append(ch)
        ch.isDigit() && dot && decimals < 2 -> { b.append(ch); decimals++ }
    }
    val s = b.toString()
    // No leading zeros on the whole part: "007" -> "7", "00.5" -> "0.5", "0" stays.
    val whole = s.substringBefore('.')
    val trimmed = whole.trimStart('0').ifEmpty { if (whole.isNotEmpty()) "0" else "" }
    return if (dot) trimmed + "." + s.substringAfter('.') else trimmed
}

/** An amount shown with thousands separators: "21500.5" -> "21,500.5" (money_typing "shown"). */
fun groupMoney(text: String): String {
    val raw = moneyDigits(text)
    val grouped = groupThousands(raw.substringBefore('.'))
    return if ('.' in raw) grouped + "." + raw.substringAfter('.') else grouped
}

/** When a money box is left: two decimals ("21500" -> "21500.00", "." -> ""), money_final in the shared cases. */
fun moneyFinal(text: String): String {
    val raw = moneyDigits(text)
    if (raw.isEmpty() || raw == ".") return ""
    val whole = raw.substringBefore('.').ifEmpty { "0" }
    val dec = (if ('.' in raw) raw.substringAfter('.') else "").padEnd(2, '0')
    return "$whole.$dec"
}

/** Shows a money box's digits with thousands separators (21,500.00); the box itself keeps only digits and the point. */
object MoneyTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        // Only an amount as the box keeps it is grouped; anything else is shown as it is (the offsets must stay exact).
        if (!Regex("""^\d*\.?\d*$""").matches(raw) || moneyDigits(raw) != raw) return TransformedText(text, OffsetMapping.Identity)
        val shown = groupMoney(raw)
        // where each character of the box lands in what is shown (commas are only ever added)
        val toShown = IntArray(raw.length + 1); var j = 0
        for (i in raw.indices) { while (shown[j] != raw[i]) j++; toShown[i] = j; j++ }
        toShown[raw.length] = shown.length
        val map = object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = toShown[offset.coerceIn(0, raw.length)]
            override fun transformedToOriginal(offset: Int): Int {
                var best = 0
                for (i in 0..raw.length) if (toShown[i] <= offset) best = i
                return best
            }
        }
        return TransformedText(AnnotatedString(shown), map)
    }
}

/** Cents as a money box keeps them ("2150000" cents -> "21500.00"), the same in every language setting (never "21500,00"). */
fun moneyInputText(cents: Int?): String = cents?.let { java.math.BigDecimal(it).movePointLeft(2).setScale(2).toPlainString() } ?: ""
