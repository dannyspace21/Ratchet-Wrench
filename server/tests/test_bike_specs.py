"""The motorcycle part of the owner's-manual reader (bike_specs.py, D183)."""
import json
from pathlib import Path

from app.manual_specs import find_specs

DUCATI = json.loads((Path(__file__).parent / "real_ducati_excerpts.json").read_text(encoding="utf-8"))["pages"]

# The way each maker writes it (short lines in the style of their manuals; not whole pages).
YAMAHA_STYLE = """Specifications
Drive chain slack:
51.0–56.0 mm (2.01–2.20 in)
Clutch lever free play:
5.0–10.0 mm (0.20–0.39 in)
Throttle grip free play: 3.0–5.0 mm (0.12–0.20 in)
Front tire:
Type:
Tubeless
Size:
120/70 ZR17M/C (58W)
Rear tire:
Size:
180/55 ZR17M/C (73W)
Front wheel:
Rim size:
17M/C x MT3.50
Front brake:
Type:
Hydraulic dual disc brake
Specified brake fluid:
DOT 4
Front suspension:
Recommended oil:
Yamaha Suspension Oil G10
Battery:
Model:
YTZ10S
Voltage, capacity:
12 V, 8.6 Ah (10 HR)"""

KTM_STYLE = """Technical data - chassis
Fork oil per fork leg 600 ml (20.29 fl. oz.) Fork oil (SAE 4) (48601166S1)
Brake discs - wear limit
Front 2.5 mm (0.098 in)
Rear 3.5 mm (0.138 in)
Secondary ratio 14:50
Chain tension 55 … 58 mm (2.17 … 2.28 in)
Battery YTX5L-BS Battery voltage: 12 V"""

# Lines copied from the makers' real manuals: Kawasaki Ninja 400, Triumph Street Triple, BMW S 1000 XR and R 1200 GS Adventure.
KAWASAKI_REAL = """Specifications
Wheelbase 1370mm(53.94 in.)
Spark Plug: Type NGK LMAR9G
Gap 0.7 \uf07e 0.8 mm (0.028 \uf07e 0.031 in.)
Final Reduction Ratio 2.929 (41/14)
Gear Ratio: 1st 2.929 (41/14)
Rim Size: Front 17M/C × MT3.00
Rear 17M/C × MT4.00
Fuel Tank Capacity 14 L (3.7 US gal)
Brake Fluid: Front DOT3 or 4
Rear DOT4
Battery 12 V 8 Ah (10 HR)
Turn Signal Light Front 12 V 10 W (RY10W)
Rear 12 V 10 W (WY10W)
License Plate Light 12 V 5 W (W5W)
Engine Oil Capacity
1.6 L (1.7 US qt)
[when filter is not removed]
2.0 L (2.1 US qt)
[when filter is removed]
Throttle Grip Free Play
2 \uf07e 3mm(0.08 \uf07e 0.12 in.)
Drive Chain Slack
Standard: 20 \uf07e 30 mm (0.8 \uf07e 1.2 in.)
Tightening Torque
Axle Nut:
98 N·m (10 kgf·m, 72 ft·lb)
Lining Thickness Service Limit
Front 1.0 mm (0.04 in.)
Rear 1.5 mm (0.06 in.)
Brake light switch operation 126"""

TRIUMPH_REAL = """Specifications
Engine Oil Capacities:
Dry Fill 3.40 litres
Oil/Filter Change 3.00 litres
Oil Change Only 2.80 litres
Coolant Type Triumph HD4X Hybrid OAT coolant
Tank Capacity (motorcycle upright) 17.4 litres
Spark Plug NGK CR9EIA9
Spark Plug Gap 0.9 mm
Gap Tolerance +0.00/-0.1 mm
Final Drive Chain RK XW-ring, 118 link
Primary Drive Ratio 1.85:1 (76/41)
Final Drive Ratio 2.88:1 (46/16)
Tyre Pressures (Cold):
Front 2.34 bar (34 lb/in²)
Rear 2.9 bar (42 lb/in²)
Battery Type YTX-9BS
Battery Rating 12 Volt, 8 Ah
Rear Wheel Spindle Nut 110 Nm
Drive Chain Chain spray suitable for XW-ring chains
The vertical movement of the drive
chain must be in the range of 20 to
30 mm.
If the length exceeds the maximum
service limit of 319 mm, the chain
must be replaced. Measure the length of 20 links.
Licence Plate Light 186"""

BMW_REAL = """Technical data
Type of front brake Twin disc brake, dia-
meter 320 mm, 4-piston
Brake-pad material, front Sintered metal
Brake disc thickness, front 4.5 mm, When new
min 4.0 mm, Wear limit
Brake-pad material, rear Organic material
Brake disc thickness, rear 5 mm, When new
min 4.5 mm, Wear limit
Front-wheel rim size 3.50" x 17"
Front tire designation 120/70 - 19
Usable fuel quantity
Approx. 7.9 gal (Approx. 30 l)
Battery voltage 12 V
Battery capacity 12 Ah
Transmission gear ratios 1.000 (60:60 teeth), Primary gear ratio 1.650 (33:20 teeth)
Bulbs for flashing turn indicators, front RY10W / 12 V / 10 W"""

HONDA_REAL = """Specifications
Curb weight CBR500R 419 lb (190 kg) CBR500RA 423 lb (192 kg)
Maximum weight
capacity *1 370 lb (168 kg)
Tank capacity 4.52 US gal (17.1 L)
Battery YTZ8V 12 V- 7.0 Ah (10 HR)
■ Service Data
Tire size Front 120/70ZR17M/C (58W) Rear 160/60ZR17M/C (69W)
Tire air pressure Front 36 psi (250 kPa, 2.50 kgf/cm2) Rear 42 psi (290 kPa, 2.90 kgf/cm2)
Minimum tread
depth
Front 0.06 in (1.5 mm)
Rear 0.08 in (2.0 mm)
Recommended
engine oil
API Service Classification SG or higher
except oils labeled as energy conserving or
resource conserving on the circular API
service label, SAE 10W-30, JASO T 903
standard MA, Pro Honda GN4 4-stroke
Engine oil
capacity
After draining 2.6 US qt (2.5 L)
After draining
& engine oil
filter change
2.9 US qt (2.7 L)
After
disassembly 3.4 US qt (3.2 L)
Recommended
coolant Pro Honda HP Coolant
Recommended
drive chain
lubricant
Pro Honda HP Chain Lube or equivalent
Drive chain slack 1 - 1 3/8 in (25 - 35 mm)
Standard drive
chain
DID520VF or RK520KLO2
No. of links 112
Drive sprocket 15T
Driven sprocket 41T
■ Bulbs
Headlight LED
Brake light/Taillight LED
Rear turn signal LED
License plate light 12 V-5 W"""

INDIAN_REAL = """Specifications
CAPACITIES
Radiator Coolant
2.4 qt
(2.3 l)
Engine Oil
5.0 qt
(4.7 l)
Fuel
6.0 gal
(22.7 l)
Fork oil
6.4 floz
(485 ml) per fork leg
Wet Weight (with Fuel/Fluids)
831 lb
(377 kg)
Front Wheel Size / Type
19” x 3.5” Cast
Front Tire Type / Size
130/60B19 66H / Metzeler® CruiseTec®
Rear Tire Type / Size
180/60R16 80H (I) / Metzeler® CruiseTec®
Front Brakes
Dual / 320 mm Semi-floating Rotor / 4 Piston Radial Caliper
Rear Brakes
Single / 298 mm Floating Rotor / 2 Piston Caliper
Idle RPM
900 RPM +/-
50 RPM
Spark Plug / Gap
NGK® LZMAR8AI-10
/ 0.039 in
(1.0 mm)
Belt Deflection
Model
Deflection @ 10 lbs force
Challenger
0.6 in
(15 mm) - New Belt
0.79 in
(20 mm) - Belt with 1000+ miles
Tighten rear axle nut to specification.
TORQUE
Axle Nut Torque:
65 ft-lbs
(88 N·m)
Do not hold the idle speed above 2500 RPM
Replace any tire with a tread depth of less than 1/16 in
(1.6 mm).
brake pads when the thinnest point of the friction material 2 has worn to 1.0 mm."""

INDIAN_CHIEF_REAL = """ALL MODELS
Engine Oil
6 qts. (5.7
l) with filter at oil change
Fuel
4.3 gal. (16.1
l)
Fork Oil
18.8 oz. (557
cc)
Idle RPM
800 +/- 50 RPM
Deflection @ 10 lbs force
Chief/ Sport Chief/ Chief Bobber/ Super Chief
1.1” (28 mm)"""

YAMAHA_REAL = """Specifications
Secondary reduction ratio:
2.688 (43/16)
Spark plug(s):
Manufacturer/model:
NGK/LMAR9E-J
Radiator (including all routes):
2.25 L (2.38 US qt, 1.98 Imp.qt)
Recommended coolant:
YAMALUBE or other high-quality eth-
ylene glycol antifreeze containing
corrosion inhibitors for aluminum en-
gines
Engine idling speed:
1200–1400 r/min
Tire air pressure (measured on cold
tires):
1 person:
Front:
250 kPa (2.50 kgf/cm2, 36 psi)
Rear:
290 kPa (2.90 kgf/cm2, 42 psi)
2 persons:
Front:
250 kPa (2.50 kgf/cm2, 36 psi)
Rear:
290 kPa (2.90 kgf/cm2, 42 psi)
Minimum tire tread depth (front and
rear):
1.6 mm (0.06 in)
3. Thoroughly lubricate the drive
chain with a special O-ring chain
lubricant.
Tightening torques:
Axle nut:
190 N·m (19 kgf·m, 140 lb·ft)
Bulb wattage:
Headlight:
LED
Front turn signal light:
LED
High beam indicator light:
LED"""

SUZUKI_REAL = """SPECIFICATIONS
Wheelbase ........................................................................... 1420 mm (55.9 in)
Curb mass ............................................................................   204 kg (450 lbs) ... GSX-R1000
  205 kg (452 lbs) ... GSX-R1000 (California)
  205 kg (452 lbs) ... GSX-R1000R
  206 kg (454 lbs) ... GSX-R1000R (California)
Final reduction ratio.............................................................. 2.647 (45/17)
Drive chain ........................................................................... DID525HV3, 120 links
Front tire size........................................................................ 120/70ZR17M/C (58W), tubeless
Rear tire size ........................................................................ 190/55ZR17M/C (75W), tubeless
Spark plug ............................................................................ NGK CR9EIA-9 or DENSO IU27D
Battery.................................................................................. 12V 31.0 kC(8.6 Ah)/10 HR
Front turn signal light............................................................ 12V 21W × 2
Rear turn signal light ............................................................ 12V 21W × 2
High beam indicator light...................................................... LED
Fuel tank...............................................................................  16.0 L (4.2 US gal)
Engine oil, oil change......................................................... 3100 ml (3.3 US qt)
With filter change ............................................. 3300 ml (3.5 US qt)
Coolant ................................................................................. 2450 ml (2.6 US qt)
Clutch cable play should be 10 – 15 mm
(0.4 – 0.6 in) measured at the clutch
lever end.
at the tire pressure (cold)
Front: 250 kPa
(2.50 kgf/cm2, 36 psi)
Rear: 290 kPa
(2.90 kgf/cm2, 42 psi)
Rear axle nut tightening torque:
100 N·m (10.0 kgf-m, 72.5 lbf-ft)
tires show visual evidence of damage,
such as cracks or cuts, or if tread depth
is less than 1.6 mm (0.06 in) front, 2.0
mm (0.08 in) rear.
Oil filter wrench (Part No. 09915-40620)
engine idle speed should be 1150 –
1350 r/min when the engine is warm.
BRAKES ...................................................7-47"""

BMW_STYLE = """Technical data
Brake-pad wear limit, front min 1.0 mm (Friction pad only, without backing plate)
Brake fluid, DOT4
Chain deflection 45...50 mm (Motorcycle with no weight applied, supported on its side stand)
Tyre pressure, front 2.5 bar (Tyre cold)
Tyre pressure, rear 2.9 bar (Tyre cold)"""

KAWASAKI_STYLE = """Maintenance and adjustment
Drive Chain Slack
Standard: 25 ~ 35 mm (1.0 ~ 1.4 in.)
Drive Chain 20-link Length
Standard: 317.5 ~ 318.2 mm (12.50 ~ 12.53 in.)
Service Limit: 323 mm (12.7 in.)
Fork oil level 98 ±2 mm (3.86 ±0.08 in.)"""

HARLEY_STYLE = """Capacities
Primary chaincase lubricant 0.95 L (32 fl oz)
FORMULA+ TRANSMISSION AND PRIMARY CHAINCASE LUBRICANT
Final drive oil 75W-90 GL-5, 200 ml"""


def first(page, kind="motorcycle"):
    return {s["key"]: s["options"][0]["value"] for s in find_specs([page] if isinstance(page, str) else page, None, kind)}


def test_the_ducati_monster_from_daniels_report():
    got = first(DUCATI)
    want = {
        "fork_oil_type": "SHELL Advance Fork 7.5 or Donax TA", "fork_oil_capacity": "538 ± 2.5 cm³",
        "brake_fluid_type": "DOT 4", "clutch_fluid_type": "DOT 4", "oil_capacity": "3.1 L", "fuel_capacity": "15 L",
        "brake_pad_front": "FERIT I/D 450 FF", "brake_pad_rear": "FERIT I/D 450 FF", "brake_pad_wear_limit": "1 mm (rear)",
        "brake_caliper_front": "BREMBO P4.32 K, 4 Piston", "brake_caliper_rear": "P 34 C", "brake_disc_front": "320 mm", "brake_disc_rear": "245 mm",
        "chain_size": "DID 520 V6 x 107+1", "chain_slack": "46–48 mm", "chain_lube_type": "SHELL Advance Chain or Advance Teflon Chain",
        "sprocket_front": "15", "sprocket_rear": "45", "rear_axle_torque": "72 N·m",
        "tire_size_front": "120/60ZR17", "tire_size_rear": "160/60ZR17", "rim_size_front": "17 x 3.50", "rim_size_rear": "17 x 4.50",
        "tire_pressure_front": "30 psi (2.1 bar)", "tire_pressure_rear": "32 psi (2.2 bar)", "tread_depth_min": "2 mm",
        "spark_plug_part": "NGK DCPR8E", "battery_type": "12 V 10 Ah", "bulb_low_beam": "H7", "bulb_high_beam": "H1",
        "bulb_turn_front": "RY10W", "bulb_license": "C5W",
    }
    assert {k: got.get(k) for k in want} == want


def test_every_value_says_where_it_was_found():
    by_key = {s["key"]: s["options"][0] for s in find_specs(DUCATI, None, "motorcycle")}
    assert by_key["fork_oil_capacity"]["page"] == 6 and "538±2.5" in by_key["fork_oil_capacity"]["snippet"]
    assert "46 to 48 mm" in by_key["chain_slack"]["snippet"]


def test_the_clutch_ratio_is_not_the_sprockets():
    got = first("Transmission\nFront sprocket/clutch sprocket ratio:\n33/61.\nTotal gear ratios:\n1st 13/32")
    assert "sprocket_front" not in got and "sprocket_rear" not in got


def test_yamaha_layout():
    got = first(YAMAHA_STYLE)
    want = {"chain_slack": "51.0–56.0 mm", "clutch_lever_play": "5.0–10.0 mm", "throttle_play": "3.0–5.0 mm", "tire_size_front": "120/70ZR17 58W",
            "tire_size_rear": "180/55ZR17 73W", "rim_size_front": "17 x 3.50", "brake_fluid_type": "DOT 4", "fork_oil_type": "Yamaha Suspension Oil G10",
            "battery_type": "YTZ10S, 12 V 8.6 Ah"}
    assert {k: got.get(k) for k in want} == want
    assert "clutch_fluid_type" not in got   # a cable clutch


def test_ktm_layout():
    got = first(KTM_STYLE)
    want = {"fork_oil_type": "SAE 4", "fork_oil_capacity": "600 ml", "brake_disc_limit_front": "2.5 mm", "brake_disc_limit_rear": "3.5 mm",
            "sprocket_front": "14", "sprocket_rear": "50", "chain_slack": "55–58 mm", "battery_type": "YTX5L-BS"}
    assert {k: got.get(k) for k in want} == want


def test_bmw_layout():
    got = first(BMW_STYLE)
    want = {"brake_pad_wear_limit": "1.0 mm (front)", "brake_fluid_type": "DOT 4", "chain_slack": "45–50 mm",
            "tire_pressure_front": "36 psi (2.5 bar)", "tire_pressure_rear": "42 psi (2.9 bar)"}
    assert {k: got.get(k) for k in want} == want


def test_kawasaki_layout():
    got = first(KAWASAKI_STYLE)
    want = {"chain_slack": "25–35 mm", "chain_wear_limit": "323 mm", "fork_oil_level": "98 ± 2 mm"}
    assert {k: got.get(k) for k in want} == want


def test_harley_and_shaft_drive():
    got = first(HARLEY_STYLE)
    want = {"primary_oil_type": "FORMULA+", "primary_oil_capacity": "0.95 L", "final_drive_oil_type": "75W-90 GL-5", "final_drive_oil_capacity": "200 ml"}
    assert {k: got.get(k) for k in want} == want


def test_the_real_kawasaki_lines():
    got = first(KAWASAKI_REAL)
    want = {"wheelbase": "53.94 in", "spark_plug_gap": "0.7–0.8 mm", "sprocket_front": "14", "sprocket_rear": "41", "rim_size_front": "17 x 3.00",
            "rim_size_rear": "17 x 4.00", "fuel_capacity": "14 L (3.7 US gal)", "brake_fluid_type": "Front DOT 3 or 4, rear DOT 4",
            "battery_type": "12 V 8 Ah", "bulb_turn_front": "RY10W", "bulb_turn_rear": "WY10W", "bulb_license": "W5W",
            "oil_capacity": "2.0 L (2.1 US qt)", "throttle_play": "2–3 mm", "chain_slack": "20–30 mm", "rear_axle_torque": "72 ft-lb (98 N·m)",
            "brake_pad_wear_limit": "Front 1.0 mm, rear 1.5 mm"}
    assert {k: got.get(k) for k in want} == want
    assert "bulb_brake_tail" not in got   # 126 is a page number


def test_the_real_triumph_lines():
    got = first(TRIUMPH_REAL)
    want = {"oil_capacity": "3.00 litres", "coolant_type": "Triumph HD4X Hybrid OAT coolant", "fuel_capacity": "17.4 litres", "spark_plug_gap": "0.9 mm",
            "chain_size": "RK XW-ring, 118 links", "sprocket_front": "16", "sprocket_rear": "46", "tire_pressure_front": "34 psi",
            "tire_pressure_rear": "42 psi", "battery_type": "YTX-9BS, 12 V 8 Ah", "rear_axle_torque": "110 N·m", "chain_slack": "20–30 mm",
            "chain_lube_type": "Chain spray suitable for XW-ring chains"}
    assert {k: got.get(k) for k in want} == want
    assert "bulb_license" not in got   # 186 is a page number


def test_the_real_bmw_lines():
    got = first(BMW_REAL)
    want = {"brake_pad_front": "Sintered metal", "brake_pad_rear": "Organic material", "brake_disc_front": "320 mm", "brake_disc_limit_front": "4.0 mm",
            "brake_disc_limit_rear": "4.5 mm", "rim_size_front": "17 x 3.50", "tire_size_front": "120/70-19", "fuel_capacity": "7.9 gal (Approx. 30 l)",
            "battery_type": "12 V 12 Ah", "bulb_turn_front": "RY10W"}
    assert {k: got.get(k) for k in want} == want
    assert "sprocket_front" not in got   # a shaft-drive bike's gearbox ratios


def test_the_real_honda_lines():
    got = first(HONDA_REAL)
    want = {"payload_capacity": "370 lb", "curb_weight": "419 lb", "fuel_capacity": "4.52 US gal (17.1 L)", "battery_type": "YTZ8V, 12 V 7.0 Ah",
            "tire_pressure_front": "36 psi", "tire_pressure_rear": "42 psi", "tread_depth_min": "Front 1.5 mm, rear 2.0 mm",
            "oil_type": "10W-30 (JASO MA)", "oil_capacity": "2.9 US qt (2.7 L)", "coolant_type": "Pro Honda HP Coolant",
            "chain_lube_type": "Pro Honda HP Chain Lube", "chain_slack": "25–35 mm", "chain_size": "DID520VF or RK520KLO2, 112 links",
            "sprocket_front": "15", "sprocket_rear": "41", "bulb_low_beam": "LED", "bulb_high_beam": "LED", "bulb_brake_tail": "LED",
            "bulb_license": "12 V 5 W"}
    assert {k: got.get(k) for k in want} == want


def test_the_real_indian_lines():
    got = first(INDIAN_REAL)
    want = {"coolant_capacity": "2.4 qt (2.3 L)", "oil_capacity": "5.0 qt (4.7 L)", "fuel_capacity": "6.0 gal (22.7 L)",
            "fork_oil_capacity": "6.4 fl oz (485 mL) per leg", "curb_weight": "831 lb", "rim_size_front": "19 x 3.5",
            "tire_size_front": "130/60B19 66H", "tire_size_rear": "180/60R16 80H", "brake_disc_front": "320 mm", "brake_disc_rear": "298 mm",
            "idle_speed": "900 ± 50 rpm", "spark_plug_part": "NGK LZMAR8AI-10",
            "belt_deflection": "New belt 0.6 in (15 mm), used belt 0.79 in (20 mm)", "rear_axle_torque": "65 ft-lb (88 N·m)",
            "tread_depth_min": "1.6 mm", "brake_pad_wear_limit": "1.0 mm"}
    assert {k: got.get(k) for k in want} == want
    got = first(INDIAN_CHIEF_REAL)
    want = {"oil_capacity": "6 qt (5.7 L)", "fuel_capacity": "4.3 gal (16.1 L)", "fork_oil_capacity": "18.8 oz (557 cc)",
            "idle_speed": "800 ± 50 rpm", "belt_deflection": "1.1 in (28 mm)"}
    assert {k: got.get(k) for k in want} == want


def test_the_real_yamaha_lines():
    got = first(YAMAHA_REAL)
    want = {"sprocket_front": "16", "sprocket_rear": "43", "spark_plug_part": "NGK LMAR9E-J", "coolant_capacity": "2.25 L (2.38 US qt)",
            "coolant_type": "YAMALUBE or other high-quality ethylene glycol antifreeze", "idle_speed": "1200–1400 rpm",
            "tire_pressure_front": "36 psi", "tire_pressure_rear": "42 psi", "tread_depth_min": "1.6 mm",
            "chain_lube_type": "special O-ring chain lubricant", "rear_axle_torque": "140 ft-lb (190 N·m)", "bulb_low_beam": "LED",
            "bulb_turn_front": "LED"}
    assert {k: got.get(k) for k in want} == want


def test_the_real_suzuki_lines():
    got = first(SUZUKI_REAL)
    want = {"wheelbase": "55.9 in", "curb_weight": "450 lb", "sprocket_front": "17", "sprocket_rear": "45", "chain_size": "DID525HV3, 120 links",
            "tire_size_front": "120/70ZR17 58W", "tire_size_rear": "190/55ZR17 75W", "spark_plug_part": "NGK CR9EIA-9 or DENSO IU27D",
            "battery_type": "12 V 8.6 Ah", "bulb_turn_front": "12 V 21 W", "bulb_turn_rear": "12 V 21 W", "fuel_capacity": "4.2 US gal (16.0 L)",
            "oil_capacity": "3.5 US qt (3300 mL)", "coolant_capacity": "2.6 US qt (2450 mL)", "clutch_lever_play": "10–15 mm",
            "tire_pressure_front": "36 psi", "tire_pressure_rear": "42 psi", "rear_axle_torque": "72.5 ft-lb (100 N·m)",
            "tread_depth_min": "Front 1.6 mm, rear 2.0 mm", "idle_speed": "1150–1350 rpm"}
    assert {k: got.get(k) for k in want} == want
    assert "oil_filter_part" not in got   # that number is the wrench's
    assert "bulb_high_beam" not in got    # the dashboard's lamp


def test_a_car_is_read_as_before():
    assert find_specs(DUCATI) == find_specs(DUCATI, None, "car")
    assert "fork_oil_capacity" not in first(DUCATI, "car")
