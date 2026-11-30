// The record classes and which service types each offers (issue #18) — read from the shared catalog, as the phone does.
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { KIND_ORDER, KIND_LABELS, knownKind, kindClass, kindLabel, typesFor, defaultKindFor, proposeKind } from "../js/kinds.js";

const catalog = JSON.parse(readFileSync(new URL("../../catalog/catalog.json", import.meta.url), "utf8"));
const keys = (kind, vehicle = "car", keep = null) => typesFor(catalog, kind, vehicle, keep).map((t) => t.key);

test("four classes, the owner's names", () => {
  assert.deepEqual(KIND_ORDER, ["maintenance", "repair", "inspection", "expense"]);
  assert.deepEqual(catalog.entry_kinds.map((k) => k.key), KIND_ORDER);
  for (const k of catalog.entry_kinds) assert.equal(KIND_LABELS[k.key], k.label);
  assert.equal(kindLabel("expense"), "Ownership expense");
});

test("the owner's decisions about where types belong", () => {
  assert.deepEqual(keys("expense"), ["detailing", "registration", "insurance", "custom"].sort((a, b) => keys("expense").indexOf(a) - keys("expense").indexOf(b)));
  assert.ok(["registration", "insurance", "detailing"].every((t) => keys("expense").includes(t) && !keys("maintenance").includes(t) && !keys("repair").includes(t)));
  assert.ok(keys("maintenance").includes("scheduled_service") && !keys("repair").includes("scheduled_service"));
  assert.ok(keys("repair").includes("recall") && !keys("maintenance").includes("recall"));
  assert.ok(keys("inspection").includes("inspection") && keys("inspection").includes("emissions"));
  // Placed one by one by the owner (issue #18): wear items are maintenance, things that fail or break are repair — each in ONE kind.
  assert.ok(["oil_filter", "cabin_filter", "air_filter", "brake_pads"].every((t) => keys("maintenance").includes(t) && !keys("repair").includes(t)));
  assert.ok(["water_pump", "dash_crack", "seat_upholstery", "window_regulator", "rewiring", "abs"].every((t) => keys("repair").includes(t) && !keys("maintenance").includes(t)));
  assert.ok(keys("maintenance").includes("interior_light") && keys("inspection").includes("tire_pressure"));
  for (const t of catalog.types.filter((x) => x.key !== "custom")) assert.equal(t.kinds.length, 1, `${t.key} sits in exactly one kind`);
  assert.ok(!keys("expense").includes("parking") && !keys("expense").includes("tolls"));            // out of scope
});

test("vehicle kind still filters, and an edited record keeps its saved type", () => {
  assert.ok(!keys("maintenance", "car").includes("chain_lube"));
  assert.ok(keys("maintenance", "motorcycle").includes("chain_lube"));
  assert.ok(!keys("maintenance").includes("insurance"));
  assert.ok(keys("maintenance", "car", "insurance").includes("insurance"));   // old "maintenance insurance" stays editable as saved
});

test("unknown classes (from a newer app) display as maintenance and never disappear", () => {
  assert.equal(knownKind("parking"), "maintenance");
  assert.equal(kindClass("inspection"), "inspect");
  assert.equal(kindClass(undefined), "maint");
  assert.equal(defaultKindFor(catalog, "recall"), "repair");
  assert.equal(defaultKindFor(catalog, "insurance"), "expense");
});

test("review my old entries proposes only the owner's decisions (shared cases with the phone)", () => {
  const cases = JSON.parse(readFileSync(new URL("../../catalog/review_tests.json", import.meta.url), "utf8")).cases;
  for (const c of cases) assert.equal(proposeKind(catalog, c.type_key, c.kind), c.expect, `${c.type_key} saved as ${c.kind}`);
});
