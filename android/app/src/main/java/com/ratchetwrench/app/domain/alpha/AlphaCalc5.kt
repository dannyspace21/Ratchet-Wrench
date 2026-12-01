// AlphaCalc5.kt — Ownership Cost Analysis (issue #17) on the phone: the same rules as web/js/alpha/calc5.js, both checked against
// catalog/alpha_phase5_tests.json (made by an independent Python reference).
//   * Records counted: with a known purchase date only records ON or AFTER it (earlier ones belong to a previous owner, e.g. a Carfax import);
//     [before] says how many were left out.  No purchase date: every record.
//   * maintenance = maintenance + repair + inspection records; expenses = ownership expense records.  A record with no cost counts in nTotal,
//     not in the sum (nCosted): never as zero.
//   * total = purchase price + maintenance + expenses; null when the price is not entered (a price of 0, e.g. a gift, IS entered).
//   * A figure that cannot be worked out is null with a reason code; the screen turns the code into words.  Nothing here is an estimate.
package com.ratchetwrench.app.domain.alpha

import com.ratchetwrench.app.data.Entry
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class OwnVehicle(val priceCents: Int?, val purchaseDate: String?, val purchaseMiles: Int?, val currentMiles: Int?)
data class OwnBlock(val cents: Long, val nCosted: Int, val nTotal: Int)
data class OwnYear(val year: Int, val maintenanceCents: Long, val expenseCents: Long) { val cents get() = maintenanceCents + expenseCents }
data class Ownership(
    val price: Int?, val purchaseDate: String?, val before: Int, val maintenance: OwnBlock, val expenses: OwnBlock, val recorded: Long, val total: Long?,
    val ratioBp: Long?, val ratioReason: String?, val daysOwned: Long?, val daysReason: String?, val annual: Long?, val annualReason: String?,
    val milesSince: Int?, val milesReason: String?, val per1000: Long?, val trend: List<OwnYear>, val byCalendarYear: Boolean,
)

object AlphaCalc5 {
    private val MAINT = setOf("maintenance", "repair", "inspection")
    private fun halfUp(num: Long, den: Long) = Math.floorDiv(2 * num + den, 2 * den)

    /** Plain words for a reason code (the web screen has the same words). */
    val REASONS = mapOf(
        "no_price" to "needs the purchase price", "price_zero" to "the purchase price is zero", "no_date" to "needs the purchase date",
        "date_in_future" to "the purchase date is in the future", "too_new" to "needs at least 30 days of ownership",
        "no_mileage" to "needs the mileage when bought and the current mileage", "no_miles_driven" to "no miles driven since purchase")

    fun ownership(v: OwnVehicle, entries: List<Entry>, today: LocalDate): Ownership {
        val pdate = v.purchaseDate?.takeIf { it.isNotBlank() }
        val counted = ArrayList<Entry>(); var before = 0
        for (e in entries) { if (pdate != null && e.date < pdate) before++ else counted.add(e) }
        fun block(kinds: Set<String>): OwnBlock {
            val rows = counted.filter { it.kind in kinds }; val costed = rows.filter { it.cost_cents != null }
            return OwnBlock(costed.sumOf { it.cost_cents!!.toLong() }, costed.size, rows.size)
        }
        val maint = block(MAINT); val exp = block(setOf("expense"))
        val recorded = maint.cents + exp.cents
        val price = v.priceCents
        val total = price?.let { it + recorded }
        var ratio: Long? = null; var ratioReason: String? = null
        if (price == null) ratioReason = "no_price" else if (price == 0) ratioReason = "price_zero" else ratio = halfUp(maint.cents * 10000, price.toLong())
        var days: Long? = null; var daysReason: String? = null
        if (pdate == null) daysReason = "no_date" else if (pdate > today.toString()) daysReason = "date_in_future" else days = ChronoUnit.DAYS.between(LocalDate.parse(pdate), today)
        var annual: Long? = null; var annualReason: String? = null
        if (total == null) annualReason = "no_price" else if (days == null) annualReason = daysReason else if (days < 30) annualReason = "too_new" else annual = halfUp(total * 36525, days * 100)
        var miles: Int? = null; var milesReason: String? = null
        if (v.purchaseMiles == null || v.currentMiles == null) milesReason = "no_mileage" else if (v.currentMiles - v.purchaseMiles <= 0) milesReason = "no_miles_driven" else miles = v.currentMiles - v.purchaseMiles
        val per1000 = miles?.let { halfUp(maint.cents * 1000, it.toLong()) }
        fun yearOf(e: Entry): Int {
            val y = e.date.substring(0, 4).toInt()
            if (pdate == null) return y
            return y - pdate.substring(0, 4).toInt() - (if (e.date.substring(5) < pdate.substring(5)) 1 else 0) + 1
        }
        val byYear = HashMap<Int, LongArray>()
        for (e in counted) {
            val row = byYear.getOrPut(yearOf(e)) { LongArray(2) }
            e.cost_cents?.let { c -> if (e.kind in MAINT) row[0] += c.toLong() else row[1] += c.toLong() }
        }
        val trend = if (byYear.isEmpty()) emptyList() else (byYear.keys.min()..byYear.keys.max()).map { y -> val r = byYear[y] ?: LongArray(2); OwnYear(y, r[0], r[1]) }
        return Ownership(price, pdate, before, maint, exp, recorded, total, ratio, ratioReason, days, daysReason, annual, annualReason, miles, milesReason, per1000, trend, pdate == null)
    }
}
