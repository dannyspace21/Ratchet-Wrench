// inputs.js — the typing rules for dates and mileage, as plain functions (no page code) so they are tested on their own.
// The phone has the same rules in ui/InputFormat.kt; both are checked by the same table of cases.

/**
 * A date as you type it: digits only, with the dashes put in for you (20241015 -> 2024-10-15).  `previous` is the text before this
 * keystroke: deleting just the dash would be put straight back, so it deletes the digit before it instead.
 */
export function formatDateDigits(raw, previous = "") {
  let digits = String(raw).replace(/\D/g, "").slice(0, 8);
  const before = String(previous).replace(/\D/g, "").slice(0, 8);
  if (String(raw).length < String(previous).length && digits === before && digits.length) digits = digits.slice(0, -1);
  return digits.replace(/^(\d{4})(\d)/, "$1-$2").replace(/^(\d{4}-\d{2})(\d)/, "$1-$2");
}

/**
 * Where the cursor goes after [formatDateDigits] changed the text: just after the same number of digits it was after before.  (Setting
 * the new text must not leave the cursor where it was, or after the year and one digit of the month it would sit left of that digit.)
 */
export function dateCaret(raw, selStart, formatted) {
  const total = (formatted.match(/\d/g) || []).length;
  const want = Math.min((String(raw).slice(0, selStart).match(/\d/g) || []).length, total);
  let pos = 0, seen = 0;
  while (pos < formatted.length && seen < want) { if (/\d/.test(formatted[pos])) seen++; pos++; }
  return pos;
}

/** Is this exactly a real calendar date written YYYY-MM-DD? */
export function validDate(text) {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(text || "");
  if (!m) return false;
  const [y, mo, d] = [Number(m[1]), Number(m[2]), Number(m[3])];
  const t = new Date(Date.UTC(y, mo - 1, d));
  return y >= 1886 && t.getUTCFullYear() === y && t.getUTCMonth() === mo - 1 && t.getUTCDate() === d;
}

/**
 * The earliest date a vehicle's records can have (issue #64): the model year minus one, because models are released for the following
 * year (a 2026 car can have a 2025 record, not a 2024 one).  null when the year is not known.
 */
export function earliestDate(year) {
  const y = Number(year);
  return Number.isInteger(y) && y >= 1886 ? `${y - 1}-01-01` : null;
}

/**
 * What is wrong with a date as typed, or "": "incomplete" (not all of YYYY-MM-DD yet), "not_real" (no such day), "too_early" (before
 * `min`) or "future" (after `max`).  Shared cases with the phone: catalog/input_format_tests.json (date_problems).
 */
export function dateProblem(text, { min = null, max = null } = {}) {
  const v = String(text || "");
  if (!v) return "";
  if (v.length < 10) return "incomplete";
  if (!validDate(v)) return "not_real";
  if (min && v < min) return "too_early";
  if (max && v > max) return "future";
  return "";
}

/** Digits with thousands separators: "200000" -> "200,000" (anything that is not a digit is ignored). */
export function groupThousands(text) {
  const digits = String(text ?? "").replace(/\D/g, "");
  return digits.replace(/\B(?=(\d{3})+(?!\d))/g, ",");
}

/**
 * A money box as typed: digits and one decimal point, at most two decimals, no leading zeros ("$1,234.567" -> "1234.56").
 * Same cases as the phone (catalog/input_format_tests.json, money_typing).
 */
export function moneyDigits(text) {
  let out = "", dot = false, decimals = 0;
  for (const ch of String(text ?? "")) {
    if (ch === "." && !dot) { dot = true; out += "."; }
    else if (/\d/.test(ch) && !dot) out += ch;
    else if (/\d/.test(ch) && dot && decimals < 2) { out += ch; decimals++; }
  }
  const whole = out.split(".")[0];
  const trimmed = whole.replace(/^0+/, "") || (whole ? "0" : "");
  return dot ? `${trimmed}.${out.split(".")[1]}` : trimmed;
}

/** An amount shown with thousands separators: "21500.5" -> "21,500.5" (money_typing "shown"). */
export function groupMoney(text) {
  const raw = moneyDigits(text);
  const [whole, dec] = raw.split(".");
  return groupThousands(whole) + (raw.includes(".") ? `.${dec}` : "");
}

/** When a money box is left: two decimals ("21500" -> "21500.00", "." -> ""), money_final in the shared cases. */
export function moneyFinal(text) {
  const raw = moneyDigits(text);
  if (!raw || raw === ".") return "";
  const [whole, dec = ""] = raw.split(".");
  return `${whole || "0"}.${dec.padEnd(2, "0")}`;
}
