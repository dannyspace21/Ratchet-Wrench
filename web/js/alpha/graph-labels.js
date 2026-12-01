// alpha/graph-labels.js — where each node's name goes on the knowledge graph (issue #16).  Written once as a plain function so it can be tested
// at phone and desktop sizes; the phone has the same rules in AlphaGraphLabels.kt.
//
// Every node should be named.  Labels are placed in priority order (the selected node first, then its neighbours, vehicle, systems, shops,
// components, parts, records, the rest).  For each one the function tries, in order: the full name at full size, then smaller type
// (down to about 70%), then a shorter name; for each of those, eight spots around the bubble (below, above, right, left, then the four
// corners).  A spot is taken only if it is inside the frame and overlaps no bubble and no label already placed.  A node with no free spot at all
// stays unnamed (zoom in or select it) — except the selected node, which is always named.
//
// items: [{ id, x, y, r, kind, text, short, prio, force }] in SCREEN pixels; opts: { w, h, measure(text, size) -> width, base(kind) -> size }
// returns Map id -> { text, size, dx, dy, anchor } where (dx, dy) is the text anchor's offset from the node centre.

export const SIZE_STEPS = [1, 0.88, 0.78, 0.68];
const GAP = 3;

export function placeLabels(items, { w, h, measure, base }) {
  const boxes = [], owner = [];
  const hits = (b, self) => { for (let i = 0; i < boxes.length; i++) { if (owner[i] === self) continue; const q = boxes[i]; if (b[0] < q[2] && b[2] > q[0] && b[1] < q[3] && b[3] > q[1]) return true; } return false; };
  for (const it of items) { const r = it.r + 2; boxes.push([it.x - r, it.y - r, it.x + r, it.y + r]); owner.push(it.id); }
  const out = new Map();
  for (const it of [...items].sort((a, b) => a.prio - b.prio || (a.id < b.id ? -1 : 1))) {
    let chosen = null;
    search:
    for (const step of SIZE_STEPS) for (const text of [...new Set([it.text, it.short])]) {
      const fs = base(it.kind) * step, tw = measure(text, fs), th = fs * 1.2, r = it.r, c = r * 0.7;
      // [box left, box top, dx, dy, anchor]
      const spots = [
        [it.x - tw / 2, it.y + r + GAP, 0, r + GAP + fs * 0.95, "middle"], [it.x - tw / 2, it.y - r - GAP - th, 0, -r - GAP - fs * 0.25, "middle"],
        [it.x + r + GAP, it.y - th / 2, r + GAP, fs * 0.35, "start"], [it.x - r - GAP - tw, it.y - th / 2, -r - GAP, fs * 0.35, "end"],
        [it.x + c + GAP, it.y + c + GAP, c + GAP, c + GAP + fs * 0.95, "start"], [it.x - c - GAP - tw, it.y + c + GAP, -c - GAP, c + GAP + fs * 0.95, "end"],
        [it.x + c + GAP, it.y - c - GAP - th, c + GAP, -c - GAP - fs * 0.25, "start"], [it.x - c - GAP - tw, it.y - c - GAP - th, -c - GAP, -c - GAP - fs * 0.25, "end"]];
      for (const [l, t, dx, dy, anchor] of spots) {
        const box = [l, t, l + tw, t + th];
        if (box[0] < 0 || box[2] > w || box[1] < 0 || box[3] > h) continue;
        if (!it.force && hits(box, it.id)) continue;
        boxes.push(box); owner.push(null); chosen = { text, size: fs, dx, dy, anchor }; break search;
      }
    }
    if (!chosen && it.force) { const fs = base(it.kind); chosen = { text: it.text, size: fs, dx: 0, dy: it.r + GAP + fs * 0.95, anchor: "middle" }; }
    if (chosen) out.set(it.id, chosen);
  }
  return { spots: out, boxes, owner };
}
