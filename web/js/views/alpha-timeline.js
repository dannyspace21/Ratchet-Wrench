// alpha-timeline.js — Alpha phase 2b (issue #16): every record on one time axis, one lane per system, coloured by kind.
// The lanes and dots come from alpha/calc2.js (timeline), tested against catalog/alpha_phase2_tests.json.  It only reads the filtered
// records; the time range is the filter bar's (All time · 5 years · 2 years · 12 months).  Mileage is shown exactly as recorded and is
// never estimated: a record without one says "mileage not recorded".

import { h, money, dateText } from "../ui.js";
import { KIND_LABELS } from "../kinds.js";
import { timeline } from "../alpha/calc2.js";
import { svgEl, cssVar } from "../alpha/charts.js";

const KIND_COLOR = { maintenance: "--k-maint", repair: "--k-rep", inspection: "--k-insp", expense: "--k-exp" };
const DAY = 86400000;
const dayNum = (iso) => Date.UTC(+iso.slice(0, 4), +iso.slice(5, 7) - 1, +iso.slice(8, 10)) / DAY;
const clip = (t, n) => (t.length > n ? t.slice(0, n - 1) + "…" : t);

export function timelineSection({ root, live, catalog, label, v, openHref }) {
  const unit = v.mileage_unit || "mi";
  const byId = new Map(live.map((e) => [e.id, e]));
  const nameOf = (e) => (e.type_key === "custom" && e.custom_type) || label[e.type_key] || "Custom / other";
  const chartBox = h("div", { class: "al-scroll al-tlbox" });
  const cov = h("span", { class: "al-cov" });
  const card = h("div", { class: "al-tlcard", "aria-live": "polite" });
  const legend = h("div", { class: "al-legend" });
  const el = h("section", { id: "al-timeline", "aria-label": "Timeline" },
    h("div", { class: "al-w" }, h("div", { class: "al-top" }, h("div", {}, h("h2", {}, "Timeline"), cov), legend), chartBox, card));
  let selected = null;   // ids of the records in the picked dot
  let last = null, drawn = false;

  function showCard(ids) {
    selected = ids;
    card.replaceChildren();
    if (!ids || !ids.length) { card.append(h("p", { class: "al-dim" }, "Pick a dot to see the record behind it.")); return; }
    card.append(h("p", { class: "al-cov" }, `${ids.length} record${ids.length === 1 ? "" : "s"} selected`));
    for (const id of ids) {
      const e = byId.get(id);
      card.append(h("div", { class: "al-tlrow" },
        h("a", { href: openHref(id) }, dateText(e.date)),
        h("span", {}, `${nameOf(e)} · ${KIND_LABELS[e.kind] || KIND_LABELS.maintenance}`),
        h("span", { class: e.mileage == null ? "al-dim" : "al-num" }, e.mileage == null ? "mileage not recorded" : `${e.mileage.toLocaleString()} ${unit}`),
        h("span", { class: "al-num" }, e.cost_cents == null ? "no cost" : money(e.cost_cents))));
    }
  }

  function draw(list, range, today) {
    last = [list, range, today];
    const prevScroll = chartBox.scrollLeft;
    const t = timeline(list, catalog, range, today);
    chartBox.replaceChildren();
    legend.replaceChildren(...["maintenance", "repair", "inspection", "expense"].map((k) => h("span", { class: "al-lg" }, (() => { const i = h("i"); i.style.setProperty("background", `var(${KIND_COLOR[k]})`); return i; })(), KIND_LABELS[k])));
    cov.textContent = t.lanes.length ? `${list.length} record${list.length === 1 ? "" : "s"} in ${t.lanes.length} system${t.lanes.length === 1 ? "" : "s"} · lanes by system, color is the kind · mileage is shown only where recorded` : "";
    if (!t.lanes.length) { chartBox.append(h("p", { class: "al-dim" }, "Nothing matches these filters.")); card.replaceChildren(); return; }
    const LH = 36, P = { l: 140, r: 20, t: 10, b: 28 };
    const W = Math.max(640, (chartBox.clientWidth || 800) - 2), H = P.t + t.lanes.length * LH + P.b;
    const d0 = dayNum(t.start), d1 = Math.max(dayNum(t.end), d0 + 1);
    const x = (iso) => P.l + (dayNum(iso) - d0) / (d1 - d0) * (W - P.l - P.r);
    const ink2 = cssVar(root, "--ink2"), ink3 = cssVar(root, "--ink3"), grid = cssVar(root, "--grid"), l1 = cssVar(root, "--l1"), focus = cssVar(root, "--focus");
    const svg = svgEl("svg", { viewBox: `0 0 ${W} ${H}`, width: W, height: H, role: "group", "aria-label": "Timeline of records, one lane per system" });
    // year ticks
    const y0 = +t.start.slice(0, 4), y1 = +t.end.slice(0, 4);
    const step = Math.max(1, Math.ceil((y1 - y0 + 1) / Math.max(2, Math.floor((W - P.l - P.r) / 70))));
    for (let y = y0; y <= y1; y += step) {
      const iso = `${y}-01-01`;
      if (iso < t.start && y !== y0) continue;
      const xx = iso < t.start ? P.l : x(iso);
      svg.append(svgEl("line", { x1: xx, x2: xx, y1: P.t, y2: H - P.b, stroke: grid }));
      const tx = svgEl("text", { x: xx, y: H - 8, "text-anchor": "middle", fill: ink3, "font-size": 11 }); tx.textContent = String(y); svg.append(tx);
    }
    t.lanes.forEach((lane, li) => {
      const cy = P.t + li * LH + LH / 2;
      svg.append(svgEl("line", { x1: P.l, x2: W - P.r, y1: cy, y2: cy, stroke: grid }));
      const lab = svgEl("text", { x: P.l - 10, y: cy + 4, "text-anchor": "end", fill: ink2, "font-size": 12 }); lab.textContent = clip(lane.system, 20);
      const tt = svgEl("title"); tt.textContent = `${lane.system}: ${lane.count} record${lane.count === 1 ? "" : "s"}`; lab.append(tt); svg.append(lab);
      // group dots that would overlap (closer than 10px) into one
      const groups = [];
      for (const p of lane.points) {
        const px = x(p.date), g = groups[groups.length - 1];
        if (g && px - g.x < 10) g.pts.push(p); else groups.push({ x: px, pts: [p] });
      }
      for (const g of groups) {
        const first = g.pts[0], ids = g.pts.map((p) => p.id), multi = g.pts.length > 1;
        const on = selected && ids.every((id) => selected.includes(id)) && ids.length === selected.length;
        const node = svgEl("g", { tabindex: "0", role: "button", class: "al-tldot", "aria-label": `${lane.system}, ${dateText(first.date)}${multi ? `, ${ids.length} records` : `, ${nameOf(byId.get(first.id))}`}. Show the record${multi ? "s" : ""}` });
        const c = svgEl("circle", { cx: g.x, cy, r: multi ? 8 : 6, fill: cssVar(root, KIND_COLOR[first.kind]), stroke: on ? focus : l1, "stroke-width": on ? 3 : 2 });
        node.append(c);
        if (multi) { const n = svgEl("text", { x: g.x, y: cy + 3.5, "text-anchor": "middle", fill: "#fff", "font-size": 10 }); n.textContent = String(ids.length); node.append(n); }
        const pick = () => { showCard(ids); draw(...last); };
        node.addEventListener("click", pick);
        node.addEventListener("keydown", (ev) => { if (ev.key === "Enter" || ev.key === " ") { ev.preventDefault(); pick(); } });
        svg.append(node);
      }
    });
    chartBox.append(svg);
    // On a narrow screen the chart scrolls sideways: open at the newest records, and keep the place after picking a dot.
    chartBox.scrollLeft = drawn ? prevScroll : chartBox.scrollWidth;
    drawn = true;
    if (selected && !selected.every((id) => byId.has(id) && list.some((e) => e.id === id))) selected = null;
    showCard(selected);
  }

  return { el, draw };
}
