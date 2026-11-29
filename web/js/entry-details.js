// entry-details.js — the optional extras on a history entry (issue #18): an itemized cost (parts / labor / other) and the
// parts the owner says were installed.  Plain functions, no page code, so they can be tested against the shared cases in
// catalog/entry_detail_tests.json (the phone and the PDF report write the same lines).

export const ORIGIN_LABEL = { oem: "OEM", aftermarket: "aftermarket" };

/** The total of whatever amounts were given (null when none were: "not itemized" is never $0.00). */
export function sumCents(...values) {
  const given = values.filter((v) => v !== null && v !== undefined);
  return given.length ? given.reduce((s, v) => s + v, 0) : null;
}

/** "Parts $45.00 | Labor $120.00" — only what was itemized.  `fmt(cents)` formats an amount. */
export function breakdownLine(parts, labor, other, fmt) {
  return [["Parts", parts], ["Labor", labor], ["Other", other]]
    .filter(([, c]) => c !== null && c !== undefined).map(([label, c]) => `${label} ${fmt(c)}`).join(" | ");
}

/** "2 x Brake pad set (Akebono, ACT1234, aftermarket) - $45.00 each" — exactly what the owner entered, nothing added. */
export function partLine(p, fmt) {
  const qty = p.quantity || 1;
  let text = qty > 1 ? `${qty} x ${p.name}` : p.name;
  const details = [(p.brand || "").trim(), (p.part_number || "").trim(), ORIGIN_LABEL[p.origin] || ""].filter(Boolean);
  if (details.length) text += ` (${details.join(", ")})`;
  if (p.unit_cost_cents !== null && p.unit_cost_cents !== undefined) text += ` - ${fmt(p.unit_cost_cents)}${qty > 1 ? " each" : ""}`;
  return text;
}

/** What the parts add up to (quantity x unit cost, only for parts that have a unit cost); null if none has one. */
export function partsTotal(parts) {
  return sumCents(...parts.filter((p) => p.unit_cost_cents !== null && p.unit_cost_cents !== undefined)
    .map((p) => p.unit_cost_cents * (p.quantity || 1)));
}
