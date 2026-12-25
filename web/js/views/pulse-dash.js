// pulse-dash.js — the vehicle's Pulse tab on the web (D142, D191): what the phone read from the car, laid out like the Metrics tab and built
// from its parts.  The time range filters everything; a tile, a health sign, a week or a row shows what is behind it.
// Read-only apart from "Add to History": connecting, live readings and Clear Codes are on the phone, which is the one in the car.

import { api, getCatalog } from "../api.js";
import { h, mount, dateText, miles, emptyState, toast, showError, segmented } from "../ui.js";
import { svgEl } from "../alpha/charts.js";
import { STATUS_LABEL, isOpen, readingText, readingSeries, parseReadings, show, PID, relatedComponents, severity } from "../pulse.js";
import { tripsOf, weeks, economy, economyUnit, KM_PER_MILE, L_PER_GAL } from "../trips.js";
import { healthPoints, healthNow, healthChanges, healthText, healthRange, healthWeekly } from "../health.js";
import { trend, perWeek } from "./pulse-charts.js";
import { loadPulse, signChart, amount, when, dayOf, clearFacts, clearTitle } from "./pulse-view.js";

const DAY = 86400000, RANGES = [["all", "All time"], ["90", "90 days"], ["30", "30 days"], ["7", "7 days"]];
const isoDay = (ms) => { const d = new Date(ms); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`; };
const short = (ms) => new Date(ms).toLocaleDateString("en-US", { month: "short", day: "numeric" });
const cap = (s) => s[0].toUpperCase() + s.slice(1);
const css = (el, props) => { for (const k in props) el.style.setProperty(k, props[k]); return el; };

export async function pulseTab(body, v) {
  const [p, entries, cat] = await Promise.all([loadPulse(v.id), api(`/api/entries?vehicle_id=${v.id}`).catch(() => []), getCatalog()]);
  if (!p.snaps.length && !p.codes.length && !p.events.length) {
    return mount(body, emptyState("u-pulse", "No readings yet", "Connect the adapter on the phone's Pulse tab. What it reads syncs here."));
  }
  const unit = v.mileage_unit || "mi", mi = unit === "mi", eu = economyUnit(unit), dist = (km) => (mi ? km / KM_PER_MILE : km), vol = (l) => (mi ? l / L_PER_GAL : l), vu = mi ? "gal" : "L";
  const live = entries.filter((e) => !e.deleted_at && e.kind !== "expense");
  const nameOf = (x) => (x.type_key === "custom" && x.custom_type) || cat.types.find((t) => t.key === x.type_key)?.label || "Custom / other";
  const at = (x) => Date.parse(x.at), lastAt = p.snaps.length ? Math.max(...p.snaps.map(at)) : null, end = Math.max(Date.now(), lastAt || 0);
  const allTrips = tripsOf(p.snaps), points = healthPoints(p.snaps), signs = healthNow(points), watch = signs.filter((x) => !x.healthy);
  const open = p.codes.filter(isOpen), hasTrips = allTrips.length > 0;
  const f = { range: "all", week: null, sign: (watch[0] || signs[0])?.rule.key };
  let view = open.length ? "codes" : p.snaps.length ? "readings" : "codes", expanded = null, all = false;
  const root = h("div", { class: "mx pd" });
  mount(body, root);
  const set = (changes, newView) => { Object.assign(f, changes); if (newView && newView !== view) { view = newView; expanded = null; } all = false; draw(); };

  function draw() {
    const from = f.range === "all" ? 0 : end - Number(f.range) * DAY;
    const snaps = p.snaps.filter((s) => at(s) >= from), trips = allTrips.filter((t) => t.start >= from), wk = weeks(trips);
    const sum = (l, k) => l.reduce((a, t) => a + (t[k] || 0), 0), fuel = (l) => l.filter((t) => t.litres > 0), avg = (l) => economy(sum(fuel(l), "km"), sum(fuel(l), "litres"), unit);
    const all_ = avg(trips);

    const bar = h("div", { class: "mx-bar" }, segmented(RANGES.map(([value, label]) => ({ value, label })), f.range, (r) => set({ range: r, week: null }), "Time range"),
      lastAt ? h("span", { class: "muted small" }, `Last synced reading: ${when(new Date(lastAt).toISOString())}`) : null);

    // ---- tiles
    const tile = (title, value, sub, on, onclick, cls = "") => h("button", { type: "button", class: `mx-kpi${on ? " on" : ""}${cls}`, onclick, "aria-label": `${title}: ${value}. ${sub}` }, h("small", {}, title), h("b", {}, value), h("span", {}, sub));
    const lastClear = p.events.map((e) => e.at).sort().pop();
    const tiles = h("div", { class: "mx-kpis" },
      tile(mi ? "Miles driven" : "Distance driven", trips.length ? Math.round(dist(sum(trips, "km"))).toLocaleString("en-US") : "—", `${trips.length.toLocaleString("en-US")} trip${trips.length === 1 ? "" : "s"}`, view === "trips", () => set({ week: null }, "trips")),
      tile("Average fuel economy", all_ === null ? "—" : amount(all_, 1, eu), all_ === null ? "needs the car's fuel or air flow reading" : `${amount(vol(sum(trips, "litres")), 1, vu)} used`, false, () => set({ week: null }, "trips")),
      tile("Keep an eye on", String(watch.length), signs.length ? (watch.length ? watch.map((x) => x.rule.label).join(", ") : `all ${signs.length} health signs are good`) : "needs a few more drives", false, () => set({ sign: (watch[0] || signs[0])?.rule.key }), watch.length ? " warn" : ""),
      tile("Trouble codes", String(open.length), open.length ? open.map((c) => c.code).join(", ") : lastClear ? `last cleared ${dateText(dayOf(lastClear))}` : "none open", view === "codes", () => set({}, "codes"), open.length ? " warn" : ""));

    mount(root, bar, tiles, signs.length ? h("div", { class: "mx-two" }, signList(), signCard(from)) : null,
      wk.length > 1 ? h("div", { class: "pd-half" }, milesCard(wk), economyCard(wk)) : null, drill(snaps, trips, avg));
  }

  // ---- health: every sign on the left, the chosen one on the right
  function signList() {
    return h("section", { class: "mx-card" }, h("h2", {}, "Health"), h("p", { class: "hint" }, "The last two weeks. Click a sign to see its graph"), h("div", { class: "pd-signs" }, [...watch, ...signs.filter((x) => x.healthy)].map((x) => {
      const r = x.rule, seen = [...healthWeekly(r, points[r.key]).map((w) => w[1]), x.value, r.low ?? x.value, r.high ?? x.value], a = Math.min(...seen), b = Math.max(...seen), pad = (b - a || 1) * 0.2;
      const pos = (n) => `${Math.max(0, Math.min(100, (n - a + pad) / (b - a + 2 * pad) * 100)).toFixed(1)}%`;
      const from = r.low === null ? "0%" : pos(r.low), to = r.high === null ? "100%" : pos(r.high);
      const zone = css(h("i"), { left: from, width: `calc(${to} - ${from})` }), mark = css(h("b"), { left: pos(x.value) });
      return h("button", { type: "button", class: "pd-sign" + (f.sign === r.key ? " on" : ""), "aria-pressed": String(f.sign === r.key), title: cap(healthRange(r, unit)), onclick: () => set({ sign: r.key }) },
        h("span", {}, r.label), h("span", { class: "pd-gauge", "aria-hidden": "true" }, zone, mark), h("span", { class: "mx-num" }, healthText(r, x.value, unit)), h("span", { class: "st" + (x.healthy ? "" : " warn") }, x.healthy ? "Good" : "Watch"));
    })));
  }

  function signCard(from) {
    const x = signs.find((s) => s.rule.key === f.sign), r = x.rule, about = (code) => relatedComponents(code).some((k) => r.parts.includes(k)), ms = (d) => new Date(`${d}T00:00:00`).getTime();
    const pts = { [r.key]: points[r.key].filter((q) => q[0] >= from) }, first = pts[r.key][0]?.[0] ?? 0;
    const marks = [...p.codes.filter((c) => about(c.code)).map((c) => ({ at: Date.parse(c.first_seen), name: `${c.code} found`, color: "--g-aft" })),
      ...p.events.filter((e) => String(e.codes || "").split(",").some((c) => c && about(c))).map((e) => ({ at: Date.parse(e.at), name: "Codes cleared", color: "--acc", hollow: true })),
      ...live.filter((e) => r.parts.includes(e.type_key)).map((e) => ({ at: ms(e.date), name: nameOf(e), color: "--k-maint" }))].filter((m) => m.at >= first).sort((a, b) => a.at - b.at);
    const changes = r.parts.flatMap((part) => { const l = live.filter((e) => e.type_key === part); return Object.entries(healthChanges(part, l.map((e) => [e.id, ms(e.date)]), points)).flatMap(([id, c]) => c.filter((k) => k.rule === r).map((k) => ({ ...k, e: l.find((e) => String(e.id) === id) }))); })
      .sort((a, b) => (a.e.date < b.e.date ? 1 : -1));
    const key = h("div", { class: "pd-key pulse-draw" }, [...marks.map((m) => [m.color, `${m.name}, ${short(m.at)}`, m.hollow ? "ring" : ""]), ["--warn", healthRange(r, unit), "dash"]].map(([c, t, cls]) => h("span", {}, css(h("i", { class: cls }), { "--c": `var(${c})` }), t)));
    return h("section", { class: "mx-card" }, h("div", { class: "pd-head" }, h("div", {}, h("h2", {}, "By week"), h("h3", {}, r.label)), h("div", { class: "v" }, h("b", {}, healthText(r, x.value, unit)), h("span", {}, "last two weeks"))),
      healthWeekly(r, pts[r.key]).length > 1 ? signChart(r, pts, unit, marks.length ? 216 : 264, marks) : h("p", { class: "muted" }, "Not enough readings in this time range for a graph."), key,
      changes[0] ? h("p", {}, `${nameOf(changes[0].e)} on ${dateText(changes[0].e.date)}: ${healthText(r, changes[0].before, unit)} in the two weeks before, ${healthText(r, changes[0].after, unit)} in the last two weeks.`) : null);
  }

  // ---- week by week
  const weekName = (t) => `Week of ${dateText(isoDay(t + DAY / 2))}`;
  function milesCard(wk) {
    const box = h("div"), H = 200, L = 40, B = 22;
    const paint = () => {
      const W = box.clientWidth; if (W < 160) return;
      const top = Math.max(1, ...wk.map((w) => dist(w.km))), pow = 10 ** Math.floor(Math.log10(top)), step = [0.5, 1, 1.5, 2, 2.5, 5].map((m) => m * pow).find((s) => s * 2 >= top) || 5 * pow, y = (n) => H - B - n / (2 * step) * (H - B - 10);
      const svg = svgEl("svg", { width: W, height: H, viewBox: `0 0 ${W} ${H}`, class: "mx-axis", role: "group", "aria-label": "Distance by week" });
      const text = (x, ty, anchor, t) => { const n = svgEl("text", { x, y: ty, "text-anchor": anchor }); n.textContent = t; svg.append(n); };
      for (const n of [0, step, 2 * step]) { svg.append(svgEl("line", { x1: L, x2: W, y1: y(n), y2: y(n), class: "mx-gl" })); text(L - 6, y(n) + 4, "end", n.toLocaleString("en-US")); }
      const t0 = wk[0].week, n = Math.round((wk[wk.length - 1].week - t0) / (7 * DAY)) + 1, bw = (W - L) / n, every = Math.ceil(56 / bw);
      wk.forEach((w) => {
        const i = Math.round((w.week - t0) / (7 * DAY)), x = L + i * bw, d = dist(w.km), label = `${weekName(w.week)}: ${amount(d, 0, unit)}, ${w.trips} trip${w.trips === 1 ? "" : "s"}`;
        const g = svgEl("g", { class: "mx-col" + (f.week === w.week ? " on" : ""), tabindex: 0, role: "button", "aria-label": label }), tip = svgEl("title"); tip.textContent = label;
        const r = svgEl("rect", { x: x + bw * 0.15, width: bw * 0.7, y: y(d), height: Math.max(1, y(0) - y(d)), rx: 3, class: "mx-seg" }); css(r, { fill: "var(--m-maint)" });
        g.append(tip, svgEl("rect", { x, y: 0, width: bw, height: H - B, fill: "transparent", class: "hit" }), r);
        const pick = () => set({ week: f.week === w.week ? null : w.week }, "trips");
        g.addEventListener("click", pick); g.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); pick(); } });
        svg.append(g); if (i % every === 0) text(x + bw / 2, H - 6, "middle", short(w.week));
      });
      box.replaceChildren(svg);
    };
    new ResizeObserver(() => { if (box.clientWidth !== box._w) { box._w = box.clientWidth; paint(); } }).observe(box);
    return h("section", { class: "mx-card" }, h("h2", {}, mi ? "Miles by week" : "Distance by week"), h("p", { class: "hint" }, "Click a week to see its trips"), box);
  }
  function economyCard(wk) {
    const pts = wk.map((w) => [w.week, economy(w.fuelKm, w.litres, unit)]).filter((x) => x[1] !== null);
    return h("section", { class: "mx-card" }, h("h2", {}, "Fuel economy by week"), h("p", { class: "hint" }, "Worked out from the car's fuel or air flow: close, not exact"),
      pts.length > 1 ? trend(pts, { label: "Fuel economy by week", height: 200, least: 0.5, text: (x) => amount(x, 1, eu), tipWhen: weekName }) : h("p", { class: "muted" }, "The car doesn't report what this needs."));
  }

  // ---- everything behind the numbers above
  /** Rows that open under themselves.  rows: [{ id, cells, more: () => element, group }] */
  function table(heads, rows, foot, limit) {
    const tb = h("tbody"), shown = all || !limit ? rows : rows.slice(0, limit); let group = null;
    for (const r of shown) {
      if (r.group && r.group !== group) { group = r.group; tb.append(h("tr", { class: "grp" }, h("td", { colspan: heads.length }, group))); }
      const isOpen_ = expanded === r.id, flip = () => { expanded = isOpen_ ? null : r.id; draw(); }, tr = h("tr", { class: isOpen_ ? "open" : "", tabindex: 0, "aria-expanded": String(isOpen_), onclick: flip }, r.cells);
      tr.addEventListener("keydown", (e) => { if (e.key === "Enter") flip(); });
      tb.append(tr); if (isOpen_) tb.append(h("tr", { class: "more" }, h("td", { colspan: heads.length }, r.more())));
    }
    return h("div", {}, h("table", { class: "mx-table" }, h("thead", {}, h("tr", {}, heads.map(([t, c]) => h("th", { class: c || "" }, t)))), tb, foot ? h("tfoot", {}, h("tr", {}, foot)) : null),
      shown.length < rows.length ? h("p", {}, h("button", { type: "button", class: "btn", onclick: () => { all = true; draw(); } }, `Show all ${rows.length}`)) : null);
  }
  const td = (t, c = "") => h("td", { class: c }, t);

  function drill(snaps, trips, avg) {
    const views = [["readings", "Readings"], ...(hasTrips ? [["trips", "Trips"]] : []), ["codes", "Trouble codes"]];
    const [title, content, extra] = { readings: readingsView, trips: tripsView, codes: codesView }[view](snaps, trips, avg);
    return h("section", { class: "mx-card mx-drill" }, h("div", { class: "row between" }, h("div", {}, h("h2", {}, "Behind these numbers"), h("h3", {}, title)),
      h("div", { class: "row" }, extra, segmented(views.map(([value, label]) => ({ value, label })), view, (k) => set(k === "trips" ? { week: null } : {}, k), "Show"))), content);
  }

  function readingsView(snaps) {
    const series = readingSeries(snaps); if (!series.length) return ["No readings in this time range", h("p", { class: "muted" }, "Pick a longer one above.")];
    const text = (s, x) => readingText(s.key, x, unit), state = (s) => (PID[s.key]?.measure || "").startsWith("pick:");
    return [`${series.length} readings the car reports`, table([["Reading"], ["Last", "r"], ["Low", "r mx-hide-sm"], ["Average", "r mx-hide-sm"], ["High", "r mx-hide-sm"], ["By week", "r spark"]], series.map((s) => {
      const vals = s.series.map((x) => x[1]), pw = perWeek(s.series, 10), none = state(s);
      return { id: `r-${s.key}`, cells: [td(s.label), td(h("b", {}, text(s, s.latest)), "r"), td(none ? "" : text(s, vals.reduce((a, b) => Math.min(a, b))), "r mx-hide-sm"), td(none ? "" : text(s, vals.reduce((a, b) => a + b, 0) / vals.length), "r mx-hide-sm"), td(none ? "" : text(s, vals.reduce((a, b) => Math.max(a, b))), "r mx-hide-sm"),
        h("td", { class: "r spark" }, none ? "" : spark(pw.map((x) => x[1])))],
      more: () => { const d = PID[s.key]?.decimals ?? 1, u = show(s.key, 0, unit)[1], line = (pw.length > 1 ? pw : s.series).map(([t, x]) => [t, show(s.key, x, unit)[0]]);
        return none || line.length < 2 ? h("p", { class: "muted" }, "Nothing to draw for this one.") : trend(line, { label: `${s.label} by week`, height: 220, least: 10 ** -d, text: (x) => amount(x, d, u), tipWhen: (t) => (pw.length > 1 ? `Week of ${dateText(isoDay(t))}` : when(new Date(t).toISOString())) }); } };
    }), null)];
  }

  function tripsView(_, trips, avg) {
    const list = f.week === null ? trips : trips.filter((t) => t.start >= f.week && t.start < f.week + 7 * DAY + DAY / 12), sum = (k) => list.reduce((a, t) => a + (t[k] || 0), 0), e = avg(list), r = (k, x) => (x === null ? "—" : readingText(k, x, unit));
    const eco = (x) => (x === null ? "—" : amount(x, 1, eu)), idle = list.some((t) => t.idle !== null);
    return [f.week === null ? `${list.length} trip${list.length === 1 ? "" : "s"}` : `${weekName(f.week)} · ${list.length} trip${list.length === 1 ? "" : "s"}`,
      table([["Started"], [mi ? "Miles" : "Distance", "r"], ["Minutes", "r"], ["Idling", "r mx-hide-sm"], ["Fuel economy", "r"], ["Fuel used", "r mx-hide-sm"], ["Top speed", "r mx-hide-sm"], ["Hottest coolant", "r mx-hide-sm"], ["Hottest trans.", "r mx-hide-sm"]], list.map((t) => ({ id: `t-${t.start}`,
        cells: [td(when(new Date(t.start).toISOString())), td(amount(dist(t.km), 1, ""), "r"), td(String(t.minutes), "r"), td(t.idle === null ? "—" : `${t.idle} min`, "r mx-hide-sm"), td(eco(economy(t.km, t.litres, unit)), "r"), td(t.litres ? amount(vol(t.litres), 2, vu) : "—", "r mx-hide-sm"),
          td(r("speed", t.top), "r mx-hide-sm"), td(r("coolant", t.hot), "r mx-hide-sm"), td(r("atf_pan", t.atf), "r mx-hide-sm")], more: () => tripMore(t) })),
      [td(`Total (${list.length})`), td(amount(dist(sum("km")), 1, ""), "r"), td(sum("minutes").toLocaleString("en-US"), "r"), td(idle ? `${sum("idle")} min` : "—", "r mx-hide-sm"), td(eco(e), "r"), td(sum("litres") ? amount(vol(sum("litres")), 1, vu) : "—", "r mx-hide-sm"), td("", "mx-hide-sm"), td("", "mx-hide-sm"), td("", "mx-hide-sm")], 10),
      f.week === null ? null : h("button", { class: "mx-chip", type: "button", "aria-label": "Remove filter: week", onclick: () => set({ week: null }) }, short(f.week), h("span", { class: "x" }, "×"))];
  }
  function tripMore(t) {
    const kinds = [["speed", "Speed"], ["coolant", "Coolant"], ["atf_pan", "Transmission fluid"]].filter(([k]) => t.points.filter((x) => x[1][k] !== undefined).length > 1);
    return h("div", { class: "pd-half" }, kinds.slice(0, 2).map(([k, name]) => { const u = show(k, 0, unit)[1];
      return h("div", {}, h("p", { class: "muted small" }, name), trend(t.points.filter((x) => x[1][k] !== undefined).map((x) => [x[0], show(k, x[1][k], unit)[0]]), { label: `${name} during the trip`, height: 180, zero: k === "speed", least: 1, text: (x) => amount(x, 0, u), when: (ms) => `${Math.round((ms - t.start) / 60000)} min` })); }));
  }

  function codesView() {
    const rows = [...p.codes.map((c) => ({ at: c.first_seen, c })), ...p.events.map((e) => ({ at: e.at, e }))].sort((a, b) => (a.at < b.at ? 1 : -1)), rank = (x) => (x.c && isOpen(x.c) ? { high: 0, medium: 1, low: 2 }[severity(x.c.code, x.c.status)] : 9);
    rows.sort((a, b) => rank(a) - rank(b));
    const m = (n) => (n == null ? "—" : miles(n, unit)), add = open.some((c) => !c.in_history);
    return [open.length ? `${open.length} open code${open.length === 1 ? "" : "s"}` : "No open codes",
      rows.length ? table([["Date"], ["Code"], ["What it is"], ["Mileage", "r mx-hide-sm"], ["Status", "r"]], rows.map(({ c, e }) => (c
        ? { id: `c-${c.id}`, cells: [td(dateText(dayOf(c.first_seen))), td(h("span", { class: "pd-code" }, c.code)), td(c.description || "Unknown code"), td(m(c.mileage), "r mx-hide-sm"), td(h("span", { class: `pill ${c.cleared_at ? "ok" : `code-${c.status}`}` }, c.cleared_at ? "Cleared" : STATUS_LABEL[c.status] || c.status), "r")],
          more: () => { const z = parseReadings(c.freeze), keys = Object.keys(z); return h("div", {}, h("p", { class: "muted small" }, [c.cleared_at ? `Cleared ${dateText(dayOf(c.cleared_at))}${c.cleared_by === "car" ? ", by the car itself" : ""}` : "Still open. Clear it with Clear Codes on the phone", keys.length ? "Readings when the code was set:" : null].filter(Boolean).join(". ")),
            keys.length ? h("dl", { class: "pd-freeze" }, keys.map((k) => h("div", {}, h("dt", {}, PID[k]?.label || k), h("dd", {}, readingText(k, z[k], unit))))) : null); } }
        : { id: `e-${e.id}`, cells: [td(dateText(dayOf(e.at))), td("—"), td(clearTitle(e) + (e.codes ? `: ${e.codes.split(",").join(", ")}` : "")), td(m(e.mileage), "r mx-hide-sm"), td(e.kind === "outside" ? "Outside the app" : "On the phone", "r")], more: () => clearFacts(v, e, p, live, cat) }))) : h("p", { class: "muted" }, "No codes read so far."),
      add ? h("button", { type: "button", class: "btn", onclick: addToHistory }, "Add to History") : null];
  }
  async function addToHistory() {
    try {
      for (const c of open.filter((x) => !x.in_history)) Object.assign(c, await api(`/api/diag_codes/${c.id}`, { method: "PATCH", body: { in_history: true } }));
      toast("Added to History > Diagnostics."); draw();
    } catch (e) { showError(e); }
  }

  /** A small line for a table row, scaled to its own low and high. */
  function spark(l) {
    const svg = svgEl("svg", { viewBox: "0 0 150 28", "aria-hidden": "true" }); if (l.length < 2) return svg;
    const a = Math.min(...l), b = Math.max(...l), flat = b - a < 1e-9;
    const line = svgEl("polyline", { points: l.map((x, i) => `${(2 + i * 146 / (l.length - 1)).toFixed(1)},${(flat ? 14 : 25 - (x - a) / (b - a) * 22).toFixed(1)}`).join(" "), fill: "none", "stroke-width": 1.8, "stroke-linejoin": "round" });
    svg.append(css(line, { stroke: "var(--m-maint)" })); return svg;
  }
  draw();
}
