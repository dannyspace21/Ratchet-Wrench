// frodo-graph.js — Frodo's knowledge graph: Sauron's graph plus what Pulse knows (phone: FrodoGraph.extend; change both).  The readings stay in
// the saved history; the graph gets what they mean for a part (health.js), what changed after a service, and the trouble codes.
import { isOpen, relatedComponents } from "./pulse.js";
import { healthPoints, healthNow, healthChanges, healthText, healthRange, WINDOW_DAYS } from "./health.js";

/** The start of a record's day, in the browser's time zone. */
const localDay = (iso) => { const [y, m, d] = String(iso).split("-").map(Number); const t = new Date(y, m - 1, d).getTime(); return Number.isFinite(t) ? t : null; };

/** part(key) → { label, system } of a catalog type with no record yet, or null to leave it out. */
export function extendGraph(g, codes, snapshots, distanceUnit, part = () => null, dayStart = localDay) {
  const live = (codes || []).filter((c) => !c.deleted_at), points = healthPoints(snapshots), now = healthNow(points);
  if (!live.length && !now.length) return g;
  const nodes = [...g.nodes], edges = [...g.edges], ids = new Set(g.nodes.map((n) => n.id)), byId = new Map(g.nodes.map((n) => [n.id, n]));
  const edge = (from, to, type, verb, dashed) => edges.push({ from, to, type, verb, dashed });
  for (const h of now) {
    let key = h.rule.parts.find((k) => ids.has(`cmp:${k}`));
    if (!key) {
      const k = h.rule.parts[0], p = h.healthy ? null : part(k);
      if (!p) continue;
      const sid = `sys:${p.system}`;
      if (!ids.has(sid)) { ids.add(sid); nodes.push({ id: sid, kind: "system", label: p.system }); edge("veh", sid, "contains", "contains", false); }
      ids.add(`cmp:${k}`); nodes.push({ id: `cmp:${k}`, kind: "component", label: p.label, key: k, system: p.system, records: 0, parts: 0 });
      edge(sid, `cmp:${k}`, "contains", "contains", false);
      key = k;
    }
    const id = `ref:sign:${h.rule.key}`;
    nodes.push({ id, kind: "ref", label: `${h.rule.label} ${healthText(h.rule, h.value, distanceUnit)}`, refKind: h.healthy ? "sign" : "watch", key: h.rule.label,
      title: healthRange(h.rule, distanceUnit), source: `Read by Pulse · newest ${WINDOW_DAYS} days, ${h.count} readings` });
    edge(`cmp:${key}`, id, "ref", h.healthy ? "health sign" : "health sign to watch", true);
    const services = g.edges.filter((e) => e.from === `cmp:${key}` && e.type === "record").map((e) => [e.to, dayStart(byId.get(e.to)?.date)]).filter((s) => s[1] !== null);
    for (const [rec, l] of Object.entries(healthChanges(key, services, points))) {
      const c = l.find((x) => x.rule.key === h.rule.key);
      if (c) edge(rec, id, "change", `${healthText(c.rule, c.before, distanceUnit)} before, ${healthText(c.rule, c.after, distanceUnit)} after`, true);
    }
  }
  if (live.length) {
    nodes.push({ id: "sys:Diagnostics", kind: "system", label: "Diagnostics (Pulse)" });
    edge("veh", "sys:Diagnostics", "contains", "contains", false);
    nodes.push({ id: "cmp:obd_codes", kind: "component", label: "Trouble codes", key: "obd_codes", system: "Diagnostics (Pulse)", records: 0, parts: 0 });
    edge("sys:Diagnostics", "cmp:obd_codes", "contains", "contains", false);
    const by = {};
    for (const c of live) (by[c.code] ||= []).push(c);
    for (const [code, list] of Object.entries(by)) {
      const newest = list.reduce((a, b) => (b.first_seen > a.first_seen ? b : a));
      const state = list.some(isOpen) ? "open" : "cleared";
      const id = `ref:dtc:${code}`;
      nodes.push({ id, kind: "ref", label: code, refKind: "dtc", title: (newest.description || "") + (list.length > 1 ? ` · seen ${list.length} times` : ""), source: `Read by Pulse · ${state}` });
      edge("cmp:obd_codes", id, "ref", state === "open" ? "open code" : "cleared code", true);
      for (const k of relatedComponents(code)) if (ids.has(`cmp:${k}`)) edge(`cmp:${k}`, id, "ref", "may relate to (not verified)", true);
    }
  }
  return { ...g, nodes, edges };
}
