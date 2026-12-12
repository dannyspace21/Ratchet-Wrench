// jobtime.js — the Service Board and job time (D143), as plain functions the pages use and the tests check.
// The same cases run on the phone (catalog/job_time_tests.json), so both say the same thing.
//
//   * Coming up is filled by the app: reminders that are due or overdue, and open recalls, until you act on one.
//   * A job (the "jobs" records) exists once you act: Get parts, Start, or "+ Add a Job".
//   * Only Done changes anything else.  The time a job took is kept on its History entry (entries.minutes).

const DONE_DAYS = 30;   // Done cards leave the board after this many days; History keeps the record

/** "35 min", "1 h 55 min", "2 h"; nothing for no time. */
export function durText(minutes) {
  const m = Math.round(Number(minutes));
  if (!Number.isFinite(m) || m <= 0) return "";
  const hrs = Math.floor(m / 60), min = m % 60;
  if (!hrs) return `${min} min`;
  return min ? `${hrs} h ${min} min` : `${hrs} h`;
}

/** Hours and minutes as two boxes show them, and back.  Blank boxes = no time (null). */
export const splitMinutes = (m) => (m && m > 0 ? { h: Math.floor(m / 60), m: m % 60 } : { h: "", m: "" });
export function joinMinutes(h, m) {
  const hh = parseInt(String(h ?? "").replace(/\D/g, ""), 10), mm = parseInt(String(m ?? "").replace(/\D/g, ""), 10);
  if (!Number.isFinite(hh) && !Number.isFinite(mm)) return null;
  const total = (Number.isFinite(hh) ? hh : 0) * 60 + (Number.isFinite(mm) ? mm : 0);
  return total > 0 ? Math.min(total, 100_000) : null;
}

/** The running timer: "0:23:05" from when it started to now. */
export function clockText(startedAt, now = Date.now()) {
  const t = Date.parse(startedAt);
  const s = Number.isFinite(t) ? Math.max(0, Math.floor((now - t) / 1000)) : 0;
  return `${Math.floor(s / 3600)}:${String(Math.floor(s / 60) % 60).padStart(2, "0")}:${String(s % 60).padStart(2, "0")}`;
}
/** Whole minutes the timer has run (at least 1 once it has started). */
export function timerMinutes(startedAt, now = Date.now()) {
  const t = Date.parse(startedAt);
  if (!Number.isFinite(t)) return null;
  return Math.max(1, Math.round((now - t) / 60000));
}

const live = (r) => !r.deleted_at;
const timed = (e) => live(e) && e.performed_by !== "shop" && Number(e.minutes) > 0;
/** A job's name for grouping: the custom name, or the type's label. */
export const jobName = (e, label = {}) => (e.type_key === "custom" || !e.type_key ? (e.custom_type || e.description || "Custom") : (label[e.type_key] || e.type_key));

/** DIY time on a list of records: hours worked and, with a shop rate, what a shop would have charged and what you saved. */
export function diyTime(entries, rateCents = null) {
  const list = entries.filter(timed);
  const minutes = list.reduce((s, e) => s + Number(e.minutes), 0);
  const partsCents = list.reduce((s, e) => s + (e.parts_cost_cents ?? e.cost_cents ?? 0), 0);
  const rate = Number(rateCents) > 0 ? Number(rateCents) : null;
  const savedCents = rate === null ? null : Math.round((minutes / 60) * rate);
  return { jobs: list.length, minutes, partsCents, savedCents, shopCents: savedCents === null ? null : partsCents + savedCents };
}

/** Minutes worked in each month of a year (12 numbers, January first). */
export function minutesByMonth(entries, year) {
  const out = Array(12).fill(0);
  for (const e of entries.filter(timed)) if (String(e.date || "").startsWith(`${year}-`)) out[Number(e.date.slice(5, 7)) - 1] += Number(e.minutes);
  return out;
}

/** Average minutes per job name, most-timed first: [{name, avg, count}]. */
export function averages(entries, label = {}) {
  const m = new Map();
  for (const e of entries.filter(timed)) { const k = jobName(e, label); const r = m.get(k) || { name: k, total: 0, count: 0 }; r.total += Number(e.minutes); r.count++; m.set(k, r); }
  return [...m.values()].map((r) => ({ name: r.name, avg: Math.round(r.total / r.count), count: r.count }))
    .sort((a, b) => b.count - a.count || a.name.localeCompare(b.name));
}

/** "You usually take…" for a job before you start it: the average of your timed DIY records of the same kind (null if none). */
export function usualMinutes(entries, vehicleId, typeKey, title = "", label = {}) {
  const want = typeKey && typeKey !== "custom" ? (label[typeKey] || typeKey) : title;
  const list = entries.filter((e) => timed(e) && e.vehicle_id === vehicleId && jobName(e, label) === want);
  return list.length ? Math.round(list.reduce((s, e) => s + Number(e.minutes), 0) / list.length) : null;
}

/** Getting faster: for each job done at least twice with a time, its times oldest first. */
export function trends(entries, label = {}) {
  const m = new Map();
  for (const e of entries.filter(timed).sort((a, b) => String(a.date).localeCompare(String(b.date)))) {
    const k = jobName(e, label); if (!m.has(k)) m.set(k, []); m.get(k).push({ date: e.date, minutes: Number(e.minutes) });
  }
  return [...m.entries()].filter(([, v]) => v.length >= 2).map(([name, times]) => ({ name, times, change: times[times.length - 1].minutes - times[0].minutes }))
    .sort((a, b) => a.change - b.change || a.name.localeCompare(b.name));
}

/** Minutes by system (the catalog category of each record's type), largest first. */
export function minutesBySystem(entries, catalog) {
  const m = new Map();
  for (const e of entries.filter(timed)) { const s = catalog.types.find((t) => t.key === e.type_key)?.category || "Other"; m.set(s, (m.get(s) || 0) + Number(e.minutes)); }
  return [...m.entries()].map(([system, minutes]) => ({ system, minutes })).sort((a, b) => b.minutes - a.minutes || a.system.localeCompare(b.system));
}

/**
 * The board's four columns.  reminders carry `due` (as the server lists them); recalls are the vehicle recalls.
 * A card is {key, vehicle_id, title, type_key, job, reminder, recall}; job is null for a card the app put in Coming up.
 */
export function boardColumns({ jobs = [], reminders = [], recalls = [], now = Date.now(), label = {} }) {
  const active = jobs.filter((j) => live(j) && j.status !== "done");
  const taken = (field, id) => active.some((j) => j[field] === id);
  const card = (j) => ({ key: `job:${j.id}`, vehicle_id: j.vehicle_id, title: j.title, type_key: j.type_key || "custom", job: j,
    reminder: reminders.find((r) => r.id === j.reminder_id) || null, recall: recalls.find((r) => r.id === j.recall_id) || null });
  const up = [
    ...reminders.filter((r) => live(r) && r.enabled !== false && ["overdue", "due_soon"].includes(r.due?.status) && !taken("reminder_id", r.id))
      .map((r) => ({ key: `rem:${r.id}`, vehicle_id: r.vehicle_id, title: r.title || label[r.type_key] || "Reminder", type_key: r.type_key, job: null, reminder: r, recall: null })),
    ...recalls.filter((r) => live(r) && r.status === "open" && !taken("recall_id", r.id))
      .map((r) => ({ key: `rec:${r.id}`, vehicle_id: r.vehicle_id, title: `Recall: ${r.component || r.campaign}`, type_key: "recall", job: null, reminder: null, recall: r })),
    ...active.filter((j) => j.status === "up").map(card),
  ];
  // Overdue first, then due soon, then everything else (each in the order it came).
  const rank = (c) => (c.recall?.park_it ? -1 : c.reminder?.due?.status === "overdue" ? 0 : c.recall ? 1 : c.reminder?.due?.status === "due_soon" ? 2 : 3);
  up.sort((a, b) => rank(a) - rank(b));
  const cutoff = now - DONE_DAYS * 86400000;
  const done = jobs.filter((j) => live(j) && j.status === "done" && Date.parse(j.done_at || j.updated_at || 0) >= cutoff)
    .sort((a, b) => Date.parse(b.done_at || 0) - Date.parse(a.done_at || 0)).map(card);
  return { up, parts: active.filter((j) => j.status === "parts").map(card), in_progress: active.filter((j) => j.status === "in_progress").map(card), done };
}

/** Where a stopped job goes back to: Get parts while something is still to buy, otherwise Coming up. */
export const stoppedStatus = (items) => (items.some((i) => !i.deleted_at && !i.purchased) ? "parts" : "up");

/** A job's basket items: the ones made for it, plus (for a reminder's job) the ones added from that reminder. */
export const jobItems = (job, shopping) => shopping.filter((i) => live(i) && (i.job_id === job.id || (job.reminder_id && !i.job_id && i.reminder_id === job.reminder_id)));
