"""A "55,000 mile service" record filled in from the vehicle's service schedule (2.5.3), in either order."""

import json
from pathlib import Path

from conftest import make_vehicle

READS = json.loads((Path(__file__).resolve().parents[2] / "catalog" / "schedule_reads.json").read_text(encoding="utf-8"))["docs"]


def _rc_schedule(client, admin, v):
    """The 2015 RC 350 guide's lines as read (catalog/schedule_reads.json), accepted."""
    from app.database import session_scope
    from app.models import ScheduleDoc

    db = session_scope()
    doc = ScheduleDoc(owner_id=db.scalar(__import__("sqlalchemy").text("select id from users limit 1")), vehicle_id=v["id"],
                      title="Warranty and Services Guide", doc_type="maintenance_guide", state="included", in_use=True)
    db.add(doc)
    db.commit()
    doc_id = doc.id
    db.close()
    for n, it in enumerate(READS["lexus_mms_15rc"]["items"]):
        body = {"vehicle_id": v["id"], "doc_id": doc_id, "name": it["name"], "action": it["action"], "rule": json.dumps(it["rule"]),
                "duty": it["duty"], "applies": it["applies"], "review": "accepted", "sort": n}
        if it["type_key"]:
            body["type_key"] = it["type_key"]
        r = client.post("/api/schedule_items", headers=admin, json=body)
        assert r.status_code == 201, r.text


def _service(client, admin, v):
    r = client.post("/api/entries", headers=admin, json={
        "vehicle_id": v["id"], "kind": "maintenance", "type_key": "scheduled_service", "date": "2019-08-19", "mileage": 56819,
        "description": "Vehicle serviced; Recommended maintenance performed; 55,000 mile service performed",
        "shop_name": "Lexus of Lehigh Valley", "performed_by": "shop", "source": "carfax"})
    assert r.status_code == 201, r.text
    return r.json()["id"]


def _check(client, admin, v, sid):
    entries = client.get(f"/api/entries?vehicle_id={v['id']}", headers=admin).json()
    svc = next(e for e in entries if e["id"] == sid)
    assert "Included in this service, from the service schedule (55,000 mi)" in svc["notes"]
    for line in ("Inspect and adjust all fluid levels", "Rotate tires", "Visually inspect brake pads, calipers and rotors",
                 "Inspect wiper blades", "Check installation of driver's floor mat", "Road-test vehicle"):
        assert f"• {line}" in svc["notes"], line
    assert "Inspect ball joints and dust covers" not in svc["notes"]   # a 15,000 mi line: not at 55,000
    assert "Replace engine oil" not in svc["notes"]                    # every 10,000 mi: not at 55,000
    assert "Tighten nuts and bolts on chassis" not in svc["notes"]     # dusty roads only
    own = {e["type_key"]: e for e in entries if e["id"] != sid}
    assert set(own) == {"tire_rotation", "brake_inspection"}
    assert all(e["date"] == "2019-08-19" and e["mileage"] == 56819 and e["shop_name"] == "Lexus of Lehigh Valley" for e in own.values())
    return entries


def test_service_filled_when_the_schedule_comes_after(client, admin):
    v = make_vehicle(client, admin)
    sid = _service(client, admin, v)
    assert "from the service schedule" not in client.get(f"/api/entries?vehicle_id={v['id']}", headers=admin).json()[0]["notes"]
    _rc_schedule(client, admin, v)
    first = _check(client, admin, v, sid)
    # Saving again changes nothing: filled once.
    _rc_schedule(client, admin, v)
    assert len(client.get(f"/api/entries?vehicle_id={v['id']}", headers=admin).json()) == len(first)


def test_service_filled_when_the_schedule_was_there_first(client, admin):
    v = make_vehicle(client, admin)
    _rc_schedule(client, admin, v)
    sid = _service(client, admin, v)
    _check(client, admin, v, sid)
