"""Reading a document in the background with progress and Cancel (issue #115), and the warranty (#117)."""

import json
import time
from pathlib import Path

from app import manual_fetch as mf
from app.warranty import find_warranty, named_only

from conftest import make_vehicle
from test_manual_specs import TOYOTA_STYLE, _manual_pdf

CATALOG = Path(__file__).resolve().parents[2] / "catalog"


def _wait(client, admin, job, until=("done", "error", "cancelled"), seconds=60):
    end = time.monotonic() + seconds
    seen = []
    while time.monotonic() < end:
        r = client.get(f"/api/read-jobs/{job['id']}", headers=admin)
        assert r.status_code == 200, r.text
        body = r.json()
        seen.append((body["stage"], body["done"], body["total"]))
        if body["state"] in until:
            return body, seen
        time.sleep(0.05)
    raise AssertionError(f"job still running: {seen[-3:]}")


def test_uploaded_manual_is_read_in_the_background_with_page_progress(client, admin):
    v = make_vehicle(client, admin, year=2015)
    pages = TOYOTA_STYLE * 30   # 120 pages
    r = client.post(f"/api/vehicles/{v['id']}/read/manual", headers=admin, files={"file": ("m.pdf", _manual_pdf(pages), "application/pdf")})
    assert r.status_code == 202, r.text
    job = r.json()
    assert job["state"] == "running" and job["kind"] == "manual"
    body, seen = _wait(client, admin, job)
    assert body["state"] == "done", body
    assert body["result"]["pages"] == len(pages)
    assert any(s["key"] == "oil_type" for s in body["result"]["specs"])
    assert body["result"]["attachment"]["category"] == "manual"
    # Progress was reported page by page while it ran.
    assert any(stage == "read" and total == len(pages) for stage, _done, total in seen) or body["stage"] == "find"


def test_cancel_stops_a_download_and_keeps_nothing(client, admin, monkeypatch):
    import threading

    started = threading.Event()

    def slow_fetch(url, max_bytes, progress=mf.NO_PROGRESS):
        started.set()
        for n in range(600):          # "downloading" for up to 30 s unless cancelled
            if progress.cancelled():
                raise mf.Cancelled
            progress.bytes(n * 1000, 600_000)
            time.sleep(0.05)
        raise AssertionError("not cancelled")

    monkeypatch.setattr(mf, "fetch", slow_fetch)
    v = make_vehicle(client, admin)
    job = client.post(f"/api/vehicles/{v['id']}/read/manual", headers=admin,
                      data={"urls": "https://content.services.honda.com/om/manual.pdf"}).json()
    assert started.wait(10)
    body, _ = _wait(client, admin, job, until=("running",))
    assert body["stage"] == "download" and body["total"] == 600_000
    c = client.delete(f"/api/read-jobs/{job['id']}", headers=admin)
    assert c.status_code == 200 and c.json()["state"] == "cancelled"
    body, _ = _wait(client, admin, job)
    assert body["state"] == "cancelled"
    assert client.get(f"/api/attachments?vehicle_id={v['id']}", headers=admin).json() == []


def test_a_failed_read_reports_the_reason(client, admin, monkeypatch):
    def blocked(url, max_bytes, progress=None):
        raise mf.LinkError("content.services.honda.com stopped sending for 60 seconds.")

    monkeypatch.setattr(mf, "fetch", blocked)
    v = make_vehicle(client, admin)
    job = client.post(f"/api/vehicles/{v['id']}/read/schedule", headers=admin, data={"urls": "https://example.com/m.pdf"}).json()
    body, _ = _wait(client, admin, job)
    assert body["state"] == "error" and "stopped sending" in body["error"]


def test_jobs_are_private_and_kinds_are_checked(client, admin):
    from conftest import make_user

    v = make_vehicle(client, admin)
    assert client.post(f"/api/vehicles/{v['id']}/read/recipes", headers=admin, data={"text": "x"}).status_code == 404
    assert client.post(f"/api/vehicles/{v['id']}/read/manual", headers=admin, data={}).status_code == 400
    job = client.post(f"/api/vehicles/{v['id']}/read/warranty", headers=admin, data={"text": "Powertrain: 5 years or 60,000 miles."}).json()
    other = make_user(client, admin, "bob")
    assert client.get(f"/api/read-jobs/{job['id']}", headers=other).status_code == 404
    assert client.delete(f"/api/read-jobs/{job['id']}", headers=other).status_code == 404
    assert client.post(f"/api/vehicles/{v['id']}/read/manual", headers=other, data={"text": "x"}).status_code == 404


def test_warranty_booklet_is_read_and_saved_as_coverages(client, admin):
    v = make_vehicle(client, admin, year=2019, purchase_type="new", purchase_date="2019-04-12")
    case = json.loads((CATALOG / "warranty_tests.json").read_text())["read"][0]
    job = client.post(f"/api/vehicles/{v['id']}/read/warranty", headers=admin,
                      files={"file": ("w.pdf", _manual_pdf(case["pages"]), "application/pdf")}).json()
    body, _ = _wait(client, admin, job)
    assert body["state"] == "done", body
    got = {i["key"]: (i["months"], i["distance"]) for i in body["result"]["items"]}
    assert got == {"basic": (36, 36000), "powertrain": (60, 60000), "corrosion": (60, None), "restraints": (180, None), "emissions": (96, 80000)}
    att = body["result"]["attachment"]
    assert att["caption"] == "Warranty booklet"
    # The owner saves them; they sync like any record, and deleting the booklet keeps them.
    for n, i in enumerate(body["result"]["items"]):
        r = client.post("/api/warranty_items", headers=admin, json={"vehicle_id": v["id"], "attachment_id": att["id"], "key": i["key"],
                        "name": i["name"], "months": i["months"], "distance": i["distance"], "unit": i["unit"],
                        "start_date": "2019-04-12", "start_mileage": 0, "page": i["page"], "quote": i["quote"], "sort": n})
        assert r.status_code == 201, r.text
    assert client.delete(f"/api/attachments/{att['id']}", headers=admin).status_code == 200
    kept = client.get(f"/api/warranty_items?vehicle_id={v['id']}", headers=admin).json()
    assert len(kept) == 5 and all(k["deleted_at"] is None for k in kept)
    assert any(w["name"] == "Powertrain" for w in client.get("/api/sync", headers=admin).json()["warranty_items"])


def test_warranty_reader_matches_the_shared_cases():
    for case in json.loads((CATALOG / "warranty_tests.json").read_text())["read"]:
        got = [{k: v for k, v in x.items() if k != "quote"} for x in find_warranty(case["pages"])]
        assert got == case["expect"], case["name"]


def test_warranties_named_without_their_length_match_the_shared_cases():
    for case in json.loads((CATALOG / "warranty_tests.json").read_text())["named"]:
        assert named_only(case["pages"]) == case["expect"], case["name"]


def test_fetch_reads_in_chunks_with_progress_and_cancel():
    class Res:
        def __init__(self, body):
            self.body = body

        def getheader(self, k, d=None):
            return str(len(self.body)) if k == "Content-Length" else d

        def read(self, n):
            out, self.body = self.body[:n], self.body[n:]
            return out

    class P(mf.Progress):
        def __init__(self):
            self.calls = []

        def bytes(self, done, total):
            self.calls.append((done, total))

    p = P()
    data = b"%PDF-" + b"x" * (mf.CHUNK * 3)
    assert mf._read_body(Res(data), len(data), p) == data
    assert p.calls[-1] == (len(data), len(data)) and len(p.calls) == 4

    class Stop(mf.Progress):
        def cancelled(self):
            return True

    import pytest

    with pytest.raises(mf.Cancelled):
        mf._read_body(Res(data), len(data), Stop())
    # A PDF has no size limit (issue #115: "there should not be any limit"); a web page is still capped.
    assert mf._read_body(Res(data), 10, p) == data
    page = b"<html>" + b"x" * (mf.CHUNK * 2)
    with pytest.raises(mf.LinkError):
        mf._read_body(Res(page), 10, p)
