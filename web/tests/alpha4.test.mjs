// Alpha phase 4: the knowledge graph's data against the hand-checked cases the phone runs too (catalog/alpha_phase4_tests.json,
// made by an independent Python reference).  Also: every line is traceable, "replaced" needs an installed part, and no compatible number
// or spec ever becomes an installed-part line.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { filterRecords } from "../js/alpha/calc.js";
import { partsView } from "../js/alpha/calc3.js";
import { buildGraph } from "../js/alpha/calc4.js";

const here = new URL("../../catalog/", import.meta.url);
const catalog = JSON.parse(readFileSync(new URL("catalog.json", here), "utf8"));
const doc = JSON.parse(readFileSync(new URL("alpha_phase4_tests.json", here), "utf8"));

function graphFor(c) {
  const bulk = c.source === "bulk";
  const f = { range: c.filter.range, kinds: c.filter.kinds, system: c.filter.system, by: "all" };
  const list = filterRecords(bulk ? doc.bulk_entries : doc.entries, f, catalog, doc.today);
  const view = partsView(list, bulk ? [] : doc.entry_parts, bulk ? [] : doc.saved_parts, bulk ? [] : doc.specs, catalog, f.system);
  return { list, graph: buildGraph(list, view, doc.vehicle, catalog) };
}

for (const c of doc.cases) {
  test(`phase 4: ${c.name}`, () => {
    const { list, graph } = graphFor(c);
    assert.deepEqual(list.map((e) => e.id).sort(), c.expect.ids);
    assert.deepEqual(graph, c.expect.graph);
  });
}

test("every line is traceable and the rules about certainty hold", () => {
  const { graph } = graphFor(doc.cases[0]);
  const byId = new Map(graph.nodes.map((n) => [n.id, n]));
  for (const e of graph.edges) {
    assert.ok(byId.has(e.from) && byId.has(e.to), `a line must join two nodes: ${e.from} -> ${e.to}`);
    if (e.type === "ref") { assert.equal(e.dashed, true); assert.match(e.verb, /not verified/); assert.equal(byId.get(e.to).kind, "ref"); }
    if (e.type === "installed") { assert.equal(byId.get(e.from).kind, "record"); assert.equal(byId.get(e.to).kind, "part"); }
  }
  // "replaced" only for a record that has an installed part
  const recordsWithParts = new Set(graph.edges.filter((e) => e.type === "installed").map((e) => e.from));
  for (const e of graph.edges.filter((x) => x.type === "record")) assert.equal(e.verb === "replaced", recordsWithParts.has(e.to), e.to);
  // a saved number or a spec is never reached through an "installed" line
  const refIds = new Set(graph.nodes.filter((n) => n.kind === "ref").map((n) => n.id));
  for (const e of graph.edges.filter((x) => x.type === "installed")) assert.ok(!refIds.has(e.to));
  // every part reaches exactly one record, and every record exactly one provider
  for (const n of graph.nodes.filter((x) => x.kind === "part")) assert.equal(graph.edges.filter((e) => e.type === "installed" && e.to === n.id).length, 1);
  for (const n of graph.nodes.filter((x) => x.kind === "record")) assert.equal(graph.edges.filter((e) => e.type === "doneby" && e.from === n.id).length, 1);
});

test("the size guard keeps only the structure and says so", () => {
  const { graph } = graphFor(doc.cases.at(-1));
  assert.equal(graph.guard.applied, true);
  assert.ok(graph.guard.total > graph.guard.limit);
  assert.deepEqual([...new Set(graph.nodes.map((n) => n.kind))].sort(), ["component", "system", "vehicle"]);
});
