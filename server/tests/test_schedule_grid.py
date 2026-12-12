"""The Service Schedule's mileage grid and the reminders it adds near a milestone (issue #118)."""

import json
from pathlib import Path

from app.schedule_grid import NOTE, grid, remind_now, reminder_id

from conftest import make_vehicle

CASES = json.loads((Path(__file__).resolve().parents[2] / "catalog" / "schedule_grid_tests.json").read_text())["cases"]


def test_grid_matches_the_shared_cases():
    for c in CASES:
        g = grid(c["items"], c["unit"], c["mileage"])
        got = {**g, "hits": g["hits"], "remind": remind_now(g, c["unit"], c["mileage"])}
        assert got == c["expect"], c["name"]


def _schedule(client, admin, v):
    from app.models import ScheduleDoc
    from app.database import session_scope

    db = session_scope()
    doc = ScheduleDoc(owner_id=db.scalar(__import__("sqlalchemy").text("select id from users limit 1")), vehicle_id=v["id"],
                      title="Owner's Manual", doc_type="owners_manual", state="included", in_use=True)
    db.add(doc)
    db.commit()
    doc_id = doc.id
    db.close()
    items = [c for c in CASES if c["unit"] == "mi"][0]["items"]
    out = {}
    for n, it in enumerate(items):
        body = {"vehicle_id": v["id"], "doc_id": doc_id, "name": it["id"].title(), "rule": it["rule"], "review": "accepted", "sort": n}
        if it.get("type_key"):
            body["type_key"] = it["type_key"]
        r = client.post("/api/schedule_items", headers=admin, json=body)
        assert r.status_code == 201, r.text
        out[it["id"]] = r.json()["id"]
    return out


def test_services_due_at_the_next_milestone_go_to_reminders_3000_mi_before(client, admin):
    v = make_vehicle(client, admin, current_mileage=64000)
    ids = _schedule(client, admin, v)
    assert client.get(f"/api/reminders?vehicle_id={v['id']}", headers=admin).json() == []   # 3,500 mi away: not yet
    client.patch(f"/api/vehicles/{v['id']}", headers=admin, json={"current_mileage": 64800})
    rems = client.get(f"/api/reminders?vehicle_id={v['id']}", headers=admin).json()
    assert sorted(r["title"] for r in rems) == ["Filter", "Oil", "Rotate"]
    oil = next(r for r in rems if r["title"] == "Oil")
    assert oil["id"] == reminder_id(ids["oil"]) and oil["due"]["due_mileage"] == 67500 and oil["notes"].startswith(NOTE)
    # Deleted by the owner: never added again.
    client.delete(f"/api/reminders/{oil['id']}", headers=admin)
    client.patch(f"/api/vehicles/{v['id']}", headers=admin, json={"current_mileage": 64900})
    assert sorted(r["title"] for r in client.get(f"/api/reminders?vehicle_id={v['id']}", headers=admin).json()) == ["Filter", "Rotate"]


def test_an_existing_reminder_for_the_same_service_is_kept(client, admin):
    v = make_vehicle(client, admin, current_mileage=60000)
    client.post("/api/reminders", headers=admin, json={"vehicle_id": v["id"], "type_key": "oil_change", "title": "Oil change",
                                                        "interval_miles": 5000, "last_done_mileage": 60000})
    _schedule(client, admin, v)
    client.patch(f"/api/vehicles/{v['id']}", headers=admin, json={"current_mileage": 65000})
    titles = sorted(r["title"] for r in client.get(f"/api/reminders?vehicle_id={v['id']}", headers=admin).json())
    assert titles == ["Filter", "Oil change", "Rotate"]
