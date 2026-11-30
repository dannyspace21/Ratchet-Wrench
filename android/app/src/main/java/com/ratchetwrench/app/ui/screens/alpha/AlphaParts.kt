// AlphaParts.kt — Alpha phase 3a (issue #16): Parts intelligence on the phone, in four levels of certainty.  Every figure comes from
// AlphaCalc3 (tested against catalog/alpha_phase3_tests.json, shared with the web app).  It only reads what you have saved and never turns a
// guess into a fact: a saved part number or a spec is "compatible or reference", never "installed".
package com.ratchetwrench.app.ui.screens.alpha

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.EntryPart
import com.ratchetwrench.app.data.Part
import com.ratchetwrench.app.data.Spec
import com.ratchetwrench.app.domain.CatalogData
import com.ratchetwrench.app.domain.alpha.AlphaCalc3
import com.ratchetwrench.app.ui.money
import com.ratchetwrench.app.ui.prettyDate

private val LEVEL_TEXT = mapOf(1 to "confirmed installed", 2 to "mentioned in a record", 3 to "compatible or reference", 4 to "unknown")

fun LazyListScope.partsItems(
    nav: NavHostController, c: AlphaColors, list: List<Entry>, entryParts: List<EntryPart>, saved: List<Part>, specs: List<Spec>, catalog: CatalogData,
    system: String, unit: String, currency: String,
) {
    val view = AlphaCalc3.partsView(list, entryParts, saved, specs, catalog, system)
    // ---- OEM vs aftermarket and brands (confirmed installed parts only)
    item {
        var brandsAll by rememberSaveable { mutableStateOf(false) }
        val m = view.summary
        fun plural(n: Int, w: String) = "$n $w${if (n == 1) "" else "s"}"
        fun amount(parts: Int, uncosted: Int, cents: Long) = if (parts > 0 && uncosted == parts) "cost not entered" else money(cents.toInt(), currency)
        AlphaCard(c) {
            AText("OEM vs aftermarket and brands", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
            AText(if (m.total.parts == 0) "" else "Confirmed installed parts only · parts listed on ${view.coverage.withParts} of ${view.coverage.records} records in view", c.ink3, 11.sp)
            if (m.total.parts == 0) AText("No parts listed on a record yet. List the parts when you log a service and OEM vs aftermarket and your brands appear here.", c.ink2, 13.sp)
            else {
                listOf("OEM" to m.oem, "Aftermarket" to m.aftermarket, "Not sure" to m.unknown).forEach { (name, b) ->
                    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "$name: ${plural(b.parts, "part")}, ${amount(b.parts, b.uncosted, b.cents)}" },
                        verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            AText(name, c.ink, 13.5.sp, FontWeight.Medium, modifier = Modifier.weight(1f))
                            AText("${plural(b.parts, "part")} · ${amount(b.parts, b.uncosted, b.cents)}", c.ink, 13.sp)
                        }
                        AText(plural(b.units, "unit") + (if (b.uncosted > 0 && b.uncosted != b.parts) " · cost not entered on ${b.uncosted}" else ""), c.ink3, 11.5.sp)
                    }
                }
                AText("Spend is unit cost × quantity from the parts you entered, and a part with no unit cost is counted but adds nothing. It is separate from a record's own itemized “Parts” cost on Spending; the two are never added together.", c.ink3, 11.sp)
                AText("Brands", c.ink, 14.sp, FontWeight.Medium, AlphaFonts.head)
                val max = maxOf(1L, m.brands.maxOfOrNull { it.cents } ?: 1L, m.noBrand?.cents ?: 0L)
                (if (brandsAll) m.brands else m.brands.take(8)).forEach { b ->
                    val split = listOfNotNull(if (b.origins.oem > 0) "${b.origins.oem} OEM" else null, if (b.origins.aftermarket > 0) "${b.origins.aftermarket} aftermarket" else null,
                        if (b.origins.unknown > 0) "${b.origins.unknown} not sure" else null).joinToString(" · ")
                    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "${b.name}: ${plural(b.parts, "part")}, ${amount(b.parts, b.uncosted, b.cents)}" }) {
                        Bar(c, b.name, b.cents, max, amount(b.parts, b.uncosted, b.cents))
                        AText("${plural(b.parts, "part")} · ${plural(b.units, "unit")}" + (if (b.uncosted > 0 && b.uncosted != b.parts) " · cost not entered on ${b.uncosted}" else "") + " · $split" +
                            (if (b.variants.isNotEmpty()) " · also written ${b.variants.joinToString(", ")}" else ""), c.ink3, 11.5.sp)
                    }
                }
                m.noBrand?.let { b ->
                    Column(Modifier.fillMaxWidth()) {
                        Bar(c, "brand not entered", b.cents, max, amount(b.parts, b.uncosted, b.cents))
                        AText("${plural(b.parts, "part")} · ${plural(b.units, "unit")}", c.ink3, 11.5.sp)
                    }
                }
                if (m.brands.size > 8) androidx.compose.foundation.layout.Box(Modifier.heightIn(min = 44.dp).clickable { brandsAll = !brandsAll }, contentAlignment = Alignment.CenterStart) {
                    AText(if (brandsAll) "Show fewer brands" else "Show all ${m.brands.size} brands", c.acc, 12.5.sp)
                }
            }
        }
    }
    item {
        var showAll by rememberSaveable { mutableStateOf(false) }
        val installedById = view.rows.flatMap { it.installed }.associateBy { it.id }
        fun origin(o: String) = when (o) { "oem" -> "OEM"; "aftermarket" -> "aftermarket"; else -> "not sure" }
        fun source(s: String) = if (s == "saved") "saved on the Parts tab" else catalog.spec_sources[s] ?: s
        AlphaCard(c) {
            AText("Parts intelligence", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
            AText(if (view.rows.isEmpty()) "" else "${view.rows.size} component${if (view.rows.size == 1) "" else "s"} · parts listed on ${view.coverage.withParts} of ${view.coverage.records} records in view", c.ink3, 11.sp)
            if (view.rows.isEmpty()) AText("Nothing here yet. Parts you list on a record, and part numbers you save, appear here.", c.ink2, 13.sp)
            (if (showAll) view.rows else view.rows.take(6)).forEach { r ->
                Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "${r.label}: ${LEVEL_TEXT.getValue(r.level)}" },
                        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        AText(r.label, c.ink, 14.sp, FontWeight.Medium, AlphaFonts.head, Modifier.weight(1f))
                        AText(LEVEL_TEXT.getValue(r.level), if (r.level == 4) c.warn else if (r.level == 1) c.acc else c.ink3, 11.sp, family = AlphaFonts.mono)
                    }
                    AText(if (r.n > 0) "${r.n} record${if (r.n == 1) "" else "s"} in view" else "no records in view", c.ink3, 12.sp)
                    if (r.installed.isNotEmpty()) {
                        AText("Confirmed installed", c.ink, 12.5.sp, FontWeight.Medium, AlphaFonts.head)
                        r.installed.forEach { p ->
                            val cost = p.unitCents?.let { money(it * p.quantity, currency) } ?: "cost not entered"
                            Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { nav.navigate("entry/${p.entryId}") }.semantics(mergeDescendants = true) {
                                contentDescription = "${p.name.ifBlank { "Part" }}, ${origin(p.origin)}, installed ${prettyDate(p.date)}. Open the record" }, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                AText(p.name.ifBlank { "Part" } + (if (p.partNumber.isNotBlank()) " · ${p.partNumber}" else " · no part number") + (if (p.brand.isNotBlank()) " · ${p.brand}" else ""), c.ink, 12.5.sp)
                                AText("${origin(p.origin)} · qty ${p.quantity} · $cost", c.ink2, 12.sp)
                                AText("${prettyDate(p.date)} · " + (p.mileage?.let { "%,d %s".format(it, unit) } ?: "mileage not recorded"), c.acc, 12.sp)
                            }
                        }
                    }
                    if (r.mentioned.isNotEmpty()) {
                        AText("Mentioned in a record", c.ink, 12.5.sp, FontWeight.Medium, AlphaFonts.head)
                        r.mentioned.forEach { m ->
                            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { nav.navigate("entry/${m.entryId}") }.semantics(mergeDescendants = true) {
                                contentDescription = "${prettyDate(m.date)}, as written: ${m.text}. Open the record" }, verticalAlignment = Alignment.CenterVertically) {
                                AText("${prettyDate(m.date)} · “${m.text}” (as written)", c.acc, 12.sp)
                            }
                        }
                    }
                    if (r.reference.isNotEmpty()) {
                        AText("Compatible or reference", c.ink, 12.5.sp, FontWeight.Medium, AlphaFonts.head)
                        AText("not proof anything was installed", c.ink3, 11.sp)
                        r.reference.forEach { x ->
                            val inst = x.matchesInstalled?.let { installedById[it] }
                            AText((x.value.ifBlank { "no part number yet" }) + " · ${x.label}" + (if (x.brand.isNotBlank()) ", ${x.brand}" else "") + " · ${source(x.source)}" +
                                (if (inst != null) " · matches the part installed ${prettyDate(inst.date)}" else ""), if (inst != null) c.acc else c.ink2, 12.sp)
                        }
                    }
                    if (r.level == 4) AText("No part information for these ${r.n} record${if (r.n == 1) "" else "s"}. List the parts the next time you log it.", c.ink3, 12.sp)
                }
            }
            if (view.rows.size > 6) androidx.compose.foundation.layout.Box(Modifier.heightIn(min = 44.dp).clickable { showAll = !showAll }, contentAlignment = Alignment.CenterStart) {
                AText(if (showAll) "Show fewer" else "Show all ${view.rows.size}", c.acc, 12.5.sp)
            }
        }
    }
}
