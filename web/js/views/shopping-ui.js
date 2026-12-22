// shopping-ui.js — the Smart Shopping dialog and its small buttons.
//
// The dialog lists what to buy (e.g. "Engine oil", "Oil filter"), each with
// an editable search box and one button per retailer.  A button opens the
// retailer's own website in a new tab — nothing is embedded or sent from
// here, and nothing in the vehicle's records changes.

import { api } from "../api.js";
import { h, icon, modal } from "../ui.js";
import { activeRetailers, affiliateOn, itemsFor, partQuery, prefs, retailersFor, retailerUrl, savePrefs, storeGroups, vehicleOf, webPlatform, yearMakeModel } from "../shopping.js";

/** Specs and parts of a vehicle, in the shape shopping.js expects. */
export async function shoppingContext(v) {
  const [specs, parts] = await Promise.all([api(`/api/specs?vehicle_id=${v.id}`), api(`/api/parts?vehicle_id=${v.id}`)]);
  return { vehicle: v, specs: Object.fromEntries(specs.map((s) => [s.key, s.value])), parts };
}

/** The retailer's logo on a small white chip (the name beside it is what screen readers read), or the cart icon when none is shipped. */
const LOGOS = new Set(["amazon", "walmart", "ebay", "advance_auto", "rockauto", "autozone", "oreilly", "napa", "revzilla", "partzilla", "cyclegear"]);
const WIDE_LOGOS = new Set(["rockauto", "oreilly", "revzilla", "cyclegear"]);
const GROUP_NAMES = { car: "Car parts stores", motorcycle: "Motorcycle stores", general: "General stores" };
export function retailerLogo(r) {
  if (!LOGOS.has(r.key)) return icon("u-" + (r.icon || "cart"));
  return h("span", { class: "retailer-chip" + (WIDE_LOGOS.has(r.key) ? " wide" : ""), "aria-hidden": "true" },
    h("img", { src: `img/retailers/${r.key}.png`, alt: "" }));
}

/** Is Smart Shopping switched on in this browser (and is there a retailer)? */
export function shoppingOn(catalog) {
  return prefs().enabled && activeRetailers(catalog).length > 0;
}

/** The dialog.  items = [{label, query, exact, hint}]; kind = the vehicle's (car | motorcycle), or null when there is no vehicle. */
export function openShopping(title, items, catalog, kind = null) {
  const stores = retailersFor(catalog, kind);
  const specLabel = Object.fromEntries(catalog.specs.map((s) => [s.key, s.label]));
  const platform = webPlatform();
  const allowed = prefs().affiliate;
  const url = (r, q, it) => retailerUrl(r, q, platform, allowed, { partNumber: it.partNumber, vehicle: it.vehicle });
  const paid = stores.filter((r) => affiliateOn(r, platform, allowed));
  const panels = items.map((it) => {
    const box = h("input", { class: "input", value: it.query, maxlength: 200, "aria-label": `Search for ${it.label}` });
    const buttons = stores.map((r) => {
      const isPaid = paid.includes(r);
      const a = h("a", { class: "btn small shop-retailer", target: "_blank", rel: isPaid ? "noopener noreferrer sponsored" : "noopener noreferrer",
        href: url(r, it.query, it) }, retailerLogo(r), r.name, isPaid ? h("span", { class: "muted small" }, " · affiliate") : null);
      // Accent colour via the style API (the page's CSP forbids inline style attributes).
      if (/^#[0-9a-f]{3,8}$/i.test(r.color || "")) a.style.setProperty("--retailer", r.color);
      // Remember the last retailer used as the preferred one (listed first next time).
      a.addEventListener("click", () => { const p = prefs(); p.preferred = r.key; savePrefs(p); });
      a.dataset.key = r.key;
      return a;
    });
    // The search text can be adjusted before opening a retailer.
    const refreshLinks = () => {
      const q = box.value.trim() || it.query;
      // Typing a part number into the box is what RockAuto's part-number search uses (the item's own number only counts while the box is unchanged).
      const target = { partNumber: q === it.query ? it.partNumber : null, vehicle: it.vehicle };
      for (const a of buttons) a.href = retailerUrl(stores.find((r) => r.key === a.dataset.key), q, platform, allowed, target);
    };
    box.addEventListener("input", refreshLinks);
    refreshLinks();
    return h("div", { class: "shop-item" },
      items.length === 1 ? h("strong", {}, it.label) : null,
      box,
      it.hint ? h("p", { class: "muted small" }, `Tip: add “${specLabel[it.hint] || it.hint}” in Specs for an exact search.`) : null,
      storeGroups(stores).map((g) => h("div", { class: "shop-group" }, h("span", { class: "muted small" }, GROUP_NAMES[g.key]),
        h("div", { class: "shop-grid" }, buttons.filter((a) => g.stores.some((r) => r.key === a.dataset.key))))),
      stores.length ? null : h("p", { class: "muted" }, "No store for this vehicle is turned on. Turn one on in Settings → Smart Shopping."));
  });
  // Several things to buy: one shown at a time, picked at the top.  Each keeps its own search text.
  let shown = 0;
  const tabs = items.map((it, i) => h("button", { type: "button", "aria-pressed": String(i === 0), onclick: () => {
    if (i === shown) return;
    panels[i].classList.remove("slide-in", "slide-back");
    panels[i].classList.add(i > shown ? "slide-in" : "slide-back");
    shown = i;
    panels.forEach((p, n) => { p.hidden = n !== i; });
    tabs.forEach((t, n) => t.setAttribute("aria-pressed", String(n === i)));
  } }, it.label));
  panels.forEach((p, n) => { p.hidden = n !== 0; });
  const car = yearMakeModel(items[0]?.vehicle);
  return modal({ title, body: h("div", { class: "stack" }, car ? h("p", { class: "muted small" }, car) : null,
    tabs.length > 1 ? h("div", { class: "seg shop-tabs", role: "group", "aria-label": "What to shop for" }, tabs) : null, panels,
    h("p", { class: "muted small" }, "Opens the retailer's website in a new tab. Check that the product fits your vehicle before buying. Nothing in your records changes. Retailer logos belong to their owners and appear only to identify each store."),
    // Required disclosure, shown whenever an affiliate link is on screen.
    paid.length ? h("p", { class: "small affiliate-note" }, ...paid.map((r) => r.affiliate.disclosure + " "),
      "Searches are the same with or without it — commissions never decide what's suggested. You can turn affiliate links off in Settings → Smart Shopping.") : null),
  actions: [{ label: "Close", value: null }] });
}

/** "Find Products" for a reminder — or null when this reminder has nothing to shop for. */
export function reminderShopButton(r, ctx, catalog, labelText = "Find Products") {
  if (!shoppingOn(catalog)) return null;
  const items = itemsFor(r.type_key, ctx, catalog);
  if (!items.length) return null;
  const name = r.title || (catalog.types.find((t) => t.key === r.type_key) || {}).label || "this reminder";
  return h("button", { class: "btn small ghost shop-btn", type: "button", "aria-label": `Find Products for ${name}`, title: "Find Products",
    onclick: (e) => { e.stopPropagation(); openShopping(`Find Products — ${name}`, items, catalog, ctx.vehicle?.kind); },
    onkeydown: (e) => e.stopPropagation() }, icon("u-cart"), labelText);
}

/** "Find Products" for one saved part (the exact part number when there is one). */
export function partShopButton(p, v, catalog) {
  if (!shoppingOn(catalog)) return null;
  const typeLabel = (catalog.types.find((t) => t.key === p.type_key) || {}).label || "Part";
  const { query, exact } = partQuery(p, v, typeLabel);
  return h("button", { class: "btn small", type: "button", "aria-label": `Shop for ${p.name || typeLabel}`,
    onclick: () => openShopping(`Shop — ${p.name || typeLabel}`, [{ label: p.name || typeLabel, query, exact, hint: null,
      partNumber: String(p.part_number || "").trim() || null, vehicle: vehicleOf(v) }], catalog, v.kind) },
  icon("u-cart"), "Find Products");
}
