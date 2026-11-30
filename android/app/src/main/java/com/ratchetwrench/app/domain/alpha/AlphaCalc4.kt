// AlphaCalc4.kt — Alpha phase 4 (issue #16): the vehicle knowledge graph's DATA (its nodes and lines).  The same rules as the web app
// (web/js/alpha/calc4.js); both are tested against catalog/alpha_phase4_tests.json, made by an independent Python reference.
//
// Every line comes from a stored field; nothing is guessed:
//   * vehicle -> system -> component: "contains".  A component is the same as in phases 2 and 3.
//   * component -> record: "serviced by" / "repaired by" / "inspected by" / "recorded as expense" from the record's kind, and "replaced" ONLY
//     when that record has an installed part (a record alone can't prove a replacement).
//   * record -> installed part: "installed".  part -> brand: "made by" (brands merged by spelling, as on the Parts section).
//   * vehicle -> provider: "work done at" (so a shop is reachable from the first layer and opens ALL the work it did).
//   * record -> provider: "done by": the shop name on the record (shops merged by spelling); DIY records go to "You (DIY)"; a shop record with
//     no name goes to "Shop (name not entered)".
//   * component -> saved part number / spec: dashed "compatible (not verified)" / "spec (not verified)" lines.  Never "installed".
//   * Size guard: more than 300 nodes -> only the vehicle, systems, components and references are kept, and the guard says so.
package com.ratchetwrench.app.domain.alpha

import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.domain.CatalogData
import com.ratchetwrench.app.domain.Kinds

/** One node.  Which fields are filled depends on [kind]: vehicle, system, component, record, part, brand, provider or ref. */
data class GNode(
    val id: String, val kind: String, val label: String,
    // component
    val key: String? = null, val system: String? = null, val records: Int? = null, val parts: Int? = null, val level: Int? = null,
    // record
    val entryId: String? = null, val date: String? = null, val rkind: String? = null, val mileage: Int? = null, val cents: Int? = null, val provider: String? = null,
    // part
    val partId: String? = null, val partNumber: String? = null, val brand: String? = null, val origin: String? = null, val quantity: Int? = null, val unitCents: Int? = null,
    // brand, provider
    val variants: List<String>? = null,
    // ref
    val refKind: String? = null, val title: String? = null, val source: String? = null, val matchesInstalled: String? = null,
)
data class GEdge(val from: String, val to: String, val type: String, val verb: String, val dashed: Boolean)
data class GGuard(val limit: Int, val total: Int, val applied: Boolean)
data class KGraph(val nodes: List<GNode>, val edges: List<GEdge>, val guard: GGuard)

object AlphaCalc4 {
    const val LIMIT = 300
    private val RANK = mapOf("vehicle" to 0, "system" to 1, "component" to 2, "record" to 3, "part" to 4, "brand" to 5, "provider" to 6, "ref" to 7)
    private val VERB = mapOf("maintenance" to "serviced by", "repair" to "repaired by", "inspection" to "inspected by", "expense" to "recorded as expense")

    private fun normKey(s: String?) = (s ?: "").lowercase().filter { it in 'a'..'z' || it in '0'..'9' }

    private class Spelling(var count: Int = 0, var date: String = "", var id: String = "")
    private class Merged(val name: String, val variants: List<String>)

    /** items: (raw spelling, (record date, id)).  Mixed capitals beat ALL CAPS beat anything else; then most used; then newest record, larger id. */
    private fun merged(items: List<Pair<String, Pair<String, String>>>): Map<String, Merged> {
        val groups = LinkedHashMap<String, LinkedHashMap<String, Spelling>>()
        for ((raw, newest) in items) {
            val k = normKey(raw)
            if (k.isEmpty()) continue
            val sp = raw.trim()
            val e = groups.getOrPut(k) { LinkedHashMap() }.getOrPut(sp) { Spelling() }
            e.count++
            if (newest.first > e.date || (newest.first == e.date && newest.second > e.id)) { e.date = newest.first; e.id = newest.second }
        }
        val style = { sp: String -> val up = sp.any { it.isUpperCase() }; val lo = sp.any { it.isLowerCase() }; if (up && lo) 2 else if (up) 1 else 0 }
        return groups.mapValues { (_, g) ->
            val best = g.entries.maxWithOrNull(compareBy<Map.Entry<String, Spelling>>({ style(it.key) }, { it.value.count }, { it.value.date }, { it.value.id }))!!.key
            Merged(best, g.keys.filter { it != best }.sorted())
        }
    }

    /** [list] = the records in view; [view] = AlphaCalc3.partsView(...) of the same records. */
    fun buildGraph(list: List<Entry>, view: PartsView, vehicleLabel: String, c: CatalogData): KGraph {
        val nodes = LinkedHashMap<String, GNode>(); val edges = ArrayList<GEdge>()
        fun edge(from: String, to: String, type: String, verb: String, dashed: Boolean = false) { edges.add(GEdge(from, to, type, verb, dashed)) }
        nodes["veh"] = GNode("veh", "vehicle", vehicleLabel)
        val hasParts = view.rows.flatMap { r -> r.installed.map { it.entryId } }.toSet()
        for (r in view.rows) {
            val sid = "sys:${r.system}"
            if (sid !in nodes) { nodes[sid] = GNode(sid, "system", r.system); edge("veh", sid, "contains", "contains") }
            val cid = "cmp:${r.key}"
            nodes[cid] = GNode(cid, "component", r.label, key = r.key, system = r.system, records = r.n, parts = r.installed.size, level = r.level)
            edge(sid, cid, "contains", "contains")
        }
        val providers = merged(list.filter { it.performed_by == "shop" }.map { it.shop_name to (it.date to it.id) })
        val provCount = HashMap<String, Int>()
        for (e in list) {
            val k: String; val name: String; val variants: List<String>
            if (e.performed_by == "shop") {
                k = normKey(e.shop_name).ifEmpty { "unnamed" }
                val p = providers[k]
                name = p?.name ?: "Shop (name not entered)"; variants = p?.variants ?: emptyList()
            } else { k = "you"; name = "You (DIY)"; variants = emptyList() }
            val pid = "prov:$k"
            provCount[pid] = (provCount[pid] ?: 0) + 1
            if (pid !in nodes) { nodes[pid] = GNode(pid, "provider", name, variants = variants, records = 0); edge("veh", pid, "provider", "work done at") }
            val rid = "rec:${e.id}"
            val kind = Kinds.known(e.kind)
            nodes[rid] = GNode(rid, "record", AlphaCalc2.componentLabel(e, c), entryId = e.id, date = e.date, rkind = kind, mileage = e.mileage, cents = e.cost_cents, provider = pid)
            edge("cmp:${AlphaCalc2.componentKey(e)}", rid, "record", if (e.id in hasParts) "replaced" else VERB.getValue(kind))
            edge(rid, pid, "doneby", "done by")
        }
        for ((pid, n) in provCount) nodes[pid] = nodes.getValue(pid).copy(records = n)
        val parts = view.rows.flatMap { it.installed }
        val brands = merged(parts.map { it.brand to (it.date to it.id) })
        for (p in parts) {
            val partId = "part:${p.id}"
            nodes[partId] = GNode(partId, "part", p.name.trim().ifEmpty { p.partNumber.trim().ifEmpty { "Part" } }, partId = p.id, entryId = p.entryId, partNumber = p.partNumber,
                brand = p.brand, origin = if (p.origin == "oem" || p.origin == "aftermarket") p.origin else "unknown", quantity = p.quantity, unitCents = p.unitCents)
            edge("rec:${p.entryId}", partId, "installed", "installed")
            val k = normKey(p.brand)
            if (k.isNotEmpty()) {
                val bid = "brand:$k"
                if (bid !in nodes) nodes[bid] = GNode(bid, "brand", brands.getValue(k).name, variants = brands.getValue(k).variants)
                edge(partId, bid, "madeby", "made by")
            }
        }
        for (r in view.rows) for (x in r.reference) {
            val rid = "ref:${x.kind}:${x.id}"
            nodes[rid] = GNode(rid, "ref", x.value.ifEmpty { x.label }, refKind = x.kind, title = x.label, source = x.source, matchesInstalled = x.matchesInstalled)
            edge("cmp:${r.key}", rid, "ref", if (x.kind == "saved") "compatible (not verified)" else "spec (not verified)", true)
        }
        val total = nodes.size; val guarded = total > LIMIT
        var keep = nodes.values.toList(); var keepEdges: List<GEdge> = edges
        if (guarded) {
            val drop = keep.filter { it.kind in setOf("record", "part", "brand", "provider") }.map { it.id }.toSet()
            keep = keep.filter { it.id !in drop }; keepEdges = edges.filter { it.from !in drop && it.to !in drop }
        }
        return KGraph(keep.sortedWith(compareBy<GNode>({ RANK.getValue(it.kind) }, { it.id })), keepEdges.sortedWith(compareBy<GEdge>({ it.from }, { it.to }, { it.type })), GGuard(LIMIT, total, guarded))
    }
}
