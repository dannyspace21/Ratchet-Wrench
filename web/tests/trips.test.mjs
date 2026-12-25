// Trips out of Pulse's saved snapshots (D191): the same cases as the phone (catalog/trip_tests.json).
process.env.TZ = "America/New_York";   // the weeks are where the owner is; the cases are written for New York
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
const { tripsOf, economy, weeks } = await import("../js/trips.js");
const { readingSeries } = await import("../js/pulse.js");

const T = JSON.parse(readFileSync(new URL("../../catalog/trip_tests.json", import.meta.url), "utf8"));
const snaps = T.snapshots.map(([at, readings]) => ({ at, readings })), trips = tripsOf(snaps);
const near = (a, b, what) => assert.ok(b === null ? a === null : a !== null && Math.abs(a - b) < 0.001, `${what}: ${a} is not ${b}`);

test("snapshots become trips, newest first", () => {
  assert.deepEqual(trips.map((t) => t.start), T.trips.map((t) => Date.parse(t[0])));
  trips.forEach((t, i) => ["minutes", "km", "litres", "idle", "top", "hot", "atf", "charge"].forEach((k, j) => near(t[k], T.trips[i][j + 1], `${T.trips[i][0]} ${k}`)));
});
test("fuel economy in the vehicle's units", () => T.economy.forEach(([km, l, unit, want]) => near(economy(km, l, unit), want, `${km} km, ${l} L`)));
test("trips per week, Monday to Sunday", () => {
  const w = weeks(trips);
  assert.deepEqual(w.map((x) => [x.week, x.trips]), T.weeks.map((x) => [Date.parse(x[0]), x[4]]));
  w.forEach((x, i) => ["km", "litres", "fuelKm"].forEach((k, j) => near(x[k], T.weeks[i][j + 1], k)));
});
test("the trip counters aren't shown as readings", () => assert.ok(!readingSeries(snaps).some((s) => s.key.startsWith("trip_"))));
