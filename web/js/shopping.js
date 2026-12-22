// shopping.js — Smart Shopping: turns what we know about a vehicle into a
// retailer search, e.g. "OEM 04152-YZZA1 oil filter" or "255/35R19 tires".
//
// Everything about retailers (names, search addresses, enabled, future
// affiliate settings) and about what to buy for each maintenance type comes
// from the shared catalog (catalog.json -> "retailers" and "shopping"), so
// no retailer address is written anywhere else in the app.
//
// Rules (identical on Android — see ShoppingTest / web/tests):
//   * the FIRST search template whose information is all known is used, so
//     exact part numbers beat descriptions;
//   * nothing is invented: a template needing a missing spec is skipped;
//   * a reminder type with no entry in the catalog has no shopping action.
// Searches only OPEN the retailer's own site/app; nothing is sent from here.
// This file has no page code, so it can be tested on its own (node --test).

/** The vehicle as retailer links need it: {year, make, model}, or null without a make. */
export function vehicleOf(v) {
  if (!v || !String(v.make || "").trim()) return null;
  const year = Number.parseInt(v.year, 10);
  return { year: Number.isFinite(year) ? year : null, make: String(v.make).trim(), model: String(v.model || "").trim() };
}

/** "year make model" — or null without at least make and model. */
export function yearMakeModel(v) {
  if (!v || !String(v.make || "").trim() || !String(v.model || "").trim()) return null;
  return [v.year, v.make, v.model].filter((x) => x !== null && x !== undefined && String(x).trim() !== "")
    .map((x) => String(x).trim()).join(" ");
}

/** The vehicle's saved part number for a part type (most recently updated first). */
function partNumber(parts, typeKey) {
  const list = (parts || []).filter((p) => !p.deleted_at && p.type_key === typeKey && String(p.part_number || "").trim())
    .sort((a, b) => String(b.updated_at || "").localeCompare(String(a.updated_at || "")));
  return list.length ? String(list[0].part_number).trim() : null;
}

function placeholder(name, ctx) {
  if (name === "ymm") return yearMakeModel(ctx.vehicle);
  const [kind, rest] = name.split(":");
  const [key, filter] = (rest || "").split("|");
  if (kind === "part") return partNumber(ctx.parts, key);
  if (kind === "spec") {
    const raw = String((ctx.specs || {})[key] ?? "").trim();
    if (!raw) return null;
    if (filter === "inches") { const m = raw.match(/\d+(?:\.\d+)?/); return m ? m[0] : null; }
    return raw;
  }
  return null;
}

/**
 * Fill one template; null if any of its information is missing.  `used`
 * (optional) collects the part number and spec values that went in.
 */
export function fill(template, ctx, used = null) {
  let missing = false;
  const out = template.replace(/\{([^}]+)\}/g, (_, name) => {
    const v = placeholder(name, ctx);
    if (v === null) { missing = true; return ""; }
    if (used && name.startsWith("part:")) used.part_number = v;
    if (used && name.startsWith("spec:")) {
      const key = name.slice(5).split("|")[0];
      // Specs like "oil_filter_part" hold an OEM part number; other specs
      // are kept as written in Specs (e.g. "26 in"), not the search form ("26").
      if (key.endsWith("_part")) used.part_number = v;
      else used.specs.push(String(ctx.specs[key]).trim());
    }
    return v;
  });
  return missing ? null : out.replace(/\s+/g, " ").trim();
}

/**
 * What to shop for a maintenance type.  ctx = {vehicle, specs: {key: value},
 * parts: [...]}.  Returns [{label, query, exact, hint}] — empty means "no
 * shopping action for this reminder".  exact = built from a part number or a
 * spec; hint = the spec key that would make a general search exact (or null).
 */
export function itemsFor(typeKey, ctx, catalog) {
  const recipe = (catalog.shopping || {})[typeKey];
  if (!recipe) return [];
  const seen = new Set();
  const items = [];
  for (const item of recipe) {
    for (const t of item.queries) {
      const used = { part_number: "", specs: [] };
      const q = fill(t, ctx, used);
      if (q === null) continue;
      if (!seen.has(q)) {
        seen.add(q);
        // A tip only when the search had to fall back to a general description.
        const exact = /\{(spec|part):/.test(t);
        // partNumber + vehicle: for retailers that can't take free text (RockAuto's part-number search / vehicle page).
        items.push({ label: item.label, query: q, exact, hint: !exact && item.needs ? item.needs : null,
          partNumber: used.part_number || null, vehicle: vehicleOf(ctx.vehicle) });
      }
      break;
    }
  }
  return items;
}

// ---------------------------------------------------------------------------
// Shopping list
// ---------------------------------------------------------------------------
/**
 * Shopping-list lines for a reminder: one per thing to buy, with the OEM
 * part number and/or spec that is KNOWN (never guessed).  A reminder type
 * with nothing in the catalog becomes a single line named after it.
 * Returns [{description, part_number, spec, type_key}].
 */
export function listItemsFor(typeKey, name, ctx, catalog) {
  const recipe = (catalog.shopping || {})[typeKey];
  if (!recipe) return [{ description: name, part_number: "", spec: "", type_key: typeKey }];
  return recipe.map((item) => {
    for (const t of item.queries) {
      const used = { part_number: "", specs: [] };
      if (fill(t, ctx, used) === null) continue;
      return { description: item.label, part_number: used.part_number, spec: used.specs.join(" / "), type_key: typeKey };
    }
    return { description: item.label, part_number: "", spec: "", type_key: typeKey };
  });
}

/** Search text for a shopping-list line: part number, else spec + description, else vehicle + description. */
export function listItemQuery(item, vehicle) {
  const pn = String(item.part_number || "").trim();
  const what = String(item.description || "").trim();
  if (pn) return { query: `${pn} ${what}`.trim(), exact: true };
  const spec = String(item.spec || "").trim();
  if (spec) return { query: `${spec} ${what}`.trim(), exact: true };
  const ymm = yearMakeModel(vehicle);
  return { query: ymm ? `${ymm} ${what}` : what, exact: false };
}

/** Search text for one saved part: the exact part number when there is one. */
export function partQuery(part, vehicle, typeLabel) {
  const number = String(part.part_number || "").trim();
  if (number) return { query: number, exact: true };
  const what = String(part.name || "").trim() || typeLabel;
  const ymm = yearMakeModel(vehicle);
  return { query: ymm ? `${ymm} ${what}` : what, exact: false };
}

// ---------------------------------------------------------------------------
// Affiliate links (catalog/affiliates.json; all OFF unless the administrator
// configured an approved program for this platform).  They are applied ONLY
// here, after the search text is final, so a commission can never change
// what is searched for or which products are suggested.
// ---------------------------------------------------------------------------
/** Is an affiliate link used for this retailer here?  platform: web | desktop | android. */
export function affiliateOn(retailer, platform, allowed = true) {
  const a = retailer.affiliate || {};
  if (!allowed || !platform || !a.enabled || !(a.platforms || []).includes(platform)) return false;
  if (a.method === "wrap") return typeof a.wrap === "string" && a.wrap.startsWith("https://") && a.wrap.includes("{url}");
  const params = Object.values(a.params || {});
  return params.length > 0 && params.every((v) => String(v).trim() !== "");
}

// ---------------------------------------------------------------------------
// Retailers that can't take free text (RockAuto).  A retailer in the catalog may have:
//   part_search_url — an address taking an OEM / maker PART NUMBER ({q});
//   catalog_url     — the base of the vehicle's page: <base><make>,<year>[,<model>];
//   search_url      — then only its home page.
// Link priority: the exact part number, else the vehicle's page (needs a make
// AND a year), else the home page.  Retailers with neither field are
// searched with the text, as always.  Same rules on Android (Shopping.kt).
// ---------------------------------------------------------------------------
const PART_NUMBER_RE = /^(?=.*\d)[A-Za-z0-9][A-Za-z0-9\-./]{3,29}$/;

/** Text that is a single part number (typed into the search box), else null. */
export function asPartNumber(text) {
  const t = String(text || "").trim();
  return PART_NUMBER_RE.test(t) ? t : null;
}

function partNumberFor(query, target) {
  const pn = String(target?.partNumber || "").trim();
  return pn || asPartNumber(query);
}

/** RockAuto-style spelling: lower case, spaces as "+", only letters, digits and + . - */
export function slug(text) {
  return String(text || "").trim().toLowerCase().replace(/\s+/g, "+").replace(/[^a-z0-9+.\-]/g, "");
}

/** Which kind of address this will be: "search" (ordinary), "part", "vehicle" or "home". */
export function searchKind(retailer, query, target = null) {
  if (!retailer.part_search_url && !retailer.catalog_url) return "search";
  if (retailer.part_search_url && partNumberFor(query, target)) return "part";
  if (retailer.search_url.includes("{q}")) return "search";   // e.g. Partzilla: words work too
  const v = target?.vehicle;
  if (retailer.catalog_url && v && slug(v.make) && Number.isFinite(Number(v.year)) && v.year) return "vehicle";
  return "home";
}

/** The ordinary search address — exactly what was asked for, no tracking. target = {partNumber, vehicle:{year, make, model}} (optional). */
export function searchUrl(retailer, query, target = null) {
  switch (searchKind(retailer, query, target)) {
    case "part": return retailer.part_search_url.replace("{q}", encodeURIComponent(partNumberFor(query, target)));
    case "vehicle": {
      const v = target.vehicle;
      const path = [slug(v.make), String(Math.trunc(Number(v.year)))];
      if (slug(v.model)) path.push(slug(v.model));
      return retailer.catalog_url + path.join(",");
    }
    case "home": return retailer.search_url;
    default: return retailer.search_url.replace("{q}", encodeURIComponent(query));
  }
}

/** The one-line explanation shown under a retailer's button when its address isn't a plain search (or null). */
export function searchNote(retailer, query, target = null) {
  return (retailer.notes || {})[searchKind(retailer, query, target)] || null;
}

/**
 * The address a retailer button opens.  Without an active affiliate set-up
 * this is the ordinary search address.  With one: "param" adds the
 * program's parameters (e.g. Amazon's tag=); "wrap" puts the ordinary
 * address inside the program's link (e.g. Impact's ...?u={url}).
 */
export function retailerUrl(retailer, query, platform = null, allowed = true, target = null) {
  const plain = searchUrl(retailer, query, target);
  if (!affiliateOn(retailer, platform, allowed)) return plain;
  const a = retailer.affiliate;
  if (a.method === "wrap") return a.wrap.replace("{url}", encodeURIComponent(plain));
  const extra = Object.entries(a.params).map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(String(v).trim())}`).join("&");
  return plain + (plain.includes("?") ? "&" : "?") + extra;
}

/** Where this web page is running: the desktop app (on this computer) or a server. */
export function webPlatform(hostname = globalThis.location?.hostname || "") {
  return hostname === "127.0.0.1" || hostname === "localhost" ? "desktop" : "web";
}

// ---------------------------------------------------------------------------
// This browser's preferences (kept only here, like the theme; never synced).
// ---------------------------------------------------------------------------
const KEY = "rw-smart-shopping";

export function prefs() {
  try {
    const p = JSON.parse(localStorage.getItem(KEY) || "{}");
    return { enabled: p.enabled !== false, disabled: Array.isArray(p.disabled) ? p.disabled : [], preferred: p.preferred || null,
      affiliate: p.affiliate !== false };
  } catch { return { enabled: true, disabled: [], preferred: null, affiliate: true }; }
}

export function savePrefs(p) {
  try { localStorage.setItem(KEY, JSON.stringify(p)); } catch { /* storage blocked: defaults apply */ }
}

/** Retailers to offer: enabled in the catalog and not turned off here, preferred one first. */
export function activeRetailers(catalog, p = prefs()) {
  const list = (catalog.retailers || []).filter((r) => r.enabled && !p.disabled.includes(r.key));
  return list.sort((a, b) => (a.key === p.preferred ? -1 : b.key === p.preferred ? 1 : 0));
}

/**
 * The stores for one vehicle: a store with "kinds" in the catalog is only offered for those (car | motorcycle).
 * kind unknown (an item for no vehicle) = every store.
 */
export function retailersFor(catalog, kind = null, p = prefs()) {
  return activeRetailers(catalog, p).filter((r) => !kind || !r.kinds?.length || r.kinds.includes(kind));
}

/** Stores in their groups: [{key: "car" | "motorcycle" | "general", stores}], the specialists first, no empty groups. */
export function storeGroups(stores) {
  const group = (r) => r.kinds?.length === 1 ? r.kinds[0] : "general";
  return ["car", "motorcycle", "general"].map((key) => ({ key, stores: stores.filter((r) => group(r) === key) })).filter((g) => g.stores.length);
}
