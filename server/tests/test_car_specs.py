"""The car part of the owner's-manual reader, on pages of real manuals (tests/real_car_excerpts.json).

The values here were checked by eye against the PDF pages.  catalog/manual_tests.json holds the full
result for the same pages, which the phone must match."""
import json
from pathlib import Path

import pytest

from app import car_specs
from app.manual_specs import find_specs

DOCS = json.loads((Path(__file__).parent / "real_car_excerpts.json").read_text(encoding="utf-8"))["docs"]


def read(name, vehicle=None):
    d = DOCS[name]
    return {s["key"]: s["options"] for s in find_specs(d["pages"], None, "car", d["vehicle"] if vehicle is None else vehicle)}


def values(found, key):
    return [o["value"] for o in found.get(key, [])]


@pytest.mark.parametrize("name,expect", [
    ("bmw", {"oil_type": "0W-20", "gvwr": "5302", "payload_capacity": "871 lb", "lug_nut_torque": "101 ft-lb", "coolant_type": "BMW LC-18",
             "tire_pressure_front": "33 psi", "tire_pressure_rear": "38 psi", "tire_pressure_spare": "60 psi", "bulb_low_beam": "LED"}),
    ("tahoe", {"oil_type": "0W-20", "oil_capacity": "8.0 qt (7.6 L)", "coolant_capacity": "15.6 qt (14.8 L)", "oil_filter_part": "ACDelco PF63",
               "spark_plug_part": "ACDelco 41-114", "wiper_size_rear": "12 in", "engine_code": "L84", "tongue_weight": "1250 lb"}),
    ("corolla", {"oil_type": "0W-8", "oil_capacity": "4.4 qt", "fuel_capacity": "12.4 gal (47.0 L)", "tire_pressure_front": "33 psi",
                 "tire_pressure_rear": "30 psi", "wheelbase": "106.3 in", "engine_code": "M20A-FKS", "battery_group": "LN1"}),
    ("nissan", {"oil_capacity": "5.0 qt (4.7 L)", "fuel_capacity": "14.8 gal (56 L)", "transmission_fluid_type": "NISSAN Matic J ATF",
                "tire_size_front": "255/45R20 101W", "tire_pressure_rear": "36 psi", "rim_size_front": "20 x 8J", "lug_nut_torque": "73–93 ft-lb",
                "towing_capacity": "1500 lb", "tongue_weight": "150 lb", "wheelbase": "106.5 in", "engine_code": "4B12"}),
    ("kia", {"oil_type": "5W-20 (API SM)", "oil_capacity": "4.23 qt (4.0 L)", "fuel_type": "87 octane", "fuel_capacity": "13.2 gal (50 L)",
             "coolant_capacity": "6.34 qt (6.0 L)", "transmission_fluid_capacity": "7.5 qt (7.1 L)", "manual_transmission_oil_type": "75W-85 GL-4",
             "lug_nut_torque": "65–79 ft-lb", "tire_size_front": "195/65R15 89T", "rim_size_rear": "15 x 6.0J", "tire_pressure_front": "32 psi",
             "tire_pressure_spare": "60 psi", "bulb_low_beam": "H11", "bulb_high_beam": "H1", "bulb_license": "W5W", "gvwr": "3836",
             "wheelbase": "106.3 in", "length": "179.5 in"}),
])
def test_first_value_is_the_one_printed_for_the_vehicle(name, expect):
    found = read(name)
    assert {k: (values(found, k) or [None])[0] for k in expect} == expect


def test_another_model_in_the_same_book_gets_its_own_values():
    found = read("bmw", "2021 BMW M550i 4.4L")
    assert values(found, "gvwr")[0] == "5578"
    assert values(found, "oil_type") == ["0W-30"]      # the book says 0W-20 is not for this engine


def test_values_of_another_engine_are_left_out():
    # The 6.2L Tahoe takes another coolant amount, and the book sends it to the oil fill cap for the grade.
    assert values(read("tahoe", "2024 Chevrolet Tahoe 6.2L"), "coolant_capacity") == ["15.1 qt (14.3 L)"]
    assert values(read("tahoe", "2024 Chevrolet Tahoe 6.2L"), "engine_code") == ["L87"]


def test_kia_turbo_engine_gets_its_own_oil():
    found = read("kia", "2014 Kia Forte Koup 1.6L")
    assert values(found, "oil_type") == ["5W-30 (API SM)"] and values(found, "oil_capacity") == ["4.75 qt (4.5 L)"]


def test_what_looks_like_a_value_but_is_not():
    corolla, tahoe = read("corolla"), read("tahoe")
    assert not any("FMVSS" in v for v in values(corolla, "brake_fluid_type"))
    assert "bulb_low_beam" not in corolla               # "Low beams 176" is a page number
    assert "payload_capacity" not in tahoe              # the worked example every US manual prints
    assert "gvwr" not in read("nissan")                 # the 7,250 lb of the worked towing example
    assert "towing_capacity" not in tahoe               # only the tongue weight is printed


def test_repair_leaves_an_ordinary_document_alone():
    pages = ["Engine oil\nUse 0W-20.", "On\nthe road"]
    assert car_specs.repair(pages) == pages
