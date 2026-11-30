// Alpha phase 2: the same hand-checked cases the phone runs (catalog/alpha_phase2_tests.json, made by an independent Python reference).
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { filterRecords } from "../js/alpha/calc.js";
import { components, recurring, timeline, addMonths, monthsTenths, daysBetween } from "../js/alpha/calc2.js";

const here = new URL("../../catalog/", import.meta.url);
const catalog = JSON.parse(readFileSync(new URL("catalog.json", here), "utf8"));
const doc = JSON.parse(readFileSync(new URL("alpha_phase2_tests.json", here), "utf8"));

for (const c of doc.cases) {
  test(`phase 2: ${c.name}`, () => {
    const f = { range: c.filter.range, kinds: c.filter.kinds, system: "", by: "all" };
    const list = filterRecords(doc.entries, f, catalog, doc.today);
    assert.deepEqual(list.map((e) => e.id).sort(), c.expect.ids);
    assert.deepEqual(components(list, doc.reminders, catalog), c.expect.components);
    assert.deepEqual(recurring(list, catalog, c.window), c.expect.recurring);
    assert.deepEqual(timeline(list, catalog, f.range, doc.today), c.expect.timeline);
  });
}

test("calendar months: end of month is clamped, and exactly 12 months is inclusive", () => {
  assert.equal(addMonths("2024-01-31", 1), "2024-02-29");
  assert.equal(addMonths("2023-01-31", 1), "2023-02-28");
  assert.equal(addMonths("2024-03-01", 12), "2025-03-01");
  assert.equal(addMonths("2024-11-15", 3), "2025-02-15");
  assert.equal(addMonths("2024-01-15", -12), "2023-01-15");
});

test("months in tenths use 30.4375 days a month, rounded half up", () => {
  assert.equal(daysBetween("2024-01-01", "2024-01-02"), 1);
  assert.equal(monthsTenths("2023-01-10", "2023-07-05"), 58);   // 176 days
  assert.equal(monthsTenths("2024-01-01", "2024-01-01"), 0);
});
