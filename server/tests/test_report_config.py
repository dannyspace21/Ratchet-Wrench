"""Report choices (issue #86): the shared cases (same on the phone) and the PDF that follows them.
All records here are made-up test data."""

import io
import json
from datetime import date
from pathlib import Path

from conftest import make_vehicle
from pypdf import PdfReader

from app.report_config import from_query

ROOT = Path(__file__).resolve().parents[2]
CASES = json.loads((ROOT / "catalog" / "report_filter_tests.json").read_text(encoding="utf-8"))


def test_shared_report_choice_cases():
    today = date.fromisoformat(CASES["today"])
    entries = sorted(CASES["entries"], key=lambda e: e["date"])
    for c in CASES["cases"]:
        cfg = from_query(c["query"], today)
        got = [e["id"] for e in entries if cfg.includes(e["kind"], date.fromisoformat(e["date"]))]
        assert got == c["ids"], c["name"]
        assert cfg.title == c["title"], c["name"]
        assert (cfg.date_from.isoformat() if cfg.date_from else None) == c["from"], c["name"]
        assert (cfg.date_to.isoformat() if cfg.date_to else None) == c["to"], c["name"]
        assert list(cfg.sections) == c["sections"], c["name"]
        assert cfg.photos == c["photos"] and cfg.notes == c["notes"], c["name"]
        photos = [ph["id"] for ph in CASES["photos"] if ph["entry"] in got and cfg.photo_ok(ph["id"])]
        assert photos == c["photo_ids"], c["name"]
        plan = cfg.plan_documents([(d["id"], d["pages"]) for d in CASES["documents"]])
        assert [{"id": i, "mode": m, "pages": n} for i, m, n in plan] == c["docs"], c["name"]
        assert cfg.front_matter == c["front_matter"], c["name"]
        assert (cfg.cover if cfg.front_matter else None) == c["cover"], c["name"]


def _text(content: bytes) -> str:
    return "\n".join(p.extract_text() for p in PdfReader(io.BytesIO(content)).pages)


def _add(client, admin, v, kind, day, notes="", type_key="oil_change", cost=None):
    body = {"vehicle_id": v["id"], "kind": kind, "type_key": type_key, "date": day, "mileage": 1000, "notes": notes}
    if cost is not None:
        body["cost_cents"] = cost
    r = client.post("/api/entries", headers=admin, json=body)
    assert r.status_code in (200, 201), r.text


def _vehicle(client, admin):
    v = make_vehicle(client, admin, vin="JTHSE5BC0F5002615", year=2015)
    _add(client, admin, v, "maintenance", "2025-03-12", notes="Owner note: oil looked dark", cost=4500)
    _add(client, admin, v, "repair", "2024-10-03", type_key="brake_pads", cost=61240)
    _add(client, admin, v, "expense", "2026-05-15", type_key="registration", cost=9000)
    return v


def test_no_choices_is_the_complete_report(client, admin):
    v = _vehicle(client, admin)
    plain = client.get(f"/api/vehicles/{v['id']}/report.pdf", headers=admin)
    chosen = client.get(f"/api/vehicles/{v['id']}/report.pdf?preset=complete", headers=admin)
    assert plain.status_code == 200 and plain.content[:4] == b"%PDF"
    assert _text(plain.content) == _text(chosen.content)
    t = _text(plain.content)
    assert "Vehicle History Report" in t and "Owner note: oil looked dark" in t and "JTHSE5BC0F5002615" in t
    assert "OWNERSHIP EXPENSE" in t and "REPAIR" in t


def test_seller_report_keeps_the_vin_and_leaves_out_notes_and_expenses(client, admin):
    v = _vehicle(client, admin)
    t = _text(client.get(f"/api/vehicles/{v['id']}/report.pdf?preset=sale", headers=admin).content)
    assert "Vehicle Records Summary" in t and "JTHSE5BC0F5002615" in t
    assert "Owner note" not in t and "OWNERSHIP EXPENSE" not in t and "REPAIR" in t
    assert "$700.00" not in t  # total no longer counts the registration ($612.40 + $45.00 = $657.40)
    assert "$657.40" in t


def test_dates_and_sections_limit_the_records(client, admin):
    v = _vehicle(client, admin)
    t = _text(client.get(f"/api/vehicles/{v['id']}/report.pdf?preset=custom&sections=maintenance,repair&range=custom&from=2025-01-01&to=2025-12-31",
                         headers=admin).content)
    assert "January 01, 2025 to December 31, 2025" in t
    assert "Oil" in t and "REPAIR" not in t and "Specifications" not in t
    empty = _text(client.get(f"/api/vehicles/{v['id']}/report.pdf?sections=inspection", headers=admin).content)
    assert "No records match these choices." in empty


def _upload(client, admin, v, name, data, ctype, category, entry_id=None, caption=""):
    form = {"vehicle_id": v["id"], "category": category, "caption": caption}
    if entry_id:
        form["entry_id"] = entry_id
    r = client.post("/api/attachments", headers=admin, data=form, files={"file": (name, data, ctype)})
    assert r.status_code in (200, 201), r.text
    return r.json()


def _pdf_bytes(pages: int, label: str) -> bytes:
    from fpdf import FPDF

    p = FPDF()
    for i in range(pages):
        p.add_page()
        p.set_font("Helvetica", "", 14)
        p.cell(0, 10, f"{label} page {i + 1}")
    return bytes(p.output())


def _jpeg() -> bytes:
    from PIL import Image

    buf = io.BytesIO()
    Image.new("RGB", (40, 30), (200, 80, 20)).save(buf, "JPEG")
    return buf.getvalue()


def test_chosen_photos_and_attached_documents(client, admin):
    """Made-up records and files.  Only ticked photos go in; documents are listed or attached (capped)."""
    v = make_vehicle(client, admin, vin="JTHSE5BC0F5002615", year=2015)
    e = client.post("/api/entries", headers=admin, json={"vehicle_id": v["id"], "kind": "repair", "type_key": "brake_pads",
                                                          "date": "2024-10-03", "mileage": 61210}).json()
    keep = _upload(client, admin, v, "a.jpg", _jpeg(), "image/jpeg", "photo", e["id"], "Pads before")
    drop = _upload(client, admin, v, "b.jpg", _jpeg(), "image/jpeg", "photo", e["id"], "Pads after")
    receipt = _upload(client, admin, v, "receipt.pdf", _pdf_bytes(2, "Receipt"), "application/pdf", "receipt", caption="Brake receipt")
    manual = _upload(client, admin, v, "manual.pdf", _pdf_bytes(25, "Manual"), "application/pdf", "manual", caption="Owner's manual")
    listed = _upload(client, admin, v, "carfax.pdf", _pdf_bytes(3, "Carfax"), "application/pdf", "carfax", caption="Carfax report")
    url = f"/api/vehicles/{v['id']}/report.pdf"

    base = PdfReader(io.BytesIO(client.get(url, headers=admin).content))
    assert len(base.pages) >= 1 and "Supporting documents" not in _text(client.get(url, headers=admin).content)

    q = f"?photos=selected&photo_ids={keep['id']}&docs=att:{receipt['id']},att:{manual['id']},ref:{listed['id']}"
    r = client.get(url + q, headers=admin)
    assert r.status_code == 200
    doc = PdfReader(io.BytesIO(r.content))
    t = "\n".join(p.extract_text() for p in doc.pages)
    assert "Supporting documents" in t and "Brake receipt" in t and "Carfax report" in t
    assert "Attached as Exhibit 1 (2 pages)" in t
    assert "Attached as Exhibit 2 (first 20 of 25 pages; the rest is kept in Ratchet Wrench)" in t
    assert "Listed only: kept in Ratchet Wrench" in t
    assert "Receipt page 2" in t and "Manual page 20" in t and "Manual page 21" not in t and "Carfax page 1" not in t
    # The receipt's pages come right after its Exhibit page, then the manual's.
    order = [p.extract_text() for p in doc.pages]
    ex1 = next(i for i, x in enumerate(order) if x.startswith("Exhibit 1"))
    assert "Receipt page 1" in order[ex1 + 1] and "Receipt page 2" in order[ex1 + 2] and order[ex1 + 3].startswith("Exhibit 2")
    # One photo was ticked: the report has one image fewer than with all photos.
    def images(content):
        return sum(len(p.images) for p in PdfReader(io.BytesIO(content)).pages)
    all_photos = images(client.get(url, headers=admin).content)
    chosen = images(client.get(url + f"?photos=selected&photo_ids={keep['id']}", headers=admin).content)
    assert chosen == all_photos - 1 and drop["id"]


def test_shared_metrics_cases():
    from app.catalog import load_catalog
    from app.report_metrics import Rec, as_json, compute

    cases = json.loads((ROOT / "catalog" / "report_metrics_tests.json").read_text(encoding="utf-8"))["cases"]
    for c in cases:
        recs = [Rec(r["kind"], r["type_key"], date.fromisoformat(r["date"]), r["mileage"], r["cost_cents"]) for r in c["records"]]
        assert as_json(compute(recs, load_catalog())) == c["expect"], c["name"]


def test_costs_and_metrics_page(client, admin):
    v = _vehicle(client, admin)
    _add(client, admin, v, "repair", "2025-06-01", type_key="brake_pads", cost=None)
    plain = _text(client.get(f"/api/vehicles/{v['id']}/report.pdf", headers=admin).content)
    assert "Calculated from the" not in plain  # no metrics page in the complete report
    r = client.get(f"/api/vehicles/{v['id']}/report.pdf?preset=costs", headers=admin)
    assert r.status_code == 200, r.text
    t = _text(r.content)
    assert "Costs & metrics" in t and "never counted as $0.00" in t
    assert "1 of 2 records with a cost" in t  # the repair without a cost is not $0
    assert "Service spending by category" in t and "Service spending by year" in t
    assert "Not shown" in t  # all readings at 1,000: no cost per mile
    assert "Repairs done more than once" in t and "Other expenses" in t


def test_record_lines_label_missing_costs_and_carfax(client, admin):
    v = _vehicle(client, admin)
    _add(client, admin, v, "maintenance", "2025-06-01", type_key="tire_rotation", cost=None)
    r = client.post("/api/entries", headers=admin, json={"vehicle_id": v["id"], "kind": "repair", "type_key": "battery",
                                                          "date": "2025-07-01", "cost_cents": 18000, "source": "carfax"})
    assert r.status_code in (200, 201), r.text
    t = _text(client.get(f"/api/vehicles/{v['id']}/report.pdf", headers=admin).content)
    assert "cost not recorded" in t and "Imported from Carfax" in t


def _upload_cover(client, admin, v):
    return _upload(client, admin, v, "car.jpg", _jpeg(), "image/jpeg", "photo", caption="Front")


def test_complete_report_has_cover_contents_and_about(client, admin):
    v = _vehicle(client, admin)
    pic = _upload_cover(client, admin, v)
    r = client.get(f"/api/vehicles/{v['id']}/report.pdf?cover={pic['id']}", headers=admin)
    pages = [p.extract_text() for p in PdfReader(io.BytesIO(r.content)).pages]
    assert "VIN  JTHSE5BC0F5002615" in pages[0] and "Records" in pages[0] and "Page 1 of" not in pages[0]
    assert "Prepared by" not in pages[0]  # no name set: the line isn't there at all
    assert pages[1].startswith("Contents") or "Contents" in pages[1]
    for name in ("Summary", "Specifications", "Service history", "About this report"):
        assert name in pages[1], name
    assert "Report choices" in pages[1] and "Started from:" in pages[1]
    assert "About this report" in pages[-1] and "not a warranty, inspection or" in pages[-1]
    # bookmarks match the contents, and "About this report" is the last page
    reader = PdfReader(io.BytesIO(r.content))
    assert [o.title for o in reader.outline if not isinstance(o, list)][:2] == ["Summary", "Specifications"]
    assert reader.get_destination_page_number([o for o in reader.outline if not isinstance(o, list) and o.title == "About this report"][0]) == len(pages) - 1
    assert any(reader.pages[0].images)  # the chosen cover photo


def test_prepared_by_name_and_other_reports_have_no_cover(client, admin):
    v = _vehicle(client, admin)
    r = client.put("/api/auth/settings", headers=admin, json={"report_name": "  Daniel   Sample  "})
    assert r.status_code == 200 and r.json()["report_name"] == "Daniel Sample"
    assert client.get("/api/sync", headers=admin).json()["settings"]["report_name"] == "Daniel Sample"
    first = PdfReader(io.BytesIO(client.get(f"/api/vehicles/{v['id']}/report.pdf?cover=none", headers=admin).content)).pages[0]
    assert "Prepared by Daniel Sample" in first.extract_text() and not any(first.images)
    for preset in ("sale", "maintenance", "costs", "custom"):
        t = _text(client.get(f"/api/vehicles/{v['id']}/report.pdf?preset={preset}", headers=admin).content)
        assert "Contents" not in t and "About this report" not in t and "Prepared by" not in t, preset
    assert client.put("/api/auth/settings", headers=admin, json={"report_name": "x" * 121}).status_code == 422
