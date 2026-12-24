// pulse-view.js — Pulse on the web (issue #21, D142).  The phone reads the car through its OBD-II adapter; what it reads syncs here and is
// shown read-only: the last readings, trouble codes with their freeze frames, when codes were cleared, and the saved readings over time.
// Connecting, live readings and Clear Codes are phone-only (they talk to the car), so this page says so instead of offering them.
// The one change made here is "Add to History", an ordinary edit of the code records that syncs back to the phone.

import { api } from "../api.js";
import { h, mount, icon, dateText, miles, emptyState, toast, showError } from "../ui.js";
import { QUICK, STATUS_LABEL, isOpen, codesText, severity, readingText, readingSeries, parseReadings, diagSummary, show, PID, addMakerNames } from "../pulse.js";

const SVG_NS = "http://www.w3.org/2000/svg";
const when = (iso) => {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return "";
  const pad = (n) => String(n).padStart(2, "0");
  // Local date and time, written the app's way (not the browser's own format).
  return `${dateText(`${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`)} ${((d.getHours() + 11) % 12) + 1}:${pad(d.getMinutes())} ${d.getHours() < 12 ? "AM" : "PM"}`;
};
const dayOf = (iso) => String(iso || "").slice(0, 10);

/** Everything Pulse synced for one vehicle (an older server without Pulse answers 404: then there is simply nothing). */
export async function loadPulse(vid, { snapshots = true } = {}) {
  const get = (kind) => api(`/api/${kind}?vehicle_id=${vid}`).catch(() => []);
  const [codes, events, snaps] = await Promise.all([get("diag_codes"), get("diag_events"), snapshots ? get("obd_snapshots") : Promise.resolve([])]);
  const live = (l) => l.filter((x) => !x.deleted_at);
  const p = { codes: live(codes), events: live(events), snaps: live(snaps) };
  await nameMakerReadings(p.snaps);
  return p;
}

/** The names of manufacturer sensors are a long list, so it's only fetched when a saved reading needs it. */
async function nameMakerReadings(snaps) {
  const need = new Set();
  for (const s of snaps) for (const k of Object.keys(parseReadings(s.readings))) if (!PID[k]) need.add(k);
  if (!need.size) return;
  try {
    const r = await fetch(new URL("../../obd/names.tsv", import.meta.url));
    if (r.ok) addMakerNames(await r.text(), need);
  } catch { /* offline: the readings show under their short keys */ }
}

/** Pulse tab of the vehicle page. */
export async function pulseTab(body, v) {
  const p = await loadPulse(v.id);
  const draw = () => {
    const series = readingSeries(p.snaps);
    const open = p.codes.filter(isOpen).sort((a, b) => sevRank(a) - sevRank(b) || (a.code < b.code ? -1 : 1));
    const closed = p.codes.filter((c) => !isOpen(c)).sort((a, b) => (a.cleared_at < b.cleared_at ? 1 : -1));
    const lastAt = series.length ? Math.max(...series.map((s) => s.at)) : null;
    mount(body, h("div", { class: "stack pulse" },
      phoneNote(lastAt),
      readingsCard(v, series, lastAt),
      codesCard(v, open, async () => {
        const todo = open.filter((c) => !c.in_history);
        try {
          for (const c of todo) Object.assign(c, await api(`/api/diag_codes/${c.id}`, { method: "PATCH", body: { in_history: true } }));
          toast("Added to History > Diagnostics.");
          draw();
        } catch (e) { showError(e); }
      }),
      closed.length || p.events.length ? earlierCard(v, closed, p.events) : null));
  };
  draw();
}

const sevRank = (c) => ({ high: 0, medium: 1, low: 2 })[severity(c.code, c.status)];

function phoneNote(lastAt) {
  // No explanation of the phone and the adapter here (issue #113): just when the phone last sent a reading.
  return lastAt ? h("p", { class: "muted small pulse-note" }, `Last reading synced: ${when(new Date(lastAt).toISOString())}`) : null;
}

function readingsCard(v, series, lastAt) {
  const unit = v.mileage_unit || "mi";
  if (!series.length) {
    return h("section", { class: "card" }, h("div", { class: "section-title" }, h("h2", {}, "Last readings")),
      h("p", { class: "muted" }, "No readings yet. Connect the adapter on the phone's Pulse tab; while it's connected, a reading of each value is saved every minute and syncs here."));
  }
  const ordered = [...series.filter((s) => QUICK.includes(s.key)), ...series.filter((s) => !QUICK.includes(s.key))];
  return h("section", { class: "card" },
    h("div", { class: "section-title" }, h("h2", {}, "Last readings"), h("span", { class: "muted small" }, lastAt ? when(new Date(lastAt).toISOString()) : "")),
    h("div", { class: "pulse-tiles" }, ordered.map((s) => h("div", { class: "pulse-tile" + (QUICK.includes(s.key) ? " quick" : "") },
      h("b", {}, readingText(s.key, s.latest, unit)), h("span", { class: "muted small" }, s.label)))));
}

function codeRow(v, c) {
  const freeze = parseReadings(c.freeze);
  const keys = Object.keys(freeze);
  const sev = severity(c.code, c.status);
  return h("div", { class: `item code-item sev-${sev}` },
    h("span", { class: "code-badge" }, c.code),
    h("div", { class: "main" },
      h("span", { class: "title" }, c.description || "Unknown code"),
      h("span", { class: "meta" }, h("span", {}, `First seen ${dateText(dayOf(c.first_seen))}`),
        c.mileage !== null && c.mileage !== undefined ? h("span", {}, miles(c.mileage, v.mileage_unit)) : null,
        c.cleared_at ? h("span", {}, `Cleared ${dateText(dayOf(c.cleared_at))} ${c.cleared_by === "car" ? "(the car stopped reporting it)" : "(on the phone)"}`) : null,
        c.in_history ? h("span", {}, "In History") : null),
      keys.length ? h("details", { class: "freeze" }, h("summary", {}, "Freeze frame (when the code was set)"),
        h("dl", {}, keys.flatMap((k) => [h("dt", {}, PID[k]?.label || k), h("dd", {}, readingText(k, freeze[k], v.mileage_unit || "mi"))]))) : null),
    h("div", { class: "right" }, c.cleared_at ? h("span", { class: "pill ok" }, "Cleared")
      : h("span", { class: `pill code-${c.status}` }, STATUS_LABEL[c.status] || c.status)));
}

function codesCard(v, open, addToHistory) {
  const needHistory = open.some((c) => !c.in_history);
  return h("section", { class: "card", id: "trouble-codes" },
    h("div", { class: "section-title" }, h("h2", {}, open.length ? `Trouble codes · ${codesText(open.length)}` : "Trouble codes"),
      needHistory ? h("button", { type: "button", class: "btn", onclick: addToHistory }, icon("u-list"), "Add to History") : null),
    open.length ? h("div", { class: "list" }, open.map((c) => codeRow(v, c)))
      : h("p", { class: "muted" }, "No open trouble codes. Codes the phone's adapter reads show here."),
    open.length ? h("p", { class: "muted small" }, "To clear them, use Clear Codes on the phone's Pulse tab while it's connected to the car. " +
      "The codes are saved to History first.") : null);
}

function earlierCard(v, closed, events) {
  return h("section", { class: "card" }, h("div", { class: "section-title" }, h("h2", {}, "Earlier codes")),
    h("div", { class: "list" }, timeline(v, closed, events)));
}

/** Codes and "Codes cleared" events, newest first. */
function timeline(v, codes, events) {
  const rows = [...codes.map((c) => ({ at: c.cleared_at || c.first_seen, el: () => codeRow(v, c) })),
    ...events.map((e) => ({ at: e.at, el: () => clearedRow(v, e) }))];
  return rows.sort((a, b) => (a.at < b.at ? 1 : a.at > b.at ? -1 : 0)).map((r) => r.el());
}

function clearedRow(v, e) {
  const list = String(e.codes || "").split(",").filter(Boolean);
  return h("div", { class: "item code-item cleared-item" },
    h("span", { class: "type-badge neutral" }, icon("u-check", "lg")),
    h("div", { class: "main" }, h("span", { class: "title" }, "Codes cleared"),
      h("span", { class: "meta" }, h("span", {}, dateText(dayOf(e.at))),
        e.mileage !== null && e.mileage !== undefined ? h("span", {}, miles(e.mileage, v.mileage_unit)) : null,
        h("span", {}, list.length ? list.join(", ") : "no codes were open"))));
}

/** History > Diagnostics: codes added to History, and each time codes were cleared. */
export function diagHistoryList(list, v, p) {
  const rows = timeline(v, p.codes.filter((c) => c.in_history), p.events);
  mount(list, ...(rows.length ? rows : [emptyState("u-pulse", "No diagnostics yet",
    "Codes you add to History from Pulse, and each time codes are cleared, show here.")]));
}

/** Under "Add reminder": the vehicle's open codes (only when there are some). */
export function reminderCodesCard(v, codes) {
  const open = codes.filter(isOpen);
  if (!open.length) return null;
  return h("a", { class: "card codes-card", href: `#/v/${v.id}/pulse` },
    h("div", { class: "row between" }, h("b", {}, icon("u-warning"), " ", codesText(open.length)), icon("u-chevron_right")),
    h("div", { class: "muted small" }, open.slice(0, 4).map((c) => h("div", {}, `${c.code} · ${c.description || "Unknown code"}`)),
      open.length > 4 ? h("div", {}, `and ${open.length - 4} more`) : null));
}

/** Metrics (and Sauron/Frodo): the Diagnostics card, only when there is something to count. */
export function diagMetricsCard(v, p) {
  if (!p.codes.length && !p.events.length) return null;
  const s = diagSummary(p.codes, p.events);
  const facts = [s.lastCleared ? `Last cleared ${dateText(dayOf(s.lastCleared))}` : null,
    s.mostFrequent && s.mostFrequent[1] > 1 ? `${s.mostFrequent[0]} came back ${s.mostFrequent[1]} times` : null].filter(Boolean);
  return h("a", { class: "card diag-card", href: `#/v/${v.id}/pulse` },
    h("div", { class: "section-title" }, h("h2", {}, "Diagnostics"), h("span", { class: "muted small" }, "From Pulse on the phone")),
    h("div", { class: "diag-nums" }, [["Codes found", s.found], ["Open", s.open], ["Times cleared", s.clears]].map(([l, n]) =>
      h("div", { class: "diag-num" + (l === "Open" && n > 0 ? " warn" : "") }, h("b", {}, String(n)), h("span", { class: "muted small" }, l)))),
    facts.length ? h("p", { class: "muted small" }, facts.join(" · ")) : null);
}

// ---------------------------------------------------------------------------------------------------- Frodo's two extra sections

/** Frodo > Pulse Readings: each saved value over time, with low, average and high. */
export function pulseReadingsSection(v, p) {
  const unit = v.mileage_unit || "mi";
  const series = readingSeries(p.snaps);
  if (!series.length) return h("div", { class: "al-w" }, h("h2", {}, "No readings saved yet"),
    h("p", { class: "al-cov" }, "Connect the adapter on the phone's Pulse tab. While it's connected, a reading of each value is saved every minute, syncs, and shows here."));
  const first = Math.min(...series.map((s) => s.series[0][0])), last = Math.max(...series.map((s) => s.at));
  const total = p.snaps.length;
  return h("div", {},
    h("p", { class: "al-cov" }, `${total.toLocaleString("en-US")} snapshot${total === 1 ? "" : "s"} saved · ${dateText(new Date(first).toISOString().slice(0, 10))} to ${dateText(new Date(last).toISOString().slice(0, 10))}`),
    h("div", { class: "al-row2 pulse-charts" }, series.map((s) => {
      const vals = s.series.map(([, x]) => x);
      const f = (x) => readingText(s.key, x, unit);
      const avg = vals.reduce((a, b) => a + b, 0) / vals.length;
      return h("div", { class: "al-w" }, h("div", { class: "al-top" }, h("h2", {}, s.label), h("b", {}, f(s.latest))),
        readingChart(s.series.map(([t, x]) => [t, show(s.key, x, unit)[0]]), s.label),
        h("p", { class: "al-cov" }, (PID[s.key]?.measure || "").startsWith("pick:") ? `${vals.length.toLocaleString("en-US")} saved` : `low ${f(Math.min(...vals))} · average ${f(avg)} · high ${f(Math.max(...vals))} · ${vals.length.toLocaleString("en-US")} saved`));
    })));
}

/** Frodo > Trouble Codes: every code and clear, newest first. */
export function troubleCodesSection(v, p) {
  if (!p.codes.length && !p.events.length) return h("div", { class: "al-w" }, h("h2", {}, "No trouble codes read yet"),
    h("p", { class: "al-cov" }, "Codes the phone's adapter reads, and each time they're cleared, show here as a timeline."));
  return h("div", { class: "al-w" }, h("div", { class: "al-top" }, h("h2", {}, "Codes over time")),
    h("div", { class: "list" }, timeline(v, p.codes, p.events)));
}

function readingChart(points, label) {
  const W = 640, H = 140, P = 10;
  const svg = document.createElementNS(SVG_NS, "svg");
  svg.setAttribute("viewBox", `0 0 ${W} ${H}`); svg.setAttribute("class", "chart pulse-chart"); svg.setAttribute("preserveAspectRatio", "none");
  svg.setAttribute("role", "img"); svg.setAttribute("aria-label", `${label} over time`);
  if (points.length < 2) return svg;
  const xs = points.map((q) => q[0]), ys = points.map((q) => q[1]);
  const [x0, x1, y0, y1] = [Math.min(...xs), Math.max(...xs), Math.min(...ys), Math.max(...ys)];
  const sx = (x) => P + ((x - x0) / Math.max(1, x1 - x0)) * (W - 2 * P);
  const sy = (y) => H - P - ((y - y0) / (y1 - y0 || 1)) * (H - 2 * P);
  const d = points.map((q, i) => `${i ? "L" : "M"}${sx(q[0]).toFixed(1)} ${sy(q[1]).toFixed(1)}`).join("");
  const path = (cls, dd) => { const e = document.createElementNS(SVG_NS, "path"); e.setAttribute("class", cls); e.setAttribute("d", dd); return e; };
  svg.append(path("area", `${d}L${sx(x1)} ${H - P}L${sx(x0)} ${H - P}Z`), path("line", d));
  return svg;
}
