// Alpha phase 3a: the same hand-checked cases the phone runs (catalog/alpha_phase3_tests.json, made by an independent Python reference).
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { filterRecords } from "../js/alpha/calc.js";
import { partsView, normPart } from "../js/alpha/calc3.js";

const here = new URL("../../catalog/", import.meta.url);
const catalog = JSON.parse(readFileSync(new URL("catalog.json", here), "utf8"));
const doc = JSON.parse(readFileSync(new URL("alpha_phase3_tests.json", here), "utf8"));

for (const c of doc.cases) {
  test(`phase 3a: ${c.name}`, () => {
    const f = { range: c.filter.range, kinds: c.filter.kinds, system: c.filter.system, by: "all" };
    const list = filterRecords(doc.entries, f, catalog, doc.today);
    assert.deepEqual(list.map((e) => e.id).sort(), c.expect.ids);
    assert.deepEqual(partsView(list, doc.entry_parts, doc.saved_parts, doc.specs, catalog, f.system), c.expect.parts);
  });
}

test("a saved number or a spec is never reported as installed", () => {
  const c = doc.cases[0];
  const f = { range: "all", kinds: c.filter.kinds, system: "", by: "all" };
  const view = partsView(filterRecords(doc.entries, f, catalog, doc.today), doc.entry_parts, doc.saved_parts, doc.specs, catalog, "");
  const installedIds = new Set(doc.entry_parts.map((p) => p.id));
  for (const row of view.rows) {
    for (const r of row.reference) assert.ok(!installedIds.has(r.id), "a reference row must never carry an installed part's id");
    for (const i of row.installed) assert.ok(installedIds.has(i.id));
  }
  // a component that has only a saved part or a spec is level 3, not 1
  assert.equal(view.rows.find((r) => r.key === "oil_filter").level, 3);
});

test("part numbers compare ignoring spaces, dashes and case", () => {
  assert.equal(normPart("17801-31120"), normPart("17801 31120"));
  assert.equal(normPart("h6 agm"), normPart("H6-AGM"));
  assert.notEqual(normPart("49000"), normPart("49001"));
});
