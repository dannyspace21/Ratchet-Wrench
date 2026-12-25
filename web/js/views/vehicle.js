// vehicle.js — one vehicle's page (with tabs) and the add/edit vehicle form.

import { durText } from "../jobtime.js";
import { api, getCatalog, getMe } from "../api.js";
import { KIND_ORDER, KIND_PLURAL, kindIcon } from "../kinds.js";
import {
  h, mount, icon, typeBadge, kindPill, money, miles, dateText, today, vehicleName, vehicleFull, emptyState, field,
  segmented, modal, confirmBox, toast, showError, parseIntOrNull, parseMoney, moneyField, dateField, mileageField, filePicker,
} from "../ui.js";
import { reminderItem } from "./dashboard.js";
import { partShopButton, reminderShopButton, shoppingContext } from "./shopping-ui.js";
import { addPartToList, addReminderToList } from "./shopping-list.js";
import { metricsTab } from "./metrics-tab.js";
import { alphaTab } from "./alpha-tab.js";
import { recallsPanel } from "./recalls-panel.js";
import { generateReport } from "./report-dialog.js";
import { reviewPanel } from "./review-panel.js";
import { sortRecalls } from "../recalls.js";
import { paintName } from "../paint.js";
import { docName, imported, uses } from "../documents.js";
import { alsoCard, docTiles } from "./docs-hub.js";
import { loadPulse, diagHistoryList, reminderCodesCard } from "./pulse-view.js";
import { pulseTab } from "./pulse-dash.js";

// In the order you use them: what's due, what fits, what was done, the specs.
// (Mileage is updated with the "Update mileage" button; no separate tab.)
const TABS = [
  ["reminders", "Reminders", "u-bell"], ["parts", "Parts", "u-part"], ["history", "History", "u-list"],
  ["metrics", "Metrics", "u-chart"], ["alpha", "Sauron", "u-scan_eye"],
  // Pulse (D142): what the phone's OBD-II adapter read, synced here.  Frodo, Sauron's test copy, is only on the phone.
  ["pulse", "Pulse", "u-pulse"],
  ["specs", "Specs", "u-spec"], ["docs", "Documents", "u-book"],
  // Last: the things you do now and then (issue #85).  Mileage isn't here: tap the mileage in the header.
  ["more", "More", "u-grid"],
];
const SOURCE_CLASS = { vin: "src-vin", provider: "src-vin", sticker: "src-sticker", user: "src-user", unverified: "src-unverified", carfax: "src-vin", manual: "src-manual" };

// ===========================================================================
// Vehicle page
// ===========================================================================
export async function vehicleView(main, { params }) {
  const [id, tabParam] = params;
  const [v, catalog, links] = await Promise.all([api(`/api/vehicles/${id}`), getCatalog(), api(`/api/vehicles/${id}/links`).catch(() => ({}))]);
  const label = Object.fromEntries(catalog.types.map((t) => [t.key, t.label]));
  const sections = TABS.filter(([k]) => k !== "pulse" || v.kind !== "motorcycle");   // most motorcycles have no OBD-II port (D194)
  const tab = sections.some(([k]) => k === tabParam) ? tabParam : "reminders";

  // At phone width the page follows the Android app (issue #85): a slim title bar (back, the full vehicle), mileage and Add Service on one
  // line, then text tabs.  Door Sticker, Carfax, the report and the manufacturer's site are tiles on the last tab, More.  Desktop keeps the card.  Controls that only
  // belong to one layout carry desk-only / phone-only (app.css).
  const title = vehicleFull(v) || vehicleName(v);
  const bar = h("div", { class: "vbar phone-only" },
    h("a", { class: "vbar-btn", href: "#/", "aria-label": "Back to garage" }, icon("u-chevron_left")),
    h("span", { class: "vbar-title", role: "heading", "aria-level": "1" }, title));
  // The title is the full vehicle (year, make, model, trim) with the mileage under it; no photo and no Edit button here:
  // editing starts from the pencil on the Garage card (D138).
  const head = h("div", { class: "card vhead" },
    h("div", { class: "row between vhead-main" },
      h("div", { class: "row vhead-id" },
        h("div", { class: "vhead-text" }, h("h1", { class: "desk-only" }, title),
          // Tapping the mileage opens Update mileage (issue #85: no separate button or chip).
          h("button", { class: "kpi kpi-btn", type: "button", "aria-label": "Update mileage", title: "Update mileage", onclick: () => logMileage(v) },
            h("b", {}, v.current_mileage !== null ? Number(v.current_mileage).toLocaleString() : "—"), h("span", { class: "muted" }, v.mileage_unit)),
          /* no VIN line (D139): it's in Specs and Edit vehicle */)),
      h("div", { class: "btn-row vhead-btns" },
        h("a", { class: "btn primary", href: `#/v/${id}/entry/new` }, icon("u-plus"), "Add Service"))));

  const tabs = h("nav", { class: "tabs", "aria-label": "Vehicle sections" }, sections.map(([key, text, ic]) =>
    h("a", { href: `#/v/${id}/${key}`, class: key === tab ? "active" : "", "aria-current": key === tab ? "page" : null }, icon(ic), text)));

  const body = h("div", { class: "veh-body" });
  // Desktop (D144): no "Garage" back link (the top bar's Garage does that); the name, mileage and sections are a list on the left.
  // The phone keeps its title bar and the tabs across the top.
  const fabs = h("div", { class: "fabs" });
  mount(main, bar, h("div", { class: "veh" }, h("aside", { class: "veh-side" }, head, h("div", { class: "vhead-gap" }), tabs), body), fabs);
  // On a phone the chosen tab may be off to the side: bring it into view (no page jump).
  const on = tabs.querySelector(".active");
  if (on && tabs.scrollWidth > tabs.clientWidth) tabs.scrollLeft = on.offsetLeft - (tabs.clientWidth - on.offsetWidth) / 2;
  // Fixed allow-list of tab screens (anything else shows Reminders).
  const renderers = new Map([["history", historyTab], ["specs", specsTab], ["reminders", remindersTab],
    ["parts", partsTab], ["metrics", metricsTab], ["alpha", alphaTab], ["docs", docsTab], ["more", moreTab],
    ["pulse", pulseTab]]);
  const renderTab = renderers.get(tab) || remindersTab;
  await renderTab(body, v, { catalog, label, links });
  // Desktop (issue #112): the section's own add buttons (marked data-fab) float at the bottom right, to the left of Add Service.
  if (window.matchMedia("(min-width: 641px)").matches) {
    for (const b of body.querySelectorAll("[data-fab]")) { b.classList.remove("primary"); fabs.append(b); }
    fabs.append(h("a", { class: "btn primary", href: `#/v/${id}/entry/new` }, icon("u-plus"), "Add Service"));
  }
}

/** More tab (issue #85): the things you do now and then, as tiles (two to a row on a phone, three on a desktop). */
function moreTab(body, v, { links }) {
  const tile = (tag, attrs, ic, title, hint) => h(tag, { class: "more-tile", ...attrs }, h("span", { class: "more-ic" }, icon(ic, "lg")),
    h("span", { class: "more-words" }, h("b", {}, title), h("span", { class: "muted" }, hint)));
  mount(body, h("div", { class: "more-grid" },
    tile("a", { href: `#/v/${v.id}/sticker` }, "u-sticker", "Door Sticker", "Read tire sizes and pressures from the sticker"),
    tile("a", { href: `#/v/${v.id}/carfax` }, "u-carfax", "Import Carfax", "Add service records from a Carfax PDF"),
    tile("button", { type: "button", onclick: () => generateReport(v.id).catch(showError) }, "u-download", "Generate Report", "History report as a PDF"),
    links?.owners ? tile("a", { href: links.owners, target: "_blank", rel: "noopener noreferrer" }, "u-factory", "Manufacturer Website", `${v.make || "Manufacturer"} owners site`) : null,
    tile("a", { href: `#/ledger?v=${v.id}`, class: "more-tile desk-only" }, "u-ledger", "Ledger", "Every record as a table you can sort and export")));
}

/** Quick "update mileage" dialog: records an odometer reading. */
async function logMileage(v) {
  const m = mileageField(`Current mileage (${v.mileage_unit})`, { value: v.current_mileage ?? "" });
  const d = dateField("Date", { value: today(), modelYear: v.year });
  const ok = await modal({ title: "Update mileage", body: h("div", { class: "form" }, m, d),
    actions: [{ label: "Cancel", value: false }, { label: "Save", primary: true, value: true }] });
  if (!ok) return;
  try {
    const miles = parseIntOrNull(m.input.value);
    await api("/api/odometer", { method: "POST", body: { vehicle_id: v.id, date: d.input.value, mileage: miles } });
    // A lower reading for today corrects the current mileage (a reading only ever raises it on its own). D139.
    if (miles !== null && d.input.value === today() && v.current_mileage !== null && miles < v.current_mileage)
      await api(`/api/vehicles/${v.id}`, { method: "PATCH", body: { current_mileage: miles } });
    toast("Mileage saved");
    window.dispatchEvent(new HashChangeEvent("hashchange"));
  } catch (e) { showError(e); }
}

// ---------------------------------------------------------------------------
// History tab: every record (maintenance, repair, inspection, ownership expense), filterable
// ---------------------------------------------------------------------------
const historyFilter = new Map();

async function historyTab(body, v, { label, catalog }) {
  const [entries, atts, recalls, pulse] = await Promise.all([api(`/api/entries?vehicle_id=${v.id}`), api(`/api/attachments?vehicle_id=${v.id}`),
    api(`/api/recalls?vehicle_id=${v.id}`), loadPulse(v.id, { snapshots: false })]);
  const photos = {};
  for (const a of atts) if (a.entry_id && a.content_type.startsWith("image/")) (photos[a.entry_id] ||= []).push(a);
  // Only classes that have records get a button (plus the two everyone uses), so the bar stays short.  There is no "All": every record
  // is under its own kind, and "All" never included the recalls.
  const hasPrice = v.purchase_price_cents !== null && v.purchase_price_cents !== undefined;
  const kindButtons = KIND_ORDER.filter((k) => k === "maintenance" || k === "repair" || entries.some((e) => e.kind === k) || (k === "expense" && hasPrice))
    .map((k) => ({ value: k, label: KIND_PLURAL[k], icon: kindIcon(k) }));
  // Diagnostics (D142): codes added to History from Pulse and each "Codes cleared", after Inspections, only when there are some.
  if (pulse.codes.some((c) => c.in_history) || pulse.events.length) {
    const at = kindButtons.findIndex((b) => b.value === "inspection");
    kindButtons.splice(at >= 0 ? at + 1 : kindButtons.length, 0, { value: "diagnostics", label: "Diagnostics", icon: "u-pulse" });
  }
  // Remember the chosen filter while the page re-draws (e.g. after marking a recall done); first time, the first kind that has records.
  let filter = historyFilter.get(v.id);
  if (!kindButtons.some((b) => b.value === filter) && filter !== "recalls") filter = KIND_ORDER.find((k) => entries.some((e) => e.kind === k)) || "maintenance";
  const list = h("div", { class: "list" });
  // The purchase price is part of what owning the vehicle cost: it is listed first under Ownership expenses, and only when it was entered.
  const purchaseRow = () => {
    if (v.purchase_price_cents === null || v.purchase_price_cents === undefined) return null;
    const BUY = { new: "Bought new", used: "Bought used", leased: "Leased", gifted: "Gifted", other: "Acquired" };
    const facts = [v.purchase_date ? `${BUY[v.purchase_type] || "Acquired"} ${dateText(v.purchase_date)}` : BUY[v.purchase_type] || null,
      v.purchase_mileage !== null && v.purchase_mileage !== undefined ? miles(v.purchase_mileage, v.mileage_unit) : null].filter(Boolean);
    return h("div", { class: "item purchase-item" }, h("div", { class: "main" }, h("span", { class: "title" }, "Purchase price"),
      facts.length ? h("span", { class: "meta" }, ...facts.map((f) => h("span", {}, f))) : null), h("div", { class: "right" }, h("strong", {}, money(v.purchase_price_cents))));
  };
  const draw = () => {
    if (filter === "recalls") { recallsPanel(list, v, entries, recalls); return; }
    if (filter === "diagnostics") { diagHistoryList(list, v, pulse); return; }
    const shown = entries.filter((e) => e.kind === filter);
    const buy = filter === "expense" ? purchaseRow() : null;
    mount(list, buy, ...(shown.length ? shown.map((e) => entryItem(e, label, photos[e.id] || [], v)) : buy ? [] :
      [emptyState("u-list", "No records yet", "Log your first maintenance, repair, inspection or expense.", h("a", { class: "btn primary", href: `#/v/${v.id}/entry/new` }, "Add Service"))]));
  };
  const openCount = sortRecalls(recalls, entries, today()).filter((x) => x.s.status === "open").length;
  const seg = segmented([...kindButtons,
    { value: "recalls", label: openCount ? `Recalls (${openCount})` : "Recalls", icon: "t-recall" }],
    filter, (val) => { filter = val; historyFilter.set(v.id, val); draw(); }, "Filter records");
  draw();
  // "Review my old entries": proposals only; nothing moves until the owner confirms (see review-panel.js).
  const review = reviewPanel(entries, catalog, label, () => historyTab(body, v, { label, catalog }));
  mount(body, review, h("div", { class: "row between", style: null }, seg), h("div", { style: null }), list);
  body.children[(review ? 1 : 0) + 1].style.height = "16px";
}

export function entryItem(e, label, photos, v) {
  return h("a", { class: "item", href: `#/e/${e.id}` },
    typeBadge(e.type_key, e.kind),
    h("div", { class: "main" },
      // A "Custom / other" record is titled by what was done, never by the generic label.
      h("span", { class: "title" }, e.custom_type || (e.type_key === "custom" ? e.description : "") || label[e.type_key] || "Entry"),
      e.description && e.description !== e.custom_type && !(e.type_key === "custom" && !e.custom_type) ? h("span", {}, e.description) : null,
      h("span", { class: "meta" }, h("span", {}, dateText(e.date)), e.mileage !== null ? h("span", {}, miles(e.mileage, v?.mileage_unit)) : null,
        h("span", {}, e.performed_by === "shop" ? (e.shop_name || "Shop") : "DIY"), e.minutes && e.performed_by !== "shop" ? h("span", { class: "took" }, `took ${durText(e.minutes)}`) : null,
        e.source === "carfax" ? h("span", {}, "From Carfax") : null),
      photos.length ? h("div", { class: "thumbs" }, photos.slice(0, 5).map((a) => h("img", { src: `/api/attachments/${a.id}/thumb`, alt: a.caption || "Photo", loading: "lazy" }))) : null),
    h("div", { class: "right" },
      kindPill(e.kind),
      h("strong", {}, money(e.cost_cents))));
}

// ---------------------------------------------------------------------------
// Specs tab: every catalog field, with its source label
// ---------------------------------------------------------------------------
async function specsTab(body, v, { catalog }) {
  // Hide fields that can't apply to this kind of vehicle (but always show a
  // field that already has a value).
  const CAR_ONLY = new Set(["power_steering_fluid_type", "differential_fluid_type", "seating_capacity", "wiper_size_driver", "wiper_size_passenger", "tire_size_spare", "tire_pressure_spare", "front_differential_fluid_type", "transfer_case_fluid_type", "washer_fluid_capacity", "ac_refrigerant", "towing_capacity", "payload_capacity", "bulb_fog", "battery_group"]);
  const BIKE_ONLY = new Set(["fork_oil_type", "chain_size", "sprocket_front", "sprocket_rear", "chain_slack", "front_axle_torque", "rear_axle_torque", "drain_bolt_torque", "valve_clearance_intake", "valve_clearance_exhaust", "idle_speed", "brake_pad_wear_limit",
      "clutch_fluid_type", "fork_oil_capacity", "fork_oil_level", "final_drive_oil_type", "final_drive_oil_capacity", "primary_oil_type", "primary_oil_capacity", "battery_type", "tread_depth_min", "brake_pad_front", "brake_pad_rear", "brake_caliper_front", "brake_caliper_rear", "brake_disc_front", "brake_disc_rear", "brake_disc_limit_front", "brake_disc_limit_rear", "chain_wear_limit", "chain_lube_type", "belt_deflection", "clutch_lever_play", "throttle_play"]);
  const rows = (await api(`/api/vehicles/${v.id}/specs-table`)).filter((r) =>
    r.value || (v.kind === "motorcycle" ? !CAR_ONLY.has(r.key) : !BIKE_ONLY.has(r.key)));
  const groups = {};
  for (const r of rows) (groups[r.group] ||= []).push(r);
  const sources = catalog.spec_sources;
  const fromManual = new Set(catalog.manual_specs || []);
  const actions = v.vin ? h("div", { class: "btn-row" },
    h("button", { class: "btn small", type: "button", onclick: () => decodeIntoSpecs(v) }, icon("u-barcode"), "Fill from VIN")) : null;
  // Owner's Manual, Service Schedule and Warranty: small buttons, a green dot when imported (issue #116).
  const has = await docState(v.id);
  const duo = docTiles(v.id, has);
  // Paint code known but no colour name: suggest one from the curated table.
  const code = rows.find((r) => r.key === "paint_code")?.value;
  const colour = rows.find((r) => r.key === "paint_color");
  const suggestion = code && colour && !colour.value ? paintName(catalog.paint_codes, v.make, code) : null;
  const paintTip = suggestion ? h("div", { class: "notice info" }, icon("u-info"),
    h("p", {}, `Paint code ${code} on a ${v.make} is `, h("strong", {}, suggestion), ". ",
      h("button", { class: "btn small", type: "button", onclick: async () => {
        try {
          await api("/api/specs", { method: "POST", body: { vehicle_id: v.id, key: "paint_color", value: suggestion, source: "user" } });
          toast("Colour saved"); window.dispatchEvent(new HashChangeEvent("hashchange"));
        } catch (e) { showError(e); }
      } }, "Use it"))) : null;
  const filled = rows.filter((r) => r.value).length;
  mount(body, h("div", { class: "stack" }, duo, alsoCard({ v, has }), paintTip, h("div", { class: "row between" }, h("p", { class: "muted" }, `${filled} of ${rows.length} fields filled`), actions),
    h("div", { class: "card" }, vehicleGroup(v), Object.entries(groups).map(([g, list]) => h("div", { class: "spec-group" }, h("h3", {}, g),
      list.map((r) => h("div", { class: "spec-row" },
        h("span", {}, r.label),
        r.value ? h("span", { class: "v" }, r.value)
          // Clicking opens the edit box (type it in); the box also offers the manual.
          : fromManual.has(r.key) ? h("button", { class: "v unknown from-manual", type: "button", onclick: () => editSpec(v, r, sources, true) }, "Not set · type it in or import from owner's manual")
            : h("span", { class: "v unknown" }, "Unknown"),
        r.source ? h("span", { class: "pill " + (SOURCE_CLASS[r.source] || "") }, sources[r.source] || r.source) : h("span", {}),
        h("button", { class: "btn small ghost", type: "button", "aria-label": `Edit ${r.label}`, onclick: () => editSpec(v, r, sources, fromManual.has(r.key)) }, icon("u-edit")))))))));
}

/** What is imported for the vehicle (documents.js). */
async function docState(id) {
  try {
    const [atts, docs, items, warranty] = await Promise.all([api(`/api/attachments?vehicle_id=${id}`), api(`/api/schedule_docs?vehicle_id=${id}`),
      api(`/api/schedule_items?vehicle_id=${id}`), api(`/api/warranty_items?vehicle_id=${id}`)]);
    return imported(atts, docs, items, warranty);
  } catch { return { manual: null, schedule: false, warranty: false, gone: {} }; }
}

function vehicleGroup(v) {
  const edit = () => { location.hash = `#/v/${v.id}/edit`; };
  return h("div", { class: "spec-group" }, h("h3", {}, "Vehicle"),
    [["VIN", v.vin], ["Year", v.year], ["Make", v.make], ["Model", v.model], ["Trim", v.trim]].map(([label, value]) => h("div", { class: "spec-row" },
      h("span", {}, label),
      h("span", { class: "v" + (value ? "" : " unknown") }, value ? String(value) : "Unknown"),
      h("span", {}),
      h("button", { class: "btn small ghost", type: "button", "aria-label": `Edit ${label} (Edit vehicle)`, onclick: edit }, icon("u-edit")))));
}

async function editSpec(v, row, sources, manualToo = false) {
  const val = field(row.label, { value: row.value || "", placeholder: row.hint || "", maxlength: 255 }, row.hint ? `Example: ${row.hint}` : "");
  const src = field("Label", { tag: "select", value: row.source && row.source !== "vin" && row.source !== "sticker" ? row.source : "user",
    options: [{ value: "user", label: sources.user }, { value: "unverified", label: sources.unverified }] },
  "Saving an edit marks it as entered or confirmed by you.");
  const choice = await modal({ title: "Edit spec", body: h("div", { class: "form" }, val, src), actions: [
    row.id ? { label: "Clear", danger: true, value: "clear" } : null,
    manualToo ? { label: "Import from owner's manual", value: "manual" } : null,
    { label: "Cancel", value: null }, { label: "Save", primary: true, value: "save" }].filter(Boolean) });
  if (choice === "manual") { location.hash = `#/v/${v.id}/manual`; return; }
  try {
    if (choice === "clear" && row.id) await api(`/api/specs/${row.id}`, { method: "DELETE" });
    else if (choice === "save") {
      if (row.id) await api(`/api/specs/${row.id}`, { method: "PATCH", body: { value: val.input.value, source: src.input.value } });
      else await api("/api/specs", { method: "POST", body: { vehicle_id: v.id, key: row.key, value: val.input.value, source: src.input.value } });
    } else return;
    toast("Spec saved");
    window.dispatchEvent(new HashChangeEvent("hashchange"));
  } catch (e) { showError(e); }
}

/** Decode the saved VIN and let the user review which values to keep. */
async function decodeIntoSpecs(v) {
  let result;
  try { result = await api("/api/vin/decode", { method: "POST", body: { vin: v.vin } }); } catch (e) { showError(e); return; }
  const catalog = await getCatalog();
  const labels = Object.fromEntries(catalog.specs.map((s) => [s.key, s.label]));
  const checks = result.specs.map((s) => ({ s, box: h("input", { type: "checkbox", checked: true }), input: h("input", { class: "input", value: s.value }) }));
  if (!checks.length) { toast("The VIN decoder returned no spec values for this vehicle."); return; }
  const ok = await modal({ title: "Values from VIN", body: h("div", { class: "stack" },
    result.warnings.length ? h("div", { class: "notice" }, icon("u-warning"), h("p", {}, result.warnings.join(" "))) : null,
    h("p", { class: "muted small" }, "Untick anything that looks wrong. Saved values are labelled “From VIN”."),
    checks.map((c) => h("label", { class: "check" }, c.box, h("span", { style: null }, labels[c.s.key] || c.s.key), c.input))),
  actions: [{ label: "Cancel", value: false }, { label: "Save selected", primary: true, value: true }] });
  if (!ok) return;
  const fields = checks.filter((c) => c.box.checked && c.input.value.trim()).map((c) => ({ key: c.s.key, value: c.input.value.trim() }));
  try {
    await api(`/api/vehicles/${v.id}/apply-specs?source=vin`, { method: "POST", body: { fields } });
    toast(`${fields.length} spec${fields.length === 1 ? "" : "s"} saved`);
    window.dispatchEvent(new HashChangeEvent("hashchange"));
  } catch (e) { showError(e); }
}

// ---------------------------------------------------------------------------
// Reminders tab
// ---------------------------------------------------------------------------
/** Overdue first, then due soon, then everything in good standing (original order kept within each). */
export function byUrgency(rems) {
  const rank = { overdue: 0, due_soon: 1 };
  return rems.map((r, i) => [r, i]).sort(([a, i], [b, j]) => ((rank[a.due?.status] ?? 2) - (rank[b.due?.status] ?? 2)) || i - j).map(([r]) => r);
}

async function remindersTab(body, v, { catalog, label }) {
  const [rems, shopCtx, pulse] = await Promise.all([api(`/api/reminders?vehicle_id=${v.id}`), shoppingContext(v), loadPulse(v.id, { snapshots: false })]);
  const add = h("button", { class: "btn primary", type: "button", "data-fab": "", onclick: () => editReminder(v, null, catalog) }, icon("u-plus"), "Add Reminder");
  mount(body, h("div", { class: "stack" },
    h("div", { class: "row between rem-head" }, h("span", {}), add),
    v.kind === "motorcycle" ? null : reminderCodesCard(v, pulse.codes),
    rems.length ? h("div", { class: "list" }, byUrgency(rems).map((r) => {
      const item = reminderItem(r, null, label);
      item.removeAttribute("href");
      item.setAttribute("role", "button");
      item.setAttribute("tabindex", "0");
      // Tapping a reminder opens "Mark as done" (the common case); the
      // schedule is edited from there.
      item.addEventListener("click", () => reminderActions(v, r, catalog, shopCtx, label));
      item.addEventListener("keydown", (e) => { if (e.key === "Enter") reminderActions(v, r, catalog, shopCtx, label); });
      // Smart Shopping: a small "Find Products" button, only for reminders that have something to buy.
      const shop = reminderShopButton(r, shopCtx, catalog);
      if (shop) item.querySelector(".pill").before(shop);
      const every = [r.interval_miles ? `every ${r.interval_miles.toLocaleString()} ${v.mileage_unit}` : null, r.interval_months ? `every ${r.interval_months} months` : null].filter(Boolean).join(" or ");
      item.querySelector(".meta").append(h("span", {}, every + (r.interval_miles && r.interval_months ? ", whichever first" : "")));
      return item;
    })) : emptyState("u-bell", "No reminders", "Example: oil change every 5,000 miles or 6 months.")));
}

/**
 * One reminder: where it stands + "Mark as done".  Marking it done sets the
 * last-done date AND mileage (so a "whichever comes first" reminder can't stay
 * overdue on the mileage side) and, unless unticked, adds the record to the
 * history.  "Edit schedule" opens the full editor.
 */
/** The reminder's row (status pill etc.) as plain, non-clickable content. */
function statusRow(r, label) {
  const row = reminderItem(r, null, label);
  row.removeAttribute("href");
  return h("div", { class: "list" }, row);
}

async function reminderActions(v, r, catalog, shopCtx, label) {
  const name = r.title || label[r.type_key] || "Reminder";
  const date = dateField("Done on", { value: today(), max: today(), modelYear: v.year });
  const miles = mileageField(`Mileage (${v.mileage_unit})`, { value: v.current_mileage ?? "" });
  const addHist = h("input", { type: "checkbox", checked: true });
  const lastDone = r.last_done_date ? `${dateText(r.last_done_date)}${r.last_done_mileage != null ? ` · ${r.last_done_mileage.toLocaleString()} ${v.mileage_unit}` : ""}` : "not yet";
  const shop = shopCtx ? reminderShopButton(r, shopCtx, catalog, "Find Products") : null;
  const choice = await modal({ title: name, body: h("div", { class: "form" },
    statusRow(r, label),
    h("p", { class: "muted small" }, `Last done: ${lastDone}`),
    h("h3", {}, "Mark as done"),
    h("div", { class: "form-grid" }, date, miles),
    h("label", { class: "check" }, addHist, " Also add it to the vehicle's history"),
    shop ? h("div", {}, shop) : null),
    actions: [{ label: "Edit schedule", value: "edit" }, { label: "Add to List", value: "list" },
      { label: "Close", value: null }, { label: "Mark as done", primary: true, value: "done" }] });
  if (choice === "edit") return editReminder(v, r, catalog, shopCtx);
  if (choice === "list") {
    // Adds what this job needs (with known part numbers/specs); never marks it done.
    try { await addReminderToList(v, r, name, shopCtx || await shoppingContext(v), catalog); } catch (e) { showError(e); }
    return;
  }
  if (choice !== "done") return;
  const when = date.input.value || today();
  const mileage = parseIntOrNull(miles.input.value);
  try {
    if (addHist.checked) {
      // The server moves this (and any other matching) reminder forward.
      await api("/api/entries", { method: "POST", body: { vehicle_id: v.id, kind: "maintenance", type_key: r.type_key,
        date: when, mileage, description: name } });
    }
    // Set it explicitly too: covers "don't add to history" and an older date.
    await api(`/api/reminders/${r.id}`, { method: "PATCH", body: { last_done_date: when,
      last_done_mileage: mileage ?? r.last_done_mileage ?? null } });
    toast(addHist.checked ? "Marked as done and added to the history" : "Marked as done");
    window.dispatchEvent(new HashChangeEvent("hashchange"));
  } catch (e) { showError(e); }
}

async function editReminder(v, r, catalog, shopCtx = null) {
  const types = catalog.types.filter((t) => t.applies_to === "both" || t.applies_to === v.kind);
  const type = field("What", { tag: "select", value: r?.type_key || "oil_change", options: types.map((t) => ({ value: t.key, label: t.label })) });
  const title = field("Name", { value: r?.title || "", maxlength: 128 });
  const im = mileageField(`Every … ${v.mileage_unit}`, { value: r?.interval_miles ?? "" }, "Leave blank for date-only");
  const mo = field("Every … months", { inputmode: "numeric", value: r?.interval_months ?? "" }, "Leave blank for mileage-only");
  const ld = dateField("Last done (date)", { value: r?.last_done_date || "", modelYear: v.year });
  const lm = mileageField(`Last done (${v.mileage_unit})`, { value: r?.last_done_mileage ?? "" });
  // Optional "Find Products" (doesn't save or change anything).
  const shop = r && shopCtx ? reminderShopButton(r, shopCtx, catalog, "Find Products") : null;
  const choice = await modal({ title: r ? "Edit schedule" : "New reminder", body: h("div", { class: "form" }, type, title, h("div", { class: "form-grid" }, im, mo, ld, lm),
    shop ? h("div", {}, shop) : null),
    actions: [r ? { label: "Delete", danger: true, value: "delete" } : null, { label: "Cancel", value: null }, { label: "Save", primary: true, value: "save" }].filter(Boolean) });
  try {
    if (choice === "delete") await api(`/api/reminders/${r.id}`, { method: "DELETE" });
    else if (choice === "save") {
      const bodyData = { type_key: type.input.value, title: title.input.value, interval_miles: parseIntOrNull(im.input.value),
        interval_months: parseIntOrNull(mo.input.value), last_done_date: ld.input.value || null, last_done_mileage: parseIntOrNull(lm.input.value) };
      if (r) await api(`/api/reminders/${r.id}`, { method: "PATCH", body: bodyData });
      else await api("/api/reminders", { method: "POST", body: { vehicle_id: v.id, ...bodyData } });
    } else return;
    toast("Reminder saved");
    window.dispatchEvent(new HashChangeEvent("hashchange"));
  } catch (e) { showError(e); }
}

// ---------------------------------------------------------------------------
// Parts tab: saved OEM part numbers + official parts site link
// ---------------------------------------------------------------------------
async function partsTab(body, v, { catalog, label }) {
  const [parts, links] = await Promise.all([api(`/api/parts?vehicle_id=${v.id}`), api(`/api/vehicles/${v.id}/links`)]);
  const openParts = links.parts
    ? h("a", { class: "btn", href: links.parts, target: "_blank", rel: "noopener noreferrer", "data-fab": "" }, icon("u-external"), `${v.make || "Manufacturer"} parts site`)
    : h("span", { class: "muted small" }, "No official parts site known for this make — add one under Edit.");
  mount(body, h("div", { class: "stack" },
    h("div", { class: "row between parts-head" }, h("p", { class: "muted desk-only" }, "Save the exact part numbers that fit this vehicle."),
      h("div", { class: "btn-row" }, openParts, h("button", { class: "btn primary", type: "button", "data-fab": "", onclick: () => editPart(v, null, catalog) }, icon("u-plus"), "Add Part"))),
    parts.length ? h("div", { class: "list" }, parts.map((p) => h("div", { class: "item" },
      h("span", { class: "type-badge neutral" }, icon("t-" + p.type_key, "lg")),
      // Tapping the name opens the editor too (on a phone that is the only way: the pencil is hidden there, as on Android).
      h("div", { class: "main part-main", onclick: () => editPart(v, p, catalog) }, h("span", { class: "title" }, p.name || label[p.type_key]),
        h("span", { class: "meta" }, p.part_number ? h("strong", {}, p.part_number) : h("span", {}, "No part number yet"), p.brand ? h("span", {}, p.brand) : null),
        p.notes ? h("span", { class: "small muted" }, p.notes) : null),
      h("div", { class: "right" }, h("div", { class: "btn-row part-btns" },
        partShopButton(p, v, catalog),
        h("button", { class: "btn small", type: "button", "aria-label": `Add ${p.name || label[p.type_key]} to the shopping list`,
          onclick: () => addPartToList(v, p, label[p.type_key] || "Part").catch(showError) }, icon("u-basket_plus"), "Add to List"),
        h("button", { class: "btn small ghost desk-only", type: "button", "aria-label": "Edit part", onclick: () => editPart(v, p, catalog) }, icon("u-edit")))))))
      : emptyState("u-part", "No parts saved", "Add your oil filter, air filter, spark plugs, brake pads…")));
  // At phone width these become icon buttons, like the Android app; the words stay for screen readers and desktop.
  for (const b of body.querySelectorAll(".part-btns .btn")) {
    for (const n of [...b.childNodes]) if (n.nodeType === 3 && n.textContent.trim()) n.replaceWith(h("span", { class: "lbl" }, n.textContent));
    if (!b.getAttribute("aria-label")) b.setAttribute("aria-label", b.textContent.trim());
  }
}

async function editPart(v, p, catalog) {
  const types = catalog.types.filter((t) => t.applies_to === "both" || t.applies_to === v.kind);
  const type = field("Category", { tag: "select", value: p?.type_key || "oil_filter", options: types.map((t) => ({ value: t.key, label: t.label })) });
  const name = field("Name", { value: p?.name || "", maxlength: 128, placeholder: "e.g. Oil filter" });
  const num = field("OEM part number", { value: p?.part_number || "", maxlength: 64 });
  const brand = field("Brand", { value: p?.brand || "", maxlength: 64 });
  const notes = field("Notes", { tag: "textarea", value: p?.notes || "" });
  const choice = await modal({ title: p ? "Edit part" : "Add part", body: h("div", { class: "form" }, type, name, h("div", { class: "form-grid" }, num, brand), notes),
    actions: [p ? { label: "Delete", danger: true, value: "delete" } : null, { label: "Cancel", value: null }, { label: "Save", primary: true, value: "save" }].filter(Boolean) });
  try {
    const data = { type_key: type.input.value, name: name.input.value, part_number: num.input.value, brand: brand.input.value, notes: notes.input.value };
    if (choice === "delete") await api(`/api/parts/${p.id}`, { method: "DELETE" });
    else if (choice === "save") await api(p ? `/api/parts/${p.id}` : "/api/parts", { method: p ? "PATCH" : "POST", body: p ? data : { vehicle_id: v.id, ...data } });
    else return;
    toast("Part saved");
    window.dispatchEvent(new HashChangeEvent("hashchange"));
  } catch (e) { showError(e); }
}

// ---------------------------------------------------------------------------
// Documents tab: every file the vehicle has — manuals, warranty booklets, the Carfax report, sticker photos
// (issue #116).  Open or Delete each.  Deleting never deletes what was saved from it: the specs,
// schedule, reminders and warranty stay; Specs then offers the import again.
// ---------------------------------------------------------------------------
const DOC_USE = { manual: "Owner's Manual", schedule: "Service Schedule", warranty: "Warranty" };
const DOC_FROM = { manual: "Read in Specs", sticker: "Door Sticker", carfax: "Import Carfax", receipt: "History", photo: "History" };

async function docsTab(body, v) {
  const [atts, docs, warranty] = await Promise.all([api(`/api/attachments?vehicle_id=${v.id}`), api(`/api/schedule_docs?vehicle_id=${v.id}`),
    api(`/api/warranty_items?vehicle_id=${v.id}`)]);
  const used = uses(atts, docs, warranty);
  const files = atts.filter((a) => !a.deleted_at && a.has_file && a.category !== "vehicle_photo")
    .sort((a, b) => String(b.created_at).localeCompare(String(a.created_at)));
  const size = (n) => (n >= 1048576 ? `${(n / 1048576).toFixed(1)} MB` : `${Math.max(1, Math.round(n / 1024))} KB`);
  const name = (a) => docName(a, used[a.id]);
  const del = async (a) => {
    const u = [...(used[a.id] || [])];
    const ok = await confirmBox(`Delete “${name(a)}”?`, `The file is erased from your server.${u.length
      ? " What you saved from it stays: the specs, schedule, reminders and warranty from it are kept. You can import a new one any time, and it updates them where needed." : ""}`, "Delete");
    if (!ok) return;
    try { await api(`/api/attachments/${a.id}`, { method: "DELETE" }); toast("Deleted"); window.dispatchEvent(new HashChangeEvent("hashchange")); } catch (e) { showError(e); }
  };
  if (!files.length) {
    mount(body, emptyState("u-book", "No Documents Yet", "PDFs you read in Specs (the owner's manual, the schedule, the warranty) and your Carfax report and sticker photos show up here.",
      h("a", { class: "btn primary", href: `#/v/${v.id}/specs` }, "Go to Specs")));
    return;
  }
  mount(body, h("section", { class: "card tbl" }, h("table", { class: "data-t docs-t" },
    h("thead", {}, h("tr", {}, h("th", {}, "Document"), h("th", {}, "Used for"), h("th", { class: "n" }, "Pages"), h("th", { class: "n" }, "Size"), h("th", {}, "Added"), h("th", {}, ""))),
    h("tbody", {}, files.map((a) => {
      const pdf = a.content_type === "application/pdf";
      const u = [...(used[a.id] || [])];
      return h("tr", {},
        h("td", {}, h("div", { class: "doc-name" }, icon(pdf ? "u-report" : "u-image"), h("div", {}, h("strong", {}, name(a)),
          h("span", { class: "muted small" }, `${pdf ? "PDF" : "Photo"} · ${DOC_FROM[a.category] || "Added"}`)))),
        h("td", {}, u.length ? u.map((k) => h("span", { class: "pill info" }, DOC_USE[k])) : h("span", { class: "muted" }, "—")),
        h("td", { class: "n" }, a.page_count ?? "—"), h("td", { class: "n" }, size(a.size_bytes || 0)), h("td", {}, dateText(a.created_at)),
        h("td", { class: "n" }, h("div", { class: "btn-row end" },
          h("a", { class: "btn small", href: `/api/attachments/${a.id}/file`, target: "_blank", rel: "noopener" }, icon("u-external"), "Open"),
          h("button", { class: "btn small danger", type: "button", onclick: () => del(a) }, icon("u-trash"), "Delete"))));
    })))));
}

// ===========================================================================
// Add / edit vehicle form (with VIN decode)
// ===========================================================================
export async function vehicleFormView(main, { params }) {
  const [id] = params;
  const [loaded, catalog] = await Promise.all([
    id ? api(`/api/vehicles/${id}`) : getMe().then((me) => ({ kind: "car", mileage_unit: me.settings.distance_unit })), getCatalog()]);
  // Draft: if this page is reloaded (e.g. a phone browser reopening after the
  // camera), what you typed — and VIN-decoded specs — come back.  Kept only in
  // this browser tab (sessionStorage) and cleared when you save.
  const draftKey = `rw-vehicle-draft-${id || "new"}`;
  let draft = null;
  try { draft = JSON.parse(sessionStorage.getItem(draftKey) || "null"); } catch { draft = null; }
  const v = { ...loaded, ...(draft?.data || {}) };
  let kind = v.kind || "car";
  const makeNames = catalog.make_names || { car: [], motorcycle: [] };
  const makeList = h("datalist", { id: "rw-make-list" });
  const modelList = h("datalist", { id: "rw-model-list" });
  const fillMakes = () => makeList.replaceChildren(...(makeNames[kind] || []).map((m) => h("option", { value: m })));
  const kindSeg = segmented([{ value: "car", label: "Car", icon: "u-car" }, { value: "motorcycle", label: "Motorcycle", icon: "u-motorcycle" }], kind,
    (val) => { kind = val; fillMakes(); loadModels(); saveDraft(); }, "Vehicle type");
  const vin = field("VIN", { value: v.vin || "", maxlength: 17, autocapitalize: "characters", spellcheck: "false" });
  const year = field("Year", { inputmode: "numeric", value: v.year ?? "", maxlength: 4 });
  const make = field("Make", { value: v.make || "", maxlength: 64, placeholder: "Pick or type, e.g. Lexus", list: "rw-make-list", autocomplete: "off" });
  const model = field("Model", { value: v.model || "", maxlength: 64, placeholder: "Pick or type, e.g. RC 350", list: "rw-model-list", autocomplete: "off" });
  const modelNote = h("span", { class: "hint", role: "status" });
  model.append(modelNote);
  const trim = field("Trim", { value: v.trim || "", maxlength: 64 });
  const nick = field("Nickname", { value: v.nickname || "", maxlength: 64 });
  const mileage = mileageField("Current mileage", { value: v.current_mileage ?? "" });
  const unit = field("Unit", { tag: "select", value: v.mileage_unit || "mi", options: [{ value: "mi", label: "Miles" }, { value: "km", label: "Kilometers" }] });
  const parts = field("Parts website", { value: v.parts_url || "", type: "url", placeholder: "https://" }, "Leave blank to use the manufacturer's official site.");
  const owners = field("Manufacturer website", { value: v.owners_url || "", type: "url", placeholder: "https://" });
  const notes = field("Notes", { tag: "textarea", value: v.notes || "" });
  // How it was acquired (issue #17): all optional; empty means "not entered", never zero.
  const centsText = (c) => (c !== null && c !== undefined && c !== "" ? (Number(c) / 100).toFixed(2) : "");
  const buyPrice = moneyField("Purchase price", { inputmode: "decimal", value: v.purchase_price_cents_text ?? centsText(v.purchase_price_cents) });
  const buyDate = dateField("Purchase date", { value: v.purchase_date || "", modelYear: parseIntOrNull(year.input.value) });
  const buyMiles = mileageField("Mileage when bought", { value: v.purchase_mileage ?? "" });
  // New / Used / Leased, none picked until clicked; click the picked one again to clear it.  An older "gifted" / "other"
  // shows none picked and is kept as saved unless one of the three is clicked (D138).
  const buyType = (() => {
    const seg = h("div", { class: "seg buy-type", role: "group", "aria-label": "Purchase type" });
    const input = { value: v.purchase_type || "" };
    const render = () => seg.replaceChildren(...[["new", "New"], ["used", "Used"], ["leased", "Leased"]].map(([val, label]) =>
      h("button", { type: "button", "aria-pressed": String(input.value === val),
        onclick: () => { input.value = input.value === val ? "" : val; render(); saveDraft(); } }, label)));
    render();
    return Object.assign(h("div", { class: "field buy-type-field" }, seg), { input });
  })();
  const photo = filePicker({ accept: "image/jpeg,image/png,image/heic,image/heif", multiple: false, label: id ? "Replace vehicle photo" : "Add a vehicle photo" });
  let decodedSpecs = draft?.specs || [];

  // Model suggestions for the chosen make (and year): the built-in list at once, then with what NHTSA has now (D193).
  let modelsFor = "";
  async function loadModels() {
    const mk = make.input.value.trim();
    const yr = parseIntOrNull(year.input.value);
    const key = `${kind}|${mk.toLowerCase()}|${yr || ""}`;
    if (!mk || key === modelsFor) return;
    modelsFor = key;
    const url = `/api/vehicle-models?make=${encodeURIComponent(mk)}&kind=${kind}${yr ? `&year=${yr}` : ""}`;
    const show = (list) => { if (modelsFor === key) modelList.replaceChildren(...list.map((m) => h("option", { value: m }))); };
    const say = (t) => { if (modelsFor === key) modelNote.textContent = t; };
    modelNote.textContent = "";
    const own = await api(`${url}&live=false`).then((r) => r.models, () => []);
    show(own);
    try {
      const r = await api(url);
      show(r.models);
      if (!r.checked) say("Couldn't check NHTSA for newer models. This is the built-in list.");
    } catch { say(own.length ? "Couldn't check NHTSA for newer models. This is the built-in list." : "Couldn't reach NHTSA for this make. Type the model."); }
  }
  function saveDraft() {
    try {
      sessionStorage.setItem(draftKey, JSON.stringify({ specs: decodedSpecs, data: {
        kind, vin: vin.input.value, year: year.input.value, make: make.input.value, model: model.input.value, trim: trim.input.value,
        nickname: nick.input.value, current_mileage: mileage.input.value, mileage_unit: unit.input.value,
        parts_url: parts.input.value, owners_url: owners.input.value, notes: notes.input.value,
        purchase_price_cents_text: buyPrice.input.value, purchase_date: buyDate.input.value, purchase_mileage: buyMiles.input.value, purchase_type: buyType.input.value } }));
    } catch { /* storage unavailable: nothing to restore later */ }
  }
  year.input.addEventListener("input", () => buyDate.setModelYear(/^\d{4}$/.test(year.input.value) ? Number(year.input.value) : null));   // issue #64
  make.input.addEventListener("change", loadModels);
  year.input.addEventListener("change", loadModels);
  fillMakes();
  if (v.make) loadModels();

  const decodeBtn = h("button", { class: "btn", type: "button", onclick: async () => {
    decodeBtn.disabled = true;
    try {
      const r = await api("/api/vin/decode", { method: "POST", body: { vin: vin.input.value } });
      vin.input.value = r.vin;
      const d = r.vehicle;
      const changes = [["year", year, d.year], ["make", make, d.make], ["model", model, d.model], ["trim", trim, d.trim]].filter(([, , val]) => val);
      // A partial answer (NHTSA notes) never ticks a box that already has your value: you choose.
      const partial = r.warnings.length > 0;
      const boxes = changes.map(([k, f, val]) => ({ f, val, box: h("input", { type: "checkbox", checked: !(partial && f.input.value.trim()) }), k }));
      const fixBox = r.suggested_vin ? h("input", { type: "checkbox" }) : null;
      decodedSpecs = r.specs;
      const ok = await modal({ title: "Decoded from VIN", body: h("div", { class: "stack" },
        r.warnings.length ? h("div", { class: "notice" }, icon("u-warning"), h("div", {}, r.warnings.map((w) => h("p", {}, w)))) : null,
        fixBox ? h("label", { class: "check" }, fixBox, h("span", {}, "Change the VIN to ", h("strong", {}, r.suggested_vin), " (passes the check digit)")) : null,
        boxes.length ? boxes.map((b) => h("label", { class: "check" }, b.box, h("span", {}, `${b.k[0].toUpperCase() + b.k.slice(1)}: `, h("strong", {}, String(b.val)))))
          : h("p", {}, "No vehicle details were returned."),
        r.specs.length ? h("p", { class: "muted small" }, `${r.specs.length} spec value(s) (engine, body, drive…) will be saved labelled “From VIN”.`) : null),
      actions: [{ label: "Cancel", value: false }, { label: "Use these", primary: true, value: true }] });
      if (ok) {
        for (const b of boxes) if (b.box.checked) b.f.input.value = b.val;
        if (fixBox && fixBox.checked) vin.input.value = r.suggested_vin;
        loadModels(); saveDraft();
        if (d.kind) { kind = d.kind; kindSeg.value = d.kind; kindSeg.querySelectorAll("button").forEach((btn, i) => btn.setAttribute("aria-pressed", String(["car", "motorcycle"][i] === d.kind))); }
      } else decodedSpecs = [];
    } catch (e) { showError(e); } finally { decodeBtn.disabled = false; }
  } }, icon("u-barcode"), "Decode VIN");

  const save = h("button", { class: "btn primary", type: "submit" }, "Save vehicle");
  const form = h("form", { class: "form", onsubmit: async (e) => {
    e.preventDefault();
    save.disabled = true;
    const data = { kind, vin: vin.input.value.trim().toUpperCase(), year: parseIntOrNull(year.input.value), make: make.input.value.trim(),
      model: model.input.value.trim(), trim: trim.input.value.trim(), nickname: nick.input.value.trim(), current_mileage: parseIntOrNull(mileage.input.value),
      mileage_unit: unit.input.value, parts_url: parts.input.value.trim(), owners_url: owners.input.value.trim(), notes: notes.input.value,
      // empty = "not entered" (sent as null so it also clears an old value); never zero
      purchase_price_cents: buyPrice.input.value.trim() === "" ? null : parseMoney(buyPrice.input.value), purchase_date: buyDate.input.value || null,
      purchase_mileage: parseIntOrNull(buyMiles.input.value), purchase_type: buyType.input.value };
    try {
      const saved = await api(id ? `/api/vehicles/${id}` : "/api/vehicles", { method: id ? "PATCH" : "POST", body: data });
      if (decodedSpecs.length) await api(`/api/vehicles/${saved.id}/apply-specs?source=vin`, { method: "POST", body: { fields: decodedSpecs.map((s) => ({ key: s.key, value: s.value })) } });
      const [file] = photo.files();
      if (file) {
        const fd = new FormData();
        fd.append("file", file); fd.append("vehicle_id", saved.id); fd.append("category", "vehicle_photo");
        await api("/api/attachments", { method: "POST", body: fd });
      }
      try { sessionStorage.removeItem(draftKey); } catch { /* ignore */ }
      toast("Vehicle saved");
      location.hash = `#/v/${saved.id}`;
    } catch (err) { showError(err); } finally { save.disabled = false; }
  } },
  h("div", { class: "field" }, h("span", {}, "Type"), kindSeg),
  // The Decode button sits in the same row as the VIN BOX (label above, hint below), so the two line up.
  h("label", { class: "field vin-field" }, h("span", {}, "VIN"), h("div", { class: "vin-input-row" }, vin.input, decodeBtn),
    h("span", { class: "hint" }, "17 characters. Find it on the dashboard, the door jamb or your registration.")),
  h("div", { class: "form-grid" }, year, make, model, trim, nick, mileage, unit),
  h("div", { class: "form-grid" }, buyPrice, buyDate, buyMiles, buyType),
  photo.el, h("div", { class: "form-grid" }, parts, owners), notes,
  h("div", { class: "btn-row" }, save, h("a", { class: "btn", href: id ? `#/v/${id}` : "#/" }, "Cancel"),
    id ? h("button", { class: "btn danger", type: "button", onclick: async () => {
      if (await confirmBox("Delete vehicle?", "This deletes the vehicle and all of its records and files.")) {
        await api(`/api/vehicles/${id}`, { method: "DELETE" }); toast("Vehicle deleted"); location.hash = "#/";
      }
    } }, icon("u-trash"), "Delete vehicle") : null));
  form.addEventListener("input", saveDraft);
  form.append(makeList, modelList);
  const vinRow = form.children[1];
  vinRow.style.alignItems = "flex-end";
  vinRow.firstChild.style.flex = "1";
  vinRow.firstChild.style.minWidth = "240px";

  mount(main, h("a", { class: "back form-back", href: id ? `#/v/${id}` : "#/" }, icon("u-chevron_left"), "Back"),
    h("div", { class: "page-head" }, h("h1", {}, id ? `Edit ${vehicleName(v)}` : "Add vehicle")),
    h("div", { class: "card" }, form));
}
