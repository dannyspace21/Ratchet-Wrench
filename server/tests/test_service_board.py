"""Service Board (D143): jobs sync between phone and server, entries keep their minutes, basket items know their job."""

import sqlite3
import uuid

from sqlalchemy import create_engine

from app.migrations import get_version, latest_version, upgrade
from conftest import make_vehicle


def _uid():
    return str(uuid.uuid4())


def test_health_lists_jobs(client):
    assert "jobs" in client.get("/api/health").json()["features"]


def test_job_moves_through_the_board_and_syncs(client, admin):
    v = make_vehicle(client, admin)
    job = {"id": _uid(), "vehicle_id": v["id"], "title": "Rear differential fluid", "type_key": "custom", "status": "up"}
    r = client.post("/api/sync", headers=admin, json={"jobs": [job]})
    assert r.status_code == 200 and r.json()["results"]["jobs"][0]["status"] == "applied", r.text

    # Start: the timer begins.  Nothing else changes.
    p = client.patch(f"/api/jobs/{job['id']}", headers=admin, json={"status": "in_progress", "started_at": "2026-12-12T15:00:00Z"})
    assert p.status_code == 200 and p.json()["status"] == "in_progress"

    # Done: the History entry carries the minutes; the job points at it.
    e = client.post("/api/entries", headers=admin, json={"vehicle_id": v["id"], "kind": "maintenance", "type_key": "custom",
                                                         "custom_type": "Rear differential fluid", "date": "2026-12-12",
                                                         "mileage": 118400, "cost_cents": 3970, "performed_by": "diy", "minutes": 52})
    assert e.status_code == 201, e.text
    assert e.json()["minutes"] == 52
    d = client.patch(f"/api/jobs/{job['id']}", headers=admin, json={"status": "done", "entry_id": e.json()["id"],
                                                                     "started_at": None, "done_at": "2026-12-12T15:52:00Z"})
    assert d.status_code == 200 and d.json()["entry_id"] == e.json()["id"] and d.json()["started_at"] is None

    pulled = client.get("/api/sync", headers=admin).json()
    assert [j["status"] for j in pulled["jobs"]] == ["done"]
    assert [x["minutes"] for x in pulled["entries"]] == [52]


def test_job_needs_a_name_and_a_known_status(client, admin):
    v = make_vehicle(client, admin)
    assert client.post("/api/jobs", headers=admin, json={"vehicle_id": v["id"], "title": "  "}).status_code == 400
    assert client.post("/api/jobs", headers=admin, json={"vehicle_id": v["id"], "title": "Wash", "status": "someday"}).status_code == 422
    assert client.post("/api/entries", headers=admin, json={"vehicle_id": v["id"], "type_key": "oil_change", "date": "2026-12-12",
                                                            "minutes": -5}).status_code == 422


def test_links_that_are_not_yours_are_dropped(client, admin):
    v = make_vehicle(client, admin)
    r = client.post("/api/jobs", headers=admin, json={"vehicle_id": v["id"], "title": "Brakes", "reminder_id": _uid(),
                                                      "recall_id": _uid(), "entry_id": _uid()})
    assert r.status_code == 201, r.text
    assert r.json()["reminder_id"] is None and r.json()["recall_id"] is None and r.json()["entry_id"] is None


def test_basket_item_keeps_its_job(client, admin):
    v = make_vehicle(client, admin)
    job = client.post("/api/jobs", headers=admin, json={"vehicle_id": v["id"], "title": "Air filter"}).json()
    item = client.post("/api/shopping", headers=admin, json={"vehicle_id": v["id"], "description": "Air filter 17801-38051",
                                                             "job_id": job["id"]}).json()
    assert item["job_id"] == job["id"]
    stranger = client.post("/api/shopping", headers=admin, json={"description": "Towels", "job_id": _uid()}).json()
    assert stranger["job_id"] is None


def test_deleting_a_vehicle_deletes_its_jobs(client, admin):
    v = make_vehicle(client, admin)
    client.post("/api/jobs", headers=admin, json={"vehicle_id": v["id"], "title": "Coolant"})
    assert client.delete(f"/api/vehicles/{v['id']}", headers=admin).status_code == 200
    assert client.get("/api/jobs", headers=admin).json() == []


def test_shop_rate_setting_saves_and_clears(client, admin):
    s = client.put("/api/auth/settings", headers=admin, json={"shop_rate_cents": 12000})
    assert s.status_code == 200 and s.json()["shop_rate_cents"] == 12000
    assert client.put("/api/auth/settings", headers=admin, json={"theme": "dark"}).json()["shop_rate_cents"] == 12000
    assert client.put("/api/auth/settings", headers=admin, json={"shop_rate_cents": None}).json()["shop_rate_cents"] is None


def test_upgrade_adds_jobs_and_columns(tmp_path):
    db = tmp_path / "old.db"
    con = sqlite3.connect(db)
    con.executescript("CREATE TABLE users (id TEXT PRIMARY KEY); CREATE TABLE vehicles (id TEXT PRIMARY KEY);"
                      "CREATE TABLE entries (id TEXT PRIMARY KEY); CREATE TABLE shopping_items (id TEXT PRIMARY KEY);"
                      "CREATE TABLE user_settings (user_id TEXT PRIMARY KEY); INSERT INTO entries VALUES ('e1');"
                      "PRAGMA user_version = 7;")
    con.close()
    eng = create_engine(f"sqlite:///{db}")
    assert upgrade(eng, existing=True, db_path=db) == latest_version()
    with eng.connect() as c:
        assert get_version(c) == latest_version()
        cols = lambda t: {r[1] for r in c.exec_driver_sql(f"PRAGMA table_info({t})")}
        assert "minutes" in cols("entries") and "job_id" in cols("shopping_items") and "shop_rate_cents" in cols("user_settings")
        assert {"status", "started_at", "entry_id"} <= cols("jobs")
        assert c.exec_driver_sql("SELECT id FROM entries").scalar() == "e1"


def test_web_files_are_revalidated_so_updates_load(client):
    """2.3.0: browsers kept old scripts after an update, so new top-bar links opened the Garage."""
    r = client.get("/js/app.js")
    assert r.status_code == 200
    assert r.headers.get("cache-control") == "no-cache"
    assert client.get("/api/health").headers.get("cache-control") == "no-store"


def test_page_loads_scripts_from_a_content_named_folder(client):
    """After an update the page points at new script addresses, so no browser can run the old ones."""
    import re
    html = client.get("/").text
    m = re.search(r'src="/w/([0-9a-f]{12})/js/app\.js"', html)
    assert m, html[:400]
    assert f'href="/w/{m.group(1)}/css/app.css"' in html
    assert client.get(f"/w/{m.group(1)}/js/app.js").status_code == 200
    assert client.get(f"/w/{m.group(1)}/js/views/board-view.js").status_code == 200
    assert client.get("/").headers["cache-control"] == "no-cache"
