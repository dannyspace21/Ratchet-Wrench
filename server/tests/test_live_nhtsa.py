"""REAL NHTSA data (needs the internet): RW_LIVE_TESTS=1 pytest tests/test_live_nhtsa.py
Skipped by default so the normal test run never depends on a website being up."""

import os

import pytest

from app import vin

pytestmark = pytest.mark.skipif(os.environ.get("RW_LIVE_TESTS") != "1", reason="live tests: set RW_LIVE_TESTS=1")

# Vehicles used while building the app: (make, model, year, the least recalls NHTSA has listed so far)
REAL_VEHICLES = [("Lexus", "RC 350", 2015, 1), ("Volkswagen", "Tiguan", 2019, 3), ("Kia", "Forte", 2014, 1),
                 ("Ford", "Escape", 2025, 1), ("Honda", "Accord", 2003, 5), ("Tesla", "Model 3", 2019, 5)]


@pytest.mark.parametrize("make, model, year, at_least", REAL_VEHICLES)
def test_real_recalls(make, model, year, at_least):
    vin._RECALL_CACHE.clear()
    got = vin.nhtsa_recalls(make, model, year)
    assert len(got) >= at_least
    for r in got:
        assert r["campaign"] and r["component"] and r["summary"]


def test_issue_26_a_vehicle_with_no_recalls_is_an_empty_list_not_an_error():
    """The 2021 Mazda6 from issue #26 (VIN JM1GL1WYXM1617267): NHTSA answers HTTP 400 + an empty result list when there are none."""
    vin._RECALL_CACHE.clear()
    assert vin.nhtsa_recalls("Mazda", "Mazda6", 2021) == []


def _real_vins():
    import json
    from pathlib import Path

    cases = json.loads((Path(__file__).resolve().parents[2] / "catalog" / "vin_tests.json").read_text(encoding="utf-8"))["cases"]
    return [(c["result"]["VIN"], c["vehicle"], c["specs"]) for c in cases if c["result"].get("VIN")]


@pytest.mark.parametrize("vin_number, vehicle, specs", _real_vins())
def test_live_decode_still_gives_what_the_saved_real_answers_say(vin_number, vehicle, specs):
    """Decode real VINs live and compare with the answers saved in catalog/vin_tests.json (so NHTSA changing its answers is noticed)."""
    got = vin.decode_with_nhtsa(vin_number)
    assert got["vehicle"] == vehicle
    for key in ("engine", "transmission", "plant", "body_style", "drive_type", "horsepower", "curb_weight"):
        if key in specs:
            assert got["specs"].get(key) == specs[key], key
