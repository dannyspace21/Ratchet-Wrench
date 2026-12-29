"""
car_specs.py — the car, truck and SUV part of the owner's-manual reader.

The general rules in manual_specs.py read one line at a time.  Many car
manuals print their data in ways that need the table or sentence as a whole:

  * capacities as "14.8 L 15.6 qt" rows, one per engine, under a heading
    (GM: "Engine Cooling System" / "5.3L V8 Engine 14.8 L 15.6 qt");
  * weights and sizes as "label  lbs/kg  4,927/2,235" under a model's name
    (BMW: "530i xDrive"), and tire pressures per model and tire size;
  * parts as "name  maker's number  brand's number" (GM / ACDelco);
  * values inside sentences ("For the 5.3L engine, use SAE 0W-20").

One book covers several models and engines, so a value is kept with the
model or engine it is printed for (its "label"); choose() puts the ones for
the owner's vehicle first.  Nothing is guessed: every value keeps the page
and the line it was found on.

It is used for every vehicle that isn't a motorcycle.
android/…/domain/CarSpecs.kt is a line-for-line port: change both, and
regenerate catalog/manual_tests.json (tools/make_manual_tests.py).
"""

from __future__ import annotations

import re

LABELS = {
    "oil_spec": "Engine oil specification", "transfer_case_fluid_capacity": "Transfer case fluid capacity",
    "wiper_size_rear": "Wiper size — rear", "key_battery": "Key fob battery", "tongue_weight": "Trailer tongue weight (maximum)",
    "tread_depth_min": "Tire tread — minimum depth", "length": "Overall length", "width": "Overall width", "height": "Overall height",
    "engine_code": "Engine model",
}

I = re.IGNORECASE
MAX_OPTIONS = 8   # one book can cover this many models or tire sizes

# --- Repairs to the text of a whole document ---------------------------------
# A column's first line loses its first letters to a line of their own ("Ma" / "intenance", "th" / "e").
SPLIT_START_RE = re.compile(r"^((?:[•▷–-]\s*)?[A-Za-z]{1,2})\n(?=[a-z])", re.M)
SPLIT_SURE_RE = re.compile(r"^[A-Z][a-z]\n(?=[a-z])", re.M)
# "See Exterior Care 3 404.": the arrow before a page number comes out of GM's PDFs as a "3".
ARROW_REF_RE = re.compile(r"(?<=[A-Za-z)”\"])[ ]{1,2}3[ ]{1,2}\d{1,3}(?=[\s.,;)]|$)|^3[ ]{1,2}\d{2,3}(?=[\s.,;)]|$)", re.M)

# "ﬁlter" in one letter, and the mark a phone's PDF reader leaves where a word was split at the end of a line.
LIGATURES = {"\ufb00": "ff", "\ufb01": "fi", "\ufb02": "fl", "\ufb03": "ffi", "\ufb04": "ffl", "\ufffe": ""}
LIGATURE_RE = re.compile("[\ufb00-\ufb04\ufffe]")


def repair(pages: list[str]) -> list[str]:
    """Undo faults some PDFs have on every page; a document without them is left exactly as it is."""
    if any(LIGATURE_RE.search(t) for t in pages if t):
        pages = [LIGATURE_RE.sub(lambda m: LIGATURES[m.group(0)], t) if t else t for t in pages]
    need = max(2, len(pages) // 20)
    if sum(1 for t in pages if t and SPLIT_SURE_RE.search(t)) >= need:
        pages = [SPLIT_START_RE.sub(r"\1", t) if t else t for t in pages]
    if sum(1 for t in pages if t and ARROW_REF_RE.search(t)) >= max(3, len(pages) // 10):
        pages = [ARROW_REF_RE.sub("", t) if t else t for t in pages]
    return pages


# --- Rows --------------------------------------------------------------------
METRIC_US_RE = re.compile(r"^(.*?)\s*\b(\d{1,3}\.\d{1,2})\s*L\s+(\d{1,3}\.\d{1,2})\s*(qt|gal)\b", I)
CAPACITY_OF = [
    ("transfer_case_fluid_capacity", re.compile(r"transfer\s+case", I)),
    ("coolant_capacity", re.compile(r"cooling\s+system|coolant", I)),
    ("oil_capacity", re.compile(r"engine\s+oil", I)),
    ("transmission_fluid_capacity", re.compile(r"transmission|transaxle", I)),
    ("fuel_capacity", re.compile(r"fuel\s+tank", I)),
]
SLASH_RE = re.compile(r"^(.+?),?\s+(?:approx\.\s+)?(lbs?/kg|in/mm|US\s+gal/lit(?:er|re)s?)\s+([\d,]+(?:\.\d+)?)/([\d,]+(?:\.\d+)?)$", I)
SLASH_OF = [
    ("gvwr", re.compile(r"gross\s+vehicle\s+weight", I)), ("gawr_front", re.compile(r"front\s+axle\s+(?:weight|load)", I)),
    ("gawr_rear", re.compile(r"rear\s+axle\s+(?:weight|load)", I)), ("payload_capacity", re.compile(r"^payload", I)),
    ("curb_weight", re.compile(r"(?:curb|unladen)\s+weight", I)), ("fuel_capacity", re.compile(r"^fuel\s+tank", I)),
    ("wheelbase", re.compile(r"^wheelbase", I)), ("length", re.compile(r"^(?:overall\s+)?length$", I)),
    ("height", re.compile(r"^(?:overall\s+)?height$", I)), ("width", re.compile(r"^(?:overall\s+)?width(?:\s+without\s+mirrors)?$", I)),
]
MODEL_LINE_RE = re.compile(r"^(?=.{2,45}$)(?=.*[A-Za-z])(?=.*\d)[A-Z0-9][\w ,.+-]*$")
PART_ROW_RE = re.compile(r"^(.+?)\s+(\d{8})\s+([A-Z0-9][A-Z0-9-]{2,11})$")
PART_OF = [
    ("cabin_filter_part", re.compile(r"(?:passenger\s+compartment|cabin)\s+air\s+filter", I)), ("oil_filter_part", re.compile(r"oil\s+filter", I)),
    ("air_filter_part", re.compile(r"air\s+(?:cleaner|filter)", I)), ("spark_plug_part", re.compile(r"spark\s+plug", I)),
]
REAR_WIPER_RE = re.compile(r"^Rear\s*[–-]\s*\d{2}\s*cm\s*\((\d{1,2})\s*in\)", I)
SIZE_ROW_RE = re.compile(r"^((?:P|LT)?\d{3}/\d{2}\s?Z?R\s?\d{2}\s\d{2,3}[A-Z])(?:\s+\((?:2WD|4WD|AWD)\))?\s+\d{3}\s*kPa\s*\(\d{2}\s*psi\)$", I)
OIL_GRADE_LINE_RE = re.compile(r"^SAE\s+(\d{1,2}W)-?(\d{2})\.?$", I)

# --- Toyota's maintenance data ------------------------------------------------
FOOTNOTE_RE = re.compile(r"^\*(\d)\s?:\s?(.+)$")
OVERALL_RE = re.compile(r"^Overall\s+(length|width|height)(?:\*\d)?\s*(.*)$", I)
INCH_ROW_RE = re.compile(r"^(\d{2,3}\.\d)\s*in\.?\s*\([\d,]+\s*mm\)(?:\*(\d))?$", I)
GAL_ROW_RE = re.compile(r"^(\d{1,2}\.\d)\s*gal\.?\s*\((\d{2,3}\.\d)\s*L\b", I)
TIRE_BLOCK_RE = re.compile(r"^Tire\s+size\s+((?:P|LT)?\d{3}/\d{2}Z?R\d{2})\b", I)
SIDE_ROW_RE = re.compile(r"^[^A-Za-z0-9]*\b(front|rear|spare)\b\s*:?\s*(.*)$", I)
PSI_ROW_RE = re.compile(r"^(\d{2})\s*psi\b", I)
WHEEL_ROW_RE = re.compile(r"^Wheel\s+size\s+(\d{2})[^\dA-Za-z]+(\d{1,2}(?:\s?1/2|\.\d)?)\s?(J{1,2})\b", I)
BULB_ROW_RE = re.compile(r"^(.*?)\s*([—–\uE000-\uF8FF]|H\d{1,2}[A-Z]?|HB\d|HIR\d|D\d[SR]|\d{3,4}[A-Z]{0,2}|WY?\d{1,2}W)\s+\d[\d/.]*(?:\s+[A-Z])?$")
BULB_OF = [
    ("bulb_low_beam", re.compile(r"low\s+beam", I)), ("bulb_high_beam", re.compile(r"high\s+beam", I)), ("bulb_fog", re.compile(r"\bfog\b", I)),
    ("bulb_turn_front", re.compile(r"front\s+turn\s+signal", I)), ("bulb_turn_rear", re.compile(r"rear\s+turn\s+signal", I)),
    ("bulb_brake_tail", re.compile(r"\b(?:stop|brake|tail)\b", I)), ("bulb_reverse", re.compile(r"back-?up|revers", I)),
    ("bulb_license", re.compile(r"licen[cs]e", I)),
]
PAD_LIMIT_RE = re.compile(r"\bBrake\s+pad\s+wear\s+limit\W*Front\W*[\d.]+\s*in\.\s*\((\d\.\d)\s*mm\)\W*Rear\W*[\d.]+\s*in\.\s*\((\d\.\d)\s*mm\)", I)
ENGINE_CODE_RES = [
    re.compile(r"^Model\s+(\d\.\d)\s?L\s+[^(]{0,25}\(([A-Z0-9][A-Z0-9-]{3,11})\)$"),   # "Model 2.0 L 4-cylinder (M20A-FKS)"
    re.compile(r"^(\d\.\d)\s?L\s+[^(]{0,20}\bEngine\s+\(([A-Z0-9]{3})\)"),               # "5.3L V8 Engine (L84) D 0.95–1.10 mm"
]
OIL_BEST_RE = re.compile(r"\bRecommended\s+viscosity\s*:?\s*SAE\s+(\d{1,2}W)-?(\d{1,2})\b", I)
OIL_ELSE_RE = re.compile(r"\bIf\s+SAE\s+(\d{1,2}W-?\d{1,2})\s+is\s+not\s+available,\s+SAE\s+(\d{1,2}W)-?(\d{1,2})\b", I)
DOT_RE = re.compile(r"\bDOT\s?(3|4|5\.1)\b", I)

# --- Nissan's fluid table, specification pages and towing chart ----------------
FLUID_TABLE_RE = re.compile(r"Recommended\s+Fluids/Lubricants")
FLUID_ROW_RE = re.compile(r"^(.*?)\s*\b(\d{1,3}(?:\.\d{1,3})?)\s*L\s+(\d{1,3}(?:\.\d{1,3})?)\s*(qt|gal)\b(.*)$", I)
FLUID_OF = [
    ("fuel_capacity", re.compile(r"^fuel\b", I)), ("oil_capacity", re.compile(r"\bwith\s+oil\s+filter", I)),
    ("coolant_capacity", re.compile(r"\bengine\s+coolant\b", I)), ("transmission_fluid_capacity", re.compile(r"\btransaxle\b|\b(?:CVT|transmission)\s+fluid", I)),
    ("transfer_case_fluid_capacity", re.compile(r"\btransfer\b", I)), ("washer_fluid_capacity", re.compile(r"\bwasher\b", I)),
]
NISSAN_ATF_RE = re.compile(r"\bGenuine\s+(NISSAN\s+(?:Matic\s+\w+(?:\s+ATF)?|CVT\s+Fluid\s+NS-?\d))\b", I)
NISSAN_COOLANT_RE = re.compile(r"\bGenuine\s+(NISSAN\s+Long\s+Life\s+Antifreeze/Coolant(?:\s+\((?:blue|green)\))?)", I)
LENGTH_ROW_RE = re.compile(r"^(?:Overall\s+(length|width|height)|(Wheelbase))\s+in\s+\(mm\)\s+(\d{2,3}\.\d)\s+\([\d,]+\)$", I)
ENGINE_ROW_RE = re.compile(r"^Engine\s+model\s+([A-Z0-9]{3,10})$")
RIM_ROW_RE = re.compile(r"^(?:Conventional\s+)?(\d{2})\s*x\s*(\d{1,2}(?:\.\d)?)\s?(J{1,2})\s+\d\.\d{1,2}\s*\(\d{2}\)$", I)
TIRE_ROW_RE = re.compile(r"^(?:Conventional\s+)?(?:P|LT)?(\d{3}/\d{2}Z?R\d{2}\s\d{2,3}[A-Z])\s+(\d{2})\s*\(\d{3}\)$", I)
BATTERY_ROW_RE = re.compile(r"^Type\s+(LN?\d|H\d|\d{2}[A-Z]{0,2})\b", I)
CCA_ROW_RE = re.compile(r"^CCA\s+\((EN|SAE)\)\s+(\d{3,4})\s*A$")
NUT_TORQUE_RE = re.compile(r"\bWheel\s+nut\s+tightening\s+torque\s*:?\s*(\d{2,3})\s+to\s+(\d{2,3})\s*ft-?lb", I)
CHART_LOAD_RE = re.compile(r"\bMaximum\s+(Towing\s+Capacity|Tongue\s+Load)(?:\s?\*\d)?\s+([\d,]{3,6})\s*lb\b", I)
TREAD_FRACTION_RE = re.compile(r"\btread\s+is\s+worn\s+down\s+to\s+(1/16)\s+inch\s+\((1\.\d)\s*mm\)", I)
WEIGHED_EXAMPLE_RE = re.compile(r"\bcertifica-?\s*tion\s+label\s*-\s*[\d,]|[−]\s*[\d,]+\s*lb", I)

# --- Kia and Hyundai's specification pages --------------------------------------
KIA_ENGINES_RE = re.compile(r"^Item\s+((?:\d\.\d\s?L?\s+(?:T-?GDI|(?:Turbo\s+)?GDI|MPI)\s*){1,6})$", I)
KIA_ENGINE_RE = re.compile(r"(\d\.\d)\s?L?\s+(T-?GDI|(?:Turbo\s+)?GDI|MPI)", I)
KIA_FLUIDS_RE = re.compile(r"\bLubricant\s+Volume\s+Classification\b", I)
KIA_FLUID_RE = re.compile(
    r"(?P<item>\bEngine\s+oil\b(?=[^.]{0,60}(?:drain|refill|\d\s*US))|\bManual\s+transaxle\s+fluid|\bAutomatic\s+transaxle\s+fluid|\bCoolant\b(?=\s+(?:MPI|GDI|Turbo|\d|M/T|A/T))"
    r"|\bBrake\s?/\s?clutch\s+fluid|\bFuel\b(?=\s+\d)|\bRear\s+differential\s+oil|\bTransfer\s+case\s+oil)"
    r"|(?P<engine>(?<![\w/])(?:\d\.\d\s?L?\s+)?(?:MPI\s?/\s?GDI|Turbo\s+GDI|T-?GDI|MPI|GDI))\s+engine\b|(?<![\w/])(?P<gears>[MA]/T)(?![\w/])"
    r"|(?P<low>\d{1,2}(?:\.\d{1,2})?)(?:\s?~\s?(?P<high>\d{1,2}(?:\.\d{1,2})?))?\s*US\s*(?P<unit>qt|gal)\.?\s*\(\s*(?P<litres>\d{1,3}(?:\.\d{1,2})?(?:\s?~\s?\d{1,2}(?:\.\d{1,2})?)?)\s*l", I)
KIA_FLUID_OF = [
    ("oil_capacity", re.compile(r"^engine", I)), ("manual_transmission_oil_capacity", re.compile(r"^manual", I)),
    ("transmission_fluid_capacity", re.compile(r"^automatic", I)), ("coolant_capacity", re.compile(r"^coolant", I)),
    ("fuel_capacity", re.compile(r"^fuel", I)), ("transfer_case_fluid_capacity", re.compile(r"^transfer", I)),
]
KIA_GEAR_OIL_RE = re.compile(r"\bAPI\s+(GL-[3-5])[^.]{0,20}?SAE\s+(\d{2}W)\s?[/-]\s?(\d{2,3})\b", I)
KIA_COOLANT_RE = re.compile(r"\b(Ethylene[\s-]+glycol\s+based?\s+coolant(?:\s+for\s+alumini?um\s+radiators?)?)", I)
KIA_OIL_FOR_RE = re.compile(r"\bEngine\s+Oil\s*\(([^)]{2,24})\)\s*\*(\d)", I)
KIA_OIL_RE = re.compile(r"\*(\d)\s*\.?\s*For\s+better\s+fuel\s+economy[^.]{0,80}?viscosity\s+grade\s+(?:SAE\s+)?(\d{1,2}W)-?(\d{2})\s*(?:\((API\s+S[A-Z])?)?", I)
KIA_SIZE_RE = re.compile(r"^(Overall\s+(?:length|width|height)|Wheelbase)(?:\s+(\d{2,3}\.\d)\s*\([\d,]+\))?$", I)
KIA_BODY_ROW_RE = re.compile(r"^(\D{0,3}\d\s*Door|Sedan|Hatchback|Coupe|Wagon|Koup)\s+(\d{2,3}\.\d)\s*\([\d,]+\)$", I)
KIA_BODY_RE = re.compile(r"\d\s*Door|Sedan|Hatchback|Coupe|Wagon|Koup", I)
KIA_WEIGHT_RE = re.compile(r"^([MA]/T)((?:\s+\d,\d{3}\s*\(\d,\d{3}\))+)$")
KIA_TIRE_RE = re.compile(r"^P?(\d{3}/\d{2})\s?R(\d{2})(\s\d{2,3}[A-Z])?\s+(\d{1,2}(?:\.\d)?)\s?(J{1,2})\s?[x×]\s?(\d{2})\b", I)
KIA_SPARE_RE = re.compile(r"\b(T\d{3}/\d{2}\s?[DR]\s?\d{2}(?:\s\d{2,3}[A-Z])?)\s+\d(?:\.\d)?\s?T\s?[x×]\s?\d{2}\s+\d{3}\s*\((\d{2})\)", I)
KIA_PRESSURE_RE = re.compile(r"(?:^|\s)\d{3}\s*\((\d{2})\)\s+\d{3}\s*\((\d{2})\)\s+\d{3}\s*\(\d{2}\)\s+\d{3}\s*\(\d{2}\)")
KIA_NUT_RE = re.compile(r"\bwheel\s+nut\s+tightening\s+torque\b[^•]{0,60}?(\d{2,3})\s?~\s?(\d{2,3})\s*lb\W{0,2}ft\b", I)
KIA_BULB_RE = re.compile(r"^(.*?[A-Za-z)].*?)\s*\*?\s+(?:\d{1,3}(?:/\d{1,2})?|LED)\s+([A-Z]{1,3}\d{1,2}(?:[A-Z]{1,2})?(?:/\d{1,2}W?)?|LED)$")
KIA_BULB_OF = [("bulb_low_beam", re.compile(r"headlamps?\s*\(low", I)), ("bulb_high_beam", re.compile(r"headlamps?\s*\(high", I)), *BULB_OF[2:]]
PUMP_OCTANE_RE = re.compile(r"\bpump\s+octane\s+(?:number|rating)[^.;]{0,24}?\bof\s+(\d{2})\b", I)

# --- BMW's tire table --------------------------------------------------------
BAR_PSI_RE = re.compile(r"^(-|\d\.\d\s*/\s*\d{2})\s+(-|\d\.\d\s*/\s*\d{2})$")
SPARE_BAR_RE = re.compile(r"^\d\.\d\s*/\s*(\d{2})$")
SPACED_SIZE_RE = re.compile(r"(?:(Front|Rear)\s*:\s*)?(?<!T )\b(\d{3}/\d{2})\s?Z?R\s?(\d{2})\s+(\d{2,3})\s([A-Z])\b")
SPARE_SIZE_RE = re.compile(r"\bT\s?(\d{3}/\d{2})\s?R\s?(\d{2})\s+(\d{2,3})\s([A-Z])\b")

# --- Sentences ---------------------------------------------------------------
OIL_FOR_ENGINE_RE = re.compile(r"\bFor\s+the\s+([^.,;]{0,20}?\d\.\d\s?L[^.,;]{0,25}?)\s+engines?,?\s+use\s+(?:only\s+)?SAE\s+(\d{1,2}W)-?(\d{2})\b", I)
OIL_NOT_FOR_RE = re.compile(r"\bSAE\s+(\d{1,2}W)-?(\d{2})\s+is\s+not\s+suitable\s+for\s+the\s+([^.]{2,40}?)\s+(?:gasoline\s+|diesel\s+)?engines?\b", I)
OIL_SPEC_RE = re.compile(r"\bdexos\s?(?:\d|[DR]\b)|\bBMW\s+Longlife-\d{2}(?:\s+FE\+?)?|\bMB[\s-]*(?:Approval|Freigabe)?\s*229\.\d{1,2}\b|\bVW\s*50\d\s?\d{2}\b"
                         r"|\bJASO\s+GLV-\d\b|\bAPI\s+S[J-Z](?:-RC|\s+PLUS)?\b|\bILSAC\s+GF-\d[AB]?\b|\bWSS-M2C\d{3}-[A-Z]\d\b", I)
OCTANE_US_RE = re.compile(r"\bAKI\s+(\d{2})\b|\boctane\s+rating\s+\(R\s?\+\s?M\)\s?/\s?2\s+of\s+(\d{2})\s+or\s+(?:greater|higher)\s+is\s+recommended"
                         r"|\boctane\s+rating\s+(?:of\s+)?(\d{2})\s+\(Research", I)
FUEL_ENGINE_RE = re.compile(r"^Recommended\s+Fuel\s+\(([^)]{2,40})\)$", I)
COOLANT_NAME_RE = re.compile(r"\b(DEX-?COOL|BMW\s+LC-\d{2}|G12\s?evo|G13|G48|G05)\b", I)
BOLT_TORQUE_RE = re.compile(r"\b(?:lug|wheel)\s+(?:nuts?|bolts?)\b[^•]{0,90}?\btorque\s+(?:is|of|to|:)\s*(\d{2,3})\s*(?:lbs?f?[\s·.-]?ft|ft[\s·.-]?lbs?f?)\b", I)
TONGUE_RE = re.compile(r"\bmaximum\s+(?:trailer\s+)?tongue\s+(?:weight|load)\s+of\s+[\d,.]+\s*kg\s*\(([\d,]{3,6})\s*lbs?\)", I)
KEY_CELL_RE = re.compile(r"\bCR\s?(\d{4})\b")
TREAD_RE = re.compile(r"\bwear\s+(?:indicator|bar)s?\b[^.]{0,60}(?:\.\d[^.]{0,20}){0,2}?\b(0\.0\d{1,2})\s*in(?:ch(?:es)?|\.)?\s*/\s*(1\.\d)\s*mm\b", I)
ALL_LED_RE = re.compile(r"\bAll\s+(?:headlights\s+and\s+lights|exterior\s+lights|lights)\s+are\s+(?:made\s+)?(?:using\s+)?LEDs?\b([^.]*)", I)
LED_KEYS = ("bulb_low_beam", "bulb_fog", "bulb_turn_front", "bulb_turn_rear", "bulb_brake_tail", "bulb_reverse", "bulb_license")

FURNITURE_RE = re.compile(r"^(?:\d{1,4}|Seite\s+\d+|Online\s+Edition\b.*)$", I)
LEADER_RE = re.compile(r"(?:\.\s?){4,}")

# --- What the general rules must not say about a car -------------------------
BULB_NUMBERS = {"158", "161", "168", "175", "192", "194", "579", "882", "885", "889", "893", "899", "904", "906", "912", "916", "921", "922"}
PRESSURE_PLACE_RE = re.compile(r"\bsealant\b|\bhigh[\s-]+speed\s+operation\b|\bcompressor\b|\btire\s+inflator\b|\bplacard\s+pressure\s+values\b", I)
PAYLOAD_EXAMPLE_RE = re.compile(r"\bexample\b|\bavailable\s+cargo\s+and\s+luggage\b|\bamount\s+equals\b|\bXXX\b|\bx\s*150\b|=\s*[\d,]+\s*lb", I)
NOT_TOWING_RE = re.compile(r"\btongue\b|\bweight[\s-]distributing\b|\bguidelines?\b", I)


class _Found:
    def __init__(self) -> None:
        self.keys: dict[str, dict[str, dict]] = {}

    def add(self, key: str, value: str | None, page: int, snippet: str, label: str = "", rank: int = 0) -> None:
        if not value:
            return
        opts = self.keys.setdefault(key, {})
        o = opts.setdefault(re.sub(r"\s+", "", value.lower()), {"value": value, "page": page, "snippet": snippet[:220], "labels": [], "rank": rank})
        if not label or label in o["labels"]:
            return
        head, sep, sizes = label.partition(": ")
        same = next((n for n, x in enumerate(o["labels"]) if sep and x.startswith(head + ": ")), None)
        if same is None:
            o["labels"].append(label)
        else:   # "540i: 245/45R18" and "540i: 245/40R19" are one label
            have = o["labels"][same][len(head) + 2:].split(", ")
            o["labels"][same] = f"{head}: " + ", ".join(dict.fromkeys(have + sizes.split(", ")))


def _join(lines: list[str]) -> str:
    return re.sub(r"(?<=[a-z])- (?=[a-z])", "", " ".join(lines))


def _around(text: str, m: re.Match) -> str:
    return text[max(0, m.start() - 40):m.end() + 100].strip()


def _rows(lines: list[str], page: int, found: _Found) -> None:
    """Tables with one row per line."""
    item: str | None = None      # the heading the capacity rows are under
    model = ""
    part: str | None = None
    acdelco = any("ACDelco" in x for x in lines)
    wipers = any(re.search(r"\bwiper", x, I) for x in lines)
    fluids = any(FLUID_TABLE_RE.search(x) for x in lines)   # that table has a reader of its own
    for i, line in enumerate(lines):
        if LEADER_RE.search(line):
            continue
        snippet = " ".join(lines[max(0, i - 1):i + 2])
        m = None if fluids else METRIC_US_RE.match(line)
        if m:
            name = m.group(1).strip(" *:")
            own = next((k for k, rx in CAPACITY_OF if rx.search(name)), None)
            if own or item:
                found.add(own or item, f"{m.group(3)} {m.group(4).lower()} ({m.group(2)} L)", page, snippet, "" if own else name)
            continue
        if not re.search(r"\d", line) and len(line) <= 45:
            item = next((k for k, rx in CAPACITY_OF if rx.search(line)), None)
        s = SLASH_RE.match(line)
        if s:
            key = next((k for k, rx in SLASH_OF if rx.search(s.group(1))), None)
            unit, us, metric = s.group(2).lower(), s.group(3), s.group(4)
            if key:
                n = us.replace(",", "")
                if unit.startswith("lb"):
                    value = n if key.startswith("g") else f"{n} lb"
                elif unit.startswith("in"):
                    value = f"{n} in"
                else:
                    value = f"{us} gal ({metric} L)"
                found.add(key, value, page, snippet, model)
            continue
        if MODEL_LINE_RE.match(line) and not FURNITURE_RE.match(line):
            model = "" if re.search(r"\bseries\b", line, I) else line.rstrip(".")
        if acdelco:
            r = PART_ROW_RE.match(line)
            own = next((k for k, rx in PART_OF if rx.search(r.group(1) if r else line)), None)
            if r:
                key = own or part
                if key:
                    label = r.group(1) if key == "air_filter_part" else ""
                    found.add(key, f"ACDelco {r.group(3)}", page, line, label)
                    found.add(key, f"GM {r.group(2)}", page, line, label, rank=1)
            elif len(line) <= 45:
                part = own
        if wipers:
            w = REAR_WIPER_RE.match(line)
            if w:
                found.add("wiper_size_rear", f"{w.group(1)} in", page, snippet)
        t = SIZE_ROW_RE.match(line)
        if t:
            size = re.sub(r"\s+(?=Z?R|\d{2}\s)", "", t.group(1), flags=I).upper()
            for side in ("front", "rear"):
                found.add(f"tire_size_{side}", size, page, snippet)
        g = OIL_GRADE_LINE_RE.match(line)
        if g and any(re.search(r"viscosity\s+grade", x, I) for x in lines[max(0, i - 4):i]):
            grade = f"{g.group(1).upper()}-{g.group(2)}"
            no = next((x for x in OIL_NOT_FOR_RE.finditer(_join(lines)) if f"{x.group(1).upper()}-{x.group(2)}" == grade), None)
            found.add("oil_type", grade, page, " ".join(lines[max(0, i - 1):i + 4]), f"not for the {no.group(3)} engine" if no else "")


def _tire_table(lines: list[str], page: int, state: dict, found: _Found) -> None:
    """Tire pressures per model and size, in bar/PSI (BMW).  Only the everyday table is read, not the one for over 100 mph.
    The table goes on over several pages, so the model and the tires waiting for their pressure are kept in `state`."""
    for i, line in enumerate(lines):
        if re.search(r"^tire\s+pressure\s+values\s+up\s+to\b", line, I):
            state.update(on=True, model="", sizes="")
            continue
        if re.search(r"^tire\s+(?:inflation\s+)?pressure(?:s|\s+values)\s+(?:at\s+maximum|over)\b", line, I):
            state["on"] = False
        if not state["on"] or FURNITURE_RE.match(line):
            continue
        if re.match(r"^tire\s+size\s+pressure\b", line, I):
            before = lines[i - 1] if i else ""
            if MODEL_LINE_RE.match(before) and not re.search(r"\d\s*/\s*\d", before):
                state.update(model=before, sizes="")
            continue
        sides = BAR_PSI_RE.match(line)
        spare = SPARE_BAR_RE.match(line)
        if not sides and not spare:
            state["sizes"] = (state["sizes"] + " " + line).strip()[-400:]
            continue
        text, state["sizes"] = state["sizes"], ""
        if spare:
            t = SPARE_SIZE_RE.search(text)
            if t:
                found.add("tire_size_spare", f"T{t.group(1)}R{t.group(2)} {t.group(3)}{t.group(4)}", page, text[-200:])
                found.add("tire_pressure_spare", f"{spare.group(1)} psi", page, f"{text} {line}"[-200:])
            continue
        sizes = [(m.group(1), f"{m.group(2)}R{m.group(3)} {m.group(4)}{m.group(5)}") for m in SPACED_SIZE_RE.finditer(text)]
        short = ", ".join(dict.fromkeys(s.split(" ")[0] for _, s in sizes))
        for side, cell in (("front", sides.group(1)), ("rear", sides.group(2))):
            if cell == "-" or not sizes:
                continue
            # One entry per size: the all-season, winter and summer tires differ only in their speed letter.
            for size in dict.fromkeys(s.split(" ")[0] for _, s in sizes):
                have = next((o["value"] for o in found.keys.get(f"tire_size_{side}", {}).values() if o["value"].split(" ")[0] == size), None)
                found.add(f"tire_size_{side}", have or next(s for _, s in sizes if s.split(" ")[0] == size), page, f"{text} {line}"[-200:], state["model"])
            found.add(f"tire_pressure_{side}", f"{cell.split('/')[1].strip()} psi", page, f"{text} {line}"[-200:],
                      f"{state['model']}: {short}" if state["model"] else short)


def _data_page(lines: list[str], page: int, state: dict, found: _Found) -> None:
    """Toyota's maintenance data: a heading, then its value or values on the lines below, each marked for a version."""
    notes = {m.group(1): m.group(2) for m in map(FOOTNOTE_RE.match, lines) if m}
    overall, tank, side = "", 0, ""
    bulbs, name, brakes = False, "", 0
    for i, line in enumerate(lines):
        snippet = " ".join(lines[max(0, i - 2):i + 2])
        o = OVERALL_RE.match(line)
        if o:
            overall = o.group(1).lower()
        v = INCH_ROW_RE.match(o.group(2) if o else line)
        if v and overall:
            found.add(overall, f"{v.group(1)} in", page, snippet, notes.get(v.group(2) or "", ""))
        elif not o:
            overall = ""
        if re.match(r"^fuel\s+tank\s+capacity\b", line, I):
            tank = i + 1
        g = GAL_ROW_RE.match(line)
        if g and tank and i < tank + 7:
            before = lines[i - 1]
            label = re.sub(r"^\W+", "", before).rstrip(".") if re.search(r"\b(?:vehicles?|models?|wheel\s*base)\b|\b\d\.\d\s?L\b|\bdrive\b", before, I) else ""
            tank = i + 1
            found.add("fuel_capacity", f"{g.group(1)} gal ({g.group(2)} L)", page, snippet, label)
        t = TIRE_BLOCK_RE.match(line)
        if t:
            state["size"], side = t.group(1).upper(), ""   # the last tire's wheel can be on the next page
        elif state["size"] and re.match(r"^light\s+bulbs", line, I):
            state["size"] = ""
        elif state["size"]:
            r = SIDE_ROW_RE.match(line)
            if r:
                side = r.group(1).lower()
            p = PSI_ROW_RE.match(r.group(2) if r else line)
            if p and side:
                found.add(f"tire_pressure_{side}", f"{p.group(1)} psi", page, snippet, "" if side == "spare" else state["size"])
                side = ""
            w = WHEEL_ROW_RE.match(line)
            if w:
                for end in ("front", "rear"):
                    found.add(f"rim_size_{end}", f"{w.group(1)} x {w.group(2)}{w.group(3).upper()}", page, snippet, state["size"])
        if re.match(r"^light\s+bulbs\s+bulb\s+no", line, I):
            bulbs, name = True, ""
        elif bulbs:
            b = BULB_ROW_RE.match(line)
            if b:
                whole = f"{name} {b.group(1)}".strip()
                key = next((k for k, rx in BULB_OF if rx.search(whole)), None)
                if key and b.group(2)[0].isalnum():
                    found.add(key, b.group(2), page, f"{whole} {line[len(b.group(1)):].strip()}")
                name = ""
            else:
                name = f"{name} {line}".strip()[-200:]
        for rx in ENGINE_CODE_RES:
            c = rx.match(line)
            if c and re.search(r"[A-Z]", c.group(2)) and re.search(r"\d", c.group(2)):
                found.add("engine_code", c.group(2), page, snippet, f"{c.group(1)}L")
        if re.match(r"^brakes?$", line, I):
            brakes = i + 1
        if brakes and i < brakes + 25 and re.search(r"FMVSS|fluid", line, I):
            for d in DOT_RE.finditer(line):
                found.add("brake_fluid_type", f"DOT {d.group(1)}", page, snippet)


def _nissan(lines: list[str], page: int, found: _Found) -> None:
    text = _join(lines)
    if any(FLUID_TABLE_RE.search(x) for x in lines):
        for i, line in enumerate(lines):
            snippet = " ".join(lines[max(0, i - 2):i + 2])
            m = FLUID_ROW_RE.match(line)
            if m:
                # The item's name is on the row, or on the two lines above when the row holds only the amounts.
                name = m.group(1) if len(m.group(1)) >= 3 else " ".join(lines[max(0, i - 2):i])
                key = next((k for k, rx in FLUID_OF if rx.search(name)), None)
                if key:
                    end = re.search(r"\b(front|rear)\s+transaxle\b", name, I)
                    label = end.group(0).lower() if end else ""
                    found.add(key, f"{m.group(3)} {m.group(4).lower()} ({m.group(2)} L)", page, snippet, label)
                    atf = NISSAN_ATF_RE.search(m.group(5)) if key == "transmission_fluid_capacity" else None
                    if atf:
                        found.add("transmission_fluid_type", re.sub(r"\s+", " ", atf.group(1)), page, snippet)
            if re.search(r"\bbrake\s+fluid\b", line, I):
                for d in DOT_RE.finditer(line):
                    found.add("brake_fluid_type", f"DOT {d.group(1)}", page, snippet)
        for m in NISSAN_COOLANT_RE.finditer(text):
            found.add("coolant_type", re.sub(r"\s+", " ", m.group(1)), page, _around(text, m))
    battery = 0
    for i, line in enumerate(lines):
        snippet = " ".join(lines[max(0, i - 1):i + 2])
        m = LENGTH_ROW_RE.match(line)
        if m:
            found.add((m.group(1) or m.group(2)).lower(), f"{m.group(3)} in", page, snippet)
        m = ENGINE_ROW_RE.match(line)
        if m and re.search(r"[A-Z]", m.group(1)) and re.search(r"\d", m.group(1)):
            found.add("engine_code", m.group(1), page, snippet)
        m = RIM_ROW_RE.match(line)
        if m:
            for end in ("front", "rear"):
                found.add(f"rim_size_{end}", f"{m.group(1)} x {m.group(2)}{m.group(3).upper()}", page, snippet)
        m = TIRE_ROW_RE.match(line)
        if m:
            for end in ("front", "rear"):
                found.add(f"tire_size_{end}", m.group(1).upper(), page, snippet)
                found.add(f"tire_pressure_{end}", f"{m.group(2)} psi", page, snippet)
        if re.match(r"^12-volt\s+battery$", line, I):
            battery = i + 1
        if battery and i < battery + 4:
            m = BATTERY_ROW_RE.match(line)
            if m:
                found.add("battery_group", m.group(1).upper(), page, snippet)
            m = CCA_ROW_RE.match(line)
            if m:
                found.add("battery_cca", f"{m.group(2)} CCA" + (" (EN)" if m.group(1) == "EN" else ""), page, snippet)
    m = NUT_TORQUE_RE.search(text)
    if m:
        found.add("lug_nut_torque", f"{m.group(1)}–{m.group(2)} ft-lb", page, _around(text, m))
    for m in CHART_LOAD_RE.finditer(text):
        key = "towing_capacity" if m.group(1).lower().startswith("towing") else "tongue_weight"
        found.add(key, f"{m.group(2).replace(',', '')} lb", page, _around(text, m))
    m = TREAD_FRACTION_RE.search(text)
    if m:
        found.add("tread_depth_min", f"{m.group(2)} mm ({m.group(1)} in)", page, _around(text, m))


def _kia_engine(raw: str, engines: dict[str, list[str]]) -> str:
    """"MPI/GDI" -> "1.8L MPI, 2.0L GDI": the book's name for an engine, with the sizes its own table gives."""
    def key(s: str) -> str:
        return re.sub(r"^T-?GDI$", "TURBO GDI", re.sub(r"\s+", " ", s.strip().upper()))
    names = [n for part in re.split(r"\s?/\s?", raw) for n in engines.get(key(part), [])]
    return ", ".join(names) or re.sub(r"\s+", " ", raw.strip())


def _kia_engines(pages: list[list[str]]) -> dict[str, list[str]]:
    out: dict[str, list[str]] = {}
    for lines in pages:
        for line in lines:
            m = KIA_ENGINES_RE.match(line)
            for e in KIA_ENGINE_RE.finditer(m.group(1)) if m else []:
                kind = re.sub(r"^T-?GDI$", "Turbo GDI", re.sub(r"\s+", " ", e.group(2)), flags=I)
                name = f"{e.group(1)}L {kind}"
                if name not in out.setdefault(kind.upper(), []):
                    out[kind.upper()].append(name)
    return out


def _kia(lines: list[str], page: int, engines: dict[str, list[str]], found: _Found) -> None:
    text = _join(lines)
    gearbox = {"M/T": "manual transmission", "A/T": "automatic transmission"}
    if KIA_FLUIDS_RE.search(text):
        item, key, engine, gears = "", None, "", ""
        for m in KIA_FLUID_RE.finditer(text):
            if m.group("item"):
                item, engine, gears = m.group("item"), "", ""
                key = next((k for k, rx in KIA_FLUID_OF if rx.search(item)), None)
                after = text[m.end():m.end() + 260]
                g = KIA_GEAR_OIL_RE.search(after) if key == "manual_transmission_oil_capacity" else None
                if g:
                    found.add("manual_transmission_oil_type", f"{g.group(2).upper()}-{g.group(3)} {g.group(1).upper()}", page, _around(text, m))
                if item.lower().startswith("brake"):
                    for d in re.finditer(r"\bDOT[\s-]?(3|4)\b", after[:80]):
                        found.add("brake_fluid_type", f"DOT {d.group(1)}", page, _around(text, m))
            elif m.group("engine"):
                engine, gears = _kia_engine(m.group("engine"), engines), ""
            elif m.group("gears"):
                gears = gearbox[m.group("gears").upper()]
            elif key:
                us = m.group("low") + (f"–{m.group('high')}" if m.group("high") else "")
                litres = re.sub(r"\s?~\s?", "–", m.group("litres"))
                found.add(key, f"{us} {m.group('unit').lower()} ({litres} L)", page, _around(text, m), "; ".join(x for x in (engine, gears) if x))
        c = KIA_COOLANT_RE.search(text)
        if c:
            found.add("coolant_type", re.sub(r"\s+", " ", c.group(1)), page, _around(text, c))
    which = {m.group(2): _kia_engine(m.group(1), engines) for m in KIA_OIL_FOR_RE.finditer(text)}
    for m in KIA_OIL_RE.finditer(text):
        found.add("oil_type", f"{m.group(2).upper()}-{m.group(3)}" + (f" ({re.sub(r'\s+', ' ', m.group(4)).upper()})" if m.group(4) else ""), page,
                  _around(text, m), which.get(m.group(1), ""))
    m = KIA_NUT_RE.search(text)
    if m:
        found.add("lug_nut_torque", f"{m.group(1)}–{m.group(2)} ft-lb", page, _around(text, m))
    m = PUMP_OCTANE_RE.search(text)
    if m and 80 <= int(m.group(1)) <= 100:
        found.add("fuel_type", f"{m.group(1)} octane", page, _around(text, m))
    sizes = any(re.match(r"^Item\s+in\s*\(mm\)$", x, I) for x in lines)
    tires = bool(re.search(r"\bInflation\s+pressure\s+kPa\s*\(psi\)", text, I))
    bulbs = any(re.match(r"^bulb\s+wattage$", x, I) for x in lines)
    weights = bool(re.search(r"\bGross\s+vehicle\s+weight\s+lbs?\.?\s*\(kg\)", text, I))
    size, cars, bodies = "", [], []
    for i, line in enumerate(lines):
        snippet = " ".join(lines[max(0, i - 1):i + 2])
        s = KIA_SIZE_RE.match(line) if sizes else None
        b = KIA_BODY_ROW_RE.match(line) if sizes and size and not s else None
        if s:
            size = s.group(1).split()[-1].lower()
            found.add(size, f"{s.group(2)} in" if s.group(2) else None, page, snippet)
        elif b:
            found.add(size, f"{b.group(2)} in", page, snippet, b.group(1))
        else:
            size = ""
        if tires:
            t = KIA_TIRE_RE.match(line)
            if t:
                name = f"{t.group(1)}R{t.group(2)}"
                for end in ("front", "rear"):
                    found.add(f"tire_size_{end}", name + (t.group(3) or "").upper(), page, snippet)
                    found.add(f"rim_size_{end}", f"{t.group(6)} x {t.group(4)}{t.group(5).upper()}", page, snippet, name)
            t = KIA_SPARE_RE.search(line)
            if t:
                found.add("tire_size_spare", re.sub(r"(?<=\d)\s(?=[DR])|(?<=[DR])\s", "", t.group(1).upper()), page, snippet)
                found.add("tire_pressure_spare", f"{t.group(2)} psi", page, snippet)
            else:
                t = KIA_PRESSURE_RE.search(line)
                if t:
                    found.add("tire_pressure_front", f"{t.group(1)} psi", page, snippet)
                    found.add("tire_pressure_rear", f"{t.group(2)} psi", page, snippet)
        if bulbs:
            t = KIA_BULB_RE.match(line)
            key = next((k for k, rx in KIA_BULB_OF if rx.search(t.group(1)) and not re.search(r"high\s+mounted", t.group(1), I)), None) if t else None
            if key:
                led = t.group(2) == "LED"
                where = re.search(r"\((outside|inside)\)", t.group(1), I)
                label = ", ".join(x for x in (where.group(1).lower() if where else "", "LED type" if led else "", "HID" if re.search(r"\bHID\b", t.group(1)) else "") if x)
                found.add(key, t.group(2), page, line, label, rank=int(led or label == "HID"))
        if weights:
            e = [f"{x.group(1)}L {re.sub(r'\s+', ' ', x.group(2))}" for x in KIA_ENGINE_RE.finditer(line)]
            cars = e if e else cars
            if len(KIA_BODY_RE.findall(line)) >= 2:
                bodies = KIA_BODY_RE.findall(line)
            t = KIA_WEIGHT_RE.match(line)
            values = re.findall(r"(\d,\d{3})\s*\(", t.group(2)) if t else []
            if values:
                # Which columns are under which engine: a body that comes again starts the next engine.
                heads, group, seen = [], 0, set()
                for body in bodies:
                    if body in seen:
                        group, seen = group + 1, set()
                    seen.add(body)
                    heads.append((group, body))
                named = len(heads) == len(values) and heads[-1][0] + 1 == len(cars)
                for n, v in enumerate(values):
                    about = f"{cars[heads[n][0]]}, {heads[n][1]}; " if named else ""
                    found.add("gvwr", v.replace(",", ""), page, snippet, about + gearbox[t.group(1)])


def _sentences(lines: list[str], page: int, found: _Found) -> None:
    text = _join(lines)
    for m in OIL_FOR_ENGINE_RE.finditer(text):
        found.add("oil_type", f"{m.group(2).upper()}-{m.group(3)}", page, _around(text, m), f"{m.group(1)} engine")
    m = OIL_BEST_RE.search(text)
    if m:
        std = re.search(r"\b(API\s+S[A-Z]|ILSAC\s+GF-?\d[A-Z]?)\b[^.]{0,40}$", text[:m.start()], I)
        found.add("oil_type", f"{m.group(1).upper()}-{m.group(2)}" + (f" ({std.group(1)})" if std else ""), page, _around(text, m))
    m = OIL_ELSE_RE.search(text)
    if m:
        found.add("oil_type", f"{m.group(2).upper()}-{m.group(3)}", page, _around(text, m), f"only if {m.group(1)} isn't available", rank=1)
    m = PAD_LIMIT_RE.search(text)
    if m:
        found.add("brake_pad_wear_limit", f"Front {m.group(1)} mm, rear {m.group(2)} mm", page, _around(text, m))
    if re.search(r"\bengine\s+oils?\b", text, I):
        other = re.search(r"\balternative\s+engine\s+oil", text, I)
        for m in OIL_SPEC_RE.finditer(text):
            alternative = bool(other and m.start() > other.start())
            found.add("oil_spec", re.sub(r"\s+", " ", m.group(0)), page, _around(text, m), "alternative" if alternative else "", rank=int(alternative))
    for m in COOLANT_NAME_RE.finditer(text):
        if re.search(r"\bcoolant\b", text[max(0, m.start() - 120):m.end() + 60], I):
            found.add("coolant_type", re.sub(r"\s+", " ", m.group(1)), page, _around(text, m))
    m = BOLT_TORQUE_RE.search(text)
    if m:
        found.add("lug_nut_torque", f"{m.group(1)} ft-lb", page, _around(text, m))
    m = TONGUE_RE.search(text)
    if m:
        found.add("tongue_weight", f"{m.group(1).replace(',', '')} lb", page, _around(text, m))
    for m in KEY_CELL_RE.finditer(text):
        if re.search(r"\b(?:key|remote|fob|transmitter)\b", text, I):
            who = re.match(r"\s*\(vehicles?\s+([^)]{4,40})\)", text[m.end():], I)
            found.add("key_battery", f"CR{m.group(1)}", page, _around(text, m), who.group(1) if who else "")
    m = TREAD_RE.search(text)
    if m:
        found.add("tread_depth_min", f"{m.group(2)} mm ({m.group(1)} in)", page, _around(text, m))
    m = ALL_LED_RE.search(text)
    if m:
        for key in LED_KEYS + (() if re.search(r"\blaser\b", m.group(1), I) else ("bulb_high_beam",)):
            found.add(key, "LED", page, _around(text, m))
    # Octane: the engine is in the heading above, or the model on the line before.
    label = ""
    for i, line in enumerate(lines):
        h = FUEL_ENGINE_RE.match(line)
        if h:
            label = h.group(1)
        elif re.match(r"^minimum\s+fuel\s+grade$", line, I):
            label = "minimum"
        elif re.match(r"^(?:recommended\s+(?:gas|fuel)|prohibited\s+fuels?)\b", line, I):
            label = ""
        elif line.endswith(":") and len(line) <= 40 and re.search(r"\b(?:model|engine)", line, I):
            label = line.rstrip(":")
        pair = " ".join(lines[i:i + 3])
        m = OCTANE_US_RE.search(pair)
        n = next(g for g in m.groups() if g) if m else ""
        if m and m.start() < len(line) and 80 <= int(n) <= 100:
            found.add("fuel_type", f"{n} octane", page, pair, label, rank=int(label == "minimum"))


def find_car_specs(pages: list[list[str]]) -> dict[str, list[dict]]:
    """key -> [{value, page, snippet, labels}] in the order the book prints them, from each page's tidied lines."""
    found = _Found()
    state = {"on": False, "model": "", "sizes": "", "size": ""}
    engines = _kia_engines(pages)
    for n, lines in enumerate(pages, start=1):
        _rows(lines, n, found)
        _data_page(lines, n, state, found)
        _tire_table(lines, n, state, found)
        _nissan(lines, n, found)
        _kia(lines, n, engines, found)
        _sentences(lines, n, found)
    return {key: sorted(opts.values(), key=lambda o: o["rank"]) for key, opts in found.keys.items()}


def wrong_place(kind: str, lines: list[str], i: int) -> bool:
    """A pressure that isn't the everyday one: a sealant kit's, a tire inflator's, or the table for driving at high speed."""
    return kind.startswith("psi") and bool(PRESSURE_PLACE_RE.search(" ".join(lines[max(0, i - 9):i + 2])))


def plausible(key: str, value: str, snippet: str) -> bool:
    """Whether a value found by the general rules makes sense for a car."""
    if key.startswith("bulb_") and re.fullmatch(r"\d{3}", value):
        return value in BULB_NUMBERS   # "Low beams 176" is a page number
    if key == "brake_fluid_type":
        return not value.upper().startswith("FMVSS")   # the standard every brake fluid meets, not a kind of fluid
    if key == "payload_capacity":
        return not PAYLOAD_EXAMPLE_RE.search(snippet)   # every US manual works an example with five 150 lb people
    if key == "gvwr" and WEIGHED_EXAMPLE_RE.search(snippet):
        return False   # the worked towing example's numbers
    if key == "fuel_type" or key == "gvwr":
        return not re.search(r"\b(?:less|greater|more)\s+than\s+(?:a\s+)?" + re.escape(re.match(r"\d*", value).group(0)[:1]), snippet, I)
    if key == "towing_capacity":
        return not NOT_TOWING_RE.search(snippet)
    if key == "tire_size_spare":
        return not re.search(r"\bif\s+the\s+vehicle\s+has\b", snippet, I)
    return True


# --- Which of a book's models is the owner's ---------------------------------
def _tokens(s: str) -> list[str]:
    return re.findall(r"[a-z0-9.]*[a-z0-9]", s.lower().replace("-", ""))


def _fit(label: str, car: list[str]) -> float | None:
    """How well a label names the owner's vehicle; None when it names another one."""
    not_for = label.startswith("not for ")
    best = None
    for alt in re.split(r"[,;/]", label.split(":")[0]):
        toks = _tokens(alt)
        ids = [t for t in toks if re.search(r"\d", t)]
        if not ids:
            continue
        if not all(any(c == t or (len(t) == 3 and c.endswith(t) and len(c) <= 5) for c in car) for t in ids):
            continue
        rest = [t for t in toks if t not in ids and t not in ("engine", "engines", "the", "not", "for")]
        score = 1 + sum(1 if t in car else -0.25 for t in rest)
        best = score if best is None else max(best, score)
    if not_for:
        return None if best is not None else 0.5
    return best


def choose(options: list[dict], vehicle: str) -> list[dict]:
    """The options for the owner's vehicle first ("2023 BMW 540i xDrive 3.0L").  The rest stay, in the book's order,
    except a value the book gives only for another engine size, or says is not for this one."""
    car = _tokens(vehicle or "")
    if not car:
        return options

    def score(o: dict) -> float:
        fits = [f for f in (_fit(x, car) for x in o["labels"]) if f is not None]
        if fits:
            return max(fits)
        return 0 if not o["labels"] else -1

    litres = {t for t in car if re.fullmatch(r"\d\.\dl", t)}

    def other(o: dict) -> bool:
        if len(o["labels"]) == 1 and o["labels"][0].startswith("not for "):
            return _fit(o["labels"][0], car) is None
        named = [set(re.findall(r"\b\d\.\dl", x.lower().replace(" l", "l"))) for x in o["labels"]]
        return bool(litres and named and all(n and not n & litres for n in named))

    options = [o for o in options if not other(o)]
    return sorted(options, key=lambda o: -score(o))
