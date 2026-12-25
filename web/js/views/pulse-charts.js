// pulse-charts.js — the charts for what Pulse saved, drawn like Sauron's own (alpha/charts.js): smooth shaded line, dashed grid, touch to read.
// Pure drawing; the numbers come from trips.js, health.js and pulse.js.  Inside .alpha they take its colours; elsewhere .pulse-draw gives them.
import { h } from "../ui.js";
import { svgEl, cssVar, monotonePath } from "../alpha/charts.js";

let count = 0;
const day = (ms) => new Date(ms).toLocaleDateString("en-US", { month: "short", day: "numeric" });

/** The scale's five lines: round steps of at least [least] around the values. */
export function niceScale(values, least = 0) {
  const lo = Math.min(...values), hi = Math.max(...values), span = hi - lo || Math.abs(hi) || 1;
  for (let e = Math.floor(Math.log10(span)) - 1; ; e++) for (const m of [1, 2, 2.5, 5]) {
    const step = m * 10 ** e, from = Math.floor(lo / step) * step;
    if (step >= least && from + 4 * step >= hi) return { from, step, decimals: Math.max(0, m === 2.5 ? 1 - e : -e) };
  }
}

/**
 * points = [[ms, value]…] oldest first.  o: { label, text(value) → words, height, unit (after the scale's numbers), limits: [values], zero (start the
 * scale at 0), least (smallest step), marks: [{ at, name, color (CSS variable), hollow }], when(ms) → words }.
 */
export function trend(points, o) {
  let drawn = false;   // the sweep runs once, not again when the window changes size
  const tip = h("div", { class: "al-tip" }), box = h("div", { class: "al-chartbox pulse-draw" }, tip);
  const draw = () => {
    box.querySelectorAll("svg").forEach((n) => n.remove());
    if (points.length < 2 || box.clientWidth < 160) return;
    const marks = o.marks || [], W = box.clientWidth, H = o.height || 220, P = { l: 52, r: 12, t: marks.length ? 28 : 12, b: 26 };
    const near = (o.limits || []).filter((l) => { const v = points.map((p) => p[1]), a = Math.min(...v), b = Math.max(...v), s = (b - a) || Math.abs(b) * 0.1 || 1; return l > a - s && l < b + s; });
    const s = niceScale([...points.map((p) => p[1]), ...near, ...(o.zero ? [0] : [])], o.least);
    const t0 = points[0][0], t1 = points[points.length - 1][0];
    const x = (t) => P.l + (t - t0) / Math.max(1, t1 - t0) * (W - P.l - P.r), y = (v) => H - P.b - (v - s.from) / (4 * s.step) * (H - P.t - P.b);
    const svg = svgEl("svg", { viewBox: `0 0 ${W} ${H}`, role: "img", "aria-label": o.label, class: drawn ? "" : "al-draw" }); drawn = true;
    const ink3 = cssVar(box, "--ink3"), acc = cssVar(box, "--acc"), l1 = cssVar(box, "--l1"), warn = cssVar(box, "--warn"), id = `pl-g-${++count}`;
    const defs = svgEl("defs"), lg = svgEl("linearGradient", { id, x1: 0, y1: 0, x2: 0, y2: 1 });
    lg.append(svgEl("stop", { offset: "0", "stop-color": acc, "stop-opacity": cssVar(box, "--fade0") }), svgEl("stop", { offset: "1", "stop-color": acc, "stop-opacity": cssVar(box, "--fade1") }));
    defs.append(lg); svg.append(defs);
    const words = (tx, ty, anchor, text) => { const n = svgEl("text", { x: tx, y: ty, "text-anchor": anchor, fill: ink3, "font-size": "11" }); n.textContent = text; svg.append(n); };
    for (let g = 0; g <= 4; g++) {
      const v = s.from + g * s.step;
      svg.append(svgEl("line", { x1: P.l, x2: W - P.r, y1: y(v), y2: y(v), stroke: cssVar(box, "--grid"), "stroke-dasharray": "2 4" }));
      words(P.l - 8, y(v) + 4, "end", v.toLocaleString("en-US", { minimumFractionDigits: s.decimals, maximumFractionDigits: s.decimals }) + (o.unit || ""));
    }
    const when = o.when || day, ticks = Math.max(1, Math.min(6, Math.floor((W - P.l - P.r) / 110)));
    for (let i = 0; i <= ticks; i++) words(x(t0 + (t1 - t0) * i / ticks), H - 6, i === 0 ? "start" : i === ticks ? "end" : "middle", when(t0 + (t1 - t0) * i / ticks));
    const line = monotonePath(points.map((p) => [x(p[0]), y(p[1])]));
    svg.append(svgEl("path", { d: `${line}L${x(t1).toFixed(1)},${H - P.b}L${P.l},${H - P.b}Z`, fill: `url(#${id})` }), svgEl("path", { d: line, fill: "none", stroke: acc, "stroke-width": 1.8 }));
    for (const l of near) svg.append(svgEl("line", { x1: P.l, x2: W - P.r, y1: y(l), y2: y(l), stroke: warn, "stroke-width": 1.4, "stroke-dasharray": "5 4" }));
    for (const m of marks) {
      if (m.at < t0 || m.at > t1) continue;
      const c = cssVar(box, m.color);
      svg.append(svgEl("line", { x1: x(m.at), x2: x(m.at), y1: P.t - 6, y2: H - P.b, stroke: ink3, opacity: .5 }),
        svgEl("circle", { cx: x(m.at), cy: P.t - 14, r: 6, fill: m.hollow ? l1 : c, stroke: m.hollow ? c : l1, "stroke-width": m.hollow ? 2.5 : 2 }));
    }
    const cross = svgEl("line", { y1: P.t, y2: H - P.b, stroke: ink3, "stroke-dasharray": "3 3", opacity: 0 }), hit = svgEl("rect", { x: P.l, y: 0, width: W - P.l - P.r, height: H, fill: "transparent" });
    svg.append(cross, hit);
    hit.addEventListener("pointermove", (e) => {
      const r = svg.getBoundingClientRect(), px = (e.clientX - r.left) * W / r.width;
      const p = points.reduce((a, b) => (Math.abs(x(b[0]) - px) < Math.abs(x(a[0]) - px) ? b : a));
      cross.setAttribute("x1", x(p[0])); cross.setAttribute("x2", x(p[0])); cross.setAttribute("opacity", 1);
      tip.replaceChildren(h("b", {}, (o.tipWhen || when)(p[0])), h("div", {}, h("span", {}, o.text(p[1]))));
      tip.style.display = "block"; tip.style.left = Math.max(0, Math.min(x(p[0]) / W * r.width + 14, r.width - 160)) + "px";
    });
    hit.addEventListener("pointerleave", () => { tip.style.display = "none"; cross.setAttribute("opacity", 0); });
    box.prepend(svg);
  };
  // Drawn once it's on the page, and again when its width changes.
  new ResizeObserver(() => { if (box.clientWidth !== box._w) { box._w = box.clientWidth; draw(); } }).observe(box);
  return box;
}

/** One average per week, placed in the middle of it, so months of minute-by-minute readings make a line you can read.  Weeks with fewer than [least] readings are left out. */
export function perWeek(points, least = 1) {
  const by = new Map();
  for (const [t, v] of points) { const w = Math.floor((t - 4 * 86400000) / (7 * 86400000)); const b = by.get(w) || [0, 0, 0]; b[0] += t; b[1] += v; b[2] += 1; by.set(w, b); }
  return [...by.entries()].filter((x) => x[1][2] >= least).sort((a, b) => a[0] - b[0]).map(([, [t, v, n]]) => [t / n, v / n]);
}

/** Codes found, codes cleared and services on one time line (Sauron's Timeline look).  rows: [{ name, color, hollow, items: [{ at, title }] }] */
export function lanes(rows, start, end, onPick) {
  const box = h("div", { class: "al-chartbox pulse-draw" });
  const draw = () => {
    box.replaceChildren(); if (box.clientWidth < 160) return;
    const W = box.clientWidth, LH = 40, P = { l: 110, r: 20, t: 8, b: 26 }, H = P.t + rows.length * LH + P.b, x = (t) => P.l + (t - start) / Math.max(1, end - start) * (W - P.l - P.r);
    const svg = svgEl("svg", { viewBox: `0 0 ${W} ${H}`, role: "group", "aria-label": rows.map((r) => `${r.name}: ${r.items.length}`).join(", ") });
    const grid = cssVar(box, "--grid"), ink2 = cssVar(box, "--ink2"), ink3 = cssVar(box, "--ink3"), l1 = cssVar(box, "--l1");
    const text = (tx, ty, anchor, fill, size, t) => { const n = svgEl("text", { x: tx, y: ty, "text-anchor": anchor, fill, "font-size": size }); n.textContent = t; svg.append(n); };
    const d = new Date(start); d.setDate(1); d.setHours(0, 0, 0, 0); d.setMonth(d.getMonth() + 1);
    const months = Math.max(1, Math.ceil((end - start) / (30.4 * 86400000) / Math.max(1, (W - P.l - P.r) / 60)));
    for (; d.getTime() < end; d.setMonth(d.getMonth() + months)) {
      svg.append(svgEl("line", { x1: x(d.getTime()), x2: x(d.getTime()), y1: P.t, y2: H - P.b, stroke: grid }));
      text(x(d.getTime()), H - 6, "middle", ink3, 11, d.toLocaleDateString("en-US", { month: "short" }));
    }
    rows.forEach((r, i) => {
      const cy = P.t + i * LH + LH / 2;
      svg.append(svgEl("line", { x1: P.l, x2: W - P.r, y1: cy, y2: cy, stroke: grid })); text(P.l - 10, cy + 4, "end", ink2, 12, r.name);
      for (const it of r.items) {
        const c = cssVar(box, r.color), n = svgEl("g", { tabindex: "0", role: "button", class: "al-tldot", "aria-label": `${r.name}: ${it.title}` });
        n.append(svgEl("circle", { cx: x(it.at), cy, r: 14, fill: "transparent" }), svgEl("circle", { cx: x(it.at), cy, r: 6, fill: r.hollow ? l1 : c, stroke: r.hollow ? c : l1, "stroke-width": r.hollow ? 2.5 : 2 }));
        const pick = () => onPick(it); n.addEventListener("click", pick);
        n.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); pick(); } });
        svg.append(n);
      }
    });
    box.append(svg);
  };
  new ResizeObserver(() => { if (box.clientWidth !== box._w) { box._w = box.clientWidth; draw(); } }).observe(box);
  return box;
}
