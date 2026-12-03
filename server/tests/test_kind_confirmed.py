"""Issue #67: a record's category change reaches the server and wins, and "Keep as is" is saved with the record so every device agrees."""


def _entry(client, admin, **extra):
    v = client.post("/api/vehicles", json={"kind": "car", "make": "Lexus", "model": "RC"}, headers=admin).json()
    body = {"vehicle_id": v["id"], "type_key": "shocks_struts", "date": "2024-02-01", "kind": "maintenance"} | extra
    return v, client.post("/api/entries", json=body, headers=admin).json()


def test_a_category_change_from_the_phone_is_saved_and_wins_over_the_older_copy(client, admin):
    v, e = _entry(client, admin)
    assert e["kind"] == "maintenance" and e["kind_confirmed"] is False
    body = {"entries": [{"id": e["id"], "vehicle_id": v["id"], "kind": "repair", "updated_at": "2099-01-01T00:00:00Z"}]}
    r = client.post("/api/sync", json=body, headers=admin)
    assert r.status_code == 200, r.text
    assert client.get(f"/api/entries/{e['id']}", headers=admin).json()["kind"] == "repair"
    # an older copy (the phone edited it earlier than the server did) does not win
    old = {"entries": [{"id": e["id"], "vehicle_id": v["id"], "kind": "inspection", "updated_at": "2000-01-01T00:00:00Z"}]}
    client.post("/api/sync", json=old, headers=admin)
    assert client.get(f"/api/entries/{e['id']}", headers=admin).json()["kind"] == "repair"


def test_keep_as_is_is_saved_with_the_record_and_survives_other_edits(client, admin):
    v, e = _entry(client, admin, kind="repair")
    assert client.patch(f"/api/entries/{e['id']}", json={"kind_confirmed": True}, headers=admin).status_code == 200
    client.patch(f"/api/entries/{e['id']}", json={"notes": "new shocks"}, headers=admin)
    got = client.get(f"/api/entries/{e['id']}", headers=admin).json()
    assert got["kind_confirmed"] is True and got["kind"] == "repair"


def test_recall_lookup_accepts_every_realistic_model_name():
    from app.vin import _MAKE_RE
    for n in ["Lexus", "RC 350", "F-150 (Lightning)", "C/K 1500", "Série 3", "Ram 1500, Classic"]:
        assert _MAKE_RE.match(n), n
    assert not _MAKE_RE.match("") and not _MAKE_RE.match("a\nb") and not _MAKE_RE.match("x" * 61)
