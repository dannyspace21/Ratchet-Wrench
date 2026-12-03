// review-panel.js — "Review my old entries" (issue #18, phase 7), shown on a vehicle's History tab.
//
// Records saved under a different kind than the one the owner has chosen for their type (e.g. an oil filter saved as a repair).
// This only PROPOSES the type's kind for such records: nothing changes until the owner confirms (one by one, or the ones
// they tick).  "Keep as is" hides a suggestion for good on this device.  Totals change when a record moves — Ownership expenses are
// counted separately from maintenance cost — and the panel says so.

import { api } from "../api.js";
import { proposeKind, kindLabel } from "../kinds.js";
import { h, money, dateText, toast, showError, confirmBox } from "../ui.js";

const KEY = "rw_review_dismissed";
const dismissed = () => { try { return new Set(JSON.parse(localStorage.getItem(KEY) || "[]")); } catch { return new Set(); } };
const remember = (ids) => { try { localStorage.setItem(KEY, JSON.stringify([...ids])); } catch { /* private window: it simply comes back next time */ } };

/** Returns the panel (or null when there is nothing to propose).  `onChanged()` re-draws the history after records moved. */
export function reviewPanel(entries, catalog, label, onChanged) {
  const hidden = dismissed();
  const proposals = entries.map((e) => ({ e, to: proposeKind(catalog, e.type_key, e.kind) })).filter((p) => p.to && !hidden.has(p.e.id) && !p.e.kind_confirmed);
  // "Keep as is" used to be remembered only on the device where it was pressed (issue #67): send those to the server once, so every device agrees.
  const legacy = entries.filter((e) => hidden.has(e.id) && !e.kind_confirmed && proposeKind(catalog, e.type_key, e.kind));
  legacy.forEach((e) => { api(`/api/entries/${e.id}`, { method: "PATCH", body: { kind_confirmed: true } }).catch(() => {}); e.kind_confirmed = true; });
  if (!proposals.length) return null;
  const ticked = new Set();
  const list = h("div", { class: "stack", hidden: true });
  const change = h("button", { class: "btn primary", type: "button" });
  const refresh = () => { change.textContent = `Change the ticked records (${ticked.size})`; change.disabled = !ticked.size; };

  const apply = async (rows) => {
    const names = rows.map((p) => `${label[p.e.type_key] || p.e.type_key} (${dateText(p.e.date)}): ${kindLabel(p.e.kind)} → ${kindLabel(p.to)}`);
    const ok = await confirmBox(`Change ${rows.length} record${rows.length === 1 ? "" : "s"}?`,
      `${names.slice(0, 6).join("; ")}${names.length > 6 ? `; …and ${names.length - 6} more` : ""}. Only their kind changes; everything else stays. Totals move too: Ownership expenses are counted separately from maintenance cost.`, "Change");
    if (!ok) return;
    let done = 0;
    for (const p of rows) {
      try { await api(`/api/entries/${p.e.id}`, { method: "PATCH", body: { kind: p.to } }); done++; } catch (err) { showError(err); }
    }
    if (done) toast(`${done} record${done === 1 ? "" : "s"} changed`);
    onChanged();
  };
  const keep = async (rows) => {
    rows.forEach((p) => hidden.add(p.e.id)); remember(hidden);
    onChanged();   // at once (this device remembers it); the server copy follows
    for (const p of rows) { try { await api(`/api/entries/${p.e.id}`, { method: "PATCH", body: { kind_confirmed: true } }); } catch (err) { showError(err); } }
  };

  for (const p of proposals) {
    const box = h("input", { type: "checkbox", "aria-label": `Select ${label[p.e.type_key] || p.e.type_key}` });
    box.addEventListener("change", () => { if (box.checked) ticked.add(p.e.id); else ticked.delete(p.e.id); refresh(); });
    list.append(h("div", { class: "review-row" }, box,
      h("div", { class: "main" }, h("strong", {}, p.e.custom_type || label[p.e.type_key] || "Entry"),
        h("span", { class: "muted small" }, `${dateText(p.e.date)} · ${money(p.e.cost_cents)}`),
        h("span", { class: "small" }, `${kindLabel(p.e.kind)} → ${kindLabel(p.to)}`)),
      h("button", { class: "btn small", type: "button", onclick: () => apply([p]) }, "Change"),
      h("button", { class: "btn small", type: "button", onclick: () => keep([p]) }, "Keep as is")));
  }
  list.append(h("div", { class: "btn-row" }, change,
    h("button", { class: "btn", type: "button", onclick: () => { list.querySelectorAll("input[type=checkbox]").forEach((b, i) => { b.checked = true; ticked.add(proposals[i].e.id); }); refresh(); } }, "Tick all"),
    h("button", { class: "btn", type: "button", onclick: () => keep(proposals) }, "Keep all as they are")));
  change.addEventListener("click", () => apply(proposals.filter((p) => ticked.has(p.e.id))));
  refresh();

  const open = h("button", { class: "btn", type: "button", "aria-expanded": "false" }, `Review ${proposals.length} record${proposals.length === 1 ? "" : "s"}`);
  open.addEventListener("click", () => { list.hidden = !list.hidden; open.setAttribute("aria-expanded", String(!list.hidden)); });
  return h("section", { class: "card review stack" },
    h("h3", {}, `${proposals.length} older record${proposals.length === 1 ? "" : "s"} may belong in a different category`),
    h("p", { class: "muted small" }, "These were saved under a different category than the one you've chosen. Nothing changes without your approval."),
    open, list);
}
