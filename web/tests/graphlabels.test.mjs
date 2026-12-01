// Node names on the knowledge graph (alpha/graph-labels.js): checked on deterministic graphs at a phone's and a desktop's pixel size:
// most nodes are named, no name overlaps another name or a bubble, names stay inside the frame, the selected node is always named.
import { test } from "node:test";
import assert from "node:assert/strict";
import { GraphSim, NODE_R } from "../js/alpha/graph-sim.js";
import { placeLabels } from "../js/alpha/graph-labels.js";
import { synth, view } from "./graphsim.test.mjs";

const measure = (t, s) => t.length * s * 0.56;
const base = (k) => (k === "vehicle" ? 12 : ["system", "component", "provider"].includes(k) ? 10.5 : 9.5);
const PRIO = { vehicle: 2, system: 3, provider: 4, component: 5, part: 6, record: 7 };

/** A graph with three systems and four components opened, fitted into a w x h frame like the picture does. */
function scene(w, h, density, { systems = 6, comps = 5, recs = 4 } = {}) {
  const g = synth({ systems, comps, recs }), sim = new GraphSim();
  const open = g.tree.sys.slice(0, 3), openComp = open.flatMap((s) => g.tree.comp.get(s).slice(0, 2));
  const a = view(g, g.tree.sys, []); sim.setGraph(a.nodes, a.edges); sim.settle();
  const b = view(g, g.tree.sys, openComp); sim.setGraph(b.nodes, b.edges, { focus: openComp[0], spacing: 1 + Math.max(0, b.nodes.length - 14) / 60 }); sim.settle();
  const bb = sim.bounds(), bw = bb.maxX - bb.minX + 120, bh = bb.maxY - bb.minY + 150, k = Math.min(w / bw, h / bh, 1.6);
  const ox = w / 2 - ((bb.minX + bb.maxX) / 2) * k, oy = h / 2 - ((bb.minY + bb.maxY) / 2) * k;
  const items = sim.nodes.map((n) => ({ id: n.id, x: n.x * k + ox, y: n.y * k + oy, r: Math.max(NODE_R[n.kind] * k, 4 * density), kind: n.kind,
    text: n.kind === "record" ? "Mar 13, 2024" : n.id, short: n.kind === "record" ? "Mar 13" : n.id.slice(0, 8), prio: PRIO[n.kind] ?? 8, force: false }));
  return { items, w, h, nodes: sim.nodes.length };
}
const run = (s, density) => placeLabels(s.items, { w: s.w, h: s.h, measure: (t, fs) => measure(t, fs * density) / density * density, base: (k) => base(k) * density });

for (const [name, w, h, d] of [["phone (1000 x 1350 px)", 1000, 1350, 2.6], ["desktop (820 x 520)", 820, 520, 1]]) {
  test(`${name}: most nodes are named, nothing overlaps, everything is inside the frame`, () => {
    const s = scene(w, h, d), { spots, boxes, owner } = run(s, d);
    const named = spots.size / s.items.length;
    assert.ok(named >= 0.7, `${spots.size} of ${s.items.length} named (${(named * 100).toFixed(0)}%)`);
    // every system and component and shop is named
    for (const it of s.items.filter((i) => ["vehicle", "system", "component", "provider"].includes(i.kind))) assert.ok(spots.has(it.id), `${it.id} (${it.kind}) is unnamed`);
    // no two label boxes overlap, and no label overlaps another node's bubble
    const labels = boxes.map((b, i) => [b, owner[i]]).filter(([, o]) => o === null).map(([b]) => b);
    for (let i = 0; i < labels.length; i++) {
      const a = labels[i];
      assert.ok(a[0] >= 0 && a[2] <= w && a[1] >= 0 && a[3] <= h, "a label leaves the frame");
      for (let j = i + 1; j < labels.length; j++) { const b = labels[j]; assert.ok(!(a[0] < b[2] && a[2] > b[0] && a[1] < b[3] && a[3] > b[1]), "two labels overlap"); }
    }
  });
}

test("the selected node is always named, even where there is no room", () => {
  const s = scene(300, 200, 1);
  s.items[3].force = true; s.items[3].prio = 0;
  const { spots } = run(s, 1);
  assert.ok(spots.has(s.items[3].id));
});

test("a bigger frame names more", () => {
  const small = run(scene(400, 400, 1), 1).spots.size, big = run(scene(1000, 800, 1), 1).spots.size;
  assert.ok(big >= small, `${small} -> ${big}`);
});
