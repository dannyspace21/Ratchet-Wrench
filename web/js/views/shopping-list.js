// shopping-list.js — the Shopping List (#/shopping).
//
// One list of everything to buy before doing the work: items added from a
// reminder, from a saved part, or typed in.  Each line can have a quantity,
// an OEM part number, a spec (e.g. "0W-20 full synthetic"), notes, a vehicle
// and the reminder it's for.  Lines are records on the server, so they sync
// to the phone like everything else.
//
// What it deliberately does NOT do:
//   * no cart or payment — "Search" just opens the retailer's own website;
//   * ticking something off as bought never marks maintenance done;
//   * nothing here is an expense — costs are recorded as history entries.

import { api, getCatalog } from "../api.js";
import { h, mount, icon, field, modal, confirmBox, toast, showError, emptyState, vehicleName, parseIntOrNull } from "../ui.js";
import { listItemQuery, listItemsFor, vehicleOf } from "../shopping.js";
import { openShopping, shoppingOn } from "./shopping-ui.js";

const NO_VEHICLE = "";

export async function shoppingListView(main, { query }) {
  const [items, vehicles, reminders, catalog] = await Promise.all([
    api("/api/shopping"), api("/api/vehicles"), api("/api/reminders"), getCatalog()]);
  const byId = Object.fromEntries(vehicles.map((v) => [v.id, v]));
  const remById = Object.fromEntries(reminders.map((r) => [r.id, r]));
  const label = Object.fromEntries(catalog.types.map((t) => [t.key, t.label]));
  let filter = query.get("vehicle") || "all";
  const refresh = () => window.dispatchEvent(new HashChangeEvent("hashchange"));

  const add = h("button", { class: "btn primary", type: "button", onclick: async () => {
    if (await editItem(null, vehicles, reminders, label, filter !== "all" && filter !== "general" ? filter : NO_VEHICLE)) refresh();
  } }, icon("u-plus"), "Add item");
  const bought = items.filter((i) => i.purchased);
  const clear = bought.length ? h("button", { class: "btn", type: "button", onclick: async () => {
    if (!await confirmBox("Remove bought items?", `${bought.length} item${bought.length === 1 ? "" : "s"} marked as bought will be removed from the list.`, "Remove")) return;
    try { for (const i of bought) await api(`/api/shopping/${i.id}`, { method: "DELETE" }); toast("Removed"); refresh(); } catch (e) { showError(e); }
  } }, icon("u-check"), "Remove bought items") : null;

  // Filter: all / one vehicle / general items.
  const options = [{ value: "all", label: "All vehicles" }, ...vehicles.map((v) => ({ value: v.id, label: vehicleName(v) })),
    { value: "general", label: "Not for a vehicle" }];
  const pick = field("Show", { tag: "select", value: filter, options });
  const list = h("div", { class: "stack" });
  // Ticking an item only SELECTS it (issue #60): nothing moves or is crossed out until an action is chosen here.
  const selected = new Set();
  const bar = h("div", { class: "row between shop-actions", hidden: true, role: "group", "aria-label": "Actions for the selected items" });
  const drawBar = () => {
    const chosen = items.filter((i) => selected.has(i.id));
    bar.hidden = !chosen.length;
    if (!chosen.length) return;
    const allBought = chosen.every((i) => i.purchased);
    const setBought = async (value) => {
      try { for (const i of chosen) await api(`/api/shopping/${i.id}`, { method: "PATCH", body: { purchased: value } }); refresh(); } catch (e) { showError(e); }
    };
    bar.replaceChildren(h("span", { class: "muted" }, `${chosen.length} selected`), h("div", { class: "btn-row" },
      h("button", { class: "btn primary", type: "button", onclick: () => setBought(!allBought) }, icon("u-check"), allBought ? "Mark as Not Bought" : "Mark as Bought"),
      h("button", { class: "btn", type: "button", onclick: async () => {
        if (!await confirmBox(`Remove ${chosen.length} item${chosen.length === 1 ? "" : "s"}?`, "They will be removed from the list.", "Remove")) return;
        try { for (const i of chosen) await api(`/api/shopping/${i.id}`, { method: "DELETE" }); toast("Removed"); refresh(); } catch (e) { showError(e); }
      } }, icon("u-trash"), "Remove"),
      h("button", { class: "btn ghost", type: "button", onclick: () => { selected.clear(); draw(); } }, "Clear Selection")));
  };
  const draw = () => {
    drawBar();
    const shown = items.filter((i) => filter === "all" || (filter === "general" ? !i.vehicle_id : i.vehicle_id === filter));
    if (!items.length) {
      mount(list, emptyState("u-basket", "Your Shopping Basket is empty",
        "Add supplies from a reminder or a saved part (“Add to List”), or type one in."));
      return;
    }
    if (!shown.length) { mount(list, h("p", { class: "muted" }, "Nothing on the list for this vehicle.")); return; }
    // Grouped by vehicle, items still to buy first (the server sorts that way).
    const groups = new Map();
    for (const i of shown) {
      const k = i.vehicle_id && byId[i.vehicle_id] ? i.vehicle_id : NO_VEHICLE;
      if (!groups.has(k)) groups.set(k, []);
      groups.get(k).push(i);
    }
    mount(list, [...groups].map(([vid, rows]) => h("section", { class: "stack" },
      h("h2", { class: "section-title" }, vid ? vehicleName(byId[vid]) : "Not for a vehicle"),
      h("div", { class: "list" }, rows.map((i) => itemRow(i, byId[i.vehicle_id], remById[i.reminder_id], label, catalog,
        async () => { if (await editItem(i, vehicles, reminders, label)) refresh(); }, refresh, selected, drawBar))))));
  };
  pick.input.addEventListener("change", () => { filter = pick.input.value; draw(); });
  draw();

  mount(main,
    h("div", { class: "page-head" }, h("div", {}, h("h1", {}, "Shopping Basket"),
      h("p", { class: "muted" }, "Build your parts list for the work ahead")), h("div", { class: "btn-row" }, clear, add)),
    vehicles.length ? h("div", { class: "shop-filter" }, pick) : null,
    bar,
    list,
    h("p", { class: "muted small" }, "Marking an item as bought doesn't mark the maintenance as done or add an expense — record the job in the vehicle's history when you do it."));
}

/** One line of the list. */
function itemRow(i, v, rem, label, catalog, onEdit, refresh, selected, onSelect) {
  const box = h("input", { type: "checkbox", checked: selected.has(i.id), "aria-label": `Select ${i.description}` });
  box.addEventListener("change", () => { if (box.checked) selected.add(i.id); else selected.delete(i.id); onSelect(); });
  const search = shoppingOn(catalog) ? h("button", { class: "btn small", type: "button", "aria-label": `Find Products for ${i.description}`,
    onclick: () => {
      const { query, exact } = listItemQuery(i, v);
      openShopping(`Find Products — ${i.description}`, [{ label: i.description, query, exact, hint: null,
        partNumber: String(i.part_number || "").trim() || null, vehicle: vehicleOf(v) }], catalog, v?.kind);
    } }, icon("u-cart"), "Find Products") : null;
  const remove = h("button", { class: "btn small ghost", type: "button", "aria-label": `Remove ${i.description}`,
    onclick: async () => {
      try { await api(`/api/shopping/${i.id}`, { method: "DELETE" }); toast("Removed from the list"); refresh(); } catch (e) { showError(e); }
    } }, icon("u-trash"));
  const edit = h("button", { class: "btn small ghost", type: "button", "aria-label": `Edit ${i.description}`, onclick: onEdit }, icon("u-edit"));
  return h("div", { class: "item shop-line" + (i.purchased ? " bought" : "") },
    h("label", { class: "check" }, box),
    h("div", { class: "main" },
      h("span", { class: "title" }, i.quantity > 1 ? `${i.quantity} × ` : "", i.description),
      h("span", { class: "meta" },
        i.part_number ? h("strong", {}, `OEM ${i.part_number}`) : null,
        i.spec ? h("span", {}, i.spec) : null,
        rem ? h("span", {}, `For: ${rem.title || label[rem.type_key] || "reminder"}`) : null),
      i.notes ? h("span", { class: "small muted" }, i.notes) : null),
    h("div", { class: "right" }, h("div", { class: "btn-row" }, search, edit, remove)));
}

/** Add or edit one line.  Returns true when something was saved. */
export async function editItem(item, vehicles, reminders, label, vehicleId = NO_VEHICLE) {
  const veh = field("Vehicle", { tag: "select", value: item ? (item.vehicle_id || NO_VEHICLE) : vehicleId,
    options: [{ value: NO_VEHICLE, label: "Not for a vehicle" }, ...vehicles.map((v) => ({ value: v.id, label: vehicleName(v) }))] });
  const desc = field("Item", { value: item?.description || "", maxlength: 200, required: true, placeholder: "e.g. Oil filter" });
  const pn = field("OEM part number", { value: item?.part_number || "", maxlength: 64 });
  const spec = field("Specification", { value: item?.spec || "", maxlength: 200, placeholder: "e.g. 0W-20 full synthetic" });
  const qty = field("Quantity", { inputmode: "numeric", value: item?.quantity ?? 1 });
  const notes = field("Notes", { tag: "textarea", value: item?.notes || "", maxlength: 5000 });
  const choice = await modal({ title: item ? "Edit item" : "Add to shopping list", body: h("div", { class: "form" },
    desc, h("div", { class: "form-grid" }, pn, spec, qty, veh), notes),
  actions: [{ label: "Cancel", value: null }, { label: "Save", primary: true, value: "save" }] });
  if (choice !== "save") return false;
  const description = desc.input.value.trim();
  if (!description) { toast("Describe the item to add it.", "error"); return false; }
  const quantity = Math.min(999, Math.max(1, parseIntOrNull(qty.input.value) || 1));
  const body = { description, part_number: pn.input.value.trim(), spec: spec.input.value.trim(), quantity,
    notes: notes.input.value, vehicle_id: veh.input.value || null };   // an item added for a reminder keeps that link (not sent = unchanged)
  if (item && (item.vehicle_id || null) !== body.vehicle_id) body.reminder_id = null;   // a reminder belongs to one vehicle
  try {
    if (item) await api(`/api/shopping/${item.id}`, { method: "PATCH", body });
    else await api("/api/shopping", { method: "POST", body });
    toast(item ? "Saved" : "Added to the shopping list");
    return true;
  } catch (e) { showError(e); return false; }
}

/** Put a reminder's supplies on the list (skipping lines already there). */
export async function addReminderToList(v, r, name, ctx, catalog) {
  const existing = (await api("/api/shopping")).filter((i) => !i.purchased && i.reminder_id === r.id);
  const lines = listItemsFor(r.type_key, name, ctx, catalog)
    .filter((l) => !existing.some((i) => i.description.toLowerCase() === l.description.toLowerCase()));
  if (!lines.length) { toast("Already on your shopping list"); return 0; }
  for (const l of lines) {
    await api("/api/shopping", { method: "POST", body: { ...l, vehicle_id: v.id, reminder_id: r.id, quantity: 1 } });
  }
  toast(`Added ${lines.length} item${lines.length === 1 ? "" : "s"} to the shopping list`);
  return lines.length;
}

/** Put a saved part on the list (once). */
export async function addPartToList(v, p, typeLabel) {
  const existing = (await api("/api/shopping")).find((i) => !i.purchased && i.part_id === p.id);
  if (existing) { toast("Already on your shopping list"); return; }
  await api("/api/shopping", { method: "POST", body: { vehicle_id: v.id, part_id: p.id, type_key: p.type_key,
    description: p.name || typeLabel, part_number: p.part_number || "", quantity: 1 } });
  toast("Added to the shopping list");
}
