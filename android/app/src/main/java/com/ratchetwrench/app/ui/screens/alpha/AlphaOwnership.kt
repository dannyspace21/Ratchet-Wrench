// AlphaOwnership.kt — the "Ownership Cost" section on the phone (issue #17): what the vehicle has cost since it was bought.  Everything is
// RECORDED (a price you entered, costs on records you saved); nothing is estimated.  A figure that needs something that is not there says
// what is missing instead of showing zero.  The sums come from AlphaCalc5 (checked against catalog/alpha_phase5_tests.json, shared with the
// web app).  This section always covers the whole ownership period, whatever the filters say.
package com.ratchetwrench.app.ui.screens.alpha

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.domain.alpha.AlphaCalc5
import com.ratchetwrench.app.domain.alpha.OwnVehicle
import com.ratchetwrench.app.ui.money
import com.ratchetwrench.app.ui.prettyDate
import java.time.LocalDate

fun LazyListScope.ownershipItems(nav: NavHostController, c: AlphaColors, v: Vehicle, entries: List<Entry>, today: LocalDate, currency: String) {
    item {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val r = AlphaCalc5.ownership(OwnVehicle(v.purchase_price_cents, v.purchase_date, v.purchase_mileage, v.current_mileage), entries, today)
        fun fmt(cents: Long) = money(cents.toInt(), currency)
        fun why(code: String?) = AlphaCalc5.REASONS[code] ?: "cannot be worked out"
        val unit = v.mileage_unit
        val types = mapOf("new" to "New", "used" to "Used", "leased" to "Leased", "gifted" to "Gifted", "other" to "Other")
        val missing = r.price == null || r.purchaseDate == null || v.purchase_mileage == null
        fun pct(bp: Long) = "${bp / 100}.${(bp % 100).toString().padStart(2, '0')}%"
        fun n(b: com.ratchetwrench.app.domain.alpha.OwnBlock) = "${b.nCosted} of ${b.nTotal} record${if (b.nTotal == 1) " has" else "s have"} a cost"

        AText("Recorded figures only: nothing here is estimated. It covers every record since the purchase date, whatever the filters say.", c.ink3, 11.5.sp)
        if (missing) AlphaCard(c) {
            val gaps = listOfNotNull(if (r.price == null) "purchase price" else null, if (r.purchaseDate == null) "purchase date" else null, if (v.purchase_mileage == null) "mileage when bought" else null)
            AText("Add what you paid to see all of this.", c.ink, 13.5.sp, FontWeight.Medium)
            AText("${gaps.joinToString(", ")} not entered yet.", c.ink2, 12.sp)
            Row(Modifier.heightIn(min = 44.dp).clickable { nav.navigate("vehicle-edit/${v.id}") }.semantics { contentDescription = "Edit the vehicle" }, verticalAlignment = Alignment.CenterVertically) {
                AText("Edit the vehicle", c.acc, 12.5.sp)
            }
        }
        @Composable fun tile(title: String, value: String, sub: String) = AlphaCard(c, Modifier.semantics(mergeDescendants = true) { contentDescription = "$title: $value. $sub" }) {
            AText(title, c.ink2, 12.sp); AText(value, c.ink, 22.sp, FontWeight.Medium, AlphaFonts.head); AText(sub, c.ink3, 11.5.sp)
        }
        tile("Original acquisition cost", r.price?.let { fmt(it.toLong()) } ?: "—",
            if (r.price == null) "purchase price not entered" else (types[v.purchase_type]?.let { "$it, " } ?: "") + (r.purchaseDate?.let { "bought ${prettyDate(it)}" } ?: "purchase date not entered"))
        tile("Lifetime maintenance expenditure", fmt(r.maintenance.cents), "${n(r.maintenance)} · maintenance, repairs and inspections")
        tile("Ownership expenses recorded", fmt(r.expenses.cents), if (r.expenses.nTotal > 0) "${n(r.expenses)} · insurance, registration and the like" else "none recorded")
        tile("Total recorded ownership expenditure", r.total?.let { fmt(it) } ?: "—",
            if (r.total == null) "${fmt(r.recorded)} recorded without the price — needs the purchase price" else "purchase price + maintenance + expenses")
        tile("Maintenance-to-purchase price ratio", r.ratioBp?.let { pct(it) } ?: "—", if (r.ratioBp == null) why(r.ratioReason) else "maintenance as a share of the price")
        tile("Average annual ownership expenditure", r.annual?.let { "${fmt(it)} / yr" } ?: "—",
            if (r.annual == null) why(r.annualReason) else "over ${"%.1f".format((r.daysOwned ?: 0) / 365.25)} years of ownership")
        tile("Maintenance cost per 1,000 $unit", r.per1000?.let { fmt(it) } ?: "—",
            if (r.per1000 == null) why(r.milesReason) else "over ${"%,d".format(r.milesSince)} $unit since purchase")
        if (r.before > 0) AText("${r.before} record${if (r.before == 1) "" else "s"} dated before the purchase date ${if (r.before == 1) "is" else "are"} not counted (they belong to a previous owner).", c.ink3, 11.5.sp)
        AlphaCard(c) {
            AText("Spending over the ownership period", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
            AText(if (r.byCalendarYear) "Per calendar year (no purchase date entered)" else "Per year of ownership · maintenance and expenses", c.ink3, 11.sp)
            if (r.trend.isEmpty()) AText("No records yet.", c.ink2, 13.sp)
            val max = (r.trend.maxOfOrNull { it.cents } ?: 1L).coerceAtLeast(1L)
            r.trend.forEach { t -> Bar(c, if (r.byCalendarYear) t.year.toString() else "Year ${t.year}", t.cents, max, fmt(t.cents)) }
        }
        AlphaCard(c) {
            AText("Estimates", c.ink, 16.sp, FontWeight.Medium, AlphaFonts.head)
            AText("Estimated market value: not tracked yet. Every figure above is something you entered.", c.ink2, 13.sp)
        }
      }
    }
}
