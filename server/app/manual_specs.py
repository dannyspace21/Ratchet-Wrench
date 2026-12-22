"""
manual_specs.py — find fluid specs and capacities in an owner's manual.

The owner's manual is the most trustworthy source for what oil, coolant,
transmission fluid and brake fluid a vehicle takes, and how much.  This
module reads the text of the manual (extracted by the sandboxed PDF worker)
and PROPOSES values: every candidate comes with the page number and the line
it was found on, and nothing is saved until the person approves it on the
review screen (exactly like the door-sticker scan).

Rules:
  * Nothing is guessed.  A value is only proposed when the manual's own text
    contains it next to the right words (e.g. "0W-20" on a line about engine
    oil).  If several different values are found (e.g. "0W-20" and "5W-30
    in an emergency"), all are offered and the person picks.
  * Pages that look like the manual's specifications / capacities section
    rank first.
  * Values are kept as the manual writes them ("5.7 L (6.0 qt)").
"""

from __future__ import annotations

import logging
import re

log = logging.getLogger("ratchetwrench.manual")

QTY = r"\d{1,3}(?:[.,]\d{1,2})?\s*(?:L|liters?|litres?|US\s*qt\.?|qt\.?|quarts?|gal\.?|gallons?|US\s*gal\.?|Imp\.?\s*qt\.?)\b"
QTY_RE = re.compile(QTY + r"(?:\s*\([^)]{0,40}\))?", re.IGNORECASE)
ENGINE_AFTER_RE = re.compile(r"\s*(?:/\s*\d|EcoBoost|Duratec|engine|turbo|TFSI|TSI|TDI|GDI|hybrid|FHEV|PHEV|HEV|V\d|I\d|\d-cyl|all-wheel|front-wheel|rear-wheel|four-wheel|AWD|FWD|RWD|4WD|4x4)", re.IGNORECASE)
VISC_RE = re.compile(r"\b(?:SAE\s*)?(0W|5W|10W|15W|20W)\s*-?\s*(\d{2})\b", re.IGNORECASE)
OIL_STD_RE = re.compile(r"\b(API\s+S[A-Z](?:\s*(?:/|,|or)\s*S[A-Z])?|ILSAC\s+GF-?\d[A-Z]?|ACEA\s+[A-C]\d(?:/[A-C]\d)?)\b", re.IGNORECASE)
BRAKE_RE = re.compile(r"\bDOT[\s-]?(3|4|5\.1|5)\b(\s*LV\b)?|\bSAE\s?J1703\b|\bFMVSS\s*(?:No\.?\s*)?116\b", re.IGNORECASE)
FL_COOLANT_RE = re.compile(r"\bFL-?(\d{2})\b")  # Mazda's "FL-22"
# Which engine (and region) an oil grade / capacity is for: "SKYACTIV-G 2.5T", "2.0L EcoBoost", "2.5L 4-cylinder".  Only the manual's own words.
ENGINE_LABEL_RE = re.compile(r"SKYACTIV-[GDX]\s?\d\.\d(?!\d)(?:T\b)?|\b\d\.\d\s?L\s+(?:EcoBoost|Turbo|V6|V8|I4|I-4|Hybrid|Diesel|4-cylinder|6-cylinder)\b", re.IGNORECASE)
REGION_RE = re.compile(r"(?:Except\s+)?U\.S\.A\.(?:\s*,\s*(?:and\s+)?Canada)?|\bCanada\b|\bMexico\b", re.IGNORECASE)
ENGINE_DEPENDENT = ("oil_type", "oil_capacity")


def _engine_label(lines: list[str], i: int) -> str | None:
    """The engine (with its region heading, if one comes first) named in the few lines up to and including line i."""
    text = " ".join(lines[max(0, i - 5):i + 1])
    engines = list(ENGINE_LABEL_RE.finditer(text))
    if not engines:
        return None
    last = engines[-1]
    label = re.sub(r"\s+", " ", last.group(0))
    regions = [m for m in REGION_RE.finditer(text) if m.start() < last.start()]
    return f"{label} ({re.sub(r'\s+', ' ', regions[-1].group(0))})" if regions else label


ATF_RE = re.compile(r"(ATF\s?(?:WS|T-IV|Type\s?T-IV|SP-?[IV]{1,4}|DW-1|Z-1|\+4|Matic[\w -]{0,10})|Dexron[®™\w -]{0,12}|Mercon[®™\w -]{0,12}|CVT\s?Fluid[\w -]{0,15}|CVTF[\w -]{0,10}|ATF\s?(?-i:[A-Z0-9+-]{2,8})|(?-i:(?:WSS|WSD|WSE)-[A-Z0-9]{3,}-[A-Z0-9]{1,3}))", re.IGNORECASE)
GEAR_RE = re.compile(r"\b(\d{2}W-\d{2,3}|API\s+GL-[45]|GL-[45]|Hypoid gear oil[\w -]{0,20})\b", re.IGNORECASE)
PLUG_RE = re.compile(r"\b(?:(DENSO|NGK|Champion|Bosch|Motorcraft|AC\s?Delco|Autolite)\s+)?([A-Z]{1,6}\d{1,3}[A-Z0-9]{0,6}(?:-[A-Z0-9]{1,6})?)\b")
# A plug code on its own (no maker named): letters, 1-2 digits, letters, e.g. BKR6E-11, FK20HBR11, K20PR-U11 — never a model name like RC350.
PLUG_CODE_RE = re.compile(r"^[A-Z]{1,3}\d{1,2}[A-Z]{1,4}\d{0,2}(?:-[A-Z0-9]{1,4})?$")
# Cross-references ("(→P. 211)", with the arrow glyph and sometimes kerned digits "P.  2 0 8"): page numbers, not values.
PAGE_REF_RE = re.compile(r"[\uf0ae→]?\s*\(?\s*[\uf0ae→]?\s*\bP\.\s*(?:\d\s?){1,4}\)?")
LEADER_RE = re.compile(r"(?:\.\s?){4,}|(?:…\s?){2,}")   # "Fog light switch ........ 216": a table of contents or index line
PRESSURE_NOISE_RE = re.compile(r"\b(add|below|between|under(?=\s+\d)|less\s+than|lower\s+than|above|exceed\w*|maximum|max\.?|increase|reduce|at\s+least)\b", re.IGNORECASE)
NUMBER_UNIT_RE = re.compile(r"\d[\d,.]{2,6}\s*(?:kg|lb)s?\b", re.IGNORECASE)
WEIGHT_WARNING_RE = re.compile(r"\b(over|exceed\w*|more\s+than|less\s+than|above|below|up\s+to|at\s+least)\b", re.IGNORECASE)
WEIGHT_DEFINITION_RE = re.compile(r"^\s*(?:\(?[\d,]+\s*(?:lb|lbs|kg)\.?\)?\s*)*(?:or\s+(?:less|more|greater|lower|under|over)|and\s+(?:less|under|over))", re.IGNORECASE)
TORQUE_RE = re.compile(r"\b(\d{2,3})\s*(?:f\s?t[\s·•.\-]{0,3}lbf?|lbf?[\s·•.\-]{0,3}ft)\b|\b(\d{2,3})\s*N\s?[·•.]?\s?m\b", re.IGNORECASE)

INCH_RE = re.compile(r"(\d{1,2}(?:\.\d)?)\s*(?:in\.?(?![a-z])|inch(?:es)?\b|\")", re.IGNORECASE)
MM_RE = re.compile(r"(\d{3,4})\s*mm\b", re.IGNORECASE)
PSI_RE = re.compile(r"(\d{2})\s*psi\b", re.IGNORECASE)
KPA_RE = re.compile(r"(\d{3})\s*kPa\b", re.IGNORECASE)
BATTERY_RE = re.compile(r"\bgroup\s*(?:size\s*)?(?:no\.?\s*)?[:#]?\s*(\d{2,3}[A-Z]{0,2}|H\d|LN\d)\b|\b(\d{2,3}[A-H]\d{2}[LR]?(?:\(S\))?)\b|\b(LN\d|H\d{1,2}|T\d[A-Z]?)\b(?=[^a-z]*(?:AGM|battery|$))", re.IGNORECASE)
PART_NO_RE = re.compile(r"\b([A-Z0-9]{2,6}-[A-Z0-9]{3,6}(?:-[A-Z0-9]{1,5})?)\b")
MOTORCRAFT_PLUG_RE = re.compile(r"\b(SP-\d{2,4}(?:-[A-Z0-9]{1,3})?)\b")          # Ford's spark plugs: SP-597-X
FORD_WIPER_RE = re.compile(r"\b([A-Z]{2}-\d{3,4}-[A-Z])\b\s*\(\s*(driver|passenger)(?:['’]?s)?\s*side\s*\)", re.IGNORECASE)   # WW-2502-A (driver side)
FORD_BATTERY_RE = re.compile(r"\bBAG[M]?-(\d{2})(H\d)?[A-Z]?\d?-(\d{3})\b")      # BAGM-48H6-760: AGM, group 48 (H6), 760 CCA
FILTER_PART_RE = re.compile(r"\b([A-Z]{2}-\d{3,4}(?:-[A-Z0-9]{1,3})?)\b")          # FA-2064, FP-100-A, FL-2127
RIM_RE = re.compile(r"\b(\d{2}(?:\.\d)?\s*[x×]\s*\d{1,2}(?:\.\d)?\s*J{1,2})\b|\b(\d{2})\s{1,3}(\d{1,2}(?:\.\d)?J)\b", re.IGNORECASE)  # "18 x 8J", or "18  8J" when the × was lost in the PDF
OCTANE_RE = re.compile(r"(?:octane(?:\s+number|\s+rating)?[^0-9]{0,25}(\d{2})|(\d{2})\s*(?:octane|AKI|RON|\(R\s*\+\s*M\)\s*/\s*2))", re.IGNORECASE)
CHAIN_RE = re.compile(r"\b(\d{3})(?:\s*[A-Z]{0,4}\d?)?\s*(?:[x×]\s*(\d{2,3})|[^0-9]{0,20}?(\d{2,3})\s*links)", re.IGNORECASE)
TEETH_RE = re.compile(r"(\d{2})\s*(?:T\b|teeth)", re.IGNORECASE)
SLACK_RE = re.compile(r"(\d{1,2}(?:\.\d)?\s*(?:[–-]|to)\s*\d{1,2}(?:\.\d)?\s*mm|\d{1,2}(?:\.\d)?\s*mm)", re.IGNORECASE)
FORK_RE = re.compile(r"\b(\d{1,2}W(?:-\d{2})?|G\s?\d{1,2}|SS-\d{1,2}|#\s?\d{1,2})\b", re.IGNORECASE)
SEATS_RE = re.compile(r"(\d{1,2})\s*(?:persons?|people|passengers?|occupants|seats?)\b|\bcapacity[^0-9]{0,15}(\d{1,2})\b", re.IGNORECASE)

BULB_RE = re.compile(r"\b(H\d{1,2}[A-Z]?|HB[1-5]|HIR[12]|D[1-8][SR]|9\d{3}(?:LL|XS|HP)?|[1-9]\d{2,3}(?:[A-Z]{1,3})?|WY?\d{1,2}W|P\d{2}(?:/\d{1,2})?W|PY\d{2}W|LED)\b")
REFRIGERANT_RE = re.compile(r"\b(?:R|HFO|HFC)\s?-?\s?(1234yf|134a|744)\b", re.IGNORECASE)
REFRIG_AMOUNT_RE = re.compile(r"(\d{3,4})\s*(?:±\s*\d{1,3}\s*)?g\b|(\d{1,2}(?:\.\d{1,2})?)\s*oz\b", re.IGNORECASE)
GAP_RE = re.compile(r"(\d\.\d{1,2})\s*(?:(?:[–-]|to)\s*(\d\.\d{1,2}))?\s*mm", re.IGNORECASE)
CCA_RE = re.compile(r"(\d{3,4})\s*(?:CCA\b|A?\s*\(?\s*CCA|cold[\s-]+cranking)", re.IGNORECASE)
RPM_RE = re.compile(r"(\d{1,2},?\d{3})\s*(?:±\s*(\d{2,3})\s*)?(?:r/min|rpm|min-1|min⁻¹)", re.IGNORECASE)
MM_SMALL_RE = re.compile(r"(\d{1,2}(?:\.\d{1,2})?(?:\s*(?:[–-]|to)\s*\d{1,2}(?:\.\d{1,2})?)?)\s*mm\b", re.IGNORECASE)

# Lights in a bulb table: each label's value is the bulb number after it.
BULB_WORDS = {
    "bulb_low_beam": r"low[\s-]*beam|dipped\s+beam",
    "bulb_high_beam": r"high[\s-]*beam|main\s+beam",
    "bulb_fog": r"fog\s+(?:lights?|lamps?)",
    "bulb_turn_front": r"front\s+(?:side\s+)?turn\s+signal|turn\s+signal\s+lights?\s*\(?front|front\s+direction",
    "bulb_turn_rear": r"rear\s+(?:side\s+)?turn\s+signal|turn\s+signal\s+lights?\s*\(?rear|rear\s+direction",
    "bulb_brake_tail": r"(?:stop|brake)\s*(?:/|and|&)\s*tail|tail\s*(?:/|and|&)\s*(?:stop|brake)|(?:stop|brake)\s+lights?|tail\s+lights?",
    "bulb_reverse": r"back[\s-]*up\s+lights?|reverse\s+lights?|reversing\s+lights?",
    "bulb_license": r"licen[cs]e\s+plate\s+lights?",
}
ANY_LIGHT_RE = re.compile("|".join(f"(?:{w})" for w in BULB_WORDS.values()) + r"|\bturn\s+signal|\bside\s+marker|\binterior\b|\bdome\b|\bmap\s+light", re.IGNORECASE)

# Words that say which side / position a value is for ("Front 33 psi  Rear 35 psi").
SIDE_RE = re.compile(r"\b(front|rear|driver(?:['’]?s)?(?:\s+side)?|passenger(?:['’]?s)?(?:\s+side)?|spare|temporary|compact|left|right)\b", re.IGNORECASE)
SIDE_OF = {"front": "front", "rear": "rear", "driver": "driver", "left": "driver", "passenger": "passenger", "right": "passenger",
           "spare": "spare", "temporary": "spare", "compact": "spare"}

SPEC_WORDS = re.compile(r"capacit|specification|fluid\s+and\s+lubricant|lubricant|maintenance\s+data", re.IGNORECASE)

NEVER_RE = re.compile(r"(?!)")   # a spec with no line rule

# key -> (words that must appear on the line, how to pull the value out)
RULES: dict[str, tuple[re.Pattern, str]] = {
    "oil_type": (re.compile(r"engine\s+oil|oil\s+(?:grade|type|viscosity|quality)|motor\s+oil|recommended\s+oil", re.I), "oil"),
    "oil_capacity": (re.compile(r"(?:engine\s+oil|oil\s+capacity|oil\s+change)[^.]{0,60}(?:filter|capacit|drain|refill)|with\s+(?:oil\s+)?filter|including\s+(?:the\s+)?oil\s+filter", re.I), "qty"),
    "coolant_type": (re.compile(r"\bcoolant\b[^.]{0,40}(?:type|use|recommend|genuine|long\s*life|antifreeze|LLC)|\bantifreeze\b", re.I), "coolant"),
    "coolant_capacity": (re.compile(r"(?:engine\s+)?coolant[^.]{0,40}(?:capacit|system)|cooling\s+system", re.I), "qty"),
    "transmission_fluid_type": (re.compile(r"(?<!manual\s)(?:automatic\s+)?transmission\s+fluid|\bATF\b|\bCVT\b\s*fluid|transaxle\s+fluid", re.I), "atf"),
    "transmission_fluid_capacity": (re.compile(r"(?<!manual\s)(?:automatic\s+)?transmission(?:\s+fluid)?[^.]{0,40}capacit|transaxle[^.]{0,30}capacit|\bATF\b[^.]{0,30}capacit", re.I), "qty"),
    "brake_fluid_type": (re.compile(r"brakes?(?:\s*(?:and|/)\s*clutch)?\s+fluid|\bbrakes?\b[^.]{0,20}\bcircuits?\b", re.I), "brake"),
    "clutch_fluid_type": (re.compile(r"\bclutch\s+(?:hydraulic\s+)?(?:fluid|circuits?)\b", re.I), "brake"),
    "differential_fluid_type": (re.compile(r"(?<!front\s)differential(?:\s+(?:gear\s+)?oil|\s+fluid)?", re.I), "gear"),
    "fuel_capacity": (re.compile(r"fuel\s+tank|fuel\s+capacit", re.I), "qty"),
    "spark_plug_part": (re.compile(r"spark\s+plug|ignition\s+system", re.I), "plug"),
    "lug_nut_torque": (re.compile(r"(?:lug|wheel)\s+nut[^.]{0,40}torque|torque[^.]{0,30}(?:lug|wheel)\s+nut|^wheel\s+nuts?\b", re.I), "torque"),
    "oil_filter_part": (re.compile(r"oil\s+filter[^.]{0,30}(?:part|no\.|number|genuine)|oil\s+filter\s*[:#]|\bengine\s+oil\s+filter\b", re.I), "partno"),
    "air_filter_part": (re.compile(r"(?<!cabin\s)\bair\s+filter(?:\s+element)?\b", re.I), "filterpart"),
    "cabin_filter_part": (re.compile(r"cabin\s+air\s+filter|cabin\s+filter|pollen\s+filter", re.I), "filterpart"),
    "power_steering_fluid_type": (re.compile(r"power\s+steering\s+fluid", re.I), "atf"),
    "fork_oil_type": (re.compile(r"fork\s+oil", re.I), "fork"),
    "fuel_type": (re.compile(r"\boctane\b|\bAKI\b|\(R\s*\+\s*M\)\s*/\s*2", re.I), "octane"),
    "tire_size_front": (re.compile(r"\btires?\b|\btyres?\b", re.I), "tire@front"),
    "tire_size_rear": (re.compile(r"\btires?\b|\btyres?\b", re.I), "tire@rear"),
    "tire_size_spare": (re.compile(r"spare|temporary\s+(?:use\s+)?tire|compact\s+spare", re.I), "spare_tire"),
    "tire_pressure_front": (re.compile(r"(?:tire|tyre|inflation)\s+(?:inflation\s+)?pressure|cold\s+tire", re.I), "psi@front"),
    "tire_pressure_rear": (re.compile(r"(?:tire|tyre|inflation)\s+(?:inflation\s+)?pressure|cold\s+tire", re.I), "psi@rear"),
    "tire_pressure_spare": (re.compile(r"(?:tire|tyre|inflation)\s+(?:inflation\s+)?pressure|cold\s+tire", re.I), "psi@spare"),
    "rim_size_front": (re.compile(r"\bwheel\s+size|\brim\s+size|\bwheel\b[^.]{0,20}\b\d{2}\s*[x×]", re.I), "rim@front"),
    "rim_size_rear": (re.compile(r"\bwheel\s+size|\brim\s+size|\bwheel\b[^.]{0,20}\b\d{2}\s*[x×]", re.I), "rim@rear"),
    "battery_group": (re.compile(r"\bbattery\b", re.I), "battery"),
    "wiper_size_driver": (re.compile(r"\bwiper", re.I), "inch@driver"),
    "wiper_size_passenger": (re.compile(r"\bwiper", re.I), "inch@passenger"),
    "seating_capacity": (re.compile(r"seating\s+capacity|number\s+of\s+(?:seats|occupants|passengers)", re.I), "seats"),
    "curb_weight": (re.compile(r"curb\s+weight|kerb\s+weight", re.I), "lb"),
    "wheelbase": (re.compile(r"wheel\s*base", re.I), "length"),
    "chain_size": (re.compile(r"drive\s+chain|\bchain\b[^.]{0,20}(?:size|type|links)", re.I), "chain"),
    "sprocket_front": (re.compile(r"sprocket|gear\s+ratio", re.I), "teeth@front"),
    "sprocket_rear": (re.compile(r"sprocket|gear\s+ratio", re.I), "teeth@rear"),
    "chain_slack": (re.compile(r"chain\s+(?:slack|free\s*play|play|deflection)", re.I), "slack"),
    "manual_transmission_oil_type": (re.compile(r"manual\s+trans(?:mission|axle)", re.I), "gear"),
    "manual_transmission_oil_capacity": (re.compile(r"manual\s+trans(?:mission|axle)", re.I), "qty"),
    "front_differential_fluid_type": (re.compile(r"front\s+differential", re.I), "gear"),
    "transfer_case_fluid_type": (re.compile(r"transfer\s+(?:case|unit|gear)", re.I), "gearatf"),
    "washer_fluid_capacity": (re.compile(r"washer\s+(?:fluid|reservoir|tank)", re.I), "qty"),
    "ac_refrigerant": (re.compile(r"refrigerant|air\s+condition(?:ing|er)\s+(?:system|gas)|\bA/C\b", re.I), "refrigerant"),
    "towing_capacity": (re.compile(r"towing\s+capacity|maximum\s+trailer|trailer\s+(?:weight|towing)", re.I), "lb:500"),
    "payload_capacity": (re.compile(r"payload|load\s+capacity|vehicle\s+capacity\s+weight|occupants\s+and\s+cargo|maximum\s+load", re.I), "lb:300"),
    "battery_cca": (re.compile(r"\bbattery\b|cold[\s-]+cranking", re.I), "cca"),
    "spark_plug_gap": (re.compile(r"\bgap\b", re.I), "gap"),   # only counts under a spark plug / ignition system heading (see find_specs)
    **{key: (re.compile(words, re.I), "bulb") for key, words in BULB_WORDS.items()},
    "fork_oil_capacity": (NEVER_RE, "section"),   # these three only come from section_values()
    "brake_pad_front": (NEVER_RE, "section"),
    "brake_pad_rear": (NEVER_RE, "section"),
    "front_axle_torque": (re.compile(r"front\s+axle", re.I), "torque"),
    "rear_axle_torque": (re.compile(r"rear\s+axle", re.I), "torque"),
    "drain_bolt_torque": (re.compile(r"drain\s+(?:bolt|plug)", re.I), "torque"),
    "valve_clearance_intake": (re.compile(r"valve\s+clearance", re.I), "valve@intake"),
    "valve_clearance_exhaust": (re.compile(r"valve\s+clearance", re.I), "valve@exhaust"),
    "idle_speed": (re.compile(r"idl(?:e|ing)\s+speed", re.I), "rpm"),
    "brake_pad_wear_limit": (re.compile(r"pad[^.]{0,30}(?:wear\s+limit|service\s+limit|minimum\s+thickness)|lining\s+(?:wear\s+)?limit", re.I), "padmm"),
    "gvwr": (re.compile(r"gross\s+vehicle\s+weight(?:\s+rating)?|\bG\.?V\.?W\.?R\b", re.I), "weight"),
    "gawr_front": (re.compile(r"(?:gross\s+axle\s+weight(?:\s+rating)?|\bG\.?A\.?W\.?R\b)[^.]{0,25}\bfront\b|\bfront\b[^.]{0,15}(?:gross\s+axle\s+weight|\bGAWR\b)", re.I), "weight"),
    "gawr_rear": (re.compile(r"(?:gross\s+axle\s+weight(?:\s+rating)?|\bG\.?A\.?W\.?R\b)[^.]{0,25}\brear\b|\brear\b[^.]{0,15}(?:gross\s+axle\s+weight|\bGAWR\b)", re.I), "weight"),
}

LABELS = {
    "oil_type": "Engine oil type / viscosity", "oil_capacity": "Engine oil capacity (with filter)",
    "coolant_type": "Coolant type", "coolant_capacity": "Coolant capacity",
    "transmission_fluid_type": "Transmission fluid type", "transmission_fluid_capacity": "Transmission fluid capacity",
    "brake_fluid_type": "Brake fluid type", "differential_fluid_type": "Differential fluid type",
    "fuel_capacity": "Fuel tank capacity", "spark_plug_part": "Spark plug part number", "lug_nut_torque": "Lug nut torque",
    "gvwr": "GVWR (lb)", "gawr_front": "GAWR front (lb)", "gawr_rear": "GAWR rear (lb)",
    "oil_filter_part": "Oil filter part number", "air_filter_part": "Engine air filter part number", "cabin_filter_part": "Cabin air filter part number", "power_steering_fluid_type": "Power steering fluid type", "fork_oil_type": "Fork oil type",
    "fuel_type": "Fuel (octane)", "tire_size_front": "Tire size — front", "tire_size_rear": "Tire size — rear", "tire_size_spare": "Tire size — spare",
    "tire_pressure_front": "Tire pressure — front", "tire_pressure_rear": "Tire pressure — rear", "tire_pressure_spare": "Tire pressure — spare",
    "rim_size_front": "Wheel size — front", "rim_size_rear": "Wheel size — rear", "battery_group": "Battery group size",
    "wiper_size_driver": "Wiper size — driver", "wiper_size_passenger": "Wiper size — passenger", "seating_capacity": "Seating capacity",
    "curb_weight": "Curb weight", "wheelbase": "Wheelbase", "chain_size": "Drive chain size", "sprocket_front": "Front sprocket teeth",
    "sprocket_rear": "Rear sprocket teeth", "chain_slack": "Chain slack",
    "manual_transmission_oil_type": "Manual transmission oil type", "manual_transmission_oil_capacity": "Manual transmission oil capacity",
    "front_differential_fluid_type": "Front differential fluid type", "transfer_case_fluid_type": "Transfer case fluid type",
    "washer_fluid_capacity": "Washer fluid capacity", "ac_refrigerant": "A/C refrigerant", "towing_capacity": "Towing capacity",
    "payload_capacity": "Payload / load capacity", "battery_cca": "Battery CCA", "spark_plug_gap": "Spark plug gap",
    "bulb_low_beam": "Low beam bulb", "bulb_high_beam": "High beam bulb", "bulb_fog": "Fog light bulb",
    "bulb_turn_front": "Front turn signal bulb", "bulb_turn_rear": "Rear turn signal bulb", "bulb_brake_tail": "Brake / tail bulb",
    "bulb_reverse": "Reverse light bulb", "bulb_license": "License plate bulb", "front_axle_torque": "Front axle torque",
    "rear_axle_torque": "Rear axle nut torque", "drain_bolt_torque": "Oil drain bolt torque",
    "valve_clearance_intake": "Valve clearance — intake", "valve_clearance_exhaust": "Valve clearance — exhaust",
    "idle_speed": "Idle speed", "brake_pad_wear_limit": "Brake pad wear limit",
    "clutch_fluid_type": "Clutch fluid type", "fork_oil_capacity": "Fork oil capacity",
    "brake_pad_front": "Brake pad material — front", "brake_pad_rear": "Brake pad material — rear",
}

_PLUG_NOT = {"FOR", "TYPE", "AND", "THE", "WITH", "NGK", "DENSO", "SAE", "API", "DOT", "LF", "RF", "MPH"}


def _value(kind: str, text: str) -> str | None:
    """Pull one value of this kind out of a short piece of text (or None)."""
    if kind == "qty":
        for m in QTY_RE.finditer(text):
            # Not an engine size: "… Specification - 2.0L", "1.5L/2.0L EcoBoost", "2.5L Hybrid".
            if re.search(r"[-–/]\s*$", text[:m.start()]) or ENGINE_AFTER_RE.match(text, m.end()):
                continue
            return re.sub(r"\s+", " ", m.group(0)).strip()
        return None
    if kind == "oil":
        vals = _oil_values(text)
        return vals[0] if vals else None
    if kind == "brake":
        # "DOT 3" is what's on the bottle; prefer it over the standard's name.
        ms = list(BRAKE_RE.finditer(text))
        dot = next((m for m in ms if m.group(1)), None)
        if dot:
            return f"DOT {dot.group(1)}" + (" LV" if dot.group(2) else "")
        return re.sub(r"\s+", " ", ms[0].group(0)).upper() if ms else None
    if kind == "atf":
        m = ATF_RE.search(text)
        return re.sub(r"\s+", " ", m.group(1)).strip(" -") if m else None
    if kind == "gear":
        # Gear oil = viscosity + API GL rating when both are given ("75W-90 GL-4").
        visc = re.search(r"\b(\d{2}W(?:-\d{2,3})?)\b", text)
        gl = re.search(r"\b(?:API\s+)?(GL-[3-5])\b", text, re.I)
        if visc or gl:
            return " ".join(x for x in (visc.group(1) if visc else "", gl.group(1).upper() if gl else "") if x)
        m = GEAR_RE.search(text)
        return re.sub(r"\s+", " ", m.group(1)).strip() if m else None
    if kind == "coolant":
        # A coded coolant ("Coolant: FL-22 type" in Mazda's table) is named by its code only.
        code = FL_COOLANT_RE.search(text)
        if code:
            return f"FL-{code.group(1)}"
        # The coolant's own name, e.g. "Toyota Super Long Life Coolant".
        for m in re.finditer(r"((?:[A-Z][\w®™-]*\s+){0,6}(?:Long\s*Life\s*Coolant|LLC|Coolant|Antifreeze)(?:\s*\([^)]{0,30}\))?)", text):
            v = re.sub(r"\s+", " ", m.group(1)).strip()
            if len(v.split()) >= 2 and v.lower() not in {"engine coolant", "the coolant", "coolant type"}:
                return v
        m = re.search(r"\b(?:Antifreeze|Coolant)\s+((?:WSS|WSD|WSE)-[A-Z0-9]{3,}-[A-Z0-9]{1,3})\b", text)
        return f"Antifreeze {m.group(1)}" if m else None
    if kind == "plug":
        vals = _plug_values(text)
        return vals[0] if vals else None
    if kind == "tire":
        from .sticker_parser import TIRE_RE, _tire_string
        m = TIRE_RE.search(text)
        return _tire_string(m) if m and not m.group(0).upper().startswith("T") else None
    if kind == "spare_tire":
        from .sticker_parser import SPARE_RE, TIRE_RE, _tire_string
        m = SPARE_RE.search(text)
        if m:
            return f"T{m.group(1)}/{m.group(2)}{m.group(3).upper()}{m.group(4)}"
        m = TIRE_RE.search(text)
        return _tire_string(m) if m else None
    if kind == "psi":
        # Only values a recommended cold pressure can be (20–70 psi / 140–480 kPa): thresholds
        # in warnings and punctures procedures ("below 19 psi") are not.
        m = next((x for x in PSI_RE.finditer(text) if 20 <= int(x.group(1)) <= 70), None)
        if m:
            return f"{m.group(1)} psi"
        m = next((x for x in KPA_RE.finditer(text) if 140 <= int(x.group(1)) <= 480), None)
        return f"{m.group(1)} kPa" if m else None
    if kind == "inch":
        m = INCH_RE.search(text)
        if m:
            return f"{m.group(1)} in"
        m = MM_RE.search(text)
        return f"{m.group(1)} mm" if m else None
    if kind == "length":
        m = INCH_RE.search(text)
        if m and float(m.group(1)) > 20:
            return f"{m.group(1)} in"
        m = re.search(r"(\d{2,3}(?:\.\d)?)\s*(?:in\.?(?![a-z])|inch(?:es)?\b|\")", text, re.I)
        if m:
            return f"{m.group(1)} in"
        m = MM_RE.search(text)
        return f"{m.group(1)} mm" if m else None
    if kind == "rim":
        m = RIM_RE.search(text)
        if not m:
            return None
        if m.group(2):
            return f"{m.group(2)} x {m.group(3).upper()}"
        return re.sub(r"\s+", "", m.group(1)).replace("×", "x").upper().replace("X", " x ")
    if kind == "battery":
        fb = FORD_BATTERY_RE.search(text)
        if fb:
            return f"Group {fb.group(1)}" + (f" ({fb.group(2)})" if fb.group(2) else "")
        m = BATTERY_RE.search(text)
        if not m:
            return None
        v = next(g for g in m.groups() if g)
        return f"Group {v.upper()}" if m.group(1) else v.upper()
    if kind == "filterpart":
        m = FILTER_PART_RE.search(text)
        return m.group(1) if m else None
    if kind == "partno":
        for m in PART_NO_RE.finditer(text.upper()):
            if re.search(r"\d", m.group(1)) and not re.fullmatch(r"\d{1,2}W-\d{2}", m.group(1)):
                return m.group(1)
        return None
    if kind == "fork":
        m = FORK_RE.search(text)
        return re.sub(r"\s+", "", m.group(1)).upper() if m else None
    if kind == "octane":
        m = OCTANE_RE.search(text)
        if not m:
            return None
        n = m.group(1) or m.group(2)
        return f"{n} octane" if 80 <= int(n) <= 100 else None
    if kind == "seats":
        m = SEATS_RE.search(text)
        n = (m.group(1) or m.group(2)) if m else None
        return n if n and 1 <= int(n) <= 15 else None
    if kind == "chain":
        m = CHAIN_RE.search(text)
        return f"{m.group(1)} x {m.group(2) or m.group(3)}" if m else None
    if kind == "teeth":
        m = TEETH_RE.search(text)
        return m.group(1) if m else None
    if kind == "slack":
        m = SLACK_RE.search(text)
        return re.sub(r"\s+", " ", m.group(1)) if m else None
    if kind == "gearatf":
        return _value("gear", text) or _value("atf", text)
    if kind == "bulb":
        m = BULB_RE.search(text)
        if not m:
            return None
        # "LED" only when it's the light's own entry ("Interior light  LED"), not a remark ("the LED headlight system…").
        if m.group(1) == "LED" and text[:m.start()].strip(" :-–.()"):
            return None
        return m.group(1).upper()
    if kind == "refrigerant":
        m = REFRIGERANT_RE.search(text)
        if not m:
            return None
        v = "R-" + m.group(1).lower().replace("yf", "yf").replace("A", "a")
        a = REFRIG_AMOUNT_RE.search(text[m.end():]) or REFRIG_AMOUNT_RE.search(text)
        if a:
            v += f", {a.group(1)} g" if a.group(1) else f", {a.group(2)} oz"
        return v
    if kind == "gap":
        vals = _gap_values(text)
        return vals[0] if vals else None
    if kind == "cca":
        fb = FORD_BATTERY_RE.search(text)
        if fb:
            return f"{fb.group(3)} CCA"
        m = CCA_RE.search(text)
        return f"{m.group(1)} CCA" if m else None
    if kind == "rpm":
        m = RPM_RE.search(text)
        if not m:
            return None
        return f"{m.group(1).replace(',', '')} ± {m.group(2)} rpm" if m.group(2) else f"{m.group(1).replace(',', '')} rpm"
    if kind == "padmm":
        m = MM_SMALL_RE.search(text)
        return re.sub(r"\s+", " ", m.group(1)) + " mm" if m else None
    if kind == "valve":
        m = re.search(r"(\d\.\d{2}(?:\s*(?:[–-]|to)\s*\d\.\d{2})?)\s*mm", text, re.I)
        return re.sub(r"\s*(?:[–-]|to)\s*", "–", m.group(1)) + " mm" if m else None
    if kind in ("lb", "lb:300", "lb:500"):
        v = _value("weight", text)
        if v and kind != "lb" and int(v) < int(kind.split(":")[1]):
            return None   # "Normal occupant weight 150 lb" is not a payload; 300 lb / 500 lb is the least a car or trailer rating can be
        return f"{v} lb" if v else None
    if kind == "weight":
        # In lb, like the door sticker ("5,000 lb (2,268 kg)" -> "5000").
        from .sticker_parser import _weight
        w = _weight(text.upper())
        if w:
            # "GVWR of 10,000 lb. or less" is a definition, not this vehicle's rating.
            m = re.search(re.escape(w[:1]) + r"[\d,]*\s*lb", text, re.I)
            after = text[m.end():] if m else ""
            if WEIGHT_DEFINITION_RE.match(after.lstrip(". ")):
                return None
        return w
    if kind == "torque":
        ms = list(TORQUE_RE.finditer(text))
        ft = next((m for m in ms if m.group(1)), None)  # ft-lb first (the app's unit), N·m if that's all there is
        if ft:
            return f"{ft.group(1)} ft-lb"
        return f"{ms[0].group(2)} N·m" if ms else None
    return None


def unkern(line: str) -> str:
    """Some PDFs (Toyota's) give headings with the letters spaced out: "Ti r e  s i z e" -> "Tire size".
    Only runs of 3+ one/two-letter pieces with at least two single letters are joined, so ordinary
    short words ("it is a go") are left alone.  Same function on the phone."""
    out = []
    for part in re.split(r"(\s{2,})", line):
        if re.fullmatch(r"\s{2,}", part):
            out.append(part)
            continue
        toks = part.split(" ")
        res, i = [], 0
        while i < len(toks):
            j = i
            while j < len(toks) and re.fullmatch(r"[A-Za-z]{1,2}", toks[j]):
                j += 1
            run = toks[i:j]
            if len(run) >= 3 and sum(1 for t in run if len(t) == 1) >= 2:
                res.append("".join(run))
                i = j
            else:
                res.append(toks[i])
                i += 1
        out.append(" ".join(res))
    return "".join(out)


def _plug_values(text: str) -> list[str]:
    """Spark plug part numbers: a maker's name before the code ("DENSO FK20HBR11"), or a code that
    looks like a plug code on its own.  A model name ("RC350") is not one."""
    out = [m.group(1) for m in MOTORCRAFT_PLUG_RE.finditer(text)]
    for m in PLUG_RE.finditer(text):
        part = m.group(2)
        if part in _PLUG_NOT or not re.search(r"\d", part) or not re.search(r"[A-Z]", part) or len(part) < 4:
            continue
        if not m.group(1) and not PLUG_CODE_RE.match(part):
            continue
        v = f"{re.sub(chr(32), '', m.group(1)).upper() if m.group(1) else ''} {part}".strip()
        if v not in out:
            out.append(v)
    return out


def _gap_values(text: str) -> list[str]:
    out = []
    for m in GAP_RE.finditer(text):
        v = f"{m.group(1)}–{m.group(2)} mm" if m.group(2) else f"{m.group(1)} mm"
        if v not in out:
            out.append(v)
    return out


def _oil_values(text: str) -> list[str]:
    """Every oil grade on the line ("0W-20", then "5W-20 in an emergency"),
    with the oil standard when it's written next to the first one."""
    out: list[str] = []
    std = OIL_STD_RE.search(text)
    for n, m in enumerate(VISC_RE.finditer(text)):
        value = f"{m.group(1).upper()}-{m.group(2)}"
        if n == 0 and std:
            value += " (" + re.sub(r"\s+", " ", std.group(1)) + ")"
        if value not in out:
            out.append(value)
    return out


def _side_word(matched: str) -> str:
    """"Driver's side" / "drivers" / "Driver’s" -> "driver" (the key in SIDE_OF)."""
    first = matched.lower().split()[0]
    first = re.sub(r"['’]?s$", "", first) if first.startswith(("driver", "passenger")) else first
    return first


def _side_segment(text: str, side: str) -> str | None:
    """The part of the text that belongs to one side: from the side word to
    the next side word ("Front 33 psi  Rear 35 psi" -> rear: "Rear 35 psi").
    None if the text names other sides but not this one; the whole text if
    it names no side at all."""
    hits = list(SIDE_RE.finditer(text))
    if not hits:
        return text
    for n, m in enumerate(hits):
        if SIDE_OF.get(_side_word(m.group(1))) == side:
            end = hits[n + 1].start() if n + 1 < len(hits) else len(text)
            seg = text[m.end():end]
            # "Front and rear 35 psi": the value comes after the second word.
            if n + 1 < len(hits) and not seg.strip(" ,/&:").lower() in ("", "and"):
                return seg
            return text[m.end():]
    return None


def _values(kind: str, line: str, window: str) -> list[str]:
    """All values of this kind on the line (oil can list several grades);
    if the line has none, the first one in the next couple of lines."""
    if kind.startswith("valve@"):
        side = kind.split("@")[1]
        for text in (line, window):
            m = re.search(r"\b(intake|inlet|IN)\b" if side == "intake" else r"\b(exhaust|EX)\b", text)
            if m:
                other = re.search(r"\b(exhaust|EX)\b" if side == "intake" else r"\b(intake|inlet|IN)\b", text[m.end():])
                v = _value("valve", text[m.end(): m.end() + other.start()] if other else text[m.end():])
                if v:
                    return [v]
        return []
    if kind == "plug":
        return _plug_values(line) or _plug_values(window)[:1]
    if kind == "gap":
        return _gap_values(line) or _gap_values(window)[:1]
    if "@" in kind:
        base, side = kind.split("@")
        if base == "inch":
            # Some manuals (Ford's) give the blade's part number, with the side after it.
            for fm in FORD_WIPER_RE.finditer(window):
                if fm.group(2).lower() == side:
                    return [fm.group(1).upper()]
        if base == "psi":
            # Never read past a warning word: "…inflation pressure is below 19 psi" isn't the recommended pressure.
            cut = PRESSURE_NOISE_RE.search(window)
            window = window[:cut.start()] if cut else window
        if base in ("tire", "rim") and side in ("front", "rear"):
            line, window = SPARE_ITEM_RE.sub("", line), SPARE_ITEM_RE.sub("", window)  # the spare's size isn't the front/rear tire's
        found = []
        for text in (line, window):
            seg = _side_segment(text, side)
            if seg is None:
                continue
            if seg is text and side in ("driver", "passenger"):
                continue  # no side named: can't tell driver from passenger
            if seg is text and SIDE_RE.search(text) is None and side == "spare":
                continue
            if seg is text and "spare" in text.lower() and side in ("front", "rear"):
                continue
            v = _value(base, seg)
            if v:
                found.append(v)
                break
        return found
    if kind == "oil":
        return _oil_values(line) or _oil_values(window)[:1]
    v = _value(kind, line) or _value(kind, window)
    return [v] if v else []


# Rules whose heading is a few lines above the value (the tire-pressure heading, then "Front: 35 psi" / "Rear: …" /
# "Spare: …" on their own lines; "Ignition system" then "Make DENSO …" and "Gap …"): how many lines above to look.
SECTION_LINES = {"tire_pressure_front": 5, "tire_pressure_rear": 5, "tire_pressure_spare": 5, "tire_size_front": 2,
                 "tire_size_rear": 2, "spark_plug_part": 4, "spark_plug_gap": 4, "rim_size_front": 2, "rim_size_rear": 2}
PLUG_SECTION_RE = re.compile(r"spark\s+plug|ignition\s+system", re.IGNORECASE)
SPARE_ITEM_RE = re.compile(r",?\s*[^,;]*\((?:spare|temporary)[^)]*\)", re.IGNORECASE)  # "…, T155/70D17 110M (spare)"


def _weight_belongs_to_label(words: re.Pattern, line: str, window: str) -> bool:
    """GVWR / GAWR: the number must follow the label directly.  "Do not exceed the GVWR…  If the
    gross trailer weight is over 2000 lb" has the label and a number, but the number isn't the rating."""
    for text in (line, window):
        m = words.search(text)
        if not m:
            continue
        n = NUMBER_UNIT_RE.search(text, m.end())
        if n and not WEIGHT_WARNING_RE.search(text[m.end():n.start()]):
            return True
    return False


# Motorcycle manuals (Ducati's) that print their data as a "fuel, lubricants and other fluids" table with bare litres in the
# last column, and as a list with the label on one line and the value on the next ("Friction material:" / "FERIT I/D 450 FF").
FLUID_TABLE_RE = re.compile(r"\blubricants?\b.*\b(?:dm\s?[3³]|lit(?:re|er)s?)", re.IGNORECASE)
FLUID_TABLE_LINES = 14
LAST_NUMBER_RE = re.compile(r"\s(\d{1,2}(?:[.,]\d{1,2})?)$")
FUEL_ROW_RE = re.compile(r"^fuel\s+tank\b", re.IGNORECASE)
SUMP_ROW_RE = re.compile(r"^(?:oil\s+)?sump\s+and\s+(?:oil\s+)?filter\b", re.IGNORECASE)
FORK_ROW_RE = re.compile(r"^front\s+forks?\s+(?=\S)", re.IGNORECASE)
FORK_AMOUNT_RE = re.compile(r"\s(\d{2,4}(?:\s?±\s?\d{1,2}(?:[.,]\d)?)?)\s?(cm\s?[3³]|cc|ml)(?![A-Za-z0-9])|\s(0[.,]\d{2,3})(?=\s*\()", re.IGNORECASE)
PER_LEG_RE = re.compile(r"\b(?:per|each|for)\s+(?:each\s+)?leg\b", re.IGNORECASE)
SIDE_HEADING_RE = re.compile(r"^(front|rear)(?:\s+brakes?)?\s*:?$", re.IGNORECASE)
FRICTION_RE = re.compile(r"^friction\s+material\s*:\s*(.*)$", re.IGNORECASE)
PAD_NAME_RE = re.compile(r"^(?=.*[A-Za-z]{2})(?=.*\d)[A-Za-z0-9/ .+-]{4,40}$")
PAD_LIMIT_RE = re.compile(r"friction\s+material\b[^.]{0,60}\bpads?\b[^.]{0,40}?(?:at\s+least|about)\s+(\d(?:\.\d)?)\s*mm\b", re.IGNORECASE)
CHAIN_BLOCK_RE = re.compile(r"\bchain\s*:?\s+(?:make\s*:\s*([A-Z]{2,10})\b\.?\s*)?type\s*:\s*(\d{3}(?:\s?[A-Z][A-Z0-9]{0,5})?)\b.{0,60}?\blinks\s*:\s*(\d{2,3})(?:\s*\+\s*(\d)\b)?", re.IGNORECASE)
FINAL_RATIO_RE = re.compile(r"(?:final\s+drive\s+ratio|front\s*/\s*rear\s+sprocket\s+ratio)\s*:\s*(\d{2})\s*/\s*(\d{2})\b", re.IGNORECASE)
CHAIN_TENSION_RE = re.compile(r"\btension\w*\s+(?:of\s+)?(?:the\s+)?(?:drive\s+)?chain\b|\bchain\s+tension", re.IGNORECASE)
CHAIN_DISTANCE_RE = re.compile(r"\bdistance\s+(?:should|must)\s+be\s+(?:within\s+|between\s+)?(\d{1,2})\s*(?:to|and|[–÷-])\s*(\d{1,2})\s*mm\b", re.IGNORECASE)


def section_values(lines: list[str], i: int) -> list[tuple[str, str]]:
    """(key, value) pairs that start on line i and need more than one line, or the table they're in, to read."""
    out: list[tuple[str, str]] = []
    line = lines[i]
    after = " ".join(lines[i:i + 3])

    if any(FLUID_TABLE_RE.search(x) for x in lines[max(0, i - FLUID_TABLE_LINES):i]):
        for key, row in (("fuel_capacity", FUEL_ROW_RE), ("oil_capacity", SUMP_ROW_RE)):
            n = LAST_NUMBER_RE.search(line) if row.search(line) else None
            if n:
                out.append((key, f"{n.group(1)} L"))
        fork = FORK_ROW_RE.search(line)
        amount = FORK_AMOUNT_RE.search(line, fork.end()) if fork else None
        if amount:
            oil = line[fork.end():amount.start()].strip(" -:")
            if re.search(r"[A-Za-z]{3}", oil):
                out.append(("fork_oil_type", oil))
            size = f"{amount.group(1)} {'cm³' if amount.group(2).lower().startswith('cm') else amount.group(2).lower()}" if amount.group(1) else f"{amount.group(3)} L"
            out.append(("fork_oil_capacity", size + (" (per leg)" if PER_LEG_RE.search(line, amount.end()) else "")))

    pad = FRICTION_RE.search(line)
    if pad:
        name = (pad.group(1) or (lines[i + 1] if i + 1 < len(lines) else "")).strip(" .")
        side = next((m.group(1).lower() for m in (SIDE_HEADING_RE.search(x) for x in reversed(lines[max(0, i - 25):i])) if m), None)
        if side and PAD_NAME_RE.search(name):
            out.append((f"brake_pad_{side}", name))
    limit = PAD_LIMIT_RE.search(after)
    if limit and limit.start() < len(line):
        out.append(("brake_pad_wear_limit", f"{limit.group(1)} mm"))

    chain = CHAIN_BLOCK_RE.search(" ".join(lines[i:i + 11]))
    if chain and chain.start() < len(line):
        # "107 + 1 open" is 107 links and the master link: a 108-link chain, as chains are sold.
        links = int(chain.group(3)) + int(chain.group(4) or 0)
        out.append(("chain_size", " ".join(x for x in (chain.group(1), chain.group(2)) if x) + f" x {links}"))
    ratio = FINAL_RATIO_RE.search(after)
    if ratio and ratio.start() < len(line):
        out += [("sprocket_front", ratio.group(1)), ("sprocket_rear", ratio.group(2))]
    gap = CHAIN_DISTANCE_RE.search(after)
    if gap and gap.start() < len(line) and any(CHAIN_TENSION_RE.search(x) for x in lines[max(0, i - 10):i + 1]):
        out.append(("chain_slack", f"{gap.group(1)} - {gap.group(2)} mm"))
    return out


def find_specs(pages: list[str], titles: list[str | None] | None = None) -> list[dict]:
    """[{key, label, options: [{value, page, snippet}]}] — candidates for
    each spec found in the manual, best first.  Specs not found are absent.

    `titles` (optional, one per page): for web manuals with one topic per page
    (Ford's "Engine Oil Capacity and Specification - 2.0L"), the topic title —
    it says what the table below it is about, so the rules also look at it."""
    found: dict[str, dict[str, dict]] = {}

    def add(key: str, value: str, page_no: int, lines: list[str], i: int, spec_page: bool) -> None:
        opts = found.setdefault(key, {})
        dk = re.sub(r"\s+", "", value.lower())   # "DEXRON®II" and "DEXRON® II" are the same value
        o = opts.get(dk)
        if o is None:
            # the line above is in the snippet: it often says which variant a table row is for ("2.0L all-wheel drive.")
            o = opts[dk] = {"value": value, "page": page_no, "snippet": " ".join(lines[max(0, i - 1):i + 3])[:220], "score": 0, "engines": []}
        o["score"] += 3 if spec_page else 1
        if key in ENGINE_DEPENDENT:
            label = _engine_label(lines, i)
            if label and label not in o["engines"]:
                o["engines"].append(label)

    for page_no, text in enumerate(pages, start=1):
        if not text:
            continue
        title = (titles[page_no - 1] if titles and page_no - 1 < len(titles) else None) or ""
        lines = [re.sub(r"[ \t]+", " ", PAGE_REF_RE.sub(" ", unkern(ln))).strip() for ln in text.splitlines()]
        lines = [ln for ln in lines if ln]
        spec_page = bool(SPEC_WORDS.search(text))
        for i, line in enumerate(lines):
            window = " ".join(lines[i:i + 3])  # tables often put the value on the next line
            # A section heading on the line above ("Automatic transmission")
            # gives context to the line below ("Fluid capacity 8.4 L").
            context = (lines[i - 1] + " " + line) if i else line
            if LEADER_RE.search(line):
                continue  # a table of contents / index line: its numbers are page numbers
            for key, (words, kind) in RULES.items():
                back = SECTION_LINES.get(key, 1)
                ctx = " ".join(lines[max(0, i - back):i + 1]) if back > 1 else context
                if title and i > 0:
                    ctx = title + " " + ctx
                if not words.search(ctx):
                    continue
                if key == "spark_plug_gap" and not PLUG_SECTION_RE.search(ctx):
                    continue
                if kind.startswith("psi") and PRESSURE_NOISE_RE.search(context):
                    continue  # "below 19 psi", "Add 3 psi…", "never exceed the maximum…" aren't the recommended pressure
                # Matched only thanks to the heading above: take the value from
                # this line only (the next lines belong to another item).
                own = bool(words.search(line))
                # A heading only carries over to this line if it had no value
                # of its own ("Fork oil: … (10W)" doesn't apply to the next line).
                if back == 1 and not own and _value(kind.split("@")[0], lines[i - 1]):
                    continue
                try:
                    if kind == "refrigerant":
                        # The type and the amount can be on different lines ("Refrigerant - R-1234yf…" / "19.4 oz (0.55 kg)").
                        vals = [v for v in [_value("refrigerant", " ".join(lines))] if v] if REFRIGERANT_RE.search(line) else []
                    elif kind == "bulb":
                        m = words.search(line)
                        seg = line[m.end():] if m else line
                        nxt = ANY_LIGHT_RE.search(seg)
                        vals = [v for v in [_value("bulb", seg[:nxt.start()] if nxt else seg)] if v]
                    else:
                        vals = _values(kind, line, window) if own else _values(kind, line, line)
                        if kind == "weight":
                            vals = [v for v in vals if _weight_belongs_to_label(words, line, window)]
                except Exception:  # noqa: BLE001 — a line the reader can't make sense of is skipped, never an error for the whole manual
                    log.warning("manual reader skipped a line for %s", key, exc_info=True)
                    continue
                for value in vals:
                    add(key, value, page_no, lines, i, spec_page)
            try:
                extra = section_values(lines, i)
            except Exception:  # noqa: BLE001 — same as above: never an error for the whole manual
                log.warning("manual reader skipped a section", exc_info=True)
                extra = []
            for key, value in extra:
                add(key, value, page_no, lines, i, spec_page)
    out = []
    for key in RULES:
        if key not in found:
            continue
        opts = found[key]
        # "0W-20" and "0W-20 (ILSAC GF-5)" are the same answer: keep the one with the qualifier, and its score.
        for low, o in list(opts.items()):
            longer = [x for lk, x in opts.items() if lk != low and lk.startswith(low + "(")]
            if longer:
                best = max(longer, key=lambda x: x["score"])
                best["score"] += o["score"]
                best["engines"] += [e for e in o["engines"] if e not in best["engines"]]
                del opts[low]
        options = sorted(opts.values(), key=lambda o: (-o["score"], o["page"]))[:4]
        for o in options:
            # An oil grade differs by engine: say which engine(s) the manual names it for.
            if o["engines"]:
                o["snippet"] = f"{'; '.join(o['engines'])} — {o['snippet']}"
        out.append({"key": key, "label": LABELS[key],
                    "options": [{k: o[k] for k in ("value", "page", "snippet")} for o in options]})
    return out
