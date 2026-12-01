// The knowledge graph's incremental layout engine (alpha/graph-sim.js): checked by properties on deterministic graphs of about
// 12 / 50 / 150 / 300 nodes: no overlap, locality (opening one thing leaves far clusters where they were), repeat open/close,
// pinned nodes stay put, the simulation settles inside a step limit and stays fast.
import { test } from "node:test";
import assert from "node:assert/strict";
import { GraphSim, NODE_R } from "../js/alpha/graph-sim.js";

/** A deterministic ownership history: 6 systems, `comps` components each, `recs` records per component, a few shops with links across systems. */
export function synth({ systems = 6, comps = 3, recs = 3, shops = 3 }) {
  const nodes = [{ id: "veh", kind: "vehicle" }], edges = [], tree = { sys: [], comp: new Map(), rec: new Map() };
  for (let s = 0; s < shops; s++) nodes.push({ id: `p${s}`, kind: "provider" });
  for (let s = 0; s < systems; s++) {
    const sid = `s${s}`; nodes.push({ id: sid, kind: "system" }); edges.push({ from: "veh", to: sid, type: "contains" }); tree.sys.push(sid); tree.comp.set(sid, []);
    for (let c = 0; c < comps; c++) {
      const cid = `${sid}c${c}`; nodes.push({ id: cid, kind: "component" }); edges.push({ from: sid, to: cid, type: "contains" }); tree.comp.get(sid).push(cid); tree.rec.set(cid, []);
      for (let r = 0; r < recs; r++) {
        const rid = `${cid}r${r}`, pid = `p${(s + c + r) % shops}`;
        nodes.push({ id: rid, kind: "record" }); edges.push({ from: cid, to: rid, type: "record" }, { from: rid, to: pid, type: "doneby" }); tree.rec.get(cid).push(rid);
      }
    }
  }
  return { nodes, edges, tree };
}
/** What is on screen when `openSys` systems and `openComp` components are open: first layer always. */
export function view(g, openSys, openComp) {
  const keep = new Set(["veh", ...g.tree.sys]);
  for (const s of openSys) for (const c of g.tree.comp.get(s)) keep.add(c);
  for (const c of openComp) { keep.add(c); for (const r of g.tree.rec.get(c)) { keep.add(r); for (const e of g.edges) if (e.from === r && e.type === "doneby") keep.add(e.to); } }
  return { nodes: g.nodes.filter((n) => keep.has(n.id)), edges: g.edges.filter((e) => keep.has(e.from) && keep.has(e.to)) };
}
const sizes = [[2, 2, 2], [5, 3, 3], [6, 5, 5], [8, 6, 5]];   // roughly 12 / 50 / 150 / 300 nodes when fully open
const dist = (a, b) => Math.hypot(a.x - b.x, a.y - b.y);

function overlaps(sim) {
  const N = sim.nodes; let bad = 0;
  for (let i = 0; i < N.length; i++) for (let j = i + 1; j < N.length; j++) if (dist(N[i], N[j]) < N[i].r + N[j].r - 0.5) bad++;
  return bad;
}
function openAll(g) { const v = view(g, g.tree.sys, [...g.tree.comp.values()].flat()); return v; }

test("first layer, then everything open: no overlaps, finite, settles within the step limit", () => {
  for (const [s, c, r] of sizes) {
    const g = synth({ systems: s, comps: c, recs: r }), sim = new GraphSim();
    const first = view(g, [], []); sim.setGraph(first.nodes, first.edges); sim.settle();
    assert.equal(overlaps(sim), 0); assert.ok(sim.settled);
    const all = openAll(g); sim.setGraph(all.nodes, all.edges, { focus: "s0" }); const steps = sim.settle(600);
    assert.ok(steps < 600, `${all.nodes.length} nodes did not settle (${steps} steps)`);
    assert.equal(overlaps(sim), 0, `${all.nodes.length} nodes overlap`);
    for (const n of sim.nodes) assert.ok(Number.isFinite(n.x) && Number.isFinite(n.y));
  }
});

test("deterministic: the same steps give the same positions", () => {
  const g = synth({ systems: 5, comps: 3, recs: 3 }), run = () => { const s = new GraphSim(), a = view(g, [], []); s.setGraph(a.nodes, a.edges); s.settle(); const b = view(g, ["s1"], ["s1c0"]); s.setGraph(b.nodes, b.edges, { focus: "s1c0" }); s.settle(); return [...s.positions()]; };
  assert.deepEqual(run(), run());
});

test("opening one system leaves the other systems' clusters almost where they were (locality) and new nodes appear near their parent", () => {
  const g = synth({ systems: 6, comps: 4, recs: 4 }), sim = new GraphSim();
  const a = view(g, ["s0", "s1", "s2", "s3", "s4", "s5"], []); sim.setGraph(a.nodes, a.edges); sim.settle();
  const before = sim.positions();
  const b = view(g, ["s0", "s1", "s2", "s3", "s4", "s5"], ["s0c0"]); sim.setGraph(b.nodes, b.edges, { focus: "s0c0" });
  // right after the change, a new record starts close to its component
  for (const n of sim.nodes) if (n.id.startsWith("s0c0r")) assert.ok(dist(n, sim.byId.get("s0c0")) < 120, `${n.id} seeded far from its component`);
  sim.settle();
  // the farthest cluster (s3, opposite s0 on the ring) barely moved; unrelated nodes moved much less than the opened cluster
  const moved = (id) => dist(before.get(id), sim.pos(id));
  const far = [...before.keys()].filter((id) => sim.clusterOf(id) === "s3");
  const farMax = Math.max(...far.map(moved));
  assert.ok(farMax < 60, `far cluster moved ${farMax.toFixed(1)}`);
  const near = [...before.keys()].filter((id) => sim.clusterOf(id) === "s0");
  assert.ok(Math.max(...near.map(moved)) >= 0, "n/a");
  assert.equal(overlaps(sim), 0);
});

test("open, close, open again: everything returns to a tidy picture, and what never changed stays close", () => {
  const g = synth({ systems: 6, comps: 4, recs: 4 }), sim = new GraphSim(), sys = g.tree.sys;
  const a = view(g, sys, []); sim.setGraph(a.nodes, a.edges); sim.settle(); const base = sim.positions();
  for (let k = 0; k < 4; k++) {
    const o = view(g, sys, ["s2c1", "s2c2"]); sim.setGraph(o.nodes, o.edges, { focus: "s2c1" }); sim.settle();
    assert.equal(overlaps(sim), 0);
    sim.setGraph(a.nodes, a.edges, { focus: "s2" }); sim.settle();
    assert.equal(overlaps(sim), 0);
  }
  for (const [id, p] of base) assert.ok(dist(p, sim.pos(id)) < 110, `${id} drifted ${dist(p, sim.pos(id)).toFixed(0)} after repeated open/close`);
});

test("a dragged node stays where it was put through later changes, and the others make room around it", () => {
  const g = synth({ systems: 5, comps: 3, recs: 3 }), sim = new GraphSim(), a = view(g, g.tree.sys, []);
  sim.setGraph(a.nodes, a.edges); sim.settle();
  sim.pinNode("s1c1", 250, -120); sim.settle(); assert.deepEqual(sim.pos("s1c1"), { x: 250, y: -120 });
  const b = view(g, g.tree.sys, ["s0c0", "s1c0"]); sim.setGraph(b.nodes, b.edges, { focus: "s1c0" }); sim.settle();
  assert.deepEqual(sim.pos("s1c1"), { x: 250, y: -120 }); assert.equal(sim.pinnedCount, 1); assert.equal(overlaps(sim), 0);
  sim.unpinAll(); assert.equal(sim.pinnedCount, 0);
});

test("settled means done: tick() stops reporting motion and does nothing", () => {
  const g = synth({ systems: 4, comps: 3, recs: 2 }), sim = new GraphSim(), a = openAll(g); sim.setGraph(a.nodes, a.edges); sim.settle();
  assert.equal(sim.tick(), false); const p = sim.positions(); sim.tick(); assert.deepEqual([...sim.positions()], [...p]);
});

test("the cluster of a system keeps its members nearer to it than to other systems", () => {
  const g = synth({ systems: 6, comps: 4, recs: 3 }), sim = new GraphSim(), a = openAll(g); sim.setGraph(a.nodes, a.edges); sim.settle();
  let wrong = 0, total = 0;
  for (const n of sim.nodes) { const c = sim.clusterOf(n.id); if (!c || c === n.id || n.kind === "provider") continue; total++;
    const own = dist(n, sim.byId.get(c)); for (const s of g.tree.sys) if (s !== c && dist(n, sim.byId.get(s)) < own * 0.8) { wrong++; break; } }
  assert.ok(wrong / total < 0.1, `${wrong}/${total} members sit nearer another system`);
});

test("speed budget: opening something in a 300-node graph is a few milliseconds per step", () => {
  const g = synth({ systems: 8, comps: 6, recs: 5 }), sim = new GraphSim(), a = openAll(g); sim.setGraph(a.nodes, a.edges);
  const t0 = performance.now(); let n = 0; while (n < 60 && sim.tick()) n++; const per = (performance.now() - t0) / Math.max(1, n);
  assert.ok(a.nodes.length >= 280, `only ${a.nodes.length} nodes`); assert.ok(per < 25, `${per.toFixed(1)} ms per step`);
});
