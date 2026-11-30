// alpha/calc.js — the numbers behind the Alpha tab (issue #16).  Pure functions, no page code, so they are tested on their own
// (node --test) against the hand-checked cases in catalog/alpha_tests.json — the phone (AlphaCalc.kt) must give the same answers.
//
// Rules that matter:
//   * One filtered list of records feeds every figure, so a number and the records behind it can never disagree.
//   * Ownership expenses (insurance, registration, detailing) are not work on the vehicle: they count only when asked for.
//   * A record with no cost is still a record; it adds $0 to a sum and is counted separately ("withCost"), never hidden.
//   * "Not itemized" is not zero: parts / labor / other sums cover only the records that were itemized, and say how many.
//   * Date ranges use the Metrics tab's rule (read-only import), so both tabs agree on "the last 12 months".
// Nothing here changes the Metrics tab's code; it only reads its date helper.

import { cutoff } from "../metrics.js";
import { KIND_ORDER, knownKind } from "../kinds.js";

export const DEFAULT_FILTER = () => ({ range: "all", kinds: { maintenance: true, repair: true, inspection: true, expense: false }, system: "", by: "all" });

/** The system (Engine, Brakes, Interior …) a record's type belongs to; "Other" for a type the catalog doesn't know. */
export function systemOf(typeKey, catalog) {
  return catalog.types.find((t) => t.key === typeKey)?.category || "Other";
}

const cents = (e) => e.cost_cents || 0;

/** Records matching the filters (except the dimensions listed in `except`, so each control can show its own alternatives). */
export function filterRecords(entries, f, catalog, today, except = []) {
  const skip = new Set(except);
  const from = cutoff(f.range || "all", today);
  return entries.filter((e) => !e.deleted_at
    && (!from || e.date >= from)
    && (skip.has("kind") || f.kinds[knownKind(e.kind)] === true)
    && (skip.has("system") || !f.system || systemOf(e.type_key, catalog) === f.system)
    && (!f.by || f.by === "all" || e.performed_by === f.by));
}

export function totals(list) {
  return { count: list.length, cents: list.reduce((s, e) => s + cents(e), 0), withCost: list.filter((e) => cents(e) > 0).length };
}

/** Spending per system, biggest first (ties by name). */
export function bySystem(list, catalog) {
  const m = new Map();
  for (const e of list) { const s = systemOf(e.type_key, catalog); const r = m.get(s) || { system: s, count: 0, cents: 0 }; r.count++; r.cents += cents(e); m.set(s, r); }
  return [...m.values()].sort((a, b) => b.cents - a.cents || a.system.localeCompare(b.system));
}

/** One row per kind of record that has records, in the app's fixed order. */
export function byKind(list) {
  return KIND_ORDER.map((kind) => {
    const r = list.filter((e) => knownKind(e.kind) === kind);
    return { kind, count: r.length, cents: r.reduce((s, e) => s + cents(e), 0) };
  }).filter((r) => r.count > 0);
}

/** Spending per quarter and kind, from the start of the range (or the first record) to today (or the last record if later). */
export function quarters(list, range, today) {
  if (!list.length) return [];
  const dates = list.map((e) => e.date);
  const start = cutoff(range || "all", today) || dates.reduce((a, b) => (a < b ? a : b));
  const last = dates.reduce((a, b) => (a > b ? a : b));
  const end = today > last ? today : last;
  let y = +start.slice(0, 4), q = Math.floor((+start.slice(5, 7) - 1) / 3);
  const ey = +end.slice(0, 4), eq = Math.floor((+end.slice(5, 7) - 1) / 3);
  const out = [], idx = new Map();
  while (y < ey || (y === ey && q <= eq)) {
    const key = `${y}-Q${q + 1}`; idx.set(key, out.length);
    out.push({ key, year: y, q: q + 1, maintenance: 0, repair: 0, inspection: 0, expense: 0, n: 0 });
    if (++q > 3) { q = 0; y++; }
  }
  for (const e of list) {
    const b = out[idx.get(`${e.date.slice(0, 4)}-Q${Math.floor((+e.date.slice(5, 7) - 1) / 3) + 1}`)];
    if (b) { b[knownKind(e.kind)] += cents(e); b.n++; }
  }
  return out;
}

/** Spending per calendar year from the first to the last year with records (years in between included, even at 0). */
export function byYear(list) {
  if (!list.length) return [];
  const ys = list.map((e) => +e.date.slice(0, 4));
  const out = [];
  for (let y = Math.min(...ys); y <= Math.max(...ys); y++) {
    const r = list.filter((e) => +e.date.slice(0, 4) === y);
    out.push({ year: y, count: r.length, cents: r.reduce((s, e) => s + cents(e), 0) });
  }
  return out;
}

/** Upkeep (everything but ownership expenses) per mile, over the mileage span of those records.  perMile is in cents; null if the span is 0. */
export function costPerMile(list) {
  const up = list.filter((e) => knownKind(e.kind) !== "expense");
  const ms = up.map((e) => e.mileage).filter((m) => m !== null && m !== undefined);
  const miles = ms.length ? Math.max(...ms) - Math.min(...ms) : 0;
  const c = up.reduce((s, e) => s + cents(e), 0);
  return { cents: c, miles, perMile: miles > 0 ? Math.round((c / miles) * 10000) / 10000 : null };
}

export function diyShop(list) {
  const sum = (r) => ({ count: r.length, cents: r.reduce((s, e) => s + cents(e), 0) });
  return { diy: sum(list.filter((e) => e.performed_by !== "shop")), shop: sum(list.filter((e) => e.performed_by === "shop")) };
}

/** Shops and what was spent at each (a shop record with no name is grouped as "Shop (name not entered)"). */
export function providers(list) {
  const m = new Map();
  for (const e of list) {
    if (e.performed_by !== "shop") continue;
    const name = (e.shop_name || "").trim() || "Shop (name not entered)";
    const r = m.get(name) || { name, count: 0, cents: 0 }; r.count++; r.cents += cents(e); m.set(name, r);
  }
  return [...m.values()].sort((a, b) => b.cents - a.cents || a.name.localeCompare(b.name));
}

/** Parts / labor / other over the records that were itemized only; `of` is every record in view so the coverage can be stated. */
export function partsLabor(list) {
  const it = list.filter((e) => [e.parts_cost_cents, e.labor_cost_cents, e.other_cost_cents].some((v) => v !== null && v !== undefined));
  const sum = (k) => it.reduce((s, e) => s + (e[k] || 0), 0);
  return { itemized: it.length, of: list.length, parts: sum("parts_cost_cents"), labor: sum("labor_cost_cents"), other: sum("other_cost_cents") };
}
