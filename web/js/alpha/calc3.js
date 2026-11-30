// alpha/calc3.js — Alpha phase 3a (issue #16): Parts intelligence, in four levels of certainty.  Pure functions, tested against
// catalog/alpha_phase3_tests.json (made by an independent Python reference); the phone (AlphaCalc3.kt) must give the same answers.
//
//   * Component = the same as phase 2: a record's type, or its exact custom name.  A saved part belongs to its own type (a "custom" saved
//     part is its own exact name); a spec belongs to the type the catalog links it to.
//   * Level 1, confirmed installed: every undeleted part on a record in view, newest record first.
//   * Level 2, mentioned: a record's free-text "Parts used", verbatim, for records in view, when not blank.  Never parsed.
//   * Level 3, compatible or reference: saved part numbers and part-number specs, each with its source.  NEVER reported as installed.
//     Not tied to the records in view (they are not history), but the system filter applies.  Flagged "matches installed" only when the
//     A saved part whose number equals a spec's number in the same component is dropped (the app saves a part for every part-number spec);
//     the spec stays, because it carries the source.  Flagged "matches installed" only when the number equals an installed part's number after removing everything that is not a letter or digit and ignoring case (4+ characters).
//   * Level 4, unknown: the component has records in view and no level 1, 2 or 3 information.
// Nothing here touches the Metrics tab.

import { componentKey, componentLabel } from "./calc2.js";
import { systemOf } from "./calc.js";

const compare = (a, b) => (a < b ? -1 : a > b ? 1 : 0);
export const normPart = (s) => (s || "").toUpperCase().replace(/[^A-Z0-9]/g, "");
const systemOfKey = (key, catalog) => (key.startsWith("custom:") ? "Other" : systemOf(key, catalog));

export function partsView(list, entryParts, savedParts, specs, catalog, system) {
  const label = (k) => catalog.types.find((t) => t.key === k)?.label || k;
  const specLabel = new Map(catalog.specs.map((s) => [s.key, s.label]));
  const specType = new Map((catalog.spec_parts || []).map((sp) => [sp.spec, sp.type_key]));
  const comps = new Map();
  const comp = (key, lab) => {
    let c = comps.get(key);
    if (!c) { c = { key, label: lab, system: systemOfKey(key, catalog), n: 0, installed: [], mentioned: [], reference: [] }; comps.set(key, c); }
    return c;
  };
  const inView = new Map(list.map((e) => [e.id, e]));
  for (const e of list) {
    const c = comp(componentKey(e), componentLabel(e, catalog));
    c.n++;
    const text = (e.parts_used || "").trim();
    if (text) c.mentioned.push({ entryId: e.id, date: e.date, text });
  }
  const withParts = new Set();
  for (const p of entryParts) {
    if (p.deleted_at || !inView.has(p.entry_id)) continue;
    const e = inView.get(p.entry_id);
    withParts.add(e.id);
    comp(componentKey(e), componentLabel(e, catalog)).installed.push({
      id: p.id, entryId: e.id, date: e.date, mileage: e.mileage ?? null, name: p.name || "", brand: p.brand || "", partNumber: p.part_number || "",
      origin: p.origin || "unknown", quantity: p.quantity || 1, unitCents: p.unit_cost_cents ?? null });
  }
  for (const p of savedParts) {
    if (p.deleted_at) continue;
    let c;
    if (p.type_key === "custom") { const nm = (p.name || "").trim(); c = comp("custom:" + nm, nm || "Custom / other"); }
    else c = comp(p.type_key, label(p.type_key));
    c.reference.push({ kind: "saved", id: p.id, label: (p.name || "").trim() || label(p.type_key), value: p.part_number || "", brand: p.brand || "", source: "saved", matchesInstalled: null });
  }
  for (const s of specs) {
    if (s.deleted_at || !specType.has(s.key) || !(s.value || "").trim()) continue;
    const tk = specType.get(s.key);
    comp(tk, label(tk)).reference.push({ kind: "spec", id: s.id, label: specLabel.get(s.key) || s.key, value: s.value.trim(), brand: "", source: s.source, matchesInstalled: null });
  }
  const rows = [];
  for (const c of comps.values()) {
    if (system && c.system !== system) continue;
    // The app saves a part for every part-number spec, so a saved part with the same number as a spec in the same component is the same
    // fact shown twice: keep the spec (it carries the source).
    const specNumbers = new Set(c.reference.filter((r) => r.kind === "spec" && normPart(r.value).length >= 4).map((r) => normPart(r.value)));
    c.reference = c.reference.filter((r) => !(r.kind === "saved" && normPart(r.value).length >= 4 && specNumbers.has(normPart(r.value))));
    c.installed.sort((a, b) => compare(b.date, a.date) || compare(b.id, a.id));
    c.mentioned.sort((a, b) => compare(b.date, a.date) || compare(b.entryId, a.entryId));
    c.reference.sort((a, b) => (a.kind === "saved" ? 0 : 1) - (b.kind === "saved" ? 0 : 1) || compare(a.label, b.label) || compare(a.id, b.id));
    for (const r of c.reference) {
      const n = normPart(r.value);
      if (n.length >= 4) r.matchesInstalled = c.installed.find((ip) => normPart(ip.partNumber) === n)?.id ?? null;
    }
    if (c.installed.length) c.level = 1; else if (c.mentioned.length) c.level = 2; else if (c.reference.length) c.level = 3; else if (c.n) c.level = 4; else continue;
    rows.push(c);
  }
  rows.sort((a, b) => a.level - b.level || b.n - a.n || compare(a.key, b.key));
  return { coverage: { records: list.length, withParts: withParts.size }, rows };
}
