// entry-form.js — Add / Edit Service (issues #18, #81).
//
// Add Service opens as Quick Log: pick one or more services, a date, the mileage, what it cost, who did it.  "More Detail" shows
// the whole form in sections (Basic Details, Parts Used, Cost, DIY or Shop, Notes, Photos and Receipts).  Everything typed in Quick Log
// is still there.  Every selected service is saved as its own ordinary record (same date, mileage, DIY or Shop and notes; its own
// parts, cost and photos), so nothing changes in History, reports or sync.  Editing a record keeps it one service; "Add Service"
// there creates new records beside it.

import { api, getCatalog, getMe, refreshMe } from "../api.js";
import { KIND_ORDER, KIND_LABELS, knownKind, kindIcon, typesFor } from "../kinds.js";
import { nextTotal, partsTotal, resolveQuick, sumCents, totalDisagrees } from "../entry-details.js";
import { groupMoney } from "../inputs.js";
import { splitMinutes, joinMinutes, durText } from "../jobtime.js";
import {
  h, mount, icon, money, today, vehicleName, field, moneyField, dateField, mileageField, segmented, confirmBox, modal,
  toast, showError, parseMoney, parseIntOrNull, filePicker,
} from "../ui.js";

const QUICK_KEY = "rw-quick-types";
const localQuick = () => { try { return JSON.parse(localStorage.getItem(QUICK_KEY) || "null"); } catch { return null; } };
const setLocalQuick = (list) => { try { if (list) localStorage.setItem(QUICK_KEY, JSON.stringify(list)); else localStorage.removeItem(QUICK_KEY); } catch { /* private window */ } };
// The Quick Log row is a per-user server setting, so the web app and the phone show the same one.  An older server that doesn't
// know the setting keeps using this browser's copy.
let quickList = null;
const savedQuick = () => quickList;
async function loadQuick() {
  let me = null;
  try { me = await getMe(); } catch { /* signed-out or offline: the form shows the defaults */ }
  const server = me?.settings?.quick_services;
  if (typeof server === "string") {
    if (server) { quickList = server.split(","); return; }
    const old = localQuick();            // a row saved in this browser before it was shared: move it to the account once
    if (Array.isArray(old) && old.length) { quickList = old; await storeQuick(old); }
    return;
  }
  quickList = localQuick();
}
async function storeQuick(list) {
  quickList = list && list.length ? list : null;
  try {
    await api("/api/auth/settings", { method: "PUT", body: { quick_services: quickList ? quickList.join(",") : "" } });
    setLocalQuick(null); await refreshMe();
  } catch { setLocalQuick(quickList); }    // older server (or offline): keep it in this browser
}
const saveQuick = storeQuick;

const cents = (c) => (c !== null && c !== undefined ? groupMoney((c / 100).toFixed(2)) : "");
const ORIGINS = [{ value: "oem", label: "OEM" }, { value: "aftermarket", label: "Aftermarket" }];   // neither pressed = not recorded

/** Upload chosen files one by one, attached to an entry. */
async function uploadFiles(files, vehicleId, entryId) {
  let done = 0;
  for (const file of files) {
    const fd = new FormData();
    fd.append("file", file);
    fd.append("vehicle_id", vehicleId);
    fd.append("entry_id", entryId);
    fd.append("category", file.type === "application/pdf" ? "receipt" : "photo");
    try { await api("/api/attachments", { method: "POST", body: fd }); done++; } catch (e) { showError(e); }
  }
  return done;
}

/** Edit the Quick Log row: take services off, add others from the app's own types, or go back to the usual five. */
function editQuickRow(types, current) {
  let list = [...current];
  const search = h("input", { class: "input type-search", type: "search", placeholder: "Search types (e.g. brake, wiper)…", "aria-label": "Search types" });
  const have = h("div", { class: "pick-rows" });
  const found = h("div", { class: "pick-rows" });
  const label = (k) => types.find((t) => t.key === k)?.label || k;
  // Hold the handle and drag a row to a new place (touch, mouse or pen); the arrow keys move it too.
  const orderFromDom = () => [...have.children].map((r) => r.dataset.key);
  function gripFor(k) {
    const g = h("button", { class: "grip", type: "button", "aria-label": `Move ${label(k)}. Hold and drag, or use the up and down arrows.`, title: "Hold and drag to move" }, icon("u-grip"));
    g.addEventListener("pointerdown", (e) => {
      if (e.button) return;
      const row = g.closest(".pick-row"); if (!row) return;
      e.preventDefault(); have.setPointerCapture(e.pointerId); row.classList.add("dragging");   // the list holds the pointer: moving the row would drop a capture held by the row itself
      const move = (ev) => {
        const sibs = [...have.children].filter((r) => r !== row);
        const before = sibs.find((r) => { const b = r.getBoundingClientRect(); return ev.clientY < b.top + b.height / 2; });
        if (before) { if (row.nextSibling !== before) have.insertBefore(row, before); } else if (have.lastChild !== row) have.appendChild(row);
      };
      const end = () => { have.removeEventListener("pointermove", move); have.removeEventListener("pointerup", end); have.removeEventListener("pointercancel", end);
        row.classList.remove("dragging"); list = orderFromDom(); };
      have.addEventListener("pointermove", move); have.addEventListener("pointerup", end); have.addEventListener("pointercancel", end);
    });
    g.addEventListener("keydown", (e) => {
      if (e.key !== "ArrowUp" && e.key !== "ArrowDown") return;
      e.preventDefault();
      const i = list.indexOf(k), j = e.key === "ArrowUp" ? i - 1 : i + 1;
      if (j < 0 || j >= list.length) return;
      [list[i], list[j]] = [list[j], list[i]]; draw();
      have.querySelector(`[data-key="${k}"] .grip`)?.focus();
    });
    return g;
  }
  const draw = () => {
    have.replaceChildren(...list.map((k) => h("div", { class: "pick-row", "data-key": k }, gripFor(k), h("span", { class: "grow" }, label(k)),
      h("button", { class: "btn small", type: "button", "aria-label": `Remove ${label(k)}`, disabled: list.length < 2, onclick: () => { list = list.filter((x) => x !== k); draw(); } }, icon("u-x")))));
    const q = search.value.trim().toLowerCase();
    found.replaceChildren(...(q ? types.filter((t) => !list.includes(t.key) && (t.label.toLowerCase().includes(q) || t.category.toLowerCase().includes(q))).slice(0, 8) : [])
      .map((t) => h("div", { class: "pick-row" }, h("span", {}, t.label),
        h("button", { class: "btn small", type: "button", "aria-label": `Add ${t.label}`, onclick: () => { list.push(t.key); search.value = ""; draw(); } }, icon("u-plus"), "Add"))));
  };
  search.addEventListener("input", draw);
  const body = h("div", { class: "stack" }, h("p", { class: "muted small" }, "Shown in this order. Hold the handle and drag to move a service."), have, h("div", { class: "field" }, h("span", {}, "Add a service"), search), found);
  const result = modal({ title: "Quick Log Services", body, actions: [
    { label: "Reset", value: () => "reset" }, { label: "Done", primary: true, value: () => list }] });
  draw();
  return result;
}

export async function entryFormView(main, { params, query, entryEdit }) {
  let entry = null;
  let vehicleId = params[0];
  if (entryEdit) { entry = await api(`/api/entries/${params[0]}`); vehicleId = entry.vehicle_id; }
  const [v, catalog] = await Promise.all([api(`/api/vehicles/${vehicleId}`), getCatalog(), loadQuick()]);
  // The parts already identified for this vehicle (Parts tab): a new entry offers the one for the chosen type, ready to keep or remove.
  const vehicleParts = entryEdit ? [] : await api(`/api/parts?vehicle_id=${vehicleId}`).catch(() => []);
  const savedParts = entryEdit ? (await api(`/api/entry_parts?vehicle_id=${vehicleId}`)).filter((p) => p.entry_id === entry.id) : [];

  let kind = knownKind(entry?.kind || "maintenance");
  let quick = !entryEdit;
  const keepType = entry?.type_key || null;
  const validTypes = (k = kind) => typesFor(catalog, k, v.kind, keepType);
  const labelOf = (key) => catalog.types.find((t) => t.key === key)?.label || key;
  const openSections = new Set(["basic", ...(entryEdit ? ["parts", "cost", "by", "notes"].filter((s) => s !== "x") : [])]);

  // ---- shared by every service of the visit ----
  const date = dateField("Date", { value: entry?.date || today(), required: true, modelYear: v.year });
  const mileage = mileageField(`Mileage (${v.mileage_unit})`, { value: entry?.mileage ?? v.current_mileage ?? "" });
  const desc = field("Description", { value: entry?.description || "", maxlength: 500 });
  const notes = field("Notes", { tag: "textarea", value: entry?.notes || "" });
  const legacyParts = entry?.parts_used ? field("Parts used (as typed before)", { tag: "textarea", value: entry.parts_used }) : null;
  let performed = entry?.performed_by || "diy";
  const shop = field("Shop name", { value: entry?.shop_name || "", maxlength: 128 });
  shop.hidden = performed !== "shop";
  // Time to complete (D143): DIY only, in hours and minutes; blank = not timed.  The Service Board fills it from its timer.
  const tm = splitMinutes(entry?.minutes);
  const tHours = h("input", { class: "input", inputmode: "numeric", value: tm.h, maxlength: 4, "aria-label": "Hours" });
  const tMins = h("input", { class: "input", inputmode: "numeric", value: tm.m, maxlength: 4, "aria-label": "Minutes" });
  const took = h("div", { class: "field" }, h("span", {}, "Time to complete"),
    h("div", { class: "inline-row time-boxes" }, tHours, h("span", { class: "muted" }, "h"), tMins, h("span", { class: "muted" }, "min")),
    h("span", { class: "hint" }, "The Service Board timer fills this in. Used in Metrics and Sauron."));
  took.hidden = performed !== "diy";
  const bySeg = segmented([{ value: "diy", label: "DIY" }, { value: "shop", label: "Shop" }], performed, (val) => { performed = val; shop.hidden = val !== "shop" || kind === "expense"; took.hidden = val !== "diy" || kind === "expense"; }, "Who did the work");
  const byField = h("div", { class: "field" }, h("span", {}, "Who did the work"), bySeg);
  const kindSeg = segmented(KIND_ORDER.map((k) => ({ value: k, label: KIND_LABELS[k], icon: kindIcon(k) })), kind, (val) => { kind = val; applyKind(); }, "Kind of record");
  kindSeg.classList.add("seg-grid");
  const totalLine = h("div", { class: "total-line" });

  // ---- one slot per service ----
  const slots = [];
  // The parts saved for a type, ready to keep or remove.  A saved part with nothing in it, or the same part saved twice, is not offered.
  const offered = (key) => { const seen = new Set(); return vehicleParts.filter((x) => x.type_key === key && [x.name, x.brand, x.part_number].some((t) => (t || "").trim()))
    .filter((x) => { const id = [x.name, x.brand, x.part_number].map((t) => (t || "").trim().toLowerCase()).join("|"); if (seen.has(id)) return false; seen.add(id); return true; }); };
  const autoRows = (key) => offered(key).slice(0, 3).map((p) => ({
    name: p.name || "", brand: p.brand || "", part_number: p.part_number || "", origin: "unknown", quantity: 1, unit_cost_cents: null, notes: "", auto: true }));

  const multi = () => slots.length > 1;
  const slotHead = (s) => h("div", { class: "slot-head" }, icon("t-" + s.key, "lg"), h("strong", {}, s.key === "custom" ? (s.custom.input.value.trim() || "Custom") : labelOf(s.key)));

  function makeSlot(key, e = null, saved = []) {
    const s = { key, entry: e, rows: saved.length ? saved.map((p) => ({ ...p })) : (e ? [] : autoRows(key)), savedParts: saved, entryId: e?.id || null, autoTotal: null, autoParts: null };
    s.custom = field("Custom type name", { value: e?.custom_type || "", maxlength: 64, placeholder: "e.g. Ceramic coating" });
    s.cost = moneyField("Total cost", { inputmode: "decimal", value: cents(e?.cost_cents) });
    s.parts = moneyField("Parts", { inputmode: "decimal", value: cents(e?.parts_cost_cents) });
    s.labor = moneyField("Labor", { inputmode: "decimal", value: cents(e?.labor_cost_cents) });
    s.other = moneyField("Other", { inputmode: "decimal", value: cents(e?.other_cost_cents) });
    s.note = h("div", { class: "cost-note small", role: "status" });
    s.files = filePicker({ label: "Add Photos or Receipts" });
    s.partsEl = h("div", { class: "stack" });
    s.partsHint = h("p", { class: "muted small" });
    const lines = () => sumCents(parseMoney(s.parts.input.value), parseMoney(s.labor.input.value), parseMoney(s.other.input.value));
    // The total follows the lines unless it was typed by hand; a disagreement is shown with a way back (Use $X).
    s.syncTotal = () => {
      const sum = lines();
      const r = nextTotal(parseMoney(s.cost.input.value), s.autoTotal, sum);
      s.autoTotal = r.auto;
      // Only a total the form worked out is written into the box; what you are typing is left exactly as typed ("1." stays "1.").
      if (r.total !== parseMoney(s.cost.input.value)) s.cost.input.value = cents(r.total);
      const bad = totalDisagrees(r.total, sum);
      s.note.replaceChildren(...(bad ? [`The lines add up to ${money(sum)}. `, h("button", { class: "btn small", type: "button", onclick: () => { s.cost.input.value = cents(sum); s.autoTotal = sum; s.syncTotal(); } }, `Use ${money(sum)}`)] : []));
      drawTotal();
    };
    // Parts cost follows the listed parts' prices until it is typed by hand.
    s.syncParts = () => {
      const sum = partsTotal(s.rows);
      const cur = parseMoney(s.parts.input.value);
      if (sum !== null && (cur === null || cur === s.autoParts)) { s.parts.input.value = cents(sum); s.autoParts = sum; }
      else if (sum === null && cur !== null && cur === s.autoParts) { s.parts.input.value = ""; s.autoParts = null; }
      s.syncTotal();
    };
    for (const f of [s.parts, s.labor, s.other]) f.input.addEventListener("input", () => { if (f === s.parts) s.autoParts = null; s.syncTotal(); });
    s.cost.input.addEventListener("input", () => { if (parseMoney(s.cost.input.value) !== s.autoTotal) s.autoTotal = null; s.syncTotal(); });
    s.hasData = () => s.rows.some((r) => [r.name, r.brand, r.part_number].some((x) => (x || "").trim()) || r.unit_cost_cents != null)
      || [s.cost, s.parts, s.labor, s.other].some((f) => f.input.value.trim()) || s.files.files().length > 0;
    s.drawParts = () => {
      s.partsEl.replaceChildren(...s.rows.map((r, i) => {
        const bind = (f, k, parse) => { f.input.addEventListener("input", () => { r[k] = parse ? parse(f.input.value) : f.input.value; r.auto = false; }); return f; };
        const unit = moneyField("Unit cost", { inputmode: "decimal", value: cents(r.unit_cost_cents) });
        unit.input.addEventListener("input", () => { r.unit_cost_cents = parseMoney(unit.input.value); r.auto = false; s.syncParts(); });
        const origin = h("div", { class: "field" }, h("span", {}, "Origin"),
          segmented(ORIGINS, r.origin === "oem" || r.origin === "aftermarket" ? r.origin : "", (val) => { r.origin = val; r.auto = false; }, "Origin"));
        const qty = bind(field("Quantity", { inputmode: "numeric", value: r.quantity > 1 ? r.quantity : "" }), "quantity", (t) => parseIntOrNull(t) || 1);
        qty.input.addEventListener("input", () => s.syncParts());
        return h("div", { class: "part-row" },
          h("div", { class: "form-grid" }, bind(field("Part name", { value: r.name || "", maxlength: 128 }), "name"),
            bind(field("Brand", { value: r.brand || "", maxlength: 64 }), "brand"), bind(field("Part number", { value: r.part_number || "", maxlength: 64 }), "part_number")),
          h("div", { class: "form-grid" }, origin, qty, unit),
          h("button", { class: "btn small", type: "button", onclick: () => { s.rows.splice(i, 1); s.drawParts(); s.syncParts(); } }, icon("u-trash"), "Remove this part"));
      }));
    };
    // A new service type replaces only the parts that were filled in automatically (a part you started editing stays).
    s.setKey = (k) => {
      if (k === s.key) return;
      s.key = k;
      if (!s.entry) { s.rows = s.rows.filter((r) => !r.auto).concat(autoRows(k)); s.drawParts(); s.syncParts(); }
    };
    s.addPart = h("button", { class: "btn", type: "button", onclick: () => { s.rows.push({ name: "", brand: "", part_number: "", origin: "unknown", quantity: 1, unit_cost_cents: null, notes: "" }); s.drawParts(); } }, icon("u-plus"), "Add a part");
    s.drawParts();
    s.syncTotal();
    return s;
  }
  // Nothing is chosen for you: a new record starts with no service selected.  `spare` holds the shared cost field while none is.
  let spare = null;
  if (entry) slots.push(makeSlot(entry.type_key, entry, savedParts));
  else { spare = makeSlot(validTypes()[0]?.key || "custom"); spare.rows = []; }
  const live = () => (slots.length ? slots : [spare]);

  function drawTotal() {
    const sums = slots.map((s) => parseMoney(s.cost.input.value));
    const t = sumCents(...sums);
    totalLine.replaceChildren(h("span", {}, "Total"), h("strong", {}, t !== null ? money(t) : "—"));
    totalLine.hidden = !multi();
  }

  function addSlot(key) {
    let s;
    if (!slots.length && spare) { s = spare; spare = null; s.key = ""; s.setKey(key); }   // what was typed in the cost field stays
    else { s = makeSlot(key); s.syncParts(); }
    slots.push(s);
  }
  function removeSlot(s) {
    slots.splice(slots.indexOf(s), 1);
    if (!slots.length) { spare = s; s.rows = []; s.drawParts(); }
  }
  /** The record class changed: keep the services it offers; if none is left, start with the first one. */
  function applyKind() {
    const ok = new Set(validTypes().map((t) => t.key));
    for (const s of [...slots]) if (!ok.has(s.key) && (!entryEdit || slots.length > 1)) removeSlot(s);
    if (slots.length && !ok.has(slots[0].key) && validTypes().length) { slots[0].setKey(validTypes()[0].key); }
    draw();
  }

  // ---- the page ----
  const sub = h("p", { class: "sub muted" });
  const save = h("button", { class: "btn primary", type: "submit" }, icon("u-check"), "Save Entry");
  const form = h("form", { class: "form quick-form", onsubmit: onSubmit });

  const servicesQuick = () => {
    const keys = resolveQuick(savedQuick(), validTypes().map((t) => t.key));
    const selected = new Set(slots.map((s) => s.key));
    const shown = [...keys, ...slots.map((s) => s.key).filter((k) => !keys.includes(k))];
    return h("div", { class: "field" }, h("span", {}, "Service"),
      h("div", { class: "quick-line", role: "group", "aria-label": "Service" },
        ...shown.map((k) => h("button", { class: "chip", type: "button", "aria-pressed": String(selected.has(k)), onclick: () => {
          const s = slots.find((x) => x.key === k);
          if (s) { removeSlot(s); draw(); } else { addSlot(k); draw(); }
        } }, labelOf(k))),
        h("button", { class: "chip chip-edit", type: "button", onclick: async () => {
          const r = await editQuickRow(validTypes(), keys);
          if (r === "reset") await saveQuick(null); else if (Array.isArray(r) && r.length) await saveQuick(r);
          if (r !== null) draw();
        } }, "Edit")));
  };

  // More Detail: the services of the chosen kind are on the form itself (icons under their system's heading), one tap to select and one to unselect.
  const svcSearch = h("input", { class: "input type-search", type: "search", placeholder: "Search services (e.g. brake, chain, oil)", "aria-label": "Search services", oninput: () => draw() });
  const servicesFull = () => {
    const types = validTypes();
    const q = svcSearch.value.trim().toLowerCase();
    const selected = new Set(slots.map((s) => s.key));
    const toggle = (k) => {
      if (entryEdit) { slots[0].setKey(k); }                                  // editing a record changes its one service
      else if (selected.has(k)) removeSlot(slots.find((x) => x.key === k));
      else addSlot(k);
      draw();
    };
    const tile = (t) => h("button", { class: "type-opt", type: "button", "aria-pressed": String(selected.has(t.key)), onclick: () => toggle(t.key) }, icon("t-" + t.key, "lg"), t.label);
    const usual = q || entryEdit ? [] : resolveQuick(savedQuick(), types.map((t) => t.key)).map((k) => types.find((t) => t.key === k)).filter(Boolean);
    const shown = types.filter((t) => !usual.includes(t) && (!q || t.label.toLowerCase().includes(q) || t.category.toLowerCase().includes(q)));   // a Quick Log service is listed once, up top
    const groups = [];
    if (usual.length) groups.push(["Quick Log", usual]);
    for (const c of [...new Set(shown.map((t) => t.category))]) groups.push([c, shown.filter((t) => t.category === c)]);
    return h("div", { class: "field" },
      h("span", {}, slots.length ? `Services (${slots.length} selected)` : "Services"),
      slots.length ? h("div", { class: "chips" }, slots.map((s) => h("button", { class: "chip on", type: "button", "aria-label": entryEdit ? `Selected ${labelOf(s.key)}` : `Remove ${labelOf(s.key)}`, disabled: entryEdit, onclick: () => { removeSlot(s); draw(); } },
        s.key === "custom" && s.custom.input.value.trim() ? s.custom.input.value.trim() : labelOf(s.key), entryEdit ? null : icon("u-x")))) : null,
      svcSearch,
      groups.length ? h("div", { class: "pick-list" }, groups.map(([c, list]) => h("div", { class: "pick-group" }, h("h3", {}, c),
        h("div", { class: "type-grid pick-grid", role: "group", "aria-label": c }, list.map(tile)))))
        : h("p", { class: "muted" }, "No matching services."));
  };

  const section = (id, title, summary, ...kids) => {
    const d = h("details", { class: "sec", "data-sec": id }, h("summary", {}, h("span", {}, title), summary ? h("small", {}, summary) : null), h("div", { class: "sec-body stack" }, ...kids));
    d.open = openSections.has(id);
    d.addEventListener("toggle", () => { d.open ? openSections.add(id) : openSections.delete(id); });
    return d;
  };

  function draw() {
    const expense = kind === "expense";
    mileage.hidden = expense; byField.hidden = expense; shop.hidden = expense || performed !== "shop"; took.hidden = expense || performed !== "diy";
    for (const s of live()) { s.custom.hidden = s.key !== "custom" || !slots.length; s.cost.querySelector("span").textContent = !multi() ? "Total cost" : "Subtotal"; }
    const customs = slots.filter((s) => s.key === "custom").map((s) => s.custom);
    if (quick) {
      // Quick Log: the services, date, mileage, cost, who did it and a note — nothing else.
      const costRows = multi()
        ? h("div", { class: "field" }, h("span", {}, "Cost"), ...slots.map((s) => { const f = s.cost; f.querySelector("span").textContent = labelOf(s.key); return f; }), totalLine)
        : live()[0].cost;
      form.replaceChildren(servicesQuick(), ...customs,
        h("div", { class: "form-grid" }, date, mileage), costRows, byField, shop, took, notes,
        h("div", { class: "btn-row" }, save, h("button", { class: "btn", type: "button", onclick: () => { quick = false; draw(); } }, "More Detail"),
          h("a", { class: "btn", href: `#/v/${v.id}` }, "Cancel")));
    } else {
      const partsKids = expense ? [] : slots.map((s) => h("div", { class: "slot" }, multi() ? slotHead(s) : null, s.partsEl, s.addPart));
      const costKids = multi()
        ? [...slots.map((s) => h("div", { class: "slot" }, slotHead(s), h("div", { class: "form-grid" }, s.parts, s.labor, s.other), s.cost, s.note)), totalLine]
        : [live()[0].cost, h("div", { class: "form-grid" }, live()[0].parts, live()[0].labor, live()[0].other), live()[0].note];
      const partsCount = slots.reduce((n, s) => n + s.rows.length, 0);
      const sumAll = sumCents(...slots.map((s) => parseMoney(s.cost.input.value)));
      const fileCount = slots.reduce((n, s) => n + s.files.files().length, 0);
      form.replaceChildren(
        section("basic", "Basic Details", "", h("div", { class: "field" }, h("span", {}, "Kind of record"), kindSeg), servicesFull(), ...customs,
          h("div", { class: "form-grid" }, date, mileage), desc),
        expense ? null : section("parts", "Parts Used", partsCount ? `${partsCount} part${partsCount === 1 ? "" : "s"}` : "", ...(legacyParts ? [legacyParts] : []), ...partsKids),
        section("cost", "Cost", sumAll !== null ? `Total ${money(sumAll)}` : "", ...costKids),
        expense ? null : section("by", "DIY or Shop", performed === "shop" ? (shop.input.value.trim() || "Shop") : (durText(joinMinutes(tHours.value, tMins.value)) ? `DIY · ${durText(joinMinutes(tHours.value, tMins.value))}` : "DIY"), byField, shop, took),
        section("notes", "Notes, Photos and Receipts", fileCount ? `${fileCount} file${fileCount === 1 ? "" : "s"}` : "", notes,
          ...slots.map((s) => h("div", { class: "field" }, h("span", {}, "Photos & Receipts"), multi() ? slotHead(s) : null, s.files.el))),
        h("div", { class: "btn-row" }, save, h("a", { class: "btn", href: entry ? `#/e/${entry.id}` : `#/v/${v.id}` }, "Cancel")));
    }
    for (const s of live()) { s.syncTotal(); s.drawParts(); }
    sub.textContent = quick ? "Quick Log" : vehicleName(v);
  }

  async function onSubmit(e) {
    e.preventDefault();
    if (!slots.length) { toast("Select a service.", "error"); return; }
    for (const s of slots) {
      if (kind !== "expense" && s.rows.some((r) => [r.name, r.brand, r.part_number, r.notes].some((x) => (x || "").trim()) && !(r.name || "").trim())) {
        toast("Give each part a name (or remove it).", "error"); return;
      }
    }
    save.disabled = true;
    let uploaded = 0, firstId = null;
    try {
      for (const s of slots) {
        const listed = kind === "expense" ? [] : s.rows.filter((r) => [r.name, r.brand, r.part_number, r.notes].some((x) => (x || "").trim()) || r.unit_cost_cents != null);
        const data = { kind, type_key: s.key, custom_type: s.key === "custom" ? s.custom.input.value.trim() : "", date: date.input.value,
          // An ownership expense isn't work done at a mileage: a new one carries none (an old record keeps the one it had).
          mileage: kind === "expense" ? (s.entry?.mileage ?? null) : parseIntOrNull(mileage.input.value), description: desc.input.value.trim(),
          parts_used: s.entry ? (legacyParts ? legacyParts.input.value : s.entry.parts_used) : "", cost_cents: parseMoney(s.cost.input.value),
          parts_cost_cents: parseMoney(s.parts.input.value), labor_cost_cents: parseMoney(s.labor.input.value), other_cost_cents: parseMoney(s.other.input.value),
          performed_by: performed, shop_name: performed === "shop" ? shop.input.value.trim() : "", notes: notes.input.value,
          // The time is the visit's: with several services it goes on the first one only, so hours are never counted twice.
          ...(performed === "diy" && kind !== "expense" ? { minutes: s === slots[0] ? joinMinutes(tHours.value, tMins.value) : null } : (s.entry?.minutes ? { minutes: null } : {})) };
        const saved = await api(s.entryId ? `/api/entries/${s.entryId}` : "/api/entries", { method: s.entryId ? "PATCH" : "POST", body: s.entryId ? data : { vehicle_id: v.id, ...data } });
        s.entryId = saved.id; firstId = firstId || saved.id;
        // The parts list: add new ones, change edited ones, remove the ones taken off.
        const kept = new Set(listed.filter((r) => r.id).map((r) => r.id));
        for (const old of s.savedParts.filter((p) => !kept.has(p.id))) { try { await api(`/api/entry_parts/${old.id}`, { method: "DELETE" }); } catch (err) { showError(err); } }
        for (const r of listed) {
          const body = { name: r.name.trim(), brand: (r.brand || "").trim(), part_number: (r.part_number || "").trim(), origin: r.origin || "unknown",
            quantity: r.quantity || 1, unit_cost_cents: r.unit_cost_cents ?? null, notes: r.notes || "" };
          try { const p = await api(r.id ? `/api/entry_parts/${r.id}` : "/api/entry_parts", { method: r.id ? "PATCH" : "POST", body: r.id ? body : { vehicle_id: v.id, entry_id: saved.id, ...body } }); r.id = r.id || p.id; }
          catch (err) { showError(err); }
        }
        s.savedParts = listed.filter((r) => r.id);
        const chosen = s.files.files();
        if (chosen.length) { save.textContent = "Uploading photos…"; uploaded += await uploadFiles(chosen, v.id, saved.id); s.files.clear(); }
      }
      toast(slots.length > 1 ? `${slots.length} services saved` : uploaded ? `Saved with ${uploaded} file${uploaded === 1 ? "" : "s"}` : "Entry saved");
      location.hash = slots.length > 1 ? `#/v/${v.id}/history` : `#/e/${firstId}`;
    } catch (err) { showError(err); save.disabled = false; save.replaceChildren(icon("u-check"), "Save Entry"); }
  }

  // Log Service from the Service Schedule (issue #82) starts with that service chosen.
  const preset = !entry && query?.get("type");
  if (preset && validTypes().some((t) => t.key === preset)) addSlot(preset);
  draw();
  mount(main, h("a", { class: "back form-back", href: entry ? `#/e/${entry.id}` : `#/v/${v.id}` }, icon("u-chevron_left"), vehicleName(v)),
    h("div", { class: "page-head" }, h("div", {}, h("h1", {}, entry ? "Edit Service" : "Add Service"), sub)),
    h("div", { class: "card" }, form));
}
