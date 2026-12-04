import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { DEFAULT_QUICK, nextTotal, resolveQuick, totalDisagrees } from "../js/entry-details.js";

const cases = JSON.parse(readFileSync(new URL("../../catalog/quick_log_tests.json", import.meta.url)));

test("the automatic total follows the lines unless it was typed by hand", () => {
  for (const c of cases.next_total) assert.deepEqual(nextTotal(c.total, c.auto, c.sum), c.result, JSON.stringify(c));
});
test("a total that disagrees with the lines is flagged", () => {
  for (const c of cases.disagrees) assert.equal(totalDisagrees(c.total, c.sum), c.result, JSON.stringify(c));
});
test("the Quick Log row keeps the owner's order, drops invalid types and falls back to the defaults", () => {
  assert.deepEqual(DEFAULT_QUICK, cases.default);
  for (const c of cases.resolve) assert.deepEqual(resolveQuick(c.saved, c.valid), c.result, JSON.stringify(c));
});
