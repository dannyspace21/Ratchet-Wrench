// alpha/calc5.js — Ownership Cost Analysis (issue #17).  Pure functions, no screen code; the same rules, in the same words, as the phone
// (AlphaCalc5.kt), both checked against catalog/alpha_phase5_tests.json (made by an independent Python reference, build_alpha_phase5_tests.py).
//
//   * Records counted: with a known purchase date only records ON or AFTER it (earlier ones belong to a previous owner, e.g. a Carfax import);
//     `before_purchase` says how many were left out.  No purchase date: every record.
//   * maintenance = maintenance + repair + inspection records; expenses = ownership expense records.  A record with no cost counts in
//     `n_total`, not in the sum (`n_costed`): never as zero.
//   * total = purchase price + maintenance + expenses; null when the price is not entered (a price of 0, e.g. a gift, IS entered).
//   * Every figure that cannot be worked out is null with a reason code (no_price, price_zero, no_date, date_in_future, too_new,
//     no_mileage, no_miles_driven); the screen turns the code into words.  Nothing here is an estimate: all of it is recorded.

const MAINT = new Set(["maintenance", "repair", "inspection"]);
const halfUp = (num, den) => Math.floor((2 * num + den) / (2 * den));
const dayNumber = (iso) => { const [y, m, d] = iso.split("-").map(Number); return Math.round(Date.UTC(y, m - 1, d) / 86400000); };
const md = (iso) => iso.slice(5);   // "mm-dd": ISO strings compare correctly as text

export function ownership(vehicle, entries, today) {
  const price = vehicle.purchase_price_cents ?? null, pdate = vehicle.purchase_date || null, pmiles = vehicle.purchase_mileage ?? null, cur = vehicle.current_mileage ?? null;
  const counted = []; let before = 0;
  for (const e of entries) { if (pdate && e.date < pdate) before++; else counted.push(e); }
  const block = (kinds) => {
    const rows = counted.filter((e) => kinds.has(e.kind)), costed = rows.filter((e) => e.cost_cents !== null && e.cost_cents !== undefined);
    return { cents: costed.reduce((s, e) => s + e.cost_cents, 0), n_costed: costed.length, n_total: rows.length };
  };
  const maintenance = block(MAINT), expenses = block(new Set(["expense"]));
  const recorded = maintenance.cents + expenses.cents;
  const total = price === null ? null : price + recorded;
  let ratio = null, ratioReason = null;
  if (price === null) ratioReason = "no_price"; else if (price === 0) ratioReason = "price_zero"; else ratio = halfUp(maintenance.cents * 10000, price);
  let days = null, daysReason = null;
  if (!pdate) daysReason = "no_date"; else if (pdate > today) daysReason = "date_in_future"; else days = dayNumber(today) - dayNumber(pdate);
  let annual = null, annualReason = null;
  if (total === null) annualReason = "no_price"; else if (days === null) annualReason = daysReason; else if (days < 30) annualReason = "too_new"; else annual = halfUp(total * 36525, days * 100);
  let miles = null, milesReason = null;
  if (pmiles === null || cur === null) milesReason = "no_mileage"; else if (cur - pmiles <= 0) milesReason = "no_miles_driven"; else miles = cur - pmiles;
  const per1000 = miles === null ? null : halfUp(maintenance.cents * 1000, miles);
  const yearOf = (e) => {
    if (!pdate) return Number(e.date.slice(0, 4));
    return Number(e.date.slice(0, 4)) - Number(pdate.slice(0, 4)) - (md(e.date) < md(pdate) ? 1 : 0) + 1;
  };
  const byYear = new Map();
  for (const e of counted) {
    const y = yearOf(e); const row = byYear.get(y) || { maintenance_cents: 0, expense_cents: 0 }; byYear.set(y, row);
    if (e.cost_cents !== null && e.cost_cents !== undefined) row[MAINT.has(e.kind) ? "maintenance_cents" : "expense_cents"] += e.cost_cents;
  }
  const trend = [];
  if (byYear.size) {
    const ys = [...byYear.keys()];
    for (let y = Math.min(...ys); y <= Math.max(...ys); y++) { const r = byYear.get(y) || { maintenance_cents: 0, expense_cents: 0 }; trend.push({ year: y, maintenance_cents: r.maintenance_cents, expense_cents: r.expense_cents, cents: r.maintenance_cents + r.expense_cents }); }
  }
  return { price, purchase_date: pdate, before_purchase: before, maintenance, expenses, recorded_spend: recorded, total, ratio_bp: ratio, ratio_reason: ratioReason,
    days_owned: days, days_reason: daysReason, annual, annual_reason: annualReason, miles_since: miles, miles_reason: milesReason, per_1000: per1000, trend, by_calendar_year: !pdate };
}

/** Plain words for a reason code (shared by the web screen; the phone has the same words). */
export const REASONS = {
  no_price: "needs the purchase price", price_zero: "the purchase price is zero", no_date: "needs the purchase date", date_in_future: "the purchase date is in the future",
  too_new: "needs at least 30 days of ownership", no_mileage: "needs the mileage when bought and the current mileage", no_miles_driven: "no miles driven since purchase",
};
