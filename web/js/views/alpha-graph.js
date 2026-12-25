// alpha-graph.js — Alpha phase 4 (issue #16): the vehicle knowledge graph.  One picture of the car as connected facts: systems, components,
// the records that serviced them, installed parts, brands and who did the work.  Every line comes from something you saved (alpha/calc4.js,
// tested against catalog/alpha_phase4_tests.json); a part that only might fit is drawn dashed and called "compatible (not verified)", and a
// record is only said to have "replaced" something when a part was listed on it.
// It opens with the first layer only: the vehicle and its systems (Engine, Suspension, ...).  Tap a system to see its components, a component
// to see its records (and with them the shops and parts); tap a shop to draw lines to every component it worked on, with how many jobs.
// Opening something does NOT lay the picture out again: the running simulation keeps what stays, seeds what is new beside its parent and warms only the neighbourhood.
// Nodes can be dragged and stay where they are put; Tidy up lets go and re-settles with more room; Collapse goes back to the first layer.  The same graph is always available as a text list, and every node's details are text.
// The picture is a small built-in force layout with a fixed seed (alpha/graph-sim.js): a persistent, cooling simulation that makes room as things open.

import { h, money, dateText } from "../ui.js";
import { partsView } from "../alpha/calc3.js";
import { buildGraph } from "../alpha/calc4.js";
import { GraphSim, NODE_R } from "../alpha/graph-sim.js";
import { placeLabels } from "../alpha/graph-labels.js";
import { svgEl, cssVar } from "../alpha/charts.js";

let W = 820, H = 520;   // the picture's size follows its container (taller and narrower on a phone), so text stays readable
const KIND_NAME = { vehicle: "Vehicle", system: "System", component: "Component", record: "Record", part: "Installed part", brand: "Brand", provider: "Shop", ref: "Compatible or reference" };
const clip = (t, n) => (t.length > n ? t.slice(0, n - 1) + "…" : t);
/** What a node is called on the picture: a record by its date (its component is the line it hangs from), everything else by its label. */
const nameOf = (n) => (n.kind === "record" ? dateText(n.date) : n.label);
const LEGEND = [["--acc", "Vehicle"], ["--g-sys", "System"], ["--k-maint", "Component / maintenance"], ["--k-rep", "Repair"], ["--k-insp", "Inspection"], ["--g-oem", "OEM part"], ["--g-aft", "Aftermarket part"], ["--g-brand", "Brand"], ["--g-prov", "Shop"]];
/** Frodo only: what Pulse adds, by refKind (color, legend name, what the card calls it). */
const PULSE = [["--acc2", "Health sign", "sign"], ["--warn", "Health sign to watch", "watch"], ["--g-aft", "Trouble code", "dtc"]];
const pulseOf = (n) => PULSE.find((p) => p[2] === n.refKind);
const kindOf = (n) => pulseOf(n)?.[1] ?? KIND_NAME[n.kind];

export function graphSection({ catalog, v, openHref, extend = null }) {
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
  const crumbs = h("nav", { class: "al-crumbs", "aria-label": "Where you are in the graph" });
  const el = h("section", { id: "al-graph", "aria-label": "Knowledge graph" },
    h("div", { class: "al-w" }, h("div", { class: "al-top" }, tools), legend, note, crumbs, stage, listBox, card));

  let graph = null, byId = new Map(), out = new Map(), inn = new Map(), last = null;
  let expSys = new Set(), expComp = new Set(), expProv = new Set(), selected = null, mode = "picture";
  const sim = new GraphSim();
  let tf = { k: 1, x: 0, y: 0 }, goal = null, userCam = false, lastBounds = null, layoutKey = "", boost = 1, raf = 0, refocus = null, fresh = false, reheat = false, settledCount = 0;
  let svg = null, camera, hullLayer, edgeLayer, nodeLayer, labelLayer, neighborsSel = new Set(), shown = new Map(), shownEdge = new Set();
  const nodeEls = new Map(), edgeEls = new Map();

  function drawLegend() {
    const root = el.closest(".alpha") || el;
    const pulse = graph ? PULSE.filter(([, , k]) => graph.nodes.some((n) => n.refKind === k)) : [];
    legend.replaceChildren(...[...LEGEND, ...pulse].map(([tok, name]) => { const i = h("i"); i.style.setProperty("background", cssVar(root, tok)); return h("span", { class: "al-lg" }, i, name); }),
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
    if (!n) return;   // nothing picked: nothing to say (no helper text, issue #72)
    const row = (...kids) => card.append(h("div", { class: "al-sm" }, ...kids));
    card.append(h("h3", { class: "al-ct" }, n.kind === "record" ? `Record: ${n.label}, ${dateText(n.date)}` : `${kindOf(n)}: ${n.label}`));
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
      for (const e of outs.filter((x) => x.type === "change")) row(h("b", {}, "Since this service: "), `${byId.get(e.to).key} ${e.verb}`);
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
    if (pulseOf(n)) {
      row(n.title); row(h("span", { class: "al-dim" }, n.source));
      for (const e of ins.filter((x) => x.type === "change")) { const r = byId.get(e.from); row(`${r.label}, `, h("a", { href: openHref(r.entryId) }, dateText(r.date)), `: ${e.verb}`); }
    } else if (n.kind === "ref") {
      row(h("b", {}, "Compatible (not verified), not proof anything was installed."));
      row(`${n.title} · ${n.refKind === "saved" ? "saved on the Parts tab" : catalog.spec_sources?.[n.source] || n.source}`);
      if (n.matchesInstalled) row(h("span", { class: "al-ok" }, "Equals the number of an installed part."));
    }
  }

  // ---- opening and closing: never a fresh layout, the running simulation makes room around what changed
  function toggleSet(set, id) { set.has(id) ? set.delete(id) : set.add(id); selected = id; refocus = id; render(); }
  function pick(id) {
    const n = byId.get(id);
    if (n?.kind === "system") return toggleSet(expSys, id);
    if (n?.kind === "component" && n.records && !graph.guard.applied) return toggleSet(expComp, id);
    if (n?.kind === "provider") return toggleSet(expProv, id);
    selected = id; refocus = null; render();
  }
  /** The path from the vehicle down to a node (system > component > record ...), by the lines that lead to it. */
  function pathTo(id) {
    const p = [id]; let cur = id;
    for (let i = 0; i < 8; i++) { const up = sim.parentOf(cur); if (!up) break; p.unshift(up); cur = up; }
    return p;
  }
  /** The way back: each step closes what is below it, so you can climb to a higher level without hunting for the collapse button. */
  function climbTo(id) {
    const n = byId.get(id);
    if (n?.kind === "vehicle") { expSys = new Set(); expComp = new Set(); expProv = new Set(); }
    else if (n?.kind === "system") { for (const c of [...expComp]) if (byId.get(c)?.system === n.label) expComp.delete(c); expProv = new Set(); }
    else if (n?.kind === "component") expProv = new Set();
    selected = id; refocus = id; render();
  }
  function drawCrumbs() {
    crumbs.replaceChildren();
    if (!selected || !sim.size || mode !== "picture") { crumbs.hidden = true; return; }
    const p = pathTo(selected).filter((id) => byId.has(id)); crumbs.hidden = p.length < 2;
    p.forEach((id, i) => {
      const n = byId.get(id), isLast = i === p.length - 1;
      if (i) crumbs.append(h("span", { class: "al-sep2", "aria-hidden": "true" }, "›"));
      crumbs.append(isLast ? h("b", {}, clip(nameOf(n), 22)) : h("button", { type: "button", class: "al-link", title: "Back up to this level", onclick: () => climbTo(id) }, clip(nameOf(n), 22)));
    });
  }

  // ---- the picture: one SVG that stays; the simulation moves what is in it
  function fit(b, instant) {
    const bw = b.maxX - b.minX + 120, bh = b.maxY - b.minY + 150;   // extra room below: labels sit under their nodes
    const k = Math.min(W / bw, H / bh, 1.6);
    goal = { k, x: W / 2 - ((b.minX + b.maxX) / 2) * k, y: H / 2 - ((b.minY + b.maxY) / 2) * k };
    if (instant) { tf = { ...goal }; goal = null; }
  }
  function clampPan() {   // at least a part of the graph always stays in view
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
    if (pulseOf(n)) return c(pulseOf(n)[0]);
    if (n.kind === "brand" || n.kind === "ref") return c("--g-brand");
    return c("--g-prov");
  }
  /** Dark or white text, whichever reads on this fill colour (the badge numbers were always dark, unreadable on dark fills in light mode). */
  function readableOn(css) {
    const hex = String(css).trim().match(/^#([0-9a-f]{6})$/i);
    const m = hex ? [0, 2, 4].map((i) => parseInt(hex[1].slice(i, i + 2), 16)) : String(css).match(/\d+(\.\d+)?/g)?.map(Number);
    if (!m || m.length < 3) return "#04231a";
    const lin = (v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; };
    return 0.2126 * lin(m[0]) + 0.7152 * lin(m[1]) + 0.0722 * lin(m[2]) > 0.3 ? "#04231a" : "#ffffff";
  }
  const edgeKey = (e) => `${e.from}>${e.to}>${e.type}`;
  const countOf = (n) => (n.kind === "system" ? (out.get(n.id) || []).filter((e) => e.type === "contains").length : n.kind === "component" && !graph.guard.applied ? n.records : n.kind === "provider" ? n.records : 0);
  const isOpen = (n) => (n.kind === "system" ? expSys.has(n.id) : n.kind === "provider" ? expProv.has(n.id) : expComp.has(n.id));
  const hashSign = (s) => { let h2 = 0; for (let i = 0; i < s.length; i++) h2 = (h2 * 31 + s.charCodeAt(i)) | 0; return h2 & 1 ? 1 : -1; };

  /** Make the SVG match what is on screen: new nodes and lines are added, gone ones removed, the rest are kept (so nothing flickers or jumps). */
  function syncDom(nodes, edges) {
    if (!svg) {
      svg = svgEl("svg", { role: "group", "aria-label": "Knowledge graph picture. The same information is in the List view." });
      camera = svgEl("g", {}); hullLayer = svgEl("g", {}); edgeLayer = svgEl("g", {}); nodeLayer = svgEl("g", {}); labelLayer = svgEl("g", {});
      camera.append(hullLayer, edgeLayer, nodeLayer, labelLayer); svg.append(camera);
      let drag = null;
      svg.addEventListener("pointerdown", (ev) => { if (ev.target.closest(".al-gnode")) return; drag = { x: ev.clientX, y: ev.clientY, tx: tf.x, ty: tf.y }; svg.setPointerCapture(ev.pointerId); });
      svg.addEventListener("pointermove", (ev) => { if (!drag) return; const s = W / svg.getBoundingClientRect().width; tf.x = drag.tx + (ev.clientX - drag.x) * s; tf.y = drag.ty + (ev.clientY - drag.y) * s; userCam = true; goal = null; clampPan(); paint(); });
      svg.addEventListener("pointerup", () => { if (drag) { drag = null; neighborsSel = selected ? neighbors(selected) : new Set(); chooseLabels(); paint(); } });
      svg.addEventListener("wheel", (ev) => { ev.preventDefault(); zoomBy(ev.deltaY < 0 ? 1.15 : 1 / 1.15); }, { passive: false });
      stage.replaceChildren(svg);
    }
    svg.setAttribute("viewBox", `0 0 ${W} ${H}`);
    const want = new Set(nodes.map((n) => n.id));
    for (const [id, d] of nodeEls) if (!want.has(id)) { d.g.remove(); d.lab.remove(); nodeEls.delete(id); }
    for (const n of nodes) {
      let d = nodeEls.get(n.id);
      if (!d) {
        const g = svgEl("g", { tabindex: "0", role: "button", class: "al-gnode" });
        const circle = svgEl("circle", {}), badge = svgEl("text", { "text-anchor": "middle", "font-size": 9, fill: "#04231a" }), tt = svgEl("title");
        g.append(circle, badge, tt);
        const lab = svgEl("text", { "text-anchor": "middle", class: "al-glabel" });
        d = { g, circle, badge, tt, lab }; nodeEls.set(n.id, d); nodeLayer.append(g); labelLayer.append(lab);
        enableDrag(g, n.id);
        g.addEventListener("keydown", (ev) => { if (ev.key === "Enter" || ev.key === " ") { ev.preventDefault(); pick(n.id); } });
      }
      d.n = n;
      d.g.setAttribute("aria-label", `${kindOf(n)}: ${nameOf(n)}. ${["system", "provider"].includes(n.kind) || (n.kind === "component" && n.records) ? "Show or hide what is under it." : "Show its details."}`);
      d.tt.textContent = `${kindOf(n)}: ${n.kind === "record" ? `${n.label}, ${nameOf(n)}` : n.label}`;
      d.lab.textContent = clip(nameOf(n), 24);
    }
    const wantE = new Set(edges.map(edgeKey));
    for (const [k, d] of edgeEls) if (!wantE.has(k)) { d.path.remove(); d.lab?.remove(); edgeEls.delete(k); }   // its line label goes too (issue #72: "repaired by" was left behind)
    for (const e of edges) {
      const k = edgeKey(e); let d = edgeEls.get(k);
      if (!d) { d = { path: svgEl("path", { fill: "none", "stroke-linecap": "round", "data-edge": k }), lab: null }; edgeEls.set(k, d); edgeLayer.append(d.path); }
      d.e = e;
    }
  }
  /** Dragging a node pins it where it is let go; a tap (almost no movement) is a click. */
  function enableDrag(g, id) {
    let st = null;
    g.addEventListener("pointerdown", (ev) => { ev.stopPropagation(); st = { sx: ev.clientX, sy: ev.clientY, moved: false }; g.setPointerCapture(ev.pointerId); });
    g.addEventListener("pointermove", (ev) => {
      if (!st) return;
      if (!st.moved && Math.hypot(ev.clientX - st.sx, ev.clientY - st.sy) < 5) return;
      st.moved = true;
      const r = svg.getBoundingClientRect(), s = W / r.width;
      sim.pinNode(id, ((ev.clientX - r.left) * s - tf.x) / tf.k, ((ev.clientY - r.top) * s - tf.y) / tf.k); userCam = true; run(); paint();
    });
    g.addEventListener("pointerup", () => { const m = st?.moved; st = null; if (!m) pick(id); });
    g.addEventListener("pointercancel", () => { st = null; });
  }

  /** Draw the current positions (cheap: only attributes change). */
  function paint() {
    if (!svg || !sim.size) return;
    camera.setAttribute("transform", `translate(${tf.x} ${tf.y}) scale(${tf.k})`);
    const root = el.closest(".alpha") || el, ink = cssVar(root, "--ink"), ink2 = cssVar(root, "--ink2"), line2 = cssVar(root, "--line2"), l1 = cssVar(root, "--l1"), focus = cssVar(root, "--focus");
    const path = selected ? new Set(pathTo(selected)) : new Set(), near = selected ? neighbors(selected) : new Set();
    // soft outlines around each open system's group of things
    const groups = new Map();
    for (const n of sim.nodes) { const c = sim.clusterOf(n.id); if (c && sim.byId.has(c)) (groups.get(c) || groups.set(c, []).get(c)).push(n); }
    hullLayer.replaceChildren();
    for (const [c, ms] of groups) if (ms.length > 3 && byId.has(c)) {
      let cx = 0, cy = 0; for (const m of ms) { cx += m.x; cy += m.y; } cx /= ms.length; cy /= ms.length;
      let r = 0; for (const m of ms) r = Math.max(r, Math.hypot(m.x - cx, m.y - cy) + m.r); r += 16;
      hullLayer.append(svgEl("circle", { cx: cx.toFixed(1), cy: cy.toFixed(1), r: r.toFixed(1), fill: color(byId.get(c)), "fill-opacity": selected && !ms.some((m) => path.has(m.id)) ? 0.04 : 0.09, stroke: color(byId.get(c)), "stroke-opacity": 0.35, "stroke-dasharray": "2 5" }));
    }
    for (const [, d] of edgeEls) {
      const e = d.e, a = sim.byId.get(e.from), b = sim.byId.get(e.to); if (!a || !b) continue;
      const onPath = path.has(e.from) && path.has(e.to) && (sim.parentOf(e.to) === e.from || sim.parentOf(e.from) === e.to);
      const strong = (selected && (e.from === selected || e.to === selected)) || onPath;
      // lines between different groups (a shop's lines) bow out so they travel around the clusters rather than through them
      const cross = sim.clusterOf(e.from) !== sim.clusterOf(e.to) && e.type !== "contains";
      const dx = b.x - a.x, dy = b.y - a.y, bend = (cross ? 0.22 : 0.05) * hashSign(e.from + e.to);
      const mx = (a.x + b.x) / 2 - dy * bend, my = (a.y + b.y) / 2 + dx * bend;
      d.mid = { x: (a.x + 2 * mx + b.x) / 4, y: (a.y + 2 * my + b.y) / 4 };
      d.path.setAttribute("d", `M${a.x.toFixed(1)} ${a.y.toFixed(1)}Q${mx.toFixed(1)} ${my.toFixed(1)} ${b.x.toFixed(1)} ${b.y.toFixed(1)}`);
      d.path.setAttribute("stroke", strong ? ink : line2);
      d.path.setAttribute("stroke-width", strong ? 2 : e.type === "worked" ? 1.6 : 1.2);
      d.path.setAttribute("stroke-opacity", selected && !strong ? 0.22 : 1);
      if (e.dashed) d.path.setAttribute("stroke-dasharray", "4 4"); else if (e.type === "worked") d.path.setAttribute("stroke-dasharray", "1 5"); else d.path.removeAttribute("stroke-dasharray");
    }
    for (const [id, d] of nodeEls) {
      const n = d.n, p = sim.byId.get(id); if (!p) continue;
      const r = NODE_R[n.kind], col = color(n), sel = id === selected, hollow = n.kind === "ref" && !pulseOf(n);
      d.g.setAttribute("transform", `translate(${p.x.toFixed(1)} ${p.y.toFixed(1)})`);
      d.circle.setAttribute("r", r + (sel ? 3 : 0)); d.circle.setAttribute("fill", hollow ? l1 : col);
      d.circle.setAttribute("stroke", hollow ? col : sel ? focus : p.pinned ? ink : l1); d.circle.setAttribute("stroke-width", hollow ? 2 : sel ? 3 : 2);
      if (hollow) d.circle.setAttribute("stroke-dasharray", "3 2");
      d.g.setAttribute("opacity", selected && !sel && !near.has(id) && !path.has(id) ? 0.45 : 1);
      const c = countOf(n); d.badge.setAttribute("y", 3.5); d.badge.textContent = c ? (isOpen(n) ? "−" : String(c)) : "";
      d.badge.setAttribute("fill", readableOn(col));
      const spot = shown.get(id);
      if (spot) {
        d.lab.textContent = spot.text;
        d.lab.setAttribute("x", (p.x + spot.dx / tf.k).toFixed(2)); d.lab.setAttribute("y", (p.y + spot.dy / tf.k).toFixed(2));
        d.lab.setAttribute("font-size", (spot.size / tf.k).toFixed(2)); d.lab.setAttribute("text-anchor", spot.anchor);
        d.lab.setAttribute("stroke-width", (3 / tf.k).toFixed(2));
      }
      d.lab.setAttribute("fill", ink);
      d.lab.setAttribute("visibility", spot ? "visible" : "hidden");
    }
    // a few line labels, only for the selected node's own lines
    for (const [, d] of edgeEls) if (d.lab) { d.lab.remove(); d.lab = null; }
    for (const [k, d] of edgeEls) if (shownEdge.has(k) && d.mid) { d.lab = svgEl("text", { x: d.mid.x.toFixed(1), y: (d.mid.y - 3 / tf.k).toFixed(2), "text-anchor": "middle", "font-size": (9 / tf.k).toFixed(2), "stroke-width": (3 / tf.k).toFixed(2), fill: ink2, class: "al-glabel", "data-edge": k }); d.lab.textContent = d.e.verb; labelLayer.append(d.lab); }
  }

  /**
   * Every node is named (alpha/graph-labels.js has the rules: priority order, full size then smaller type then a shorter name, eight spots
   * around the bubble, never over another label or bubble, inside the frame).  Only a node with no free spot stays unnamed (zoom in or select
   * it).  Text keeps the same size on screen at any zoom.  Re-chosen when the picture settles, the zoom changes or the selection changes.
   */
  // The real width of a label in the browser's own font (counting letters guessed wrong for wide letters and made labels touch).
  const measureCtx = document.createElement("canvas").getContext("2d");
  const textWidth = (t, fs) => { measureCtx.font = `${fs}px ${cssVar(el.closest(".alpha") || el, "--f-text") || "sans-serif"}`; return measureCtx.measureText(t).width + 3; };
  function chooseLabels() {
    paint();   // brings every line's midpoint up to date
    const k = tf.k, major = (kd) => ["vehicle", "system", "component", "provider"].includes(kd);
    const prio = (n) => (n.id === selected ? 0 : neighborsSel.has(n.id) ? 1 : { vehicle: 2, system: 3, provider: 4, component: 5, part: 6, record: 7 }[n.kind] ?? 8);
    const items = [];
    for (const [id, d] of nodeEls) { const p = sim.byId.get(id); if (!p) continue;
      items.push({ id, x: p.x * k + tf.x, y: p.y * k + tf.y, r: Math.max(NODE_R[d.n.kind] * k, 4), kind: d.n.kind, text: clip(nameOf(d.n), major(d.n.kind) ? 24 : 20), short: clip(nameOf(d.n), 11), prio: prio(d.n), force: id === selected }); }
    const res = placeLabels(items, { w: W, h: H, measure: textWidth, base: (kd) => (kd === "vehicle" ? 12 : major(kd) ? 10.5 : 9.5) });
    shown = res.spots; const placed = res.boxes, owner = res.owner;
    const hits = (b) => placed.some((q, i) => b[0] < q[2] && b[2] > q[0] && b[1] < q[3] && b[3] > q[1]);
    // the selected node's own lines name themselves (what each one means), but only where there is room: never on top of another label
    shownEdge = new Set();
    if (selected) for (const [key, d] of edgeEls) if ((d.e.from === selected || d.e.to === selected) && d.mid && shownEdge.size < 8) {
      const w = textWidth(d.e.verb, 9), sx = d.mid.x * tf.k + tf.x, sy = d.mid.y * tf.k + tf.y - 13, box = [sx - w / 2, sy, sx + w / 2, sy + 11];
      if (hits(box)) continue;
      placed.push(box); owner.push(null); shownEdge.add(key);
    }
  }

  // ---- the animation: a few simulation steps per frame until the picture settles, then it stops completely
  const reduce = () => { try { return matchMedia("(prefers-reduced-motion: reduce)").matches; } catch { return false; } };
  function run() { if (raf || mode !== "picture") return; if (reduce()) { sim.settle(); finish(); return; } raf = requestAnimationFrame(frame); }
  function frame() {
    raf = 0;
    if (!el.isConnected || document.hidden || mode !== "picture") return;      // nothing runs while the picture is not on screen
    let moving = false;
    for (let i = 0; i < 3; i++) { moving = sim.tick(); if (!moving) break; }
    lastBounds = sim.bounds();
    if (!userCam) fit(lastBounds);
    if (goal) {
      tf = { k: tf.k + (goal.k - tf.k) * 0.22, x: tf.x + (goal.x - tf.x) * 0.22, y: tf.y + (goal.y - tf.y) * 0.22 };
      if (Math.abs(goal.k - tf.k) * 100 + Math.abs(goal.x - tf.x) + Math.abs(goal.y - tf.y) < 0.4) { tf = { ...goal }; if (!moving) goal = null; }
    }
    paint();
    if (moving || goal) raf = requestAnimationFrame(frame); else finish();
  }
  function finish() {
    lastBounds = sim.bounds(); if (!userCam) fit(lastBounds, true); clampPan();
    neighborsSel = selected ? neighbors(selected) : new Set(); chooseLabels(); paint();
    settledCount++; stage.setAttribute("data-settled", String(settledCount));
  }
  document.addEventListener("visibilitychange", () => { if (!document.hidden && el.isConnected) run(); });
  function zoomBy(f) { tf.k = Math.max(0.1, Math.min(4, tf.k * f)); userCam = true; goal = null; clampPan(); neighborsSel = selected ? neighbors(selected) : new Set(); chooseLabels(); paint(); }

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
    const resized = nw !== W || nh !== H; W = nw; H = nh;
    stage.hidden = mode !== "picture"; listBox.hidden = mode !== "list";
    for (const b of [zoomIn, zoomOut, zoomFit, tidyBtn]) b.hidden = mode !== "picture";
    modePicture.setAttribute("aria-pressed", String(mode === "picture")); modeList.setAttribute("aria-pressed", String(mode === "list"));
    if (mode === "picture") {
      const key = nodes.map((n) => n.id).join("|") + "|" + edges.length;
      if (key !== layoutKey || resized || reheat) {
        // the picture is NOT laid out again: the simulation keeps what stays, seeds what is new beside its parent, and warms only the neighbourhood
        const crowd = Math.min(2, 1 + Math.max(0, nodes.length - 14) / 60) * boost;
        const first = !sim.size || fresh;
        sim.setGraph(nodes, edges, { spacing: crowd, focus: refocus ?? selected, fresh, reheatAll: reheat });
        syncDom(nodes, edges); layoutKey = key; fresh = false; reheat = false; refocus = null;
        if (first) { sim.settle(); fit(sim.bounds(), true); userCam = false; lastBounds = sim.bounds(); neighborsSel = selected ? neighbors(selected) : new Set(); chooseLabels(); paint(); finish(); }
        else run();
      } else { syncDom(nodes, edges); neighborsSel = selected ? neighbors(selected) : new Set(); chooseLabels(); paint(); }
    } else drawList();
    drawCrumbs();
    if (!redrawOnly) cardFor(selected);
  }

  modePicture.onclick = () => { mode = "picture"; layoutKey = ""; render(); };
  modeList.onclick = () => { mode = "list"; render(); };
  zoomIn.onclick = () => zoomBy(1.25); zoomOut.onclick = () => zoomBy(1 / 1.25);
  zoomFit.onclick = () => { userCam = false; if (sim.size) { fit(sim.bounds()); run(); } };
  // Tidy: let go of everything you dragged and re-settle with more room between things
  tidyBtn.onclick = () => { boost = Math.min(boost * 1.3, 2.4); userCam = false; reheat = true; render(); };
  collapseBtn.onclick = () => { expSys = new Set(); expComp = new Set(); expProv = new Set(); selected = null; boost = 1; userCam = false; refocus = null; render(); };

  function draw(list, entryParts, savedParts, specs, system, vehicleLabel, by = "all") {
    last = [list, entryParts, savedParts, specs, system, vehicleLabel, by];
    const view = partsView(list, entryParts, savedParts, specs, catalog, system);
    graph = buildGraph(list, view, vehicleLabel, catalog);
    if (extend) graph = extend(graph);   // Frodo: what Pulse read (D142)
    // With "DIY only" every record is yours, so a "You (DIY)" node would say what the filter already says: leave it out.
    if (by === "diy") graph = { ...graph, nodes: graph.nodes.filter((n) => n.id !== "prov:you"), edges: graph.edges.filter((e) => e.from !== "prov:you" && e.to !== "prov:you") };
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
