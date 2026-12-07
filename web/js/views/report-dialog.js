// report-dialog.js — Generate Report (issue #86): the report choices, then the PDF.
// It opens on "Complete Vehicle History", so Generate straight away gives the same full report as
// before.  The choices (catalog.json -> "report") and the rules are shared with the phone
// (server/app/report_config.py, android ReportConfig.kt, catalog/report_filter_tests.json).
import { getCatalog } from "../api.js";
import { h, modal, showError, toast } from "../ui.js";
import { wrenchLoader } from "../wrench-loader.js";

/** The query the server reads (empty for the unchanged complete report). */
export function reportQuery(choice, presets) {
  const base = presets.find((p) => p.key === choice.preset) || presets[0];
  const same = choice.preset === "complete" && choice.range === "all" && choice.photos === base.photos
    && choice.notes === base.notes && choice.sections.join(",") === base.sections.join(",");
  if (same) return "";
  const q = new URLSearchParams({ preset: choice.preset, sections: choice.sections.join(","), photos: choice.photos,
    notes: choice.notes ? "1" : "0", range: choice.range });
  if (choice.range === "custom") { if (choice.from) q.set("from", choice.from); if (choice.to) q.set("to", choice.to); }
  return "?" + q.toString();
}

export async function generateReport(vehicleId) {
  const { report } = await getCatalog();
  const choice = await chooseReport(report);
  if (!choice) return;
  await buildReport(vehicleId, reportQuery(choice, report.presets));
}

function chooseReport(report) {
  const state = { preset: "complete", sections: [], photos: "all", notes: true, range: "all", from: "", to: "" };
  const boxes = report.sections.map((s) => ({ key: s.key, box: h("input", { type: "checkbox" }), label: s.label }));
  const photoAll = h("input", { type: "radio", name: "rw-photos", value: "all" });
  const photoNone = h("input", { type: "radio", name: "rw-photos", value: "none" });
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
  function apply(p) {
    state.preset = p.key;
    for (const b of boxes) b.box.checked = p.sections.includes(b.key);
    (p.photos === "none" ? photoNone : photoAll).checked = true;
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
      h("label", { class: "check" }, photoAll, h("span", {}, "All photos")), h("label", { class: "check" }, photoNone, h("span", {}, "No photos"))),
    h("label", { class: "check" }, notes, h("span", {}, "Include my notes")));
  return modal({ title: "Generate Report", body, actions: [{ label: "Cancel", value: null }, { label: "Generate", primary: true, value: () => ({
    ...state, sections: boxes.filter((b) => b.box.checked).map((b) => b.key), photos: photoNone.checked ? "none" : "all",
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
