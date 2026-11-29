// EntryDetails.kt — the optional extras on a history entry (issue #18): an itemized cost (parts / labor / other) and the parts
// the owner says were installed.  The lines are written exactly like the computer's PDF report and the web app
// (checked against catalog/entry_detail_tests.json by EntryDetailTest).
package com.ratchetwrench.app.domain

import com.ratchetwrench.app.data.EntryPart

object EntryDetails {
    private val ORIGIN_LABEL = mapOf("oem" to "OEM", "aftermarket" to "aftermarket")

    /** The total of whatever amounts were given (null when none were: "not itemized" is never $0.00). */
    fun sum(vararg cents: Int?): Int? = cents.filterNotNull().takeIf { it.isNotEmpty() }?.sum()

    /** "Parts $45.00 | Labor $120.00" — only what was itemized.  `fmt` formats an amount in cents. */
    fun breakdownLine(parts: Int?, labor: Int?, other: Int?, fmt: (Int) -> String): String =
        listOf("Parts" to parts, "Labor" to labor, "Other" to other).filter { it.second != null }.joinToString(" | ") { "${it.first} ${fmt(it.second!!)}" }

    /** "2 x Brake pad set (Akebono, ACT1234, aftermarket) - $45.00 each" — exactly what the owner entered, nothing added. */
    fun partLine(name: String, brand: String, partNumber: String, origin: String, quantity: Int, unitCents: Int?, fmt: (Int) -> String): String {
        var text = if (quantity > 1) "$quantity x $name" else name
        val details = listOf(brand.trim(), partNumber.trim(), ORIGIN_LABEL[origin].orEmpty()).filter { it.isNotEmpty() }
        if (details.isNotEmpty()) text += " (${details.joinToString(", ")})"
        if (unitCents != null) text += " - ${fmt(unitCents)}" + if (quantity > 1) " each" else ""
        return text
    }

    fun partLine(p: EntryPart, fmt: (Int) -> String) = partLine(p.name, p.brand, p.part_number, p.origin, p.quantity, p.unit_cost_cents, fmt)

    /** What the parts add up to (quantity x unit cost, only for parts that have a unit cost); null if none has one. */
    fun partsTotal(parts: List<EntryPart>): Int? = sum(*parts.filter { it.unit_cost_cents != null }.map { it.unit_cost_cents!! * maxOf(1, it.quantity) }.toTypedArray())
}
