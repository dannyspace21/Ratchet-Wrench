"""Motorcycle maintenance tables (D187): the layout reader on real pages of four makers' manuals and on made-up layouts
(catalog/bike_schedule_reads.json, shared with the phone), and the whole way from a PDF to the saved lines."""

import json
import subprocess
import sys
import time
from io import BytesIO
from pathlib import Path

import pytest
from conftest import make_vehicle
from pypdf import PdfReader, PdfWriter
from pypdf.generic import DecodedStreamObject, DictionaryObject, NameObject

from app import pdf_worker
from app.bike_schedule import read_grids
from app.schedules import check_rule, read_document

CASES = json.loads((Path(__file__).resolve().parents[2] / "catalog" / "bike_schedule_reads.json").read_text(encoding="utf-8"))["cases"]
BY = {c["name"].split(" (")[0]: c for c in CASES}


def jobs(case):
    return {j["name"]: j for j in BY[case]["expect"]["jobs"]}


@pytest.mark.parametrize("case", CASES, ids=[c["name"] for c in CASES])
def test_shared_cases(case):
    got, pages = read_grids({int(k): g for k, g in case["grids"].items()})
    assert json.loads(json.dumps(got)) == case["expect"]["jobs"]
    assert pages == case["expect"]["pages"]


def test_real_manuals_against_the_printed_page():
    # Checked by eye against the printed tables: every line of the four books, these by name.
    assert [len(BY[k]["expect"]["jobs"]) for k in ("Ducati Monster 696", "Honda CBR500R", "Yamaha MT-10", "Suzuki GSX-R1000")] == [40, 27, 45, 30]
    d = jobs("Ducati Monster 696")
    assert d["Renew the timing belts"]["rule"] == {"t": "every", "d": 15000, "u": "mi", "m": 24}
    assert d["Change the engine oil"]["rule"] == {"t": "points", "d": [600, 7500, 15000, 22500, 30000, 37500],
                                                  "m": [6, 12, 24, 36, 48, 60], "u": "mi", "em": 12}
    # Footnote (1): by distance only, so no months.
    assert d["Check/adjust the valve clearances"]["rule"] == {"t": "every", "d": 7500, "u": "mi"}
    h = jobs("Honda CBR500R")                                  # the marks are small drawings with a legend
    assert h["Replace engine oil filter"]["rule"] == {"t": "points", "d": [600, 16000, 32000], "m": [], "u": "mi"}
    assert h["Replace brake fluid"]["rule"] == {"t": "every", "m": 24}
    assert h["Inspect and lubricate drive chain"]["rule"] == {"t": "every", "d": 600, "u": "mi"}
    y = jobs("Yamaha MT-10")                                   # an "annual check" column, words across the columns
    assert y["Replace air filter element"]["rule"] == {"t": "every", "d": 24000, "u": "mi"}
    assert y["Check fuel line"]["rule"] == {"t": "every", "d": 6000, "u": "mi", "m": 12}
    s = jobs("Suzuki GSX-R1000")
    assert s["Replace brake hose"]["rule"] == {"t": "every", "m": 48}
    assert s["Replace spark plugs"]["rule"] == {"t": "every", "d": 7500, "u": "mi"}


def test_every_rule_is_one_the_app_accepts():
    for c in CASES:
        for j in c["expect"]["jobs"]:
            check_rule(json.dumps(j["rule"]))
    for bad in ('{"t":"points","d":[600],"m":[],"em":-1}', '{"t":"points","d":[600],"m":[],"em":"x"}'):
        with pytest.raises(ValueError):
            check_rule(bad)


def test_pypdf_still_has_the_font_reader():
    """pypdf keeps its Font class private and has moved it before.  Without it no table can be read."""
    page = PdfReader(BytesIO(_table_pdf())).pages[0]
    assert pdf_worker.page_grid(page) is not None


ROWS = [("Engine oil", "RRRR"), ("Air filter", "I R "), ("Spark plugs", "  R "), ("Brake fluid", "I IR"), ("Valve clearance", "   I"), ("Drive chain", "LLLL")]


def _table_pdf(encrypt: str | None = None) -> bytes:
    """A manual page with a drawn table: words, letters under mileages, ruled lines."""
    ops = []

    def put(x, y, text):
        ops.append(f"BT /F1 9 Tf {x} {y} Td ({text}) Tj ET")

    put(60, 700, "Periodic maintenance")
    put(230, 660, "miles")
    put(230, 648, "km")
    for x, mi, km in ((300, 600, 1000), (360, 4000, 6000), (420, 8000, 12000), (480, 12000, 18000)):
        put(x, 660, f"{mi}")
        put(x, 648, f"{km}")
    for n, (name, cells) in enumerate(ROWS):
        put(60, 630 - 16 * n, name)
        for x, c in zip((300, 360, 420, 480), cells, strict=True):
            if c != " ":
                put(x + 6, 630 - 16 * n, c)
    for n in range(len(ROWS) + 1):
        y = 641 - 16 * n
        ops.append(f"50 {y} m 520 {y} l S")
    put(60, 480, "I = Inspect, R = Replace, L = Lubricate")
    w = PdfWriter()
    page = w.add_blank_page(612, 792)
    s = DecodedStreamObject()
    s.set_data("\n".join(ops).encode())
    page[NameObject("/Contents")] = w._add_object(s)
    font = DictionaryObject({NameObject("/Type"): NameObject("/Font"), NameObject("/Subtype"): NameObject("/Type1"),
                             NameObject("/BaseFont"): NameObject("/Helvetica"), NameObject("/Encoding"): NameObject("/WinAnsiEncoding")})
    page[NameObject("/Resources")] = DictionaryObject({NameObject("/Font"): DictionaryObject({NameObject("/F1"): w._add_object(font)})})
    if encrypt:
        w.encrypt("", "owner", algorithm=encrypt)
    out = BytesIO()
    w.write(out)
    return out.getvalue()


@pytest.mark.parametrize("encrypt", [None, "RC4-128", "AES-128", "AES-256"])
def test_the_worker_reads_a_table_also_from_a_protected_pdf(encrypt):
    """Honda's and Yamaha's manuals are AES-protected (no password needed to read): without the cryptography package the
    app couldn't open them at all."""
    r = subprocess.run([sys.executable, "-I", str(Path(pdf_worker.__file__)), "text", "100", "progress"], input=_table_pdf(encrypt),
                       capture_output=True, check=False)
    got = json.loads(r.stdout)
    assert "error" not in got, got
    names = {j["name"]: j["rule"] for j in read_grids({int(k): g for k, g in got["grids"].items()})[0]}
    assert names["Replace spark plugs"] == {"t": "every", "d": 8000, "u": "mi"}
    assert names["Lubricate drive chain"]["d"] == [600, 4000, 8000, 12000]


def test_a_text_schedule_wins_for_a_car_and_the_table_fills_in_when_there_is_none():
    grids = {int(k): g for k, g in BY["Ducati Monster 696"]["grids"].items()}
    pages = [""] * 108
    assert read_document(pages, None, grids, "motorcycle")["state"] == "included"
    car = read_document(pages, None, grids, "car")
    assert car["state"] == "included" and len(car["items"]) == 40
    assert read_document(pages, None, None, "motorcycle")["state"] == "none_found"
    # Too few lines to be a schedule.
    small = {0: BY["Made up: bare mileages under their unit, letters nothing explains"]["grids"]["0"]}
    assert read_document([""], None, small, "motorcycle")["items"] == []


def _read(client, admin, v, kind, **kw):
    job = client.post(f"/api/vehicles/{v['id']}/read/{kind}", headers=admin, **kw).json()
    for _ in range(200):
        body = client.get(f"/api/read-jobs/{job['id']}", headers=admin).json()
        if body["state"] != "running":
            break
        time.sleep(0.05)
    assert body["state"] == "done", body
    return body["result"]


def test_an_owners_manual_offers_the_maintenance_in_it_then_reads_it(client, admin):
    v = make_vehicle(client, admin, kind="motorcycle", make="Suzuki", model="GSX-R1000")
    got = _read(client, admin, v, "manual", files={"file": ("m.pdf", _table_pdf("AES-256"), "application/pdf")})
    assert got["also"]["schedule"] == 7 and got["also"]["warranty"] == 0
    assert client.get(f"/api/schedule_items?vehicle_id={v['id']}", headers=admin).json() == []      # nothing saved yet
    got = _read(client, admin, v, "schedule", data={"attachment_id": got["attachment"]["id"]})
    items = {i["name"]: i for i in got["items"]}
    assert got["doc"]["state"] == "included" and len(items) == 8
    assert items["Replace engine oil"]["type_key"] == "oil_change" and items["Replace engine oil"]["confidence"] == "stated"
    assert items["Inspect valve clearance"]["type_key"] == "valve_adjustment"


def test_a_manual_offers_its_warranty_and_names_the_ones_in_the_booklet(client, admin):
    cases = json.loads((Path(__file__).resolve().parents[2] / "catalog" / "warranty_tests.json").read_text(encoding="utf-8"))
    ducati = next(c for c in cases["read"] if "Ducati" in c["name"])
    v = make_vehicle(client, admin, kind="motorcycle", make="Ducati", model="Monster 696")
    for kind in ("manual", "schedule"):
        got = _read(client, admin, v, kind, data={"text": ducati["pages"]})
        assert got["also"]["warranty"] == 1
    got = _read(client, admin, v, "manual", data={"text": cases["named"][0]["pages"]})
    assert got["also"]["warranty_named"]["names"][0] == "Motorcycle Limited Warranty"
