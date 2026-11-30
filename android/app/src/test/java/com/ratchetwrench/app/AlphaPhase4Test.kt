// AlphaPhase4Test.kt — the knowledge graph's DATA against the hand-checked cases shared with the web app (catalog/alpha_phase4_tests.json,
// made by an independent Python reference), plus properties of the picture's layout (not exact positions).
package com.ratchetwrench.app

import com.ratchetwrench.app.data.Entry
import com.ratchetwrench.app.data.EntryPart
import com.ratchetwrench.app.data.Part
import com.ratchetwrench.app.data.Spec
import com.ratchetwrench.app.domain.CatalogData
import com.ratchetwrench.app.domain.alpha.AlphaCalc
import com.ratchetwrench.app.domain.alpha.AlphaCalc3
import com.ratchetwrench.app.domain.alpha.AlphaCalc4
import com.ratchetwrench.app.domain.alpha.AlphaFilter
import com.ratchetwrench.app.domain.alpha.AlphaGraphLayout
import com.ratchetwrench.app.domain.alpha.GNode
import com.ratchetwrench.app.domain.alpha.KGraph
import com.ratchetwrench.app.domain.alpha.LEdge
import com.ratchetwrench.app.domain.alpha.LNode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import kotlin.math.hypot

class AlphaPhase4Test {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/alpha_phase4_tests.json").isFile }
    private val catalog = Json { ignoreUnknownKeys = true }.decodeFromString(CatalogData.serializer(), File(root, "catalog/catalog.json").readText())
    private val t = Json.parseToJsonElement(File(root, "catalog/alpha_phase4_tests.json").readText()).jsonObject
    private val today = LocalDate.parse(t["today"]!!.jsonPrimitive.content)
    private fun s(e: JsonElement?) = e!!.jsonPrimitive.content
    private fun i(e: JsonElement?) = e?.takeIf { it !is JsonNull }?.jsonPrimitive?.int
    private fun str(e: JsonElement?) = e?.takeIf { it !is JsonNull }?.jsonPrimitive?.content

    private fun entriesOf(key: String) = t[key]!!.jsonArray.map { it.jsonObject }.map { o ->
        Entry(id = s(o["id"]), vehicle_id = "v", date = s(o["date"]), type_key = s(o["type_key"]), kind = s(o["kind"]), mileage = i(o["mileage"]), cost_cents = i(o["cost_cents"]),
            performed_by = s(o["performed_by"]), shop_name = s(o["shop_name"]), custom_type = str(o["custom_type"]) ?: "", parts_used = str(o["parts_used"]) ?: "", deleted_at = str(o["deleted_at"]))
    }
    private val entries = entriesOf("entries")
    private val bulk = entriesOf("bulk_entries")
    private val entryParts = t["entry_parts"]!!.jsonArray.map { it.jsonObject }.map { o ->
        EntryPart(id = s(o["id"]), vehicle_id = "v", entry_id = s(o["entry_id"]), name = str(o["name"]) ?: "", brand = str(o["brand"]) ?: "", part_number = str(o["part_number"]) ?: "",
            origin = str(o["origin"]) ?: "unknown", quantity = i(o["quantity"]) ?: 1, unit_cost_cents = i(o["unit_cost_cents"]), deleted_at = str(o["deleted_at"]))
    }
    private val saved = t["saved_parts"]!!.jsonArray.map { it.jsonObject }.map { o ->
        Part(id = s(o["id"]), vehicle_id = "v", type_key = s(o["type_key"]), name = str(o["name"]) ?: "", part_number = str(o["part_number"]) ?: "", brand = str(o["brand"]) ?: "", deleted_at = str(o["deleted_at"]))
    }
    private val specs = t["specs"]!!.jsonArray.map { it.jsonObject }.map { o ->
        Spec(id = s(o["id"]), vehicle_id = "v", key = s(o["key"]), value = str(o["value"]) ?: "", source = str(o["source"]) ?: "user", deleted_at = str(o["deleted_at"]))
    }

    private fun n(v: Int?): JsonElement = if (v == null) JsonNull else JsonPrimitive(v)
    private fun nstr(v: String?): JsonElement = if (v == null) JsonNull else JsonPrimitive(v)

    /** The shape the reference writes: which fields a node carries depends on its kind. */
    private fun nodeJson(g: GNode) = buildJsonObject {
        put("id", g.id); put("kind", g.kind); put("label", g.label)
        when (g.kind) {
            "component" -> { put("key", g.key!!); put("system", g.system!!); put("records", g.records!!); put("parts", g.parts!!); put("level", g.level!!) }
            "record" -> { put("entryId", g.entryId!!); put("date", g.date!!); put("rkind", g.rkind!!); put("mileage", n(g.mileage)); put("cents", n(g.cents)); put("provider", g.provider!!) }
            "part" -> { put("partId", g.partId!!); put("entryId", g.entryId!!); put("partNumber", g.partNumber!!); put("brand", g.brand!!); put("origin", g.origin!!); put("quantity", g.quantity!!); put("unitCents", n(g.unitCents)) }
            "brand" -> put("variants", JsonArray(g.variants!!.map { JsonPrimitive(it) }))
            "provider" -> { put("variants", JsonArray(g.variants!!.map { JsonPrimitive(it) })); put("records", g.records!!) }
            "ref" -> { put("refKind", g.refKind!!); put("title", g.title!!); put("source", g.source!!); put("matchesInstalled", nstr(g.matchesInstalled)) }
        }
    }
    private fun graphJson(g: KGraph) = buildJsonObject {
        put("nodes", JsonArray(g.nodes.map { nodeJson(it) }))
        put("edges", JsonArray(g.edges.map { e -> buildJsonObject { put("from", e.from); put("to", e.to); put("type", e.type); put("verb", e.verb); put("dashed", e.dashed) } }))
        put("guard", buildJsonObject { put("limit", g.guard.limit); put("total", g.guard.total); put("applied", g.guard.applied) })
    }

    private fun graphFor(case: JsonObject): Pair<List<Entry>, KGraph> {
        val fo = case["filter"]!!.jsonObject; val isBulk = s(case["source"]) == "bulk"; val system = s(fo["system"])
        val f = AlphaFilter(range = s(fo["range"]), kinds = fo["kinds"]!!.jsonObject.mapValues { it.value.jsonPrimitive.boolean }, system = system, by = "all")
        val list = AlphaCalc.filterRecords(if (isBulk) bulk else entries, f, catalog, today)
        val view = AlphaCalc3.partsView(list, if (isBulk) emptyList() else entryParts, if (isBulk) emptyList() else saved, if (isBulk) emptyList() else specs, catalog, system)
        return list to AlphaCalc4.buildGraph(list, view, s(t["vehicle"]), catalog)
    }

    @Test fun everyCaseMatchesTheSharedGraph() {
        for (case in t["cases"]!!.jsonArray.map { it.jsonObject }) {
            val (list, graph) = graphFor(case)
            val x = case["expect"]!!.jsonObject
            assertEquals(s(case["name"]), x["ids"]!!.jsonArray.map { s(it) }, list.map { it.id }.sorted())
            assertEquals(s(case["name"]), x["graph"], graphJson(graph))
        }
    }

    @Test fun certaintyRulesHold() {
        val (_, g) = graphFor(t["cases"]!!.jsonArray[0].jsonObject)
        val byId = g.nodes.associateBy { it.id }
        for (e in g.edges) {
            assertTrue(e.from in byId && e.to in byId)
            if (e.type == "ref") { assertTrue(e.dashed); assertTrue("not verified" in e.verb); assertEquals("ref", byId.getValue(e.to).kind) }
            if (e.type == "installed") { assertEquals("record", byId.getValue(e.from).kind); assertEquals("part", byId.getValue(e.to).kind) }
        }
        val withParts = g.edges.filter { it.type == "installed" }.map { it.from }.toSet()
        for (e in g.edges.filter { it.type == "record" }) assertEquals(e.to, e.verb == "replaced", e.to in withParts)
        for (n in g.nodes.filter { it.kind == "part" }) assertEquals(1, g.edges.count { it.type == "installed" && it.to == n.id })
        for (n in g.nodes.filter { it.kind == "record" }) assertEquals(1, g.edges.count { it.type == "doneby" && it.from == n.id })
    }

    @Test fun theSizeGuardKeepsOnlyTheStructure() {
        val (_, g) = graphFor(t["cases"]!!.jsonArray.last().jsonObject)
        assertTrue(g.guard.applied); assertTrue(g.guard.total > g.guard.limit)
        assertEquals(setOf("vehicle", "system", "component"), g.nodes.map { it.kind }.toSet())
    }

    // ---- layout: properties, not exact positions
    private fun full(): KGraph = graphFor(t["cases"]!!.jsonArray[0].jsonObject).second
    private fun lay(g: KGraph) = AlphaGraphLayout.layout(g.nodes.map { LNode(it.id, it.kind) }, g.edges.map { LEdge(it.from, it.to, it.type) })

    @Test fun layoutIsRepeatableFiniteAndNothingOverlaps() {
        val g = full(); val a = lay(g); val b = lay(g)
        assertEquals(a.pos, b.pos)
        assertEquals(g.nodes.size, a.pos.size)
        for (p in a.pos.values) assertTrue(p.x.isFinite() && p.y.isFinite())
        val kind = g.nodes.associate { it.id to it.kind }
        val ids = a.pos.keys.toList()
        for (x in ids.indices) for (y in x + 1 until ids.size) {
            val p = a.pos.getValue(ids[x]); val q = a.pos.getValue(ids[y])
            assertTrue("${ids[x]} overlaps ${ids[y]}", hypot(p.x - q.x, p.y - q.y) >= AlphaGraphLayout.NODE_R.getValue(kind.getValue(ids[x])) + AlphaGraphLayout.NODE_R.getValue(kind.getValue(ids[y])))
        }
    }

    @Test fun connectedNodesAreCloserThanUnrelatedOnes() {
        val g = full(); val r = lay(g)
        val lens = g.edges.map { e -> val p = r.pos.getValue(e.from); val q = r.pos.getValue(e.to); hypot(p.x - q.x, p.y - q.y) }
        val ids = r.pos.keys.toList(); var sum = 0.0; var count = 0
        for (x in ids.indices) for (y in x + 1 until ids.size) { val p = r.pos.getValue(ids[x]); val q = r.pos.getValue(ids[y]); sum += hypot(p.x - q.x, p.y - q.y); count++ }
        assertTrue(lens.average() < sum / count)
        for (p in r.pos.values) assertTrue(p.x >= r.bounds.minX && p.x <= r.bounds.maxX && p.y >= r.bounds.minY && p.y <= r.bounds.maxY)
    }

    @Test fun openingAComponentKeepsTheRestInPlaceAndPlacesNewNodesNearby() {
        val g = full()
        val top = g.nodes.filter { it.kind in setOf("vehicle", "system", "component", "ref") }; val topIds = top.map { it.id }.toSet()
        val first = AlphaGraphLayout.layout(top.map { LNode(it.id, it.kind) }, g.edges.filter { it.from in topIds && it.to in topIds }.map { LEdge(it.from, it.to, it.type) })
        val second = AlphaGraphLayout.layout(g.nodes.map { LNode(it.id, it.kind) }, g.edges.map { LEdge(it.from, it.to, it.type) }, prev = first.pos)
        for (n in g.nodes.filter { it.kind == "record" }.take(4)) {
            val parent = g.edges.first { it.type == "record" && it.to == n.id }.from
            val p = second.pos.getValue(n.id); val q = second.pos.getValue(parent)
            assertTrue("${n.id} should be near $parent", hypot(p.x - q.x, p.y - q.y) < 200)
        }
        val moved = top.maxOf { n -> val p = first.pos.getValue(n.id); val q = second.pos.getValue(n.id); hypot(p.x - q.x, p.y - q.y) }
        assertFalse("existing nodes may settle a little, not jump (moved $moved)", moved >= 220)
    }

    @Test fun tidyASpreadOutLayoutStillNeverOverlaps() {
        val g = full()
        val nodes = g.nodes.map { LNode(it.id, it.kind) }; val edges = g.edges.map { LEdge(it.from, it.to, it.type) }
        val a = AlphaGraphLayout.layout(nodes, edges); val b = AlphaGraphLayout.layout(nodes, edges, spacing = 1.6)
        fun mean(r: com.ratchetwrench.app.domain.alpha.LayoutResult): Double { val ids = r.pos.keys.toList(); var s = 0.0; var n = 0
            for (x in ids.indices) for (y in x + 1 until ids.size) { val p = r.pos.getValue(ids[x]); val q = r.pos.getValue(ids[y]); s += hypot(p.x - q.x, p.y - q.y); n++ }; return s / n }
        assertTrue("a tidier layout should be more spread out", mean(b) > mean(a) * 1.15)
        val kind = g.nodes.associate { it.id to it.kind }; val ids = b.pos.keys.toList()
        for (x in ids.indices) for (y in x + 1 until ids.size) {
            val p = b.pos.getValue(ids[x]); val q = b.pos.getValue(ids[y])
            assertTrue("${ids[x]} overlaps ${ids[y]}", hypot(p.x - q.x, p.y - q.y) >= AlphaGraphLayout.NODE_R.getValue(kind.getValue(ids[x])) + AlphaGraphLayout.NODE_R.getValue(kind.getValue(ids[y])))
        }
    }
}
