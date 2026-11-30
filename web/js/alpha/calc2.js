// alpha/calc2.js — Alpha phase 2 (issue #16): maintenance intelligence, component analytics, recurring repairs.  Pure functions, tested
// against catalog/alpha_phase2_tests.json (made by an independent Python reference); the phone (AlphaCalc2.kt) must give the same answers.
//
// Rules (everything is a whole number; months are TENTHS, so 6.5 months is 65):
//   * Component = the record's type; a "custom" record is its own exact typed name (trimmed, case kept, never merged with another).
//   * Records of one component are ordered by date, then mileage (none = 0), then id.
//   * A gap sits between two consecutive records.  Miles need both mileages.  A gap that goes DOWN is a typo: it stays in the list,
//     flagged, and is left out of every figure.  Months = days * 16 / 487 (30.4375 days a month), rounded to a tenth, half up.
//   * The typical gap is the median; with an even count the middle two are averaged, half up.
//   * Reminder compare needs exactly one enabled reminder with an interval; miles and months are compared separately:
//     more than 10% over = "long", more than 10% under = "early", otherwise "on".
//   * Lifetime is shown only for wear items (catalog.wear_items); everything else is "time between records".
//   * Frequency is records per year and per 10,000 miles over the whole filtered history, so every row uses the same span.
//   * A recurring repair: a Repair-kind record of a component followed by another of it within the window, in calendar months OR miles
//     (inclusive; whichever comes first).  Miles need both mileages and must not go down.
// Nothing here touches the Metrics tab.

import { knownKind } from "../kinds.js";
import { cutoff } from "../metrics.js";
import { systemOf } from "./calc.js";

/** Half-up rounding of the fraction num/den for whole numbers (half away from zero for negatives). */
function halfUp(num, den) {
  const s = (num < 0) !== (den < 0) ? -1 : 1;
  const n = Math.abs(num), d = Math.abs(den);
  return s * Math.floor((2 * n + d) / (2 * d));
}

const DAY = 86400000;
function dayNumber(iso) { return Math.round(Date.UTC(+iso.slice(0, 4), +iso.slice(5, 7) - 1, +iso.slice(8, 10)) / DAY); }
export function daysBetween(a, b) { return dayNumber(b) - dayNumber(a); }
export function monthsTenths(a, b) { return halfUp(daysBetween(a, b) * 160, 487); }

/** The date `m` calendar months later (the day is kept, or clamped to the month's last day). */
export function addMonths(iso, m) {
  const t = +iso.slice(0, 4) * 12 + (+iso.slice(5, 7) - 1) + m;
  const y = Math.floor(t / 12), mo = t - y * 12 + 1;
  const last = new Date(Date.UTC(y, mo, 0)).getUTCDate();
  const d = Math.min(+iso.slice(8, 10), last);
  return `${String(y).padStart(4, "0")}-${String(mo).padStart(2, "0")}-${String(d).padStart(2, "0")}`;
}

function median(vals) {
  const v = vals.slice().sort((a, b) => a - b);
  const n = v.length;
  if (!n) return null;
  return n % 2 ? v[(n - 1) / 2] : halfUp(v[n / 2 - 1] + v[n / 2], 2);
}

const compare = (a, b) => (a < b ? -1 : a > b ? 1 : 0);   // plain code-point order, the same on the phone

export function componentKey(e) {
  return e.type_key === "custom" ? "custom:" + (e.custom_type || "").trim() : e.type_key;
}
export function componentLabel(e, catalog) {
  if (e.type_key === "custom") return (e.custom_type || "").trim() || "Custom / other";
  return catalog.types.find((t) => t.key === e.type_key)?.label || e.type_key;
}
const order = (a, b) => compare(a.date, b.date) || compare(a.mileage ?? 0, b.mileage ?? 0) || compare(a.id, b.id);

/** One row per component found in `list`, plus the history span used for frequencies. */
export function components(list, reminders, catalog) {
  const wear = new Set(catalog.wear_items || []);
  let spanDays = null;
  if (list.length) {
    const ds = list.map((e) => e.date);
    spanDays = daysBetween(ds.reduce((a, b) => (a < b ? a : b)), ds.reduce((a, b) => (a > b ? a : b)));
  }
  const miles = list.filter((e) => e.mileage != null).map((e) => e.mileage);
  const spanMiles = miles.length >= 2 ? Math.max(...miles) - Math.min(...miles) : null;
  const groups = new Map();
  for (const e of list) { const k = componentKey(e); if (!groups.has(k)) groups.set(k, []); groups.get(k).push(e); }
  const rows = [];
  for (const [key, g] of groups) {
    const recs = g.slice().sort(order);
    const gaps = [];
    for (let i = 1; i < recs.length; i++) {
      const a = recs[i - 1], b = recs[i];
      const mi = a.mileage != null && b.mileage != null ? b.mileage - a.mileage : null;
      gaps.push({ from: a.id, to: b.id, miles: mi, months: monthsTenths(a.date, b.date), typo: mi != null && mi < 0 });
    }
    const valid = gaps.filter((x) => x.miles != null && !x.typo).map((x) => x.miles);
    const mths = gaps.map((x) => x.months);
    const stat = (v) => ({ median: median(v), min: v.length ? Math.min(...v) : null, max: v.length ? Math.max(...v) : null, of: v.length });
    const row = {
      key, label: componentLabel(recs[0], catalog), n: recs.length,
      cents: recs.reduce((s, e) => s + (e.cost_cents || 0), 0),
      withCost: recs.filter((e) => (e.cost_cents || 0) > 0).length,
      ids: recs.map((e) => e.id), gaps, miles: stat(valid), months: stat(mths), wear: wear.has(key),
      perYear: spanDays ? halfUp(recs.length * 36525, 10 * spanDays) : null,
      per10k: spanMiles ? halfUp(recs.length * 100000, spanMiles) : null,
    };
    row.lifetime = row.wear ? { miles: row.miles.median, months: row.months.median } : null;
    const rem = key.startsWith("custom:") ? [] : (reminders || []).filter((r) => r.type_key === key && r.enabled !== false && !r.deleted_at && (r.interval_miles || r.interval_months));
    if (!rem.length) row.reminder = { state: "none" };
    else if (rem.length > 1) row.reminder = { state: "several" };
    else {
      const im = rem[0].interval_miles ?? null, imo = rem[0].interval_months ?? null;
      const rr = { state: "set", intervalMiles: im, intervalMonths: imo };
      const cmp = (m, base) => {
        const diff = m - base;
        return { status: diff * 10 > base ? "long" : diff * 10 < -base ? "early" : "on", pct: halfUp(diff * 100, base) };
      };
      if (im && row.miles.median != null) {
        rr.milesCompare = cmp(row.miles.median, im);
        rr.milesLonger = { longer: valid.filter((v) => v > im).length, of: valid.length };
      }
      if (imo && row.months.median != null) {
        rr.monthsCompare = cmp(row.months.median, imo * 10);
        rr.monthsLonger = { longer: mths.filter((v) => v > imo * 10).length, of: mths.length };
      }
      row.reminder = rr;
    }
    rows.push(row);
  }
  rows.sort((a, b) => b.n - a.n || compare(a.key, b.key));
  return { spanDays, spanMiles, rows };
}

/** Repair-kind components repaired again inside the window ({months, miles}); each with the pairs that qualified. */
export function recurring(list, catalog, window) {
  const groups = new Map();
  for (const e of list) {
    if (knownKind(e.kind) !== "repair") continue;
    const k = componentKey(e);
    if (!groups.has(k)) groups.set(k, []);
    groups.get(k).push(e);
  }
  const out = [];
  for (const [key, g] of groups) {
    const recs = g.slice().sort(order);
    const pairs = [];
    for (let i = 1; i < recs.length; i++) {
      const a = recs[i - 1], b = recs[i];
      const byMonths = b.date <= addMonths(a.date, window.months);
      const mi = a.mileage != null && b.mileage != null ? b.mileage - a.mileage : null;
      const byMiles = mi != null && mi >= 0 && mi <= window.miles;
      if (byMonths || byMiles) pairs.push({ from: a.id, to: b.id, days: daysBetween(a.date, b.date), months: monthsTenths(a.date, b.date), miles: mi, byMonths, byMiles });
    }
    if (pairs.length) {
      const ids = [];
      for (const p of pairs) for (const id of [p.from, p.to]) if (!ids.includes(id)) ids.push(id);
      out.push({ key, label: componentLabel(recs[0], catalog), pairs, ids });
    }
  }
  out.sort((a, b) => b.pairs.length - a.pairs.length || compare(a.key, b.key));
  return out;
}

/**
 * The Timeline: one lane per system that has records (most records first, then name, plain code-point order), dots oldest first.
 * The axis runs from the start of the range (or the first record) to today (or the last record, if later).  Mileage is passed through
 * exactly as recorded (null when none) and never estimated.
 */
export function timeline(list, catalog, range, today) {
  if (!list.length) return { start: null, end: null, lanes: [] };
  const dates = list.map((e) => e.date);
  const start = cutoff(range || "all", today) || dates.reduce((a, b) => (a < b ? a : b));
  const last = dates.reduce((a, b) => (a > b ? a : b));
  const end = today > last ? today : last;
  const lanes = new Map();
  for (const e of list) { const k = systemOf(e.type_key, catalog); if (!lanes.has(k)) lanes.set(k, []); lanes.get(k).push(e); }
  const out = [...lanes].map(([system, recs]) => {
    recs = recs.slice().sort((a, b) => compare(a.date, b.date) || compare(a.id, b.id));
    return { system, count: recs.length, points: recs.map((r) => ({ id: r.id, date: r.date, kind: knownKind(r.kind), mileage: r.mileage ?? null, cents: r.cost_cents || 0 })) };
  });
  out.sort((a, b) => b.count - a.count || compare(a.system, b.system));
  return { start, end, lanes: out };
}
