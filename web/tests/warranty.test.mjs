// warranty.test.mjs — warranty status, shared with Android (catalog/warranty_tests.json).
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { status, termText } from "../js/warranty.js";

const c = JSON.parse(readFileSync(new URL("../../catalog/warranty_tests.json", import.meta.url), "utf8"));

test("how much of each coverage is left", () => {
  for (const x of c.status) {
    const got = status(x.item, x.ctx);
    const want = x.expect;
    assert.equal(got.state, want.state, JSON.stringify(x));
    assert.equal(got.ends_date, want.ends_date);
    assert.equal(got.ends_d, want.ends_d);
    assert.equal(got.ended_by, want.ended_by);
    assert.equal(got.needs_date, want.needs_date, JSON.stringify(x));
    assert.equal(got.near, want.near, JSON.stringify(x));
    if (want.left == null) assert.equal(got.left, null);
    else assert.ok(Math.abs(got.left - want.left) <= 0.001, `${got.left} vs ${want.left}`);
  }
});

test("terms in words", () => {
  assert.equal(termText({ months: 60, distance: 60000, unit: "mi" }), "5 years / 60,000 mi");
  assert.equal(termText({ months: 180, distance: null }), "15 years, any miles");
  assert.equal(termText({ months: 18, distance: 30000, unit: "km" }), "18 months / 30,000 km");
});
