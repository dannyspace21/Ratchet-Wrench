// schedule.test.mjs — Service Schedule rules, shared with Android (catalog/schedule_tests.json).
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { applies, pairsString, parsePairs, questions, slug, suggest, view } from "../js/schedule.js";

const c = JSON.parse(readFileSync(new URL("../../catalog/schedule_tests.json", import.meta.url), "utf8"));

test("which lines show, when each is due, in order", () => {
  for (const x of c.cases) {
    const got = view(x).map((r) => ({ id: r.item.id, state: r.due.state, due_d: r.due.due_d, due_date: r.due.due_date,
      left_d: r.due.left_d, check: r.check, last: r.due.last ? r.due.last.date : null }));
    assert.deepEqual(got, x.expect, x.name);
  }
});

test("questions the lines depend on", () => {
  for (const x of c.cases) assert.deepEqual(questions(x.items, x.settings), x.questions, x.name);
});

test("hand-checked values", () => {
  const rows = Object.fromEntries(view(c.cases[0]).map((r) => [r.item.id, r]));
  // Coolant: first at 6 years / 100,000 mi from a new purchase in March 2017, never recorded.
  assert.equal(rows.coolant.due.due_date, "2023-03-01");
  assert.equal(rows.coolant.due.state, "overdue");
  // Cabin filter every 20,000 mi from the latest record (26,000 mi), not the older one.
  assert.equal(rows.cabin.due.due_d, 46000);
  // 10,000 km on a vehicle counted in miles.
  assert.equal(rows.oil_filter_km.due.due_d, 40000 + 6214);
  // Not shown: another drivetrain, another market, a condition that isn't on, pending, doesn't apply.
  for (const id of ["awd_diff", "other_oil", "towing_plugs", "pending", "not_applicable"]) assert.ok(!rows[id], id);
});

test("helpers", () => {
  assert.deepEqual(parsePairs("drivetrain=awd;tires=same_size"), { drivetrain: "awd", tires: "same_size" });
  assert.equal(pairsString({ tires: "same_size", drivetrain: "awd", x: "" }), "drivetrain=awd;tires=same_size");
  assert.equal(slug("Except European and GCC country models"), "except_european_and_gcc_country_models");
  assert.deepEqual(applies({ review: "accepted", duty: "special", applies: "" }, "severe", {}), { show: false, check: false });
  assert.deepEqual(applies({ review: "accepted", duty: "special", applies: "" }, "towing", {}), { show: true, check: false });
  assert.equal(suggest("drivetrain", { drive_type: "AWD" }), "awd");
  assert.equal(suggest("drivetrain", { drive_type: "4WD/4-Wheel Drive/4x4" }), "4wd");
  assert.equal(suggest("drivetrain", { drive_type: "RWD/Rear-Wheel Drive" }), "2wd");
  assert.equal(suggest("tires", { tire_size_front: "235/40R19", tire_size_rear: "265/35R19" }), "different");
});
