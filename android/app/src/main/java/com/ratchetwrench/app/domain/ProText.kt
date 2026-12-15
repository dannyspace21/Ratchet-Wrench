// ProText.kt — reads the Pro marks in the walkthrough's words (D160): {PRO} and {FREE} tags, and [[...]] sentences
// shown only to someone without Pro.  With Pro (always so in the direct build) the words read as if the marks weren't there.
package com.ratchetwrench.app.domain

object ProText {
    /** One run of words, or a tag ("PRO" / "FREE"). */
    data class Part(val text: String, val tag: String? = null)

    private val mark = Regex("""\{(PRO|FREE)\}""")

    /** The words split into runs and tags.  [showPro] = the reader doesn't have Pro (so tags and Pro-only sentences show). */
    fun parts(text: String, showPro: Boolean): List<Part> {
        val shown = if (showPro) text.replace("[[", "").replace("]]", "") else text.replace(Regex("""\[\[.*?]]"""), "")
        if (!showPro) return listOf(Part(mark.replace(shown, ""))).filter { it.text.isNotEmpty() }
        val out = mutableListOf<Part>(); var at = 0
        for (m in mark.findAll(shown)) {
            if (m.range.first > at) out += Part(shown.substring(at, m.range.first))
            out += Part("", m.groupValues[1]); at = m.range.last + 1
        }
        if (at < shown.length) out += Part(shown.substring(at))
        return out
    }

    /** The words with every mark taken out (for screen readers' labels and plain text). */
    fun plain(text: String, showPro: Boolean): String = parts(text, showPro).joinToString("") { it.tag?.let { t -> " ($t)" } ?: it.text }
}
