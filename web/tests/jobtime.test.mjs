// Service Board and job time (D143): the same cases as the phone (catalog/job_time_tests.json).
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { durText, joinMinutes, splitMinutes, clockText, timerMinutes, diyTime, boardColumns, minutesByMonth, averages, usualMinutes, trends, stoppedStatus, jobItems } from "../js/jobtime.js";

const T = JSON.parse(readFileSync(new URL("../../catalog/job_time_tests.json", import.meta.url), "utf8"));

for (const c of T.duration) test(`duration ${c.minutes}`, () => assert.equal(durText(c.minutes), c.text));
for (const c of T.join) test(`join ${c.h} h ${c.m} min`, () => assert.equal(joinMinutes(c.h, c.m), c.minutes));
for (const c of T.clock) test(`clock ${c.text}`, () => {
  assert.equal(clockText(c.started, Date.parse(c.now)), c.text);
  assert.equal(timerMinutes(c.started, Date.parse(c.now)), c.minutes);
});
for (const c of T.diy) test(`DIY time: ${c.name}`, () => {
  const r = diyTime(c.entries, c.rate_cents);
  assert.deepEqual([r.jobs, r.minutes, r.partsCents, r.savedCents, r.shopCents], [c.jobs, c.minutes, c.parts_cents, c.saved_cents, c.shop_cents]);
});
for (const c of T.board) test(`board: ${c.name}`, () => {
  const b = boardColumns({ jobs: c.jobs, reminders: c.reminders, recalls: c.recalls, now: Date.parse(c.now) });
  for (const col of ["up", "parts", "in_progress", "done"]) assert.deepEqual(b[col].map((x) => x.key), c[col], col);
});

test("hours and minutes boxes round-trip", () => {
  assert.deepEqual(splitMinutes(125), { h: 2, m: 5 });
  assert.deepEqual(splitMinutes(null), { h: "", m: "" });
});

test("month bars, averages, usual time and getting faster", () => {
  const e = [
    { vehicle_id: "v", type_key: "oil_change", performed_by: "diy", minutes: 52, date: "2025-03-01" },
    { vehicle_id: "v", type_key: "oil_change", performed_by: "diy", minutes: 41, date: "2025-10-01" },
    { vehicle_id: "v", type_key: "oil_change", performed_by: "diy", minutes: 35, date: "2026-10-25" },
    { vehicle_id: "v", type_key: "custom", custom_type: "Wipers", performed_by: "diy", minutes: 6, date: "2026-01-09" },
    { vehicle_id: "v", type_key: "brakes_front", performed_by: "shop", minutes: 90, date: "2026-09-12" },
  ];
  const label = { oil_change: "Oil change" };
  assert.deepEqual(minutesByMonth(e, 2026), [6, 0, 0, 0, 0, 0, 0, 0, 0, 35, 0, 0]);
  assert.deepEqual(averages(e, label)[0], { name: "Oil change", avg: 43, count: 3 });
  assert.equal(usualMinutes(e, "v", "oil_change", "", label), 43);
  assert.equal(usualMinutes(e, "v", "custom", "Wipers", label), 6);
  assert.equal(usualMinutes(e, "other", "oil_change", "", label), null);
  assert.deepEqual(trends(e, label).map((t) => [t.name, t.change]), [["Oil change", -17]]);
});

test("a stopped job goes back to Get parts only while something is still to buy", () => {
  assert.equal(stoppedStatus([{ purchased: true }]), "up");
  assert.equal(stoppedStatus([{ purchased: false }]), "parts");
  const job = { id: "j", reminder_id: "r" };
  const items = [{ id: 1, job_id: "j" }, { id: 2, reminder_id: "r" }, { id: 3, reminder_id: "r", job_id: "other" }, { id: 4, job_id: "j", deleted_at: "x" }];
  assert.deepEqual(jobItems(job, items).map((i) => i.id), [1, 2]);
});
