// alpha/charts.js — the Alpha tab's own chart drawing (plain SVG; no chart library).  Pure drawing: it never computes a business number.

const NS = "http://www.w3.org/2000/svg";
export const svgEl = (tag, attrs = {}) => { const n = document.createElementNS(NS, tag); for (const k in attrs) n.setAttribute(k, attrs[k]); return n; };
export const cssVar = (el, name) => getComputedStyle(el).getPropertyValue(name).trim();

/**
 * A smooth curve through the points that never overshoots them (monotone cubic, Fritsch–Carlson): between two data points the line
 * never rises above the higher or dips below the lower one, so the curve can't invent a peak or a dip that isn't in the data.
 */
export function monotonePath(pts) {
  const n = pts.length;
  if (!n) return "";
  if (n === 1) return `M${pts[0][0].toFixed(1)},${pts[0][1].toFixed(1)}`;
  const dx = [], dy = [], m = [], t = [];
  for (let i = 0; i < n - 1; i++) { dx[i] = pts[i + 1][0] - pts[i][0]; dy[i] = pts[i + 1][1] - pts[i][1]; m[i] = dx[i] === 0 ? 0 : dy[i] / dx[i]; }
  t[0] = m[0]; t[n - 1] = m[n - 2];
  for (let i = 1; i < n - 1; i++) t[i] = m[i - 1] * m[i] <= 0 ? 0 : (m[i - 1] + m[i]) / 2;
  for (let i = 0; i < n - 1; i++) {
    if (m[i] === 0) { t[i] = 0; t[i + 1] = 0; continue; }
    const a = t[i] / m[i], b = t[i + 1] / m[i], q = a * a + b * b;
    if (q > 9) { const k = 3 / Math.sqrt(q); t[i] = k * a * m[i]; t[i + 1] = k * b * m[i]; }
  }
  let d = `M${pts[0][0].toFixed(1)},${pts[0][1].toFixed(1)}`;
  for (let i = 0; i < n - 1; i++) {
    const h = dx[i] / 3;
    d += `C${(pts[i][0] + h).toFixed(1)},${(pts[i][1] + t[i] * h).toFixed(1)} ${(pts[i + 1][0] - h).toFixed(1)},${(pts[i + 1][1] - t[i + 1] * h).toFixed(1)} ${pts[i + 1][0].toFixed(1)},${pts[i + 1][1].toFixed(1)}`;
  }
  return d;
}

let gradientCount = 0;
/** A small area sparkline for a KPI tile (values left to right). */
export function sparkline(root, values) {
  const w = 120, h = 30, mx = Math.max(1, ...values);
  const svg = svgEl("svg", { viewBox: `0 0 ${w} ${h}`, preserveAspectRatio: "none", "aria-hidden": "true" });
  if (values.length < 2) return svg;
  const pts = values.map((v, i) => [i * w / (values.length - 1), h - 3 - (v / mx) * (h - 6)]);
  const id = `al-sg-${++gradientCount}`, col = cssVar(root, "--acc");
  const defs = svgEl("defs"), lg = svgEl("linearGradient", { id, x1: 0, y1: 0, x2: 0, y2: 1 });
  lg.append(svgEl("stop", { offset: "0", "stop-color": col, "stop-opacity": cssVar(root, "--fade0") }), svgEl("stop", { offset: "1", "stop-color": col, "stop-opacity": "0" }));
  defs.append(lg); svg.append(defs);
  const line = monotonePath(pts);
  svg.append(svgEl("path", { d: `${line}L${w},${h}L0,${h}Z`, fill: `url(#${id})` }), svgEl("path", { d: line, fill: "none", stroke: col, "stroke-width": 1.6 }));
  return svg;
}

/**
 * Stacked smooth areas per quarter.  `buckets` = [{key, year, q, <kind>: cents, n}], `series` = [{key, label, color}] already limited to the
 * visible kinds; `fmt(cents)` formats money; `tip` is the tooltip element inside `box`.
 */
export function stackedAreas(box, tip, buckets, series, fmt) {
  box.querySelectorAll("svg").forEach((n) => n.remove());
  if (!buckets.length) return;   // nothing in view: draw nothing (an empty path is invalid)
  const W = Math.max(320, box.clientWidth || 800), H = 260, P = { l: 56, r: 12, t: 12, b: 26 };
  const sumAt = (b) => series.reduce((s, k) => s + b[k.key], 0);
  let max = Math.max(1, ...buckets.map(sumAt));
  const nice = Math.pow(10, Math.floor(Math.log10(max))); max = Math.ceil(max / nice) * nice;
  const x = (i) => P.l + (buckets.length < 2 ? 0 : i * (W - P.l - P.r) / (buckets.length - 1));
  const y = (v) => H - P.b - v / max * (H - P.t - P.b);
  const svg = svgEl("svg", { viewBox: `0 0 ${W} ${H}`, role: "img", "aria-label": "Spending per quarter by kind of record, stacked", class: "al-draw" });
  const defs = svgEl("defs"); svg.append(defs);
  const ink3 = cssVar(box, "--ink3"), grid = cssVar(box, "--grid");
  for (let g = 0; g <= 4; g++) {
    const v = max * g / 4, gy = y(v);
    svg.append(svgEl("line", { x1: P.l, x2: W - P.r, y1: gy, y2: gy, stroke: grid, "stroke-dasharray": "2 4" }));
    const t = svgEl("text", { x: P.l - 8, y: gy + 4, "text-anchor": "end", fill: ink3, "font-size": "11" }); t.textContent = fmt(v); svg.append(t);
  }
  buckets.forEach((b, i) => { if (b.q === 1 || i === 0) { const t = svgEl("text", { x: x(i), y: H - 6, "text-anchor": i === 0 ? "start" : "middle", fill: ink3, "font-size": "11" }); t.textContent = b.year; svg.append(t); } });
  const base = buckets.map(() => 0);
  series.forEach((k, si) => {
    const id = `al-ag-${++gradientCount}`;
    const lg = svgEl("linearGradient", { id, x1: 0, y1: 0, x2: 0, y2: 1 });
    lg.append(svgEl("stop", { offset: "0", "stop-color": k.color, "stop-opacity": cssVar(box, "--fade0") }), svgEl("stop", { offset: "1", "stop-color": k.color, "stop-opacity": cssVar(box, "--fade1") }));
    defs.append(lg);
    const top = buckets.map((b, i) => [x(i), y(base[i] + b[k.key])]), bot = buckets.map((b, i) => [x(i), y(base[i])]).reverse();
    const upper = monotonePath(top), lower = monotonePath(bot).replace(/^M/, "L");
    svg.append(svgEl("path", { d: `${upper}${lower}Z`, fill: `url(#${id})` }), svgEl("path", { d: upper, fill: "none", stroke: k.color, "stroke-width": 1.8 }));
    buckets.forEach((b, i) => { base[i] += b[k.key]; });
  });
  const cross = svgEl("line", { y1: P.t, y2: H - P.b, stroke: ink3, "stroke-dasharray": "3 3", opacity: 0 }); svg.append(cross);
  const hit = svgEl("rect", { x: P.l, y: P.t, width: W - P.l - P.r, height: H - P.t - P.b, fill: "transparent" }); svg.append(hit);
  hit.addEventListener("pointermove", (e) => {
    const r = svg.getBoundingClientRect(), px = (e.clientX - r.left) * W / r.width;
    const i = Math.max(0, Math.min(buckets.length - 1, Math.round((px - P.l) / ((W - P.l - P.r) / Math.max(1, buckets.length - 1)))));
    cross.setAttribute("x1", x(i)); cross.setAttribute("x2", x(i)); cross.setAttribute("opacity", 1);
    const b = buckets[i]; tip.replaceChildren();
    const head = document.createElement("b"); head.textContent = `Q${b.q} ${b.year}`; tip.append(head);
    for (const k of series.slice().reverse()) {
      const row = document.createElement("div"), l = document.createElement("span"), v = document.createElement("span"), dot = document.createElement("i");
      dot.className = "al-dot"; dot.style.background = k.color; dot.style.marginRight = "6px"; l.append(dot, k.label); v.className = "al-num"; v.textContent = fmt(b[k.key]); row.append(l, v); tip.append(row);
    }
    const foot = document.createElement("div"); foot.style.cssText = "border-top:1px solid rgba(255,255,255,.2);margin-top:4px;padding-top:4px";
    const a = document.createElement("span"), c = document.createElement("span"); a.textContent = `${b.n} record${b.n === 1 ? "" : "s"}`; c.className = "al-num"; c.textContent = fmt(sumAt(b)); foot.append(a, c); tip.append(foot);
    tip.style.display = "block"; tip.style.left = Math.min(x(i) / W * r.width + 14, r.width - 170) + "px";
  });
  hit.addEventListener("pointerleave", () => { tip.style.display = "none"; cross.setAttribute("opacity", 0); });
  box.prepend(svg);
}
