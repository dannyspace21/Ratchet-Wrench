// FrodoGraph.kt — Frodo's knowledge graph (D141) = Sauron's graph, unchanged, plus what Pulse knows: a "Diagnostics" system with
// the trouble codes and the saved readings.  A code is also tied (dashed, "may relate to") to the components it usually points at,
// when that component is already in the graph.  Sauron never calls this.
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

    /** [readings] = key -> (latest metric value, how many saved); shown under "Saved readings". */
    fun extend(g: KGraph, codes: List<DiagCode>, readings: Map<String, Pair<Double, Int>>, distanceUnit: String): KGraph {
        if (codes.isEmpty() && readings.isEmpty()) return g
        val nodes = g.nodes.toMutableList(); val edges = g.edges.toMutableList()
        nodes.add(GNode("sys:Diagnostics", "system", "Diagnostics (Pulse)"))
        edges.add(GEdge("veh", "sys:Diagnostics", "contains", "contains", false))
        val ids = g.nodes.map { it.id }.toHashSet()
        if (codes.isNotEmpty()) {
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
        if (readings.isNotEmpty()) {
            nodes.add(GNode("cmp:obd_live", "component", "Saved readings", key = "obd_live", system = "Diagnostics (Pulse)", records = 0, parts = 0))
            edges.add(GEdge("sys:Diagnostics", "cmp:obd_live", "contains", "contains", false))
            for ((k, v) in readings) {
                val p = Pids.byKey[k] ?: continue   // (not the manufacturer's: hundreds of nodes would bury the rest)
                val id = "ref:obd:$k"
                nodes.add(GNode(id, "ref", "${p.label} ${Pids.text(p, v.first, distanceUnit)}", refKind = "obd", title = "latest of ${v.second} saved",
                    source = "Read by Pulse"))
                edges.add(GEdge("cmp:obd_live", id, "ref", "reading", true))
            }
        }
        return KGraph(nodes, edges, g.guard)
    }
}
