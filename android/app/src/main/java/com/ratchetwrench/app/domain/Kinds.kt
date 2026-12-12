// Kinds.kt — the classes of history entry (issue #18): Maintenance, Repair, Inspection, Ownership expense.
//
// The list and which service types each class offers come from the shared catalog (catalog/build_catalog.py ->
// types[].kinds), the same file the web app reads (web/js/kinds.js).  `kinds` only decides what the Add Service form
// offers: an old record keeps whatever class it was saved with.  A class this app doesn't know (from a newer app) is
// shown as Maintenance and is never dropped.
package com.ratchetwrench.app.domain

object Kinds {
    val ORDER = listOf("maintenance", "repair", "inspection", "expense")
    val LABEL = mapOf("maintenance" to "Maintenance", "repair" to "Repair", "inspection" to "Inspection", "expense" to "Ownership expense")
    /** Plural, for filters and totals. */
    val PLURAL = mapOf("maintenance" to "Maintenance", "repair" to "Repairs", "inspection" to "Inspections", "expense" to "Ownership Expenses")

    fun known(kind: String?): String = if (kind in ORDER) kind!! else "maintenance"
    fun label(kind: String?) = LABEL.getValue(known(kind))

    /** Types offered under [kind] for a car/motorcycle; [keep] (a type already saved on the record being edited) is always included. */
    fun typesFor(catalog: CatalogData, kind: String, vehicleKind: String, keep: String? = null): List<TypeDef> =
        catalog.types.filter { (it.applies_to == "both" || it.applies_to == vehicleKind) && (kind in it.kinds || it.key == keep) }

    /**
     * "Review my old entries" (issue #18): the class an OLD record might belong in, or null.  Only a PROPOSAL — the owner confirms each
     * change; nothing is reclassified on its own.  The owner placed every type under a kind (catalog/build_catalog.py), so a record saved
     * under another kind is proposed for its type's kind.  "Custom / other" is open to every kind and never proposed.
     * Shared cases with the web app: catalog/review_tests.json.
     */
    fun proposeKind(catalog: CatalogData, typeKey: String, currentKind: String?): String? {
        val t = catalog.types.firstOrNull { it.key == typeKey } ?: return null
        return if (t.kinds.isEmpty() || known(currentKind) in t.kinds) null else t.kinds.first()
    }
}
