// What saved readings say about parts (D190): the same cases as the phone (catalog/health_tests.json), and Frodo's graph.
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { RULES, healthPoints, healthNow, healthChanges, healthRange, healthWeekly } from "../js/health.js";
import { extendGraph } from "../js/frodo-graph.js";
import { readingSeries } from "../js/pulse.js";

const T = JSON.parse(readFileSync(new URL("../../catalog/health_tests.json", import.meta.url), "utf8"));
const snaps = T.snapshots.map(([at, readings]) => ({ at, readings })), utc = (d) => Date.parse(`${d}T00:00:00Z`);
const near = (a, b, what) => assert.ok(Math.abs(a - b) < 0.001, `${what}: ${a} is not ${b}`);

test("how each sign is now", () => {
  const now = healthNow(healthPoints(snaps));
  assert.deepEqual(now.map((h) => [h.rule.key, h.count, h.healthy]), T.now.map((n) => [n[0], n[2], n[3]]));
  now.forEach((h, i) => near(h.value, T.now[i][1], h.rule.key));
});
for (const [i, c] of T.cases.entries()) test(`before and after a service, case ${i + 1} (${c.part})`, () => {
  const got = healthChanges(c.part, c.services.map(([id, d]) => [id, utc(d)]), healthPoints(snaps));
  assert.deepEqual(Object.keys(got).sort(), Object.keys(c.changes).sort());
  for (const [id, l] of Object.entries(c.changes)) l.forEach(([k, b, a], j) => { assert.equal(got[id][j].rule.key, k); near(got[id][j].before, b, id); near(got[id][j].after, a, id); });
});
for (const [k, unit, text] of T.texts) test(`healthy range ${k} (${unit})`, () => assert.equal(healthRange(RULES.find((r) => r.key === k), unit), text));

test("a rear O2 sensor that starts to swing", () => {
  const p = healthPoints(T.swing.snapshots.map(([at, readings]) => ({ at, readings }))), now = healthNow(p).filter((h) => h.rule.swing), [key, want] = T.swing.weekly;
  assert.deepEqual(now.map((h) => [h.rule.key, h.count, h.healthy]), T.swing.now.map((n) => [n[0], n[2], n[3]])); near(now[0].value, T.swing.now[0][1], "swing");
  const w = healthWeekly(RULES.find((r) => r.key === key), p[key]); assert.equal(w.length, want.length); w.forEach((x, i) => near(x[1], want[i], `week ${i}`));
});

const part = (k) => ({ battery: { label: "Battery", system: "Electrical" } })[k] || null;
const graph = () => ({ nodes: [{ id: "veh", kind: "vehicle" }, { id: "sys:Engine", kind: "system", label: "Engine" }, { id: "cmp:air_filter", kind: "component" }, { id: "rec:1", kind: "record", date: "2026-10-01" }],
  edges: [{ from: "cmp:air_filter", to: "rec:1", type: "record", verb: "replaced" }], guard: { applied: false } });

test("Frodo's graph: signs hang on their part, a service shows before and after, the readings themselves stay out", () => {
  const g = graph(), x = extendGraph(g, [], snaps, "mi", part, utc), node = (id) => x.nodes.find((n) => n.id === id), edge = (a, b) => x.edges.find((e) => e.from === a && e.to === b);
  assert.equal(node("ref:sign:trim1").label, "Long fuel trim 3.1%"); assert.equal(node("ref:sign:trim1").refKind, "sign");
  assert.ok(edge("cmp:air_filter", "ref:sign:trim1").dashed);
  assert.equal(edge("rec:1", "ref:sign:trim1").verb, "12.0% before, 3.1% after");
  // the battery has no record, but its sign is one to watch: the part joins the graph for it
  assert.equal(node("ref:sign:rest").refKind, "watch"); assert.ok(edge("sys:Electrical", "cmp:battery") && edge("cmp:battery", "ref:sign:rest"));
  // charging is fine, so it doesn't bring in the alternator: it hangs on the battery, which is there; healthy coolant has no part to hang on
  assert.ok(edge("cmp:battery", "ref:sign:charge") && !node("ref:sign:hot"));
  assert.ok(!node("cmp:alternator") && !node("cmp:coolant") && !x.nodes.some((n) => n.id.startsWith("ref:obd:") || n.id === "cmp:obd_live"));
  assert.equal(g.nodes.length, 4);
});
test("Frodo's graph: the System filter keeps a part out, codes link dashed to the parts they may be about, nothing read changes nothing", () => {
  assert.ok(!extendGraph(graph(), [], snaps, "mi", () => null, utc).nodes.some((n) => n.id === "ref:sign:rest"));
  const g = graph(); assert.equal(extendGraph(g, [], [], "mi"), g);
  const x = extendGraph(g, [{ code: "P0171", first_seen: "2026-01-01", description: "Lean", cleared_at: null }], [], "mi");
  assert.ok(x.nodes.some((n) => n.id === "ref:dtc:P0171") && x.edges.some((e) => e.from === "cmp:air_filter" && e.to === "ref:dtc:P0171" && e.dashed));
});
test("the vehicle's mileage saved with the readings isn't shown as a reading", () =>
  assert.deepEqual(readingSeries([{ at: "2026-12-01T10:00:00Z", readings: "veh_km=281000;rpm=800" }]).map((s) => s.key), ["rpm"]));
