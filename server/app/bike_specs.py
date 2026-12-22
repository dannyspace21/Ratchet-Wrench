"""
bike_specs.py — the motorcycle part of the owner's-manual reader.

Motorcycle manuals lay their data out differently from car manuals, so the
general rules in manual_specs.py miss most of it:

  * one fluids table with the unit in its heading ("… Type  dm3 (litres)") and
    rows named by the part ("Sump and filter", "Front fork", "Front/rear brake
    and clutch circuits");
  * technical data as heading / side / label / value, each on its own line
    ("Tyres" / "Front" / "Size:" / "120/60-ZR17.");
  * limits and adjustments inside sentences ("The distance should be within 46
    to 48 mm", "each pad must be at least 1 mm").

It is used only for vehicles saved as a motorcycle.  The rules of the general
reader hold here too: nothing is guessed, and every value keeps the page and
the line it was found on.

android/…/domain/BikeSpecs.kt is a line-for-line port: change both, and
regenerate catalog/manual_tests.json (tools/make_manual_tests.py).
"""

from __future__ import annotations

import re

LABELS = {
    "clutch_fluid_type": "Clutch fluid type", "fork_oil_capacity": "Fork oil amount (each leg)", "fork_oil_level": "Fork oil level",
    "final_drive_oil_type": "Final drive oil type (shaft drive)", "final_drive_oil_capacity": "Final drive oil capacity (shaft drive)",
    "primary_oil_type": "Primary chaincase oil type", "primary_oil_capacity": "Primary chaincase oil capacity",
    "battery_type": "Battery type", "tread_depth_min": "Tire tread — minimum depth",
    "brake_pad_front": "Brake pads — front (type / material)", "brake_pad_rear": "Brake pads — rear (type / material)",
    "brake_caliper_front": "Brake caliper — front", "brake_caliper_rear": "Brake caliper — rear",
    "brake_disc_front": "Brake disc size — front", "brake_disc_rear": "Brake disc size — rear",
    "brake_disc_limit_front": "Brake disc wear limit — front", "brake_disc_limit_rear": "Brake disc wear limit — rear",
    "chain_wear_limit": "Chain wear limit (length)", "chain_lube_type": "Chain lube", "belt_deflection": "Drive belt deflection",
    "clutch_lever_play": "Clutch lever free play", "throttle_play": "Throttle free play",
}

I = re.IGNORECASE
# Between the two numbers of a range.  Kawasaki's "~" comes out of the PDF as a private-use letter, or as nothing.
_SEP = r"(?:\s*(?:mm)?\s*(?:÷|–|-|~|to|\.\.\.|…|[\uE000-\uF8FF])\s*|\s+)"
_N = r"\d{1,2}(?:\.\d{1,2})?"
MM_RANGE = r"(?<![\d.])(" + _N + r")" + _SEP + r"(" + _N + r")\s*mm\b"

# --- Headings, sides and labels of the technical data ------------------------
SECTIONS = [
    ("brake", re.compile(r"^(?:(front|rear)\s+)?(?:brakes?|brake\s+system|braking\s+system)$", I)),
    ("tire", re.compile(r"^(?:(front|rear)\s+)?(?:tires?|tyres?)$", I)),
    ("wheel", re.compile(r"^(?:(front|rear)\s+)?(?:wheels?|rims?)$", I)),
    ("fork", re.compile(r"^(?:(front|rear)\s+)?(?:suspensions?|forks?)$", I)),
    ("drive", re.compile(r"^(?:transmission|final\s+drive|drive\s+chain|chain|drivetrain|drive\s*train|power\s+transmission)$", I)),
    ("plug", re.compile(r"^spark\s*plugs?$", I)),
]
OTHER_HEADING_RE = re.compile(r"^(?:warning|important|notes?|caution|notice|engine|frame|chassis|battery|electrical\s+system|exhaust\s+system|fuel\s+system"
                              r"|timing\s+system|cooling\s+system|lubrication(?:\s+system)?|performance(?:\s+data)?|weights?|dimensions|colou?r\s+schemes|fuses|lights|bulbs)$", I)
SIDE_LINE_RE = re.compile(r"^(front|rear)\s*:?$", I)
LABEL_RE = re.compile(r"^([A-Za-z][A-Za-z ,/().-]{1,45}?)\s*:\s*(.*)$")

# --- Values ------------------------------------------------------------------
UNIT_HEAD_RE = re.compile(r"(?:dm\s?3|dm³|cu\.?\s?dm|lit(?:re|er)s?)\s*(?:\(\s*lit(?:re|er)s?\s*\))?\s*$", I)
ROW_NUMBER_RE = re.compile(r"\s(\d{1,2}(?:[.,]\d{1,2})?)$")
SUMP_ROW_RE = re.compile(r"^(?:oil\s+)?sump\b|^engine\s+oil\b|^crankcase\b", I)
TANK_ROW_RE = re.compile(r"^fuel\s+tank\b", I)
CC = r"(\d{2,4}(?:[.,]\d{1,2})?(?:\s*±\s*\d{1,3}(?:[.,]\d)?)?)\s*(cm\s?3|cm³|cu\.?\s?cm|cc|ml)(?![a-z0-9])"
CC_RE = re.compile(CC, I)
FORK_ROW_RE = re.compile(r"^(?:front\s+)?forks?\b(?:\s+oil)?\s*:?\s*(.*)$", I)
FORK_OIL_RE = re.compile(r"\bfork\s+(?:oil|fluid)\b|\boil\b[^.]{0,20}\bfork\s+leg|\bfork\s+leg\b[^.]{0,20}\boil\b|\bsuspension\s+oil\b", I)
FORK_SAE_RE = re.compile(r"\bSAE\s?(\d{1,2}(?:\.\d)?)(?!\s*W|\d)", I)
SUSPENSION_OIL_RE = re.compile(r"((?:\b[A-Z][A-Za-z]+\s+)?\b[Ss]uspension\s+[Oo]il\s+(?=[A-Z0-9-]*\d)[A-Z0-9-]{1,8})\b")
FORK_LEVEL_RE = re.compile(r"\bfork\b[^.]{0,30}\boil\s+level\b\D{0,60}?(\d{2,3}(?:\s*±\s*\d{1,2})?)\s*mm\b", I)
DOT_RE = re.compile(r"\bDOT[\s-]?(3|4|5\.1|5)\b(\s*LV\b)?", I)
BRAKE_CIRCUIT_RE = re.compile(r"\bbrakes?\b[^.]{0,30}\b(?:circuits?|system|fluid|reservoir)", I)
CLUTCH_CIRCUIT_RE = re.compile(r"\bclutch\b[^.]{0,30}\b(?:circuits?|system|fluid|reservoir)", I)
BIKE_TIRE_RE = re.compile(r"\b(\d{2,3})\s?/\s?(\d{2,3})\s*[-–]?\s*(ZR|R|B|VR|HR|SR|-)\s*[-–]?\s*(\d{2})(?:\s*M/C)?(?:\s*\(?\s*(\d{2}\s?[A-Z]|\(\d{2}\s?W\))\s*\)?)?(?![\d/])")
BIKE_RIM_RE = re.compile(r"\b(?:MT\s?)?(\d{1,2}[.,]\d{1,2})\s*(?:\"|”|in\.?)?\s*[x×]\s*(\d{2})\b|\b(\d{2})\s*(?:M/C)?\s*[x×]\s*(?:MT\s?)?(\d{1,2}[.,]\d{1,2})", I)
BAR_RE = re.compile(r"\b(\d[.,]\d{1,2})\s*bar\b", I)
PSI_RE = re.compile(r"(?<![\d.])(\d{2})(?:\.\d)?\s*(?:psi\b|lb/in)", I)
PRESSURE_RE = re.compile(r"\b(front|rear)\b[^.\d]{0,20}\b(?:tires?|tyres?)\s+pressure|\b(?:tires?|tyres?)\s+pressure[^.\d]{0,20}\b(front|rear)\b", I)
RATIO_RE = re.compile(r"\b(?:final\s+(?:drive\s+|reduction\s+|gear\s+)?ratio|secondary\s+(?:(?:reduction|transmission|drive|gear)(?:\s+(?:ratio|system))?|ratio)|rear\s+sprocket\s*/\s*front\s+sprocket)"
                      r"[^\d]{0,20}(?:\d\.\d{2,3}(?::1)?\s*\(?\s*)?(\d{2})\s*(?:/|:|x|×)\s*(\d{2})\b", I)
CHAIN_CODE_RE = re.compile(r"\b(4[12]\d|5[23]\d|630)\s?((?:[A-Z]{1,4}[A-Z0-9-]{0,6})?)(?![\w/])")
LINKS_RE = re.compile(r"\b(\d{2,3}(?:\s*\+\s*\d)?)\s*(?:links?|open|pitch|rollers)?\b", I)
PLUG_CODE_RE = re.compile(r"\b(?=[A-Z0-9-]*\d)([A-Z]{1,5}\d{1,3}[A-Z0-9]{0,7}(?:-[A-Z0-9]{1,5})?)\b")
BATTERY_CODE_RE = re.compile(r"\b((?:YT|GT|FT|CT|HT|ET|TT|YB)[XZ]?-?\d{1,2}[A-Z]{0,4}(?:-(?:BS|[A-Z]?\d[A-Z]?))?)(?![\w-])")
BATTERY_AH_RE = re.compile(r"\b(?:12\s*V(?:olts?)?\b\s*[,/–-]?(?:\s*[\d.]+\s*kC\s*\()?|battery\s+capacity)\s*(\d{1,2}(?:[.,]\d)?)\s*Ah\b", I)
BIKE_BULB = r"((?:H\d{1,2}|HB\d|HS1|R?PY?\d{1,2}W|RY?\d{1,2}W|WY?\d{1,2}W|C5W|P21/5W)|LED)\b"
BULBS = [
    ("bulb_brake_tail", re.compile(r"^brake\s*light\s*(?:/|and|&)\s*tail\s*light\b", I)),
    ("bulb_low_beam", re.compile(r"\blow\s+beam\b|\bdipped\s+beam\b", I)),
    ("bulb_high_beam", re.compile(r"\b(?:main|high|full)\s+beam\b(?!\s+indicator)", I)),
    ("bulb_turn", re.compile(r"\bturn\s+(?:signals?|indicators?)(?:\s*/\s*position)?(?:\s+(?:lights?|lamps?))?\b(?!\s+(?:indicator|light))|\bdirection\s+indicators?\b", I)),
    ("bulb_license", re.compile(r"\b(?:number|licen[cs]e)\s+plate\s+(?:lights?|lamps?)\b", I)),
]
BULB_VALUE_RE = re.compile(r"^\W*(?:12\s*V\W{0,3}\d{1,2}\s*W\W{1,3})?(?:(?:lampade\s+tipo|bulb\s+type|bulb|type)\W*)?" + BIKE_BULB)

HEADLIGHT_LED_RE = re.compile(r"^headlights?\s*:?\s+LED\b", I)
# "License plate light 12 V-5 W": the only thing some Honda manuals say.
BULB_WATTS_RE = re.compile(r"^\W*12\s*V\s*[-–]?\s*(\d{1,2}(?:/\d{1,2})?)\s*W\b", I)

# --- Limits and adjustments written as sentences (looked for in a page's joined text) ---
SLACK_WORDS = r"(?:tension(?:ing)?(?:\s+of)?\s+(?:the\s+)?(?:drive\s+)?chain|chain\s+(?:slack|tension|deflection|sag|free\s*play|play)|movement\s+of\s+the\s+(?:drive\s+)?chain)"
SENTENCES: list[tuple[str, re.Pattern]] = [
    ("chain_slack", re.compile(r"\b" + SLACK_WORDS + r"\b.{0,450}?" + MM_RANGE, I)),
    ("belt_deflection", re.compile(r"\bbelt\s+(?:deflection|slack|tension)\b.{0,200}?" + MM_RANGE, I)),
    ("clutch_lever_play", re.compile(r"\bclutch\s+(?:lever|cable)\s+(?:free\s*)?play\b.{0,130}?" + MM_RANGE, I)),
    ("clutch_lever_play", re.compile(MM_RANGE + r"\s+of\s+free\s*play\s+at\s+the\s+clutch\s+lever", I)),
    ("throttle_play", re.compile(r"\bthrottle\s+(?:grip\s+|cable\s+)?(?:free\s*)?play\b[^.]{0,80}?" + MM_RANGE, I)),
    ("chain_wear_limit", re.compile(r"\b(?:20[\s-]?links?\s+length|length\s+of\s+20\s+links|chain\s+(?:wear|length)|18\s+chain\s+rollers|21\s+pins)\b.{0,260}?\b(?:service\s+limit|wear\s+limit|limit|maximum|max\.?|exceeds?|more\s+than|rollers)\b\D{0,40}?(\d{3}(?:\.\d)?)\s*mm\b", I)),
    ("tread_depth_min", re.compile(r"\btread\s+depth\b.{0,220}?\b(?:less\s+than|at\s+least|minimum|limit|below|≥)\s*:?\s*(\d(?:\.\d)?)\s*mm\b", I)),
    ("tread_depth_min", re.compile(r"\bminimum\s+(?:recommended\s+)?tread\s+depth\s+(?:front\W{0,5})?(\d(?:\.\d)?)\s*mm\b", I)),
    ("rear_axle_torque", re.compile(r"\bdrive\s+chain\b.{0,1100}?(?<!front )\baxle\s+nut\b[^.]{0,110}?\btorque\b[^.\d]{0,25}(\d{2,3})\s*N\s?[·•.]?\s?m\b(?:[^)]{0,20}?(\d{2,3}(?:\.\d)?)\s*(?:ft|lbf?)\b)?", I)),
    ("rear_axle_torque", re.compile(r"\b(?:tightening\s+torques?\s*:?|rear)\s+(?:wheel\s+)?(?:axle|spindle)\s+nut(?:\s+tightening\s+torque)?\s*:?\s+(?:to\s+)?(\d{2,3})\s*N\s?[·•.]?\s?m\b(?:[^)]{0,20}?(\d{2,3}(?:\.\d)?)\s*(?:ft|lbf?)\b)?", I)),
]
# The words of a brake-pad limit; the thickness, and the side when it is named, follow ("Front 1.0 mm (0.04 in.) Rear 1.5 mm").
PAD_RE = re.compile(r"\b(?:thickness\s+of\s+the\s+friction\s+material|brake[\s-]?pads?\s+(?:lining\s+)?(?:wear\s+limit|(?:minimum\s+)?thickness)|lining\s+(?:minimum\s+)?thickness(?:\s+service\s+limit)?"
                    r"|minimum\s+thickness\s+of\s+the\s+(?:brake\s+)?linings?)\b[^\d]{0,90}?(?<![\d.])(\d(?:\.\d)?)\s*mm\b", I)
PAD_REAR_RE = re.compile(r"^\s*(?:\([^)]{0,12}\))?\s*rear\s+(\d(?:\.\d)?)\s*mm\b", I)
SIDE_WORD_RE = re.compile(r"\b(front|rear)\b", I)
GAP_RE = re.compile(r"\bspark\s*plugs?\b.{0,200}?\bgap\b(?!\s+tolerance).{0,60}?(?<![\d.])(\d\.\d{1,2})(?:(\s*±\s*|" + _SEP + r")(\d\.\d{1,2}))?\s*mm\b", I)
DISC_THICK_RE = re.compile(r"\bbrake[\s-]dis[ck]\s+thickness,?\s+(front|rear)\b.{0,40}?\bmin\.?\s*(\d(?:\.\d)?)\s*mm\b", I)
DISC_SIZE_RE = re.compile(r"\btype\s+of\s+(front|rear)\s+brake\b.{0,60}?\bdiameter\s+(\d{3})\s*mm\b", I)
# --- One-line entries ---
CHAIN_LINE_RE = re.compile(r"^(?:final\s+)?drive\s+chain\s*:?\s+([A-Z].{1,40}?\b\d{2,3})\s*links?\b", I)
PAD_LINE_RE = re.compile(r"^brake[\s-]pad\s+material,\s+(front|rear)\s+(.{3,60})$", I)
RIM_LINE_RE = re.compile(r"^(?:(front|rear)[\s-]wheel\s+)?rim\s+size\s*:?\s*(?:(front|rear)\s+)?(.+)$", I)
REAR_LINE_RE = re.compile(r"^rear\s+(.+)$", I)
TIRE_LINE_RE = re.compile(r"^(?:(front|rear)\s+)?(?:tire|tyre)\s+designation,?\s+(?:(front|rear)\s+)?(.+)$", I)
PRESSURE_HEAD_RE = re.compile(r"\b(?:tires?|tyres?)\s+(?:air\s+)?pressures?\b", I)
BOTH_SIDES_RE = re.compile(r"\b(front|rear)\b((?:(?!\b(?:front|rear)\b).)*)", I)
SIDE_VALUE_RE = re.compile(r"^(front|rear)\b\s*:?(.*)$", I)
COOLANT_RE = re.compile(r"^coolant\s+type\s+([A-Z].{4,60})$", I)
TANK_RE = re.compile(r"^(?:fuel\s+)?tank\s+capacity\b|^usable\s+fuel\s+(?:quantity|capacity)\b", I)
TANK_QTY_RE = re.compile(r"\b\d{1,2}(?:[.,]\d{1,2})?\s*(?:(?:US\s+)?gal(?:lons?)?\b|L(?![a-z])|lit(?:er|re)s?\b)(?:\s*\([^)]{0,24}\))?", I)
LUBE_LINE_RE = re.compile(r"^drive\s+chain\s+(chain\s+(?:spray|lube|lubricant)\b.{0,60})$", I)
LITRES_RE = re.compile(r"\b\d{1,2}(?:\.\d{1,2})?\s*US\s*qt\s*\(\s*\d{1,2}(?:\.\d{1,2})?\s*L\s*\)|\b\d{1,2}(?:[.,]\d{1,2})?\s*(?:L|lit(?:er|re)s?)(?![a-z])(?:\s*\([^)]{0,24}\))?", I)
FILTER_BEFORE_RE = re.compile(r"\b(?:oil\s*(?:/|and|&)\s*(?:oil\s+)?filter\s+change|with\s+(?:oil\s+)?filter(?:\s+cartridge)?\s+(?:replacement|change)|oil\s+filter\s+change|(?:oil\s*(?:&|and)\s*)(?:engine\s+)?oil\s+filter)\b\s*:?\s*$", I)
FILTER_AFTER_RE = re.compile(r"^\s*\W?\s*when\s+(?:the\s+)?(?:oil\s+)?filter\s+is\s+removed", I)
WHEELBASE_RE = re.compile(r"\bwheelbase\s*:?\s*(\d{4})\s*mm\b(?:\s*\(\s*(\d{2}(?:\.\d{1,2})?)\s*in)?", I)
# --- Indian's web manuals: the name on one line, the values on the lines under it.  {1} is the first number found, and so on. ---
_TWO = r"(\d{1,2}(?:\.\d)?)\s*"
_QT = r"(\d{1,2}(?:\.\d{1,2})?)\s*US\s*qt\b"
_KPA_PSI = r"\s*:?\s*\d{3}\s*kPa\s*\([^)]{0,24}?(\d{2})\s*psi\s*\)"
STACKED: list[tuple[str, str, re.Pattern]] = [
    ("oil_capacity", "{1} qt ({2} L)", re.compile(r"\bengine\s+oil\s+" + _TWO + r"qts?\.?\s*\(\s*" + _TWO + r"l\s*\)", I)),
    ("coolant_capacity", "{1} qt ({2} L)", re.compile(r"\bcoolant\s+" + _TWO + r"qts?\.?\s*\(\s*" + _TWO + r"l\s*\)", I)),
    ("fuel_capacity", "{1} gal ({2} L)", re.compile(r"\bfuel\s+" + _TWO + r"gal\.?\s*\(\s*" + _TWO + r"l\s*\)", I)),
    ("fork_oil_capacity", "{1} fl oz ({2} mL) per leg", re.compile(r"\bfork\s+oil\s+(\d{1,2}(?:\.\d)?)\s*fl\.?\s*oz\.?\s*\(\s*(\d{3})\s*ml\s*\)\s*per\s+fork\s+leg\b", I)),
    ("fork_oil_capacity", "{1} oz ({2} cc)", re.compile(r"\bfork\s+oil\s+(\d{1,2}(?:\.\d)?)\s*oz\.?\s*\(\s*(\d{3})\s*cc\s*\)", I)),
    ("curb_weight", "{1} lb", re.compile(r"\bwet\s+weight\s*\([^)]{0,30}\)\s*(\d{3,4})\s*lbs?\b", I)),
    ("rim_size_front", "{1} x {2}", re.compile(r"\bfront\s+wheel\s+size\s*(?:/\s*type)?\s+(\d{2})\W{0,3}[x×]\s*(\d(?:\.\d{1,2})?)", I)),
    ("rim_size_rear", "{1} x {2}", re.compile(r"\brear\s+wheel\s+size\s*(?:/\s*type)?\s+(\d{2})\W{0,3}[x×]\s*(\d(?:\.\d{1,2})?)", I)),
    ("brake_disc_front", "{1} mm", re.compile(r"\bfront\s+brakes?\s+(?:dual|single)\s*/\s*(\d{3})\s*mm\b", I)),
    ("brake_disc_rear", "{1} mm", re.compile(r"\brear\s+brakes?\s+(?:dual|single)\s*/\s*(\d{3})\s*mm\b", I)),
    ("idle_speed", "{1} ± {2} rpm", re.compile(r"\bidle\s+rpm\s+(\d{3,4})\s*(?:rpm\s*)?(?:\+\s*/\s*-|±)\s*(\d{2,3})\s*rpm\b", I)),
    ("spark_plug_part", "NGK {1}", re.compile(r"\bspark\s+plug\s*(?:type|/\s*gap)\s+NGK\W{0,3}([A-Z]{2,7}\d[A-Z0-9]{0,4}(?:-\d{1,2}[A-Z]?)?)\b", I)),
    ("rear_axle_torque", "{1} ft-lb ({2} N·m)", re.compile(r"\brear\s+axle\s+nut\s+to\s+specification\b.{0,60}?\btorque\s*:?\s*(\d{2,3})\s*ft-?\s?lbs?\s*\(\s*(\d{2,3})\s*N", I)),
    ("belt_deflection", "New belt {1} in ({2} mm), used belt {3} in ({4} mm)", re.compile(r"\bbelt\s+deflection\b.{0,80}?(?<![\d.])(\d\.\d{1,2})\s*in\s*\((\d{1,2})\s*mm\)\s*-\s*new\s+belt\s+(\d\.\d{1,2})\s*in\s*\((\d{1,2})\s*mm\)", I)),
    ("belt_deflection", "{1} in ({2} mm)", re.compile(r"\bdeflection\s*@.{0,120}?(?<![\d.])(\d\.\d{1,2})\s*(?:in\.?|[\x22”])\s*\((\d{1,2})\s*mm\)(?!\s*-\s*new)", I)),
    ("tread_depth_min", "{1} mm", re.compile(r"\btread\s+depth\s+of\s+less\s+than\s+\d/\d{1,2}\s*in\W{0,3}(\d\.\d)\s*mm\b", I)),
    ("brake_pad_wear_limit", "{1} mm", re.compile(r"\bfriction\s+material\s+(?:\d\s+)?has\s+worn\s+to\s+(\d(?:\.\d)?)\s*mm\b", I)),
    # Yamaha's and Suzuki's specification pages
    ("tire_pressure_front", "{1} psi", re.compile(r"\btires?\s+(?:air\s+)?pressure\b.{0,60}?\bfront" + _KPA_PSI, I)),
    ("tire_pressure_rear", "{2} psi", re.compile(r"\btires?\s+(?:air\s+)?pressure\b.{0,60}?\bfront" + _KPA_PSI + r"\s*rear" + _KPA_PSI, I)),
    ("coolant_capacity", "{1} L ({2} US qt)", re.compile(r"\bradiator\s*\(including\s+all\s+routes\)\s*:?\s*(\d\.\d{1,2})\s*L\s*\(\s*" + _QT, I)),
    ("coolant_capacity", "{2} US qt ({1} mL)", re.compile(r"\bwith\s+filter\s+change\b.{0,60}?\bcoolant\s+(\d{4})\s*ml\s*\(\s*" + _QT, I)),
    ("oil_capacity", "{2} US qt ({1} mL)", re.compile(r"\bwith\s+filter\s+change\s+(\d{4})\s*ml\s*\(\s*" + _QT, I)),
    ("fuel_capacity", "{2} US gal ({1} L)", re.compile(r"\bfuel\s+tank\s+(\d{1,2}\.\d)\s*L\s*\(\s*(\d\.\d)\s*US\s+gal\b", I)),
    ("coolant_type", "{1}", re.compile(r"\brecommended\s+coolant\s*:\s*(YAMALUBE.{0,60}?\b(?:antifreeze|coolant))\b", I)),
    ("coolant_type", "{1} or {2}", re.compile(r"\bcoolant\s+solution\s+use\s+[“\x22]([^”\x22]{4,50}?coolant)[”\x22]\s+or\s+[“\x22]([^”\x22]{4,50}?coolant)[”\x22]", I)),
    ("spark_plug_part", "NGK {1} or DENSO {2}", re.compile(r"\bspark\s+plug\s+NGK\s+([A-Z0-9-]{4,14})\s+or\s+DENSO\s+([A-Z0-9-]{4,14})\b", I)),
    ("spark_plug_part", "NGK {1}", re.compile(r"\bspark\s+plug(?:\(s\))?\s*:\s*(?:manufacturer/model\s*:\s*)?NGK\s*/\s*([A-Z0-9-]{4,14})(?![\w-])", I)),
    ("idle_speed", "{1}–{2} rpm", re.compile(r"\bidl(?:e|ing)\s+speed\s*(?::|should\s+be)\s*(\d{3,4})\s*[–-]\s*(\d{3,4})\s*r/min\b", I)),
    ("front_axle_torque", "{2} ft-lb ({1} N·m)", re.compile(r"\bfront\s+axle\s+nut\s+tightening\s+torque\s*:\s*(\d{2,3})\s*N·m\s*\([^)]{0,16}?(\d{2,3}(?:\.\d)?)\s*lbf?", I)),
    ("drain_bolt_torque", "{2} ft-lb ({1} N·m)", re.compile(r"\bdrain\s+plug\s+tightening\s+torque\s*:\s*(\d{2,3})\s*N·m\s*\([^)]{0,16}?(\d{2,3}(?:\.\d)?)\s*lbf?", I)),
    ("tread_depth_min", "{1} mm", re.compile(r"\bminimum\s+tire\s+tread\s+depth\s*\(front\s+and\s+rear\)\s*:?\s*(\d\.\d)\s*mm\b", I)),
    ("chain_lube_type", "{1}", re.compile(r"\blubricate\s+(?:the\s+drive\s+chain\s+)?with\s+an?\s+((?:special\s+O-ring|motorcycle\s+sealed)\s+(?:drive\s+)?chain\s+lubricant)\b", I)),
    ("coolant_type", "{1}", re.compile(r"\bcoolant\s+recommendation\s+we\s+recommend\s+the\s+use\s+of\s+(.{5,60}?\bcoolant)\b", I)),
]
STACKED_BELT_RE = re.compile(r"-\s*new\s+belt\b", I)
STACKED_TIRE_RE = re.compile(r"\b(front|rear)\s+tire\s+(?:type\s*(?:/\s*size)?|size)\s+(\d{2,3}/\d{2}\S{3,7}(?:\s+(?:\d{2}[A-Z]\b|\(\d{2}[A-Z]\)))?)", I)
RANGES = ("chain_slack", "belt_deflection", "clutch_lever_play", "throttle_play")
# --- Honda's "Service Data" table, whose names run over two or three lines ("Recommended / drive chain / lubricant") ---
HONDA_OIL_RE = re.compile(r"\brecommended\s+engine\s+oil\s+API\b.{0,260}?\bSAE\s*(\d{1,2}W-?\d{2})\b(?:.{0,40}?\bstandard\s+(M[AB]\d?)\b)?", I)
HONDA_COOLANT_RE = re.compile(r"\brecommended\s+coolant\s*:?\s+((?:Pro\s+)?Honda\s.{0,30}?coolant)\b", I)
HONDA_LUBE_RE = re.compile(r"\brecommended\s+drive\s+chain\s+lubricant\s*:?\s+(.{4,50}?)\s+(?:or\s+equivalent|drive\s+chain)\b", I)
HONDA_CHAIN_RE = re.compile(r"\bstandard\s+drive\s+chain\s*:?\s+(.{4,50}?)\s+No\.?\s+of\s+links\s*:?\s*(\d{2,3})\b", I)
TREAD_SIDES_RE = re.compile(r"\bminimum\s+tread\s+depth\s+front\b[^)]{0,20}?(\d\.\d)\s*mm\)?\s+rear\b[^)]{0,20}?(\d\.\d)\s*mm\b", I)
LOAD_RE = re.compile(r"\bmaximum\s+weight\s+capacity\s*(?:\*\s?\d\s+)?:?\s*(\d{3})\s*lbs?\b", I)
TREAD_AFTER_RE = re.compile(r"\btread\s+depth\s+is\s+less\s+than\s+(\d\.\d)\s*mm\s*\([^)]*\)\s*front,\s*(\d\.\d)\s*mm\s*\([^)]*\)\s*rear\b", I)
# Suzuki: "Curb mass 204 kg (450 lbs) ... GSX-R1000 205 kg (452 lbs) ... GSX-R1000R"
CURB_MASS_RE = re.compile(r"\bcurb\s+mass\s+(?:\d{3}\s*kg\s*\(\d{3}\s*lbs?\)(?:\s*\.\.\.\s*\S+(?:\s+\([A-Z][a-z]+\))?)?\s*)+", I)
CURB_ONE_RE = re.compile(r"\((\d{3})\s*lbs?\)(?:\s*\.\.\.\s*(\S+(?:\s+\([A-Z][a-z]+\))?))?", I)
# "Wheelbase ........ 1420 mm (55.9 in)": the same line without its dots.  A contents line ends in a page number and is left alone.
DOTTED_RE = re.compile(r"^(.{3,60}?)\s*\.{4,}\s*(\S.*)$")
PAGE_ONLY_RE = re.compile(r"^[\d\s,.-]*$")
CURB_TWO_RE = re.compile(r"\bcurb\s+weight\s+([A-Z]{2,}[A-Z0-9]*)\s+(\d{3})\s*lb\s*\([^)]*\)\s+([A-Z]{2,}[A-Z0-9]*)\s+(\d{3})\s*lb\b", I)
DISC_LIMIT_RE = re.compile(r"\bbrake[\s-]dis[ck]s?\b[^.\d]{0,30}\b(?:wear\s+limit|minimum\s+thickness)\b", I)
CHAIN_LUBE_RE = re.compile(r"\blubricate\b[^.]{0,40}\b(?:link|chain)\b[^.]{0,20}?\bwith\s+([A-Z][^.;]{3,60}?)\s*[.;]")
FINAL_OIL_RE = re.compile(r"\bfinal\s+(?:drive|gear)\s+(?:gear\s+)?(?:oil|lubricant)|\b(?:rear\s+)?bevel\s+(?:drive|gear)\b[^.]{0,20}\boil", I)
PRIMARY_RE = re.compile(r"\bprimary\s+(?:chain\s?case|drive|chain)\b", I)
GEAR_OIL_RE = re.compile(r"\b(?:SAE\s*)?(\d{2}W\s?-?\s?\d{2,3})\b", I)
GL_RE = re.compile(r"\bGL-?([3-5])\b")
HD_OIL_RE = re.compile(r"\b(FORMULA\s?\+|SYN\s?3)(?![\w+])", I)
SMALL_QTY_RE = re.compile(r"\b(\d{1,2}[.,]\d{1,3}\s*(?:L|lit(?:er|re)s?)|\d{2,4}\s*(?:ml|cm\s?3|cm³|cc))(?![a-z0-9])", I)


def _sp(s: str) -> str:
    return re.sub(r"\s+", " ", s).strip()


def _tidy(s: str) -> str:
    """The manual's own words without the closing dot and stray dashes ("DID." -> "DID", "SHELL - Advance" -> "SHELL Advance")."""
    return _sp(re.sub(r"\s+[-–—]\s+", " ", s)).strip(" .;,-–—")


def _dot(text: str) -> str | None:
    m = DOT_RE.search(text)
    if not m:
        return None
    either = re.match(r"\s*(?:or|/)\s*(?:DOT\s?)?([45])\b", text[m.end():], I)
    return f"DOT {m.group(1)}" + (" LV" if m.group(2) else "") + (f" or {either.group(1)}" if either else "")


def _torque(m: re.Match) -> str:
    return f"{m.group(2)} ft-lb ({m.group(1)} N·m)" if m.group(2) else f"{m.group(1)} N·m"


def _cc(m: re.Match) -> str:
    unit = "ml" if m.group(2).lower() == "ml" else "cc" if m.group(2).lower() == "cc" else "cm³"
    return f"{re.sub(r'\s*±\s*', ' ± ', m.group(1))} {unit}"


def tire(text: str) -> str | None:
    m = BIKE_TIRE_RE.search(text)
    if not m:
        return None
    speed = re.sub(r"[()\s]", "", m.group(5) or "")
    build = m.group(3).upper()
    return f"{m.group(1)}/{m.group(2)}{build}{m.group(4)}" + (f" {speed}" if speed else "")


def rim(text: str) -> str | None:
    m = BIKE_RIM_RE.search(text)
    if not m:
        return None
    width, size = (m.group(1), m.group(2)) if m.group(1) else (m.group(4), m.group(3))
    return f"{size} x {width.replace(',', '.')}"


def pressure(text: str) -> str | None:
    """"2.1 bar" -> "30 psi (2.1 bar)": the app shows psi, the manual's own number stays next to it."""
    p = next((m for m in PSI_RE.finditer(text) if 20 <= int(m.group(1)) <= 60), None)
    b = next((m for m in BAR_RE.finditer(text) if 1.3 <= float(m.group(1).replace(",", ".")) <= 4.0), None)
    if p:
        return f"{p.group(1)} psi"
    if not b:
        return None
    bar = b.group(1).replace(",", ".")
    return f"{int(float(bar) * 14.5038 + 0.5)} psi ({bar} bar)"


class _Found:
    """The values found so far: key -> value (spaces ignored) -> [value, page, snippet, score]."""

    def __init__(self) -> None:
        self.keys: dict[str, dict[str, list]] = {}

    def add(self, key: str, value: str | None, page: int, snippet: str, score: int) -> None:
        if not value:
            return
        o = self.keys.setdefault(key, {}).setdefault(re.sub(r"\s+", "", value.lower()), [value, page, _sp(snippet)[:220], 0])
        o[3] += score


def _fluids(lines: list[str], i: int, litres: bool, add) -> None:
    """The fluids table and lines that name a fluid."""
    line = lines[i]
    pair = " ".join(lines[i:i + 2])
    if litres:
        n = ROW_NUMBER_RE.search(line)
        if n and SUMP_ROW_RE.search(line):
            add("oil_capacity", f"{n.group(1)} L", pair)
        if n and TANK_ROW_RE.search(line):
            add("fuel_capacity", f"{n.group(1)} L", pair)
    if TANK_RE.search(line):
        q = TANK_QTY_RE.search(pair)
        add("fuel_capacity", _sp(q.group(0)) if q else None, pair)
    before = " ".join(lines[max(0, i - 2):i])   # a table can put "After draining / & engine oil / filter change" above the amount
    near3 = (before + " " if before else "") + " ".join(lines[i:i + 3])
    at = len(before) + 1 if before else 0
    for q in LITRES_RE.finditer(near3):
        # "Oil/Filter Change 3.00 litres", "2.0 L (2.1 US qt) [when filter is removed]": not the dry fill, and not without the filter.
        if at <= q.start() < at + len(line) and (FILTER_BEFORE_RE.search(near3[:q.start()]) or FILTER_AFTER_RE.search(near3[q.end():])):
            add("oil_capacity", _sp(q.group(0)), near3)
    coolant = COOLANT_RE.match(line)
    if coolant:
        add("coolant_type", _tidy(coolant.group(1)), line)
    row = FORK_ROW_RE.match(line)
    amount = CC_RE.search(line)
    if row and amount and amount.start() > row.start(1):
        name = _tidy(line[row.start(1):amount.start()])
        # "Fork oil per fork leg 600 ml" names an amount, not an oil.
        if re.search(r"[A-Z]{2,}|\d", name) and not FORK_SAE_RE.search(line):
            add("fork_oil_type", name[:60], line)
        add("fork_oil_capacity", _cc(amount), line)
    elif FORK_OIL_RE.search(line):
        near = amount or CC_RE.search(pair)
        if near:
            add("fork_oil_capacity", _cc(near), pair)
    if FORK_OIL_RE.search(line):
        sae, brand = FORK_SAE_RE.search(line), SUSPENSION_OIL_RE.search(line)
        if sae:
            add("fork_oil_type", f"SAE {sae.group(1)}", line)
        elif brand:
            add("fork_oil_type", _sp(brand.group(1)), line)
    level = FORK_LEVEL_RE.search(pair)
    if level and re.search(r"\bfork\b", line, I):
        add("fork_oil_level", re.sub(r"\s*±\s*", " ± ", level.group(1)) + " mm", pair)
    dot = DOT_RE.search(line)
    if dot:
        value = _dot(line)
        after = SIDE_VALUE_RE.match(lines[i + 1]) if i + 1 < len(lines) else None
        rear = _dot(after.group(2)) if after and after.group(1).lower() == "rear" and re.search(r"\bfront\b", line, I) else None
        if rear and rear != value:
            value = f"Front {value}, rear {rear}"
        clutch = CLUTCH_CIRCUIT_RE.search(line)
        if BRAKE_CIRCUIT_RE.search(line) or (clutch and re.search(r"\bbrakes?\b", line, I)):
            add("brake_fluid_type", value, line)
        if clutch:
            add("clutch_fluid_type", value, line)
    for prefix, words in (("final_drive_oil", FINAL_OIL_RE), ("primary_oil", PRIMARY_RE)):
        if not words.search(line):
            continue
        visc, gl, hd = GEAR_OIL_RE.search(pair), GL_RE.search(pair), HD_OIL_RE.search(pair)
        if hd and prefix == "primary_oil":
            add("primary_oil_type", re.sub(r"\s", "", hd.group(1)).upper(), pair)
        elif visc:
            add(prefix + "_type", re.sub(r"[\s-]", "", visc.group(1)).upper().replace("W", "W-") + (f" GL-{gl.group(1)}" if gl else ""), pair)
        q = SMALL_QTY_RE.search(pair)
        if q:
            add(prefix + "_capacity", _sp(q.group(1)), pair)


def _parts(lines: list[str], i: int, add) -> None:
    """Pressures, sprockets, battery and bulbs."""
    line = lines[i]
    pair = " ".join(lines[i:i + 2])
    p = PRESSURE_RE.search(line)
    if p:
        side = (p.group(1) or p.group(2)).lower()
        add(f"tire_pressure_{side}", pressure(line[p.start():]) or pressure(pair[p.start():]), pair)
    elif PRESSURE_HEAD_RE.search(line):
        # "Tire air pressure Front 36 psi (250 kPa) Rear 42 psi (290 kPa)"
        for side, words in BOTH_SIDES_RE.findall(line[PRESSURE_HEAD_RE.search(line).end():]):
            add(f"tire_pressure_{side.lower()}", pressure(words), line)
        for near in lines[i + 1:i + 4]:
            v = SIDE_VALUE_RE.match(near)
            if v:
                add(f"tire_pressure_{v.group(1).lower()}", pressure(v.group(2)), line + " " + near)
    chain = CHAIN_LINE_RE.match(line)
    if chain:
        add("chain_size", _tidy(chain.group(1)) + " links", line)
    lube = LUBE_LINE_RE.match(line)
    if lube:
        add("chain_lube_type", _tidy(lube.group(1)), line)
    pads = PAD_LINE_RE.match(line)
    if pads:
        add(f"brake_pad_{pads.group(1).lower()}", _tidy(pads.group(2)), line)
    r_ = RIM_LINE_RE.match(line)
    if r_ and (r_.group(1) or r_.group(2)):
        side = (r_.group(1) or r_.group(2)).lower()
        add(f"rim_size_{side}", rim(r_.group(3)), pair)
        below = REAR_LINE_RE.match(lines[i + 1]) if side == "front" and i + 1 < len(lines) else None
        if below:
            add("rim_size_rear", rim(below.group(1)), pair)
    t = TIRE_LINE_RE.match(line)
    if t and (t.group(1) or t.group(2)):
        add(f"tire_size_{(t.group(1) or t.group(2)).lower()}", tire(t.group(3)), line)
    base = WHEELBASE_RE.search(line)
    if base:
        add("wheelbase", f"{base.group(2)} in" if base.group(2) else f"{base.group(1)} mm", line)
    r = RATIO_RE.search(pair)
    if r and r.start() < len(line):
        a, b = sorted((int(r.group(1)), int(r.group(2))))
        if 10 <= a <= 25 and 26 <= b <= 70:
            add("sprocket_front", str(a), pair)
            add("sprocket_rear", str(b), pair)
    if re.search(r"\bbattery\b", line, I):
        near = " ".join(lines[i:i + 5])
        code, ah = BATTERY_CODE_RE.search(near), BATTERY_AH_RE.search(near)
        value = ", ".join(x for x in (code.group(1) if code else "", f"12 V {ah.group(1)} Ah" if ah else "") if x)
        add("battery_type", value, near)
    if HEADLIGHT_LED_RE.match(pair if re.fullmatch(r"headlights?\s*:", line.strip(), flags=I) else line):
        add("bulb_low_beam", "LED", pair)
        add("bulb_high_beam", "LED", pair)
    for key, words in BULBS:
        w = words.search(line)
        if not w:
            continue
        rest = line[w.end():]
        # "Front turn signal light 12V 21W": only the front's.
        own = SIDE_WORD_RE.match(line)
        turn = (f"bulb_turn_{own.group(1).lower()}",) if own else ("bulb_turn_front", "bulb_turn_rear")
        if key == "bulb_turn":
            both = pair[w.end():]
            sides = [(k, re.search(r"\b" + k + r"\b(.*)", both, I)) for k in ("front", "rear")]
            named = [(k, BULB_VALUE_RE.search(m.group(1))) for k, m in sides if m]
            if any(v for _, v in named):
                for k, v in named:
                    add(f"bulb_turn_{k}", v.group(1) if v else None, pair)
                continue
        v = BULB_VALUE_RE.search(rest) or (BULB_VALUE_RE.search(lines[i + 1]) if not rest.strip(" :") and i + 1 < len(lines) else None)
        if v:
            for k in (turn if key == "bulb_turn" else (key,)):
                add(k, v.group(1), pair)
        else:
            watts = BULB_WATTS_RE.search(rest)
            if watts:
                for k in (turn if key == "bulb_turn" else (key,)):
                    add(k, f"12 V {watts.group(1)} W", line)


def _pad_limits(text: str, add, pads: dict) -> None:
    """Brake-pad limits.  One for the front and one for the rear are kept apart in `pads` until the whole manual is read."""
    for m in PAD_RE.finditer(text):
        snippet = text[max(0, m.start() - 40):m.end() + 40]
        value = f"{m.group(1)} mm"
        named = SIDE_WORD_RE.findall(text[max(0, m.start() - 25):m.end()])
        if not named:
            add("brake_pad_wear_limit", value, snippet)
            continue
        side = named[-1].lower()
        pads.setdefault(side, (value, snippet))
        rear = PAD_REAR_RE.search(text[m.end():])
        if side == "front" and rear:
            pads.setdefault("rear", (f"{rear.group(1)} mm", snippet))


def _sentences(text: str, add) -> None:
    """Limits and adjustments inside sentences."""
    for key, pattern in (("coolant_type", HONDA_COOLANT_RE), ("chain_lube_type", HONDA_LUBE_RE)):
        m = pattern.search(text)
        if m:
            add(key, _tidy(m.group(1)), m.group(0))
    m = HONDA_OIL_RE.search(text)
    if m:
        add("oil_type", m.group(1) + (f" (JASO {m.group(2)})" if m.group(2) else ""), text[max(m.start(), m.end() - 120):m.end()])
    m = HONDA_CHAIN_RE.search(text)
    if m:
        add("chain_size", f"{_tidy(m.group(1))}, {m.group(2)} links", m.group(0))
    m = LOAD_RE.search(text)
    if m:
        add("payload_capacity", f"{m.group(1)} lb", m.group(0))
    m = CURB_MASS_RE.search(text)
    if m:   # one book for several versions: each weight once, with the versions it is for
        weights: dict[str, list[str]] = {}
        for x in CURB_ONE_RE.finditer(m.group(0)):
            weights.setdefault(x.group(1), []).append(x.group(2) or "")
        for lb, names in weights.items():
            add("curb_weight", f"{lb} lb", f"{', '.join(names)} {lb} lb")
    m = CURB_TWO_RE.search(text)
    if m:   # one book for two versions: the owner picks theirs
        add("curb_weight", f"{m.group(2)} lb", f"{m.group(1)} {m.group(2)} lb")
        add("curb_weight", f"{m.group(4)} lb", f"{m.group(3)} {m.group(4)} lb")
    sides = TREAD_SIDES_RE.search(text) or TREAD_AFTER_RE.search(text)
    if sides:
        same = sides.group(1) == sides.group(2)
        add("tread_depth_min", f"{sides.group(1)} mm" if same else f"Front {sides.group(1)} mm, rear {sides.group(2)} mm", sides.group(0))
    for key, words, pattern in STACKED:
        m = pattern.search(text)
        # One belt value only when the new-belt/used-belt pair isn't there.
        if m and not (key == "belt_deflection" and "{3}" not in words and STACKED_BELT_RE.search(text)):
            value = words
            for n, part in enumerate(m.groups(), 1):
                value = value.replace("{" + str(n) + "}", part)
            add(key, _tidy(value), text[max(m.start(), m.end() - 200):m.end()])
    for m in STACKED_TIRE_RE.finditer(text):
        add(f"tire_size_{m.group(1).lower()}", tire(m.group(2)), m.group(0))
    for m in GAP_RE.finditer(text):
        if not 0.3 <= float(m.group(1)) <= 2.0:
            continue
        value = m.group(1)
        if m.group(3):
            value += (" ± " if "±" in m.group(2) else "–") + m.group(3)
        add("spark_plug_gap", value + " mm", text[max(m.start(), m.end() - 120):m.end() + 15])
    for m in DISC_THICK_RE.finditer(text):
        add(f"brake_disc_limit_{m.group(1).lower()}", f"{m.group(2)} mm", text[m.start():m.end() + 15])
    for m in DISC_SIZE_RE.finditer(text):
        add(f"brake_disc_{m.group(1).lower()}", f"{m.group(2)} mm", m.group(0))
    for key, pattern in SENTENCES:
        if key == "tread_depth_min" and sides:
            continue   # both sides were read above
        # The first one that makes sense ("1", a picture's number, then "2 - 3 mm" reads as "12 - 3 mm").
        m = next((x for x in pattern.finditer(text) if key not in RANGES or float(x.group(1)) < float(x.group(2))), None)
        if not m:
            continue
        snippet = text[max(m.start(), m.end() - 200):m.end() + 15]
        if key in RANGES:
            add(key, f"{m.group(1)}–{m.group(2)} mm", snippet)
        elif key == "rear_axle_torque":
            add(key, _torque(m), snippet)
        elif key == "tread_depth_min":
            # "Front 1 mm" is only the front's (Kawasaki's rear limit depends on the speed).
            front = re.search(r"\bfront\b", m.group(0), I)
            add(key, ("Front " if front else "") + f"{m.group(1)} mm", snippet)
        else:
            add(key, f"{m.group(1)} mm", snippet)
    lube = CHAIN_LUBE_RE.search(text)
    if lube:
        add("chain_lube_type", _tidy(lube.group(1)), text[lube.start():lube.end()])
    disc = DISC_LIMIT_RE.search(text)
    if disc:
        after = text[disc.end():disc.end() + 160]
        for side in ("front", "rear"):
            m = re.search(r"\b" + side + r"\b\D{0,20}(\d(?:\.\d)?)\s*mm\b", after, I)
            if m:
                add(f"brake_disc_limit_{side}", f"{m.group(1)} mm", text[disc.start():disc.end() + 80])


def _label(section: str, side: str | None, label: str, value: str, chain: dict, plug: dict, add, snippet: str) -> None:
    """One "label: value" of the technical data, under its heading and side."""
    low = label.lower()
    if section == "brake" and side:
        if re.search(r"friction\s+material|\bpads?\b|\blinings?\b", low):
            if not re.search(r"\d\s*mm\b", value):
                add(f"brake_pad_{side}", _tidy(value)[:60], snippet)
        elif re.search(r"make\s+and\s+type|^calipers?$", low):
            add(f"brake_caliper_{side}", _tidy(value)[:60], snippet)
        elif re.search(r"\bdis[ck]\b[^:]*\b(?:diameter|size)|^(?:outside\s+)?diameter", low):
            m = re.search(r"\b(\d{3})(?:\.\d)?\s*mm\b", value, I)
            add(f"brake_disc_{side}", f"{m.group(1)} mm" if m else None, snippet)
    elif section == "tire" and side and "size" in low and "rim" not in low:
        add(f"tire_size_{side}", tire(value), snippet)
    elif section in ("wheel", "tire") and side and re.search(r"size|dimension", low):
        add(f"rim_size_{side}", rim(value), snippet)
    elif section == "drive":
        if low in ("make", "manufacturer", "brand"):
            chain["make"] = _tidy(value)
        elif low in ("type", "size", "type/manufacturer", "make and type", "drive chain", "chain"):
            c = CHAIN_CODE_RE.search(value)
            if c:
                chain["code"] = f"{c.group(1)} {c.group(2)}".strip()
                chain["snippet"] = snippet
        elif "links" in low:
            n = LINKS_RE.search(value)
            if n:
                chain["links"] = re.sub(r"\s", "", n.group(1))
    elif section == "plug":
        if low in ("make", "manufacturer", "brand"):
            plug["make"] = _tidy(value)
        elif low in ("type", "make and type", "manufacturer/model"):
            c = PLUG_CODE_RE.search(value)
            if c:
                plug["code"], plug["snippet"] = c.group(1), snippet


def _undotted(line: str) -> str:
    m = DOTTED_RE.match(line)
    return f"{m.group(1)} {m.group(2)}" if m and not PAGE_ONLY_RE.match(m.group(2)) else line


def find_bike_specs(pages: list[list[str]], spec_pages: list[bool]) -> dict[str, list[dict]]:
    """key -> [{value, page, snippet}], best first, from each page's tidied lines (see manual_specs.find_specs)."""
    found = _Found()
    pads: dict[str, tuple] = {}
    for n, lines in enumerate(pages):
        lines = [_undotted(x) for x in lines]
        score = 3 if spec_pages[n] else 1

        def add(key: str, value: str | None, snippet: str, page: int = n + 1, score: int = score) -> None:
            found.add(key, value, page, snippet, score)

        section, side, litres = None, None, False
        chain: dict[str, str] = {}
        plug: dict[str, str] = {}
        for i, line in enumerate(lines):
            if re.search(r"(?:\.\s?){4,}", line):
                continue  # a table of contents line
            bare = line.rstrip(" .:")
            head = next(((s, m) for s, m in ((s, p.match(bare)) for s, p in SECTIONS) if m), None)
            alone = SIDE_LINE_RE.match(line)
            label = LABEL_RE.match(line)
            if head:
                section = head[0]
                side = head[1].group(1).lower() if head[1].re.groups and head[1].group(1) else None
            elif alone:
                side = alone.group(1).lower()
            elif OTHER_HEADING_RE.match(bare) and not (section and re.match(r"dimensions\s*:", line, I)):
                section, side = None, None
            elif section and label:
                value = label.group(2) or (lines[i + 1] if i + 1 < len(lines) and not LABEL_RE.match(lines[i + 1]) else "")
                if value:
                    _label(section, side, label.group(1).strip(), value, chain, plug, add, " ".join(lines[max(0, i - 1):i + 3]))
            if UNIT_HEAD_RE.search(line) and re.search(r"\b(?:fluids?|lubricants?|capacit\w+)\b", line, I):
                litres = True
            _fluids(lines, i, litres, add)
            _parts(lines, i, add)
        if chain.get("code"):
            name = " ".join(x for x in (chain.get("make", ""), chain["code"]) if x)
            add("chain_size", name + (f" x {chain['links']}" if chain.get("links") else ""), chain["snippet"])
        if plug.get("code"):
            add("spark_plug_part", " ".join(x for x in (plug.get("make", ""), plug["code"]) if x), plug["snippet"])
        text = re.sub(r"(?<=[a-z])- (?=[a-z])", "", " ".join(lines))   # "brake pad thick- ness", split at the end of a line
        _sentences(text, add)
        page_pads: dict[str, tuple] = {}
        _pad_limits(text, add, page_pads)
        for side, (value, snippet) in page_pads.items():
            pads.setdefault(side, (value, n + 1, snippet))
    if pads:
        values = {v[0] for v in pads.values()}
        value = f"Front {pads['front'][0]}, rear {pads['rear'][0]}" if len(values) > 1 else next(iter(values)) + ("" if len(pads) > 1 else f" ({next(iter(pads))})")
        at = pads.get("front") or pads["rear"]
        found.add("brake_pad_wear_limit", value, at[1], at[2], 10)
    return {key: [{"value": o[0], "page": o[1], "snippet": o[2]} for o in sorted(opts.values(), key=lambda o: (-o[3], o[1]))[:4]]
            for key, opts in found.keys.items()}


def plausible(key: str, value: str, snippet: str) -> bool:
    """Whether a value found by the general rules makes sense for a motorcycle."""
    if key.startswith("bulb_") and re.fullmatch(r"\d{3}", value):
        return value in ("158", "168", "194")   # "Brake light switches 160" is a page number
    if key == "coolant_type" and value.lower().startswith("see "):
        return False   # "See Engine Coolant Recommendation"
    if key == "oil_filter_part" and re.search(r"\bwrench\b", snippet, I):
        return False   # "Oil filter wrench (Part No. 09915-40620)" is the tool
    if key in ("tire_pressure_front", "tire_pressure_rear"):
        # "Front: 250 kPa (36 psi) Rear:": the number belongs to the word before it.
        at = snippet.find(re.match(r"[\d.]+", value).group(0)) if re.match(r"[\d.]+", value) else -1
        named = SIDE_WORD_RE.findall(snippet[:max(at, 0)])
        return not named or named[-1].lower() == key[14:]
    if key == "idle_speed":
        return int(re.match(r"\d+", value).group(0)) <= 2000   # "don't hold it above 2500 rpm" isn't the idle speed
    if key in ("sprocket_front", "sprocket_rear"):
        return bool(re.search(r"\bsprocket", snippet, I)) and (10 <= int(value) <= 25 if key == "sprocket_front" else 26 <= int(value) <= 70)
    return True
