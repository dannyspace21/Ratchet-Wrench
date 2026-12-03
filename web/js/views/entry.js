// entry.js — adding/editing a history entry: maintenance, repair, inspection or ownership expense (with photos and
// receipts), and viewing one entry.

import { api, getCatalog } from "../api.js";
import { KIND_ORDER, KIND_LABELS, knownKind, kindIcon, typesFor } from "../kinds.js";
import { breakdownLine, partLine, partsTotal, sumCents } from "../entry-details.js";
import {
  h, mount, icon, typeBadge, kindPill, money, miles, dateText, today, vehicleName, field, moneyField, dateField, mileageField, segmented, confirmBox,
  toast, showError, parseMoney, parseIntOrNull, filePicker,
} from "../ui.js";

/**
 * Pick the type: a System dropdown (Engine, Brakes, Fluids …) narrows a searchable grid of type icons.  `getTypes()` gives
 * the types valid right now (they change with the record class); returns {el, value, refresh()}.
 */
function typePicker(getTypes, selected, onPick) {
  const state = { value: selected, system: "" };
  const search = h("input", { class: "input type-search", type: "search", placeholder: "Search types (e.g. brake, chain, oil)…", "aria-label": "Search types" });
  const system = h("select", { class: "input", "aria-label": "System" });
  const grid = h("div", { class: "type-grid", role: "group", "aria-label": "Type" });
  const fillSystems = () => {
    const cats = [...new Set(getTypes().map((t) => t.category))];
    if (state.system && !cats.includes(state.system)) state.system = "";
    system.replaceChildren(h("option", { value: "" }, "All systems"), ...cats.map((c) => h("option", { value: c }, c)));
    system.value = state.system;
    system.hidden = cats.length < 2;
  };
  const draw = () => {
    const q = search.value.trim().toLowerCase();
    const shown = getTypes().filter((t) => (!state.system || t.category === state.system)
      && (!q || t.label.toLowerCase().includes(q) || t.category.toLowerCase().includes(q)));
    grid.replaceChildren(...shown.map((t) => h("button", { class: "type-opt", type: "button", "aria-pressed": String(t.key === state.value),
      onclick: () => { state.value = t.key; draw(); onPick?.(t.key); } }, icon("t-" + t.key, "lg"), t.label)));
  };
  search.addEventListener("input", draw);
  system.addEventListener("change", () => { state.system = system.value; draw(); });
  fillSystems(); draw();
  return {
    el: h("div", {}, h("div", { class: "form-grid" }, system, search), grid),
    get value() { return state.value; },
    /** The record class changed: offer its types, and move to the first one if the current type isn't valid for it. */
    refresh() {
      const types = getTypes();
      if (!types.some((t) => t.key === state.value) && types.length) { state.value = types[0].key; onPick?.(state.value); }
      fillSystems(); draw();
    },
  };
}

/** Upload chosen files one by one, attached to an entry. */
async function uploadFiles(files, vehicleId, entryId) {
  let done = 0;
  for (const file of files) {
    const fd = new FormData();
    fd.append("file", file);
    fd.append("vehicle_id", vehicleId);
    fd.append("entry_id", entryId);
    fd.append("category", file.type === "application/pdf" ? "receipt" : "photo");
    fd.append("caption", file.name.replace(/\.[^.]+$/, "").slice(0, 120));
    try { await api("/api/attachments", { method: "POST", body: fd }); done++; } catch (e) { showError(e); }
  }
  return done;
}

export async function entryFormView(main, { params, entryEdit }) {
  let entry = null;
  let vehicleId = params[0];
  if (entryEdit) { entry = await api(`/api/entries/${params[0]}`); vehicleId = entry.vehicle_id; }
  const [v, catalog] = await Promise.all([api(`/api/vehicles/${vehicleId}`), getCatalog()]);
  // The parts already identified for this vehicle (Parts tab): a new entry offers the one for the chosen type, ready to keep or remove.
  const vehicleParts = entryEdit ? [] : await api(`/api/parts?vehicle_id=${vehicleId}`).catch(() => []);
  // Parts the owner already listed on this entry (phase 6 of issue #18).
  const savedParts = entryEdit ? (await api(`/api/entry_parts?vehicle_id=${vehicleId}`)).filter((p) => p.entry_id === entry.id) : [];
  // The record class decides which types are offered.  A record being edited keeps its saved type even if the class
  // wouldn't normally offer it (old records are never reclassified on their own).
  let kind = knownKind(entry?.kind || "maintenance");
  const keep = entry?.type_key || null;
  const types = () => typesFor(catalog, kind, v.kind, keep);
  const kindSeg = segmented(KIND_ORDER.map((k) => ({ value: k, label: KIND_LABELS[k], icon: kindIcon(k) })), kind, (val) => {
    kind = val; picker.refresh(); applyKind();
  }, "Kind of record");
  kindSeg.classList.add("seg-grid");
  const customName = field("Custom type name", { value: entry?.custom_type || "", maxlength: 64, placeholder: "e.g. Ceramic coating" });
  customName.hidden = (entry?.type_key || "oil_change") !== "custom";
  const firstType = types().some((t) => t.key === (entry?.type_key || "oil_change")) ? (entry?.type_key || "oil_change") : (types()[0]?.key || "custom");
  const picker = typePicker(types, firstType, (key) => { customName.hidden = key !== "custom"; autoParts(); });
  customName.hidden = picker.value !== "custom";
  const date = dateField("Date", { value: entry?.date || today(), required: true, modelYear: v.year });
  const mileage = mileageField(`Mileage (${v.mileage_unit})`, { value: entry?.mileage ?? v.current_mileage ?? "" });
  const desc = field("Description", { value: entry?.description || "", maxlength: 500 });
  const parts = field("Parts used", { tag: "textarea", value: entry?.parts_used || "" });
  const cost = moneyField("Total cost", { inputmode: "decimal", value: entry?.cost_cents != null ? (entry.cost_cents / 100).toFixed(2) : "" });
  // Optional breakdown of the total (issue #18): parts / labor / other.  A total typed by hand with no breakdown is always fine.
  const cents = (c) => (c !== null && c !== undefined ? (c / 100).toFixed(2) : "");
  const partsCost = moneyField("Parts", { inputmode: "decimal", value: cents(entry?.parts_cost_cents) });
  const laborCost = moneyField("Labor", { inputmode: "decimal", value: cents(entry?.labor_cost_cents) });
  const otherCost = moneyField("Other", { inputmode: "decimal", value: cents(entry?.other_cost_cents) });
  const breakdown = h("details", { class: "breakdown" }, h("summary", {}, "Break down the cost (optional)"),
    h("div", { class: "form-grid" }, partsCost, laborCost, otherCost),
    h("p", { class: "hint muted small" }, "Leave these empty if you only know the total. When you fill them in and the total is empty, the total is filled in for you — you can still change it."));
  breakdown.open = [entry?.parts_cost_cents, entry?.labor_cost_cents, entry?.other_cost_cents].some((c) => c !== null && c !== undefined);
  let autoTotal = null;   // the last total the breakdown filled in; a total typed by hand is never overwritten
  const fillTotal = () => {
    const sum = sumCents(parseMoney(partsCost.input.value), parseMoney(laborCost.input.value), parseMoney(otherCost.input.value));
    if (sum !== null && (cost.input.value.trim() === "" || cost.input.value === autoTotal)) { autoTotal = (sum / 100).toFixed(2); cost.input.value = autoTotal; }
  };
  for (const f of [partsCost, laborCost, otherCost]) f.input.addEventListener("input", fillTotal);

  // The parts installed (phase 6): what the owner says went in — never filled from "compatible" or "recommended" data.
  const rows = savedParts.map((p) => ({ ...p }));
  const partsList = h("div", { class: "stack" });
  const partsSum = h("p", { class: "muted small" });
  const ORIGINS = [{ value: "oem", label: "OEM" }, { value: "aftermarket", label: "Aftermarket" }];   // neither pressed = not recorded
  const drawSum = () => {
    const total = partsTotal(rows);
    partsSum.textContent = total !== null ? `Parts add up to ${money(total)} (quantity × unit cost) — type it in the cost breakdown if you want it there.` : "";
  };
  const drawParts = () => {
    drawSum();
    partsList.replaceChildren(...rows.map((r, i) => {
      const bind = (f, key, parse) => { f.input.addEventListener("input", () => { r[key] = parse ? parse(f.input.value) : f.input.value; r.auto = false; drawSum(); }); return f; };
      const unit = moneyField("Unit cost", { inputmode: "decimal", value: cents(r.unit_cost_cents) });
      unit.input.addEventListener("input", () => { r.unit_cost_cents = parseMoney(unit.input.value); r.auto = false; drawSum(); });
      const origin = h("div", { class: "field" }, h("span", {}, "Origin"),
        segmented(ORIGINS, r.origin === "oem" || r.origin === "aftermarket" ? r.origin : "", (val) => { r.origin = val; r.auto = false; }, "Origin"));
      return h("div", { class: "part-row" },
        h("div", { class: "form-grid" }, bind(field("Part name", { value: r.name || "", maxlength: 128 }), "name"),
          bind(field("Brand", { value: r.brand || "", maxlength: 64 }), "brand"),
          bind(field("Part number", { value: r.part_number || "", maxlength: 64 }), "part_number")),
        h("div", { class: "form-grid" }, origin, bind(field("Quantity", { inputmode: "numeric", value: r.quantity > 1 ? r.quantity : "" }), "quantity", (t) => parseIntOrNull(t) || 1), unit),
        h("button", { class: "btn small", type: "button", onclick: () => { rows.splice(i, 1); drawParts(); } }, icon("u-trash"), "Remove this part"));
    }));
  };
  const addPart = h("button", { class: "btn", type: "button", onclick: () => { rows.push({ name: "", brand: "", part_number: "", origin: "unknown", quantity: 1, unit_cost_cents: null, notes: "" }); drawParts(); } },
    icon("u-plus"), "Add a part");
  const installed = h("div", { class: "field" }, h("span", {}, "Parts installed"), partsList, partsSum, addPart);
  drawParts();
  // The part already identified for the chosen type (Parts tab) appears here by itself, ready to keep; take it off to enter the one you used.
  // A part you have started editing is never replaced; a new type replaces only the parts that were filled in automatically.
  function autoParts() {
    if (entryEdit) return;
    for (let i = rows.length - 1; i >= 0; i--) if (rows[i].auto) rows.splice(i, 1);
    for (const p of vehicleParts.filter((x) => x.type_key === picker.value).slice(0, 3)) {
      rows.push({ name: p.name || "", brand: p.brand || "", part_number: p.part_number || "", origin: "unknown", quantity: 1, unit_cost_cents: null, notes: "", auto: true });
    }
    drawParts();
  }
  autoParts();
  let performed = entry?.performed_by || "diy";
  const shop = field("Shop name", { value: entry?.shop_name || "", maxlength: 128 });
  shop.hidden = performed !== "shop";
  const byField = h("div", { class: "field" }, h("span", {}, "Who did the work"));
  const bySeg = segmented([{ value: "diy", label: "DIY" }, { value: "shop", label: "Shop" }], performed, (val) => { performed = val; shop.hidden = val !== "shop"; }, "Who did the work");
  byField.append(bySeg);
  const notes = field("Notes", { tag: "textarea", value: entry?.notes || "" });
  // Fields that only make sense for work on the vehicle are hidden for an ownership expense (registration, insurance …);
  // the wording follows the class.  Hidden fields keep their saved values.
  const applyKind = () => {
    const expense = kind === "expense";
    mileage.hidden = expense; byField.hidden = expense; shop.hidden = expense || performed !== "shop"; parts.hidden = expense; installed.hidden = expense;
  };
  const files = filePicker({ label: entry ? "Add more photos or receipts" : "Add photos or receipts" });
  applyKind();

  const save = h("button", { class: "btn primary", type: "submit" }, icon("u-check"), "Save entry");
  const form = h("form", { class: "form", onsubmit: async (e) => {
    e.preventDefault();
    const listed = kind === "expense" ? [] : rows.filter((r) => [r.name, r.brand, r.part_number, r.notes].some((x) => (x || "").trim()) || r.unit_cost_cents != null);
    if (listed.some((r) => !(r.name || "").trim())) { toast("Give each part a name (or remove it).", "error"); return; }
    save.disabled = true;
    const data = { kind, type_key: picker.value, custom_type: picker.value === "custom" ? customName.input.value.trim() : "", date: date.input.value,
      // An ownership expense isn't work done at a mileage: a new one carries none (an old record keeps the one it had).
      mileage: kind === "expense" ? (entry?.mileage ?? null) : parseIntOrNull(mileage.input.value), description: desc.input.value.trim(), parts_used: parts.input.value, cost_cents: parseMoney(cost.input.value),
      parts_cost_cents: parseMoney(partsCost.input.value), labor_cost_cents: parseMoney(laborCost.input.value), other_cost_cents: parseMoney(otherCost.input.value),
      performed_by: performed, shop_name: performed === "shop" ? shop.input.value.trim() : "", notes: notes.input.value };
    try {
      const saved = await api(entry ? `/api/entries/${entry.id}` : "/api/entries", { method: entry ? "PATCH" : "POST", body: entry ? data : { vehicle_id: v.id, ...data } });
      // The parts list: add new ones, change edited ones, remove the ones taken off.
      const keep = new Set(listed.filter((r) => r.id).map((r) => r.id));
      for (const old of savedParts.filter((p) => !keep.has(p.id))) { try { await api(`/api/entry_parts/${old.id}`, { method: "DELETE" }); } catch (err) { showError(err); } }
      for (const r of listed) {
        const body = { name: r.name.trim(), brand: (r.brand || "").trim(), part_number: (r.part_number || "").trim(), origin: r.origin || "unknown",
          quantity: r.quantity || 1, unit_cost_cents: r.unit_cost_cents ?? null, notes: r.notes || "" };
        try { await api(r.id ? `/api/entry_parts/${r.id}` : "/api/entry_parts", { method: r.id ? "PATCH" : "POST", body: r.id ? body : { vehicle_id: v.id, entry_id: saved.id, ...body } }); }
        catch (err) { showError(err); }
      }
      const chosen = files.files();
      if (chosen.length) {
        save.textContent = "Uploading photos…";
        const n = await uploadFiles(chosen, v.id, saved.id);
        toast(`Saved with ${n} file${n === 1 ? "" : "s"}`);
      } else toast("Entry saved");
      location.hash = `#/e/${saved.id}`;
    } catch (err) { showError(err); save.disabled = false; save.replaceChildren(icon("u-check"), "Save entry"); }
  } },
  h("div", { class: "field" }, h("span", {}, "Kind of record"), kindSeg),
  h("div", { class: "field" }, h("span", {}, "Type"), picker.el), customName,
  h("div", { class: "form-grid" }, date, mileage, cost), breakdown, desc,
  byField, shop,
  installed, parts, notes,
  h("div", { class: "field" }, h("span", {}, "Photos & Receipts"), files.el),
  h("div", { class: "btn-row" }, save, h("a", { class: "btn", href: entry ? `#/e/${entry.id}` : `#/v/${v.id}` }, "Cancel")));

  mount(main, h("a", { class: "back", href: `#/v/${v.id}` }, icon("u-chevron_left"), vehicleName(v)),
    h("div", { class: "page-head" }, h("div", {}, h("h1", {}, entry ? "Edit Service" : "Add Service"), h("p", { class: "sub muted" }, vehicleName(v)))),
    h("div", { class: "card" }, form));
}

export async function entryDetailView(main, { params }) {
  const e = await api(`/api/entries/${params[0]}`);
  const [v, catalog, atts] = await Promise.all([api(`/api/vehicles/${e.vehicle_id}`), getCatalog(), api(`/api/attachments?vehicle_id=${e.vehicle_id}`)]);
  const label = Object.fromEntries(catalog.types.map((t) => [t.key, t.label]));
  const listedParts = (await api(`/api/entry_parts?vehicle_id=${e.vehicle_id}`)).filter((p) => p.entry_id === e.id);
  const mine = atts.filter((a) => a.entry_id === e.id && a.has_file);
  const photos = mine.filter((a) => a.content_type.startsWith("image/"));
  const docs = mine.filter((a) => a.content_type === "application/pdf");

  const facts = [["Date", dateText(e.date)], ["Mileage", e.mileage !== null ? miles(e.mileage, v.mileage_unit) : "—"], ["Cost", money(e.cost_cents)],
    ["Done by", e.performed_by === "shop" ? (e.shop_name || "Shop") : "DIY"], ["Source", e.source === "carfax" ? "Imported from Carfax" : "Entered by me"]];

  mount(main, h("a", { class: "back", href: `#/v/${v.id}/history` }, icon("u-chevron_left"), vehicleName(v)),
    h("div", { class: "page-head" },
      h("div", { class: "row" }, typeBadge(e.type_key, e.kind),
        h("div", {}, h("h1", {}, e.custom_type || label[e.type_key] || "Entry"),
          h("p", { class: "sub" }, kindPill(e.kind)))),
      h("div", { class: "btn-row" }, h("a", { class: "btn", href: `#/e/${e.id}/edit` }, icon("u-edit"), "Edit"),
        h("button", { class: "btn danger", type: "button", onclick: async () => {
          if (await confirmBox("Delete entry?", "The entry and its photos will be deleted.")) {
            try { await api(`/api/entries/${e.id}`, { method: "DELETE" }); toast("Entry deleted"); location.hash = `#/v/${v.id}/history`; } catch (err) { showError(err); }
          }
        } }, icon("u-trash"), "Delete"))),
    h("div", { class: "stack-lg" },
      h("div", { class: "stats" }, facts.map(([k, val]) => h("div", { class: "stat" }, h("div", { class: "label" }, k), h("div", { class: "value small" }, val)))),
      e.parts_cost_cents != null || e.labor_cost_cents != null || e.other_cost_cents != null ? h("section", { class: "card" },
        h("h3", {}, "Cost breakdown"), h("p", {}, breakdownLine(e.parts_cost_cents, e.labor_cost_cents, e.other_cost_cents, money)),
        h("p", { class: "muted small" }, "The total above is what reports and Metrics use.")) : null,
      listedParts.length ? h("section", { class: "card" }, h("h3", {}, "Parts installed"),
        h("ul", { class: "plain" }, listedParts.map((p) => h("li", {}, partLine(p, money))))) : null,
      e.description || e.parts_used || e.notes ? h("section", { class: "card stack" },
        e.description ? h("div", {}, h("h3", {}, "Description"), h("p", {}, e.description)) : null,
        e.parts_used ? h("div", {}, h("h3", {}, "Parts used"), h("p", { class: "prewrap" }, e.parts_used)) : null,
        e.notes ? h("div", {}, h("h3", {}, "Notes"), h("p", { class: "prewrap" }, e.notes)) : null) : null,
      h("section", { class: "card" }, h("h2", {}, `Photos (${photos.length})`),
        photos.length ? h("div", { class: "gallery" }, photos.map((a) => h("a", { href: `/api/attachments/${a.id}/file`, target: "_blank", rel: "noopener" },
          h("img", { src: `/api/attachments/${a.id}/thumb`, alt: a.caption || "Photo", loading: "lazy" })))) : h("p", { class: "muted" }, "No photos. Use Edit to add some.")),
      docs.length ? h("section", { class: "card" }, h("h2", {}, "Receipts"), h("div", { class: "list" }, docs.map((a) =>
        h("a", { class: "item", href: `/api/attachments/${a.id}/file` }, h("span", { class: "type-badge neutral" }, icon("u-report", "lg")),
          h("div", { class: "main" }, h("span", { class: "title" }, a.caption || a.original_name || "Receipt"), h("span", { class: "meta" }, `${a.page_count || 1} page(s)`)))))) : null));
}
