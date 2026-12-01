// Ownership Cost Analysis (issue #17): the figures against the hand-checked cases the phone runs too (catalog/alpha_phase5_tests.json,
// made by an independent Python reference), plus the data-integrity promises: unknown is never zero, nothing breaks without purchase info.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { ownership, REASONS } from "../js/alpha/calc5.js";

const doc = JSON.parse(readFileSync(new URL("../../catalog/alpha_phase5_tests.json", import.meta.url), "utf8"));

for (const c of doc.cases) test(`ownership: ${c.name}`, () => assert.deepEqual(ownership(c.vehicle, c.entries, doc.today), c.expect));

const byName = (n) => doc.cases.find((c) => c.name.startsWith(n));

test("an unknown price is never treated as zero", () => {
  const r = ownership(byName("no purchase information").vehicle, byName("no purchase information").entries, doc.today);
  assert.equal(r.price, null); assert.equal(r.total, null); assert.equal(r.ratio_bp, null); assert.equal(r.annual, null);
  assert.ok(r.recorded_spend > 0, "what was recorded is still worked out");
});
test("a price of zero (a gift) is a real price: total works, the ratio says why it can't", () => {
  const r = ownership(byName("a gift").vehicle, byName("a gift").entries, doc.today);
  assert.equal(r.total, r.recorded_spend); assert.equal(r.ratio_bp, null); assert.equal(r.ratio_reason, "price_zero");
});
test("every reason code has words", () => {
  const codes = new Set();
  for (const c of doc.cases) for (const k of ["ratio_reason", "days_reason", "annual_reason", "miles_reason"]) if (c.expect[k]) codes.add(c.expect[k]);
  for (const code of codes) assert.ok(REASONS[code], `no words for ${code}`);
});
test("editing a record never changes the purchase information", () => {
  const c = byName("everything entered"), v = JSON.stringify(c.vehicle);
  ownership(c.vehicle, c.entries.map((e) => ({ ...e, cost_cents: (e.cost_cents ?? 0) + 100 })), doc.today);
  assert.equal(JSON.stringify(c.vehicle), v);
});
test("two vehicles are worked out independently", () => {
  const a = byName("everything entered"), b = byName("no purchase information");
  const ra = ownership(a.vehicle, a.entries, doc.today), rb = ownership(b.vehicle, b.entries, doc.today);
  assert.notEqual(ra.total, rb.total); assert.deepEqual(ownership(a.vehicle, a.entries, doc.today), ra);
});
