// alpha-graph.js — Alpha phase 4 (issue #16): the vehicle knowledge graph.  One picture of the car as connected facts: systems, components,
// the records that serviced them, installed parts, brands and who did the work.  Every line comes from something you saved (alpha/calc4.js,
// tested against catalog/alpha_phase4_tests.json); a part that only might fit is drawn dashed and called "compatible (not verified)", and a
// record is only said to have "replaced" something when a part was listed on it.  Records start collapsed under their component (pick a
// component to open it).  The same graph is always available as a text list, and every node's details are text.
// The picture is a small built-in force layout with a fixed seed (alpha/graph-layout.js): the same picture on every visit.

import { h, money, dateText } from "../ui.js";
import { partsView } from "../alpha/calc3.js";
import { buildGraph } from "../alpha/calc4.js";
import { layout, NODE_R } from "../alpha/graph-layout.js";
import { svgEl, cssVar } from "../alpha/charts.js";

let W = 820, H = 520;   // the picture's size follows its container (taller and narrower on a phone), so text stays readable
const KIND_NAME = { vehicle: "Vehicle", system: "System", component: "Component", record: "Record", part: "Installed part", brand: "Brand", provider: "Provider", ref: "Compatible or reference" };
const clip = (t, n) => (t.length > n ? t.slice(0, n - 1) + "…" : t);

export function graphSection({ catalog, v, openHref }) {
  const unit = v.mileage_unit || "mi";
  const stage = h("div", { class: "al-gstage" });
  const listBox = h("div", { class: "al-glist" });
  const card = h("div", { class: "al-gcard", "aria-live": "polite" });
  const note = h("p", { class: "al-cov" });
  const cov = h("span", { class: "al-cov" });
  const modePicture = h("button", { type: "button", class: "al-chip", "aria-pressed": "true" }, "Picture");
  const modeList = h("button", { type: "button", class: "al-chip", "aria-pressed": "false" }, "List");
  const zoomIn = h("button", { type: "button", class: "al-chip", "aria-label": "Zoom in" }, "+");
  const zoomOut = h("button", { type: "button", class: "al-chip", "aria-label": "Zoom out" }, "−");
  const zoomFit = h("button", { type: "button", class: "al-chip" }, "Fit");
  const tools = h("div", { class: "al-gtools" }, modePicture, modeList, h("span", { class: "al-sep", "aria-hidden": "true" }), zoomOut, zoomIn, zoomFit);
  const el = h("section", { id: "al-graph", "aria-label": "Knowledge graph" },
    h("div", { class: "al-w" }, h("div", { class: "al-top" }, h("div", {}, h("h2", {}, "Knowledge graph"), cov), tools), note, stage, listBox, card));

  let graph = null, byId = new Map(), out = new Map(), inn = new Map(), last = null;
  let expanded = new Set(), selected = null, mode = "picture";
  let positions = new Map(), tf = { k: 1, x: 0, y: 0 }, fitted = false, lastBounds = null, layoutKey = "";

  // ---- what is on screen: the structure always; records and what hangs on them only under an opened component
  function visible() {
    const ids = new Set(graph.nodes.filter((n) => ["vehicle", "system", "component", "ref"].includes(n.kind)).map((n) => n.id));
    for (const c of expanded) {
      for (const e of out.get(c) || []) if (e.type === "record") {
        ids.add(e.to);
        for (const f of out.get(e.to) || []) { ids.add(f.to); for (const g of out.get(f.to) || []) ids.add(g.to); }
      }
    }
    const nodes = graph.nodes.filter((n) => ids.has(n.id)), edges = graph.edges.filter((e) => ids.has(e.from) && ids.has(e.to));
    return { nodes, edges };
  }
  const neighbors = (id) => new Set([...(out.get(id) || []).map((e) => e.to), ...(inn.get(id) || []).map((e) => e.from)]);

  // ---- the text card for a node
  function cardFor(id) {
    card.replaceChildren();
    const n = byId.get(id);
    if (!n) { card.append(h("p", { class: "al-dim" }, "Pick a node to see what it is and what it is connected to.")); return; }
    const row = (...kids) => card.append(h("div", { class: "al-sm" }, ...kids));
    card.append(h("h3", { class: "al-ct" }, `${KIND_NAME[n.kind]}: ${n.label}`));
    const outs = out.get(id) || [], ins = inn.get(id) || [];
    if (n.kind === "vehicle") row(`${graph.nodes.filter((x) => x.kind === "system").length} systems and ${graph.nodes.filter((x) => x.kind === "component").length} components in view.`);
    if (n.kind === "system") row("Contains: ", outs.map((e) => byId.get(e.to).label).join(", "));
    if (n.kind === "component") {
      row(`${n.records} record${n.records === 1 ? "" : "s"} in view · ${n.parts} installed part${n.parts === 1 ? "" : "s"}${n.records === 0 ? " · no records in view" : ""}`);
      for (const e of outs.filter((x) => x.type === "record")) { const r = byId.get(e.to); row(h("b", {}, e.verb), " ", h("a", { href: openHref(r.entryId) }, dateText(r.date)), h("span", { class: "al-dim" }, ` · ${r.mileage == null ? "mileage not recorded" : `${r.mileage.toLocaleString()} ${unit}`}`)); }
      for (const e of outs.filter((x) => x.type === "ref")) { const r = byId.get(e.to); row(h("span", { class: "al-dim" }, e.verb + ": "), h("span", { class: "al-mono" }, r.label), h("span", { class: "al-dim" }, ` · ${r.title}`)); }
      if (graph.guard.applied) row(h("span", { class: "al-dim" }, "Records are hidden because this history is large; narrow the time range or the system to see them."));
      else if (n.records) card.append(h("button", { type: "button", class: "al-link", onclick: () => toggle(id) }, expanded.has(id) ? "Hide the records" : "Show the records"));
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
    if (n.kind === "provider") { row(`${n.records} record${n.records === 1 ? "" : "s"}`); if (n.variants.length) row(h("span", { class: "al-dim" }, `also written ${n.variants.join(", ")}`)); }
    if (n.kind === "ref") {
      row(h("b", {}, "Compatible (not verified), not proof anything was installed."));
      row(`${n.title} · ${n.refKind === "saved" ? "saved on the Parts tab" : catalog.spec_sources?.[n.source] || n.source}`);
      if (n.matchesInstalled) row(h("span", { class: "al-ok" }, "Equals the number of an installed part."));
    }
  }

  function toggle(id) { expanded.has(id) ? expanded.delete(id) : expanded.add(id); selected = id; render(); }
  function pick(id) {
    const n = byId.get(id);
    if (n?.kind === "component" && n.records && !graph.guard.applied) return toggle(id);
    selected = id; render();
  }

  // ---- the picture
  function fit(b) {
    const bw = b.maxX - b.minX + 120, bh = b.maxY - b.minY + 100;
    const k = Math.min(W / bw, H / bh, 1.6);
    tf = { k, x: W / 2 - ((b.minX + b.maxX) / 2) * k, y: H / 2 - ((b.minY + b.maxY) / 2) * k };
  }
  function color(n) {
    const root = el.closest(".alpha") || el;
    const c = (name) => cssVar(root, name);
    if (n.kind === "vehicle") return c("--acc");
    if (n.kind === "system") return c("--g-sys");
    if (n.kind === "component") return c("--k-maint");
    if (n.kind === "record") return c({ maintenance: "--k-maint", repair: "--k-rep", inspection: "--k-insp", expense: "--k-exp" }[n.rkind]);
    if (n.kind === "part") return n.origin === "oem" ? c("--g-oem") : n.origin === "aftermarket" ? c("--g-aft") : c("--ink3");
    if (n.kind === "brand") return c("--g-brand");
    if (n.kind === "provider") return c("--g-prov");
    return c("--g-brand");
  }
  function drawPicture(nodes, edges) {
    stage.replaceChildren();
    const root = el.closest(".alpha") || el, ink = cssVar(root, "--ink"), ink2 = cssVar(root, "--ink2"), line2 = cssVar(root, "--line2"), l1 = cssVar(root, "--l1"), focus = cssVar(root, "--focus");
    const svg = svgEl("svg", { viewBox: `0 0 ${W} ${H}`, role: "group", "aria-label": "Knowledge graph picture. The same information is in the List view." });
    const g = svgEl("g", { transform: `translate(${tf.x} ${tf.y}) scale(${tf.k})` });
    const near = selected ? neighbors(selected) : new Set();
    for (const e of edges) {
      const a = positions.get(e.from), b = positions.get(e.to), hot = selected && (e.from === selected || e.to === selected);
      g.append(svgEl("line", { x1: a.x, y1: a.y, x2: b.x, y2: b.y, stroke: hot ? ink : line2, "stroke-width": hot ? 1.8 : 1.2, ...(e.dashed ? { "stroke-dasharray": "4 4" } : {}) }));
      if (hot) { const t = svgEl("text", { x: (a.x + b.x) / 2, y: (a.y + b.y) / 2 - 3, "text-anchor": "middle", "font-size": 9, fill: ink2 }); t.textContent = e.verb; g.append(t); }
    }
    for (const n of nodes) {
      const p = positions.get(n.id), r = NODE_R[n.kind], col = color(n), sel = n.id === selected;
      const node = svgEl("g", { tabindex: "0", role: "button", class: "al-gnode", "aria-label": `${KIND_NAME[n.kind]}: ${n.label}. ${n.kind === "component" && n.records ? "Show or hide its records." : "Show its details."}` });
      node.append(svgEl("circle", { cx: p.x, cy: p.y, r: r + (sel ? 3 : 0), fill: n.kind === "ref" ? l1 : col, stroke: n.kind === "ref" ? col : sel ? focus : l1, "stroke-width": n.kind === "ref" ? 2 : sel ? 3 : 2, ...(n.kind === "ref" ? { "stroke-dasharray": "3 2" } : {}) }));
      if (n.kind === "component" && n.records && !graph.guard.applied) { const c = svgEl("text", { x: p.x, y: p.y + 3.5, "text-anchor": "middle", "font-size": 9, fill: "#04231a" }); c.textContent = expanded.has(n.id) ? "−" : String(n.records); node.append(c); }
      if (["vehicle", "system", "component"].includes(n.kind) || sel || near.has(n.id)) {
        const t = svgEl("text", { x: p.x, y: p.y + r + 12, "text-anchor": "middle", "font-size": n.kind === "vehicle" ? 12 : 10.5, fill: ink }); t.textContent = clip(n.label, 24); node.append(t);
      }
      const tt = svgEl("title"); tt.textContent = `${KIND_NAME[n.kind]}: ${n.label}`; node.append(tt);
      node.addEventListener("click", (ev) => { ev.stopPropagation(); pick(n.id); });
      node.addEventListener("keydown", (ev) => { if (ev.key === "Enter" || ev.key === " ") { ev.preventDefault(); pick(n.id); } });
      g.append(node);
    }
    svg.append(g);
    // pan with a drag, zoom with the wheel
    let drag = null;
    svg.addEventListener("pointerdown", (ev) => { if (ev.target.closest(".al-gnode")) return; drag = { x: ev.clientX, y: ev.clientY, tx: tf.x, ty: tf.y }; svg.setPointerCapture(ev.pointerId); });
    svg.addEventListener("pointermove", (ev) => { if (!drag) return; const s = W / svg.getBoundingClientRect().width; tf.x = drag.tx + (ev.clientX - drag.x) * s; tf.y = drag.ty + (ev.clientY - drag.y) * s; g.setAttribute("transform", `translate(${tf.x} ${tf.y}) scale(${tf.k})`); });
    svg.addEventListener("pointerup", () => { drag = null; });
    svg.addEventListener("wheel", (ev) => { ev.preventDefault(); zoomBy(ev.deltaY < 0 ? 1.15 : 1 / 1.15); }, { passive: false });
    stage.append(svg);
  }
  function zoomBy(f) { tf.k = Math.max(0.3, Math.min(4, tf.k * f)); const g = stage.querySelector("svg > g"); if (g) g.setAttribute("transform", `translate(${tf.x} ${tf.y}) scale(${tf.k})`); }

  // ---- the list: the same graph as text (keyboard and screen-reader friendly)
  function drawList() {
    listBox.replaceChildren();
    const ul = h("ul", { class: "al-gl" });
    for (const s of graph.nodes.filter((n) => n.kind === "system")) {
      const comps = (out.get(s.id) || []).map((e) => byId.get(e.to));
      const sd = h("details", { open: "" }, h("summary", {}, `${s.label} · ${comps.length} component${comps.length === 1 ? "" : "s"}`));
      for (const c of comps) {
        const cd = h("details", { class: "al-gc" }, h("summary", {}, `${c.label} · ${c.records} record${c.records === 1 ? "" : "s"}${c.parts ? ` · ${c.parts} installed part${c.parts === 1 ? "" : "s"}` : ""}`));
        if (expanded.has(c.id)) cd.open = true;
        cd.addEventListener("toggle", () => { if (cd.open) expanded.add(c.id); else expanded.delete(c.id); });
        const items = h("ul", {});
        for (const e of (out.get(c.id) || []).filter((x) => x.type === "record")) {
          const r = byId.get(e.to), prov = (out.get(r.id) || []).find((x) => x.type === "doneby");
          const li = h("li", {}, h("b", {}, e.verb), " ", h("a", { href: openHref(r.entryId) }, dateText(r.date)), h("span", { class: "al-dim" }, ` · ${r.mileage == null ? "mileage not recorded" : `${r.mileage.toLocaleString()} ${unit}`} · done by ${prov ? byId.get(prov.to).label : "—"}`));
          const parts = (out.get(r.id) || []).filter((x) => x.type === "installed");
          if (parts.length) li.append(h("ul", {}, ...parts.map((pe) => { const p = byId.get(pe.to), b = (out.get(p.id) || []).find((x) => x.type === "madeby"); return h("li", {}, `installed ${p.label}${p.partNumber ? ` (${p.partNumber})` : ""} · ${p.origin === "oem" ? "OEM" : p.origin === "aftermarket" ? "aftermarket" : "origin not recorded"}${b ? ` · made by ${byId.get(b.to).label}` : ""}`); })));
          items.append(li);
        }
        for (const e of (out.get(c.id) || []).filter((x) => x.type === "ref")) { const r = byId.get(e.to); items.append(h("li", { class: "al-dim" }, `${e.verb}: `, h("span", { class: "al-mono" }, r.label), ` · ${r.title}`)); }
        if (!items.children.length) items.append(h("li", { class: "al-dim" }, "no records in view"));
        cd.append(items); sd.append(cd);
      }
      ul.append(h("li", {}, sd));
    }
    listBox.append(ul);
  }

  function render() {
    if (!graph) return;
    const { nodes, edges } = visible();
    const cw = Math.round((el.clientWidth || 860) - 30);
    const nw = Math.max(300, Math.min(820, cw)), nh = cw < 520 ? Math.round(nw * 1.15) : Math.round(nw * 0.63);
    if (nw !== W || nh !== H) { W = nw; H = nh; fitted = false; }
    // Lay out again only when the set of things on screen changed (opening a component), so picking a node never makes the picture drift.
    const key = nodes.map((n) => n.id).join("|");
    if (key !== layoutKey) {
      const res = layout(nodes, edges, { prev: positions, steps: positions.size ? 140 : 260 });
      positions = res.pos; lastBounds = res.bounds; layoutKey = key;
      const off = [...positions.values()].some((p) => p.x * tf.k + tf.x < 16 || p.x * tf.k + tf.x > W - 16 || p.y * tf.k + tf.y < 16 || p.y * tf.k + tf.y > H - 16);
      if (!fitted || off) { fit(res.bounds); fitted = true; }
    }
    stage.hidden = mode !== "picture"; listBox.hidden = mode !== "list";
    zoomIn.hidden = zoomOut.hidden = zoomFit.hidden = mode !== "picture";
    modePicture.setAttribute("aria-pressed", String(mode === "picture")); modeList.setAttribute("aria-pressed", String(mode === "list"));
    if (mode === "picture") drawPicture(nodes, edges); else drawList();
    cardFor(selected);
  }

  modePicture.onclick = () => { mode = "picture"; render(); };
  modeList.onclick = () => { mode = "list"; render(); };
  zoomIn.onclick = () => zoomBy(1.25); zoomOut.onclick = () => zoomBy(1 / 1.25);
  zoomFit.onclick = () => { if (lastBounds) { fit(lastBounds); render(); } };

  function draw(list, entryParts, savedParts, specs, system, vehicleLabel) {
    last = [list, entryParts, savedParts, specs, system, vehicleLabel];
    const view = partsView(list, entryParts, savedParts, specs, catalog, system);
    graph = buildGraph(list, view, vehicleLabel, catalog);
    byId = new Map(graph.nodes.map((n) => [n.id, n]));
    out = new Map(); inn = new Map();
    for (const e of graph.edges) { (out.get(e.from) || out.set(e.from, []).get(e.from)).push(e); (inn.get(e.to) || inn.set(e.to, []).get(e.to)).push(e); }
    expanded = new Set([...expanded].filter((id) => byId.has(id)));
    if (selected && !byId.has(selected)) selected = null;
    const records = graph.nodes.filter((n) => n.kind === "record").length;
    cov.textContent = graph.nodes.length > 1 ? `${graph.nodes.filter((n) => n.kind === "component").length} components · ${graph.guard.applied ? `${graph.guard.total} things in all` : `${records} record${records === 1 ? "" : "s"} in view`} · every line comes from something you saved` : "";
    note.textContent = graph.guard.applied ? `This history is large (${graph.guard.total} things), so the graph shows systems and components only. Narrow the time range or the system and the records come back.` : "Pick a component to open its records. Dashed lines are compatible part numbers and specs: not verified, and not proof anything was installed.";
    if (graph.nodes.length <= 1) { stage.replaceChildren(); listBox.replaceChildren(); card.replaceChildren(h("p", { class: "al-dim" }, "Nothing matches these filters.")); stage.hidden = true; listBox.hidden = true; return; }
    render();
  }
  return { el, draw };
}
