// alpha/calc4.js — Alpha phase 4 (issue #16): the vehicle knowledge graph's DATA (its nodes and lines).  Pure functions, tested against
// catalog/alpha_phase4_tests.json (an independent Python reference); the phone (AlphaCalc4.kt) must give the same answers.  The picture's
// layout lives in graph-layout.js and is checked by properties.
//
// Every line comes from a stored field; nothing is guessed:
//   * vehicle -> system -> component: "contains".  A component is the same as in phases 2 and 3.
//   * component -> record: "serviced by" / "repaired by" / "inspected by" / "recorded as expense" from the record's kind, and "replaced" ONLY
//     when that record has an installed part (a record alone can't prove a replacement).
//   * record -> installed part: "installed".  part -> brand: "made by" (brands merged by spelling, as on the Parts section).
//   * vehicle -> provider: "work done at" (so a shop is reachable from the first layer and opens ALL the work it did).
//   * record -> provider: "done by": the shop name on the record (shops merged by spelling); DIY records go to "You (DIY)"; a shop record with
//     no name goes to "Shop (name not entered)".
//   * component -> saved part number / spec: dashed "compatible (not verified)" / "spec (not verified)" lines.  Never "installed".
//   * Size guard: more than 300 nodes -> only the vehicle, systems, components and references are kept, and the guard says so.
// Nothing here touches the Metrics tab.

import { componentKey, componentLabel } from "./calc2.js";
import { knownKind } from "../kinds.js";

export const GRAPH_LIMIT = 300;
const RANK = { vehicle: 0, system: 1, component: 2, record: 3, part: 4, brand: 5, provider: 6, ref: 7 };
const VERB = { maintenance: "serviced by", repair: "repaired by", inspection: "inspected by", expense: "recorded as expense" };
const compare = (a, b) => (a < b ? -1 : a > b ? 1 : 0);
const normKey = (s) => (s || "").toLowerCase().replace(/[^a-z0-9]/g, "");

/** Mixed capitals ("Toyota") beat ALL CAPS ("BMW") beat anything else; then the most used spelling; then the newest record, then the larger id. */
function pickName(spell) {
  const style = (sp) => { const up = [...sp].some((c) => c !== c.toLowerCase()), lo = [...sp].some((c) => c !== c.toUpperCase()); return up && lo ? 2 : up ? 1 : 0; };
  let best = null;
  for (const [sp, e] of spell) {
    const st = style(sp);
    if (!best || st > best.st || (st === best.st && (e.count > best.e.count || (e.count === best.e.count && (e.newest[0] > best.e.newest[0] || (e.newest[0] === best.e.newest[0] && e.newest[1] > best.e.newest[1])))))) best = { sp, e, st };
  }
  return best.sp;
}

/** items: [[rawSpelling, [date, id]]] -> Map(key -> {name, variants}) for non-empty keys. */
function merged(items) {
  const groups = new Map();
  for (const [raw, newest] of items) {
    const k = normKey(raw);
    if (!k) continue;
    const sp = raw.trim();
    if (!groups.has(k)) groups.set(k, new Map());
    const g = groups.get(k), e = g.get(sp) || { count: 0, newest: ["", ""] };
    e.count++;
    if (newest[0] > e.newest[0] || (newest[0] === e.newest[0] && newest[1] > e.newest[1])) e.newest = newest;
    g.set(sp, e);
  }
  const out = new Map();
  for (const [k, g] of groups) { const best = pickName(g); out.set(k, { name: best, variants: [...g.keys()].filter((x) => x !== best).sort(compare) }); }
  return out;
}

/** list = the records in view; view = partsView(...) of the same records; returns {nodes, edges, guard}. */
export function buildGraph(list, view, vehicleLabel, catalog) {
  const nodes = new Map(), edges = [];
  const add = (n) => nodes.set(n.id, n);
  const edge = (from, to, type, verb, dashed = false) => edges.push({ from, to, type, verb, dashed });
  add({ id: "veh", kind: "vehicle", label: vehicleLabel });
  const hasParts = new Set(view.rows.flatMap((r) => r.installed.map((p) => p.entryId)));
  for (const r of view.rows) {
    const sid = "sys:" + r.system;
    if (!nodes.has(sid)) { add({ id: sid, kind: "system", label: r.system }); edge("veh", sid, "contains", "contains"); }
    const cid = "cmp:" + r.key;
    add({ id: cid, kind: "component", label: r.label, key: r.key, system: r.system, records: r.n, parts: r.installed.length, level: r.level });
    edge(sid, cid, "contains", "contains");
  }
  const providers = merged(list.filter((e) => e.performed_by === "shop").map((e) => [e.shop_name || "", [e.date, e.id]]));
  const provCount = new Map();
  for (const e of list) {
    let k, name, variants;
    if (e.performed_by === "shop") {
      k = normKey(e.shop_name) || "unnamed";
      const p = providers.get(k);
      name = p ? p.name : "Shop (name not entered)"; variants = p ? p.variants : [];
    } else { k = "you"; name = "You (DIY)"; variants = []; }
    const pid = "prov:" + k;
    provCount.set(pid, (provCount.get(pid) || 0) + 1);
    if (!nodes.has(pid)) { add({ id: pid, kind: "provider", label: name, variants, records: 0 }); edge("veh", pid, "provider", "work done at"); }
    const rid = "rec:" + e.id;
    add({ id: rid, kind: "record", label: componentLabel(e, catalog), entryId: e.id, date: e.date, rkind: knownKind(e.kind), mileage: e.mileage ?? null, cents: e.cost_cents ?? null, provider: pid });
    edge("cmp:" + componentKey(e), rid, "record", hasParts.has(e.id) ? "replaced" : VERB[knownKind(e.kind)]);
    edge(rid, pid, "doneby", "done by");
  }
  for (const [pid, n] of provCount) nodes.get(pid).records = n;
  const parts = view.rows.flatMap((r) => r.installed);
  const brands = merged(parts.map((p) => [p.brand, [p.date, p.id]]));
  for (const p of parts) {
    const partId = "part:" + p.id;
    add({ id: partId, kind: "part", label: (p.name || "").trim() || (p.partNumber || "").trim() || "Part", partId: p.id, entryId: p.entryId, partNumber: p.partNumber, brand: p.brand,
      origin: p.origin === "oem" || p.origin === "aftermarket" ? p.origin : "unknown", quantity: p.quantity, unitCents: p.unitCents });
    edge("rec:" + p.entryId, partId, "installed", "installed");
    const k = normKey(p.brand);
    if (k) {
      const bid = "brand:" + k;
      if (!nodes.has(bid)) add({ id: bid, kind: "brand", label: brands.get(k).name, variants: brands.get(k).variants });
      edge(partId, bid, "madeby", "made by");
    }
  }
  for (const r of view.rows) {
    for (const x of r.reference) {
      const rid = `ref:${x.kind}:${x.id}`;
      add({ id: rid, kind: "ref", label: x.value || x.label, refKind: x.kind, title: x.label, source: x.source, matchesInstalled: x.matchesInstalled });
      edge("cmp:" + r.key, rid, "ref", x.kind === "saved" ? "compatible (not verified)" : "spec (not verified)", true);
    }
  }
  const total = nodes.size, guarded = total > GRAPH_LIMIT;
  let keep = [...nodes.values()], keepEdges = edges;
  if (guarded) {
    const drop = new Set(keep.filter((n) => ["record", "part", "brand", "provider"].includes(n.kind)).map((n) => n.id));
    keep = keep.filter((n) => !drop.has(n.id));
    keepEdges = edges.filter((e) => !drop.has(e.from) && !drop.has(e.to));
  }
  keep.sort((a, b) => RANK[a.kind] - RANK[b.kind] || compare(a.id, b.id));
  keepEdges = keepEdges.slice().sort((a, b) => compare(a.from, b.from) || compare(a.to, b.to) || compare(a.type, b.type));
  return { nodes: keep, edges: keepEdges, guard: { limit: GRAPH_LIMIT, total, applied: guarded } };
}
