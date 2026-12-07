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
    t = _text(client.get(f"/api/vehicles/{v['id']}/report.pdf?sections=maintenance,repair&range=custom&from=2025-01-01&to=2025-12-31",
                         headers=admin).content)
    assert "January 01, 2025 to December 31, 2025" in t
    assert "Oil" in t and "REPAIR" not in t and "Specifications" not in t
    empty = _text(client.get(f"/api/vehicles/{v['id']}/report.pdf?sections=inspection", headers=admin).content)
    assert "No records match these choices." in empty
