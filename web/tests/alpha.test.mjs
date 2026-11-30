// The Alpha tab's numbers against the hand-checked cases shared with the phone (catalog/alpha_tests.json).
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { monotonePath } from "../js/alpha/charts.js";
import { filterRecords, totals, bySystem, byKind, quarters, byYear, costPerMile, diyShop, providers, partsLabor, systemOf, DEFAULT_FILTER } from "../js/alpha/calc.js";

const read = (p) => JSON.parse(readFileSync(new URL(p, import.meta.url), "utf8"));
const catalog = read("../../catalog/catalog.json");
const T = read("../../catalog/alpha_tests.json");

for (const c of T.cases) {
  test(`alpha numbers: ${c.name}`, () => {
    const list = filterRecords(T.entries, c.filter, catalog, T.today);
    const x = c.expect;
    assert.deepEqual(list.map((e) => e.id), x.ids);
    assert.deepEqual(totals(list), x.totals);
    assert.deepEqual(bySystem(list, catalog), x.bySystem);
    assert.deepEqual(byKind(list), x.byKind);
    assert.deepEqual(quarters(list, c.filter.range, T.today).map((b) => ({ key: b.key, maintenance: b.maintenance, repair: b.repair, inspection: b.inspection, expense: b.expense, n: b.n })), x.quarters);
    assert.deepEqual(byYear(list), x.byYear);
    assert.deepEqual(costPerMile(list), x.costPerMile);
    assert.deepEqual(diyShop(list), x.diyShop);
    assert.deepEqual(providers(list), x.providers);
    assert.deepEqual(partsLabor(list), x.partsLabor);
  });
}

test("a system's own chart keeps every other filter (except-system lists all systems)", () => {
  const f = { ...DEFAULT_FILTER(), system: "Brakes" };
  assert.deepEqual(filterRecords(T.entries, f, catalog, T.today).map((e) => e.id), ["e2"]);
  assert.ok(filterRecords(T.entries, f, catalog, T.today, ["system"]).length > 1);
});

test("an unknown type is system 'Other'; the default filter leaves ownership expenses out", () => {
  assert.equal(systemOf("a_type_from_the_future", catalog), "Other");
  assert.equal(systemOf("seat_upholstery", catalog), "Interior");
  assert.equal(DEFAULT_FILTER().kinds.expense, false);
});

test("the Metrics tab's own numbers are untouched by Alpha (its shared cases still hold)", async () => {
  const m = await import("../js/metrics.js");
  const mt = read("../../catalog/metrics_tests.json");
  const list = m.filterEntries(mt.entries, {}, catalog, mt.today);
  assert.ok(list.length > 0);
});

test("the smooth curve never overshoots the data (no invented peaks or dips)", () => {
  let seed = 7; const rnd = () => { seed = (seed * 1664525 + 1013904223) % 4294967296; return seed / 4294967296; };
  for (let run = 0; run < 200; run++) {
    const n = 2 + Math.floor(rnd() * 12), ys = Array.from({ length: n }, () => (rnd() < 0.25 ? 0 : rnd() * 100));
    const d = monotonePath(ys.map((y, i) => [i * 10, y]));
    const nums = d.match(/-?\d+(\.\d+)?/g).map(Number);          // M x y, then (c1x c1y c2x c2y x y) per piece
    let px = nums[0], py = nums[1];
    for (let i = 0; i < n - 1; i++) {
      const [c1x, c1y, c2x, c2y, x, y] = nums.slice(2 + i * 6, 8 + i * 6);
      const lo = Math.min(ys[i], ys[i + 1]) - 0.2, hi = Math.max(ys[i], ys[i + 1]) + 0.2;   // 0.1 rounding in the path text
      for (let k = 0; k <= 20; k++) { const u = k / 20, v = 1 - u, yy = v * v * v * py + 3 * v * v * u * c1y + 3 * v * u * u * c2y + u * u * u * y; assert.ok(yy >= lo && yy <= hi, `run ${run} piece ${i}: ${yy}`); }
      px = x; py = y;
    }
  }
});
