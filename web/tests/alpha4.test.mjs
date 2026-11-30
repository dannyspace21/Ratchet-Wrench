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

// ---- the picture's layout: checked by properties (not exact positions, which may differ between languages)
import { layout, NODE_R } from "../js/alpha/graph-layout.js";

function fullGraph() { return graphFor(doc.cases[0]).graph; }
const dist = (a, b) => Math.hypot(a.x - b.x, a.y - b.y);

test("the layout is repeatable and finite", () => {
  const g = fullGraph();
  const a = layout(g.nodes, g.edges), b = layout(g.nodes, g.edges);
  assert.deepEqual([...a.pos], [...b.pos]);
  for (const p of a.pos.values()) assert.ok(Number.isFinite(p.x) && Number.isFinite(p.y));
  assert.equal(a.pos.size, g.nodes.length);
});

test("no two nodes overlap", () => {
  const g = fullGraph(), { pos } = layout(g.nodes, g.edges), kind = new Map(g.nodes.map((n) => [n.id, n.kind]));
  const ids = [...pos.keys()];
  for (let i = 0; i < ids.length; i++) for (let j = i + 1; j < ids.length; j++)
    assert.ok(dist(pos.get(ids[i]), pos.get(ids[j])) >= NODE_R[kind.get(ids[i])] + NODE_R[kind.get(ids[j])], `${ids[i]} overlaps ${ids[j]}`);
});

test("connected nodes sit closer together than unrelated ones, and everything fits inside the bounds", () => {
  const g = fullGraph(), { pos, bounds } = layout(g.nodes, g.edges);
  const lens = g.edges.map((e) => dist(pos.get(e.from), pos.get(e.to)));
  const ids = [...pos.keys()]; let sum = 0, n = 0;
  for (let i = 0; i < ids.length; i++) for (let j = i + 1; j < ids.length; j++) { sum += dist(pos.get(ids[i]), pos.get(ids[j])); n++; }
  assert.ok(lens.reduce((a, b) => a + b, 0) / lens.length < sum / n, "lines should be shorter than the average gap between two nodes");
  for (const p of pos.values()) assert.ok(p.x >= bounds.minX && p.x <= bounds.maxX && p.y >= bounds.minY && p.y <= bounds.maxY);
});

test("opening a component places its new nodes next to it and barely moves the rest", () => {
  const g = fullGraph();
  const top = g.nodes.filter((n) => ["vehicle", "system", "component", "ref"].includes(n.kind));
  const topIds = new Set(top.map((n) => n.id));
  const first = layout(top, g.edges.filter((e) => topIds.has(e.from) && topIds.has(e.to)));
  const second = layout(g.nodes, g.edges, { prev: first.pos });
  for (const n of g.nodes.filter((x) => x.kind === "record").slice(0, 4)) {
    const parent = g.edges.find((e) => e.type === "record" && e.to === n.id).from;
    assert.ok(dist(second.pos.get(n.id), second.pos.get(parent)) < 200, `${n.id} should be near ${parent}`);
  }
  let moved = 0; for (const n of top) moved = Math.max(moved, dist(first.pos.get(n.id), second.pos.get(n.id)));
  assert.ok(moved < 220, `existing nodes may settle a little, not jump (moved ${moved.toFixed(0)})`);
});

test("a large graph still lays out quickly", () => {
  const nodes = [{ id: "v", kind: "vehicle" }], edges = [];
  for (let i = 0; i < 299; i++) { nodes.push({ id: "n" + i, kind: "record" }); edges.push({ from: i ? "n" + (i - 1) : "v", to: "n" + i, type: "record" }); }
  const t0 = Date.now(); layout(nodes, edges); assert.ok(Date.now() - t0 < 4000, "300 nodes should settle in a few seconds at most");
});

test("Tidy (a bigger spacing) spreads the picture out and still never overlaps", () => {
  const g = fullGraph(), kind = new Map(g.nodes.map((n) => [n.id, n.kind]));
  const a = layout(g.nodes, g.edges), b = layout(g.nodes, g.edges, { spacing: 1.6 });
  const mean = (r) => { const ids = [...r.pos.keys()]; let s = 0, n = 0; for (let i = 0; i < ids.length; i++) for (let j = i + 1; j < ids.length; j++) { s += dist(r.pos.get(ids[i]), r.pos.get(ids[j])); n++; } return s / n; };
  assert.ok(mean(b) > mean(a) * 1.15, "a tidier layout should be more spread out");
  const ids = [...b.pos.keys()];
  for (let i = 0; i < ids.length; i++) for (let j = i + 1; j < ids.length; j++) assert.ok(dist(b.pos.get(ids[i]), b.pos.get(ids[j])) >= NODE_R[kind.get(ids[i])] + NODE_R[kind.get(ids[j])]);
});
