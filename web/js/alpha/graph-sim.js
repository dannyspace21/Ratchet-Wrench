// alpha/graph-sim.js — the knowledge graph's layout engine (issue #16, phase 4): a PERSISTENT, INCREMENTAL force simulation, no library.
// (Why custom: see docs/GRAPH-LAYOUT.md.  The Android app uses the same algorithm, AlphaGraphSim.kt.)
//
// What it does, in the order the owner asked for:
//  * Incremental.  Opening or closing something does not lay the graph out again.  Nodes that stay keep their place; new nodes are seeded
//    in a fan around their parent, facing away from the rest of the picture; only the neighbourhood of what changed is "heated", and
//    clusters far from it are almost frozen, so unrelated parts stay where they were.
//  * Makes room.  An opened node asks for personal space that grows with what it now holds, so neighbours are pushed aside smoothly.
//  * Clusters.  Each system is a cluster centre: its members are drawn to it and held inside a radius that grows with its size, and
//    clusters repel each other by size (the idea of compound nodes in fCoSE and combos in G6, in a few lines).
//  * Persistent and cooling.  tick() is called a few times per animation frame; the simulation cools and SETTLES, then the caller stops
//    calling it (no endless motion, no battery drain).  Dragging a node pins it, warms its neighbours a little, and the rest eases around.
//  * Collision.  Nodes never overlap after a step (a spatial grid keeps it cheap).
// Deterministic: no random numbers except a hash of the node id; the same calls give the same positions.

export const NODE_R = { vehicle: 20, system: 13, component: 10, record: 6, part: 7, brand: 7, provider: 7, ref: 7 };
const REST = { contains: 95, record: 58, installed: 44, madeby: 46, doneby: 78, ref: 54, worked: 110 };
const RANK = { vehicle: 0, system: 1, component: 2, record: 3, part: 4, brand: 5, provider: 6, ref: 7 };
export const ALPHA_MIN = 0.03;
const DECAY = 0.025;
// edges that point DOWN the hierarchy (parent -> child): they define clusters and where new nodes are seeded
const DOWN = new Set(["contains", "record", "installed", "ref"]);

function hash(s) { let h = 2166136261; for (let i = 0; i < s.length; i++) { h ^= s.charCodeAt(i); h = Math.imul(h, 16777619); } return h >>> 0; }
function rand(seed) { let t = (seed + 0x6d2b79f5) >>> 0; t = Math.imul(t ^ (t >>> 15), t | 1); t ^= t + Math.imul(t ^ (t >>> 7), t | 61); return ((t ^ (t >>> 14)) >>> 0) / 4294967296; }

export class GraphSim {
  constructor() {
    this.nodes = []; this.byId = new Map(); this.edges = []; this.adj = new Map(); this.cluster = new Map(); this.parent = new Map();
    this.alpha = 0; this.spacing = 1; this.ticks = 0;
  }
  get settled() { return this.alpha < ALPHA_MIN; }
  get size() { return this.nodes.length; }
  pos(id) { const n = this.byId.get(id); return n ? { x: n.x, y: n.y } : null; }
  positions() { return new Map(this.nodes.map((n) => [n.id, { x: n.x, y: n.y }])); }
  clusterOf(id) { return this.cluster.get(id) ?? null; }
  parentOf(id) { return this.parent.get(id) ?? null; }

  /**
   * Give the simulation the nodes and lines that are on screen now.  nodes: [{id, kind}], edges: [{from, to, type}].
   * opts.focus: the node that was just opened or closed (what to make room around); opts.spacing: how roomy to be (default 1);
   * opts.fresh: forget every position and start again; opts.reheatAll: warm everything (Tidy up).
   */
  setGraph(nodes, edges, opts = {}) {
    if (opts.spacing !== undefined) this.spacing = opts.spacing;
    if (opts.fresh) { this.nodes = []; this.byId = new Map(); }
    const wanted = new Map(nodes.map((n) => [n.id, n]));
    const keep = this.nodes.filter((n) => wanted.has(n.id));
    const removed = this.nodes.length - keep.length;
    const had = new Set(keep.map((n) => n.id));
    const added = nodes.filter((n) => !had.has(n.id)).sort((a, b) => RANK[a.kind] - RANK[b.kind] || (a.id < b.id ? -1 : a.id > b.id ? 1 : 0));
    this.nodes = keep; this.byId = new Map(keep.map((n) => [n.id, n]));
    // structure: adjacency, parents (down edges), clusters (the system a node hangs under)
    this.adj = new Map(nodes.map((n) => [n.id, []])); this.parent = new Map();
    for (const e of edges) {
      if (!wanted.has(e.from) || !wanted.has(e.to)) continue;
      this.adj.get(e.from).push(e.to); this.adj.get(e.to).push(e.from);
      if (DOWN.has(e.type) && !this.parent.has(e.to)) this.parent.set(e.to, e.from);
    }
    this.cluster = new Map();
    const clusterOf = (id, depth = 0) => {
      if (this.cluster.has(id)) return this.cluster.get(id);
      const n = wanted.get(id); let c = null;
      if (n.kind === "system") c = id;
      else if (n.kind !== "vehicle" && n.kind !== "brand" && n.kind !== "provider" && depth < 8 && this.parent.has(id)) c = clusterOf(this.parent.get(id), depth + 1);
      this.cluster.set(id, c); return c;
    };
    for (const n of nodes) clusterOf(n.id);
    // new nodes: seeded in a fan around their parent (or neighbour), facing away from the middle of the picture
    const systems = nodes.filter((n) => n.kind === "system").sort((a, b) => (a.id < b.id ? -1 : 1));
    const cx = this.byId.get("veh")?.x ?? 0, cy = this.byId.get("veh")?.y ?? 0;
    const fan = new Map();
    for (const n of added) {
      let x = 0, y = 0, ok = false;
      if (n.kind === "vehicle") { x = 0; y = 0; ok = true; }
      else if (n.kind === "system") {
        const k = systems.findIndex((s) => s.id === n.id), a = (2 * Math.PI * k) / Math.max(1, systems.length) - Math.PI / 2;
        x = 170 * this.spacing * Math.cos(a); y = 170 * this.spacing * Math.sin(a); ok = true;
      } else {
        const par = this.parent.get(n.id);
        let anchor = par && this.byId.get(par) ? par : null;
        if (!anchor) anchor = (this.adj.get(n.id) || []).find((id) => this.byId.has(id)) ?? null;
        if (anchor) {
          const p = this.byId.get(anchor);
          const key = anchor; if (!fan.has(key)) fan.set(key, []); fan.get(key).push(n.id);
          const sibs = added.filter((m) => (this.parent.get(m.id) === anchor) || (!this.parent.get(m.id) && (this.adj.get(m.id) || []).find((id) => this.byId.has(id)) === anchor));
          const i = sibs.findIndex((m) => m.id === n.id), m = sibs.length;
          const base = Math.atan2(p.y - cy, p.x - cx) || -Math.PI / 2, arc = Math.min(2.6, 0.55 * m);
          const a = m === 1 ? base + (rand(hash(n.id)) - 0.5) * 0.4 : base + (i - (m - 1) / 2) * (arc / (m - 1));
          const rest = (REST.record) * this.spacing, rad = rest * (0.8 + 0.04 * Math.min(m, 12));
          x = p.x + rad * Math.cos(a); y = p.y + rad * Math.sin(a); ok = true;
        }
      }
      if (!ok) { const a = rand(hash(n.id)) * 2 * Math.PI; x = 60 * Math.cos(a); y = 60 * Math.sin(a); }
      const node = { id: n.id, kind: n.kind, x, y, vx: 0, vy: 0, r: NODE_R[n.kind] ?? 7, heat: 1, pad: 0, pinned: false, anchor: n.kind === "vehicle", fx: n.kind === "vehicle" ? 0 : null, fy: n.kind === "vehicle" ? 0 : null };
      this.nodes.push(node); this.byId.set(n.id, node);
    }
    for (const n of this.nodes) n.kind = wanted.get(n.id).kind;
    this.edges = edges.filter((e) => wanted.has(e.from) && wanted.has(e.to)).map((e) => ({ a: this.byId.get(e.from), b: this.byId.get(e.to), type: e.type, rest: (REST[e.type] ?? 60) * this.spacing }));
    // personal space: an opened node asks for room that grows with what it holds; a system with its whole cluster
    const members = new Map();
    for (const [id, c] of this.cluster) if (c && id !== c) members.set(c, (members.get(c) || 0) + 1);
    const kids = new Map(); for (const e of this.edges) if (DOWN.has(e.type)) kids.set(e.a.id, (kids.get(e.a.id) || 0) + 1);
    for (const nd of this.nodes) {
      nd.pad = nd.kind === "system" ? 6 + 5 * Math.sqrt(members.get(nd.id) || 0) : nd.kind === "component" ? 3.2 * Math.sqrt(kids.get(nd.id) || 0) : 0;
    }
    this.members = members;
    // warmth: what changed and what is near it moves; far clusters are almost frozen
    if (!had.size && !removed) { for (const n of this.nodes) n.heat = 1; this.alpha = 1; }
    else if (added.length || removed || opts.reheatAll) {
      if (opts.reheatAll) { for (const n of this.nodes) { n.heat = 1; n.pinned = false; if (!n.anchor) { n.fx = null; n.fy = null; } } this.alpha = 1; }
      else this.warmAround(opts.focus ?? (added.length ? this.parent.get(added[0].id) ?? added[0].id : null), added.length ? 1 : 0.55);
      for (const n of added) { const nd = this.byId.get(n.id); nd.heat = 1; }
    }
  }

  /** Warm the neighbourhood of a node by distance: 1 hop and the node's own cluster fully, then less; the rest of the graph barely moves. */
  warmAround(focusId, alpha) {
    const dist = new Map(); const q = [];
    if (focusId && this.byId.has(focusId)) { dist.set(focusId, 0); q.push(focusId); }
    for (let i = 0; i < q.length; i++) for (const m of this.adj.get(q[i]) || []) if (!dist.has(m)) { dist.set(m, dist.get(q[i]) + 1); q.push(m); }
    const fc = focusId ? this.cluster.get(focusId) : null;
    for (const n of this.nodes) {
      const d = dist.get(n.id); let h = d === undefined ? 0.06 : d <= 1 ? 1 : d === 2 ? 0.6 : d === 3 ? 0.35 : 0.1;
      if (fc && this.cluster.get(n.id) === fc) h = Math.max(h, 0.6);
      if (n.kind === "system") h = Math.max(h, 0.3);          // the ring of systems can open up to make room
      n.heat = Math.max(n.heat * 0.5, h);
    }
    this.alpha = Math.max(this.alpha, alpha);
  }

  /** Put a node where the user dragged it and keep it there; its neighbours ease around it. */
  pinNode(id, x, y) {
    const n = this.byId.get(id); if (!n) return;
    n.x = x; n.y = y; n.fx = x; n.fy = y; n.vx = 0; n.vy = 0; n.pinned = true;
    this.warmAround(id, 0.3);
  }
  unpinAll() { for (const n of this.nodes) { n.pinned = false; if (!n.anchor) { n.fx = null; n.fy = null; } } }
  get pinnedCount() { return this.nodes.filter((n) => n.pinned).length; }

  /** One step.  Returns true while the picture is still moving. */
  tick() {
    if (this.settled) return false;
    const N = this.nodes, a = this.alpha, sp = this.spacing, n = N.length;
    const ax = new Float64Array(n), ay = new Float64Array(n);
    const idx = new Map(N.map((nd, i) => [nd.id, i]));
    // repulsion: everything pushes everything, harder for big or opened nodes; pairs that are both nearly frozen are skipped
    for (let i = 0; i < n; i++) {
      const A = N[i];
      for (let j = i + 1; j < n; j++) {
        const B = N[j];
        if (A.heat < 0.12 && B.heat < 0.12) continue;
        let dx = A.x - B.x, dy = A.y - B.y, d2 = dx * dx + dy * dy;
        if (d2 > 90000) continue;                     // too far apart to matter (300 units)
        if (d2 < 0.01) { dx = rand(i * 7919 + j) - 0.5; dy = rand(j * 104729 + i) - 0.5; d2 = dx * dx + dy * dy + 0.01; }
        const d = Math.sqrt(d2), f = Math.min(6 * sp, (130 * sp * sp * (A.r + B.r + A.pad + B.pad)) / d2) * a;
        const fx = (dx / d) * f, fy = (dy / d) * f;
        ax[i] += fx * A.heat; ay[i] += fy * A.heat; ax[j] -= fx * B.heat; ay[j] -= fy * B.heat;
      }
    }
    // springs along the lines
    for (const e of this.edges) {
      const i = idx.get(e.a.id), j = idx.get(e.b.id), dx = e.b.x - e.a.x, dy = e.b.y - e.a.y, d = Math.sqrt(dx * dx + dy * dy) || 0.001, f = 0.07 * (d - e.rest) * a;
      ax[i] += (dx / d) * f * e.a.heat; ay[i] += (dy / d) * f * e.a.heat; ax[j] -= (dx / d) * f * e.b.heat; ay[j] -= (dy / d) * f * e.b.heat;
    }
    // clusters: members are drawn to their system and held inside a radius that grows with the cluster
    for (let i = 0; i < n; i++) {
      const A = N[i], c = this.cluster.get(A.id);
      if (c && c !== A.id) {
        const S = this.byId.get(c), dx = S.x - A.x, dy = S.y - A.y, d = Math.sqrt(dx * dx + dy * dy) || 0.001, maxR = (70 + 24 * Math.sqrt(this.members.get(c) || 1)) * sp;
        const f = (0.012 * d + (d > maxR ? 0.06 * (d - maxR) : 0)) * a;
        ax[i] += (dx / d) * f * A.heat; ay[i] += (dy / d) * f * A.heat;
      }
      ax[i] -= A.x * 0.003 * a * A.heat; ay[i] -= A.y * 0.003 * a * A.heat;
    }
    // move
    let moved = 0;
    for (let i = 0; i < n; i++) {
      const A = N[i];
      if (A.fx !== null) { A.x = A.fx; A.y = A.fy; A.vx = 0; A.vy = 0; continue; }
      A.vx = (A.vx + ax[i]) * 0.82; A.vy = (A.vy + ay[i]) * 0.82;
      A.x += A.vx; A.y += A.vy; moved = Math.max(moved, Math.abs(A.vx) + Math.abs(A.vy));
      A.heat = Math.max(0.05, A.heat * 0.992);
    }
    this.collide();
    this.alpha *= 1 - DECAY; this.ticks++;
    if (moved < 0.015 && this.alpha < 0.35) this.alpha = 0;     // nothing is moving any more: settled
    return !this.settled;
  }

  /** Run until settled (or a step limit): used for the first picture so it appears already arranged. */
  settle(limit = 400) { let i = 0; while (this.tick() && i++ < limit) { /* keep stepping */ } return i; }

  /** Nodes never overlap: a spatial grid finds close pairs; the node that is warmer (freer to move) gives way more. */
  collide() {
    const N = this.nodes, cell = 44, grid = new Map();
    for (let i = 0; i < N.length; i++) { const k = Math.floor(N[i].x / cell) + "," + Math.floor(N[i].y / cell); (grid.get(k) || grid.set(k, []).get(k)).push(i); }
    for (let pass = 0; pass < 3; pass++) {
      let any = false;
      for (let i = 0; i < N.length; i++) {
        const A = N[i], gx = Math.floor(A.x / cell), gy = Math.floor(A.y / cell);
        for (let ox = -1; ox <= 1; ox++) for (let oy = -1; oy <= 1; oy++) for (const j of grid.get((gx + ox) + "," + (gy + oy)) || []) {
          if (j <= i) continue;
          const B = N[j], dx = A.x - B.x, dy = A.y - B.y, d = Math.sqrt(dx * dx + dy * dy), min = A.r + B.r + 5;
          if (d >= min) continue;
          const ux = d > 0.001 ? dx / d : 1, uy = d > 0.001 ? dy / d : 0, push = min - d + 0.01;
          const wa = A.fx !== null ? 0 : A.heat + 0.1, wb = B.fx !== null ? 0 : B.heat + 0.1, w = wa + wb || 1;
          A.x += ux * push * (wa / w); A.y += uy * push * (wa / w); B.x -= ux * push * (wb / w); B.y -= uy * push * (wb / w); any = true;
        }
      }
      if (!any) break;
    }
  }

  bounds() {
    if (!this.nodes.length) return { minX: -1, minY: -1, maxX: 1, maxY: 1 };
    let minX = Infinity, minY = Infinity, maxX = -Infinity, maxY = -Infinity;
    for (const n of this.nodes) { minX = Math.min(minX, n.x - n.r); maxX = Math.max(maxX, n.x + n.r); minY = Math.min(minY, n.y - n.r); maxY = Math.max(maxY, n.y + n.r); }
    return { minX, minY, maxX, maxY };
  }
}
