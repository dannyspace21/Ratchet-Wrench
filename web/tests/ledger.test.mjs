// Ledger (issue #99): filters, sorting, totals that equal the rows, and the CSV.
import test from "node:test";
import assert from "node:assert/strict";
import { ledgerRows, sortRows, ledgerTotals, ledgerYears, ledgerCsv } from "../js/ledger.js";

const E = [
  { id: "1", vehicle_id: "a", kind: "repair", type_key: "custom", custom_type: "Water pump", date: "2026-12-03", mileage: 117950, performed_by: "shop", shop_name: "", parts_cost_cents: 31240, labor_cost_cents: 28000, cost_cents: 59240 },
  { id: "2", vehicle_id: "b", kind: "maintenance", type_key: "oil_change", date: "2026-11-20", mileage: 61010, performed_by: "diy", parts_cost_cents: null, cost_cents: 6240, minutes: 38 },
  { id: "3", vehicle_id: "b", kind: "maintenance", type_key: "tire_rotation", date: "2026-10-25", mileage: 47950, performed_by: "diy", cost_cents: null },
  { id: "4", vehicle_id: "a", kind: "expense", type_key: "registration", date: "2025-02-02", cost_cents: 14800 },
  { id: "5", vehicle_id: "a", kind: "maintenance", type_key: "oil_change", date: "2026-01-01", cost_cents: 100, deleted_at: "2026-01-02T00:00:00Z" },
];
const ctx = { label: { oil_change: "Oil change", tire_rotation: "Tire rotation", registration: "Registration" }, partsByEntry: { 1: [{ part_number: "16100-09442" }] },
  vehicleName: (id) => ({ a: "Tacoma", b: "IS" })[id] };

test("filters by vehicle, year, kind and search; deleted records never show", () => {
  assert.deepEqual(ledgerRows(E, {}, ctx).map((r) => r.id), ["1", "2", "3", "4"]);
  assert.deepEqual(ledgerRows(E, { vehicle: "a" }, ctx).map((r) => r.id), ["1", "4"]);
  assert.deepEqual(ledgerRows(E, { year: "2026" }, ctx).map((r) => r.id), ["1", "2", "3"]);
  assert.deepEqual(ledgerRows(E, { kind: "repair" }, ctx).map((r) => r.id), ["1"]);
  assert.deepEqual(ledgerRows(E, { q: "09442" }, ctx).map((r) => r.id), ["1"]);
  assert.deepEqual(ledgerRows(E, { q: "oil" }, ctx).map((r) => r.id), ["2"]);
  const r = ledgerRows(E, {}, ctx);
  assert.equal(r[0].where, "Shop"); assert.equal(r[1].where, "DIY"); assert.equal(r[3].where, "");
});

test("totals equal the rows; no cost entered is not $0.00", () => {
  const t = ledgerTotals(ledgerRows(E, { year: "2026" }, ctx));
  assert.deepEqual(t, { count: 3, total: 65480, parts: 31240, labor: 28000, maintenance: 6240, repair: 59240, noCost: 1 });
});

test("sorting by any column, ties newest first", () => {
  const r = ledgerRows(E, {}, ctx);
  assert.deepEqual(sortRows(r, "total", "desc").map((x) => x.id), ["1", "4", "2", "3"]);
  assert.deepEqual(sortRows(r, "date", "asc").map((x) => x.id), ["4", "3", "2", "1"]);
  assert.deepEqual(sortRows(r, "vehicle", "asc").map((x) => x.id), ["2", "3", "1", "4"]);
});

test("years and CSV", () => {
  assert.deepEqual(ledgerYears(E), ["2026", "2025"]);
  const csv = ledgerCsv(ledgerRows(E, { vehicle: "a" }, ctx)).split("\n");
  assert.equal(csv[0], "Date,Vehicle,Type,Job,Mileage,Where,Part numbers,Parts,Labor,Total,Minutes");
  assert.equal(csv[1], "2026-12-03,Tacoma,repair,Water pump,117950,Shop,16100-09442,312.40,280.00,592.40,");
  assert.equal(csv[2], "2025-02-02,Tacoma,expense,Registration,,,,,,148.00,");
  assert.equal(ledgerCsv([{ ...ledgerRows(E, {}, ctx)[0], job: 'Pump, "big"' }]).split("\n")[1].split(",")[3], '"Pump');
});
