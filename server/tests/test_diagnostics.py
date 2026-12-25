"""Pulse data from the phone reaches the server (D142): trouble codes, clear events, readings."""

import uuid

from conftest import make_vehicle


def _uid():
    return str(uuid.uuid4())


def _push(client, headers, **kinds):
    return client.post("/api/sync", headers=headers, json=kinds)


def test_health_lists_diagnostics(client):
    assert "diagnostics" in client.get("/api/health").json()["features"]


def test_phone_pushes_codes_events_and_readings_and_pulls_them_back(client, admin):
    v = make_vehicle(client, admin)
    code = {
        "id": _uid(), "vehicle_id": v["id"], "code": "P0420", "status": "stored",
        "description": "Catalyst efficiency below threshold (bank 1)",
        "first_seen": "2026-12-01T10:00:00Z", "last_seen": "2026-12-02T10:00:00Z",
        "mileage": 42100, "freeze": "rpm=1850.0;coolant=88.0", "in_history": True,
    }
    event = {"id": _uid(), "vehicle_id": v["id"], "at": "2026-12-02T11:00:00Z", "kind": "cleared",
             "codes": "P0420,P0171", "mileage": 42110}
    snap = {"id": _uid(), "vehicle_id": v["id"], "at": "2026-12-02T11:05:00Z",
            "readings": "rpm=750.0;coolant=90.0;voltage=14.2"}
    r = _push(client, admin, diag_codes=[code], diag_events=[event], obd_snapshots=[snap])
    assert r.status_code == 200, r.text

    pulled = client.get("/api/sync", headers=admin).json()
    assert [c["code"] for c in pulled["diag_codes"]] == ["P0420"]
    assert pulled["diag_codes"][0]["freeze"] == "rpm=1850.0;coolant=88.0"
    assert pulled["diag_events"][0]["codes"] == "P0420,P0171"
    assert pulled["obd_snapshots"][0]["readings"].startswith("rpm=750.0")

    listed = client.get(f"/api/diag_codes?vehicle_id={v['id']}", headers=admin).json()
    assert len(listed) == 1 and listed[0]["mileage"] == 42100
    assert len(client.get(f"/api/obd_snapshots?vehicle_id={v['id']}", headers=admin).json()) == 1

    # The web can mark a code cleared-by-car on its own record (an ordinary edit) and the phone sees it.
    p = client.patch(f"/api/diag_codes/{code['id']}", headers=admin, json={"in_history": False})
    assert p.status_code == 200, p.text
    assert client.get("/api/sync", headers=admin).json()["diag_codes"][0]["in_history"] is False


def test_codes_cleared_outside_the_app_are_kept(client, admin):
    v = make_vehicle(client, admin)
    event = {"id": _uid(), "vehicle_id": v["id"], "at": "2026-12-02T11:00:00Z", "kind": "outside", "codes": "", "mileage": 42000}
    assert _push(client, admin, diag_events=[event]).status_code == 200
    assert client.get("/api/sync", headers=admin).json()["diag_events"][0]["kind"] == "outside"
    assert _push(client, admin, diag_events=[{**event, "id": _uid(), "kind": "other"}]).status_code == 422


def test_bad_codes_and_readings_are_refused(client, admin):
    v = make_vehicle(client, admin)
    bad_code = {"id": _uid(), "vehicle_id": v["id"], "code": "<b>P0420</b>", "status": "stored"}
    assert _push(client, admin, diag_codes=[bad_code]).status_code == 422
    bad_reading = {"id": _uid(), "vehicle_id": v["id"], "at": "2026-12-02T11:05:00Z",
                   "readings": "rpm=<script>"}
    assert _push(client, admin, obd_snapshots=[bad_reading]).status_code == 422
    bad_status = {"id": _uid(), "vehicle_id": v["id"], "code": "P0420", "status": "maybe"}
    assert _push(client, admin, diag_codes=[bad_status]).status_code == 422


def test_deleting_the_vehicle_removes_its_pulse_data(client, admin):
    v = make_vehicle(client, admin)
    cid, sid = _uid(), _uid()
    _push(client, admin,
          diag_codes=[{"id": cid, "vehicle_id": v["id"], "code": "P0171", "status": "pending"}],
          obd_snapshots=[{"id": sid, "vehicle_id": v["id"], "at": "2026-12-02T11:05:00Z", "readings": "rpm=700"}])
    assert client.delete(f"/api/vehicles/{v['id']}", headers=admin).status_code in (200, 204)
    pulled = client.get("/api/sync", headers=admin).json()
    assert [c["id"] for c in pulled["diag_codes"] if c["deleted_at"]] == [cid]
    assert [s["id"] for s in pulled["obd_snapshots"] if s["deleted_at"]] == [sid]
