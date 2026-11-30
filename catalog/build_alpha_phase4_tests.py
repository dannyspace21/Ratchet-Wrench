#!/usr/bin/env python3
"""
build_alpha_phase4_tests.py — writes catalog/alpha_phase4_tests.json, the hand-checked cases for Alpha Metrics phase 4 (issue #16):
the vehicle knowledge graph's DATA (its nodes and lines).  The picture's layout is checked by properties, not by this file.

This is the INDEPENDENT REFERENCE, written from the rules in docs/PROPOSAL-16-ALPHA-METRICS.md (section 5); it shares no code with
web/js/alpha/calc4.js or AlphaCalc4.kt, which must give exactly these answers.  It reuses the phase 3 reference's parts view (the same
levels of certainty), because the graph is built on top of it.

Rules (every line comes from a stored field; nothing is guessed):
  * vehicle -> system -> component: "contains".  A component is the same as in phases 2 and 3.
  * component -> record: "serviced by" / "repaired by" / "inspected by" / "recorded as expense" from the record's kind, and "replaced" ONLY
    when that record has an installed part (a record alone can't prove a replacement).
  * record -> installed part: "installed".  part -> brand: "made by" (brands merged by spelling, as on the Parts section).
  * vehicle -> provider: "work done at" (so a shop is reachable from the first layer and opens ALL the work it did).
  * record -> provider: "done by".  The shop name on the record (shops merged by spelling); DIY records go to "You (DIY)"; a shop record with
    no name goes to "Shop (name not entered)".
  * component -> saved part number / spec: dashed "compatible (not verified)" / "spec (not verified)" lines.  Never "installed".
  * Size guard: more than 300 nodes -> only vehicle, systems, components and references are kept, and the guard says so.
"""
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import build_alpha_phase3_tests as p3  # noqa: E402  (the phase 3 reference: filters, parts view, fixtures)

LIMIT = 300
RANK = {"vehicle": 0, "system": 1, "component": 2, "record": 3, "part": 4, "brand": 5, "provider": 6, "ref": 7}
VERB = {"maintenance": "serviced by", "repair": "repaired by", "inspection": "inspected by", "expense": "recorded as expense"}


def norm_key(s):
    return "".join(ch for ch in (s or "").lower() if ch.isascii() and ch.isalnum())


def pick_name(spellings):
    """spellings: {spelling: (count, (date, id))}.  Mixed capitals, then ALL CAPS, then other; most used; newest record then larger id."""
    def style(sp):
        up, lo = any(ch.isupper() for ch in sp), any(ch.islower() for ch in sp)
        return 2 if up and lo else 1 if up else 0
    return max(spellings.items(), key=lambda kv: (style(kv[0]), kv[1][0], kv[1][1]))[0]


def merged(items):
    """items: [(raw_spelling, (date, id))] -> {key: (name, variants)} for non-empty keys."""
    groups = {}
    for raw, newest in items:
        k = norm_key(raw)
        if not k:
            continue
        sp = raw.strip()
        g = groups.setdefault(k, {})
        c, nw = g.get(sp, (0, ("", "")))
        g[sp] = (c + 1, max(nw, newest))
    out = {}
    for k, g in groups.items():
        best = pick_name(g)
        out[k] = (best, sorted(x for x in g if x != best))
    return out


def graph(lst, view, vehicle_label):
    rows = view["rows"]
    nodes, edges = {}, []

    def add(n):
        nodes[n["id"]] = n

    add({"id": "veh", "kind": "vehicle", "label": vehicle_label})
    has_parts = {p["entryId"] for r in rows for p in r["installed"]}
    for r in rows:
        sid = "sys:" + r["system"]
        if sid not in nodes:
            add({"id": sid, "kind": "system", "label": r["system"]})
            edges.append({"from": "veh", "to": sid, "type": "contains", "verb": "contains", "dashed": False})
        cid = "cmp:" + r["key"]
        add({"id": cid, "kind": "component", "label": r["label"], "key": r["key"], "system": r["system"], "records": r["n"],
             "parts": len(r["installed"]), "level": r["level"]})
        edges.append({"from": sid, "to": cid, "type": "contains", "verb": "contains", "dashed": False})
    providers = merged([(e.get("shop_name") or "", (e["date"], e["id"])) for e in lst if e.get("performed_by") == "shop"])
    prov_count = {}
    for e in lst:
        if e.get("performed_by") == "shop":
            k = norm_key(e.get("shop_name")) or "unnamed"
            name = providers[k][0] if k in providers else "Shop (name not entered)"
            variants = providers[k][1] if k in providers else []
        else:
            k, name, variants = "you", "You (DIY)", []
        pid = "prov:" + k
        prov_count[pid] = prov_count.get(pid, 0) + 1
        if pid not in nodes:
            add({"id": pid, "kind": "provider", "label": name, "variants": variants, "records": 0})
            edges.append({"from": "veh", "to": pid, "type": "provider", "verb": "work done at", "dashed": False})
        rid = "rec:" + e["id"]
        add({"id": rid, "kind": "record", "label": p3.clabel_entry(e), "entryId": e["id"], "date": e["date"], "rkind": p3.kind_of(e),
             "mileage": e.get("mileage"), "cents": e.get("cost_cents"), "provider": pid})
        verb = "replaced" if e["id"] in has_parts else VERB[p3.kind_of(e)]
        edges.append({"from": "cmp:" + p3.ckey(e), "to": rid, "type": "record", "verb": verb, "dashed": False})
        edges.append({"from": rid, "to": pid, "type": "doneby", "verb": "done by", "dashed": False})
    for pid, n in prov_count.items():
        nodes[pid]["records"] = n
    # installed parts and brands
    parts = [p for r in rows for p in r["installed"]]
    brands = merged([(p["brand"], (p["date"], p["id"])) for p in parts])
    for p in parts:
        part_id = "part:" + p["id"]
        add({"id": part_id, "kind": "part", "label": (p["name"] or "").strip() or (p["partNumber"] or "").strip() or "Part", "partId": p["id"],
             "entryId": p["entryId"], "partNumber": p["partNumber"], "brand": p["brand"], "origin": p["origin"] if p["origin"] in ("oem", "aftermarket") else "unknown",
             "quantity": p["quantity"], "unitCents": p["unitCents"]})
        edges.append({"from": "rec:" + p["entryId"], "to": part_id, "type": "installed", "verb": "installed", "dashed": False})
        k = norm_key(p["brand"])
        if k:
            bid = "brand:" + k
            if bid not in nodes:
                add({"id": bid, "kind": "brand", "label": brands[k][0], "variants": brands[k][1]})
            edges.append({"from": part_id, "to": bid, "type": "madeby", "verb": "made by", "dashed": False})
    # compatible numbers and specs (never installed)
    for r in rows:
        for x in r["reference"]:
            rid = f"ref:{x['kind']}:{x['id']}"
            add({"id": rid, "kind": "ref", "label": x["value"] or x["label"], "refKind": x["kind"], "title": x["label"], "source": x["source"],
                 "matchesInstalled": x["matchesInstalled"]})
            edges.append({"from": "cmp:" + r["key"], "to": rid, "type": "ref", "verb": "compatible (not verified)" if x["kind"] == "saved" else "spec (not verified)", "dashed": True})
    total = len(nodes)
    guarded = total > LIMIT
    if guarded:
        drop = {i for i, n in nodes.items() if n["kind"] in ("record", "part", "brand", "provider")}
        nodes = {i: n for i, n in nodes.items() if i not in drop}
        edges = [e for e in edges if e["from"] not in drop and e["to"] not in drop]
    out_nodes = sorted(nodes.values(), key=lambda n: (RANK[n["kind"]], n["id"]))
    out_edges = sorted(edges, key=lambda e: (e["from"], e["to"], e["type"]))
    return {"nodes": out_nodes, "edges": out_edges, "guard": {"limit": LIMIT, "total": total, "applied": guarded}}


def bulk_entries(n):
    out = []
    for i in range(n):
        out.append(p3.e(f"b{i:03d}", f"2023-{(i % 12) + 1:02d}-{(i % 27) + 1:02d}", "oil_change", "maintenance", 30000 + i * 100, 5000 + i))
    return out


FIX = [dict(x) for x in p3.ENTRIES]
for x in FIX:
    if x["id"] == "e6":
        x["performed_by"], x["shop_name"] = "shop", "Corner Garage"
    elif x["id"] == "e9":
        x["performed_by"], x["shop_name"] = "shop", "corner garage"
    elif x["id"] == "e13":
        x["performed_by"], x["shop_name"] = "shop", "ACME Auto"
    elif x["id"] == "e3":
        x["performed_by"], x["shop_name"] = "shop", "  "
BULK = bulk_entries(320)

DEFAULT_KINDS = p3.DEFAULT_KINDS
CASES = [
    ("default filters, all time", {"range": "all", "kinds": DEFAULT_KINDS, "system": ""}, "fixture"),
    ("only the Brakes system", {"range": "all", "kinds": DEFAULT_KINDS, "system": "Brakes"}, "fixture"),
    ("repairs only", {"range": "all", "kinds": {"maintenance": False, "repair": True, "inspection": False, "expense": False}, "system": ""}, "fixture"),
    ("nothing matches (saved parts and specs still show)", {"range": "all", "kinds": {"maintenance": False, "repair": False, "inspection": False, "expense": False}, "system": ""}, "fixture"),
    ("320 records: over the size guard", {"range": "all", "kinds": DEFAULT_KINDS, "system": ""}, "bulk"),
]


def main():
    cases = []
    for name, f, src in CASES:
        entries = FIX if src == "fixture" else BULK
        lst = p3.filter_records(entries, f)
        view = p3.parts_view(lst, p3.ENTRY_PARTS if src == "fixture" else [], p3.SAVED if src == "fixture" else [], p3.SPECS if src == "fixture" else [], f["system"])
        cases.append({"name": name, "filter": f, "source": src, "expect": {"ids": sorted(x["id"] for x in lst), "graph": graph(lst, view, "Test Vehicle")}})
    doc = {"_comment": "Generated by catalog/build_alpha_phase4_tests.py (an independent reference). Do not edit by hand.",
           "today": p3.TODAY, "vehicle": "Test Vehicle", "entries": FIX, "bulk_entries": BULK, "entry_parts": p3.ENTRY_PARTS, "saved_parts": p3.SAVED, "specs": p3.SPECS, "cases": cases}
    out = HERE / "alpha_phase4_tests.json"
    out.write_text(json.dumps(doc, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"wrote {out} ({len(cases)} cases)")


if __name__ == "__main__":
    main()
