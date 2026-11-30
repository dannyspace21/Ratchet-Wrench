// alpha/graph-layout.js — the knowledge graph's picture (issue #16, phase 4): a small built-in force-directed layout, no library.
// Connected nodes pull together and others push apart, so clusters such as Brakes -> pads -> records form on their own.  To keep it stable
// and testable it starts from a fixed seed (a ring of systems around the vehicle; every other node near its parent), runs a fixed number of
// steps, resolves any overlaps, and stops: the same picture every visit.  A node that already has a place (opts.prev) keeps it as the
// starting point, so opening a component moves little.  The phone (AlphaGraphLayout.kt) uses the same method; the two are checked by
// properties (repeatable, finite, no overlaps, connected things closer than unrelated things), not by exact positions.
// opts.spacing (default 1) spreads everything out (the "Tidy" button uses a bigger number on a cluttered picture).

export const NODE_R = { vehicle: 20, system: 13, component: 10, record: 6, part: 7, brand: 7, provider: 7, ref: 7 };
const REST = { contains: 95, record: 60, installed: 46, madeby: 46, doneby: 72, ref: 56, worked: 110 };
const RANK = { vehicle: 0, system: 1, component: 2, record: 3, part: 4, brand: 5, provider: 6, ref: 7 };

function hash(s) { let h = 2166136261; for (let i = 0; i < s.length; i++) { h ^= s.charCodeAt(i); h = Math.imul(h, 16777619); } return h >>> 0; }
function rand(seed) { let t = (seed + 0x6d2b79f5) >>> 0; t = Math.imul(t ^ (t >>> 15), t | 1); t ^= t + Math.imul(t ^ (t >>> 7), t | 61); return ((t ^ (t >>> 14)) >>> 0) / 4294967296; }

/** nodes: [{id, kind}], edges: [{from, to, type}] (only what is on screen).  Returns {pos: Map(id -> {x, y}), bounds}. */
export function layout(nodes, edges, opts = {}) {
  const seed = opts.seed ?? 20260101, steps = opts.steps ?? 260, prev = opts.prev || new Map(), sp = opts.spacing ?? 1;
  const list = nodes.slice().sort((a, b) => RANK[a.kind] - RANK[b.kind] || (a.id < b.id ? -1 : a.id > b.id ? 1 : 0));
  const idx = new Map(list.map((n, i) => [n.id, i]));
  const n = list.length, X = new Float64Array(n), Y = new Float64Array(n), VX = new Float64Array(n), VY = new Float64Array(n);
  const parentOf = new Map();
  for (const e of edges) { const a = idx.get(e.from), b = idx.get(e.to); if (a === undefined || b === undefined) continue; if (!parentOf.has(e.to) || idx.get(parentOf.get(e.to)) > a) parentOf.set(e.to, e.from); }
  const systems = list.filter((x) => x.kind === "system");
  list.forEach((node, i) => {
    const p = prev.get(node.id);
    if (p) { X[i] = p.x; Y[i] = p.y; return; }
    if (node.kind === "vehicle") { X[i] = 0; Y[i] = 0; return; }
    if (node.kind === "system") { const k = systems.indexOf(node), a = (2 * Math.PI * k) / Math.max(1, systems.length) - Math.PI / 2; X[i] = 170 * sp * Math.cos(a); Y[i] = 170 * sp * Math.sin(a); return; }
    const par = idx.get(parentOf.get(node.id));
    const bx = par === undefined ? 0 : X[par], by = par === undefined ? 0 : Y[par];
    const a = rand(hash(node.id) ^ seed) * 2 * Math.PI, d = (40 + rand(hash(node.id) ^ (seed + 1)) * 30) * sp;
    X[i] = bx + d * Math.cos(a); Y[i] = by + d * Math.sin(a);
  });
  const E = edges.map((e) => [idx.get(e.from), idx.get(e.to), (REST[e.type] ?? 60) * sp]).filter((e) => e[0] !== undefined && e[1] !== undefined);
  const R = list.map((x) => NODE_R[x.kind] ?? 7);
  for (let step = 0; step < steps; step++) {
    const alpha = 1 - step / steps * 0.97;
    for (let i = 0; i < n; i++) {
      for (let j = i + 1; j < n; j++) {
        let dx = X[i] - X[j], dy = Y[i] - Y[j], d2 = dx * dx + dy * dy;
        if (d2 < 0.01) { dx = rand(i * 7919 + j) - 0.5; dy = rand(j * 104729 + i) - 0.5; d2 = dx * dx + dy * dy + 0.01; }
        const d = Math.sqrt(d2), f = Math.min(6 * sp, (2600 * sp * sp * (R[i] + R[j]) / 20) / d2);
        VX[i] += (dx / d) * f * alpha; VY[i] += (dy / d) * f * alpha; VX[j] -= (dx / d) * f * alpha; VY[j] -= (dy / d) * f * alpha;
      }
    }
    for (const [a, b, rest] of E) {
      const dx = X[b] - X[a], dy = Y[b] - Y[a], d = Math.sqrt(dx * dx + dy * dy) || 0.001, f = 0.07 * (d - rest);
      VX[a] += (dx / d) * f * alpha; VY[a] += (dy / d) * f * alpha; VX[b] -= (dx / d) * f * alpha; VY[b] -= (dy / d) * f * alpha;
    }
    for (let i = 0; i < n; i++) {
      VX[i] -= X[i] * 0.004 * alpha; VY[i] -= Y[i] * 0.004 * alpha;
      VX[i] *= 0.82; VY[i] *= 0.82;
      X[i] += VX[i]; Y[i] += VY[i];
    }
  }
  // resolve any overlaps (a fixed number of passes), then stop
  for (let pass = 0; pass < 60; pass++) {
    let moved = false;
    for (let i = 0; i < n; i++) for (let j = i + 1; j < n; j++) {
      const dx = X[i] - X[j], dy = Y[i] - Y[j], d = Math.sqrt(dx * dx + dy * dy), min = R[i] + R[j] + 6 * sp;
      if (d < min) { const ux = d > 0.001 ? dx / d : 1, uy = d > 0.001 ? dy / d : 0, push = (min - d) / 2 + 0.01; X[i] += ux * push; Y[i] += uy * push; X[j] -= ux * push; Y[j] -= uy * push; moved = true; }
    }
    if (!moved) break;
  }
  const pos = new Map();
  let minX = Infinity, minY = Infinity, maxX = -Infinity, maxY = -Infinity;
  list.forEach((node, i) => {
    pos.set(node.id, { x: X[i], y: Y[i] });
    minX = Math.min(minX, X[i] - R[i]); maxX = Math.max(maxX, X[i] + R[i]); minY = Math.min(minY, Y[i] - R[i]); maxY = Math.max(maxY, Y[i] + R[i]);
  });
  return { pos, bounds: n ? { minX, minY, maxX, maxY } : { minX: -1, minY: -1, maxX: 1, maxY: 1 } };
}
