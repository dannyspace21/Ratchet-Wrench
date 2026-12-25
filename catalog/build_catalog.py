#!/usr/bin/env python3
"""
build_catalog.py — writes catalog.json, the single shared list of:

  * every maintenance / repair TYPE (oil change, brake pads, chain lube ...),
    each with a matching icon file name in /icons/types/,
  * every vehicle SPEC field (oil viscosity, tire sizes, paint code ...),
  * the official manufacturer websites (parts store + owner portal) per make.

Why a generator instead of hand-editing JSON?  Python lets us keep comments
next to each entry, and the script guarantees the JSON is always valid.
The server, the web app and the Android app all read the generated
catalog.json, so the three apps can never disagree about type names.

Run:  python3 catalog/build_catalog.py
"""

import json
import re
from pathlib import Path

HERE = Path(__file__).resolve().parent

# ---------------------------------------------------------------------------
# Maintenance & repair types.
# Each tuple is: (key, human label, category, applies_to)
#   key        -> stable ID stored in the database and the icon file name
#   category   -> used to group types in pick lists
#   applies_to -> "car", "motorcycle" or "both" (filters the pick list)
# ---------------------------------------------------------------------------
# ---------------------------------------------------------------------------
# Record classes (issue #18).  Every history entry has one "kind":
#   maintenance  routine, scheduled, preventative work
#   repair       corrective work: a failure, damage, a recall fix
#   inspection   checks and tests: inspections, emissions, diagnostics
#   expense      ownership expenses that aren't work on the vehicle (registration, insurance, detailing)
# A type's "kinds" lists the classes it is offered under in the Add Entry form.  It only filters the pick list:
# old records keep whatever class they were saved with (nothing is reclassified on its own), and every type key
# keeps its meaning.  Each type belongs to exactly one class, chosen by the owner (see the lists below).
# ---------------------------------------------------------------------------
ENTRY_KINDS = [
    {"key": "maintenance", "label": "Maintenance"},
    {"key": "repair", "label": "Repair"},
    {"key": "inspection", "label": "Inspection"},
    {"key": "expense", "label": "Ownership expense"},
]
# WHICH KIND EACH TYPE BELONGS TO — decided by the owner, type by type (issue #18, the "Maintenance or Repair Sorter" list):
#   maintenance  a part that wears out and is replaced on schedule or when worn; normal upkeep
#   repair       something that broke, failed or was damaged and has to be fixed or replaced
#   inspection   a check or test; ownership expense = costs of owning the car that aren't work on it
# Each type sits in exactly ONE kind (the Add Entry list for a kind shows only its types).  "custom" is open to every kind.
# It only decides what Add Entry offers: a record already saved keeps its kind, and an edited record keeps its saved type.
MAINTENANCE_TYPES = {
    "air_filter", "battery", "brake_fluid", "brake_inspection", "brake_pads", "brake_rotors", "cabin_cleaning", "cabin_filter", "cables",
    "carpet_mats", "chain_adjustment", "chain_lube", "clutch_fluid", "coolant", "cush_drive", "differential_fluid", "drive_belt", "engine_mounts",
    "final_drive_oil", "fork_oil", "fuel_system_cleaning", "interior_light", "lights_bulbs", "locks_keys",
    "oil_change", "oil_filter", "pcv_valve", "power_steering_fluid", "primary_oil", "scheduled_service", "serpentine_belt",
    "shock_maintenance", "shocks_struts", "side_stand", "spark_plugs", "steering_head_bearings", "swingarm", "throttle_body", "timing_belt",
    "tire_replacement", "tire_rotation", "transfer_case_fluid", "transmission_fluid", "valve_adjustment",
    "washer_fluid", "wheel_alignment", "wheel_balance", "wipers",
}
REPAIR_TYPES = {
    "abs", "ac_service", "accident_damage", "alternator", "body_paint", "brake_calipers", "brake_lever",
    "brake_lines", "bumper", "catalytic_converter", "chain_replacement", "clutch", "cv_axles", "dash_crack",
    "door_handle", "exhaust", "fork_seals", "fuel_filter", "fuses", "general_repair", "glass", "headlight_lens",
    "headliner", "hoses", "ignition_coils", "mirror", "radiator", "recall", "rewiring", "rust", "seat_belt",
    "seat_mechanism", "seat_upholstery", "sprockets", "starter", "steering", "sun_visor", "suspension", "thermostat",
    "timing_chain", "tire_repair", "tpms_sensor", "trim_loose", "water_pump", "wheel_bearings", "wheel_repair",
    "window_regulator", "wiper_motor",
}
INSPECTION_TYPES = {
    "diagnostics", "emissions", "inspection", "tire_pressure", "tire_tread_depth",
}
EXPENSE_TYPES = {
    "detailing", "insurance", "registration",
}


def type_kinds(key: str) -> list[str]:
    if key == "custom":
        return [k["key"] for k in ENTRY_KINDS]
    for kind, keys in (("maintenance", MAINTENANCE_TYPES), ("repair", REPAIR_TYPES), ("inspection", INSPECTION_TYPES), ("expense", EXPENSE_TYPES)):
        if key in keys:
            return [kind]
    raise KeyError(f"{key}: the owner has not placed this type under a kind (add it to one of the lists above)")


TYPES = [
    # --- Engine oil & filters ---------------------------------------------
    ("oil_change", "Oil change", "Engine", "both"),
    ("oil_filter", "Oil filter", "Engine", "both"),
    ("air_filter", "Engine air filter", "Engine", "both"),
    ("cabin_filter", "Cabin air filter", "Interior", "car"),
    ("fuel_filter", "Fuel filter", "Fuel system", "both"),
    ("spark_plugs", "Spark plugs", "Ignition", "both"),
    ("ignition_coils", "Ignition coils", "Ignition", "both"),
    ("serpentine_belt", "Serpentine / drive belt", "Engine", "car"),
    ("timing_belt", "Timing belt", "Engine", "both"),
    ("timing_chain", "Timing chain", "Engine", "both"),
    ("valve_adjustment", "Valve adjustment / desmo service", "Engine", "both"),
    ("pcv_valve", "PCV valve", "Engine", "car"),
    ("throttle_body", "Throttle body cleaning / sync", "Fuel system", "both"),
    ("fuel_system_cleaning", "Fuel system / injector cleaning", "Fuel system", "both"),
    ("engine_mounts", "Engine / transmission mounts", "Engine", "car"),
    # --- Cooling ----------------------------------------------------------
    ("coolant", "Coolant flush / top-up", "Cooling", "both"),
    ("radiator", "Radiator", "Cooling", "both"),
    ("water_pump", "Water pump", "Cooling", "both"),
    ("thermostat", "Thermostat", "Cooling", "both"),
    ("hoses", "Hoses", "Cooling", "both"),
    # --- Fluids -----------------------------------------------------------
    ("transmission_fluid", "Transmission fluid", "Fluids", "both"),
    ("brake_fluid", "Brake fluid", "Brakes", "both"),
    ("clutch_fluid", "Clutch fluid", "Fluids", "both"),
    ("power_steering_fluid", "Power steering fluid", "Fluids", "car"),
    ("differential_fluid", "Differential fluid", "Fluids", "car"),
    ("transfer_case_fluid", "Transfer case fluid", "Fluids", "car"),
    ("final_drive_oil", "Final drive oil", "Fluids", "motorcycle"),
    ("washer_fluid", "Washer fluid", "Fluids", "car"),
    # --- Tires & wheels -----------------------------------------------------
    ("tire_rotation", "Tire rotation", "Tires & wheels", "car"),
    ("tire_tread_depth", "Tire tread depth", "Tires & wheels", "both"),
    ("tire_pressure", "Tire pressure", "Tires & wheels", "both"),
    ("tire_replacement", "Tire replacement", "Tires & wheels", "both"),
    ("tire_repair", "Flat / puncture repair", "Tires & wheels", "both"),
    ("wheel_alignment", "Wheel alignment", "Tires & wheels", "car"),
    ("wheel_balance", "Wheel balancing", "Tires & wheels", "both"),
    ("tpms_sensor", "TPMS sensor", "Tires & wheels", "both"),
    ("wheel_bearings", "Wheel bearings", "Tires & wheels", "both"),
    ("wheel_repair", "Wheel repair / refinish", "Tires & wheels", "both"),
    # --- Brakes -----------------------------------------------------------
    ("brake_pads", "Brake pads", "Brakes", "both"),
    ("brake_rotors", "Brake rotors / discs", "Brakes", "both"),
    ("brake_inspection", "Brake inspection", "Brakes", "both"),   # "Brakes checked" (2.5.3)
    ("brake_calipers", "Brake calipers", "Brakes", "both"),
    ("brake_lines", "Brake lines / hoses", "Brakes", "both"),
    # --- Electrical -------------------------------------------------------
    ("battery", "Battery", "Electrical", "both"),
    ("alternator", "Alternator / charging", "Electrical", "both"),
    ("starter", "Starter motor", "Electrical", "both"),
    ("lights_bulbs", "Lights / bulbs", "Electrical", "both"),
    ("fuses", "Fuses / relays", "Electrical", "both"),
    ("diagnostics", "Diagnostics / check engine light", "Electrical", "both"),
    # --- Suspension & steering -------------------------------------------
    ("suspension", "Suspension", "Suspension & steering", "both"),
    ("shocks_struts", "Shocks / struts", "Suspension & steering", "car"),
    ("steering", "Steering / tie rods", "Suspension & steering", "car"),
    ("cv_axles", "CV axles / boots", "Drivetrain", "car"),
    # --- Drivetrain & exhaust ----------------------------------------------
    ("clutch", "Clutch", "Drivetrain", "both"),
    ("exhaust", "Exhaust / muffler", "Exhaust", "both"),
    ("catalytic_converter", "Catalytic converter", "Exhaust", "both"),
    # --- Climate ----------------------------------------------------------
    ("ac_service", "A/C service / recharge", "Climate", "car"),
    # --- Body & interior --------------------------------------------------
    ("wipers", "Wiper blades", "Body & glass", "car"),
    ("glass", "Windshield / glass", "Body & glass", "car"),
    ("body_paint", "Body / paint repair", "Body & glass", "both"),
    ("detailing", "Detailing / wash", "Body & glass", "both"),
    ("locks_keys", "Locks / keys / fob battery", "Body & glass", "both"),
    # --- Motorcycle specific ----------------------------------------------
    ("chain_adjustment", "Chain adjustment", "Motorcycle", "motorcycle"),
    ("chain_lube", "Chain clean & lube", "Motorcycle", "motorcycle"),
    ("chain_replacement", "Chain replacement", "Motorcycle", "motorcycle"),
    ("sprockets", "Sprockets", "Motorcycle", "motorcycle"),
    ("shock_maintenance", "Rear shock service", "Motorcycle", "motorcycle"),
    ("fork_oil", "Fork oil", "Motorcycle", "motorcycle"),
    ("fork_seals", "Fork seals", "Motorcycle", "motorcycle"),
    ("steering_head_bearings", "Steering head bearings", "Motorcycle", "motorcycle"),
    ("cables", "Clutch / throttle cables", "Motorcycle", "motorcycle"),
    ("brake_lever", "Levers / controls", "Motorcycle", "motorcycle"),
    ("drive_belt", "Final drive belt", "Motorcycle", "motorcycle"),
    ("primary_oil", "Primary chaincase oil", "Motorcycle", "motorcycle"),
    ("cush_drive", "Rear wheel cush drive", "Motorcycle", "motorcycle"),
    ("swingarm", "Swingarm bearings / pivot", "Motorcycle", "motorcycle"),
    ("side_stand", "Side stand / center stand", "Motorcycle", "motorcycle"),
    # --- Paperwork / other ------------------------------------------------
    ("scheduled_service", "Scheduled service (e.g. 30,000-mile)", "Paperwork", "both"),
    ("inspection", "Inspection", "Paperwork", "both"),
    ("emissions", "Emissions test", "Paperwork", "both"),
    ("registration", "Registration", "Paperwork", "both"),
    ("insurance", "Insurance", "Paperwork", "both"),
    ("recall", "Recall / service campaign", "Paperwork", "both"),
    ("accident_damage", "Accident / damage repair", "Repairs", "both"),
    ("general_repair", "General repair", "Repairs", "both"),
    # --- Added from the owner's Maintenance-or-Repair list (interior, body, wiring, ABS) ---------------
    ("interior_light", "Dome, map or interior light", "Interior", "car"),
    ("seat_upholstery", "Seat tear, rip or split seam", "Interior", "both"),
    ("seat_mechanism", "Power seat motor or switch", "Interior", "car"),
    ("seat_belt", "Seat belt repair or replacement", "Interior", "car"),
    ("dash_crack", "Dashboard crack or split", "Interior", "car"),
    ("headliner", "Headliner sagging or stained", "Interior", "car"),
    ("carpet_mats", "Carpet or floor mats", "Interior", "car"),
    ("cabin_cleaning", "Cabin cleaning, odor or mold", "Interior", "car"),
    ("window_regulator", "Power window or regulator", "Interior", "car"),
    ("trim_loose", "Loose or rattling interior trim", "Interior", "car"),
    ("sun_visor", "Sun visor or grab handle", "Interior", "car"),
    ("mirror", "Side mirror (glass or motor)", "Body & glass", "both"),
    ("door_handle", "Door handle or latch", "Body & glass", "car"),
    ("bumper", "Bumper scrape or crack", "Body & glass", "car"),
    ("headlight_lens", "Headlight lens, cloudy or cracked", "Body & glass", "both"),
    ("rust", "Rust treatment", "Body & glass", "both"),
    ("wiper_motor", "Wiper arm or motor", "Body & glass", "car"),
    ("rewiring", "Rewiring", "Electrical", "both"),
    ("abs", "ABS", "Brakes", "both"),
    ("custom", "Custom / other", "Other", "both"),
]

# ---------------------------------------------------------------------------
# Make names offered in the "Add vehicle" form (you can still type any make).
# Their models are built in (catalog/vehicle_models.json, made by
# tools/make_vehicle_models.py: run it again after adding a make), and NHTSA's
# vPIC database adds newer ones when there is internet.
# ---------------------------------------------------------------------------
MAKE_NAMES = {
    "car": [
        "Acura", "Alfa Romeo", "Aston Martin", "Audi", "Bentley", "BMW", "Buick", "Cadillac", "Chevrolet", "Chrysler",
        "Daewoo", "Dodge", "Eagle", "Ferrari", "Fiat", "Fisker", "Ford", "Genesis", "Geo", "GMC", "Honda", "Hummer", "Hyundai", "Ineos", "Infiniti",
        "Isuzu", "Jaguar", "Jeep", "Kia", "Lamborghini", "Land Rover", "Lexus", "Lincoln", "Lotus", "Lucid",
        "Maserati", "Maybach", "Mazda", "McLaren", "Mercedes-Benz", "Mercury", "Mini", "Mitsubishi", "Nissan",
        "Oldsmobile", "Plymouth", "Polestar", "Pontiac", "Porsche", "Ram", "Rivian", "Rolls-Royce", "Saab", "Saturn", "Scion",
        "Smart", "Subaru", "Suzuki", "Tesla", "Toyota", "VinFast", "Volkswagen", "Volvo",
    ],
    "motorcycle": [
        "Aprilia", "Benelli", "Beta", "BMW", "Buell", "Can-Am", "CFMoto", "Ducati", "GasGas", "Harley-Davidson",
        "Honda", "Husqvarna", "Indian", "Kawasaki", "KTM", "Kymco", "LiveWire", "Moto Guzzi", "MV Agusta", "Piaggio",
        "Royal Enfield", "Suzuki", "Triumph", "Ural", "Vespa", "Victory", "Yamaha", "Zero",
    ],
}

# ---------------------------------------------------------------------------
# Smart Shopping — retailers.  The ONE place retailer details live; every
# app (web, desktop, Docker, Android) reads them from catalog.json.
#   key          stable id (saved as the user's preferred retailer)
#   name         shown on the button
#   icon / color UI icon name and accent colour (logos ship with each app,
#                by key: web/img/retailers, res/drawable-nodpi)
#   search_url   "{q}" is replaced by the URL-encoded search text
#   enabled      on by default (each user can turn retailers off in Settings)
#   kinds        only offered for these vehicles: ["car"] or ["motorcycle"].
#                Left out = offered for every vehicle
#   part_search_url  (optional) used instead of search_url when the exact
#                part number is known
#   affiliate    for future use: {"param": "...", "value": "..."} appended as
#                &param=value ONLY when value is set.  Empty = no tracking.
# Searches simply open the retailer's own website or app; nothing is sent
# by Ratchet Wrench itself and no account or API key is needed.
# ---------------------------------------------------------------------------
RETAILERS = [
    {"key": "amazon", "name": "Amazon", "icon": "cart", "color": "#ff9900",
     "search_url": "https://www.amazon.com/s?k={q}", "enabled": True},
    {"key": "walmart", "name": "Walmart", "icon": "cart", "color": "#0071ce",
     "search_url": "https://www.walmart.com/search?q={q}", "enabled": True},
    {"key": "ebay", "name": "eBay", "icon": "cart", "color": "#e53238",
     "search_url": "https://www.ebay.com/sch/i.html?_nkw={q}", "enabled": True},
    {"key": "advance_auto", "name": "Advance Auto Parts", "icon": "cart", "color": "#e31837", "kinds": ["car"],
     "search_url": "https://shop.advanceautoparts.com/web/SearchResults?searchTerm={q}", "enabled": True},
    # RockAuto has NO free-text search address (a ?q= link does nothing) and its vehicle catalog needs the engine
    # (a numeric ID) and a category picked on the site, so it can't be searched like the others.  What it does
    # support, checked on the live site (docs/DECISIONS.md D76):
    #   part_search_url — Part Number Search: .../en/partsearch/?partnum=<OEM or maker part number>
    #   catalog_url     — the vehicle's page: .../en/catalog/<make>,<year>[,<model>]  (RockAuto's own spelling of the
    #                     model, e.g. "rc+f"; one it doesn't know lands on that year's list of models)
    #   search_url      — the home page, when there is neither a part number nor a year and make
    # The link priority (part number, then vehicle, then home) is the same on web, desktop and Android.
    {"key": "rockauto", "name": "RockAuto", "icon": "cart", "color": "#1f5fa8", "kinds": ["car"],
     "search_url": "https://www.rockauto.com/",
     "part_search_url": "https://www.rockauto.com/en/partsearch/?partnum={q}",
     "catalog_url": "https://www.rockauto.com/en/catalog/",
     "notes": {"part": "RockAuto: opens its part-number search with this number. Check the part fits your vehicle before buying.",
               "vehicle": "RockAuto: opens your vehicle's page — choose the engine, then the part category.",
               "home": "RockAuto: opens its home page — add the year, make and model in Edit vehicle to open your vehicle's page."},
     "enabled": True},
    {"key": "autozone", "name": "AutoZone", "icon": "cart", "color": "#d52b1e", "kinds": ["car"],
     "search_url": "https://www.autozone.com/searchresult?searchText={q}", "enabled": True},
    {"key": "oreilly", "name": "O'Reilly", "icon": "cart", "color": "#00843d", "kinds": ["car"],
     "search_url": "https://www.oreillyauto.com/search?q={q}", "enabled": True},
    # Without referer=v2 NAPA drops the search and opens its home page (checked by Daniel, Dec 2026).
    {"key": "napa", "name": "NAPA", "icon": "cart", "color": "#0a3a82", "kinds": ["car"],
     "search_url": "https://www.napaonline.com/en/search?text={q}&referer=v2", "enabled": True},
    {"key": "revzilla", "name": "RevZilla", "icon": "cart", "color": "#f26522", "kinds": ["motorcycle"],
     "search_url": "https://www.revzilla.com/search?query={q}", "enabled": True},
    # Partzilla sells by the maker's own part number, so a known number is searched on its own.
    {"key": "partzilla", "name": "Partzilla", "icon": "cart", "color": "#3f9c35", "kinds": ["motorcycle"],
     "search_url": "https://www.partzilla.com/search?q={q}",
     "part_search_url": "https://www.partzilla.com/search?q={q}", "enabled": True},
    {"key": "cyclegear", "name": "Cycle Gear", "icon": "cart", "color": "#003a7d", "kinds": ["motorcycle"],
     "search_url": "https://www.cyclegear.com/search?query={q}", "enabled": True},
]

# ---------------------------------------------------------------------------
# Affiliate links: configured ONLY in catalog/affiliates.json (all OFF).
# The settings are checked here so an invalid or placeholder setting can never
# reach the apps.  See docs/AFFILIATES.md.
# ---------------------------------------------------------------------------
PLATFORMS = {"web", "desktop", "android"}
PLACEHOLDER = re.compile(r"(your|xxx|example|placeholder|changeme|todo|<|>|\s)", re.IGNORECASE)
NO_AFFILIATE = {"program": "", "enabled": False, "platforms": [], "method": "param", "params": {}, "wrap": "", "disclosure": ""}


def check_retailers() -> None:
    """Refuse a retailer whose addresses aren't plain https links with the right placeholders."""
    keys = set()
    for r in RETAILERS:
        assert r["key"] not in keys, f"duplicate retailer {r['key']!r}"
        keys.add(r["key"])
        assert r["search_url"].startswith("https://"), f"{r['key']}: search_url must be https"
        assert set(r.get("kinds", [])) <= set(MAKE_NAMES), f"{r['key']}: kinds are car / motorcycle"
        if "part_search_url" in r:
            assert r["part_search_url"].startswith("https://") and "{q}" in r["part_search_url"], f"{r['key']}: part_search_url needs https and {{q}}"
        if "catalog_url" in r:
            assert r["catalog_url"].startswith("https://") and "{" not in r["catalog_url"], f"{r['key']}: catalog_url must be a plain https base"
        if "notes" in r:
            assert set(r["notes"]) <= {"part", "vehicle", "home"}, f"{r['key']}: notes keys are part / vehicle / home"
        if "part_search_url" not in r and "catalog_url" not in r:
            assert "{q}" in r["search_url"], f"{r['key']}: search_url needs {{q}}"


check_retailers()


def load_affiliates() -> dict:
    """Read catalog/affiliates.json and refuse anything that isn't a real, complete setting."""
    path = HERE / "affiliates.json"
    data = json.loads(path.read_text(encoding="utf-8")) if path.is_file() else {}
    keys = {r["key"] for r in RETAILERS}
    out = {}
    for key, a in data.items():
        if key.startswith("_"):
            continue
        assert key in keys, f"affiliates.json: unknown retailer {key!r}"
        a = {**NO_AFFILIATE, **a}
        assert a["method"] in ("param", "wrap"), f"{key}: method must be 'param' or 'wrap'"
        assert set(a["platforms"]) <= PLATFORMS, f"{key}: platforms must be from {sorted(PLATFORMS)}"
        if a["enabled"]:
            assert a["platforms"], f"{key}: enabled, but no platforms listed (where are you approved to use links?)"
            assert a["disclosure"].strip(), f"{key}: enabled affiliate links need a disclosure"
            if a["method"] == "param":
                assert a["params"] and all(str(v).strip() for v in a["params"].values()), f"{key}: fill in every parameter value"
                for name, value in a["params"].items():
                    assert re.fullmatch(r"[A-Za-z0-9_.-]{1,64}", name) and re.fullmatch(r"[A-Za-z0-9_.~-]{1,128}", str(value)) \
                        and not PLACEHOLDER.search(str(value)), f"{key}: {name}={value!r} doesn't look like a real identifier"
            else:
                w = a["wrap"].strip()
                assert w.startswith("https://") and w.count("{url}") == 1, f"{key}: wrap must be an https link containing {{url}} once"
                assert not PLACEHOLDER.search(w.replace("{url}", "")), f"{key}: wrap still contains a placeholder"
        out[key] = {k: a[k] for k in NO_AFFILIATE}
    return out



# ---------------------------------------------------------------------------
# Smart Shopping — what to buy for a maintenance type.
#   type_key -> list of items; each item has a label and search templates in
#   order of preference.  The FIRST template whose placeholders are all known
#   is used, so exact part numbers win over descriptions, and nothing is
#   invented: a template is skipped when its information is missing.
# Placeholders:
#   {part:TYPE}        part number of the vehicle's saved part of that type
#   {spec:KEY}         the vehicle's spec value
#   {spec:KEY|inches}  just the number from a spec (wiper "26 in" -> 26)
#   {ymm}              "year make model" (needs at least make and model)
# `needs` names the spec field that would make the search exact (a hint).
# Types not listed here (inspection, rotation, alignment, registration…)
# simply have no shopping action.
# ---------------------------------------------------------------------------
def _filter(label: str, part: str, spec: str | None, words: str) -> dict:
    q = [f"OEM {{part:{part}}} {words}"]
    if spec:
        q.append(f"OEM {{spec:{spec}}} {words}")
    q.append(f"{{ymm}} {words}")
    return {"label": label, "queries": q, **({"needs": spec} if spec else {})}


def _fluid(label: str, spec: str, words: str) -> dict:
    return {"label": label, "queries": [f"{{spec:{spec}}} {words}", f"{{ymm}} {words}"], "needs": spec}


SHOPPING = {
    "oil_change": [
        {"label": "Engine oil", "queries": ["{spec:oil_type} motor oil", "{ymm} engine oil"], "needs": "oil_type"},
        _filter("Oil filter", "oil_filter", "oil_filter_part", "oil filter"),
    ],
    "oil_filter": [_filter("Oil filter", "oil_filter", "oil_filter_part", "oil filter")],
    "air_filter": [_filter("Engine air filter", "air_filter", None, "engine air filter")],
    "cabin_filter": [_filter("Cabin air filter", "cabin_filter", None, "cabin air filter")],
    "fuel_filter": [_filter("Fuel filter", "fuel_filter", None, "fuel filter")],
    "spark_plugs": [_filter("Spark plugs", "spark_plugs", "spark_plug_part", "spark plug")],
    "serpentine_belt": [_filter("Serpentine belt", "serpentine_belt", None, "serpentine belt")],
    "brake_pads": [_filter("Brake pads", "brake_pads", None, "brake pads")],
    "brake_rotors": [_filter("Brake rotors", "brake_rotors", None, "brake rotors")],
    "wipers": [{"label": "Wiper blades", "queries": [
        "{spec:wiper_size_driver|inches} inch {spec:wiper_size_passenger|inches} inch windshield wiper blades",
        "{spec:wiper_size_driver|inches} inch windshield wiper blades",
        "OEM {part:wipers} wiper blades",
        "{ymm} windshield wiper blades"], "needs": "wiper_size_driver"}],
    "tire_replacement": [
        {"label": "Front tires", "queries": ["{spec:tire_size_front} tires", "{ymm} tires"], "needs": "tire_size_front"},
        {"label": "Rear tires", "queries": ["{spec:tire_size_rear} tires"], "needs": "tire_size_rear"},
    ],
    "battery": [{"label": "Battery", "queries": ["OEM {part:battery} battery", "group {spec:battery_group} battery", "{spec:battery_type} motorcycle battery", "{ymm} battery"],
                 "needs": "battery_group"}],
    "brake_fluid": [_fluid("Brake fluid", "brake_fluid_type", "brake fluid")],
    "coolant": [_fluid("Coolant", "coolant_type", "coolant")],
    "transmission_fluid": [_fluid("Transmission fluid", "transmission_fluid_type", "transmission fluid")],
    "differential_fluid": [_fluid("Differential fluid", "differential_fluid_type", "gear oil")],
    "power_steering_fluid": [_fluid("Power steering fluid", "power_steering_fluid_type", "power steering fluid")],
    "fork_oil": [_fluid("Fork oil", "fork_oil_type", "fork oil")],
    "clutch_fluid": [_fluid("Clutch fluid", "clutch_fluid_type", "clutch fluid")],
    "final_drive_oil": [_fluid("Final drive oil", "final_drive_oil_type", "motorcycle final drive oil")],
    "primary_oil": [_fluid("Primary chaincase oil", "primary_oil_type", "primary chaincase oil")],
    "drive_belt": [_filter("Final drive belt", "drive_belt", None, "motorcycle drive belt")],
    "chain_replacement": [{"label": "Drive chain", "queries": ["OEM {part:chain_replacement} chain", "{spec:chain_size} motorcycle chain",
                                                              "{ymm} motorcycle chain"], "needs": "chain_size"}],
    "chain_lube": [{"label": "Chain lube", "queries": ["motorcycle chain lube"]}],
}

# ---------------------------------------------------------------------------
# Vehicle spec fields.  (key, label, group, unit hint)
# These are the ONLY fields the app stores as "specs".  Values are never
# guessed: they come from the VIN decoder, the door sticker, or the user.
# ---------------------------------------------------------------------------
SPECS = [
    # Engine & oil
    ("engine", "Engine", "Engine & oil", ""),
    ("displacement_l", "Displacement", "Engine & oil", "L"),
    ("cylinders", "Cylinders", "Engine & oil", ""),
    ("fuel_type", "Fuel type", "Engine & oil", ""),
    ("engine_code", "Engine model", "Engine & oil", "e.g. 2GR-FSE (the engine's own name, used when ordering engine parts)"),
    ("horsepower", "Horsepower", "Engine & oil", "hp"),
    ("valve_train", "Valve train", "Engine & oil", "e.g. DOHC"),
    ("engine_details", "Engine details", "Engine & oil", "e.g. port + direct injection"),
    ("turbo", "Turbo / supercharger", "Engine & oil", ""),
    ("electrification", "Electrification", "Engine & oil", "e.g. hybrid, BEV"),
    ("oil_type", "Engine oil type / viscosity", "Engine & oil", "e.g. 0W-20 full synthetic"),
    ("oil_spec", "Engine oil specification", "Engine & oil", "e.g. dexos1, ILSAC GF-6A, BMW Longlife-17 FE+"),
    ("oil_capacity", "Engine oil capacity (with filter)", "Engine & oil", "qt or L"),
    ("oil_filter_part", "Oil filter part number", "Engine & oil", ""),
    ("air_filter_part", "Engine air filter part number", "Engine & oil", ""),
    ("cabin_filter_part", "Cabin air filter part number", "Engine & oil", ""),
    # Fluids & capacities
    ("coolant_type", "Coolant type", "Fluids & capacities", ""),
    ("coolant_capacity", "Coolant capacity", "Fluids & capacities", "qt or L"),
    ("transmission_fluid_type", "Transmission fluid type", "Fluids & capacities", ""),
    ("transmission_fluid_capacity", "Transmission fluid capacity", "Fluids & capacities", "qt or L"),
    ("brake_fluid_type", "Brake fluid type", "Fluids & capacities", "e.g. DOT 4"),
    ("manual_transmission_oil_type", "Manual transmission oil type", "Fluids & capacities", "e.g. 75W-90 GL-4"),
    ("manual_transmission_oil_capacity", "Manual transmission oil capacity", "Fluids & capacities", "qt or L"),
    ("differential_fluid_type", "Differential fluid type (rear, or the only one)", "Fluids & capacities", "e.g. 75W-85 GL-5"),
    ("front_differential_fluid_type", "Front differential fluid type", "Fluids & capacities", "AWD / 4x4"),
    ("transfer_case_fluid_type", "Transfer case fluid type", "Fluids & capacities", "AWD / 4x4"),
    ("transfer_case_fluid_capacity", "Transfer case fluid capacity", "Fluids & capacities", "AWD / 4x4"),
    ("power_steering_fluid_type", "Power steering fluid type", "Fluids & capacities", ""),
    ("fork_oil_type", "Fork oil type", "Fluids & capacities", ""),
    ("fork_oil_capacity", "Fork oil amount (each leg)", "Fluids & capacities", "e.g. 538 cm³"),
    ("fork_oil_level", "Fork oil level", "Fluids & capacities", "mm from the top of the tube"),
    ("clutch_fluid_type", "Clutch fluid type", "Fluids & capacities", "e.g. DOT 4 (hydraulic clutch)"),
    ("final_drive_oil_type", "Final drive oil type", "Fluids & capacities", "shaft drive"),
    ("final_drive_oil_capacity", "Final drive oil capacity", "Fluids & capacities", "shaft drive"),
    ("primary_oil_type", "Primary chaincase oil type", "Fluids & capacities", "e.g. Harley-Davidson"),
    ("primary_oil_capacity", "Primary chaincase oil capacity", "Fluids & capacities", "e.g. Harley-Davidson"),
    ("fuel_capacity", "Fuel tank capacity", "Fluids & capacities", "gal or L"),
    ("washer_fluid_capacity", "Washer fluid capacity", "Fluids & capacities", "qt or L"),
    ("ac_refrigerant", "A/C refrigerant (type and amount)", "Fluids & capacities", "e.g. R-1234yf, 450 g"),
    # Tires & wheels
    ("tire_size_front", "Tire size — front", "Tires & wheels", "e.g. 235/40R19 96W"),
    ("tire_size_rear", "Tire size — rear", "Tires & wheels", "e.g. 265/35R19 98W"),
    ("tire_size_spare", "Tire size — spare", "Tires & wheels", ""),
    ("tire_pressure_front", "Tire pressure — front (cold)", "Tires & wheels", "psi"),
    ("tire_pressure_rear", "Tire pressure — rear (cold)", "Tires & wheels", "psi"),
    ("tire_pressure_spare", "Tire pressure — spare (cold)", "Tires & wheels", "psi"),
    ("rim_size_front", "Rim size — front", "Tires & wheels", "in"),
    ("rim_size_rear", "Rim size — rear", "Tires & wheels", "in"),
    ("lug_nut_torque", "Lug nut torque", "Tires & wheels", "ft-lb"),
    ("tread_depth_min", "Tire tread — minimum depth", "Tires & wheels", "mm"),
    # Body & build
    ("body_style", "Body style", "Body & build", ""),
    ("drive_type", "Drive type", "Body & build", "e.g. RWD"),
    ("transmission", "Transmission", "Body & build", ""),
    ("trim", "Trim", "Body & build", ""),
    ("model_code", "Series / chassis code", "Body & build", "e.g. GSC10L (NHTSA doesn't list it for every vehicle)"),
    ("doors", "Doors", "Body & build", ""),
    ("curb_weight", "Curb weight", "Body & build", "lb"),
    ("wheelbase", "Wheelbase", "Body & build", "in"),
    ("length", "Overall length", "Body & build", "in"),
    ("width", "Overall width", "Body & build", "in, without the mirrors"),
    ("height", "Overall height", "Body & build", "in"),
    ("trim_code", "Trim / option code", "Body & build", ""),
    ("paint_code", "Paint code", "Body & build", ""),
    ("paint_color", "Paint color name", "Body & build", ""),
    ("build_date", "Build date", "Body & build", "MM/YY"),
    ("plant", "Assembly plant", "Body & build", ""),
    ("gvwr", "GVWR (gross vehicle weight rating)", "Body & build", "lb"),
    ("gawr_front", "GAWR — front axle", "Body & build", "lb"),
    ("gawr_rear", "GAWR — rear axle", "Body & build", "lb"),
    ("seating_capacity", "Seating capacity", "Body & build", ""),
    ("towing_capacity", "Towing capacity", "Body & build", "lb"),
    ("tongue_weight", "Trailer tongue weight (maximum)", "Body & build", "lb"),
    ("payload_capacity", "Payload / load capacity", "Body & build", "lb (people + cargo)"),
    ("battery_group", "Battery group size", "Electrical", "e.g. Group 35 or 55D23L"),
    ("battery_cca", "Battery cold-cranking amps (CCA)", "Electrical", "e.g. 650 CCA"),
    ("tpms_type", "Tire pressure monitoring", "Safety & equipment", "direct or indirect"),
    ("abs", "Anti-lock brakes (ABS)", "Safety & equipment", ""),
    ("stability_control", "Stability control (ESC)", "Safety & equipment", ""),
    ("wiper_size_driver", "Wiper size — driver", "Electrical", "in, or the blade's part number"),
    ("wiper_size_passenger", "Wiper size — passenger", "Electrical", "in, or the blade's part number"),
    ("wiper_size_rear", "Wiper size — rear", "Electrical", "in"),
    ("key_battery", "Key fob battery", "Electrical", "e.g. CR2032"),
    ("spark_plug_part", "Spark plug part number", "Electrical", ""),
    ("spark_plug_gap", "Spark plug gap", "Electrical", "e.g. 1.0–1.1 mm"),
    # Lights & bulbs (bulb trade numbers, e.g. H11, 9005, 7443; "LED" = not a replaceable bulb)
    ("bulb_low_beam", "Headlight bulb — low beam", "Lights & bulbs", "e.g. H11"),
    ("bulb_high_beam", "Headlight bulb — high beam", "Lights & bulbs", "e.g. 9005"),
    ("bulb_fog", "Fog light bulb", "Lights & bulbs", "e.g. H16"),
    ("bulb_turn_front", "Turn signal bulb — front", "Lights & bulbs", "e.g. 7444NA"),
    ("bulb_turn_rear", "Turn signal bulb — rear", "Lights & bulbs", "e.g. 7440A"),
    ("bulb_brake_tail", "Brake / tail light bulb", "Lights & bulbs", "e.g. 7443"),
    ("bulb_reverse", "Reverse (back-up) light bulb", "Lights & bulbs", "e.g. 921"),
    ("bulb_license", "License plate light bulb", "Lights & bulbs", "e.g. 168"),
    ("chain_size", "Drive chain size", "Motorcycle", "e.g. 520 x 108"),
    ("sprocket_front", "Front sprocket teeth", "Motorcycle", ""),
    ("sprocket_rear", "Rear sprocket teeth", "Motorcycle", ""),
    ("chain_slack", "Chain slack", "Motorcycle", "mm"),
    ("front_axle_torque", "Front axle torque", "Motorcycle", "ft-lb"),
    ("rear_axle_torque", "Rear axle nut torque", "Motorcycle", "ft-lb"),
    ("drain_bolt_torque", "Oil drain bolt torque", "Motorcycle", "ft-lb"),
    ("valve_clearance_intake", "Valve clearance — intake", "Motorcycle", "mm (cold)"),
    ("valve_clearance_exhaust", "Valve clearance — exhaust", "Motorcycle", "mm (cold)"),
    ("idle_speed", "Idle speed", "Motorcycle", "rpm"),
    ("brake_pad_wear_limit", "Brake pad wear limit", "Motorcycle", "mm"),
    ("brake_pad_front", "Brake pads — front (type / material)", "Motorcycle", "part number or friction material"),
    ("brake_pad_rear", "Brake pads — rear (type / material)", "Motorcycle", "part number or friction material"),
    ("brake_caliper_front", "Brake caliper — front", "Motorcycle", "the caliper decides which pads fit"),
    ("brake_caliper_rear", "Brake caliper — rear", "Motorcycle", "the caliper decides which pads fit"),
    ("brake_disc_front", "Brake disc size — front", "Motorcycle", "mm"),
    ("brake_disc_rear", "Brake disc size — rear", "Motorcycle", "mm"),
    ("brake_disc_limit_front", "Brake disc wear limit — front", "Motorcycle", "mm thick"),
    ("brake_disc_limit_rear", "Brake disc wear limit — rear", "Motorcycle", "mm thick"),
    ("chain_wear_limit", "Chain wear limit (length)", "Motorcycle", "mm, measured the way the manual says"),
    ("chain_lube_type", "Chain lube", "Motorcycle", ""),
    ("belt_deflection", "Drive belt deflection", "Motorcycle", "mm"),
    ("clutch_lever_play", "Clutch lever free play", "Motorcycle", "mm"),
    ("throttle_play", "Throttle free play", "Motorcycle", "mm"),
    ("battery_type", "Battery type", "Motorcycle", "e.g. YTZ10S, or 12 V 10 Ah"),
]

# Labels shown next to every spec value so you always know where it came from.
SPEC_SOURCES = {
    "vin": "From VIN",
    "sticker": "From door sticker",
    "user": "Entered by me",
    "unverified": "Unverified",
    "provider": "From VIN spec service",
    "carfax": "From Carfax",
    "manual": "From owner's manual",
}

# ---------------------------------------------------------------------------
# Official manufacturer websites.  ONLY links — the app never scrapes them.
#  parts  = the manufacturer's official online parts catalog
#  owners = the manufacturer's owner portal (manuals, recalls, maintenance)
# A parts value of None means we could not confirm a manufacturer-run parts
# store, so the app shows the owner portal instead (never a dealer site).
# If a make is missing, the app falls back to a plain web search link the
# user opens themselves.  You can override both links per vehicle.
# ---------------------------------------------------------------------------
MAKES = {
    "Acura": {"parts": None, "owners": "https://owners.acura.com/"},
    "Audi": {"parts": "https://parts.audiusa.com/", "owners": "https://www.audiusa.com/us/web/en/myaudi.html"},
    "BMW": {"parts": "https://www.bmwusa.com/parts-and-accessories.html", "owners": "https://www.bmwusa.com/owners.html"},
    "Chevrolet": {"parts": "https://www.gmparts.com/", "owners": "https://www.chevrolet.com/support"},
    "Ducati": {"parts": "https://www.ducati.com/us/en/service-maintenance/genuine-parts", "owners": "https://www.ducati.com/us/en/service-maintenance/maintenance"},
    "Ford": {"parts": "https://parts.ford.com/", "owners": "https://www.ford.com/support/"},
    "GMC": {"parts": "https://www.gmparts.com/", "owners": "https://www.gmc.com/support"},
    "Harley-Davidson": {"parts": "https://www.harley-davidson.com/us/en/shop/c/motorcycle-parts", "owners": "https://serviceinfo.harley-davidson.com/"},
    # Honda and BMW make cars AND motorcycles: motorcycles use the moto_* links.
    "Honda": {"parts": None, "owners": "https://owners.honda.com/",
              "moto_parts": "https://powersports.honda.com/", "moto_owners": "https://powersports.honda.com/"},
    "Hyundai": {"parts": None, "owners": "https://owners.hyundaiusa.com/"},
    "Infiniti": {"parts": "https://parts.infinitiusa.com/", "owners": "https://owners.infinitiusa.com/"},
    "Kawasaki": {"parts": "https://www.kawasaki.com/en-us/owner-center/parts", "owners": "https://www.kawasaki.com/en-us/owner-center/service-manuals"},
    "KTM": {"parts": "https://www.ktm.com/en-us/service/spare-parts-finder.html", "owners": "https://www.ktm.com/en-us/service/manuals.html"},
    "Kia": {"parts": None, "owners": "https://owners.kia.com/"},
    "Lexus": {"parts": "https://parts.lexus.com/", "owners": "https://www.lexus.com/owners"},
    "Mazda": {"parts": "https://www.mazdausa.com/owners/parts-and-accessories", "owners": "https://www.mazdausa.com/owners"},
    "Mercedes-Benz": {"parts": "https://www.mbusa.com/en/owners/parts-and-accessories", "owners": "https://www.mbusa.com/en/owners"},
    "Nissan": {"parts": "https://parts.nissanusa.com/", "owners": "https://owners.nissanusa.com/"},
    "Porsche": {"parts": "https://www.porsche.com/usa/accessoriesandservice/", "owners": "https://www.porsche.com/usa/accessoriesandservice/"},
    "Subaru": {"parts": "https://parts.subaru.com/", "owners": "https://www.subaru.com/owners.html"},
    "Suzuki": {"parts": None, "owners": "https://suzukicycles.com/owners"},
    "Tesla": {"parts": "https://www.tesla.com/shop", "owners": "https://www.tesla.com/support"},
    "Toyota": {"parts": "https://parts.toyota.com/", "owners": "https://www.toyota.com/owners/"},
    "Triumph": {"parts": "https://www.triumphmotorcycles.com/accessories", "owners": "https://www.triumphmotorcycles.com/owners"},
    "Volkswagen": {"parts": "https://parts.vw.com/", "owners": "https://www.vw.com/en/owners-and-services.html"},
    "Yamaha": {"parts": "https://yamaha-motor.com/parts", "owners": "https://www.yamahapubs.com/"},
}


# ---------------------------------------------------------------------------
# Specs that are also PARTS: filling one of these in Specs automatically adds
# (or updates) the matching part on the vehicle's Parts tab, e.g. the oil
# filter part number, the oil type, the tire sizes.  "format" turns the spec
# into what's shown/searched ("{v}" = the spec as typed).  Each auto part has a
# fixed ID made from the vehicle and spec key, so the phone and the server
# always agree on it (no duplicates when both add it).
# ---------------------------------------------------------------------------
SPEC_PARTS = [
    {"spec": "oil_type", "type_key": "oil_change", "name": "Engine oil", "format": "{v}"},
    {"spec": "oil_filter_part", "type_key": "oil_filter", "name": "Oil filter", "format": "{v}"},
    {"spec": "air_filter_part", "type_key": "air_filter", "name": "Engine air filter", "format": "{v}"},
    {"spec": "cabin_filter_part", "type_key": "cabin_filter", "name": "Cabin air filter", "format": "{v}"},
    {"spec": "spark_plug_part", "type_key": "spark_plugs", "name": "Spark plugs", "format": "{v}"},
    {"spec": "coolant_type", "type_key": "coolant", "name": "Coolant", "format": "{v}"},
    {"spec": "transmission_fluid_type", "type_key": "transmission_fluid", "name": "Transmission fluid", "format": "{v}"},
    {"spec": "brake_fluid_type", "type_key": "brake_fluid", "name": "Brake fluid", "format": "{v}"},
    {"spec": "differential_fluid_type", "type_key": "differential_fluid", "name": "Differential fluid", "format": "{v}"},
    {"spec": "power_steering_fluid_type", "type_key": "power_steering_fluid", "name": "Power steering fluid", "format": "{v}"},
    {"spec": "fork_oil_type", "type_key": "fork_oil", "name": "Fork oil", "format": "{v}"},
    {"spec": "tire_size_front", "type_key": "tire_replacement", "name": "Front tires", "format": "{v}"},
    {"spec": "tire_size_rear", "type_key": "tire_replacement", "name": "Rear tires", "format": "{v}"},
    # "35" -> "Group 35"; a value that's already "Group 47" or a JIS code ("55D23L") is used as is.
    {"spec": "battery_group", "type_key": "battery", "name": "Battery", "format": "Group {v}", "as_is": "^(?:group\\b|\\d{2,3}[A-H]\\d{2})"},
    {"spec": "wiper_size_driver", "type_key": "wipers", "name": "Wiper blade — driver", "format": "{v}"},
    {"spec": "wiper_size_passenger", "type_key": "wipers", "name": "Wiper blade — passenger", "format": "{v}"},
    {"spec": "wiper_size_rear", "type_key": "wipers", "name": "Wiper blade — rear", "format": "{v}"},
    {"spec": "key_battery", "type_key": "locks_keys", "name": "Key fob battery", "format": "{v}"},
    {"spec": "chain_size", "type_key": "chain_replacement", "name": "Drive chain", "format": "{v}"},
    {"spec": "tire_size_spare", "type_key": "tire_replacement", "name": "Spare tire", "format": "{v}"},
    {"spec": "manual_transmission_oil_type", "type_key": "transmission_fluid", "name": "Manual transmission oil", "format": "{v}"},
    {"spec": "front_differential_fluid_type", "type_key": "differential_fluid", "name": "Front differential fluid", "format": "{v}"},
    {"spec": "transfer_case_fluid_type", "type_key": "transfer_case_fluid", "name": "Transfer case fluid", "format": "{v}"},
    {"spec": "ac_refrigerant", "type_key": "ac_service", "name": "A/C refrigerant", "format": "{v}"},
    {"spec": "bulb_low_beam", "type_key": "lights_bulbs", "name": "Headlight bulb — low beam", "format": "{v}", "skip": "^led$"},
    {"spec": "bulb_high_beam", "type_key": "lights_bulbs", "name": "Headlight bulb — high beam", "format": "{v}", "skip": "^led$"},
    {"spec": "bulb_fog", "type_key": "lights_bulbs", "name": "Fog light bulb", "format": "{v}", "skip": "^led$"},
    {"spec": "bulb_turn_front", "type_key": "lights_bulbs", "name": "Turn signal bulb — front", "format": "{v}", "skip": "^led$"},
    {"spec": "bulb_turn_rear", "type_key": "lights_bulbs", "name": "Turn signal bulb — rear", "format": "{v}", "skip": "^led$"},
    {"spec": "bulb_brake_tail", "type_key": "lights_bulbs", "name": "Brake / tail light bulb", "format": "{v}", "skip": "^led$"},
    {"spec": "bulb_reverse", "type_key": "lights_bulbs", "name": "Reverse light bulb", "format": "{v}", "skip": "^led$"},
    {"spec": "bulb_license", "type_key": "lights_bulbs", "name": "License plate bulb", "format": "{v}", "skip": "^led$"},
    # Motorcycle (D183).  A battery known only by its volts and Ah has no part number.
    {"spec": "clutch_fluid_type", "type_key": "clutch_fluid", "name": "Clutch fluid", "format": "{v}"},
    {"spec": "brake_pad_front", "type_key": "brake_pads", "name": "Front brake pads", "format": "{v}"},
    {"spec": "brake_pad_rear", "type_key": "brake_pads", "name": "Rear brake pads", "format": "{v}"},
    {"spec": "chain_lube_type", "type_key": "chain_lube", "name": "Chain lube", "format": "{v}"},
    {"spec": "final_drive_oil_type", "type_key": "final_drive_oil", "name": "Final drive oil", "format": "{v}"},
    {"spec": "primary_oil_type", "type_key": "primary_oil", "name": "Primary chaincase oil", "format": "{v}"},
    {"spec": "battery_type", "type_key": "battery", "name": "Battery", "format": "{v}", "skip": "^12 V"},
]


# ---------------------------------------------------------------------------
# Metrics: the catalog's categories folded into 8 groups for the charts (a
# chart can't show more than 8 colours clearly).  Order = colour order.
# ---------------------------------------------------------------------------
# Alpha Metrics (issue #16, phase 2): components that wear out and get replaced.  Only these show a "lifetime"; every other component
# says "time between records".  The owner approved this starting list (Nov 30) and can edit it.
WEAR_ITEMS = [
    "battery", "brake_pads", "brake_rotors", "tire_replacement", "wipers", "serpentine_belt", "timing_belt",
    "spark_plugs", "air_filter", "cabin_filter", "fuel_filter",
]

METRIC_GROUPS = [
    # "types" (a list of service keys) wins over "categories": oil changes are
    # their own group so they're never mixed with air filters, belts, etc.
    {"key": "oil", "label": "Oil changes", "types": ["oil_change", "oil_filter"], "categories": []},
    {"key": "engine", "label": "Engine & filters", "categories": ["Engine", "Fuel system", "Ignition"]},
    {"key": "tires", "label": "Tires & wheels", "categories": ["Tires & wheels"]},
    {"key": "brakes", "label": "Brakes", "categories": ["Brakes"]},
    {"key": "fluids", "label": "Fluids & cooling", "categories": ["Fluids", "Cooling"]},
    {"key": "chassis", "label": "Suspension & drivetrain", "categories": ["Suspension & steering", "Drivetrain", "Exhaust", "Motorcycle"]},
    {"key": "electrical", "label": "Electrical & climate", "categories": ["Electrical", "Climate"]},
    {"key": "other", "label": "Body, inspections & other", "categories": ["Body & glass", "Paperwork", "Repairs", "Other"]},
    # Interior is its own group (the owner's decision: not engine, not body).  Added last so every other group keeps its colour;
    # its colour (slot 9, cyan) was checked with the palette validator in light and dark.  "other" stays the fallback by key.
    {"key": "interior", "label": "Interior", "categories": ["Interior"]},
]


# ---------------------------------------------------------------------------
# Paint code -> colour name, for turning the code on the door-jamb sticker into
# a name.  Only codes where the sources agree are listed (conflicting or
# low-confidence ones were left out); the app SUGGESTS the name and the owner
# confirms it.  Sources (retailer and reference listings, Nov 2026):
#   importarchive.com/lexus/rc, importarchive.com/lexus/is/2014-,
#   paintscratch.com (Lexus RC 350, Kia Forte 2014-2024 pages),
#   automotivetouchup.com (Lexus RC / IS), paintref.com (Toyota 2021, Kia),
#   chipfixx.ca/pages/kia-paint-codes.
# ---------------------------------------------------------------------------
MANUAL_SPECS = ["oil_type", "oil_capacity", "coolant_type", "coolant_capacity", "transmission_fluid_type",
                "transmission_fluid_capacity", "brake_fluid_type", "differential_fluid_type", "fuel_capacity",
                "spark_plug_part", "lug_nut_torque", "gvwr", "gawr_front", "gawr_rear",
                "oil_filter_part", "power_steering_fluid_type", "fork_oil_type", "fuel_type", "tire_size_front",
                "tire_size_rear", "tire_size_spare", "tire_pressure_front", "tire_pressure_rear", "tire_pressure_spare",
                "rim_size_front", "rim_size_rear", "battery_group", "wiper_size_driver", "wiper_size_passenger",
                "seating_capacity", "curb_weight", "wheelbase", "chain_size", "sprocket_front", "sprocket_rear",
                "air_filter_part", "cabin_filter_part", "chain_slack", "manual_transmission_oil_type", "manual_transmission_oil_capacity",
                "front_differential_fluid_type", "transfer_case_fluid_type", "washer_fluid_capacity", "ac_refrigerant",
                "towing_capacity", "payload_capacity", "battery_cca", "spark_plug_gap", "bulb_low_beam", "bulb_high_beam",
                "bulb_fog", "bulb_turn_front", "bulb_turn_rear", "bulb_brake_tail", "bulb_reverse", "bulb_license",
                "front_axle_torque", "rear_axle_torque", "drain_bolt_torque", "valve_clearance_intake",
                "valve_clearance_exhaust", "idle_speed", "brake_pad_wear_limit",
                # Found by the motorcycle reader only (bike_specs.py, D183).
                "clutch_fluid_type", "fork_oil_capacity", "fork_oil_level", "final_drive_oil_type", "final_drive_oil_capacity",
                "primary_oil_type", "primary_oil_capacity", "battery_type", "tread_depth_min", "brake_pad_front", "brake_pad_rear",
                "brake_caliper_front", "brake_caliper_rear", "brake_disc_front", "brake_disc_rear", "brake_disc_limit_front",
                "brake_disc_limit_rear", "chain_wear_limit", "chain_lube_type", "belt_deflection", "clutch_lever_play", "throttle_play",
                # Found by the car reader (car_specs.py, D184).
                "oil_spec", "transfer_case_fluid_capacity", "wiper_size_rear", "key_battery", "tongue_weight",
                "length", "width", "height", "engine_code"]

PAINT_CODES = {
    "lexus": {
        "083": "Ultra White", "085": "Eminent White Pearl", "077": "Starfire Pearl", "212": "Obsidian", "223": "Caviar",
        "1J7": "Atomic Silver", "1J4": "Silver Lining Metallic", "1H9": "Nebula Gray Pearl", "3T5": "Infrared",
        "4W7": "Molten Pearl", "8X1": "Ultrasonic Blue Mica 2.0", "1L1": "Cloudburst Gray", "1L2": "Iridium",
        "1L8": "Incognito", "8Y6": "Grecian Water", "5C1": "Flare Yellow", "8Z1": "Electric Surge",
        "3R1": "Matador Red Mica", "3T2": "Redline", "8V3": "Deep Sea Mica",
    },
    "toyota": {
        "040": "Super White", "070": "Blizzard Pearl", "090": "Oxygen White", "1F7": "Classic Silver Metallic", "1G3": "Magnetic Gray Metallic", "1H5": "Cement",
        "202": "Black", "218": "Midnight Black Metallic", "3U5": "Supersonic Red",
        "6X3": "Lunar Rock", "8X8": "Blueprint",
    },
    "kia": {
        "UD": "Clear White", "1D": "Clear White", "SWP": "Snow White Pearl", "SWA": "Snow White Pearl",
        "ABP": "Aurora Black Pearl", "EB": "Ebony Black", "4SS": "Silky Silver Metallic", "3D": "Bright Silver Metallic",
        "A3D": "Bright Silver Metallic", "D7U": "Planet Blue Pearl", "M9Y": "Desert Sand Metallic", "DRR": "Racing Red",
        "K3U": "Abyss Blue Pearl", "MST": "Metal Stream Metallic", "B2R": "Deep Sea Blue Metallic",
        "B4N": "Garnet Red Metallic", "MBN": "Titanium Brown Pearl", "R4R": "Currant Red Metallic",
        "U4G": "Phantom Gray Metallic", "ABT": "Platinum Graphite Metallic",
        "DRG": "Fire Orange Metallic", "KDG": "Gravity Grey Pearl", "KDT": "Gravity Grey Pearl", "SPB": "Sporty Blue Pearl",
    },
}


def main() -> None:
    """Assemble the three lists into one JSON document and write it to disk."""
    keys = [t[0] for t in TYPES]
    # Guard against copy/paste mistakes: every key must be unique.
    assert len(keys) == len(set(keys)), "duplicate maintenance type key"
    spec_keys = [s[0] for s in SPECS]
    assert len(spec_keys) == len(set(spec_keys)), "duplicate spec key"
    cats = [c for g in METRIC_GROUPS for c in g["categories"]]
    assert sorted(cats) == sorted({t[2] for t in TYPES}), "every category in exactly one metric group"
    kind_keys = [k["key"] for k in ENTRY_KINDS]
    placed = MAINTENANCE_TYPES | REPAIR_TYPES | INSPECTION_TYPES | EXPENSE_TYPES
    assert placed <= set(keys), "a kind list names an unknown type"
    assert set(keys) - {"custom"} == placed, "every type must be placed under exactly one kind"
    assert sum(map(len, (MAINTENANCE_TYPES, REPAIR_TYPES, INSPECTION_TYPES, EXPENSE_TYPES))) == len(placed), "a type is in two kind lists"
    for k in keys:
        assert type_kinds(k) and set(type_kinds(k)) <= set(kind_keys), f"{k}: bad kinds"
    for kk in kind_keys:
        assert any(kk in type_kinds(k) for k in keys), f"no type is offered under {kk}"
    pinned = [k for g in METRIC_GROUPS for k in g.get("types", [])]
    assert len(pinned) == len(set(pinned)) and set(pinned) <= set(keys), "metric group types"
    assert len(WEAR_ITEMS) == len(set(WEAR_ITEMS)) and set(WEAR_ITEMS) <= set(keys), "wear items"
    assert len(METRIC_GROUPS) <= 9, "a chart can't show more than 9 colours clearly (the 9th was validated for the Interior group)"
    for sp in SPEC_PARTS:
        assert sp["spec"] in spec_keys and sp["type_key"] in keys and "{v}" in sp["format"], sp

    affiliates = load_affiliates()
    catalog = {
        "version": 1,
        "types": [
            {"key": k, "label": label, "category": cat, "applies_to": applies, "icon": f"{k}.svg", "kinds": type_kinds(k)}
            for (k, label, cat, applies) in TYPES
        ],
        "entry_kinds": ENTRY_KINDS,
        "specs": [
            {"key": k, "label": label, "group": group, "hint": hint}
            for (k, label, group, hint) in SPECS
        ],
        "spec_sources": SPEC_SOURCES,
        # Specs the owner's-manual reader can find (server/app/manual_specs.py
        # RULES; a server test keeps the two lists the same).  Empty ones show
        # "can be filled from owner's manual" on the Specs tab.
        "manual_specs": MANUAL_SPECS,
        "makes": MAKES,
        "make_names": MAKE_NAMES,
        "retailers": [{**r, "affiliate": affiliates.get(r["key"], NO_AFFILIATE)} for r in RETAILERS],
        "shopping": SHOPPING,
        "spec_parts": SPEC_PARTS,
        "metric_groups": METRIC_GROUPS,
        "wear_items": WEAR_ITEMS,
        "paint_codes": PAINT_CODES,
        # Report choices (issue #86): sections, presets and date ranges, same on the computer and the phone.
        "report": {k: v for k, v in json.loads((HERE / "report_presets.json").read_text(encoding="utf-8")).items() if k != "_comment"},
    }
    out = HERE / "catalog.json"
    out.write_text(json.dumps(catalog, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    # The Android app bundles the same catalog (used offline).
    android_assets = HERE.parent / "android" / "app" / "src" / "main" / "assets"
    if android_assets.is_dir():
        (android_assets / "catalog.json").write_text(out.read_text(encoding="utf-8"), encoding="utf-8")
    print(f"wrote {out} ({len(TYPES)} types, {len(SPECS)} spec fields, {len(MAKES)} makes)")


if __name__ == "__main__":
    main()
