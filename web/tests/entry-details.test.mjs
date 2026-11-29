// An entry's cost breakdown and installed parts are written the same way on the web, the phone and in the PDF report.
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { breakdownLine, partLine, partsTotal, sumCents } from "../js/entry-details.js";

const cases = JSON.parse(readFileSync(new URL("../../catalog/entry_detail_tests.json", import.meta.url), "utf8"));
// The reports write amounts as "$1,234.56" (USD) or "CAD 45.00" (any other currency).
const fmtFor = (cur) => (c) => `${cur === "USD" ? "$" : cur + " "}${(c / 100).toLocaleString("en-US", { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;

test("breakdown lines match the shared cases", () => {
  for (const c of cases.breakdown) assert.equal(breakdownLine(c.parts, c.labor, c.other, fmtFor(c.currency)), c.line);
});

test("part lines match the shared cases", () => {
  for (const c of cases.parts) {
    assert.equal(partLine({ name: c.name, brand: c.brand, part_number: c.part_number, origin: c.origin, quantity: c.quantity, unit_cost_cents: c.unit }, fmtFor(c.currency)), c.line);
  }
});

test("sums: nothing itemized is null, never zero", () => {
  assert.equal(sumCents(null, null, null), null);
  assert.equal(sumCents(null, undefined), null);
  assert.equal(sumCents(0, null), 0);
  assert.equal(sumCents(4500, 12000, null), 16500);
  assert.equal(partsTotal([]), null);
  assert.equal(partsTotal([{ quantity: 2, unit_cost_cents: 4500 }, { quantity: 1, unit_cost_cents: 350 }, { quantity: 3 }]), 9350);
});
