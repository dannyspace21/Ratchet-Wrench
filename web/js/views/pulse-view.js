// pulse-view.js — Pulse on the web (issue #21, D142).  The phone reads the car through its OBD-II adapter; what it reads syncs here and is
// shown read-only: the last readings, trouble codes with their freeze frames, when codes were cleared, and the saved readings over time.
// Connecting, live readings and Clear Codes are phone-only (they talk to the car), so this page says so instead of offering them.
// The Pulse tab itself is in pulse-dash.js; here is what it shares with History, Reminders and Sauron.

import { api, getCatalog } from "../api.js";
import { h, mount, icon, dateText, miles, emptyState, modal } from "../ui.js";
import { QUICK, STATUS_LABEL, isOpen, codesText, severity, readingText, readingSeries, parseReadings, diagSummary, show, PID, addMakerNames, relatedComponents } from "../pulse.js";
import { healthPoints, healthNow, healthChanges, healthText, healthRange, healthWeekly } from "../health.js";
import { trend, perWeek, lanes } from "./pulse-charts.js";

const SVG_NS = "http://www.w3.org/2000/svg";
export const when = (iso) => {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return "";
  const pad = (n) => String(n).padStart(2, "0");
  // Local date and time, written the app's way (not the browser's own format).
  return `${dateText(`${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`)} ${((d.getHours() + 11) % 12) + 1}:${pad(d.getMinutes())} ${d.getHours() < 12 ? "AM" : "PM"}`;
};
export const dayOf = (iso) => String(iso || "").slice(0, 10);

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
  for (const s of snaps) for (const k of Object.keys(parseReadings(s.readings))) if (!PID[k] && !k.startsWith("trip_") && k !== "veh_km") need.add(k);
  if (!need.size) return;
  try {
    const r = await fetch(new URL("../../obd/names.tsv", import.meta.url));
    if (r.ok) addMakerNames(await r.text(), need);
  } catch { /* offline: the readings show under their short keys */ }
}

/** One health sign, week by week, with its healthy limits dashed. */
export function signChart(rule, points, unit, height, marks = []) {
  const c = (x) => show(rule.reading, x, unit)[0], u = show(rule.reading, 0, unit)[1];
  return trend(healthWeekly(rule, points[rule.key]).map(([t, x]) => [t, c(x)]), { label: `${rule.label} by week`, least: PID[rule.reading].decimals ? 0.1 : 1, height, marks, unit: u === "%" || u.startsWith("°") ? u.slice(0, 1) : "",
    limits: [rule.low, rule.high].filter((l) => l !== null).map(c), text: (x) => amount(x, PID[rule.reading].decimals || 1, u), tipWhen: (t) => `Week of ${dateText(new Date(t).toISOString().slice(0, 10))}` });
}
export const amount = (x, d, u) => x.toLocaleString("en-US", { minimumFractionDigits: d, maximumFractionDigits: d }) + (u === "%" || u.startsWith("°") ? u : ` ${u}`);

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

/** Codes and "Codes cleared" events, newest first. */
function timeline(v, codes, events) {
  const rows = [...codes.map((c) => ({ at: c.cleared_at || c.first_seen, el: () => codeRow(v, c) })),
    ...events.map((e) => ({ at: e.at, el: () => clearedRow(v, e) }))];
  return rows.sort((a, b) => (a.at < b.at ? 1 : a.at > b.at ? -1 : 0)).map((r) => r.el());
}

function clearedRow(v, e) {
  const list = String(e.codes || "").split(",").filter(Boolean);
  return h("button", { type: "button", class: "item code-item cleared-item", onclick: () => clearDialog(v, e) },
    h("span", { class: "type-badge neutral" }, icon("u-check", "lg")),
    h("div", { class: "main" }, h("span", { class: "title" }, clearTitle(e)),
      h("span", { class: "meta" }, h("span", {}, dateText(dayOf(e.at))),
        e.mileage !== null && e.mileage !== undefined ? h("span", {}, miles(e.mileage, v.mileage_unit)) : null,
        h("span", {}, list.length ? list.join(", ") : e.kind === "outside" ? "Outside the app" : "Clean baseline"))), icon("u-chevron_right"));
}

async function clearDialog(v, e) {
  const [p, entries, cat] = await Promise.all([loadPulse(v.id, { snapshots: false }), api(`/api/entries?vehicle_id=${v.id}`).catch(() => []), getCatalog()]);
  await modal({ title: clearTitle(e), body: clearFacts(v, e, p, entries, cat), actions: [{ label: "Close", primary: true, value: true }] });
}
export const clearTitle = (e) => (e.codes || e.kind === "outside" ? "Codes cleared" : "Clean baseline");

/** One clear: which codes, when they were first found, whether they came back, and the work logged since. */
export function clearFacts(v, e, p, entries, cat) {
  const list = String(e.codes || "").split(",").filter(Boolean), unit = v.mileage_unit || "mi";
  const known = (c) => p.codes.filter((x) => x.code === c).sort((a, b) => (a.first_seen < b.first_seen ? 1 : -1));
  const found = list.flatMap((c) => known(c).filter((x) => x.first_seen <= e.at).slice(0, 1)), back = list.flatMap((c) => known(c).filter((x) => x.first_seen > e.at).slice(-1));
  const name = (x) => (x.type_key === "custom" && x.custom_type) || cat.types.find((t) => t.key === x.type_key)?.label || "Custom / other";
  const since = entries.filter((x) => !x.deleted_at && x.kind !== "expense" && x.date > dayOf(e.at)).sort((a, b) => (a.date < b.date ? -1 : 1));
  const driven = e.mileage != null && v.current_mileage != null ? v.current_mileage - e.mileage : null;
  const at = (iso, m) => [dateText(dayOf(iso)), m != null ? miles(m, unit) : null].filter(Boolean).join(" · ");
  const rows = [[list.length > 1 ? "Codes" : "Code", e.kind === "outside" ? "Not known: cleared outside the app" : list.length ? list.map((c) => [c, known(c)[0]?.description].filter(Boolean).join(" · ")).join("; ") : "None stored"], ["Cleared", at(e.at, e.mileage)],
    ...(found.length ? [["First found", at(found[0].first_seen, found[0].mileage)]] : []),
    ...(list.length ? [["Came back?", back.length ? `${back[0].code}, ${at(back[0].first_seen, back[0].mileage)}` : driven > 0 ? `No, in ${miles(driven, unit)}` : "Not so far"]] : []),
    ["Work done since", since.length ? since.slice(0, 3).map((x) => `${name(x)}, ${dateText(x.date)}`).join("; ") + (since.length > 3 ? ` and ${since.length - 3} more` : "") : "None yet"]];
  return h("dl", { class: "clear-facts" }, rows.map(([a, b]) => h("div", {}, h("dt", {}, a), h("dd", {}, b))));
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

/** Sauron > Overview: the Diagnostics card, only when there is something to count. */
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

// ---------------------------------------------------------------------------------------------------- for Sauron

/** Sauron > Pulse Readings: each saved value over time, with low, average and high. */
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
        trend(perWeek(s.series).map(([t, x]) => [t, show(s.key, x, unit)[0]]), { label: `${s.label} by week`, least: 10 ** -(PID[s.key]?.decimals ?? 1), height: 170, text: (x) => amount(x, PID[s.key]?.decimals ?? 1, show(s.key, 0, unit)[1]),
          tipWhen: (t) => `Week of ${dateText(new Date(t).toISOString().slice(0, 10))}` }),
        h("p", { class: "al-cov" }, (PID[s.key]?.measure || "").startsWith("pick:") ? `${vals.length.toLocaleString("en-US")} saved` : `low ${f(Math.min(...vals))} · average ${f(avg)} · high ${f(Math.max(...vals))} · ${vals.length.toLocaleString("en-US")} saved`));
    })));
}

/** Sauron > Trouble Codes: codes found, clears and services on one line, then every code and clear, newest first. */
export function troubleCodesSection(v, p, live = [], nameOf = () => "") {
  if (!p.codes.length && !p.events.length) return h("div", { class: "al-w" }, h("h2", {}, "No trouble codes read yet"),
    h("p", { class: "al-cov" }, "Codes the phone's adapter reads, and each time they're cleared, show here as a timeline."));
  const ms = (iso) => Date.parse(iso), events = p.events.slice().sort((a, b) => (a.at < b.at ? -1 : 1)), last = events[events.length - 1], unit = v.mileage_unit || "mi";
  const from = Math.min(...p.codes.map((c) => ms(c.first_seen)), ...events.map((e) => ms(e.at)), ...p.snaps.map((s) => ms(s.at))), to = Math.max(Date.now(), from + 86400000);
  const picked = h("p", { class: "al-cov" }, "Pick a dot to see what it is.");
  const pick = (it) => { picked.textContent = [it.title, dateText(new Date(it.at).toISOString().slice(0, 10)), it.mileage != null ? miles(it.mileage, unit) : null].filter(Boolean).join(" · "); };
  const services = live.filter((e) => e.kind !== "expense").map((e) => ({ at: ms(`${e.date}T12:00:00`), title: nameOf(e), mileage: e.mileage })).filter((e) => e.at >= from);
  const since = last && last.mileage != null && v.current_mileage != null ? `${miles(v.current_mileage - last.mileage, unit)} since the last one` : null;
  return h("div", { class: "al-stack" },
    h("div", { class: "al-w" }, h("div", { class: "al-top" }, h("h2", {}, "When the codes were cleared"), h("span", { class: "al-cov" }, [`${events.length} clear${events.length === 1 ? "" : "s"}`, since].filter(Boolean).join(" · "))),
      lanes([{ name: "Codes found", color: "--g-aft", items: p.codes.map((c) => ({ at: ms(c.first_seen), title: `${c.code} · ${c.description || "Unknown code"}`, mileage: c.mileage })) },
        { name: "Codes cleared", color: "--acc", hollow: true, items: events.map((e) => ({ at: ms(e.at), title: e.codes ? `Codes cleared: ${e.codes.split(",").join(", ")}` : e.kind === "outside" ? "Codes cleared outside the app" : clearTitle(e), mileage: e.mileage })) },
        { name: "Services", color: "--k-maint", items: services }], from, to, pick), picked),
    h("div", { class: "al-w" }, h("div", { class: "al-top" }, h("h2", {}, "Codes over time")), h("div", { class: "list" }, timeline(v, p.codes, p.events))));
}

/** Sauron > Overview: what changed after a service, and the signs outside their healthy range.  Two numbers side by side, not a claim that one caused the other. */
export function insightCards(v, p, live, nameOf) {
  const unit = v.mileage_unit || "mi", points = healthPoints(p.snaps), now = healthNow(points), dayMs = (iso) => new Date(`${iso}T00:00:00`).getTime(), parts = {};
  for (const e of live) (parts[e.type_key] ||= []).push([e.id, dayMs(e.date)]);
  const byId = new Map(live.map((e) => [e.id, e]));
  const about = (rule, code) => relatedComponents(code).some((k) => rule.parts.includes(k));
  const marks = (rule) => [...p.codes.filter((c) => about(rule, c.code)).map((c) => ({ at: Date.parse(c.first_seen), name: `${c.code} found`, color: "--g-aft" })),
    ...p.events.filter((e) => (e.codes || "").split(",").some((c) => c && about(rule, c))).map((e) => ({ at: Date.parse(e.at), name: "Cleared", color: "--acc", hollow: true })),
    ...live.filter((e) => rule.parts.includes(e.type_key)).map((e) => ({ at: dayMs(e.date), name: nameOf(e), color: "--k-maint" }))].filter((m) => m.at >= points[rule.key][0][0]);
  const card = (title, sub, rule, text) => { const m = marks(rule); return h("div", { class: "al-w" }, h("div", { class: "al-top" }, h("h2", {}, title), h("span", { class: "al-cov" }, sub)), signChart(rule, points, unit, 220, m),
    h("div", { class: "al-legend" }, [...m.map((x) => [x.color, `${x.name}, ${dateText(new Date(x.at).toISOString().slice(0, 10)).replace(/, \d{4}$/, "")}`, x.hollow]), ["--warn", healthRange(rule, unit), "dash"]].map(([c, t, k]) => {
      const i = h("i", { class: k === "dash" ? "dash" : k ? "ring" : "dot" }); i.style.setProperty("--c", `var(${c})`); return h("span", { class: "al-lg" }, i, t); })), h("p", {}, text)); };
  const changed = Object.entries(parts).flatMap(([part, list]) => Object.entries(healthChanges(part, list, points)).flatMap(([id, l]) => l.map((c) => ({ ...c, e: byId.get(id) })))).sort((a, b) => (a.e.date < b.e.date ? 1 : -1));
  const cards = [...changed.slice(0, 2).map((c) => card(`${c.rule.label} since ${nameOf(c.e)}`, dateText(c.e.date), c.rule, `${healthText(c.rule, c.before, unit)} in the two weeks before, ${healthText(c.rule, c.after, unit)} in the last two weeks.`)),
    ...now.filter((x) => !x.healthy).map((x) => card(`${x.rule.label}: keep an eye on it`, "Last two weeks", x.rule, `Now ${healthText(x.rule, x.value, unit)}, ${healthRange(x.rule, unit)}.`))];
  return cards.length ? h("div", { class: "al-row2" }, cards) : null;
}
