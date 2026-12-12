// schedule_grid.test.mjs — the Service Schedule mileage grid, shared with Android and the server
// (catalog/schedule_grid_tests.json).
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { grid, remindNow } from "../js/schedule.js";

const c = JSON.parse(readFileSync(new URL("../../catalog/schedule_grid_tests.json", import.meta.url), "utf8"));

test("columns, hits, next milestone and reminders", () => {
  for (const x of c.cases) {
    const g = grid(x.items, x.unit, x.mileage);
    assert.deepEqual({ ...g, remind: remindNow(g, x.unit, x.mileage) }, x.expect, x.name);
  }
});

test("hand-checked: Honda grid", () => {
  const g = grid(c.cases[1].items, "mi", 64800);
  assert.equal(g.step, 7500);
  assert.equal(g.next, 67500);
  assert.equal(g.cols.at(-1), 120000);
  assert.deepEqual(g.hits.diff, [15000, 45000, 75000, 105000]);   // first at 15,000, then every 30,000
  assert.deepEqual(g.hits.plugs, [105000]);                       // once only
  assert.deepEqual(g.hits.brakefluid, []);                        // time only
});
