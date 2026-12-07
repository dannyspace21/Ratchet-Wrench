// ReportConfig.kt — the owner's report choices (issue #86).  Same rules as the server
// (server/app/report_config.py); the shared cases are catalog/report_filter_tests.json.
// No choices at all = the complete report, exactly as before the choices existed.
package com.ratchetwrench.app.domain

import kotlinx.serialization.Serializable
import java.time.LocalDate

@Serializable data class ReportSection(val key: String, val label: String)
@Serializable data class ReportPreset(val key: String, val label: String, val title: String, val sections: List<String>,
                                      val photos: String = "all", val notes: Boolean = true)
@Serializable data class ReportRange(val key: String, val label: String)
@Serializable data class ReportCatalog(val sections: List<ReportSection> = emptyList(), val presets: List<ReportPreset> = emptyList(),
                                       val ranges: List<ReportRange> = emptyList())

data class ReportConfig(
    val preset: String,
    val title: String,
    val sections: List<String>,
    val photos: String,
    val notes: Boolean,
    val from: LocalDate?,
    val to: LocalDate?,
) {
    fun has(section: String) = section in sections

    /** Is a record of this kind on this day ("YYYY-MM-DD") in the report? */
    fun includes(kind: String, day: String): Boolean {
        if (kind !in sections) return false
        val d = runCatching { LocalDate.parse(day.take(10)) }.getOrNull() ?: return from == null && to == null
        return (from == null || !d.isBefore(from)) && (to == null || !d.isAfter(to))
    }

    companion object {
        /** The choices as the app sends them to the computer (and as the computer reads them). */
        fun fromQuery(q: Map<String, String>, cat: ReportCatalog, today: LocalDate = LocalDate.now()): ReportConfig {
            val byKey = cat.presets.associateBy { it.key }
            val preset = byKey[q["preset"]?.ifBlank { null } ?: "complete"] ?: byKey.getValue("complete")
            val known = cat.sections.map { it.key }
            val asked = q["sections"]?.takeIf { it.isNotBlank() }?.split(",")?.map { it.trim() }?.toSet()
            val sections = known.filter { if (asked != null) it in asked else it in preset.sections }
            val photos = q["photos"]?.takeIf { it == "all" || it == "none" } ?: preset.photos
            val notes = q["notes"]?.takeIf { it.isNotEmpty() }?.lowercase()?.let { it == "1" || it == "true" || it == "yes" } ?: preset.notes
            var lo: LocalDate? = null
            var hi: LocalDate? = null
            when (q["range"]) {
                "last12" -> { lo = today.minusYears(1); hi = today }  // 29 Feb -> 28 Feb, as on the server
                "custom" -> {
                    lo = q["from"]?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }
                    hi = q["to"]?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }
                    if (lo != null || hi != null) {
                        if (hi == null) hi = today
                        if (lo != null && lo.isAfter(hi)) { val t = lo; lo = hi; hi = t }
                    }
                }
            }
            return ReportConfig(preset.key, preset.title, sections, photos, notes, lo, hi)
        }

        /** The query for a choice made on the report screen; empty for the unchanged complete report. */
        fun query(preset: String, sections: List<String>, photos: String, notes: Boolean, range: String, from: String, to: String, cat: ReportCatalog): Map<String, String> {
            val base = cat.presets.firstOrNull { it.key == preset } ?: return emptyMap()
            val known = cat.sections.map { it.key }
            val ordered = known.filter { it in sections }
            if (preset == "complete" && range == "all" && photos == base.photos && notes == base.notes && ordered == known.filter { it in base.sections }) return emptyMap()
            return buildMap {
                put("preset", preset); put("sections", ordered.joinToString(",")); put("photos", photos)
                put("notes", if (notes) "1" else "0"); put("range", range)
                if (range == "custom") { if (from.isNotBlank()) put("from", from); if (to.isNotBlank()) put("to", to) }
            }
        }
    }
}
