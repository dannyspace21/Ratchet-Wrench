"""The shared Carfax cases (D150): each PDF in catalog/carfax/ gives exactly the records in catalog/carfax_reads.json.
The phone checks the same file (android CarfaxReaderTest.kt), so the two readers can't drift apart."""
import json
from pathlib import Path

from app.carfax import parse_carfax
from app.uploads import run_pdf_worker

ROOT = Path(__file__).resolve().parents[2]


def test_shared_carfax_cases():
    cases = json.loads((ROOT / "catalog" / "carfax_reads.json").read_text())["cases"]
    assert len(cases) == 4
    for c in cases:
        r = run_pdf_worker((ROOT / c["pdf"]).read_bytes(), "layout", 0, None, None, True)
        fmt, entries = parse_carfax(r.get("text", []), r.get("layout"))
        assert (fmt, entries) == (c["format"], c["entries"]), c["pdf"]


def test_dash_and_comment_as_one_piece():
    """The phone's reader can give a comment's "-" and its words as one piece; it is still a new comment."""
    page = {"w": 612, "items": [[59, 700, "Date"], [132, 700, "Mileage"], [184, 700, "Source"], [350, 700, "Comments"],
                                [59, 680, "04/27/2015"], [184, 680, "Pennsylvania"], [184, 668, "Motor Vehicle Dept."],
                                [350, 680, "Title issued or updated"], [350, 668, "-First owner reported"],
                                [350, 656, "- Titled or registered as personal lease"], [355, 644, "vehicle"],
                                [184, 620, "4.7 / 5.0"]]}
    fmt, entries = parse_carfax([""], [page])
    assert fmt == "dealer_report"
    assert entries[0]["description"] == "Title issued or updated; First owner reported; Titled or registered as personal lease vehicle"
    assert entries[0]["shop_name"] == "Pennsylvania Motor Vehicle Dept."
