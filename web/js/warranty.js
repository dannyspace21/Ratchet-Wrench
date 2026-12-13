// warranty.js — how much of each warranty coverage is left (issue #117).
//
// A coverage runs from the vehicle's in-service date and mileage for its term
// ("5 years or 60,000 miles, whichever comes first").  This says whether it is
// still active, when it ends (date and/or mileage) and what fraction is left.
// IDENTICAL rules on Android (domain/Warranty.kt); both are checked against
// catalog/warranty_tests.json ("status" cases).

const KM_PER_MI = 1.609344;

function addMonths(iso, months) {
  const [y, m, d] = iso.split("-").map(Number);
  const t = new Date(Date.UTC(y, m - 1 + months, 1));
  const last = new Date(Date.UTC(t.getUTCFullYear(), t.getUTCMonth() + 1, 0)).getUTCDate();
  t.setUTCDate(Math.min(d, last));
  return t.toISOString().slice(0, 10);
}

const days = (a, b) => Math.round((Date.parse(b) - Date.parse(a)) / 86400000);
const clamp = (x) => Math.max(0, Math.min(1, x));

/**
 * item = {months, distance, unit}; ctx = {start_date, start_mileage, today, mileage, unit}.
 * Returns {state: "active" | "ended" | "unknown", ends_date, ends_d, left (0..1), ended_by: "date" | "distance" | null}.
 */
/** A coverage with this much or less left is "near" its end (an orange bar). */
export const NEAR = 0.15;

/**
 * How much of a coverage is left, by date or distance, whichever ends first.  Without the in-service date, a coverage with a
 * distance is still counted by the miles (needs_date tells the screen to ask for the date); one with years only is unknown
 * (D148).  near: active with NEAR or less left.
 */
export function status(item, ctx) {
  const unit = ctx.unit === "km" ? "km" : "mi";
  const out = { state: "unknown", ends_date: null, ends_d: null, left: null, ended_by: null,
    needs_date: !!item.months && !ctx.start_date, near: false };
  const parts = [];
  if (item.months && ctx.start_date) {
    const end = addMonths(ctx.start_date, item.months);
    out.ends_date = end;
    const total = days(ctx.start_date, end), left = days(ctx.today, end);
    parts.push(["date", total > 0 ? clamp(left / total) : 0, left <= 0]);
  }
  if (item.distance) {
    let d = item.distance;
    const u = item.unit || unit;
    if (u !== unit) d = Math.round(unit === "km" ? d * KM_PER_MI : d / KM_PER_MI);
    const end = (ctx.start_mileage || 0) + d;
    out.ends_d = end;
    if (ctx.mileage != null) parts.push(["distance", clamp((end - ctx.mileage) / d), ctx.mileage >= end]);
  }
  if (!parts.length) return out;
  const ended = parts.filter((p) => p[2]);
  if (ended.length) return { ...out, state: "ended", ended_by: ended[0][0], left: 0 };
  const left = Math.round(Math.min(...parts.map((p) => p[1])) * 1000) / 1000;
  return { ...out, state: "active", left, near: left <= NEAR };
}

/** "5 years / 60,000 mi", "15 years, any miles". */
export function termText(item) {
  const m = item.months || 0;
  const time = m ? (m % 12 === 0 ? `${m / 12} year${m === 12 ? "" : "s"}` : `${m} months`) : "";
  const dist = item.distance ? `${Number(item.distance).toLocaleString("en-US")} ${item.unit || "mi"}` : "";
  if (time && dist) return `${time} / ${dist}`;
  if (time) return `${time}, any ${item.unit === "km" ? "distance" : "miles"}`;
  return dist || "As printed";
}

/** The in-service date a warranty counts from: the purchase date of a vehicle bought new. */
export function inService(vehicle) {
  return vehicle && vehicle.purchase_type === "new" && vehicle.purchase_date ? vehicle.purchase_date : null;
}
