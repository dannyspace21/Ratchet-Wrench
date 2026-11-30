// AlphaCalc3.kt — Alpha phase 3a (issue #16): Parts intelligence, in four levels of certainty.  The same rules as the web app
// (web/js/alpha/calc3.js); both are tested against catalog/alpha_phase3_tests.json, made by an independent Python reference.
//
//   * Level 1, confirmed installed: every undeleted part on a record in view, newest record first.
//   * Level 2, mentioned: a record's free-text "Parts used", verbatim, for records in view, when not blank.  Never parsed.
//   * Level 3, compatible or reference: saved part numbers and part-number specs, each with its source.  NEVER reported as installed.
//     Not tied to the records in view (they are not history), but the system filter applies.  Flagged "matches installed" only when the
//     number equals an installed part's number after removing everything that is not a letter or digit and ignoring case (4+ characters).
//   * Level 4, unknown: the component has records in view and no level 1, 2 or 3 information.
package com.ratchetwrench.app.domain.alpha

import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.EntryPart
import com.ratchetwrench.app.data.Part
import com.ratchetwrench.app.data.Spec
import com.ratchetwrench.app.domain.CatalogData

data class InstalledPart(
    val id: String, val entryId: String, val date: String, val mileage: Int?, val name: String, val brand: String, val partNumber: String,
    val origin: String, val quantity: Int, val unitCents: Int?,
)
data class MentionedPart(val entryId: String, val date: String, val text: String)
data class ReferencePart(val kind: String, val id: String, val label: String, val value: String, val brand: String, val source: String, val matchesInstalled: String?)
data class PartsComponent(
    val key: String, val label: String, val system: String, val n: Int, val level: Int,
    val installed: List<InstalledPart>, val mentioned: List<MentionedPart>, val reference: List<ReferencePart>,
)
data class PartsCoverage(val records: Int, val withParts: Int)
data class PartsBucket(val parts: Int, val units: Int, val cents: Long, val uncosted: Int)
data class OriginCounts(val oem: Int, val aftermarket: Int, val unknown: Int)
data class BrandRow(val key: String, val name: String, val variants: List<String>, val parts: Int, val units: Int, val cents: Long, val uncosted: Int, val origins: OriginCounts)
data class NoBrand(val parts: Int, val units: Int, val cents: Long, val uncosted: Int, val origins: OriginCounts)
data class PartsSummary(val total: PartsBucket, val oem: PartsBucket, val aftermarket: PartsBucket, val unknown: PartsBucket, val brands: List<BrandRow>, val noBrand: NoBrand?)
data class PartsView(val coverage: PartsCoverage, val rows: List<PartsComponent>, val summary: PartsSummary)

object AlphaCalc3 {
    /** Letters and digits only, upper case: so "h6 agm" and "H6-AGM" are the same number. */
    fun normPart(s: String?): String = (s ?: "").uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }

    private fun originOf(p: InstalledPart) = if (p.origin == "oem" || p.origin == "aftermarket") p.origin else "unknown"
    private fun bucket(ps: List<InstalledPart>) = PartsBucket(ps.size, ps.sumOf { it.quantity }, ps.sumOf { (it.unitCents ?: 0).toLong() * it.quantity }, ps.count { it.unitCents == null })
    private fun origins(ps: List<InstalledPart>) = OriginCounts(ps.count { originOf(it) == "oem" }, ps.count { originOf(it) == "aftermarket" }, ps.count { originOf(it) == "unknown" })

    /**
     * Phase 3b, the SUMMARY of the confirmed installed parts (level 1 only): OEM vs aftermarket vs not sure, and brands.  Spend is unit cost x
     * quantity for parts that have a unit cost; a part with none is counted ("uncosted"), never as $0.  Brands are merged by spelling: the key is
     * the brand with everything that is not a letter or digit removed, lower case ("Wix", "WIX" and "W.I.X." are one brand); the name shown
     * prefers a spelling with mixed capitals ("Toyota", "AcDelco"), then ALL CAPS ("BMW"), then lower case; within the same style the spelling
     * used most often, then the one on the newest record (then the larger part id); the other spellings are listed.  A part
     * with no brand is counted apart.  Brands order: spend, then parts, then key.
     */
    fun partsSummary(rows: List<PartsComponent>): PartsSummary {
        val parts = rows.flatMap { it.installed }
        val keyOf = { p: InstalledPart -> p.brand.lowercase().filter { it in 'a'..'z' || it in '0'..'9' } }
        val blank = parts.filter { keyOf(it).isEmpty() }
        val brands = parts.filter { keyOf(it).isNotEmpty() }.groupBy(keyOf).map { (key, ps) ->
            // per spelling: how many parts, and the newest (record date, part id) it was written on
            val spell = ps.groupBy { it.brand.trim() }
            // mixed capitals (2) beat ALL CAPS (1) beat anything else (0)
            val style = { sp: String -> val up = sp.any { it.isUpperCase() }; val lo = sp.any { it.isLowerCase() }; if (up && lo) 2 else if (up) 1 else 0 }
            val best = spell.entries.maxWithOrNull(compareBy<Map.Entry<String, List<InstalledPart>>>({ style(it.key) }, { it.value.size }, { e -> e.value.maxOf { it.date } },
                { e -> e.value.filter { it.date == e.value.maxOf { x -> x.date } }.maxOf { it.id } }))!!.key
            val b = bucket(ps)
            BrandRow(key, best, spell.keys.filter { it != best }.sorted(), b.parts, b.units, b.cents, b.uncosted, origins(ps))
        }.sortedWith(compareByDescending<BrandRow> { it.cents }.thenByDescending { it.parts }.thenBy { it.key })
        return PartsSummary(bucket(parts), bucket(parts.filter { originOf(it) == "oem" }), bucket(parts.filter { originOf(it) == "aftermarket" }),
            bucket(parts.filter { originOf(it) == "unknown" }), brands,
            if (blank.isEmpty()) null else bucket(blank).let { NoBrand(it.parts, it.units, it.cents, it.uncosted, origins(blank)) })
    }

    private class Acc(val key: String, val label: String, val system: String) {
        var n = 0
        val installed = ArrayList<InstalledPart>(); val mentioned = ArrayList<MentionedPart>(); val reference = ArrayList<ReferencePart>()
    }

    fun partsView(list: List<Entry>, entryParts: List<EntryPart>, saved: List<Part>, specs: List<Spec>, c: CatalogData, system: String): PartsView {
        fun label(k: String) = c.types.firstOrNull { it.key == k }?.label ?: k
        fun systemOfKey(key: String) = if (key.startsWith("custom:")) "Other" else AlphaCalc.systemOf(key, c)
        val specLabel = c.specs.associate { it.key to it.label }
        val specType = c.spec_parts.associate { it.spec to it.type_key }
        val comps = LinkedHashMap<String, Acc>()
        fun comp(key: String, lab: String) = comps.getOrPut(key) { Acc(key, lab, systemOfKey(key)) }
        val inView = list.associateBy { it.id }
        for (e in list) {
            val a = comp(AlphaCalc2.componentKey(e), AlphaCalc2.componentLabel(e, c))
            a.n++
            val text = e.parts_used.trim()
            if (text.isNotEmpty()) a.mentioned.add(MentionedPart(e.id, e.date, text))
        }
        val withParts = HashSet<String>()
        for (p in entryParts) {
            val e = inView[p.entry_id]
            if (p.deleted_at != null || e == null) continue
            withParts.add(e.id)
            comp(AlphaCalc2.componentKey(e), AlphaCalc2.componentLabel(e, c)).installed.add(
                InstalledPart(p.id, e.id, e.date, e.mileage, p.name, p.brand, p.part_number, p.origin.ifEmpty { "unknown" }, if (p.quantity == 0) 1 else p.quantity, p.unit_cost_cents))
        }
        for (p in saved) {
            if (p.deleted_at != null) continue
            val a = if (p.type_key == "custom") { val nm = p.name.trim(); comp("custom:$nm", nm.ifEmpty { "Custom / other" }) } else comp(p.type_key, label(p.type_key))
            a.reference.add(ReferencePart("saved", p.id, p.name.trim().ifEmpty { label(p.type_key) }, p.part_number, p.brand, "saved", null))
        }
        for (s in specs) {
            val tk = specType[s.key]
            if (s.deleted_at != null || tk == null || s.value.isBlank()) continue
            comp(tk, label(tk)).reference.add(ReferencePart("spec", s.id, specLabel[s.key] ?: s.key, s.value.trim(), "", s.source, null))
        }
        val rows = ArrayList<PartsComponent>()
        for (a in comps.values) {
            if (system.isNotEmpty() && a.system != system) continue
            val installed = a.installed.sortedWith(compareByDescending<InstalledPart> { it.date }.thenByDescending { it.id })
            val mentioned = a.mentioned.sortedWith(compareByDescending<MentionedPart> { it.date }.thenByDescending { it.entryId })
            // The app saves a part for every part-number spec, so a saved part with the same number as a spec in the same component is the same
            // fact shown twice: keep the spec (it carries the source).
            val specNumbers = a.reference.filter { it.kind == "spec" && normPart(it.value).length >= 4 }.map { normPart(it.value) }.toSet()
            val reference = a.reference.filterNot { it.kind == "saved" && normPart(it.value).length >= 4 && normPart(it.value) in specNumbers }.sortedWith(compareBy<ReferencePart>({ if (it.kind == "saved") 0 else 1 }, { it.label }, { it.id })).map { r ->
                val n = normPart(r.value)
                if (n.length >= 4) r.copy(matchesInstalled = installed.firstOrNull { normPart(it.partNumber) == n }?.id) else r
            }
            val level = when { installed.isNotEmpty() -> 1; mentioned.isNotEmpty() -> 2; reference.isNotEmpty() -> 3; a.n > 0 -> 4; else -> continue }
            rows.add(PartsComponent(a.key, a.label, a.system, a.n, level, installed, mentioned, reference))
        }
        rows.sortWith(compareBy<PartsComponent>({ it.level }, { -it.n }, { it.key }))
        return PartsView(PartsCoverage(list.size, withParts.size), rows, partsSummary(rows))
    }
}
