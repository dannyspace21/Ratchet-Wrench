// shopping.test.mjs — Smart Shopping search building (web app), checked
// against the SAME cases the Android app is tested with
// (catalog/shopping_tests.json).  Run:  node --test web/tests/
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { itemsFor, partQuery, retailerUrl, searchUrl, searchKind, searchNote, activeRetailers, retailersFor, storeGroups, listItemsFor, listItemQuery, asPartNumber, slug, vehicleOf } from "../js/shopping.js";

const root = new URL("../../", import.meta.url);
const catalog = JSON.parse(readFileSync(new URL("catalog/catalog.json", root), "utf8"));
const cases = JSON.parse(readFileSync(new URL("catalog/shopping_tests.json", root), "utf8"));
const ctx = (name) => cases.vehicles[name];

test("reminder searches match the shared cases", () => {
  for (const c of cases.reminders) {
    // (items also carry partNumber / vehicle for RockAuto: checked in the RockAuto tests below)
    const four = itemsFor(c.type_key, ctx(c.vehicle), catalog).map(({ label, query, exact, hint }) => ({ label, query, exact, hint }));
    assert.deepEqual(four, c.items, `${c.vehicle} / ${c.type_key}`);
  }
});

test("part searches prefer the exact part number", () => {
  for (const c of cases.parts) {
    assert.deepEqual(partQuery(c.part, ctx(c.vehicle).vehicle, c.type_label), { query: c.query, exact: c.exact });
  }
});

test("retailer links come from the catalog", () => {
  const byKey = Object.fromEntries(catalog.retailers.map((r) => [r.key, r]));
  for (const c of cases.urls) assert.equal(retailerUrl(byKey[c.retailer], c.query), c.url);
});

test("affiliate links: only when configured, approved for this platform and allowed by the user", () => {
  for (const c of cases.affiliates) assert.equal(retailerUrl(c.retailer, c.query, c.platform, c.allowed), c.url, c.name);
});

test("the shipped catalog has NO affiliate tracking switched on", () => {
  for (const r of catalog.retailers) {
    assert.equal(r.affiliate.enabled, false, r.key);
    for (const p of ["web", "desktop", "android"]) assert.equal(retailerUrl(r, "oil filter", p), searchUrl(r, "oil filter"), `${r.key} ${p}`);
  }
});

test("a commission can never change what is searched for", () => {
  for (const c of cases.affiliates) {
    const plain = searchUrl(c.retailer, c.query);
    const url = retailerUrl(c.retailer, c.query, c.platform, c.allowed);
    // The ordinary search address is always inside the link, unchanged (param: as the start; wrap: encoded inside).
    assert.ok(url.startsWith(plain) || url.includes(encodeURIComponent(plain)), c.name);
  }
});

test("retailer preferences: turned-off retailers hidden, preferred first", () => {
  assert.deepEqual(activeRetailers(catalog, { enabled: true, disabled: ["walmart"], preferred: "advance_auto" }).map((r) => r.key),
    ["advance_auto", "amazon", "ebay", "rockauto", "autozone", "oreilly", "napa", "revzilla", "partzilla", "cyclegear"]);
});

test("stores fit the vehicle: car stores for cars, motorcycle stores for motorcycles (shared cases)", () => {
  for (const c of cases.stores_by_kind) {
    const stores = retailersFor(catalog, c.kind, { enabled: true, disabled: c.disabled, preferred: c.preferred });
    assert.deepEqual(stores.map((r) => r.key), c.keys, c.name);
    assert.deepEqual(storeGroups(stores).map((g) => [g.key, g.stores.map((r) => r.key)]), c.groups, c.name);
  }
});

test("a known part number is searched on its own where the store sells by number (shared cases)", () => {
  for (const c of cases.part_number_urls) {
    const r = catalog.retailers.find((x) => x.key === c.retailer);
    assert.equal(searchUrl(r, c.query, { partNumber: c.part_number, vehicle: null }), c.url, c.retailer);
  }
});

// ---------------------------------------------------------------------------
// RockAuto (issue #20)
// ---------------------------------------------------------------------------
const rockauto = catalog.retailers.find((r) => r.key === "rockauto");

test("RockAuto is registered like the other retailers, and the newer stores follow it", () => {
  assert.deepEqual(catalog.retailers.map((r) => r.key), ["amazon", "walmart", "ebay", "advance_auto", "rockauto", "autozone", "oreilly", "napa", "revzilla", "partzilla", "cyclegear"]);
  assert.equal(rockauto.name, "RockAuto");
  assert.equal(rockauto.enabled, true);
  assert.equal(rockauto.icon, "cart");
  assert.match(rockauto.color, /^#[0-9a-f]{6}$/i);
  for (const f of ["search_url", "part_search_url", "catalog_url"]) assert.ok(rockauto[f].startsWith("https://www.rockauto.com/"), f);
  assert.ok(rockauto.part_search_url.includes("{q}"));
});

test("RockAuto has NO affiliate tracking and no tracking parameters in any link", () => {
  assert.equal(rockauto.affiliate.enabled, false);
  assert.deepEqual(rockauto.affiliate.params, {});
  for (const c of cases.rockauto.urls) for (const p of ["web", "desktop", "android"]) {
    const t = c.target ? { partNumber: c.target.part_number, vehicle: c.target.vehicle } : null;
    assert.equal(retailerUrl(rockauto, c.query, p, true, t), c.url, `${c.name} ${p}`);
  }
});

test("RockAuto links: part number, then vehicle page, then home (shared cases)", () => {
  for (const c of cases.rockauto.urls) {
    const t = c.target ? { partNumber: c.target.part_number, vehicle: c.target.vehicle } : null;
    assert.equal(searchKind(rockauto, c.query, t), c.kind, c.name);
    assert.equal(searchUrl(rockauto, c.query, t), c.url, c.name);
    assert.equal(searchNote(rockauto, c.query, t), rockauto.notes[c.kind], c.name);
  }
});

test("items carry the part number and vehicle RockAuto needs", () => {
  for (const c of cases.rockauto.item_targets) {
    const got = itemsFor(c.type_key, ctx(c.vehicle), catalog).map((i) => ({ label: i.label, part_number: i.partNumber, vehicle: i.vehicle }));
    assert.deepEqual(got, c.items, `${c.vehicle} / ${c.type_key}`);
  }
});

test("the other retailers ignore the part number and vehicle — their links are exactly what they were", () => {
  const target = { partNumber: "04152-YZZA1", vehicle: { year: 2015, make: "Lexus", model: "RC 350" } };
  for (const r of catalog.retailers.filter((x) => !x.part_search_url)) {
    assert.equal(searchKind(r, "oil filter", target), "search", r.key);
    assert.equal(searchUrl(r, "oil filter", target), searchUrl(r, "oil filter"), r.key);
    assert.equal(searchNote(r, "oil filter", target), null, r.key);
  }
});

test("part-number detection and RockAuto spelling", () => {
  assert.equal(asPartNumber(" 04152-YZZA1 "), "04152-YZZA1");
  assert.equal(asPartNumber("FL-2127"), "FL-2127");
  assert.equal(asPartNumber("oil filter"), null);   // two words
  assert.equal(asPartNumber("tires"), null);        // no digit
  assert.equal(asPartNumber("123"), null);          // too short to be a part number
  assert.equal(slug("  Range Rover (Sport) "), "range+rover+sport");
  assert.deepEqual(vehicleOf({ year: "2015", make: " Lexus ", model: "RC F" }), { year: 2015, make: "Lexus", model: "RC F" });
  assert.equal(vehicleOf({ make: "", model: "x" }), null);
});

test("Settings: RockAuto can be turned off and back on like the others", () => {
  const keys = (p) => activeRetailers(catalog, { enabled: true, disabled: [], preferred: null, ...p }).map((r) => r.key);
  assert.ok(keys({}).includes("rockauto"));
  assert.ok(!keys({ disabled: ["rockauto"] }).includes("rockauto"));
  assert.deepEqual(keys({ disabled: ["rockauto"] }), ["amazon", "walmart", "ebay", "advance_auto", "autozone", "oreilly", "napa", "revzilla", "partzilla", "cyclegear"]);   // the rest unchanged
  assert.equal(keys({ preferred: "rockauto" })[0], "rockauto");                                   // can be the preferred one
});

test("every shopping recipe points at real catalog types and specs", () => {
  const types = new Set(catalog.types.map((t) => t.key));
  const specs = new Set(catalog.specs.map((s) => s.key));
  for (const [type, items] of Object.entries(catalog.shopping)) {
    assert.ok(types.has(type), type);
    for (const it of items) for (const q of it.queries) for (const [, kind, key] of q.matchAll(/\{(spec|part):([a-z_]+)/g)) {
      assert.ok(kind === "spec" ? specs.has(key) : types.has(key), `${type}: ${q}`);
    }
  }
});

test("shopping-list lines from a reminder keep the known part number / spec", () => {
  for (const c of cases.list_items) {
    assert.deepEqual(listItemsFor(c.type_key, c.name, ctx(c.vehicle), catalog), c.items, `${c.vehicle} / ${c.type_key}`);
  }
});

test("shopping-list searches: part number, then spec, then vehicle", () => {
  for (const c of cases.list_queries) {
    assert.deepEqual(listItemQuery(c.item, ctx(c.vehicle).vehicle), { query: c.query, exact: c.exact });
  }
});
