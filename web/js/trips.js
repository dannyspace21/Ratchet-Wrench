// trips.js — trips worked out of Pulse's saved snapshots (the phone does the same in Trips.kt; both are checked by catalog/trip_tests.json, so
// change them together).  While it's connected the phone adds the trip so far to every snapshot: trip_km, trip_l (fuel, litres), trip_idle
// (seconds standing with the engine running) and trip_top (km/h), counted every second or so.  Snapshots saved before that only have the
// speed once a minute, so their distance is worked out from it and they have no fuel figure.  Pure functions.
import { parseReadings } from "./pulse.js";

export const TRIP_KEYS = ["trip_km", "trip_l", "trip_idle", "trip_top"];
export const KM_PER_MILE = 1.609344, L_PER_GAL = 3.785411784;
const GAP = 10 * 60000, STEP = 3 * 60000, MIN_KM = 0.3;
const max = (l) => (l.length ? Math.max(...l) : null);
const min = (l) => (l.length ? Math.min(...l) : null);

/** Snapshots → trips, newest first: { start, end, minutes, km, litres, idle (min), top, hot, atf, charge, points: [[ms, readings]…] }; null = not known. */
export function tripsOf(snapshots) {
  const rows = (snapshots || []).filter((s) => !s.deleted_at && Number.isFinite(Date.parse(s.at))).map((s) => [Date.parse(s.at), parseReadings(s.readings)])
    .filter(([, r]) => (r.rpm ?? 0) > 400 || (r.speed ?? 0) > 0).sort((a, b) => a[0] - b[0]);
  const groups = [];
  for (const p of rows) {
    const g = groups[groups.length - 1], last = g && g[g.length - 1];
    if (!last || p[0] - last[0] > GAP || (p[1].trip_km !== undefined && last[1].trip_km !== undefined && p[1].trip_km < last[1].trip_km)) groups.push([p]);
    else g.push(p);
  }
  return groups.map(trip).filter((t) => t.km >= MIN_KM).reverse();
}

function trip(points) {
  const of = (k, l = points) => l.map((p) => p[1][k]).filter((v) => v !== undefined), last = (k) => of(k).pop() ?? null;
  const start = points[0][0], end = points[points.length - 1][0];
  let km = last("trip_km"), idle = last("trip_idle");
  if (km === null) {
    km = 0;
    for (let i = 1; i < points.length; i++) {
      const dt = points[i][0] - points[i - 1][0];
      if (dt <= STEP) km += ((points[i - 1][1].speed ?? 0) + (points[i][1].speed ?? 0)) / 2 * dt / 3600000;
    }
  }
  const running = points.filter((p) => (p[1].rpm ?? 0) > 400);
  return { start, end, minutes: Math.max(1, Math.round((end - start) / 60000)), km, litres: last("trip_l"), idle: idle === null ? null : Math.round(idle / 60),
    top: last("trip_top") ?? max(of("speed")), hot: max(of("coolant")), atf: max(of("atf_pan")), charge: min(of("voltage", running)), points };
}

/** Miles per gallon, or litres per 100 km for a vehicle kept in km; null without a fuel figure. */
export function economy(km, litres, unit) {
  if (!(litres > 0) || !(km > 0)) return null;
  return unit === "mi" ? (km / KM_PER_MILE) / (litres / L_PER_GAL) : litres / km * 100;
}
export const economyUnit = (unit) => (unit === "mi" ? "mpg" : "L/100 km");

/** Trips per week (Monday to Sunday, local time), oldest first: [{ week: ms of Monday, km, litres, fuelKm, trips }]; fuelKm = distance of the trips that have a fuel figure. */
export function weeks(trips) {
  const by = new Map();
  for (const t of trips) {
    const d = new Date(t.start); d.setHours(0, 0, 0, 0); d.setDate(d.getDate() - (d.getDay() + 6) % 7);
    const w = by.get(d.getTime()) || { week: d.getTime(), km: 0, litres: 0, fuelKm: 0, trips: 0 };
    w.km += t.km; w.trips += 1;
    if (t.litres > 0) { w.litres += t.litres; w.fuelKm += t.km; }
    by.set(w.week, w);
  }
  return [...by.values()].sort((a, b) => a.week - b.week);
}
