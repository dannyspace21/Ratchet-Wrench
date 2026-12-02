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

/** Is this exactly a real calendar date written YYYY-MM-DD? */
export function validDate(text) {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(text || "");
  if (!m) return false;
  const [y, mo, d] = [Number(m[1]), Number(m[2]), Number(m[3])];
  const t = new Date(Date.UTC(y, mo - 1, d));
  return y >= 1886 && t.getUTCFullYear() === y && t.getUTCMonth() === mo - 1 && t.getUTCDate() === d;
}

/** Digits with thousands separators: "200000" -> "200,000" (anything that is not a digit is ignored). */
export function groupThousands(text) {
  const digits = String(text ?? "").replace(/\D/g, "");
  return digits.replace(/\B(?=(\d{3})+(?!\d))/g, ",");
}
