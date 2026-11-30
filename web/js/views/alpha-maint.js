// alpha-maint.js — Alpha phase 2a (issue #16): the Maintenance and Components sections of the Alpha tab, and the recurring-repairs list.
// All figures come from alpha/calc2.js (tested against catalog/alpha_phase2_tests.json) and only read the filtered records.
// Wording for gaps is the same everywhere: "needs two records" · "needs two mileages" · "not enough history" · "no reminder set".

import { h, money, dateText } from "../ui.js";
import { components, recurring } from "../alpha/calc2.js";
import { svgEl, cssVar } from "../alpha/charts.js";

const st = (el, props) => { for (const k in props) el.style.setProperty(k, props[k]); return el; };
const tenths = (t) => `${(t / 10).toFixed(1)} mo`;
const tenth1 = (t) => (t / 10).toFixed(1);
const signed = (p) => `${p > 0 ? "+" : p < 0 ? "−" : ""}${Math.abs(p)}%`;
const perText = (t) => (t == null ? "—" : tenth1(t));
const windows = new Map();   // the recurring-repair window, remembered per vehicle while the page re-draws

/** The one-word state shown beside a component: the worst of its miles and months comparisons. */
function pillOf(r) {
  const rem = r.reminder;
  if (rem.state !== "set") return null;
  const s = [rem.milesCompare?.status, rem.monthsCompare?.status].filter(Boolean);
  if (!s.length) return null;
  return s.includes("long") ? ["late", "ran long"] : s.includes("early") ? ["ok", "earlier than planned"] : ["ok", "on schedule"];
}

/** Gaps between records, drawn as dots on one scale, with the reminder's interval (dashed) and the median (solid). */
function gapPlot(root, row, unit, recById, openHref) {
  const useMiles = row.gaps.some((g) => g.miles != null && !g.typo);
  const pts = row.gaps.filter((g) => (useMiles ? g.miles != null && !g.typo : true)).map((g) => ({ g, v: useMiles ? g.miles : g.months }));
  const rem = row.reminder.state === "set" ? (useMiles ? row.reminder.intervalMiles : row.reminder.intervalMonths != null ? row.reminder.intervalMonths * 10 : null) : null;
  const med = useMiles ? row.miles.median : row.months.median;
  const W = 400, H = 150, P = { l: 56, r: 34, t: 16, b: 26 };   // the reminder and median are named in the legend under the chart, not on it
  const vals = [...pts.map((p) => p.v), ...(rem ? [rem] : [])];
  const lo = Math.min(...vals), hi = Math.max(...vals), pad = Math.max((hi - lo) * 0.2, hi * 0.05, 1);
  const y0 = Math.max(0, lo - pad), y1 = hi + pad;
  const x = (i) => P.l + (pts.length < 2 ? (W - P.l - P.r) / 2 : i * (W - P.l - P.r) / (pts.length - 1));
  const y = (v) => P.t + (H - P.t - P.b) * (1 - (v - y0) / (y1 - y0));
  const ink3 = cssVar(root, "--ink3"), grid = cssVar(root, "--grid"), acc = cssVar(root, "--acc"), warn = cssVar(root, "--warn"), bg = cssVar(root, "--l1");
  const svg = svgEl("svg", { viewBox: `0 0 ${W} ${H}`, role: "img", class: "al-gap", "aria-label": `${row.label}: gaps between records` });
  const fmt = (v) => (useMiles ? Math.round(v).toLocaleString() : tenth1(v));
  for (const f of [0, 0.5, 1]) {
    const v = y0 + (y1 - y0) * f;
    svg.append(svgEl("line", { x1: P.l, x2: W - P.r, y1: y(v), y2: y(v), stroke: grid }));
    const t = svgEl("text", { x: P.l - 6, y: y(v) + 3.5, "text-anchor": "end", fill: ink3, "font-size": 12 }); t.textContent = fmt(v); svg.append(t);
  }
  if (rem) {
    svg.append(svgEl("line", { x1: P.l, x2: W - P.r, y1: y(rem), y2: y(rem), stroke: warn, "stroke-dasharray": "4 4" }));
  }
  if (med != null) {
    svg.append(svgEl("line", { x1: P.l, x2: W - P.r, y1: y(med), y2: y(med), stroke: acc }));
  }
  // At most one date label per ~56 units of width, so many gaps never pile their labels up.
  const dx = pts.length < 2 ? Infinity : (W - P.l - P.r) / (pts.length - 1);
  const step = Math.max(1, Math.ceil(56 / dx));
  pts.forEach((p, i) => {
    const to = recById.get(p.g.to);
    const a = svgEl("a", { href: openHref(p.g.to), class: "al-dotlink" });
    const c = svgEl("circle", { cx: x(i), cy: y(p.v), r: 6, fill: acc, stroke: bg, "stroke-width": 2 });
    const tt = svgEl("title"); tt.textContent = `${dateText(to.date)}: ${useMiles ? `${p.v.toLocaleString()} ${unit}` : tenths(p.v)} since the previous record. Open the record.`;
    c.append(tt); a.append(c); svg.append(a);
    const showLabel = (pts.length - 1 - i) % step === 0;   // counted from the newest, so it always has a label and the spacing is even
    if (showLabel) {
      const lab = svgEl("text", { x: x(i), y: H - 7, "text-anchor": "middle", fill: ink3, "font-size": 12 });
      lab.textContent = new Date(+to.date.slice(0, 4), +to.date.slice(5, 7) - 1, 1).toLocaleDateString(undefined, { month: "short", year: "2-digit" });
      svg.append(lab);
    }
  });
  return svg;
}

export function maintenanceSections({ root, live, reminders, catalog, v, openHref }) {
  const unit = v.mileage_unit || "mi";
  const recById = new Map(live.map((e) => [e.id, e]));
  const mi = (n) => `${n.toLocaleString()} ${unit}`;

  const maintBox = h("div", { class: "al-cards" });
  const maintCov = h("span", { class: "al-cov" });
  const maintMore = h("button", { type: "button", class: "al-link al-more" });
  const compBox = h("div", { class: "al-scroll" });
  const compCov = h("span", { class: "al-cov" });
  const recBox = h("div", { class: "al-recur" });
  const recCov = h("span", { class: "al-cov" });
  let showAllMaint = false;
  const open = new Set();   // components whose gap list is open

  const monthsIn = h("input", { type: "number", min: "1", max: "120", id: "al-win-months", inputmode: "numeric", "aria-label": "Window in months" });
  const milesIn = h("input", { type: "number", min: "100", max: "200000", step: "100", id: "al-win-miles", inputmode: "numeric", "aria-label": `Window in ${unit}` });
  const win = () => windows.get(v.id) || { months: 12, miles: 12000 };

  const maintenance = h("section", { id: "al-maintenance", "aria-label": "Maintenance intelligence" },
    h("div", { class: "al-w" },
      h("div", { class: "al-top" }, h("div", {}, h("h2", {}, "Maintenance intelligence"), maintCov), h("span", { class: "al-cov" }, "How often each service really happens, next to your reminder")),
      maintBox, maintMore));
  const comps = h("section", { id: "al-components", "aria-label": "Components" },
    h("div", { class: "al-w" }, h("div", { class: "al-top" }, h("div", {}, h("h2", {}, "Components"), compCov), h("span", { class: "al-cov" }, "Select a row to see its gaps")), compBox),
    h("div", { class: "al-w" },
      h("div", { class: "al-top" }, h("div", {}, h("h2", {}, "Recurring repairs"), recCov),
        h("div", { class: "al-window" }, h("label", { for: "al-win-months" }, "Repaired again within"), monthsIn, h("span", {}, "months or"), milesIn, h("label", { for: "al-win-miles" }, unit))),
      recBox));

  const setWin = () => {
    const m = Math.min(120, Math.max(1, parseInt(monthsIn.value, 10) || 12)), k = Math.min(200000, Math.max(100, parseInt(milesIn.value, 10) || 12000));
    windows.set(v.id, { months: m, miles: k });
    redrawRecurring(lastList);
  };
  monthsIn.addEventListener("change", setWin); milesIn.addEventListener("change", setWin);
  let lastList = [], lastComp = null;

  function reminderLine(r) {
    const rem = r.reminder;
    if (rem.state === "none") return "no reminder set";
    if (rem.state === "several") return "more than one reminder for this, so no comparison";
    const bits = [];
    if (rem.intervalMiles) bits.push(mi(rem.intervalMiles));
    if (rem.intervalMonths) bits.push(`${rem.intervalMonths} month${rem.intervalMonths === 1 ? "" : "s"}`);
    return `reminder every ${bits.join(" / ")}`;
  }

  function card(r) {
    const pill = pillOf(r);
    const head = h("div", { class: "al-top" }, h("h3", { class: "al-ct" }, r.label),
      pill ? h("span", { class: `al-pill al-${pill[0]}` }, pill[1]) : r.n < 2 ? h("span", { class: "al-pill al-na" }, "needs two records") : null);
    const kids = [head, h("div", { class: "al-dim al-sm" }, `${r.n} record${r.n === 1 ? "" : "s"} · ${reminderLine(r)}`)];
    if (r.n >= 2 && (r.months.of > 0)) {
      kids.push(gapPlot(root, r, unit, recById, openHref));
      // what the two lines are, named under the chart so no label can sit on top of another
      const useMiles = r.gaps.some((g) => g.miles != null && !g.typo);
      const remV = r.reminder.state === "set" ? (useMiles ? r.reminder.intervalMiles : r.reminder.intervalMonths != null ? r.reminder.intervalMonths * 10 : null) : null;
      const medV = useMiles ? r.miles.median : r.months.median;
      const showV = (n) => (useMiles ? `${n.toLocaleString()} ${unit}` : tenths(n));
      kids.push(h("div", { class: "al-lgline" },
        medV != null ? h("span", { class: "al-lg" }, h("i", { class: "al-solid" }), `median ${showV(medV)}`) : null,
        remV != null ? h("span", { class: "al-lg" }, h("i", { class: "al-dash al-warnline" }), `reminder ${showV(remV)}`) : null));
      const facts = [];
      facts.push(r.miles.median != null ? h("span", {}, h("b", { class: "al-num" }, mi(r.miles.median)), ` typical (${r.miles.min.toLocaleString()} – ${r.miles.max.toLocaleString()})`) : h("span", { class: "al-dim" }, "miles: needs two mileages"));
      facts.push(h("span", {}, h("b", { class: "al-num" }, tenths(r.months.median)), ` typical (${tenth1(r.months.min)} – ${tenth1(r.months.max)})`));
      const rem = r.reminder;
      if (rem.state === "set") {
        if (rem.milesCompare) facts.push(h("span", {}, `miles ${signed(rem.milesCompare.pct)} · ${rem.milesLonger.longer} of ${rem.milesLonger.of} gaps longer than the reminder`));
        if (rem.monthsCompare) facts.push(h("span", {}, `months ${signed(rem.monthsCompare.pct)} · ${rem.monthsLonger.longer} of ${rem.monthsLonger.of} gaps longer than the reminder`));
      }
      const typos = r.gaps.filter((g) => g.typo).length;
      if (typos) facts.push(h("span", { class: "al-warn" }, `${typos} gap${typos === 1 ? "" : "s"} left out: the mileage went down, which looks like a typo`));
      kids.push(h("div", { class: "al-facts" }, ...facts));
    }
    return h("div", { class: "al-card" }, ...kids);
  }

  function drawMaintenance(c) {
    maintBox.replaceChildren();
    // Services you repeat (two or more records) and anything with a reminder, repeated ones first.
    const rows = c.rows.filter((r) => r.n >= 2 || r.reminder.state !== "none");
    maintCov.textContent = `${rows.length} component${rows.length === 1 ? "" : "s"} with repeats or a reminder · based on ${lastList.length} records in view`;
    if (!rows.length) { maintBox.append(h("p", { class: "al-dim" }, "Nothing repeats yet. Once a service is recorded twice, its rhythm appears here.")); maintMore.hidden = true; return; }
    const shown = showAllMaint ? rows : rows.slice(0, 6);
    for (const r of shown) maintBox.append(card(r));
    maintMore.hidden = rows.length <= 6; maintMore.textContent = showAllMaint ? "Show fewer" : `Show all ${rows.length}`;
    maintMore.onclick = () => { showAllMaint = !showAllMaint; drawMaintenance(c); };
  }

  function drawComponents(c) {
    compBox.replaceChildren();
    compCov.textContent = c.spanDays == null ? "" : `Frequencies use the whole history in view: ${(c.spanDays / 365.25).toFixed(1)} years${c.spanMiles ? `, ${mi(c.spanMiles)}` : ""}`;
    if (!c.rows.length) { compBox.append(h("p", { class: "al-dim" }, "Nothing matches these filters.")); return; }
    const head = h("tr", {}, ...["Component", "Records", "Per year", `Per 10k ${unit}`, "Typical gap", "Lifetime", "Cost"].map((t) => h("th", { scope: "col" }, t)));
    const body = h("tbody");
    for (const r of c.rows) {
      const isOpen = open.has(r.key);
      const gapText = r.n < 2 ? "needs two records" : r.miles.median != null ? `${mi(r.miles.median)} · ${tenths(r.months.median)}` : `${tenths(r.months.median)} · needs two mileages`;
      const life = !r.wear ? "time between records" : r.n < 2 ? "not enough history" : r.lifetime.miles != null ? `${mi(r.lifetime.miles)} · ${tenths(r.lifetime.months)}` : `${tenths(r.lifetime.months)} · needs two mileages`;
      const tr = h("tr", { class: "al-crow", "aria-expanded": String(isOpen) },
        h("td", {}, h("button", { type: "button", class: "al-rowbtn", "aria-expanded": String(isOpen), onclick: () => { isOpen ? open.delete(r.key) : open.add(r.key); drawComponents(c); } }, r.label)),
        h("td", { class: "al-num" }, String(r.n)), h("td", { class: "al-num" }, perText(r.perYear)),
        h("td", { class: r.per10k == null ? "al-dim" : "al-num" }, r.per10k == null ? "needs two mileages" : tenth1(r.per10k)),
        h("td", { class: r.n < 2 ? "al-dim" : "al-num" }, gapText), h("td", { class: r.wear && r.n >= 2 ? "al-num" : "al-dim" }, life),
        h("td", { class: "al-num" }, r.withCost ? money(r.cents) : "no cost entered"));
      body.append(tr);
      if (isOpen) {
        // every record of the component, oldest first, with the time and miles between each pair (a component with 2 records has 1 gap)
        const list = h("ul", { class: "al-gaps" });
        r.ids.forEach((id, i) => {
          const e = recById.get(id);
          list.append(h("li", {}, h("a", { href: openHref(id) }, dateText(e.date)),
            h("span", { class: "al-dim" }, ` · ${e.mileage == null ? "mileage not recorded" : mi(e.mileage)} · ${e.cost_cents == null ? "no cost entered" : money(e.cost_cents)}`)));
          const g = r.gaps[i];
          if (g) list.append(h("li", { class: "al-gapline al-dim" }, `↳ ${tenths(g.months)} later`,
            g.miles == null ? " · needs two mileages" : g.typo ? h("span", { class: "al-warn" }, ` · mileage went down (${g.miles.toLocaleString()}): left out`) : ` · ${mi(g.miles)}`));
        });
        if (r.ids.length < 2) list.append(h("li", { class: "al-dim" }, "Only one record, so there is no gap yet."));
        body.append(h("tr", { class: "al-cdetail" }, h("td", { colspan: "7" }, list)));
      }
    }
    compBox.append(h("table", { class: "al-table" }, h("thead", {}, head), body));
  }

  function redrawRecurring(list) {
    const w = win(); monthsIn.value = String(w.months); milesIn.value = String(w.miles);
    const rows = recurring(list, catalog, w);
    recBox.replaceChildren();
    recCov.textContent = `Repair records only · the same component repaired again within ${w.months} month${w.months === 1 ? "" : "s"} or ${w.miles.toLocaleString()} ${unit}, whichever comes first`;
    if (!rows.length) { recBox.append(h("p", { class: "al-dim" }, "No component was repaired again inside this window.")); return; }
    for (const r of rows) {
      const kids = [h("div", { class: "al-top" }, h("h3", { class: "al-ct" }, r.label), h("span", { class: "al-pill al-late" }, `repaired again ${r.pairs.length === 1 ? "once" : `${r.pairs.length} times`}`))];
      for (const p of r.pairs) {
        const a = recById.get(p.from), b = recById.get(p.to);
        const why = [p.byMonths ? `${tenths(p.months)} apart` : null, p.miles != null ? `${mi(p.miles)} apart` : "mileage not recorded on both"].filter(Boolean).join(" · ");
        kids.push(h("div", { class: "al-sm" }, h("a", { href: openHref(p.from) }, dateText(a.date)), " → ", h("a", { href: openHref(p.to) }, dateText(b.date)), ` · ${why}`));
      }
      recBox.append(h("div", { class: "al-card" }, ...kids));
    }
  }

  return {
    maintenance, comps,
    draw(list, reminderRows) {
      lastList = list;
      lastComp = components(list, reminderRows ?? reminders, catalog);
      drawMaintenance(lastComp); drawComponents(lastComp); redrawRecurring(list);
    },
  };
}
