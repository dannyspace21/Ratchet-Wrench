// ReportMetrics.kt — the figures on the report's "Costs & metrics" page (issue #86).
//
// IDENTICAL rules to the computer's server/app/report_metrics.py; both are checked against
// catalog/report_metrics_tests.json (made-up records):
//   * a record's cost is its total; parts listed on it are never added on top;
//   * a missing cost is unknown, never $0.00;
//   * service = maintenance + repair + inspection; ownership expenses are kept separate;
//   * cost per mile and average per year appear only when the records support them,
//     otherwise the reason is given instead of a number.
package com.ratchetwrench.app.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.floor

object ReportMetrics {
    val SERVICE = setOf("maintenance", "repair", "inspection")

    data class Rec(val kind: String, val typeKey: String, val day: LocalDate, val mileage: Int?, val cost: Long?)

    class Tally {
        var count = 0; var withCost = 0; var total = 0L
        fun add(cost: Long?) { count++; if (cost != null) { withCost++; total += cost } }
        fun row(): List<Long> = listOf(count.toLong(), withCost.toLong(), total)
    }

    data class Miles(val low: Int, val high: Int, val readings: Int)
    data class Repeat(val typeKey: String, val count: Int, val days: List<LocalDate>)

    data class Result(
        val byKind: Map<String, Tally>,
        val service: Tally,
        val expense: Tally,
        val byGroup: List<Triple<String, String, Tally>>,
        val byYear: List<Pair<Int, Tally>>,
        val miles: Miles?,
        val perMileTenthsCent: Long?, val perMileReason: String?,
        val perYearCents: Long?, val perYearReason: String?,
        val first: LocalDate?, val last: LocalDate?,
        val repeats: List<Repeat>,
    )

    /** Half up, the same as the computer. */
    private fun round(x: Double): Long = floor(x + 0.5).toLong()

    fun compute(records: List<Rec>, c: CatalogData): Result {
        val rules = c.report.metrics
        val byKind = linkedMapOf<String, Tally>()
        val service = Tally(); val expense = Tally()
        val groups = LinkedHashMap<String, Tally>().apply { c.metric_groups.forEach { put(it.key, Tally()) } }
        val years = sortedMapOf<Int, Tally>()
        for (r in records.sortedWith(compareBy({ it.day }, { it.mileage ?: 0 }))) {
            byKind.getOrPut(r.kind) { Tally() }.add(r.cost)
            if (r.kind in SERVICE) {
                service.add(r.cost)
                groups.getValue(Metrics.groupOf(r.typeKey, c)).add(r.cost)
                years.getOrPut(r.day.year) { Tally() }.add(r.cost)
            } else if (r.kind == "expense") expense.add(r.cost)
        }
        val svc = records.filter { it.kind in SERVICE }
        val readings = svc.mapNotNull { it.mileage }
        val miles = if (readings.isEmpty()) null else Miles(readings.min(), readings.max(), readings.size)
        val shareOk = service.count > 0 && service.withCost >= rules.min_cost_share * service.count
        var perMile: Long? = null; var perMileReason: String? = null
        when {
            svc.isEmpty() -> perMileReason = "none"
            miles == null || miles.readings < 2 || miles.high - miles.low < rules.min_miles -> perMileReason = "miles"
            !shareOk -> perMileReason = "costs"
            else -> perMile = round(service.total * 10.0 / (miles.high - miles.low))
        }
        val first = svc.minOfOrNull { it.day }; val last = svc.maxOfOrNull { it.day }
        var perYear: Long? = null; var perYearReason: String? = null
        when {
            svc.isEmpty() -> perYearReason = "none"
            ChronoUnit.DAYS.between(first, last) < rules.min_days -> perYearReason = "days"
            !shareOk -> perYearReason = "costs"
            else -> perYear = round(service.total * 365.25 / ChronoUnit.DAYS.between(first, last))
        }
        val rep = linkedMapOf<String, MutableList<LocalDate>>()
        records.sortedBy { it.day }.filter { it.kind == "repair" }.forEach { rep.getOrPut(it.typeKey) { mutableListOf() }.add(it.day) }
        val repeats = rep.filter { it.value.size >= 2 }.map { Repeat(it.key, it.value.size, it.value) }
            .sortedWith(compareBy({ -it.count }, { it.typeKey }))
        val labels = c.metric_groups.associate { it.key to it.label }
        return Result(
            byKind, service, expense,
            groups.filter { it.value.count > 0 }.map { Triple(it.key, labels.getValue(it.key), it.value) },
            years.map { it.key to it.value }, miles,
            perMile, perMileReason, perYear, perYearReason, first, last, repeats,
        )
    }
}
