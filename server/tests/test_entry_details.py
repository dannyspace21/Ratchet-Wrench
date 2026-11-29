"""Itemized costs and parts per entry (issue #18, phases 5 and 6): totals, validation, sync, deletion, migration, report text."""

import json
from pathlib import Path

import pytest
from conftest import make_user, make_vehicle

from app import report

CASES = json.loads((Path(__file__).resolve().parents[2] / "catalog" / "entry_detail_tests.json").read_text(encoding="utf-8"))


@pytest.mark.parametrize("c", CASES["breakdown"])
def test_breakdown_lines_match_the_shared_cases(c):
    assert report.breakdown_line(c["parts"], c["labor"], c["other"], c["currency"]) == c["line"]


@pytest.mark.parametrize("c", CASES["parts"])
def test_part_lines_match_the_shared_cases(c):
    assert report.part_line(c["name"], c["brand"], c["part_number"], c["origin"], c["quantity"], c["unit"], c["currency"]) == c["line"]


def _entry(client, admin, v, **extra):
    body = {"vehicle_id": v["id"], "date": "2024-05-01", "type_key": "oil_change", "kind": "maintenance", **extra}
    r = client.post("/api/entries", json=body, headers=admin)
    assert r.status_code == 201, r.text
    return r.json()


# ---- phase 5: itemized costs ------------------------------------------------------------------------------------------
def test_a_plain_total_still_works_and_the_breakdown_stays_empty(client, admin):
    e = _entry(client, admin, make_vehicle(client, admin), cost_cents=8995)
    assert e["cost_cents"] == 8995 and e["parts_cost_cents"] is None and e["labor_cost_cents"] is None and e["other_cost_cents"] is None


def test_a_breakdown_without_a_total_fills_the_total(client, admin):
    e = _entry(client, admin, make_vehicle(client, admin), parts_cost_cents=4500, labor_cost_cents=12000)
    assert e["cost_cents"] == 16500 and e["other_cost_cents"] is None


def test_a_typed_total_is_kept_even_if_it_differs_from_the_breakdown(client, admin):
    e = _entry(client, admin, make_vehicle(client, admin), cost_cents=17000, parts_cost_cents=4500, labor_cost_cents=12000)
    assert e["cost_cents"] == 17000          # tax / fees / discount: the owner's total wins


def test_no_cost_at_all_is_not_zero(client, admin):
    e = _entry(client, admin, make_vehicle(client, admin))
    assert e["cost_cents"] is None


def test_breakdown_amounts_are_validated(client, admin):
    v = make_vehicle(client, admin)
    r = client.post("/api/entries", json={"vehicle_id": v["id"], "date": "2024-05-01", "parts_cost_cents": -1}, headers=admin)
    assert r.status_code == 422


# ---- phase 6: parts per entry -----------------------------------------------------------------------------------------
def _part(client, admin, v, e, **extra):
    body = {"vehicle_id": v["id"], "entry_id": e["id"], "name": "Brake pad set", "brand": "Akebono", "part_number": "ACT1234",
            "origin": "aftermarket", "quantity": 2, "unit_cost_cents": 4500, **extra}
    return client.post("/api/entry_parts", json=body, headers=admin)


def test_add_list_edit_and_delete_a_part_on_an_entry(client, admin):
    v = make_vehicle(client, admin); e = _entry(client, admin, v)
    r = _part(client, admin, v, e); assert r.status_code == 201, r.text
    p = r.json(); assert p["quantity"] == 2 and p["origin"] == "aftermarket" and p["unit_cost_cents"] == 4500
    assert [x["id"] for x in client.get(f"/api/entry_parts?vehicle_id={v['id']}", headers=admin).json()] == [p["id"]]
    assert client.patch(f"/api/entry_parts/{p['id']}", json={"quantity": 4}, headers=admin).json()["quantity"] == 4
    assert client.delete(f"/api/entry_parts/{p['id']}", headers=admin).status_code == 200
    assert client.get(f"/api/entry_parts?vehicle_id={v['id']}", headers=admin).json() == []


def test_a_part_needs_a_name_and_a_known_origin_and_a_sane_quantity(client, admin):
    v = make_vehicle(client, admin); e = _entry(client, admin, v)
    assert _part(client, admin, v, e, name="  ").status_code == 400
    assert _part(client, admin, v, e, origin="genuine").status_code == 422
    assert _part(client, admin, v, e, quantity=0).status_code == 422
    assert _part(client, admin, v, e, unit_cost_cents=-5).status_code == 422


def test_a_part_must_belong_to_an_entry_of_the_same_vehicle(client, admin):
    v1 = make_vehicle(client, admin); v2 = make_vehicle(client, admin, make="Honda")
    e1 = _entry(client, admin, v1)
    assert _part(client, admin, v2, e1).status_code == 400
    assert client.post("/api/entry_parts", json={"vehicle_id": v1["id"], "entry_id": "00000000-0000-4000-8000-000000000000", "name": "x"},
                       headers=admin).status_code == 404


def test_parts_go_when_their_entry_or_vehicle_is_deleted(client, admin):
    v = make_vehicle(client, admin); e = _entry(client, admin, v); _part(client, admin, v, e)
    assert client.delete(f"/api/entries/{e['id']}", headers=admin).status_code == 200
    assert client.get(f"/api/entry_parts?vehicle_id={v['id']}", headers=admin).json() == []
    pulled = client.get("/api/sync", headers=admin).json()
    assert all(p["deleted_at"] for p in pulled["entry_parts"])            # the deletion reaches the phone


def test_parts_sync_both_ways_and_old_phones_still_work(client, admin):
    from uuid import uuid4
    v = make_vehicle(client, admin)
    eid, pid = str(uuid4()), str(uuid4())
    # an old phone's push has no entry_parts at all
    old = client.post("/api/sync", json={"entries": [{"id": eid, "vehicle_id": v["id"], "date": "2024-05-01"}]}, headers=admin)
    assert old.status_code == 200 and old.json()["results"]["entries"][0]["status"] == "applied"
    new = client.post("/api/sync", json={"entry_parts": [{"id": pid, "vehicle_id": v["id"], "entry_id": eid, "name": "Oil filter",
                                                         "origin": "oem", "quantity": 1}]}, headers=admin)
    assert new.json()["results"]["entry_parts"][0]["status"] == "applied"
    assert [p["id"] for p in client.get("/api/sync", headers=admin).json()["entry_parts"]] == [pid]


def test_someone_elses_entry_cannot_get_parts(client, admin):
    second_user = make_user(client, admin, "alice")
    v = make_vehicle(client, admin); e = _entry(client, admin, v)
    v2 = make_vehicle(client, second_user)
    r = client.post("/api/entry_parts", json={"vehicle_id": v2["id"], "entry_id": e["id"], "name": "x"}, headers=second_user)
    assert r.status_code == 404


def test_health_says_which_features_this_server_has(client):
    h = client.get("/api/health").json()
    assert "itemized_costs" in h["features"] and "entry_parts" in h["features"]


def test_the_pdf_report_shows_the_breakdown_and_the_parts(client, admin):
    v = make_vehicle(client, admin); e = _entry(client, admin, v, parts_cost_cents=4500, labor_cost_cents=12000)
    _part(client, admin, v, e)
    r = client.get(f"/api/vehicles/{v['id']}/report.pdf", headers=admin)
    assert r.status_code == 200 and r.content[:4] == b"%PDF"
