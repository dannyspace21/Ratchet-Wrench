"""Owner's manual -> proposed fluid specs (synthetic manual pages in common layouts)."""

from app.manual_specs import find_specs

TOYOTA_STYLE = [
    "Introduction\nRead this manual carefully.",
    "4-3. Driving tips\nUse engine oil that meets the recommendations. Change the oil regularly.",
    """9-1. Specifications
Maintenance data (fuel, oil level, etc.)
Engine
Model 2GR-FSE
Lubrication system
Oil capacity (Drain and refill — reference*)
With filter
5.7 L (6.0 qt., 5.0 Imp. qt.)
Engine oil selection
Toyota Genuine Motor Oil SAE 0W-20 API SN, ILSAC GF-5 multigrade engine oil is used in your vehicle.
Cooling system
Capacity
9.0 L (9.5 qt., 7.9 Imp. qt.)
Coolant type
Use either of the following: Toyota Super Long Life Coolant or similar high quality ethylene glycol-based coolant
Automatic transmission
Fluid capacity 8.4 L (8.9 qt.)
Fluid type Toyota Genuine ATF WS
Brakes
Fluid type SAE J1703 or FMVSS No.116 DOT 3
Fuel tank capacity 66 L (17.4 gal., 14.5 Imp. gal.)
Spark plugs
Make DENSO FK20HR-A8
Tires and wheels
Lug nut torque 76 ft·lbf (103 N·m)""",
    "In an emergency, if 0W-20 oil is not available, SAE 5W-20 engine oil may be used.",
]

KIA_STYLE = [
    """Recommended lubricants and capacities
Engine oil (drain and refill) with oil filter: 4.0 L (4.23 US qt.)
Recommended engine oil viscosity SAE 5W-20, API SN or above.
Engine coolant capacity: 6.5 L (6.87 US qt.)
Engine coolant: Mixture of antifreeze and water (ethylene glycol-based coolant for aluminum radiator)
Automatic transaxle fluid: SK ATF SP-IV, Hyundai Genuine ATF SP-IV
Brake/clutch fluid: FMVSS 116 DOT-3 or DOT-4
Fuel tank capacity 50 L (13.2 US gal.)""",
]


def _by_key(pages):
    return {s["key"]: s for s in find_specs(pages)}


def test_toyota_style_table():
    got = _by_key(TOYOTA_STYLE)
    assert got["oil_type"]["options"][0]["value"] == "0W-20 (API SN)"
    assert got["oil_type"]["options"][0]["page"] == 3
    # The emergency alternative is offered too, but ranked after the spec page's value.
    assert any(o["value"] == "5W-20" for o in got["oil_type"]["options"][1:])
    assert got["oil_capacity"]["options"][0]["value"] == "5.7 L (6.0 qt., 5.0 Imp. qt.)"
    assert got["coolant_capacity"]["options"][0]["value"].startswith("9.0 L")
    assert got["coolant_type"]["options"][0]["value"] == "Toyota Super Long Life Coolant"
    assert got["transmission_fluid_type"]["options"][0]["value"] == "ATF WS"
    assert got["transmission_fluid_capacity"]["options"][0]["value"].startswith("8.4 L")
    assert got["brake_fluid_type"]["options"][0]["value"] == "DOT 3"
    assert got["fuel_capacity"]["options"][0]["value"].startswith("66 L")
    assert got["spark_plug_part"]["options"][0]["value"] == "DENSO FK20HR-A8"
    assert got["lug_nut_torque"]["options"][0]["value"] == "76 ft-lb"
    # Every proposal says where it came from.
    for s in got.values():
        assert all(o["page"] >= 1 and o["snippet"] for o in s["options"])


def test_kia_style_sentences():
    got = _by_key(KIA_STYLE)
    assert got["oil_capacity"]["options"][0]["value"].startswith("4.0 L")
    assert got["oil_type"]["options"][0]["value"] == "5W-20 (API SN)"
    assert got["coolant_capacity"]["options"][0]["value"].startswith("6.5 L")
    assert got["transmission_fluid_type"]["options"][0]["value"] == "ATF SP-IV"
    assert got["brake_fluid_type"]["options"][0]["value"] == "DOT 3"
    assert got["fuel_capacity"]["options"][0]["value"].startswith("50 L")


def test_nothing_is_invented():
    assert find_specs(["Welcome to your new vehicle.", "Adjusting the mirrors.", ""]) == []
    # Words without a value next to them don't produce a proposal.
    assert "oil_type" not in _by_key(["Check the engine oil level regularly."])


def _manual_pdf(pages):
    from fpdf import FPDF

    pdf = FPDF()
    pdf.set_font("Helvetica", size=10)
    for text in pages:
        pdf.add_page()
        for line in text.splitlines():
            pdf.multi_cell(0, 5, line.replace("—", "-").replace("·", "."), new_x="LMARGIN", new_y="NEXT")
    return bytes(pdf.output())


def test_scan_and_apply_through_the_api(client, admin):
    from conftest import make_vehicle

    v = make_vehicle(client, admin, year=2015)
    client.post("/api/specs", headers=admin, json={"vehicle_id": v["id"], "key": "oil_type", "value": "5W-30", "source": "user"})
    r = client.post(f"/api/vehicles/{v['id']}/manual/scan", headers=admin,
                    files={"file": ("manual.pdf", _manual_pdf(TOYOTA_STYLE), "application/pdf")})
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["pages"] == 4 and body["attachment"]["category"] == "manual"
    found = {s["key"]: s for s in body["specs"]}
    assert found["oil_type"]["options"][0]["value"] == "0W-20 (API SN)" and found["oil_type"]["current"] == "5W-30"
    assert found["brake_fluid_type"]["options"][0]["value"] == "DOT 3"
    # Scanning the saved manual again works without uploading it.
    again = client.post(f"/api/vehicles/{v['id']}/manual/scan", headers=admin, data={"attachment_id": body["attachment"]["id"]})
    assert again.status_code == 200 and again.json()["specs"] == body["specs"]
    # Only approved values are saved, labelled "From owner's manual".
    saved = client.post(f"/api/vehicles/{v['id']}/manual/apply", headers=admin,
                        json={"fields": [{"key": "oil_type", "value": "0W-20 (API SN)"}, {"key": "brake_fluid_type", "value": "DOT 3"}]})
    assert saved.status_code == 200
    specs = {s["key"]: s for s in client.get(f"/api/specs?vehicle_id={v['id']}", headers=admin).json()}
    assert specs["oil_type"]["value"] == "0W-20 (API SN)" and specs["oil_type"]["source"] == "manual"
    assert specs["brake_fluid_type"]["source"] == "manual" and "coolant_type" not in specs


def test_scan_needs_a_pdf(client, admin):
    from conftest import make_vehicle

    v = make_vehicle(client, admin)
    assert client.post(f"/api/vehicles/{v['id']}/manual/scan", headers=admin).status_code == 400
    r = client.post(f"/api/vehicles/{v['id']}/manual/scan", headers=admin, files={"file": ("x.pdf", b"not a pdf at all", "application/pdf")})
    assert r.status_code == 415


def test_value_from_the_next_section_is_not_offered():
    pages = ["Specifications\nEngine oil\nOil capacity with filter 5.7 L (6.0 qt)\nCooling system\nCoolant capacity 9.1 L (9.6 qt)\n"
             "Coolant type Toyota Super Long Life Coolant\nAutomatic transmission\nFluid capacity 8.4 L (8.9 qt)"]
    got = {s["key"]: [o["value"] for o in s["options"]] for s in find_specs(pages)}
    assert got["oil_capacity"] == ["5.7 L (6.0 qt)"]
    assert got["coolant_capacity"] == ["9.1 L (9.6 qt)"]
    assert got["transmission_fluid_capacity"] == ["8.4 L (8.9 qt)"]


def test_catalog_lists_the_same_specs_as_the_manual_reader():
    import json
    from pathlib import Path
    from app.manual_specs import RULES
    cat = json.loads((Path(__file__).resolve().parents[2] / "catalog" / "catalog.json").read_text(encoding="utf-8"))
    assert sorted(cat["manual_specs"]) == sorted(RULES)
    assert set(cat["manual_specs"]) <= {s["key"] for s in cat["specs"]}


def test_weights_from_the_manual():
    pages = ["Vehicle specifications\nGross vehicle weight rating (GVWR) 5,000 lb (2,268 kg)\n"
             "Gross axle weight rating, front 2,535 lb (1,150 kg)\nGross axle weight rating, rear 2,205 lb (1,000 kg)"]
    got = {s["key"]: s["options"][0]["value"] for s in find_specs(pages)}
    assert (got["gvwr"], got["gawr_front"], got["gawr_rear"]) == ("5000", "2535", "2205")


TOYOTA_TABLE = """Specifications
Tires and wheels
Tire size 235/40R19 96W
Tire inflation pressure (Recommended cold tire inflation pressure)
Front 240 kPa (2.4 kgf/cm2 or bar, 35 psi)
Rear 240 kPa (2.4 kgf/cm2 or bar, 35 psi)
Spare tire T155/70D18 420 kPa (60 psi)
Wheel size 19 x 8J
Lug nut torque 103 N·m (76 ft·lbf)
Battery
Type 55D23L
Wiper blades
Driver side 650 mm (26 in.)
Passenger side 400 mm (16 in.)
Seating capacity 4 persons
Fuel: Unleaded gasoline, Octane Rating 91 [Research Octane Number 96] or higher
Curb weight 3,748 lb (1,700 kg)
Wheelbase 2,730 mm (107.5 in.)
Power steering fluid: Not applicable (electric)
Oil filter part number 04152-YZZA1"""

KIA_SENTENCES = """Lubricants and capacities
Windshield wiper blades: driver's 24 in. (600 mm), passenger's 16 in. (400 mm)
Tire size: front 225/40R18 92Y, rear 255/35R18 94Y
Tire pressure (cold): Front and rear 36 psi (250 kPa)
Battery: Group 47 (H5) AGM"""

MOTORCYCLE = """Specifications
Drive chain: DID 520VX3, 114 links
Front sprocket 15T  Rear sprocket 45T
Chain slack 25 - 35 mm (1.0 - 1.4 in)
Fork oil: Kawasaki KHL15-10 (10W)
Tire size front 120/70ZR17 M/C (58W) rear 180/55ZR17 M/C (73W)"""


def _first(pages):
    return {s["key"]: s["options"][0]["value"] for s in find_specs(pages)}


def _all(pages):
    return {s["key"]: [o["value"] for o in s["options"]] for s in find_specs(pages)}


def test_tires_wipers_battery_and_more_from_a_spec_table():
    got = _first([TOYOTA_TABLE])
    assert got["tire_size_front"] == got["tire_size_rear"] == "235/40R19 96W"   # one size = all four
    assert got["tire_size_spare"] == "T155/70D18"
    assert got["tire_pressure_front"] == got["tire_pressure_rear"] == "35 psi"
    assert got["rim_size_front"] == "19 x 8J"
    assert got["wiper_size_driver"] == "26 in" and got["wiper_size_passenger"] == "16 in"
    assert got["battery_group"] == "55D23L"
    assert got["lug_nut_torque"] == "76 ft-lb"           # ft-lb preferred over N·m
    assert got["seating_capacity"] == "4" and got["fuel_type"] == "91 octane"
    assert got["curb_weight"] == "3748 lb" and got["wheelbase"] == "107.5 in"
    assert got["oil_filter_part"] == "04152-YZZA1"
    assert "power_steering_fluid_type" not in got        # "Not applicable" is not a fluid


def test_front_and_rear_and_driver_and_passenger_are_kept_apart():
    got = _first([KIA_SENTENCES])
    assert got["tire_size_front"] == "225/40R18 92Y" and got["tire_size_rear"] == "255/35R18 94Y"
    assert got["tire_pressure_front"] == got["tire_pressure_rear"] == "36 psi"
    assert got["wiper_size_driver"] == "24 in" and got["wiper_size_passenger"] == "16 in"
    assert got["battery_group"] == "Group 47"
    assert "tire_size_spare" not in got


def test_motorcycle_manual():
    got = _all([MOTORCYCLE])
    assert got["chain_size"] == ["520 x 114"]
    assert got["sprocket_front"] == ["15"] and got["sprocket_rear"] == ["45"]
    assert got["chain_slack"] == ["25 - 35 mm"]
    assert got["fork_oil_type"] == ["10W"]               # not the tire's "58W" on the next line
    assert got["tire_size_rear"] == ["180/55ZR17 73W"]


CAR_EXTRAS = """Specifications
Light bulbs
Headlights Low beam H11 55W  High beam 9005 60W
Front fog lights H16 19W
Front turn signal lights 7444NA 28/8W
Rear turn signal lights 7440A 21W
Stop/tail lights 7443 21/5W
Back-up lights 921 16W
License plate lights 168 5W
Interior light LED
Air conditioning system refrigerant: HFO-1234yf (R-1234yf), 450 ± 25 g (15.9 ± 0.9 oz)
Spark plug: DENSO FK20HBR11, gap 1.0 - 1.1 mm
Battery: Group 24F, 650 CCA
Washer fluid capacity 4.5 L (4.8 qt)
Manual transmission oil: 75W-90 GL-4, capacity 2.2 L (2.3 qt)
Automatic transmission fluid ATF WS
Front differential oil 75W-85 GL-5
Rear differential oil 75W-90 GL-5
Transfer case oil 75W GL-5
Maximum trailer weight 3,500 lb (1,588 kg)
Vehicle capacity weight 850 lbs (385 kg)"""

BIKE_TORQUES = """Specifications
Valve clearance (cold) IN 0.10 - 0.20 mm EX 0.20 - 0.30 mm
Idle speed 1,300 ± 100 r/min
Torque
Front axle 108 N·m (80 ft·lbf)
Rear axle nut 127 N·m (94 ft·lbf)
Engine oil drain bolt 30 N·m (22 ft·lbf)
Brake pad lining wear limit 1 mm"""


def test_bulbs_refrigerant_and_drivetrain_oils():
    got = _all([CAR_EXTRAS])
    bulbs = {k: got[k][0] for k in got if k.startswith("bulb_")}
    assert bulbs == {"bulb_low_beam": "H11", "bulb_high_beam": "9005", "bulb_fog": "H16", "bulb_turn_front": "7444NA",
                     "bulb_turn_rear": "7440A", "bulb_brake_tail": "7443", "bulb_reverse": "921", "bulb_license": "168"}
    assert got["ac_refrigerant"] == ["R-1234yf, 450 g"]
    assert got["spark_plug_gap"] == ["1.0–1.1 mm"] and got["battery_cca"] == ["650 CCA"]
    assert got["washer_fluid_capacity"] == ["4.5 L (4.8 qt)"]
    assert got["manual_transmission_oil_type"] == ["75W-90 GL-4"] and got["manual_transmission_oil_capacity"] == ["2.2 L (2.3 qt)"]
    assert got["transmission_fluid_type"] == ["ATF WS"]                     # the manual gearbox isn't mixed in
    assert got["front_differential_fluid_type"] == ["75W-85 GL-5"]
    assert got["differential_fluid_type"] == ["75W-90 GL-5"]               # rear, not the front one
    assert got["transfer_case_fluid_type"] == ["75W GL-5"]
    assert got["towing_capacity"] == ["3500 lb"] and got["payload_capacity"] == ["850 lb"]


def test_motorcycle_torques_valves_and_idle():
    got = _first([BIKE_TORQUES])
    assert (got["front_axle_torque"], got["rear_axle_torque"], got["drain_bolt_torque"]) == ("80 ft-lb", "94 ft-lb", "22 ft-lb")
    assert got["valve_clearance_intake"] == "0.10–0.20 mm" and got["valve_clearance_exhaust"] == "0.20–0.30 mm"
    assert got["idle_speed"] == "1300 ± 100 rpm" and got["brake_pad_wear_limit"] == "1 mm"


def test_vin_values_beat_the_owners_manual(client, admin):
    """A spec from the VIN is never replaced by one from the owner's manual (even a newer one); your own edits still can."""
    from conftest import make_vehicle

    v = make_vehicle(client, admin)
    client.post(f"/api/vehicles/{v['id']}/apply-specs?source=vin", headers=admin, json={"fields": [{"key": "curb_weight", "value": "3858 lb"}]})
    scan = client.post(f"/api/vehicles/{v['id']}/manual/scan", headers=admin, data={"text": "Curb weight 3,748 lb (1,700 kg)\nCoolant type Toyota Super Long Life Coolant"}).json()
    cw = next(s for s in scan["specs"] if s["key"] == "curb_weight")
    assert cw["current"] == "3858 lb" and cw["current_source"] == "vin" and cw["locked"] is True
    client.post(f"/api/vehicles/{v['id']}/manual/apply", headers=admin, json={"fields": [{"key": "curb_weight", "value": "3748 lb"},
                                                                                       {"key": "coolant_type", "value": "Toyota Super Long Life Coolant"}]})
    # Phone sync with a NEWER manual value: still refused.
    client.post("/api/sync", headers=admin, json={"specs": [{"id": "6d1f0a0e-4a5b-4c3d-9e8f-000000000001", "vehicle_id": v["id"], "key": "curb_weight",
                                                         "value": "3700 lb", "source": "manual", "updated_at": "2099-01-01T00:00:00Z"}]})
    specs = {s["key"]: s for s in client.get(f"/api/specs?vehicle_id={v['id']}", headers=admin).json()}
    assert specs["curb_weight"]["value"] == "3858 lb" and specs["curb_weight"]["source"] == "vin"
    assert specs["coolant_type"]["source"] == "manual"
    # You can still change it yourself.
    client.patch(f"/api/specs/{specs['curb_weight']['id']}", headers=admin, json={"value": "3900 lb", "source": "user"})
    assert {s["key"]: s["value"] for s in client.get(f"/api/specs?vehicle_id={v['id']}", headers=admin).json()}["curb_weight"] == "3900 lb"


# Real manuals write "drivers seat", "passengers", "driver’s side" (curly apostrophe): these used to crash the reader (Error 500, issues #8 and #12).
DRIVERS_WORDS = """Specifications
Windshield wiper blades: drivers 26 in. (650 mm), passengers 16 in. (400 mm)
Tire pressure (cold): Front and rear 35 psi (240 kPa)
The drivers seat and passengers seat adjust electrically.
Wiper blade, driver’s side 24 in. (600 mm), passenger’s side 16 in. (400 mm)"""


def test_drivers_and_passengers_without_apostrophes_do_not_crash():
    got = _first([DRIVERS_WORDS])
    assert got["wiper_size_driver"] == "26 in" and got["wiper_size_passenger"] == "16 in"
    assert got["tire_pressure_front"] == got["tire_pressure_rear"] == "35 psi"


def _real_lexus():
    import json
    from pathlib import Path

    return json.loads((Path(__file__).parent / "real_lexus_excerpts.json").read_text(encoding="utf-8"))["pages"]


def test_real_lexus_manual_pages_give_the_right_values():
    """Real text from the 2015 Lexus RC 350 manual (issue #8): every value below was checked by eye against the page."""
    pages = _real_lexus()
    got = _all(list(pages.values()))
    first = {k: v[0] for k, v in got.items()}
    # fluids and capacities
    assert first["oil_type"] == "0W-20 (ILSAC GF-5)" and got["oil_type"] == ["0W-20 (ILSAC GF-5)", "5W-30 (ILSAC GF-5)"]
    assert first["oil_capacity"] == "6.6 qt" and first["fuel_capacity"] == "17.5 gal"
    assert first["coolant_type"] == "Toyota Super Long Life Coolant" and first["coolant_capacity"] == "10.3 qt"
    assert first["transmission_fluid_type"] == "ATF WS" and first["brake_fluid_type"] == "DOT 3"
    assert first["differential_fluid_type"] == "75W-85 GL-5"
    # the spark plug is the maker's code, NOT the model name "RC350"; its gap is the line under it
    assert got["spark_plug_part"] == ["DENSO FK20HBR11", "DENSO FK20HBR-J8"]
    assert got["spark_plug_gap"] == ["1.1 mm", "0.8 mm"]
    # tires: letter-spaced heading "Ti r e  s i z e", "(spare)" on the same line, Front:/Rear:/Spare: lines under the heading
    assert "235/45R18 94Y" in got["tire_size_front"] and "235/45R18 94Y" in got["tire_size_rear"]
    assert "T155/70D17" in got["tire_size_spare"] and "T145/70D18" in got["tire_size_spare"]
    assert first["tire_pressure_front"] == "35 psi" and "35 psi" in got["tire_pressure_rear"] and first["tire_pressure_spare"] == "60 psi"
    assert "19 psi" not in sum((got[k] for k in got if k.startswith("tire_pressure")), [])   # "below 19 psi" is a warning
    assert first["lug_nut_torque"] == "76 ft-lb"                                               # "76  f t •lbf"
    # bulbs: the real table, and none of the index page numbers / "(→P. 211)" cross-references / "LED headlight system" remarks
    assert got["bulb_turn_front"] == ["7444NA"] and got["bulb_reverse"] == ["921"]
    assert not {"bulb_high_beam", "bulb_fog", "bulb_brake_tail", "bulb_license", "bulb_low_beam"} & set(got)
    # a definition ("GVWR of 10,000 lb. or less") isn't the car's GVWR; "Normal occupant weight 150 lb" isn't a payload
    assert "gvwr" not in got
    assert got["payload_capacity"][0] == "700 lb" and "150 lb" not in got["payload_capacity"]
    assert got["wheelbase"] == ["107.5 in"] and got["brake_pad_wear_limit"] == ["1.0 mm"]


def test_unkern_only_joins_letter_spaced_headings():
    from app.manual_specs import unkern

    assert unkern("Ti r e  s i z e 235/45R18 94Y, T155/70D17 110M (spare)") == "Tire  size 235/45R18 94Y, T155/70D17 110M (spare)"
    assert unkern("RC350 RC F") == "RC350 RC F"
    assert unkern("If it is a no go") == "If it is a no go"           # ordinary short words stay words
    assert unkern("Ig n i t i o n  s y s t e m") == "Ignition  system"


def _real_mazda():
    import json
    from pathlib import Path
    return json.loads((Path(__file__).parent / "real_mazda_excerpts.json").read_text(encoding="utf-8"))["pages"]


def test_real_mazda6_oil_grade_per_engine_and_fl22_coolant():
    """Real 2021 Mazda6 manual: the oil grade depends on the engine, so each option says which engine (and region) the manual names it for;
    the coolant is Mazda's coded "FL-22"."""
    res = {s["key"]: s for s in find_specs(_real_mazda())}
    oil = {o["value"]: o["snippet"] for o in res["oil_type"]["options"]}
    assert "0W-20" in oil and "5W-30" in oil
    # 0W-20 is the U.S.A./Canada 2.5; 5W-30 is for the 2.5T (and appears for the 2.5 elsewhere); each says so.
    assert oil["0W-20"].startswith("SKYACTIV-G 2.5 (U.S.A., Canada) — ")
    assert oil["5W-30"].startswith("SKYACTIV-G 2.5T; SKYACTIV-G 2.5 — ")
    assert "  " not in oil["0W-20"] and "  " not in oil["5W-30"]            # tidy labels
    # nothing is guessed: a grade the manual doesn't tie to a named engine gets no engine label
    assert "SKYACTIV-D" not in " ".join(oil.values()).split(" — ")[0]
    cap = {o["value"]: o["snippet"] for o in res["oil_capacity"]["options"]}
    assert cap["4.5 L (4.8 US qt, 4.0 Imp qt)"].startswith("SKYACTIV-G 2.5 — ")
    assert cap["4.8 L (5.1 US qt, 4.2 Imp qt)"].startswith("SKYACTIV-G 2.5T — ")
    assert cap["5.1 L (5.4 US qt, 4.5 Imp qt)"].startswith("SKYACTIV-D 2.2 — ")
    assert [o["value"] for o in res["coolant_type"]["options"]] == ["FL-22"]
    assert res["brake_fluid_type"]["options"][0]["value"] == "DOT 3"
    assert res["transmission_fluid_type"]["options"][0]["value"] == "ATF FZ"


def test_fl22_is_found_on_a_plain_line_and_other_coolants_still_work():
    assert {s["key"]: s["options"][0]["value"] for s in find_specs(["Specifications\nCoolant FL-22 type\n"])}["coolant_type"] == "FL-22"
    assert {s["key"]: s["options"][0]["value"] for s in find_specs(["Engine coolant: Toyota Super Long Life Coolant\n"])}["coolant_type"] == "Toyota Super Long Life Coolant"
    assert "coolant_type" not in {s["key"] for s in find_specs(["Coolant temperature gauge FL 220 is shown\n"])}   # not a code


def test_real_ducati_manual_pages_give_fluids_pads_and_chain():
    """Real text from the Ducati Monster 696 manual: labels and values on separate lines, and a fluids table with bare litres."""
    import json
    from pathlib import Path

    got = _all(json.loads((Path(__file__).parent / "real_ducati_excerpts.json").read_text(encoding="utf-8"))["pages"])
    assert got["fork_oil_type"] == ["SHELL - Advance Fork 7.5 or Donax TA"] and got["fork_oil_capacity"] == ["538±2.5 cm³ (per leg)"]
    assert got["brake_fluid_type"] == got["clutch_fluid_type"] == ["DOT 4"]
    assert got["fuel_capacity"] == ["15 L"] and got["oil_capacity"] == ["3.1 L"]      # not the 3.5 litre reserve
    assert got["brake_pad_front"] == got["brake_pad_rear"] == ["FERIT I/D 450 FF"] and got["brake_pad_wear_limit"] == ["1 mm"]
    assert got["chain_size"] == ["DID 520 V6 x 108"] and got["chain_slack"] == ["46 - 48 mm"]
    assert got["sprocket_front"] == ["15"] and got["sprocket_rear"] == ["45"]          # not the clutch's 33/61


# The same maker's older wording: everything on one line, different front and rear pads, litres without a unit.
DUCATI_OLDER = """Fuel, lubricants and other fluids Type dm3 (liters)
Oil sump and oil filter SHELL Advance Ultra 4 3.8
Front fork SHELL-Advance Fork 7.5 or Donax TA 0.492 (each leg)
Brakes
Front
Friction material: TOSHIBA TT 2802
Rear
Friction material: FERIT I/D 450 FF.
Front/rear sprocket ratio: 15/37.
Transmission from gearbox to rear wheel by chain
Make:DID Type: 525 HV. Size: 5/8"x5/16" Links:100."""


def test_older_ducati_wording():
    got = _all([DUCATI_OLDER])
    assert got["oil_capacity"] == ["3.8 L"] and got["fork_oil_capacity"] == ["0.492 L (per leg)"]
    assert got["brake_pad_front"] == ["TOSHIBA TT 2802"] and got["brake_pad_rear"] == ["FERIT I/D 450 FF"]
    assert got["chain_size"] == ["DID 525 HV x 100"] and got["sprocket_rear"] == ["37"]


def test_chain_and_pad_words_without_a_value_give_nothing():
    got = _all(["Check the drive chain tension, alignment and lubrication 12 24 36\nCheck the brake pads. Renew if necessary\n"
                "Change the clutch and brake fluid 36\nChange the front fork oil 48\nFriction material on brake pads needs correct break-in"])
    assert not {k for k in got if k.startswith(("chain", "brake", "clutch", "fork", "sprocket"))}
