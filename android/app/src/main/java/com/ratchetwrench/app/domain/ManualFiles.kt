// ManualFiles.kt — how a saved owner's-manual PDF remembers the link it came from.
//
// The same rules as the computer (server/app/routers/attachments.py: manual_caption / manual_link): the link is written at the
// end of the caption, so after the PDF itself is deleted the link is still there to read the manual again.
package com.ratchetwrench.app.domain

object ManualFiles {
    private val LINK_AT_END = Regex("""https?://\S+$""")

    /** Caption for a PDF read from a link: what it was added as ("Owner's manual", "Service schedule", "Warranty booklet"),
     *  where it came from and the link (255 characters at most, like the computer). */
    fun caption(host: String, url: String, label: String = "Owner's manual"): String =
        listOf("$label (from $host) $url", "$label $url").firstOrNull { it.length <= 255 } ?: "$label (from $host)"

    /** The link a saved manual came from, or null (a PDF chosen from the phone has none). */
    fun link(caption: String): String? = LINK_AT_END.find(caption.trim())?.value

    /** The caption without its link, for showing in a list. */
    fun title(caption: String): String = (link(caption)?.let { caption.trim().removeSuffix(it).trim() } ?: caption.trim()).ifBlank { "Owner's manual" }
}
