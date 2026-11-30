// AlphaCalc.kt — the numbers behind the Alpha tab (issue #16).  The same rules as the web app (web/js/alpha/calc.js); both are tested
// against the hand-checked cases in catalog/alpha_tests.json.
//
//   * One filtered list of records feeds every figure, so a number and the records behind it can never disagree.
//   * Ownership expenses count only when asked for.
//   * A record with no cost is still a record: it adds $0 and is counted separately ("withCost"), never hidden.
//   * "Not itemized" is not zero: parts / labor / other cover only the itemized records, and say how many.
//   * Date ranges use the Metrics tab's rule (read-only call), so both tabs agree on "the last 12 months".
package com.ratchetwrench.app.domain.alpha

import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.domain.CatalogData
import com.ratchetwrench.app.domain.Kinds
import com.ratchetwrench.app.domain.Metrics
import java.time.LocalDate

data class AlphaFilter(
    val range: String = "all",
    val kinds: Map<String, Boolean> = mapOf("maintenance" to true, "repair" to true, "inspection" to true, "expense" to false),
    val system: String = "",
    val by: String = "all",   // all | diy | shop
)

data class Totals(val count: Int, val cents: Long, val withCost: Int)
data class SystemRow(val system: String, val count: Int, val cents: Long)
data class KindRow(val kind: String, val count: Int, val cents: Long)
data class QuarterBucket(val key: String, val year: Int, val q: Int, val cents: Map<String, Long>, val n: Int)
data class YearRow(val year: Int, val count: Int, val cents: Long)
data class CostPerMile(val cents: Long, val miles: Int, val perMile: Double?)   // perMile in cents
data class Spend(val count: Int, val cents: Long)
data class DiyShop(val diy: Spend, val shop: Spend)
data class ProviderRow(val name: String, val count: Int, val cents: Long)
data class PartsLabor(val itemized: Int, val of: Int, val parts: Long, val labor: Long, val other: Long)

object AlphaCalc {
    private fun cents(e: Entry): Long = (e.cost_cents ?: 0).toLong()

    /** The system (Engine, Brakes, Interior …) a record's type belongs to; "Other" for a type the catalog doesn't know. */
    fun systemOf(typeKey: String, c: CatalogData): String = c.types.firstOrNull { it.key == typeKey }?.category ?: "Other"

    fun filterRecords(entries: List<Entry>, f: AlphaFilter, c: CatalogData, today: LocalDate, except: Set<String> = emptySet()): List<Entry> {
        val from = Metrics.cutoff(f.range, today)?.toString()
        return entries.filter { e ->
            e.deleted_at == null && (from == null || e.date >= from) &&
                ("kind" in except || f.kinds[Kinds.known(e.kind)] == true) &&
                ("system" in except || f.system.isEmpty() || systemOf(e.type_key, c) == f.system) &&
                (f.by == "all" || f.by.isEmpty() || e.performed_by == f.by)
        }
    }

    fun totals(list: List<Entry>) = Totals(list.size, list.sumOf { cents(it) }, list.count { cents(it) > 0 })

    fun bySystem(list: List<Entry>, c: CatalogData): List<SystemRow> =
        list.groupBy { systemOf(it.type_key, c) }.map { (s, r) -> SystemRow(s, r.size, r.sumOf { cents(it) }) }
            .sortedWith(compareByDescending<SystemRow> { it.cents }.thenBy { it.system })

    fun byKind(list: List<Entry>): List<KindRow> = Kinds.ORDER.map { k ->
        val r = list.filter { Kinds.known(it.kind) == k }; KindRow(k, r.size, r.sumOf { cents(it) })
    }.filter { it.count > 0 }

    /** Spending per quarter and kind, from the start of the range (or the first record) to today (or the last record if later). */
    fun quarters(list: List<Entry>, range: String, today: LocalDate): List<QuarterBucket> {
        if (list.isEmpty()) return emptyList()
        val start = Metrics.cutoff(range, today)?.toString() ?: list.minOf { it.date }
        val last = list.maxOf { it.date }
        val end = if (today.toString() > last) today.toString() else last
        var y = start.substring(0, 4).toInt(); var q = (start.substring(5, 7).toInt() - 1) / 3
        val ey = end.substring(0, 4).toInt(); val eq = (end.substring(5, 7).toInt() - 1) / 3
        val keys = mutableListOf<Triple<String, Int, Int>>()
        while (y < ey || (y == ey && q <= eq)) { keys += Triple("$y-Q${q + 1}", y, q + 1); q++; if (q > 3) { q = 0; y++ } }
        val sums = keys.associate { it.first to Kinds.ORDER.associateWith { 0L }.toMutableMap() }
        val counts = keys.associate { it.first to 0 }.toMutableMap()
        for (e in list) {
            val k = "${e.date.substring(0, 4)}-Q${(e.date.substring(5, 7).toInt() - 1) / 3 + 1}"
            val m = sums[k] ?: continue
            m[Kinds.known(e.kind)] = m.getValue(Kinds.known(e.kind)) + cents(e); counts[k] = counts.getValue(k) + 1
        }
        return keys.map { (k, yy, qq) -> QuarterBucket(k, yy, qq, sums.getValue(k), counts.getValue(k)) }
    }

    fun byYear(list: List<Entry>): List<YearRow> {
        if (list.isEmpty()) return emptyList()
        val ys = list.map { it.date.substring(0, 4).toInt() }
        return (ys.min()..ys.max()).map { y -> val r = list.filter { it.date.substring(0, 4).toInt() == y }; YearRow(y, r.size, r.sumOf { cents(it) }) }
    }

    /** Upkeep (everything but ownership expenses) per mile over the mileage span of those records; perMile is in cents, null if the span is 0. */
    fun costPerMile(list: List<Entry>): CostPerMile {
        val up = list.filter { Kinds.known(it.kind) != "expense" }
        val ms = up.mapNotNull { it.mileage }
        val miles = if (ms.isEmpty()) 0 else ms.max() - ms.min()
        val c = up.sumOf { cents(it) }
        return CostPerMile(c, miles, if (miles > 0) Math.round(c.toDouble() / miles * 10000) / 10000.0 else null)
    }

    fun diyShop(list: List<Entry>): DiyShop {
        fun sum(r: List<Entry>) = Spend(r.size, r.sumOf { cents(it) })
        return DiyShop(sum(list.filter { it.performed_by != "shop" }), sum(list.filter { it.performed_by == "shop" }))
    }

    /** Shops and what was spent at each (a shop record with no name is grouped as "Shop (name not entered)"). */
    fun providers(list: List<Entry>): List<ProviderRow> =
        list.filter { it.performed_by == "shop" }.groupBy { it.shop_name.trim().ifEmpty { "Shop (name not entered)" } }
            .map { (n, r) -> ProviderRow(n, r.size, r.sumOf { cents(it) }) }
            .sortedWith(compareByDescending<ProviderRow> { it.cents }.thenBy { it.name })

    /** Parts / labor / other over the itemized records only; `of` is every record in view so the coverage can be stated. */
    fun partsLabor(list: List<Entry>): PartsLabor {
        val itemized = list.filter { e -> e.parts_cost_cents != null || e.labor_cost_cents != null || e.other_cost_cents != null }
        return PartsLabor(itemized.size, list.size, itemized.sumOf { e -> (e.parts_cost_cents ?: 0).toLong() },
            itemized.sumOf { e -> (e.labor_cost_cents ?: 0).toLong() }, itemized.sumOf { e -> (e.other_cost_cents ?: 0).toLong() })
    }
}
