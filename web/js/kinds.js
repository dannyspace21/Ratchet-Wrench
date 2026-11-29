// kinds.js — the classes of history entry (issue #18): Maintenance, Repair, Inspection, Ownership expense.
//
// The list and which service types are offered under which class come from the shared catalog
// (catalog/build_catalog.py -> entry_kinds / types[].kinds), the same file the phone reads.  `kinds` only decides what the
// Add Entry form offers: an old record keeps whatever class it was saved with.  No page code here (testable with node --test).

export const KIND_ORDER = ["maintenance", "repair", "inspection", "expense"];
export const KIND_LABELS = { maintenance: "Maintenance", repair: "Repair", inspection: "Inspection", expense: "Ownership expense" };
// Plural, for filters and totals.
export const KIND_PLURAL = { maintenance: "Maintenance", repair: "Repairs", inspection: "Inspections", expense: "Ownership expenses" };
const CLASS = { maintenance: "maint", repair: "repair", inspection: "inspect", expense: "expense" };
const SEG_ICON = { maintenance: "u-maintenance", repair: "u-repair", inspection: "t-inspection", expense: "t-insurance" };

/** Unknown / missing classes (e.g. from a newer app) are shown as Maintenance, never dropped. */
export const knownKind = (k) => (KIND_ORDER.includes(k) ? k : "maintenance");
export const kindLabel = (k) => KIND_LABELS[knownKind(k)];
export const kindClass = (k) => CLASS[knownKind(k)];
export const kindIcon = (k) => SEG_ICON[knownKind(k)];

/** Types offered under a class for one vehicle kind ("car" | "motorcycle"); `keep` (a type already saved on the record being edited) is always included. */
export function typesFor(catalog, kind, vehicleKind, keep = null) {
  return catalog.types.filter((t) => (t.applies_to === "both" || t.applies_to === vehicleKind)
    && ((t.kinds || ["maintenance", "repair"]).includes(kind) || t.key === keep));
}

/** The class a brand-new record for this type should start as (first class the type allows). */
export const defaultKindFor = (catalog, typeKey) => (catalog.types.find((t) => t.key === typeKey)?.kinds || ["maintenance"])[0];

/**
 * "Review my old entries" (issue #18, phase 7): the class an OLD record might belong in, or null.  Only a PROPOSAL — the owner
 * confirms each change; nothing is reclassified on its own.  Only the owner's decisions are proposed: Inspection and Ownership
 * expense types (insurance, registration, detailing, inspections, emissions) and recalls as repairs.  Shared cases: catalog/review_tests.json.
 */
export function proposeKind(catalog, typeKey, currentKind) {
  const t = catalog.types.find((x) => x.key === typeKey);
  if (!t || !t.kinds || !t.kinds.length) return null;
  if (t.kinds.includes(knownKind(currentKind))) return null;       // already valid for its type
  const target = t.kinds[0];
  return target === "inspection" || target === "expense" || typeKey === "recall" ? target : null;
}
