// schedule.js — what the Service Schedule shows (issue #82).
//
// The server reads the maker's document into lines with a rule each (see
// server/app/schedules.py).  This file decides, for one vehicle:
//   * which lines apply: accepted by the owner, the vehicle's driving
//     conditions ("primarily" towing, dusty roads…) and its answers
//     (drivetrain, market…).  An unanswered question keeps the line, marked;
//   * when each is due, from the last matching record in the history.
//     A line the history can't track (an inspection) with no record is shown
//     at its next point in the maker's schedule, never as overdue;
//   * the order: overdue, due soon, set by the car, with the next oil change,
//     the rest by what's due first, then "check the manual".
// IDENTICAL rules on Android (domain/Schedule.kt); both are checked against
// catalog/schedule_tests.json.

export const SOON = { mi: 1000, km: 1500 };
const KM_PER_MI = 1.609344;
const RANK = { overdue: 0, soon: 1, car: 2, oil: 3, ok: 4, unknown: 5, manual: 6, done: 7 };

export const CONDITIONS = [
  ["towing", "Towing a trailer or car-top carrier"],
  ["idling", "Extensive idling or low-speed driving"],
  ["dusty", "Dusty, sandy or dirt roads"],
  ["offroad", "Off-road"],
  ["short_trips", "Repeated short trips in freezing weather"],
  ["e85", "Only E85 fuel"],
  ["severe", "Severe conditions"],
];

/** Questions a document's lines can depend on, with the answers offered. */
export const QUESTIONS = {
  drivetrain: { q: "Which drivetrain does your vehicle have?", why: "Some items in the manual are for one drivetrain only.",
    options: [["2wd", "Two-wheel drive"], ["awd", "All-wheel drive"], ["4wd", "Four-wheel drive"], ["unsure", "Not sure"]] },
  tires: { q: "Are the front and rear tires and wheels the same size?", why: "Tire rotation applies only when they are.",
    options: [["same_size", "Yes"], ["different", "No"], ["unsure", "Not sure"]] },
  region: { q: "Is the vehicle used in Hawaii or Puerto Rico?", why: "One item applies only there.",
    options: [["hawaii_pr", "Yes"], ["other", "No"]] },
  fuel: { q: "Which engine does your vehicle have?", why: "Some items are for one engine type only.",
    options: [["gasoline", "Gasoline"], ["diesel", "Diesel"], ["unsure", "Not sure"]] },
  turbo: { q: "Is the engine turbocharged?", why: "The manual gives different oil intervals.",
    options: [["yes", "Yes"], ["no", "No"], ["unsure", "Not sure"]] },
  dipstick: { q: "Does the automatic transmission have a dipstick?", why: "One check applies only then.",
    options: [["yes", "Yes"], ["no", "No"], ["unsure", "Not sure"]] },
  market: { q: "Which market is your vehicle for?", why: "The manual has a separate table for each market.", options: [] },
};

export function parsePairs(s) {
  const out = {};
  for (const kv of String(s || "").split(";")) {
    const i = kv.indexOf("=");
    if (i > 0) out[kv.slice(0, i)] = kv.slice(i + 1);
  }
  return out;
}

export function pairsString(map) {
  return Object.keys(map).sort().filter((k) => map[k]).map((k) => `${k}=${map[k]}`).join(";");
}

export function parseRule(r) {
  if (r && typeof r === "object") return r;
  try { const o = JSON.parse(r || "{}"); return o && typeof o === "object" ? o : { t: "note" }; } catch { return { t: "note" }; }
}

/** A market heading as stored in an item's applies ("Except European and GCC country models" -> except_european_and_gcc_country_models). */
export function slug(s) {
  return String(s || "").toLowerCase().replace(/[^a-z0-9]+/g, "_").replace(/^_+|_+$/g, "").slice(0, 40);
}

/** Does the line apply? {show, check}: check = shown because a question isn't answered. */
export function applies(item, conditions, answers) {
  if (item.review !== "accepted" || item.deleted_at) return { show: false, check: false };
  const on = new Set(String(conditions || "").split(",").filter(Boolean));
  const d = item.duty || "";
  if (d === "special" ? ![...on].some((c) => c !== "severe") : d && !on.has(d)) return { show: false, check: false };
  let check = false;
  for (const [k, v] of Object.entries(parsePairs(item.applies))) {
    const a = answers[k];
    if (a === undefined || a === "" || a === "unsure") { check = true; continue; }
    if (a !== v) return { show: false, check: false };
  }
  return { show: true, check };
}

function addMonths(iso, months) {
  const [y, m, d] = iso.split("-").map(Number);
  const t = new Date(Date.UTC(y, m - 1 + months, 1));
  const last = new Date(Date.UTC(t.getUTCFullYear(), t.getUTCMonth() + 1, 0)).getUTCDate();
  t.setUTCDate(Math.min(d, last));
  return t.toISOString().slice(0, 10);
}

function daysBetween(a, b) { return Math.round((Date.parse(b) - Date.parse(a)) / 86400000); }

/** The latest history record of the line's service, or null. */
export function lastDone(item, history) {
  if (!item.type_key) return null;
  let best = null;
  for (const h of history) {
    if (h.deleted_at || h.type_key !== item.type_key) continue;
    if (!best || h.date > best.date || (h.date === best.date && (h.mileage ?? -1) > (best.mileage ?? -1))) best = h;
  }
  return best;
}

/**
 * When one line is due.  ctx = {today, mileage, unit, start_date}
 * (start_date: the in-service date when the vehicle was bought new, else null).
 * Returns {state, due_d, due_date, left_d, last}.
 */
export function due(item, history, ctx) {
  const r = parseRule(item.rule);
  const unit = ctx.unit === "km" ? "km" : "mi";
  const f = (r.u || unit) === unit ? 1 : (unit === "km" ? KM_PER_MI : 1 / KM_PER_MI);
  const conv = (x) => (x == null ? null : Math.round(x * f));
  const cur = ctx.mileage ?? null;
  const last = lastDone(item, history);
  const tracked = !!item.type_key;
  const out = { state: "unknown", due_d: null, due_date: null, left_d: null, last };
  const finish = () => {
    out.left_d = out.due_d != null && cur != null ? out.due_d - cur : null;
    const soonDate = addDays(ctx.today, 30);
    if ((out.left_d != null && out.left_d < 0) || (out.due_date && out.due_date < ctx.today)) out.state = "overdue";
    else if ((out.left_d != null && out.left_d <= SOON[unit]) || (out.due_date && out.due_date <= soonDate)) out.state = "soon";
    else if (out.left_d == null && !out.due_date) out.state = "unknown";
    else out.state = "ok";
    return out;
  };
  if (r.t === "note") { out.state = "manual"; return out; }
  if (r.t === "with") { out.state = "oil"; return out; }
  if (r.t === "monitor") {
    if (last && (r.d || r.m)) {
      if (r.d && last.mileage != null) out.due_d = last.mileage + conv(r.d);
      if (r.m) out.due_date = addMonths(last.date, r.m);
      finish();
      if (out.state !== "overdue") out.state = "car";
      return out;
    }
    out.state = "car";
    return out;
  }
  if (r.t === "every") {
    const d = conv(r.d), m = r.m || null;
    if (last) {
      if (d && last.mileage != null) out.due_d = last.mileage + d;
      if (m) out.due_date = addMonths(last.date, m);
      return finish();
    }
    const fd = conv(r.fd) || d, fm = r.fm || m;
    if (fd) out.due_d = fd;
    if (fm && ctx.start_date) out.due_date = addMonths(ctx.start_date, fm);
    if (!tracked) {
      // Not tracked by the history: the next point in the maker's schedule from today.
      if (d && cur != null && out.due_d != null && cur > out.due_d) out.due_d += Math.ceil((cur - out.due_d) / d) * d;
      if (m && out.due_date && out.due_date < ctx.today) {
        let k = Math.ceil(monthsBetween(out.due_date, ctx.today) / m);
        let next = addMonths(out.due_date, k * m);
        while (next < ctx.today) next = addMonths(out.due_date, ++k * m);
        out.due_date = next;
      }
    }
    return finish();
  }
  if (r.t === "points") {
    const ds = (r.d || []).map(conv), ms = r.m || [];
    let i;
    if (last && last.mileage != null) i = ds.findIndex((p) => p > last.mileage + SOON[unit]);
    else if (!tracked && cur != null) i = ds.findIndex((p) => p >= cur);
    else i = ds.length ? 0 : -1;
    if (i < 0) { out.state = "done"; return out; }
    out.due_d = ds[i];
    // A line the history can't track is placed by distance only: its printed months have long passed on an older car.
    if (ms[i] && ctx.start_date && (tracked || last)) out.due_date = addMonths(ctx.start_date, ms[i]);
    return finish();
  }
  out.state = "manual";
  return out;
}

function addDays(iso, n) {
  const t = new Date(Date.parse(iso) + n * 86400000);
  return t.toISOString().slice(0, 10);
}

function monthsBetween(a, b) {
  const [y1, m1] = a.split("-").map(Number), [y2, m2] = b.split("-").map(Number);
  return Math.max(0, (y2 - y1) * 12 + (m2 - m1));
}

/** The in-service date the schedule counts time from: the purchase date of a vehicle bought new. */
export function startDate(vehicle) {
  return vehicle && vehicle.purchase_type === "new" && vehicle.purchase_date ? vehicle.purchase_date : null;
}

/**
 * Every line to show, in order: [{item, due, check}].
 * input = {items, history, settings: {conditions, answers}, vehicle, today}
 */
export function view({ items, history, settings, vehicle, today }) {
  const answers = parsePairs(settings?.answers);
  const conditions = settings?.conditions || "";
  const ctx = { today, mileage: vehicle?.current_mileage ?? null, unit: vehicle?.mileage_unit || "mi", start_date: startDate(vehicle) };
  const shown = [];
  for (const it of items) {
    const a = applies(it, conditions, answers);
    if (a.show) shown.push({ item: it, check: a.check });
  }
  // A severe-conditions line replaces its normal one (Honda: "Normal / Severe").
  const severe = new Set(shown.filter((x) => x.item.duty === "severe").map((x) => `${x.item.name}|${x.item.applies}`));
  const rows = shown.filter((x) => x.item.duty || !severe.has(`${x.item.name}|${x.item.applies}`))
    .map((x) => ({ ...x, due: due(x.item, history, ctx) }));
  const key = (x) => (x.due.left_d != null ? x.due.left_d : x.due.due_date ? daysBetween(today, x.due.due_date) * 50 : 1e12);
  return rows.sort((a, b) => RANK[a.due.state] - RANK[b.due.state] || key(a) - key(b) || (a.item.sort || 0) - (b.item.sort || 0));
}

/** The questions the vehicle's lines depend on, and whether each is answered. */
export function questions(items, settings) {
  const answers = parsePairs(settings?.answers);
  const keys = [];
  for (const it of items) {
    if (it.deleted_at || it.review === "not_applicable") continue;
    for (const k of Object.keys(parsePairs(it.applies))) if (QUESTIONS[k] && !keys.includes(k)) keys.push(k);
  }
  const order = Object.keys(QUESTIONS);
  return keys.sort((a, b) => order.indexOf(a) - order.indexOf(b)).map((k) => ({ key: k, answer: answers[k] || null }));
}

/** The answer the vehicle's saved specs suggest (VIN or sticker), or null. */
export function suggest(key, specs) {
  const v = (k) => String(specs[k] || "").toLowerCase();
  if (key === "drivetrain") {
    const d = v("drive_type");
    if (/awd|all.?wheel/.test(d)) return "awd";
    if (/4wd|4x4|four.?wheel/.test(d)) return "4wd";
    if (/fwd|rwd|2wd|front.?wheel|rear.?wheel|4x2/.test(d)) return "2wd";
  }
  if (key === "tires" && v("tire_size_front") && v("tire_size_rear")) return v("tire_size_front") === v("tire_size_rear") ? "same_size" : "different";
  if (key === "fuel") {
    if (/diesel/.test(v("fuel_type"))) return "diesel";
    if (/gas|petrol/.test(v("fuel_type"))) return "gasoline";
  }
  if (key === "turbo" && v("turbo")) return /no|none|false/.test(v("turbo")) ? "no" : "yes";
  return null;
}

// ---------------------------------------------------------------------------
// Mileage grid (issue #118): every service the schedule lists, one column per
// milestone.  The same rules on Android (domain/Schedule.kt) and on the server
// (server/app/schedule_grid.py, for the reminders it adds); all three are
// checked against catalog/schedule_grid_tests.json.
// ---------------------------------------------------------------------------

/** How far before a milestone its services are added to Reminders. */
export const LEAD = { mi: 3000, km: 5000 };
const MAX_COLS = 40;

/** A rule's distances in the vehicle's unit. */
function distances(rule, unit) {
  const r = parseRule(rule);
  const f = (r.u || unit) === unit ? 1 : (unit === "km" ? KM_PER_MI : 1 / KM_PER_MI);
  const c = (x) => (x == null || x === 0 ? null : Math.round(x * f));
  return { t: r.t, d: Array.isArray(r.d) ? r.d.map(c).filter((x) => x) : c(r.d), fd: c(r.fd) };
}

/**
 * The grid for the lines shown (items as returned by view(), in that order).
 * Returns {step, cols, next, hits: {item id: [col, ...]}}.
 */
export function grid(items, unit, mileage) {
  unit = unit === "km" ? "km" : "mi";
  const ds = items.map((it) => ({ it, r: distances(it.rule, unit) }));
  const steps = ds.filter((x) => (x.r.t === "every" || x.r.t === "monitor") && x.r.d).map((x) => x.r.d);
  let step = steps.length ? Math.min(...steps) : 0;
  if (!step) {
    const pts = ds.filter((x) => x.r.t === "points").flatMap((x) => x.r.d);
    step = pts.length ? Math.min(...pts) : 0;
  }
  if (!step) step = unit === "km" ? 10000 : 5000;
  let end = Math.max(8 * step, Math.ceil((mileage || 0) / step) * step + 4 * step);
  for (const x of ds) {
    if (x.r.t === "points") end = Math.max(end, ...x.r.d);
    if (x.r.fd) end = Math.max(end, x.r.fd);
  }
  end = Math.min(Math.ceil(end / step) * step, MAX_COLS * step);
  const cols = [];
  for (let p = step; p <= end; p += step) cols.push(p);
  const tol = step / 2;
  const at = (r, p) => {
    if ((r.t === "every" || r.t === "monitor") && r.d) {
      const start = r.fd || r.d;
      if (p < start - tol) return false;
      const rem = (((p - start) % r.d) + r.d) % r.d;
      return rem < tol || r.d - rem < tol;
    }
    if (r.t === "points") return r.d.some((q) => Math.abs(p - q) < tol);
    return false;
  };
  const oil = ds.find((x) => x.it.type_key === "oil_change" && x.r.t === "every" && x.r.d);
  const hits = {};
  for (const x of ds) {
    const r = x.r.t === "with" ? (oil ? oil.r : null) : x.r;
    hits[x.it.id] = r ? cols.filter((p) => at(r, p)) : [];
  }
  const next = cols.find((p) => p > (mileage ?? -1)) ?? null;
  return { step, cols, next, hits };
}

/** The lines due at the next milestone once the vehicle is within LEAD of it (they go to Reminders). */
export function remindNow(g, unit, mileage) {
  if (g.next == null || mileage == null || g.next - mileage > LEAD[unit === "km" ? "km" : "mi"]) return [];
  return Object.keys(g.hits).filter((id) => g.hits[id].includes(g.next));
}
