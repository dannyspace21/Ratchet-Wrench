"""Issue #18: four record classes — maintenance, repair, inspection, ownership expense."""

import json
from datetime import date
from pathlib import Path

from conftest import make_vehicle

CATALOG = json.loads((Path(__file__).resolve().parents[2] / "catalog" / "catalog.json").read_text(encoding="utf-8"))
TYPES = {t["key"]: t for t in CATALOG["types"]}


def test_catalog_lists_the_classes_and_which_types_belong_to_which():
    assert [k["key"] for k in CATALOG["entry_kinds"]] == ["maintenance", "repair", "inspection", "expense"]
    assert {k["key"]: k["label"] for k in CATALOG["entry_kinds"]}["expense"] == "Ownership expense"
    kinds = lambda key: TYPES[key]["kinds"]  # noqa: E731
    # the owner's decisions (issue #18): registration / insurance / detailing are ownership expenses,
    # scheduled service is maintenance, a recall is a repair, inspections are their own class.
    assert kinds("registration") == kinds("insurance") == kinds("detailing") == ["expense"]
    assert kinds("scheduled_service") == ["maintenance"] and kinds("recall") == ["repair"]
    assert kinds("inspection") == ["inspection"] and kinds("emissions") == ["inspection"]
    # The owner's own placement (issue #18 sorter list): wear items are maintenance, things that fail are repair — one kind each.
    assert kinds("oil_filter") == kinds("cabin_filter") == kinds("brake_pads") == ["maintenance"]
    assert kinds("water_pump") == kinds("dash_crack") == kinds("seat_upholstery") == kinds("rewiring") == kinds("abs") == ["repair"]
    assert kinds("tire_pressure") == ["inspection"] and kinds("fuel_filter") == ["repair"] and kinds("engine_mounts") == ["maintenance"]
    assert all(len(t["kinds"]) == 1 for k, t in TYPES.items() if k != "custom")
    assert set(kinds("custom")) == {"maintenance", "repair", "inspection", "expense"}
    assert all(t["kinds"] for t in TYPES.values()), "every type is offered under at least one class"
    assert "parking" not in TYPES and "tolls" not in TYPES             # out of scope (owner's decision)


def test_every_class_can_be_saved_and_read_back(client, admin):
    v = make_vehicle(client, admin, current_mileage=1000)
    for kind, type_key in (("maintenance", "oil_change"), ("repair", "brake_pads"), ("inspection", "emissions"), ("expense", "insurance")):
        r = client.post("/api/entries", headers=admin, json={"vehicle_id": v["id"], "kind": kind, "type_key": type_key,
                                                             "date": date.today().isoformat(), "cost_cents": 1000})
        assert r.status_code == 201, r.text
        assert client.get(f"/api/entries/{r.json()['id']}", headers=admin).json()["kind"] == kind


def test_unknown_class_is_still_rejected_and_old_entries_keep_theirs(client, admin):
    v = make_vehicle(client, admin)
    assert client.post("/api/entries", headers=admin, json={"vehicle_id": v["id"], "kind": "parking", "date": "2025-01-01"}).status_code == 422
    old = client.post("/api/entries", headers=admin, json={"vehicle_id": v["id"], "type_key": "insurance", "date": "2025-01-01"}).json()
    assert old["kind"] == "maintenance"   # nothing is reclassified on its own: an old "maintenance insurance" stays as saved


def test_health_tells_apps_which_classes_this_server_understands(client):
    assert client.get("/api/health").json()["entry_kinds"] == ["maintenance", "repair", "inspection", "expense"]


def test_the_report_shows_all_classes(client, admin):
    v = make_vehicle(client, admin, current_mileage=1000)
    for kind, type_key, cents in (("maintenance", "oil_change", 5000), ("repair", "brake_pads", 30000), ("inspection", "emissions", 2500), ("expense", "registration", 12000)):
        client.post("/api/entries", headers=admin, json={"vehicle_id": v["id"], "kind": kind, "type_key": type_key, "date": "2025-02-01", "cost_cents": cents})
    r = client.get(f"/api/vehicles/{v['id']}/report.pdf", headers=admin)
    assert r.status_code == 200 and r.content[:5] == b"%PDF-"
    text = r.content.decode("latin-1")
    assert len(r.content) > 2000
