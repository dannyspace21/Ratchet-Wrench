// alpha-graph.js — Alpha phase 4 (issue #16): the vehicle knowledge graph.  One picture of the car as connected facts: systems, components,
// the records that serviced them, installed parts, brands and who did the work.  Every line comes from something you saved (alpha/calc4.js,
// tested against catalog/alpha_phase4_tests.json); a part that only might fit is drawn dashed and called "compatible (not verified)", and a
// record is only said to have "replaced" something when a part was listed on it.
// It opens with the first layer only: the vehicle and its systems (Engine, Suspension, ...).  Tap a system to see its components, a component
// to see its records (and with them the shops and parts); tap a shop to draw lines to every component it worked on, with how many jobs.
// Every time something opens, the whole picture is laid out again (with room that grows with how crowded it is) and fitted to the frame;
// Tidy gives it even more room; Collapse goes back to the first layer.  The same graph is always available as a text list, and every node's details are text.
// The picture is a small built-in force layout with a fixed seed (alpha/graph-layout.js): the same picture on every visit.

import { h, money, dateText } from "../ui.js";
import { partsView } from "../alpha/calc3.js";
import { buildGraph } from "../alpha/calc4.js";
import { layout, NODE_R } from "../alpha/graph-layout.js";
import { svgEl, cssVar } from "../alpha/charts.js";

let W = 820, H = 520;   // the picture's size follows its container (taller and narrower on a phone), so text stays readable
const KIND_NAME = { vehicle: "Vehicle", system: "System", component: "Component", record: "Record", part: "Installed part", brand: "Brand", provider: "Shop", ref: "Compatible or reference" };
const clip = (t, n) => (t.length > n ? t.slice(0, n - 1) + "…" : t);
/** What a node is called on the picture: a record by its date (its component is the line it hangs from), everything else by its label. */
const nameOf = (n) => (n.kind === "record" ? dateText(n.date) : n.label);
const LEGEND = [["--acc", "Vehicle"], ["--g-sys", "System"], ["--k-maint", "Component / maintenance"], ["--k-rep", "Repair"], ["--k-insp", "Inspection"], ["--g-oem", "OEM part"], ["--g-aft", "Aftermarket part"], ["--g-brand", "Brand"], ["--g-prov", "Shop"]];

export function graphSection({ catalog, v, openHref }) {
  const unit = v.mileage_unit || "mi";
  const stage = h("div", { class: "al-gstage" });
  const listBox = h("div", { class: "al-glist" });
  const card = h("div", { class: "al-gcard", "aria-live": "polite" });
  const note = h("p", { class: "al-cov" });
  const modePicture = h("button", { type: "button", class: "al-chip", "aria-pressed": "true" }, "Picture");
  const modeList = h("button", { type: "button", class: "al-chip", "aria-pressed": "false" }, "List");
  const zoomIn = h("button", { type: "button", class: "al-chip", "aria-label": "Zoom in" }, "+");
  const zoomOut = h("button", { type: "button", class: "al-chip", "aria-label": "Zoom out" }, "−");
  const zoomFit = h("button", { type: "button", class: "al-chip" }, "Fit");
  const tidyBtn = h("button", { type: "button", class: "al-chip", title: "Re-arrange the picture with more room so nothing is crowded" }, "Tidy up");
  const collapseBtn = h("button", { type: "button", class: "al-chip", title: "Back to the first layer" }, "Collapse");
  const tools = h("div", { class: "al-gtools" }, modePicture, modeList, h("span", { class: "al-sep", "aria-hidden": "true" }), zoomOut, zoomIn, zoomFit, tidyBtn, collapseBtn);
  const legend = h("div", { class: "al-legend al-glegend" });
  const el = h("section", { id: "al-graph", "aria-label": "Knowledge graph" },
    h("div", { class: "al-w" }, h("div", { class: "al-top" }, h("h2", {}, "Knowledge graph"), tools), legend, note, stage, listBox, card));

  let graph = null, byId = new Map(), out = new Map(), inn = new Map(), last = null;
  let expSys = new Set(), expComp = new Set(), expProv = new Set(), selected = null, mode = "picture";
  let positions = new Map(), tf = { k: 1, x: 0, y: 0 }, fitted = false, lastBounds = null, layoutKey = "", boost = 1;

  function drawLegend() {
    const root = el.closest(".alpha") || el;
    legend.replaceChildren(...LEGEND.map(([tok, name]) => { const i = h("i"); i.style.setProperty("background", cssVar(root, tok)); return h("span", { class: "al-lg" }, i, name); }),
      h("span", { class: "al-lg" }, h("i", { class: "al-dash" }), "Compatible or spec (dashed, not verified)"));
  }

  // ---- what is on screen: the first layer always; the rest only under whatever is opened
  function visible() {
    const ids = new Set(graph.nodes.filter((n) => ["vehicle", "system"].includes(n.kind)).map((n) => n.id));
    const comps = new Set(expComp), addRefs = (c) => { for (const e of out.get(c) || []) if (e.type === "ref") ids.add(e.to); };
    for (const s of expSys) for (const e of out.get(s) || []) if (e.type === "contains") comps.add(e.to);
    const recs = new Set();
    for (const c of expComp) for (const e of out.get(c) || []) if (e.type === "record") recs.add(e.to);
    for (const c of comps) { ids.add(c); addRefs(c); }
    for (const r of recs) { ids.add(r); for (const f of out.get(r) || []) { ids.add(f.to); for (const g of out.get(f.to) || []) ids.add(g.to); } }
    // a shop you opened (it shows once a record it did is open): lines to every component it worked on, with how many jobs.
    // These lines are worked out from the records, and the components open without all their records, so nothing floods the picture.
    const worked = [];
    for (const p of expProv) if (ids.has(p)) {
      const per = new Map();
      for (const r of recordsOf(p)) { const c = componentOf(r.id); if (c) per.set(c.id, (per.get(c.id) || 0) + 1); }
      for (const [cid, n] of per) { ids.add(cid); addRefs(cid); worked.push({ from: p, to: cid, type: "worked", verb: `${n} job${n === 1 ? "" : "s"}`, dashed: false }); }
    }
    return { nodes: graph.nodes.filter((n) => ids.has(n.id)), edges: graph.edges.filter((e) => ids.has(e.from) && ids.has(e.to)).concat(worked) };
  }
  const neighbors = (id) => new Set([...(out.get(id) || []).map((e) => e.to), ...(inn.get(id) || []).map((e) => e.from)]);
  const recordsOf = (provId) => (inn.get(provId) || []).filter((e) => e.type === "doneby").map((e) => byId.get(e.from));
  const componentOf = (recId) => { const e = (inn.get(recId) || []).find((x) => x.type === "record"); return e ? byId.get(e.from) : null; };

  // ---- the text card for a node
  function cardFor(id) {
    card.replaceChildren();
    const n = byId.get(id);
    if (!n) { card.append(h("p", { class: "al-dim" }, "Pick a node to see what it is and what it is connected to.")); return; }
    const row = (...kids) => card.append(h("div", { class: "al-sm" }, ...kids));
    card.append(h("h3", { class: "al-ct" }, n.kind === "record" ? `Record: ${n.label}, ${dateText(n.date)}` : `${KIND_NAME[n.kind]}: ${n.label}`));
    const outs = out.get(id) || [], ins = inn.get(id) || [];
    if (n.kind === "vehicle") row(`${graph.nodes.filter((x) => x.kind === "system").length} systems and ${graph.nodes.filter((x) => x.kind === "component").length} components in view. Tap a system to open it.`);
    if (n.kind === "system") {
      row("Components: ", outs.filter((e) => e.type === "contains").map((e) => `${byId.get(e.to).label} (${byId.get(e.to).records})`).join(", "));
      card.append(h("button", { type: "button", class: "al-link", onclick: () => toggleSet(expSys, id) }, expSys.has(id) ? "Hide the components" : "Show the components"));
    }
    if (n.kind === "component") {
      row(`${n.records} record${n.records === 1 ? "" : "s"} in view · ${n.parts} installed part${n.parts === 1 ? "" : "s"}${n.records === 0 ? " · no records in view" : ""}`);
      for (const e of outs.filter((x) => x.type === "record")) { const r = byId.get(e.to); row(h("b", {}, e.verb), " ", h("a", { href: openHref(r.entryId) }, dateText(r.date)), h("span", { class: "al-dim" }, ` · ${r.mileage == null ? "mileage not recorded" : `${r.mileage.toLocaleString()} ${unit}`}`)); }
      for (const e of outs.filter((x) => x.type === "ref")) { const r = byId.get(e.to); row(h("span", { class: "al-dim" }, e.verb + ": "), h("span", { class: "al-mono" }, r.label), h("span", { class: "al-dim" }, ` · ${r.title}`)); }
      if (graph.guard.applied) row(h("span", { class: "al-dim" }, "Records are hidden because this history is large; narrow the time range or the system to see them."));
      else if (n.records) card.append(h("button", { type: "button", class: "al-link", onclick: () => toggleSet(expComp, id) }, expComp.has(id) ? "Hide the records" : "Show the records"));
    }
    if (n.kind === "record") {
      const comp = ins.find((e) => e.type === "record");
      row(`${n.rkind} · `, h("a", { href: openHref(n.entryId) }, dateText(n.date)), h("span", { class: "al-dim" }, ` · ${n.mileage == null ? "mileage not recorded" : `${n.mileage.toLocaleString()} ${unit}`} · ${n.cents == null ? "no cost entered" : money(n.cents)}`));
      if (comp) row(h("b", {}, comp.verb), " ", byId.get(comp.from).label);
      const prov = outs.find((e) => e.type === "doneby"); if (prov) row("Done by ", byId.get(prov.to).label);
      for (const e of outs.filter((x) => x.type === "installed")) row("Installed ", byId.get(e.to).label);
    }
    if (n.kind === "part") {
      const b = outs.find((e) => e.type === "madeby");
      row(`${n.origin === "oem" ? "OEM" : n.origin === "aftermarket" ? "aftermarket" : "origin not recorded"} · qty ${n.quantity} · ${n.unitCents == null ? "cost not entered" : money(n.unitCents * n.quantity)}`);
      row(n.partNumber ? h("span", { class: "al-mono" }, n.partNumber) : "no part number", b ? ` · made by ${byId.get(b.to).label}` : " · brand not entered");
      const rec = ins.find((e) => e.type === "installed"); if (rec) row("Installed on ", h("a", { href: openHref(byId.get(rec.from).entryId) }, dateText(byId.get(rec.from).date)));
    }
    if (n.kind === "brand") { row(`${ins.length} installed part${ins.length === 1 ? "" : "s"}`); if (n.variants.length) row(h("span", { class: "al-dim" }, `also written ${n.variants.join(", ")}`)); }
    if (n.kind === "provider") {
      const recs = recordsOf(id), bySystem = new Map();
      for (const r of recs) { const c = componentOf(r.id); const s = c ? c.system : "Other"; bySystem.set(s, (bySystem.get(s) || 0) + 1); }
      row(`${n.records} record${n.records === 1 ? "" : "s"}${n.variants.length ? ` · also written ${n.variants.join(", ")}` : ""}`);
      row("Work in: ", [...bySystem].map(([s, c]) => `${s} (${c})`).join(", "));
      card.append(h("button", { type: "button", class: "al-link", onclick: () => toggleSet(expProv, id) }, expProv.has(id) ? "Hide where this shop worked" : "Show where this shop worked"));
    }
    if (n.kind === "ref") {
      row(h("b", {}, "Compatible (not verified), not proof anything was installed."));
      row(`${n.title} · ${n.refKind === "saved" ? "saved on the Parts tab" : catalog.spec_sources?.[n.source] || n.source}`);
      if (n.matchesInstalled) row(h("span", { class: "al-ok" }, "Equals the number of an installed part."));
    }
  }

  function toggleSet(set, id) { set.has(id) ? set.delete(id) : set.add(id); selected = id; render(); }
  function pick(id) {
    const n = byId.get(id);
    if (n?.kind === "system") return toggleSet(expSys, id);
    if (n?.kind === "component" && n.records && !graph.guard.applied) return toggleSet(expComp, id);
    if (n?.kind === "provider") return toggleSet(expProv, id);
    selected = id; render();
  }

  // ---- the picture
  function fit(b) {
    const bw = b.maxX - b.minX + 120, bh = b.maxY - b.minY + 150;   // extra room below: labels sit under their nodes
    const k = Math.min(W / bw, H / bh, 1.6);
    tf = { k, x: W / 2 - ((b.minX + b.maxX) / 2) * k, y: H / 2 - ((b.minY + b.maxY) / 2) * k };
  }
  // keep the graph inside its frame: at least a part of it always stays in view
  function clampPan() {
    if (!lastBounds) return;
    const b = lastBounds, keep = 90;
    const left = b.minX * tf.k + tf.x, right = b.maxX * tf.k + tf.x, top = b.minY * tf.k + tf.y, bottom = b.maxY * tf.k + tf.y;
    if (right < keep) tf.x += keep - right; if (left > W - keep) tf.x -= left - (W - keep);
    if (bottom < keep) tf.y += keep - bottom; if (top > H - keep) tf.y -= top - (H - keep);
  }
  function color(n) {
    const root = el.closest(".alpha") || el;
    const c = (name) => cssVar(root, name);
    if (n.kind === "vehicle") return c("--acc");
    if (n.kind === "system") return c("--g-sys");
    if (n.kind === "component") return c("--k-maint");
    if (n.kind === "record") return c({ maintenance: "--k-maint", repair: "--k-rep", inspection: "--k-insp", expense: "--k-exp" }[n.rkind]);
    if (n.kind === "part") return n.origin === "oem" ? c("--g-oem") : n.origin === "aftermarket" ? c("--g-aft") : c("--ink3");
    if (n.kind === "brand" || n.kind === "ref") return c("--g-brand");
    return c("--g-prov");
  }
  /** Labels that never sit on top of each other: placed in priority order, and one that would overlap an earlier label is left out. */
  function placeLabels(items) {
    const placed = [], out2 = [];
    for (const it of items) {
      const w = it.text.length * it.fs * 0.58 * tf.k, hgt = it.fs * 1.25 * tf.k;
      const x0 = it.sx - w / 2, y0 = it.sy, x1 = x0 + w, y1 = y0 + hgt;
      if (!it.force && placed.some((p) => x0 < p[2] && x1 > p[0] && y0 < p[3] && y1 > p[1])) continue;
      placed.push([x0, y0, x1, y1]); out2.push(it);
    }
    return out2;
  }
  function drawPicture(nodes, edges) {
    stage.replaceChildren();
    const root = el.closest(".alpha") || el, ink = cssVar(root, "--ink"), ink2 = cssVar(root, "--ink2"), line2 = cssVar(root, "--line2"), l1 = cssVar(root, "--l1"), focus = cssVar(root, "--focus");
    const svg = svgEl("svg", { viewBox: `0 0 ${W} ${H}`, role: "group", "aria-label": "Knowledge graph picture. The same information is in the List view." });
    const g = svgEl("g", { transform: `translate(${tf.x} ${tf.y}) scale(${tf.k})` });
    const near = selected ? neighbors(selected) : new Set();
    const labels = [];
    for (const e of edges) {
      const a = positions.get(e.from), b = positions.get(e.to), hot = selected && (e.from === selected || e.to === selected);
      g.append(svgEl("line", { x1: a.x, y1: a.y, x2: b.x, y2: b.y, stroke: hot ? ink : line2, "stroke-width": hot ? 1.8 : 1.2, ...(e.dashed ? { "stroke-dasharray": "4 4" } : {}) }));
    }
    const prio = (n) => (n.id === selected ? 0 : near.has(n.id) ? 1 : { vehicle: 2, system: 3, provider: 4, component: 5 }[n.kind] ?? 9);
    for (const n of nodes) {
      const p = positions.get(n.id), r = NODE_R[n.kind], col = color(n), sel = n.id === selected;
      const node = svgEl("g", { tabindex: "0", role: "button", class: "al-gnode", "aria-label": `${KIND_NAME[n.kind]}: ${nameOf(n)}. ${["system", "provider"].includes(n.kind) || (n.kind === "component" && n.records) ? "Show or hide what is under it." : "Show its details."}` });
      node.append(svgEl("circle", { cx: p.x, cy: p.y, r: r + (sel ? 3 : 0), fill: n.kind === "ref" ? l1 : col, stroke: n.kind === "ref" ? col : sel ? focus : l1, "stroke-width": n.kind === "ref" ? 2 : sel ? 3 : 2, ...(n.kind === "ref" ? { "stroke-dasharray": "3 2" } : {}) }));
      const open = n.kind === "system" ? expSys.has(n.id) : n.kind === "provider" ? expProv.has(n.id) : expComp.has(n.id);
      const count = n.kind === "system" ? (out.get(n.id) || []).filter((e) => e.type === "contains").length : n.kind === "component" && !graph.guard.applied ? n.records : n.kind === "provider" ? n.records : 0;
      if (count) { const c = svgEl("text", { x: p.x, y: p.y + 3.5, "text-anchor": "middle", "font-size": 9, fill: "#04231a" }); c.textContent = open ? "−" : String(count); node.append(c); }
      if (["vehicle", "system", "component", "provider"].includes(n.kind) || sel || near.has(n.id)) labels.push({ text: clip(nameOf(n), 24), fs: n.kind === "vehicle" ? 12 : 10.5, sx: p.x * tf.k + tf.x, sy: (p.y + r + 3) * tf.k + tf.y, x: p.x, y: p.y + r + 12, prio: prio(n), force: sel });
      const tt = svgEl("title"); tt.textContent = `${KIND_NAME[n.kind]}: ${n.kind === "record" ? `${n.label}, ${nameOf(n)}` : n.label}`; node.append(tt);
      node.addEventListener("click", (ev) => { ev.stopPropagation(); pick(n.id); });
      node.addEventListener("keydown", (ev) => { if (ev.key === "Enter" || ev.key === " ") { ev.preventDefault(); pick(n.id); } });
      g.append(node);
    }
    if (selected) for (const e of edges.filter((x) => x.from === selected || x.to === selected)) {
      const a = positions.get(e.from), b = positions.get(e.to);
      labels.push({ text: e.verb, fs: 9, sx: ((a.x + b.x) / 2) * tf.k + tf.x, sy: ((a.y + b.y) / 2 - 10) * tf.k + tf.y, x: (a.x + b.x) / 2, y: (a.y + b.y) / 2 - 3, prio: 10, edge: true, force: false });
    }
    labels.sort((a, b) => a.prio - b.prio);
    for (const l of placeLabels(labels)) {
      const t = svgEl("text", { x: l.x, y: l.y, "text-anchor": "middle", "font-size": l.fs, fill: l.edge ? ink2 : ink }); t.textContent = l.text; t.setAttribute("class", "al-glabel"); g.append(t);
    }
    svg.append(g);
    // pan with a drag (the graph can't be dragged out of its frame), zoom with the wheel
    let drag = null;
    svg.addEventListener("pointerdown", (ev) => { if (ev.target.closest(".al-gnode")) return; drag = { x: ev.clientX, y: ev.clientY, tx: tf.x, ty: tf.y }; svg.setPointerCapture(ev.pointerId); });
    svg.addEventListener("pointermove", (ev) => { if (!drag) return; const s = W / svg.getBoundingClientRect().width; tf.x = drag.tx + (ev.clientX - drag.x) * s; tf.y = drag.ty + (ev.clientY - drag.y) * s; clampPan(); g.setAttribute("transform", `translate(${tf.x} ${tf.y}) scale(${tf.k})`); });
    svg.addEventListener("pointerup", () => { drag = null; });
    svg.addEventListener("wheel", (ev) => { ev.preventDefault(); zoomBy(ev.deltaY < 0 ? 1.15 : 1 / 1.15); }, { passive: false });
    stage.append(svg);
  }
  function zoomBy(f) { tf.k = Math.max(0.1, Math.min(4, tf.k * f)); clampPan(); render(true); }

  // ---- the list: the same graph as text (keyboard and screen-reader friendly)
  function recordLine(e, r, withComponent) {
    const prov = (out.get(r.id) || []).find((x) => x.type === "doneby"), comp = withComponent ? componentOf(r.id) : null;
    const li = h("li", {}, h("b", {}, e.verb), " ", comp ? `${comp.label} ` : "", h("a", { href: openHref(r.entryId) }, dateText(r.date)), h("span", { class: "al-dim" }, ` · ${r.mileage == null ? "mileage not recorded" : `${r.mileage.toLocaleString()} ${unit}`} · done by ${prov ? byId.get(prov.to).label : "—"}`));
    const parts = (out.get(r.id) || []).filter((x) => x.type === "installed");
    if (parts.length) li.append(h("ul", {}, ...parts.map((pe) => { const p = byId.get(pe.to), b = (out.get(p.id) || []).find((x) => x.type === "madeby"); return h("li", {}, `installed ${p.label}${p.partNumber ? ` (${p.partNumber})` : ""} · ${p.origin === "oem" ? "OEM" : p.origin === "aftermarket" ? "aftermarket" : "origin not recorded"}${b ? ` · made by ${byId.get(b.to).label}` : ""}`); })));
    return li;
  }
  function drawList() {
    listBox.replaceChildren();
    const ul = h("ul", { class: "al-gl" });
    for (const s of graph.nodes.filter((n) => n.kind === "system")) {
      const comps = (out.get(s.id) || []).filter((e) => e.type === "contains").map((e) => byId.get(e.to));
      const sd = h("details", { open: "" }, h("summary", {}, `${s.label} · ${comps.length} component${comps.length === 1 ? "" : "s"}`));
      for (const c of comps) {
        const cd = h("details", { class: "al-gc" }, h("summary", {}, `${c.label} · ${c.records} record${c.records === 1 ? "" : "s"}${c.parts ? ` · ${c.parts} installed part${c.parts === 1 ? "" : "s"}` : ""}`));
        // open when you opened it, or when a shop you opened did work on it
        if (expComp.has(c.id) || [...expProv].some((pid) => recordsOf(pid).some((r) => componentOf(r.id)?.id === c.id))) cd.open = true;
        cd.addEventListener("toggle", () => { if (cd.open) expComp.add(c.id); else expComp.delete(c.id); });
        const items = h("ul", {});
        for (const e of (out.get(c.id) || []).filter((x) => x.type === "record")) items.append(recordLine(e, byId.get(e.to), false));
        for (const e of (out.get(c.id) || []).filter((x) => x.type === "ref")) { const r = byId.get(e.to); items.append(h("li", { class: "al-dim" }, `${e.verb}: `, h("span", { class: "al-mono" }, r.label), ` · ${r.title}`)); }
        if (!items.children.length) items.append(h("li", { class: "al-dim" }, "no records in view"));
        cd.append(items); sd.append(cd);
      }
      ul.append(h("li", {}, sd));
    }
    const provs = graph.nodes.filter((n) => n.kind === "provider");
    if (provs.length) {
      const pd = h("details", {}, h("summary", {}, `Work done by · ${provs.length} shop${provs.length === 1 ? "" : "s"} or DIY`));
      if (expProv.size) pd.open = true;
      for (const p of provs) {
        const d = h("details", { class: "al-gc" }, h("summary", {}, `${p.label} · ${p.records} record${p.records === 1 ? "" : "s"}`));
        if (expProv.has(p.id)) d.open = true;
        const items = h("ul", {});
        for (const r of recordsOf(p.id)) items.append(recordLine((inn.get(r.id) || []).find((x) => x.type === "record"), r, true));
        d.append(items); pd.append(h("div", {}, d));
      }
      ul.append(h("li", {}, pd));
    }
    listBox.append(ul);
  }

  function render(redrawOnly = false) {
    if (!graph) return;
    const { nodes, edges } = visible();
    const cw = Math.round((el.clientWidth || 860) - 30);
    const nw = Math.max(300, Math.min(820, cw)), nh = cw < 520 ? Math.round(nw * 1.15) : Math.round(nw * 0.63);
    if (nw !== W || nh !== H) { W = nw; H = nh; fitted = false; layoutKey = ""; }
    // Lay out again only when the set of things on screen changed (opening something), so picking a node never makes the picture drift.
    const key = nodes.map((n) => n.id).join("|") + "|" + edges.length + "@" + boost;
    if (key !== layoutKey) {
      // the whole picture is laid out again each time (never nudged from the last one), with room that grows with how crowded it is, then fitted
      const crowd = Math.min(2, 1 + Math.max(0, nodes.length - 14) / 60);
      const res = layout(nodes, edges, { steps: 260, spacing: crowd * boost });
      positions = res.pos; lastBounds = res.bounds; layoutKey = key;
      fit(res.bounds); fitted = true;
    }
    stage.hidden = mode !== "picture"; listBox.hidden = mode !== "list";
    for (const b of [zoomIn, zoomOut, zoomFit, tidyBtn]) b.hidden = mode !== "picture";
    modePicture.setAttribute("aria-pressed", String(mode === "picture")); modeList.setAttribute("aria-pressed", String(mode === "list"));
    if (mode === "picture") drawPicture(nodes, edges); else drawList();
    if (!redrawOnly) cardFor(selected);
  }

  modePicture.onclick = () => { mode = "picture"; render(); };
  modeList.onclick = () => { mode = "list"; render(); };
  zoomIn.onclick = () => zoomBy(1.25); zoomOut.onclick = () => zoomBy(1 / 1.25);
  zoomFit.onclick = () => { if (lastBounds) { fit(lastBounds); render(true); } };
  // Tidy: start the picture again with more room between things, then fit it
  tidyBtn.onclick = () => { boost = Math.min(boost * 1.3, 2.4); layoutKey = ""; render(); };
  collapseBtn.onclick = () => { expSys = new Set(); expComp = new Set(); expProv = new Set(); selected = null; boost = 1; layoutKey = ""; render(); };

  function draw(list, entryParts, savedParts, specs, system, vehicleLabel) {
    last = [list, entryParts, savedParts, specs, system, vehicleLabel];
    const view = partsView(list, entryParts, savedParts, specs, catalog, system);
    graph = buildGraph(list, view, vehicleLabel, catalog);
    byId = new Map(graph.nodes.map((n) => [n.id, n]));
    out = new Map(); inn = new Map();
    for (const e of graph.edges) { (out.get(e.from) || out.set(e.from, []).get(e.from)).push(e); (inn.get(e.to) || inn.set(e.to, []).get(e.to)).push(e); }
    for (const set of [expSys, expComp, expProv]) for (const id of [...set]) if (!byId.has(id)) set.delete(id);
    if (selected && !byId.has(selected)) selected = null;
    drawLegend();
    note.textContent = graph.guard.applied ? `This history is large (${graph.guard.total} things), so the graph shows systems and components only. Narrow the time range or the system and the records come back.` : "";
    note.hidden = !graph.guard.applied;
    legend.hidden = graph.nodes.length <= 1;
    if (graph.nodes.length <= 1) { stage.replaceChildren(); listBox.replaceChildren(); card.replaceChildren(h("p", { class: "al-dim" }, "Nothing matches these filters.")); stage.hidden = true; listBox.hidden = true; return; }
    layoutKey = "";   // the data may have changed
    render();
  }
  return { el, draw };
}
