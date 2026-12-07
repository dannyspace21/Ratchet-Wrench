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
@Serializable data class ReportDocs(val categories: Map<String, String> = emptyMap(), val pages_per_document: Int = 20, val pages_total: Int = 60)
@Serializable data class ReportCatalog(val sections: List<ReportSection> = emptyList(), val presets: List<ReportPreset> = emptyList(),
                                       val ranges: List<ReportRange> = emptyList(), val documents: ReportDocs = ReportDocs(),
                                       val metrics: ReportMetricRules = ReportMetricRules())
@Serializable data class ReportMetricRules(val min_miles: Int = 1000, val min_days: Int = 365, val min_cost_share: Double = 0.8)

/** One chosen document: listed ("ref") or its first [pages] pages attached ("att"). */
data class DocPlan(val id: String, val mode: String, val pages: Int)

data class ReportConfig(
    val preset: String,
    val title: String,
    val sections: List<String>,
    val photos: String,
    val notes: Boolean,
    val from: LocalDate?,
    val to: LocalDate?,
    val photoIds: Set<String> = emptySet(),
    /** (attachment id, "ref" | "att") in the order chosen. */
    val docs: List<Pair<String, String>> = emptyList(),
    /** Cover photo: an attachment id, "none", or null = the vehicle's own photo. */
    val cover: String? = null,
) {
    fun has(section: String) = section in sections

    /** Cover, contents and "About this report": the complete report only (issue #86). */
    val frontMatter: Boolean get() = preset == "complete"

    /** Does this photo (of a record already in the report) go in? */
    fun photoOk(attachmentId: String) = photos == "all" || (photos == "selected" && attachmentId in photoIds)

    /** [documents] = (id, page count or null) in the order they were added; same caps as the server. */
    fun planDocuments(documents: List<Pair<String, Int?>>, rules: ReportDocs): List<DocPlan> {
        val chosen = docs.toMap()
        var left = rules.pages_total
        return documents.mapNotNull { (id, pages) ->
            val mode = chosen[id] ?: return@mapNotNull null
            var n = 0
            if (mode == "att") { n = minOf(pages ?: rules.pages_per_document, rules.pages_per_document, left); left -= n }
            DocPlan(id, mode, n)
        }
    }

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
            val photos = q["photos"]?.takeIf { it == "all" || it == "none" || it == "selected" } ?: preset.photos
            val photoIds = q["photo_ids"].orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            val docs = mutableListOf<Pair<String, String>>()
            for (part in q["docs"].orEmpty().split(",")) {
                val mode = part.trim().substringBefore(":", ""); val id = part.trim().substringAfter(":", "")
                if ((mode == "ref" || mode == "att") && id.isNotEmpty() && docs.none { it.first == id }) docs += id to mode
            }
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
            return ReportConfig(preset.key, preset.title, sections, photos, notes, lo, hi, photoIds, docs, q["cover"]?.trim()?.ifEmpty { null })
        }

        /** The query for a choice made on the report screen; empty for the unchanged complete report. */
        fun query(preset: String, sections: List<String>, photos: String, notes: Boolean, range: String, from: String, to: String, cat: ReportCatalog,
                  photoIds: List<String> = emptyList(), docs: List<Pair<String, String>> = emptyList(), cover: String = ""): Map<String, String> {
            val base = cat.presets.firstOrNull { it.key == preset } ?: return emptyMap()
            val known = cat.sections.map { it.key }
            val ordered = known.filter { it in sections }
            val chosenDocs = docs.filter { it.second == "ref" || it.second == "att" }
            if (preset == "complete" && range == "all" && photos == base.photos && notes == base.notes && ordered == known.filter { it in base.sections }
                && chosenDocs.isEmpty()) return if (cover.isNotEmpty()) mapOf("cover" to cover) else emptyMap()
            return buildMap {
                put("preset", preset); put("sections", ordered.joinToString(",")); put("photos", photos)
                put("notes", if (notes) "1" else "0"); put("range", range)
                if (range == "custom") { if (from.isNotBlank()) put("from", from); if (to.isNotBlank()) put("to", to) }
                if (photos == "selected") put("photo_ids", photoIds.joinToString(","))
                if (chosenDocs.isNotEmpty()) put("docs", chosenDocs.joinToString(",") { "${it.second}:${it.first}" })
                if (preset == "complete" && cover.isNotEmpty()) put("cover", cover)
            }
        }
    }
}
