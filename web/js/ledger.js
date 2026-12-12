// ledger.js — the Ledger (issue #99, D143): every record from every vehicle in one table.  Plain functions the page and the tests use.
//
// A record with no cost entered stays "no cost" (null), never counted as $0.00; totals add only what was entered.

export const LEDGER_TYPES = ["all", "maintenance", "repair", "inspection", "expense"];

/** The rows that match: vehicle ("all" or an id), year ("all" or "2026"), kind ("all" or a kind) and a search over job, part numbers and shop. */
export function ledgerRows(entries, { vehicle = "all", year = "all", kind = "all", q = "" } = {}, { label = {}, partsByEntry = {}, vehicleName = () => "" } = {}) {
  const needle = String(q || "").trim().toLowerCase();
  return entries.filter((e) => !e.deleted_at)
    .filter((e) => vehicle === "all" || e.vehicle_id === vehicle)
    .filter((e) => year === "all" || String(e.date || "").startsWith(`${year}-`))
    .filter((e) => kind === "all" || (e.kind || "maintenance") === kind)
    .map((e) => {
      const parts = partsByEntry[e.id] || [];
      return {
        id: e.id, date: e.date, vehicle_id: e.vehicle_id, vehicle: vehicleName(e.vehicle_id), kind: e.kind || "maintenance",
        job: e.type_key === "custom" || !e.type_key ? (e.custom_type || e.description || "Custom") : (label[e.type_key] || e.type_key),
        mileage: e.mileage ?? null, where: e.kind === "expense" ? "" : e.performed_by === "shop" ? (e.shop_name || "Shop") : "DIY",
        partNumbers: parts.map((p) => p.part_number).filter(Boolean).join(", "),
        parts: e.parts_cost_cents ?? null, labor: e.labor_cost_cents ?? null, total: e.cost_cents ?? null, minutes: e.minutes ?? null,
      };
    })
    .filter((r) => !needle || [r.job, r.partNumbers, r.where, r.vehicle].some((x) => String(x).toLowerCase().includes(needle)));
}

const KEYS = { date: (r) => r.date || "", vehicle: (r) => r.vehicle.toLowerCase(), kind: (r) => r.kind, job: (r) => r.job.toLowerCase(),
  mileage: (r) => r.mileage ?? -1, where: (r) => r.where.toLowerCase(), partNumbers: (r) => r.partNumbers, parts: (r) => r.parts ?? -1,
  labor: (r) => r.labor ?? -1, total: (r) => r.total ?? -1 };
/** Sort by a column; dir "desc" or "asc".  Ties keep the newest date first. */
export function sortRows(rows, by = "date", dir = "desc") {
  const key = KEYS[by] || KEYS.date, s = dir === "asc" ? 1 : -1;
  return [...rows].sort((a, b) => { const x = key(a), y = key(b); return (x < y ? -1 : x > y ? 1 : 0) * s || String(b.date).localeCompare(String(a.date)); });
}

/** Totals of the rows shown: the cards and the bottom row use these, so they always equal the rows. */
export function ledgerTotals(rows) {
  const sum = (pick) => rows.reduce((s, r) => s + (pick(r) ?? 0), 0);
  return { count: rows.length, total: sum((r) => r.total), parts: sum((r) => r.parts), labor: sum((r) => r.labor),
    maintenance: sum((r) => (r.kind === "maintenance" ? r.total : 0)), repair: sum((r) => (r.kind === "repair" ? r.total : 0)),
    noCost: rows.filter((r) => r.total === null).length };
}

/** The years that have records, newest first (for the year picker). */
export const ledgerYears = (entries) => [...new Set(entries.filter((e) => !e.deleted_at && e.date).map((e) => e.date.slice(0, 4)))].sort().reverse();

const cell = (v) => { const s = String(v ?? ""); return /[",\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s; };
const dollars = (c) => (c === null || c === undefined ? "" : (c / 100).toFixed(2));
/** CSV of the rows shown (amounts as plain numbers so a spreadsheet can add them; an empty cell = no cost entered). */
export function ledgerCsv(rows, kindLabel = (k) => k) {
  const head = ["Date", "Vehicle", "Type", "Job", "Mileage", "Where", "Part numbers", "Parts", "Labor", "Total", "Minutes"];
  return [head, ...rows.map((r) => [r.date, r.vehicle, kindLabel(r.kind), r.job, r.mileage ?? "", r.where, r.partNumbers, dollars(r.parts), dollars(r.labor), dollars(r.total), r.minutes ?? ""])]
    .map((line) => line.map(cell).join(",")).join("\n") + "\n";
}
