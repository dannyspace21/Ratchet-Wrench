// health.js — what Pulse's saved readings say about a part (D190).  The same rules as the phone (HealthSigns.kt); both are checked by
// catalog/health_tests.json, so change them together.  Pure functions.  Used by Frodo's knowledge graph (Sauron's test area).
import { parseReadings, readingText } from "./pulse.js";

export const WINDOW_DAYS = 14, MIN_READINGS = 10;
const DAY = 86400000;
const running = (v) => (v.rpm ?? 0) > 400;
const warm = (v) => running(v) && (v.coolant ?? 0) >= 70;
// a steady cruise: off the pedal, or flat out, the exhaust changes and the sensor after the catalyst rightly follows it
const cruise = (v) => warm(v) && (v.speed ?? 0) >= 40 && (v.load ?? 0) >= 15 && (v.load ?? 0) <= 70;
const FUEL = ["air_filter", "fuel_filter", "fuel_system_cleaning"];

/** key, label, reading, parts (likeliest first), healthy range (null = no limit), peak (the high end counts, not the average), step (smaller changes aren't told), use, swing (how far the readings spread counts). */
export const RULES = [
  ["trim1", "Long fuel trim", "ltft1", FUEL, -10, 10, false, 3, warm],
  ["trim2", "Long fuel trim, bank 2", "ltft2", FUEL, -10, 10, false, 3, warm],
  ["rest", "Battery, engine off", "voltage", ["battery"], 12.2, null, false, 0.2, (v) => v.rpm !== undefined && v.rpm < 1],
  ["charge", "Charging", "voltage", ["alternator", "battery"], 13, 15, false, 0.3, running],
  ["hot", "Hottest coolant", "coolant", ["coolant", "thermostat", "radiator", "water_pump"], null, 110, true, 5, running],
  ["warm", "Coolant once warmed up", "coolant", ["thermostat"], 75, null, false, 5, (v) => running(v) && (v.runtime ?? 0) >= 900],
  ["atf", "Hottest transmission fluid", "atf_pan", ["transmission_fluid"], null, 107, true, 5, () => true],
  ["oil", "Hottest engine oil", "oil", ["oil_change"], null, 130, true, 5, () => true],
  ["rear1", "Rear O2 sensor swing", "o2b1s2_v", ["catalytic_converter", "exhaust"], null, 0.45, false, 0.15, cruise, true],
  ["rear2", "Rear O2 sensor swing, bank 2", "o2b2s2_v", ["catalytic_converter", "exhaust"], null, 0.45, false, 0.15, cruise, true],
].map(([key, label, reading, parts, low, high, peak, step, use, swing]) => ({ key, label, reading, parts, low, high, peak, step, use, swing: !!swing }));

export const healthy = (r, v) => (r.low === null || v >= r.low) && (r.high === null || v <= r.high);

/** Saved snapshots → { rule key: [[ms, value]…] }, oldest first. */
export function healthPoints(snapshots) {
  const out = {};
  for (const s of snapshots || []) {
    const at = Date.parse(s.at);
    if (s.deleted_at || !Number.isFinite(at)) continue;
    const v = parseReadings(s.readings);
    for (const r of RULES) if (v[r.reading] !== undefined && r.use(v)) (out[r.key] ||= []).push([at, v[r.reading]]);
  }
  for (const l of Object.values(out)) l.sort((a, b) => a[0] - b[0]);
  return out;
}

function sum(r, l, least = MIN_READINGS) {
  if (l.length < least) return null;
  if (r.swing) { const s = l.map((p) => p[1]).sort((a, b) => a - b); return s[Math.floor(0.9 * (l.length - 1))] - s[Math.floor(0.1 * (l.length - 1))]; }
  if (r.peak) return l.map((p) => p[1]).sort((a, b) => a - b)[Math.floor(0.95 * (l.length - 1))];
  return l.reduce((a, p) => a + p[1], 0) / l.length;
}
const newest = (l) => (l.length ? l.filter((p) => p[0] > l[l.length - 1][0] - WINDOW_DAYS * DAY) : []);

/** The sign week by week, oldest first, for its graph.  A week with almost nothing is left out. */
export function healthWeekly(r, points) {
  const by = new Map();
  for (const p of points || []) { const w = Math.floor((p[0] - 4 * DAY) / (7 * DAY)); if (!by.has(w)) by.set(w, []); by.get(w).push(p); }
  return [...by.entries()].sort((a, b) => a[0] - b[0]).map(([, l]) => [Math.trunc(l.reduce((a, p) => a + p[0] / l.length, 0)), sum(r, l, 3)]).filter((x) => x[1] !== null);
}

/** How each sign is now: [{ rule, value, count, healthy }]. */
export function healthNow(points) {
  return RULES.flatMap((rule) => {
    const l = newest(points[rule.key] || []), value = sum(rule, l);
    return value === null ? [] : [{ rule, value, count: l.length, healthy: healthy(rule, value) }];
  });
}

/** What changed at each service of a part: services = [[id, start of that day in ms]…] → { id: [{ rule, before, after }] }.  See HealthSigns.changes. */
export function healthChanges(part, services, points) {
  const days = [...new Set(services.map((s) => s[1]))].sort((a, b) => a - b), out = {};
  for (const [id, day] of services) {
    const prev = days.filter((d) => d < day).pop(), previous = prev === undefined ? -Infinity : prev + DAY;
    const next = days.find((d) => d > day) ?? Infinity;
    const list = RULES.filter((r) => r.parts.includes(part)).flatMap((rule) => {
      const l = points[rule.key] || [];
      const before = sum(rule, l.filter((p) => p[0] < day && p[0] >= Math.max(previous, day - WINDOW_DAYS * DAY)));
      const after = sum(rule, newest(l.filter((p) => p[0] >= day + DAY && p[0] < next)));
      return before === null || after === null || Math.abs(after - before) < rule.step ? [] : [{ rule, before, after }];
    });
    if (list.length) out[id] = list;
  }
  return out;
}

export const healthText = (r, v, unit) => readingText(r.reading, v, unit);
export function healthRange(r, unit) {
  const t = (v) => healthText(r, v, unit);
  return "healthy " + (r.low === null ? `below ${t(r.high)}` : r.high === null ? `above ${t(r.low)}` : `from ${t(r.low)} to ${t(r.high)}`);
}
