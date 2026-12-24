// Pulse on the web (D142): the same reading text and severity as the phone (catalog/pulse_tests.json), and the summaries the pages use.
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { PIDS, readingText, severity, parseReadings, readingSeries, diagSummary, openByVehicle, codesText } from "../js/pulse.js";

const T = JSON.parse(readFileSync(new URL("../../catalog/pulse_tests.json", import.meta.url), "utf8"));

for (const c of T.readings) test(`reading ${c.key} ${c.metric} (${c.unit})`, () => assert.equal(readingText(c.key, c.metric, c.unit), c.text));
test("every reading the phone can save has the same name and unit here", () =>
  assert.deepEqual(PIDS.map((p) => [p.key, p.label, p.unit, p.decimals, p.measure]), T.pids.map((p) => p.slice(0, 5))));
for (const c of T.severity) test(`severity ${c.code} ${c.status}`, () => assert.equal(severity(c.code, c.status), c.level));

test("readings parse; anything that isn't a number is skipped", () => {
  assert.deepEqual(parseReadings("rpm=750.0;coolant=90;bad=x;=3;voltage=1.4E1"), { rpm: 750, coolant: 90, voltage: 14 });
  assert.deepEqual(parseReadings(""), {});
});

test("series: in the phone's order, oldest first, latest value and time", () => {
  const s = readingSeries([
    { at: "2026-12-01T10:01:00Z", readings: "voltage=14.1;rpm=800" },
    { at: "2026-12-01T10:00:00+00:00", readings: "rpm=750;coolant=88" },
    { at: "2026-12-01T10:02:00Z", readings: "rpm=900", deleted_at: "2026-12-02T00:00:00Z" },
  ]);
  assert.deepEqual(s.map((x) => x.key), ["rpm", "coolant", "voltage"]);
  assert.equal(s[0].latest, 800); assert.equal(s[0].count, 2);
  assert.equal(s[0].at, Date.parse("2026-12-01T10:01:00Z"));
});

test("diagnostics summary and the Garage count", () => {
  const codes = [
    { vehicle_id: "a", code: "P0420", cleared_at: null }, { vehicle_id: "a", code: "P0420", cleared_at: "2026-11-01T00:00:00Z" },
    { vehicle_id: "b", code: "P0171", cleared_at: null }, { vehicle_id: "b", code: "P0300", cleared_at: null, deleted_at: "x" },
  ];
  const events = [{ at: "2026-11-01T00:00:00Z" }, { at: "2026-10-01T00:00:00Z" }];
  const s = diagSummary(codes, events);
  assert.deepEqual([s.found, s.open, s.clears, s.lastCleared], [3, 2, 2, "2026-11-01T00:00:00Z"]);
  assert.deepEqual(s.mostFrequent, ["P0420", 2]);
  assert.deepEqual(openByVehicle(codes), { a: 1, b: 1 });
  assert.equal(codesText(1), "1 pending code"); assert.equal(codesText(2), "2 pending codes");
});

test("Frodo's graph gains a Diagnostics system with codes and readings; related parts link dashed", async () => {
  const { extendGraph } = await import("../js/pulse.js");
  const g = { nodes: [{ id: "veh", kind: "vehicle" }, { id: "cmp:catalytic_converter", kind: "component" }], edges: [], guard: { applied: false } };
  assert.equal(extendGraph(g, [], [], "mi"), g);
  const x = extendGraph(g, [{ code: "P0420", first_seen: "2026-01-01", description: "Catalyst", cleared_at: null }],
    [{ at: "2026-01-01T00:00:00Z", readings: "coolant=90" }], "mi");
  const ids = x.nodes.map((n) => n.id);
  assert.ok(ids.includes("sys:Diagnostics") && ids.includes("ref:dtc:P0420") && ids.includes("ref:obd:coolant"));
  assert.equal(x.nodes.find((n) => n.id === "ref:obd:coolant").label, "Coolant 194°F");
  assert.ok(x.edges.some((e) => e.from === "cmp:catalytic_converter" && e.to === "ref:dtc:P0420" && e.dashed));
  assert.equal(x.guard, g.guard);
});

test("manufacturer sensors get their names from the phone's list, and states show as words (D189)", async () => {
  const { addMakerNames, PID, readingText, readingSeries } = await import("../js/pulse.js");
  const tsv = readFileSync(new URL("../obd/names.tsv", import.meta.url), "utf8");
  assert.match(tsv.slice(0, 200), /OBDb.*CC BY-SA 4\.0/);
  const rows = tsv.split("\n").filter((l) => l && !l.startsWith("#")).map((l) => l.split("\t"));
  assert.ok(rows.length > 5000);
  assert.ok(rows.every((r) => r.length === 7 && /^[a-z0-9_]{1,16}$/.test(r[0]) && r[1]));
  const temp = rows.find((r) => r[4] === "temp"), state = rows.find((r) => r[4] === "pick:0=Off|1=On");
  addMakerNames(tsv, new Set([temp[0], state[0], "rpm"]));
  assert.equal(PID.rpm.label, "Engine speed");
  assert.equal(readingText(temp[0], 100, "mi"), "212°F");
  assert.equal(readingText(state[0], 1, "mi"), "On");
  const s = readingSeries([{ at: "2026-01-01T00:00:00Z", readings: `${temp[0]}=90;rpm=800;zz=1` }]);
  assert.deepEqual(s.map((x) => x.label), ["Engine speed", temp[1], "zz"]);
});
