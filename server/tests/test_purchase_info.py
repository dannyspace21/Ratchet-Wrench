"""Issue #17: purchase price / date / mileage / type on a vehicle. All optional; unknown is never zero; old vehicles keep working."""

import sqlite3
from pathlib import Path

from sqlalchemy import create_engine, text

from app.migrations import get_version, latest_version, upgrade


def test_a_vehicle_can_be_made_without_purchase_info_and_edited_later(client, admin):
    v = client.post("/api/vehicles", json={"kind": "car", "make": "Lexus", "model": "RC"}, headers=admin).json()
    assert v["purchase_price_cents"] is None and v["purchase_date"] is None and v["purchase_mileage"] is None and v["purchase_type"] == ""
    r = client.patch(f"/api/vehicles/{v['id']}", json={"purchase_price_cents": 2_150_000, "purchase_date": "2019-03-05",
                                                       "purchase_mileage": 41_000, "purchase_type": "used"}, headers=admin)
    assert r.status_code == 200, r.text
    got = client.get(f"/api/vehicles/{v['id']}", headers=admin).json()
    assert (got["purchase_price_cents"], got["purchase_date"], got["purchase_mileage"], got["purchase_type"]) == (2_150_000, "2019-03-05", 41_000, "used")


def test_editing_something_else_keeps_the_purchase_info(client, admin):
    v = client.post("/api/vehicles", json={"make": "Mazda", "purchase_price_cents": 1_000_000, "purchase_date": "2020-01-02", "purchase_type": "new"}, headers=admin).json()
    client.patch(f"/api/vehicles/{v['id']}", json={"nickname": "Zoom", "current_mileage": 5000}, headers=admin)
    got = client.get(f"/api/vehicles/{v['id']}", headers=admin).json()
    assert got["purchase_price_cents"] == 1_000_000 and got["purchase_date"] == "2020-01-02" and got["purchase_type"] == "new"


def test_a_price_can_be_cleared_back_to_not_entered(client, admin):
    v = client.post("/api/vehicles", json={"make": "Ford", "purchase_price_cents": 500_000}, headers=admin).json()
    client.patch(f"/api/vehicles/{v['id']}", json={"purchase_price_cents": None}, headers=admin)
    assert client.get(f"/api/vehicles/{v['id']}", headers=admin).json()["purchase_price_cents"] is None


def test_bad_purchase_values_are_refused(client, admin):
    assert client.post("/api/vehicles", json={"make": "X", "purchase_type": "stolen"}, headers=admin).status_code == 422
    assert client.post("/api/vehicles", json={"make": "X", "purchase_price_cents": -5}, headers=admin).status_code == 422
    assert client.post("/api/vehicles", json={"make": "X", "purchase_date": "not a date"}, headers=admin).status_code == 422


def test_purchase_info_stays_with_its_own_vehicle(client, admin):
    a = client.post("/api/vehicles", json={"make": "A", "purchase_price_cents": 100}, headers=admin).json()
    b = client.post("/api/vehicles", json={"make": "B"}, headers=admin).json()
    assert client.get(f"/api/vehicles/{a['id']}", headers=admin).json()["purchase_price_cents"] == 100
    assert client.get(f"/api/vehicles/{b['id']}", headers=admin).json()["purchase_price_cents"] is None


def test_purchase_info_survives_record_edits(client, admin):
    v = client.post("/api/vehicles", json={"make": "Honda", "purchase_price_cents": 1_800_000, "purchase_date": "2021-06-01"}, headers=admin).json()
    e = client.post("/api/entries", json={"vehicle_id": v["id"], "type_key": "oil_change", "kind": "maintenance", "date": "2022-01-01", "cost_cents": 6000}, headers=admin).json()
    client.patch(f"/api/entries/{e['id']}", json={"cost_cents": 7000}, headers=admin)
    assert client.get(f"/api/vehicles/{v['id']}", headers=admin).json()["purchase_price_cents"] == 1_800_000


def test_an_old_database_gets_the_new_columns_and_keeps_its_vehicles(tmp_path: Path):
    db = tmp_path / "old.db"
    con = sqlite3.connect(db)
    con.executescript("CREATE TABLE vehicles (id TEXT PRIMARY KEY, make TEXT NOT NULL DEFAULT ''); INSERT INTO vehicles VALUES ('v1', 'Toyota'); CREATE TABLE entries (id TEXT PRIMARY KEY); PRAGMA user_version = 3;")
    con.commit(); con.close()
    eng = create_engine(f"sqlite:///{db}")
    assert upgrade(eng, existing=True, db_path=db) == latest_version()
    with eng.connect() as c:
        assert get_version(c) == latest_version()
        row = c.execute(text("SELECT make, purchase_price_cents, purchase_date, purchase_mileage, purchase_type FROM vehicles")).one()
    assert tuple(row) == ("Toyota", None, None, None, "")
