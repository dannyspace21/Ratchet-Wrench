// entry.js — adding/editing a history entry: maintenance, repair, inspection or ownership expense (with photos and
// receipts), and viewing one entry.

import { durText } from "../jobtime.js";
import { api, getCatalog } from "../api.js";
import { KIND_ORDER, KIND_LABELS, knownKind, kindIcon, typesFor } from "../kinds.js";
import { breakdownLine, partLine, partsTotal, sumCents } from "../entry-details.js";
import {
  h, mount, icon, typeBadge, kindPill, money, miles, dateText, today, vehicleName, field, moneyField, dateField, mileageField, segmented, confirmBox,
  toast, showError, parseMoney, parseIntOrNull, filePicker,
} from "../ui.js";

export { entryFormView } from "./entry-form.js";

export async function entryDetailView(main, { params }) {
  const e = await api(`/api/entries/${params[0]}`);
  const [v, catalog, atts] = await Promise.all([api(`/api/vehicles/${e.vehicle_id}`), getCatalog(), api(`/api/attachments?vehicle_id=${e.vehicle_id}`)]);
  const label = Object.fromEntries(catalog.types.map((t) => [t.key, t.label]));
  const listedParts = (await api(`/api/entry_parts?vehicle_id=${e.vehicle_id}`)).filter((p) => p.entry_id === e.id);
  const mine = atts.filter((a) => a.entry_id === e.id && a.has_file);
  const photos = mine.filter((a) => a.content_type.startsWith("image/"));
  const docs = mine.filter((a) => a.content_type === "application/pdf");

  const facts = [["Date", dateText(e.date)], ["Mileage", e.mileage !== null ? miles(e.mileage, v.mileage_unit) : "—"], ["Cost", money(e.cost_cents)],
    ["Done by", e.performed_by === "shop" ? (e.shop_name || "Shop") : "DIY"], ...(e.minutes && e.performed_by !== "shop" ? [["Took", durText(e.minutes)]] : []), ["Source", e.source === "carfax" ? "Imported from Carfax" : "Entered by me"]];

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
