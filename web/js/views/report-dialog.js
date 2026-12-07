// report-dialog.js — Generate Report (issue #86): the report choices, then the PDF.
// It opens on "Complete Vehicle History", so Generate straight away gives the same full report as
// before.  The choices (catalog.json -> "report") and the rules are shared with the phone
// (server/app/report_config.py, android ReportConfig.kt, catalog/report_filter_tests.json).
import { api, getCatalog } from "../api.js";
import { dateText, h, modal, showError, toast } from "../ui.js";
import { wrenchLoader } from "../wrench-loader.js";

/** The query the server reads (empty for the unchanged complete report). */
export function reportQuery(choice, presets) {
  const base = presets.find((p) => p.key === choice.preset) || presets[0];
  const docs = Object.entries(choice.docs || {}).filter(([, m]) => m === "ref" || m === "att");
  const same = choice.preset === "complete" && choice.range === "all" && choice.photos === base.photos
    && choice.notes === base.notes && choice.sections.join(",") === base.sections.join(",") && !docs.length;
  if (same) return "";
  const q = new URLSearchParams({ preset: choice.preset, sections: choice.sections.join(","), photos: choice.photos,
    notes: choice.notes ? "1" : "0", range: choice.range });
  if (choice.range === "custom") { if (choice.from) q.set("from", choice.from); if (choice.to) q.set("to", choice.to); }
  if (choice.photos === "selected") q.set("photo_ids", (choice.photoIds || []).join(","));
  if (docs.length) q.set("docs", docs.map(([id, m]) => `${m}:${id}`).join(","));
  return "?" + q.toString();
}

export async function generateReport(vehicleId) {
  const [catalog, atts, entries] = await Promise.all([getCatalog(), api(`/api/attachments?vehicle_id=${vehicleId}`).catch(() => []),
    api(`/api/entries?vehicle_id=${vehicleId}`).catch(() => [])]);
  const choice = await chooseReport(catalog, atts, entries);
  if (!choice) return;
  await buildReport(vehicleId, reportQuery(choice, catalog.report.presets));
}

function chooseReport(catalog, atts, entries) {
  const report = catalog.report;
  const typeName = (e) => e.custom_type || (catalog.types.find((t) => t.key === e.type_key) || {}).label || "Record";
  const state = { preset: "complete", sections: [], photos: "all", notes: true, range: "all", from: "", to: "" };
  const boxes = report.sections.map((s) => ({ key: s.key, box: h("input", { type: "checkbox" }), label: s.label }));
  const photoAll = h("input", { type: "radio", name: "rw-photos", value: "all" });
  const photoNone = h("input", { type: "radio", name: "rw-photos", value: "none" });
  const photoPick = h("input", { type: "radio", name: "rw-photos", value: "selected" });
  // Choose photos: thumbnails grouped by the record they belong to (issue #86).
  const pics = atts.filter((a) => a.entry_id && a.has_file && /^image\/(jpeg|png)$/.test(a.content_type));
  const picBoxes = pics.map((a) => ({ id: a.id, box: h("input", { type: "checkbox", checked: true, "aria-label": a.caption || "Photo" }) }));
  const byEntry = entries.filter((e) => pics.some((a) => a.entry_id === e.id)).sort((a, b) => (a.date < b.date ? 1 : -1));
  const picker = h("div", { class: "photo-picker" }, byEntry.map((e) => h("div", { class: "photo-group" },
    h("p", { class: "muted small" }, `${dateText(e.date)} · ${typeName(e)}`),
    h("div", { class: "photo-row" }, pics.filter((a) => a.entry_id === e.id).map((a) => {
      const b = picBoxes.find((x) => x.id === a.id);
      return h("label", { class: "photo-pick" }, b.box, h("img", { src: `/api/attachments/${a.id}/thumb`, alt: a.caption || "Photo", loading: "lazy" }));
    })))));
  const showPicker = () => { picker.hidden = !photoPick.checked; };
  // Documents: leave out (default), list it, or attach its pages at the end.
  const cats = report.documents ? report.documents.categories : {};
  const docs = atts.filter((a) => a.has_file && cats[a.category]).map((a) => ({ a,
    sel: h("select", { class: "input", "aria-label": `Include ${a.caption || a.original_name || cats[a.category]}` },
      h("option", { value: "" }, "Leave out"), h("option", { value: "ref" }, "List it"), h("option", { value: "att" }, "Attach its pages")) }));
  const limits = report.documents ? `Attached pages: up to ${report.documents.pages_per_document} per document and ${report.documents.pages_total} in all.` : "";
  const notes = h("input", { type: "checkbox" });
  const ranges = report.ranges.map((r, i) => ({ key: r.key, label: r.label, box: h("input", { type: "radio", name: "rw-range", value: r.key, checked: i === 0 }) }));
  const range = { get value() { return (ranges.find((r) => r.box.checked) || ranges[0]).key; } };
  const from = h("input", { type: "date", class: "input", "aria-label": "From" });
  const to = h("input", { type: "date", class: "input", "aria-label": "To (empty = today)" });
  const dates = h("div", { class: "dates" }, h("label", {}, "From ", from), h("label", {}, "To (empty = today) ", to));
  const presetBtns = report.presets.map((p) => h("button", { type: "button", class: "btn small", "data-key": p.key,
    onclick: () => apply(p) }, p.label));
  const showDates = () => { dates.hidden = range.value !== "custom"; };
  for (const r of ranges) r.box.onchange = showDates;
  for (const r of [photoAll, photoNone, photoPick]) r.onchange = showPicker;
  function apply(p) {
    state.preset = p.key;
    for (const b of boxes) b.box.checked = p.sections.includes(b.key);
    (p.photos === "none" ? photoNone : photoAll).checked = true;
    showPicker();
    notes.checked = p.notes;
    for (const b of presetBtns) { const on = b.dataset.key === p.key; b.classList.toggle("primary", on); b.setAttribute("aria-pressed", String(on)); }
  }
  apply(report.presets[0]);
  showDates();
  const body = h("div", { class: "report-choices stack" },
    h("fieldset", {}, h("legend", {}, "Start from"), h("div", { class: "presets" }, presetBtns)),
    h("fieldset", {}, h("legend", {}, "Include"), boxes.map((b) => h("label", { class: "check" }, b.box, h("span", {}, b.label)))),
    h("fieldset", {}, h("legend", {}, "Dates"), ranges.map((r) => h("label", { class: "check" }, r.box, h("span", {}, r.label))), dates),
    h("fieldset", {}, h("legend", {}, "Photos"),
      h("label", { class: "check" }, photoAll, h("span", {}, "All photos")),
      pics.length ? h("label", { class: "check" }, photoPick, h("span", {}, "Choose photos")) : null,
      h("label", { class: "check" }, photoNone, h("span", {}, "No photos")), picker),
    docs.length ? h("fieldset", {}, h("legend", {}, "Supporting documents"), h("p", { class: "muted small" }, limits),
      docs.map((d) => h("label", { class: "doc-pick" }, h("span", {}, d.a.caption || d.a.original_name || cats[d.a.category],
        h("span", { class: "muted small" }, ` · ${cats[d.a.category]}${d.a.page_count ? ` · ${d.a.page_count} page${d.a.page_count === 1 ? "" : "s"}` : ""}`)), d.sel))) : null,
    h("label", { class: "check" }, notes, h("span", {}, "Include my notes")));
  return modal({ title: "Generate Report", body, actions: [{ label: "Cancel", value: null }, { label: "Generate", primary: true, value: () => ({
    ...state, sections: boxes.filter((b) => b.box.checked).map((b) => b.key), photos: photoNone.checked ? "none" : (photoPick.checked ? "selected" : "all"),
    photoIds: picBoxes.filter((b) => b.box.checked).map((b) => b.id), docs: Object.fromEntries(docs.map((d) => [d.a.id, d.sel.value])),
    notes: notes.checked, range: range.value, from: from.value, to: to.value }) }] });
}

/** Fetch the PDF while the wrench turns; Cancel stops it.  The animation shows only while it builds. */
async function buildReport(vehicleId, query) {
  const ctrl = new AbortController();
  const cancel = h("button", { class: "btn", type: "button", onclick: () => { ctrl.abort(); back.remove(); } }, "Cancel");
  const back = h("div", { class: "modal-back" }, h("div", { class: "modal report-progress", role: "dialog", "aria-modal": "true", "aria-label": "Generating your report" },
    wrenchLoader("Generating your report"), h("p", {}, "Generating your report…"), h("div", { class: "actions" }, cancel)));
  document.body.append(back);
  cancel.focus();
  try {
    const res = await fetch(`/api/vehicles/${vehicleId}/report.pdf${query}`, { credentials: "same-origin", signal: ctrl.signal });
    if (!res.ok) throw new Error(`The report could not be made (${res.status}).`);
    const blob = await res.blob();
    const name = /filename="([^"]+)"/.exec(res.headers.get("Content-Disposition") || "")?.[1] || "vehicle-history.pdf";
    const url = URL.createObjectURL(blob);
    const a = h("a", { href: url, download: name });
    document.body.append(a); a.click(); a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 60_000);
    toast("Report downloaded");
  } catch (e) {
    if (e.name !== "AbortError") showError(e);
  } finally {
    back.remove();
  }
}
