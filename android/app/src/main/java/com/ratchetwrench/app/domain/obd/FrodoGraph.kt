// FrodoGraph.kt — Frodo's knowledge graph = Sauron's graph, unchanged, plus what Pulse knows (D141, D190).  The readings themselves stay in the
// saved history: thousands of numbers would bury the graph.  What goes in is what they mean for a part (HealthSigns): how it is now, tied to
// the component, and what changed after a service, tied to that record.  Trouble codes are tied (dashed, "may relate to") to the components
// they usually point at.  Sauron never calls this.
package com.ratchetwrench.app.domain.obd

import com.ratchetwrench.app.data.DiagCode
import com.ratchetwrench.app.domain.alpha.GEdge
import com.ratchetwrench.app.domain.alpha.GNode
import com.ratchetwrench.app.domain.alpha.KGraph

object FrodoGraph {
    /** Components a code usually points at (catalog type keys).  A hint only: drawn dashed and labelled "not verified". */
    fun relatedComponents(code: String): List<String> {
        val c = code.uppercase()
        return when {
            c in setOf("P0420", "P0421", "P0430") -> listOf("catalytic_converter", "exhaust")
            c.startsWith("P030") || c == "P0316" -> listOf("spark_plugs", "ignition_coils")
            c.startsWith("P035") -> listOf("ignition_coils")
            c in setOf("P0171", "P0174", "P0172", "P0175", "P0101", "P0102", "P0103") -> listOf("air_filter", "fuel_filter", "fuel_system_cleaning")
            c in setOf("P0128", "P0125") -> listOf("thermostat", "coolant")
            c in setOf("P0217", "P0115", "P0116", "P0117", "P0118") -> listOf("coolant", "thermostat", "radiator", "water_pump")
            c in setOf("P0562", "P0563", "P0560", "P0620") -> listOf("battery", "alternator")
            c.startsWith("P044") || c.startsWith("P045") -> listOf("fuel_filter")
            c in setOf("P0505", "P0506", "P0507", "P0121", "P0122", "P0123", "P2135") -> listOf("throttle_body")
            c.startsWith("P07") || c.startsWith("P08") -> listOf("transmission_fluid")
            c in setOf("P0520", "P0521", "P0522", "P0523", "P0524") -> listOf("oil_change")
            c.startsWith("C003") || c.startsWith("C004") || c.startsWith("C005") -> listOf("wheel_bearings", "abs")
            else -> emptyList()
        }
    }

    /** A catalog type that has no record yet: its name and system (null = leave it out, for example because of the System filter). */
    class Part(val label: String, val system: String)

    /**
     * [points] = HealthSigns.points of the saved readings; [dayStart] turns a record's date into the start of that day in milliseconds.
     * A sign hangs on the likeliest of its parts that is in the graph.  One outside its healthy range is shown even when none is.
     */
    fun extend(g: KGraph, codes: List<DiagCode>, points: Map<String, List<HealthPoint>>, distanceUnit: String, dayStart: (String) -> Long?, part: (String) -> Part?): KGraph {
        val now = HealthSigns.now(points)
        if (codes.isEmpty() && now.isEmpty()) return g
        val nodes = g.nodes.toMutableList(); val edges = g.edges.toMutableList()
        val ids = g.nodes.map { it.id }.toHashSet()
        for (h in now) {
            val key = h.rule.parts.firstOrNull { "cmp:$it" in ids } ?: h.rule.parts.first().takeIf { k ->
                val p = if (h.healthy) null else part(k)
                if (p != null) {
                    if (ids.add("sys:${p.system}")) { nodes.add(GNode("sys:${p.system}", "system", p.system)); edges.add(GEdge("veh", "sys:${p.system}", "contains", "contains", false)) }
                    ids.add("cmp:$k"); nodes.add(GNode("cmp:$k", "component", p.label, key = k, system = p.system, records = 0, parts = 0))
                    edges.add(GEdge("sys:${p.system}", "cmp:$k", "contains", "contains", false))
                }
                p != null
            } ?: continue
            val id = "ref:sign:${h.rule.key}"
            nodes.add(GNode(id, "ref", "${h.rule.label} ${HealthSigns.text(h.rule, h.value, distanceUnit)}", refKind = if (h.healthy) "sign" else "watch", key = h.rule.label,
                title = HealthSigns.range(h.rule, distanceUnit), source = "Read by Pulse · newest ${HealthSigns.WINDOW_DAYS} days, ${h.count} readings"))
            edges.add(GEdge("cmp:$key", id, "ref", if (h.healthy) "health sign" else "health sign to watch", true))
            val services = g.edges.filter { it.from == "cmp:$key" && it.type == "record" }.mapNotNull { e -> g.nodes.firstOrNull { it.id == e.to }?.date?.let(dayStart)?.let { e.to to it } }
            for ((rec, l) in HealthSigns.changes(key, services, points)) l.firstOrNull { it.rule.key == h.rule.key }?.let { c ->
                edges.add(GEdge(rec, id, "change", "${HealthSigns.text(c.rule, c.before, distanceUnit)} before, ${HealthSigns.text(c.rule, c.after, distanceUnit)} after", true))
            }
        }
        if (codes.isNotEmpty()) {
            nodes.add(GNode("sys:Diagnostics", "system", "Diagnostics (Pulse)"))
            edges.add(GEdge("veh", "sys:Diagnostics", "contains", "contains", false))
            nodes.add(GNode("cmp:obd_codes", "component", "Trouble codes", key = "obd_codes", system = "Diagnostics (Pulse)", records = 0, parts = 0))
            edges.add(GEdge("sys:Diagnostics", "cmp:obd_codes", "contains", "contains", false))
            // one node per code (the newest sighting), open ones say so
            for ((code, list) in codes.groupBy { it.code }) {
                val newest = list.maxBy { it.first_seen }
                val id = "ref:dtc:$code"
                val state = if (list.any { it.open }) "open" else "cleared"
                nodes.add(GNode(id, "ref", code, refKind = "dtc", title = newest.description + if (list.size > 1) " · seen ${list.size} times" else "",
                    source = "Read by Pulse · $state"))
                edges.add(GEdge("cmp:obd_codes", id, "ref", if (state == "open") "open code" else "cleared code", true))
                for (k in relatedComponents(code)) if ("cmp:$k" in ids) edges.add(GEdge("cmp:$k", id, "ref", "may relate to (not verified)", true))
            }
        }
        return KGraph(nodes, edges, g.guard)
    }
}
