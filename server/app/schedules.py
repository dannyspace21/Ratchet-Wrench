"""
schedules.py — read a manufacturer's maintenance schedule out of a document
(issue #82).

Given the text of each page (from pdf_worker, or web pages / pasted text), the
reader answers three questions and never guesses past what is printed:

1. What is this document?  Title as printed ("Warranty and Services Guide",
   "Owner's Manual"), the models, years, market and edition it names.
2. Is the schedule in it?  ``included``, ``points_elsewhere`` (it names another
   document, e.g. a Lexus owner's manual), ``partial`` (tables for some
   markets, another book for the rest, e.g. Honda UK) or ``none_found``, with
   the page and the sentence that decided it.
3. Which maintenance lines does it list?  Each with the operation as printed,
   a rule (below), the driving condition it belongs to, what it applies to,
   the page, a short quote, and a confidence: ``stated`` when the line and its
   interval were read together, ``review`` when the reader had to pair them up
   (table cells, dotted columns) — the owner checks those against the page.

Rules are data, the same on the server, the web app and the phone
(web/js/schedule.js, domain/Schedule.kt, catalog/schedule_tests.json):

    {"t": "every", "d": 20000, "m": 24, "u": "mi", "fd": 100000, "fm": 72}
        every d distance / m months, whichever comes first; fd/fm = a first
        occurrence that differs ("initial replacement at ..., then every ...")
    {"t": "points", "d": [100000, 150000], "m": [120, 180], "u": "mi"}
        listed points only (a chart that doesn't repeat evenly); "em": 12 = it also
        repeats every 12 months, counted from when it was last done (D187)
    {"t": "with", "a": "oil"}          done at every oil change
    {"t": "monitor", "d": 10000, "m": 12, "u": "mi"}
        the car decides; d/m = the printed cap ("never exceed ...")
    {"t": "note"}                       no interval to compute: check the manual

Tested against real documents: tests/test_schedules.py.
"""

from __future__ import annotations

import json
import re
from collections import Counter

from fastapi import HTTPException, status

from . import bike_schedule
from .car_specs import repair

# ---------------------------------------------------------------------------
# Rules
# ---------------------------------------------------------------------------
RULE_TYPES = {"every", "points", "with", "monitor", "note"}


def check_rule(raw: str) -> None:
    """Reject a rule that isn't one of the shapes above (sent by a client)."""
    try:
        r = json.loads(raw)
    except ValueError:
        raise ValueError("Rule isn't valid JSON") from None
    if not isinstance(r, dict) or r.get("t") not in RULE_TYPES:
        raise ValueError("Unknown rule type")
    if r.get("u") not in (None, "mi", "km"):
        raise ValueError("Unknown distance unit")

    def num(v, hi):
        return v is None or (isinstance(v, (int, float)) and not isinstance(v, bool) and 0 < v <= hi)

    if r["t"] in ("every", "monitor"):
        if not all(num(r.get(k), hi) for k, hi in (("d", 2_000_000), ("m", 600), ("fd", 2_000_000), ("fm", 600))):
            raise ValueError("Rule numbers are out of range")
        if r["t"] == "every" and r.get("d") is None and r.get("m") is None:
            raise ValueError("Give a distance or a number of months")
    if r["t"] == "points":
        for k, hi in (("d", 2_000_000), ("m", 600)):
            v = r.get(k, [])
            if not isinstance(v, list) or len(v) > 100 or not all(num(x, hi) for x in v):
                raise ValueError("Rule points are out of range")
        if not r.get("d") and not r.get("m"):
            raise ValueError("Give at least one point")
        if not num(r.get("em"), 600):
            raise ValueError("Rule numbers are out of range")


# ---------------------------------------------------------------------------
# Words and patterns
# ---------------------------------------------------------------------------
WORDNUM = {"one": 1, "two": 2, "three": 3, "four": 4, "five": 5, "six": 6, "seven": 7, "eight": 8, "nine": 9,
           "ten": 10, "eleven": 11, "twelve": 12, "eighteen": 18, "twenty-four": 24}
ACTIONS = ("visually inspect", "replace", "change", "rotate", "inspect", "check", "clean", "lubricate", "adjust", "drain",
           "tighten", "add", "perform", "reset", "program", "road test", "flush", "refill", "fill")
ACTION_RE = re.compile(r"^(?:" + "|".join(a.replace(" ", r"\s+") for a in ACTIONS) + r")\b", re.I)
NUM = r"(\d{1,3}(?:,\d{3})+|\d+)"
UNIT = r"(miles|mi\b|kilometers|kilometres|km\b)"
# "Every 20000 miles", "Every 5,000 mi (8,000 km) or six months", "Every 10,000 km or 1 year", "Every 3 years"
EVERY_RE = re.compile(r"\bevery\s+" + NUM + r"\s*" + UNIT + r"(?:\s*\([^)]*\))?(?:\s*(?:or|/)\s*(\w+)\s+(months?|years?))?", re.I)
EVERY_TIME_RE = re.compile(r"\bevery\s+(\w+)\s+(months?|years?)(?:\s*(?:or|/)\s*" + NUM + r"\s*" + UNIT + r")?", re.I)
AT_RE = re.compile(r"\bat\s+" + NUM + r"\s*" + UNIT, re.I)
CHART_RE = re.compile(r"^(\d{1,3})\s+Months?\s+or\s+" + NUM + r"\s+(Miles|Kilometers|Kilometres|km)(?:\d)?\b", re.I)
HONDA_FT_RE = re.compile(r"\bat\s+" + NUM + r"\s*" + UNIT + r"\s+or\s+(\w+)\s+years?,?\s+thereafter\s+every\s+" + NUM + r"\s*" + UNIT
                         + r"\s+or\s+(\w+)\s+years?", re.I)
FIRST_RE = re.compile(r"initial\s+replacement\s+(?:is\s+)?at\s+(\w+)\s+(months?|years?)\s*(?:/|or)\s*" + NUM + r"\s*" + UNIT, re.I)
THEN_RE = re.compile(r"every\s+(\w+)\s+(months?|years?)\s*(?:/|or)\s*" + NUM + r"\s*" + UNIT, re.I)
CAP_RE = re.compile(r"(?:never|do\s+not)\s+exceed\s+(\w+)\s+(months?|years?)\s+or\s+" + NUM + r"\s*" + UNIT, re.I)
MESSAGE_RE = re.compile(r"(?:maintenance|message|reminder)[^.]{0,120}?approximately\s+" + NUM + r"\s*" + UNIT
                        + r"[^.]{0,80}?(?:reset)", re.I)

# Driving conditions a document can name (key, label, how it is recognised in the text).
CONDITIONS = [
    ("towing", "Towing a trailer or car-top carrier", re.compile(r"\btowing\b", re.I)),
    ("idling", "Extensive idling or low-speed driving", re.compile(r"\bidling\b", re.I)),
    ("dusty", "Dusty, sandy or dirt roads", re.compile(r"\b(?:dusty|dirt roads|sandy)\b", re.I)),
    ("offroad", "Off-road", re.compile(r"\boff-road\b", re.I)),
    ("short_trips", "Repeated short trips in freezing weather", re.compile(r"trips of less than", re.I)),
    ("e85", "Only E85 fuel", re.compile(r"\bE85\b")),
]
# A line that starts a condition's own list ("Driving on dirt roads or on dusty roads:", Ford's table headings).
CONDITION_HEAD = [
    ("towing", re.compile(r"^towing (?:a trailer|or)", re.I)),
    ("idling", re.compile(r"^extensive idling", re.I)),
    ("dusty", re.compile(r"^(?:driving on dirt roads|operating in dusty)", re.I)),
    ("offroad", re.compile(r"^off-road operation", re.I)),
    ("e85", re.compile(r"^exclusive use of e85", re.I)),
]

# The app service a line counts as, so history can be matched (checked in order).
TYPE_KEYS = [
    (r"engine oil and engine oil filter", "oil_change"), (r"engine oil filter|^replace oil filter$", "oil_filter"), (r"engine oil|oil and filter", "oil_change"), (r"oil filter", "oil_filter"),
    (r"cabin air filter|climate control air filter|in-cabin microfilter|passenger compartment air filter|dust and pollen filter|pollen filter", "cabin_filter"),
    (r"engine air filter|air cleaner|air filter", "air_filter"), (r"fuel filter", "fuel_filter"),
    (r"spark plug", "spark_plugs"), (r"coolant|engine cooling system", "coolant"), (r"brake fluid", "brake_fluid"),
    (r"transfer case", "transfer_case_fluid"), (r"transmission fluid|cvt fluid|transaxle (?:oil|fluid)", "transmission_fluid"),
    (r"axle fluid|differential (?:oil|fluid)", "differential_fluid"), (r"rotate tir|rotate tyr", "tire_rotation"),
    (r"drive belt", "serpentine_belt"), (r"valve clearance", "valve_adjustment"), (r"wiper", "wipers"),
    (r"smart key battery|key battery", "locks_keys"), (r"brake pads|front and rear brakes", "brake_pads"),
]
# Only real work counts as done from history; an inspection has no service of its own (except brakes).
COUNTS_FROM = {"replace", "change", "rotate", "drain", "flush", "refill", "adjust"}


def _n(s: str) -> int:
    return int(s.replace(",", ""))


def _months(word: str, unit: str) -> int | None:
    w = word.lower()
    v = WORDNUM.get(w) if not w.isdigit() else int(w)
    if v is None:
        return None
    return v * 12 if unit.lower().startswith("year") else v


def _unit(u: str) -> str:
    return "km" if u.lower().startswith("k") else "mi"


def _clean(s: str) -> str:
    s = s.replace("’", "'").replace("–", "-").replace("­", "").replace("\t", " ")
    s = re.sub(r"\s+", " ", s).strip()
    return s


def _join_lines(text: str) -> str:
    """Page text as one string: hyphenated line breaks joined ("Ser-\\nvice")."""
    text = re.sub(r"([a-z])-\s*\n\s*([a-z])", r"\1\2", text or "")
    return _clean(text.replace("\n", " "))


# ---------------------------------------------------------------------------
# Printed page numbers
# ---------------------------------------------------------------------------
def page_labels(pages: list[str], numbers: list[int] | None = None) -> list[str]:
    """The printed page number of each page when the document has a steady
    offset from the PDF page ("p. 538"), else "PDF p. 541"."""
    cands: list[set[int]] = []
    diffs: Counter = Counter()
    for i, t in enumerate(pages):
        lines = [x.strip() for x in (t or "").splitlines() if x.strip()]
        found = set()
        for line in lines[:3] + lines[-4:]:
            for m in (re.match(r"^(\d{1,4})(?!\d)", line), re.search(r"(?<![\d.,/-])(\d{1,4})$", line)):
                if m:
                    found.add(int(m.group(1)))
        cands.append(found)
        at = numbers[i] if numbers else i + 1
        for n in found:
            if 0 <= at - n <= 80:
                diffs[at - n] += 1
    off = None
    if diffs:
        d, c = diffs.most_common(1)[0]
        if c >= max(3, len(pages) // 10):
            off = d
    if numbers is None:
        numbers = list(range(1, len(pages) + 1))
    out = []
    for i in range(len(pages)):
        printed = numbers[i] - off if off is not None else None
        out.append(f"p. {printed}" if printed and printed in cands[i] else f"PDF p. {numbers[i]}")
    return out


# ---------------------------------------------------------------------------
# 1. What the document is
# ---------------------------------------------------------------------------
BOOKLET_TITLE = r"warranty\s+(?:and|&)\s+consumer\s+information(?:\s+manual)?"
TITLES = [
    (r"warranty\s+and\s+services?\s+guide", "maintenance_guide"),
    (r"limited\s+warranty\s+and\s+owner\s+assistance\s+information", "other"),
    (BOOKLET_TITLE, "other"),
    (r"features\s*&\s*functions\s+guide", "other"),
    (r"scheduled\s+maintenance\s+guide|maintenance\s+guide", "maintenance_guide"),
    (r"owner'?s\s+manual\s+supplement", "supplement"),
    (r"service\s+book(?:let)?", "service_book"),
    (r"owner'?s\s+manual|owners?\s+manual", "owners_manual"),
]
OTHER_BOOK_RE = re.compile(r"\b(?:check|see|consult|refer\s+to|read)\s+(?:the|your)\s+$", re.I)
SMALL = {"and", "or", "of", "the", "for", "to"}


def _printed_title(s: str) -> str:
    s = _clean(s)
    return " ".join(w.lower() if i and w.lower() in SMALL else w[:1].upper() + w[1:].lower()
                    for i, w in enumerate(s.split()))


def identify(pages: list[str], numbers: list[int] | None = None) -> dict:
    cover = _clean((pages[0] if pages else "").replace("’", "'"))
    cover_lines = [_clean(x) for x in (pages[0] if pages else "").splitlines() if x.strip()]
    title, doc_type = "", "other"
    early = [_clean(p) for k, p in enumerate(pages) if (numbers[k] if numbers else k + 1) <= 6]
    for scope in ([cover], early):
        for pat, kind in TITLES:
            if scope is early and pat == BOOKLET_TITLE:
                continue      # an owner's manual names its warranty booklet on its first pages
            for text in scope:
                # "Always check the Owner's Manual for ..." on a cover names another book.
                m = next((x for x in re.finditer(pat, text, re.I) if not OTHER_BOOK_RE.search(text[:x.start()])), None)
                if m:
                    title, doc_type = _printed_title(m.group(0)), kind
                    break
            if title:
                break
        if title:
            break
    # A line printed on most pages (Ford: "F-150 (TFC) Canada/United States of America, enUSA, Edition date: ...").
    common: Counter = Counter()
    for t in pages:
        for line in dict.fromkeys(x.strip() for x in (t or "").splitlines()):      # in the printed order: a tie always goes the same way
            if len(line) > 15:
                common[line] += 1
    running = ""
    digits = [(line, c) for line, c in common.most_common() if re.search(r"\d", line)]
    if digits:
        line, c = digits[0]
        if c >= max(5, len(pages) // 4):
            running = _clean(line)
    models, years, market, edition = "", "", "", ""
    for m in re.finditer(r"\b((?:19|20)\d\d)\s+([A-Z0-9][\w\- ]{0,30}?)\s+Owner'?s\s+Manual", cover):
        if not re.search(r"printing|edition|manual|printed", m.group(2), re.I):
            years, models = m.group(1), m.group(2).strip()
            break
    if not models:
        for i, line in enumerate(cover_lines[:-1]):
            if re.fullmatch(r"(?:19|20)\d\d", line):
                nxt = cover_lines[i + 1]
                if re.search(r"[A-Z]", nxt) and re.search(r"\d", nxt) and len(nxt) <= 40 and not re.match(r"\d{6,}", nxt):
                    years = line
                    models = ", ".join(x.strip() for x in re.split(r"\s{2,}", _raw_line(pages[0], nxt)) if x.strip())
                    break
    if not models and doc_type == "other":
        # "2014 Warranty and Consumer Information Manual"; "Forte Features & Functions Guide" at the foot of a page.
        m = re.search(r"\b((?:19|20)\d\d)\s+" + re.escape(title), cover, re.I)
        years = m.group(1) if m else years
        m = next((x for x in (re.match(r"^([A-Z][\w-]+(?: [A-Z][\w-]+)?) " + re.escape(title) + "$", _clean(line), re.I)
                              for t in pages for line in (t or "").splitlines()) if x and x.group(1).lower() not in ("this", "the", "your")), None)
        models = (_printed_title(m.group(1)) if m.group(1).isupper() else m.group(1)) if m else models
    if not models:
        m = re.match(r"^([A-Z0-9]+(?:_[A-Za-z0-9]+)*?)_OM_", (pages[0] or "").strip() if pages else "")
        if m:
            models = ", ".join(m.group(1).split("_"))
            if re.search(r"_\(U\)", pages[0][:120]):
                market = "U.S."
    if not models:
        # "BMW 5 SERIES SEDAN." on the cover; a file name such as "COROLLA_U".
        for line in cover_lines:
            m = re.match(r"^BMW\s+(.{2,40}?)\.?$", line)
            t = re.match(r"^([A-Z][A-Z0-9 -]{2,30})_U$", line)
            y = re.match(r"^((?:19|20)\d\d)\s+(?:NISSAN|INFINITI)\s+([A-Z0-9][A-Z0-9 -]{1,40})$", line)
            if y:      # "2026 NISSAN ROGUE PLUG-IN HYBRID"
                years, models = y.group(1), _printed_title(y.group(2))
                break
            if m and re.search(r"\d", m.group(1)):
                models = _printed_title(m.group(1))
                break
            if t:
                models, market = _printed_title(t.group(1)), "U.S."
                break
    if running:
        # GM: "Chevrolet Tahoe/Suburban Owner Manual (GMNA-Localizing-U.S./Canada/Mexico-17744848) - 2024".
        gm = re.match(r"^(\w+)\s+(.*?)\s*(?:Owner'?s?\s+Manual|Limited\s+Warranty\b.*?)\s+\((?:GMNA-Localizing-)?([^()]*?)(?:-\d+)?\)\s*-\s*((?:19|20)\d\d)$", running)
        if gm:
            models = models or ", ".join(x.strip() for x in gm.group(2).split("/") if x.strip())
            market, years = market or gm.group(3), years or gm.group(4)
        rm = re.match(r"^([A-Z0-9][\w\-]{1,20})\s*\(([^)]*)\)\s*([^,]+),", running)
        if rm:
            models = models or rm.group(1)
            market = market or rm.group(3).strip()
        em = re.search(r"Edition date:\s*([^,]+(?:,\s*\w+ Printing)?)", running)
        if em:
            edition = em.group(1).strip()
    pm = re.search(r"\bPrinted\s+(\d{1,2}/\d{2})\b", cover)
    if pm and not edition:
        edition = f"Printed {pm.group(1)}"
    if not title and re.search(r"_OM_", (pages[0] if pages else "")[:200]):
        title, doc_type = "Owner's Manual", "owners_manual"   # Toyota / Lexus manual code, e.g. "LC500_LC500h_OM_OM11533U_(U)"
    return {"title": title or "Document", "doc_type": doc_type, "models": models[:255], "years": years,
            "market": market[:128], "edition": edition[:128], "identity": " ".join([cover[:1500], running])}


def _raw_line(page: str, cleaned: str) -> str:
    for x in page.splitlines():
        if _clean(x) == cleaned:
            return x.strip()
    return cleaned


def _norm(s: str) -> str:
    return re.sub(r"[^a-z0-9]", "", (s or "").lower())


def fit_check(info: dict, year: int | None, model: str | None) -> tuple[str, list[dict]]:
    """Does the document name this vehicle?  ``mismatch`` only when the
    document names models or years and this vehicle isn't among them."""
    rows: list[dict] = []
    ident = _norm(info.get("identity", "") + " " + info.get("models", ""))
    verdict = "ok"
    if model:
        words = model.split()
        tries = [_norm(model), _norm(" ".join(words[:2]))] + ([_norm(words[0])] if words and (re.search(r"\d", words[0]) or len(words[0]) >= 4) else [])
        hit = any(t and t in ident for t in tries)
        named = bool(info.get("models"))
        # A book for a whole BMW series ("5 Series Sedan") is for the 530i, the 540i and the M550i.
        series = re.match(r"^(\d) Series\b", info.get("models", ""))
        sm = re.match(r"^M?(\d)\d\d", model)
        if series and sm:
            hit = series.group(1) == sm.group(1)
        rows.append({"field": "Model", "doc": info.get("models") or "Not printed", "car": model,
                     "ok": hit if named else None})
        if named and not hit:
            verdict = "mismatch"
        elif not named and not hit:
            verdict = "unknown"
    if year and info.get("years"):
        ok = str(year) in info["years"].split(",")
        rows.append({"field": "Year", "doc": info["years"], "car": str(year), "ok": ok})
        if not ok:
            verdict = "mismatch"
    if not model:
        verdict = "unknown"
    return verdict, rows


# ---------------------------------------------------------------------------
# 2. Does it hold the schedule, or name another document?
# ---------------------------------------------------------------------------
def find_reference(pages: list[str], labels: list[str], near: set[int] | None = None) -> dict | None:
    """The sentence that names another document for the schedule.  One that
    says so in its own words ("maintenance items and schedules, refer to")
    wins over one that only quotes a title ("refer to 'Scheduled Maintenance'")."""
    best = None
    for i, t in enumerate(pages):
        text = _join_lines(t).replace("“", '"').replace("”", '"')
        for s in re.split(r"(?<=[.!?])\s+", text):
            book = re.search(r"\bconsult\s+(?:the|your)\s+(Maintenance\s+Booklet)\b", s, re.I)   # BMW names it without the word "schedule"
            if book and len(s) <= 400:
                if best is None:
                    best = (0, {"page": labels[i], "quote": s.strip()[:400], "points_to": _printed_title(book.group(1))})
                continue
            if len(s) > 400 or not re.search(r"maintenance", s, re.I) or not re.search(r"schedule", s, re.I):
                continue
            if not re.search(r"refer to|available in|see (?:the|your)", s, re.I):
                continue
            if not re.search(r"guide|book|supplement", s, re.I):
                continue
            names = re.findall(r'"([^"]{3,60}?)[,.]?"', s)
            if names:
                to = " or ".join(n.strip() for n in names)
            else:
                m = re.search(r"(?:the|your)\s+((?:[a-z]+\s+){0,2}(?:service book|guide|booklet|supplement))", s, re.I)
                to = _printed_title(m.group(1)) if m else "Another document"
                to = to[:1].upper() + to[1:]
            if re.match(r"^\d", s):   # a page number and running heading glued to the sentence
                lead = re.search(r"\b(?:If|For|Refer|See|The|Your|This)\b", s)
                s = s[lead.start():] if lead else s
            bare = re.sub(r'"[^"]*"', "", s)
            score = int(bool(re.search(r"maintenance", bare, re.I) and re.search(r"schedule", bare, re.I)))
            score += 2 if near and i in near else 0   # beside the tables it introduces (Honda p. 610)
            if best is None or score > best[0]:
                best = (score, {"page": labels[i], "quote": s.strip()[:400], "points_to": to[:255]})
    return best[1] if best else None


# ---------------------------------------------------------------------------
# 3. Maintenance lines
# ---------------------------------------------------------------------------
def _applies(name: str) -> dict:
    a = {}
    if re.search(r"\(AWD\)", name):
        a["drivetrain"] = "awd"
    if re.search(r"four.wheel drive|\(4WD\)|equipped with 4WD|4X4", name, re.I):
        a["drivetrain"] = "4wd"
    if re.search(r"two.wheel drive|\(2WD\)", name, re.I):
        a["drivetrain"] = "2wd"
    if re.search(r"Hawaii and Puerto Rico only", name, re.I):
        a["region"] = "hawaii_pr"
    if re.search(r"same size front and rear tires", name, re.I):
        a["tires"] = "same_size"
    if re.search(r"\(Gasoline Engine\)", name, re.I):
        a["fuel"] = "gasoline"
    if re.search(r"\(Diesel Engine\)", name, re.I):
        a["fuel"] = "diesel"
    if re.search(r"if equipped with dipstick", name, re.I):
        a["dipstick"] = "yes"
    return a


def _action(name: str) -> str:
    m = ACTION_RE.match(name)
    if not m:
        return "other"
    w = re.sub(r"\s+", "_", m.group(0).lower())
    return {"visually_inspect": "inspect", "road_test": "test", "fill": "refill"}.get(w, w)


def _type_key(name: str, action: str) -> str | None:
    low = name.lower()
    if action not in COUNTS_FROM and not (action == "inspect" and re.search(r"brake pads|front and rear brakes", low)):
        return None
    if action == "replace" and "battery" in low and "key" not in low:
        return "battery"
    for pat, key in TYPE_KEYS:
        if re.search(pat, low):
            return key
    return None


def _item(name: str, rule: dict, page: str, quote: str, duty: str = "", confidence: str = "stated",
          applies: dict | None = None, notes: str = "") -> dict:
    name = _clean(name).rstrip(" .;:")
    name = re.sub(r"\s*\*\d$", "", name)
    action = _action(name)
    a = _applies(name)
    a.update(applies or {})
    if a:
        # What the line applies to is kept as its condition; the bracket that said so leaves the name.
        short = re.sub(r"\s*\((?:[^()]*?)(?:applies to|AWD|4WD|2WD|Four-wheel drive vehicles|Two-wheel drive vehicles|Gasoline Engine|Diesel Engine|Hawaii and Puerto Rico only|if equipped with dipstick)[^()]*\)",
                       "", name, flags=re.I).strip(" .;:")
        name = re.sub(r",?\s*if equipped with 4WD", "", short, flags=re.I) or name
    return {"name": name[:255], "action": action, "rule": rule, "duty": duty,
            "applies": ";".join(f"{k}={v}" for k, v in sorted(a.items())), "page": page,
            "quote": _clean(quote)[:300], "confidence": confidence, "type_key": _type_key(name, action), "notes": notes}


def _rule_from_points(pts: list[tuple[int, int]], unit: str) -> dict:
    pts = sorted(set(pts), key=lambda p: (p[1], p[0]))
    ds = [p[1] for p in pts]
    ms = [p[0] for p in pts]
    if len(pts) >= 2:
        dd = {b - a for a, b in zip(ds, ds[1:])}
        dm = {b - a for a, b in zip(ms, ms[1:])}
        if len(dd) == 1 and len(dm) == 1:
            step, mstep = dd.pop(), dm.pop()
            r = {"t": "every", "d": step, "m": mstep, "u": unit}
            if ds[0] != step or ms[0] != mstep:
                r.update(fd=ds[0], fm=ms[0])
            return r
    if len(pts) == 1 and False:
        pass
    return {"t": "points", "d": ds, "m": ms, "u": unit}


def read_charts(pages: list[str], labels: list[str]) -> list[dict]:
    """Lexus / Toyota guides: one checklist per "N Months or N Miles" point.
    In the PDF text a chart's heading comes after its lines, so the lines
    before a heading belong to it (and lines after the last one on a page)."""
    found: dict[tuple, dict] = {}
    order: list[tuple] = []
    unit = "mi"

    def add(name: str, duty: str, point: tuple[int, int], page: str, quote: str, notes: str = ""):
        key = (_norm(name), duty)
        if key not in found:
            found[key] = {"name": name, "duty": duty, "points": [], "page": page, "quote": quote, "notes": notes}
            order.append(key)
        found[key]["points"].append(point)

    any_chart = False
    special_note = ""
    for i, t in enumerate(pages):
        lines = [x.rstrip() for x in (t or "").splitlines()]
        heads = [(n, CHART_RE.match(x.strip())) for n, x in enumerate(lines)]
        heads = [(n, m) for n, m in heads if m]
        # A heading repeated further down the page is a running header: the later one is the chart's.
        heads = [(n, m) for k, (n, m) in enumerate(heads)
                 if not any(m2.group(1, 2) == m.group(1, 2) for _, m2 in heads[k + 1:])]
        if not heads:
            continue
        any_chart = True
        unit = _unit(heads[0][1].group(3))
        start = 0
        # Most guides print a chart's heading after its lines; some (2015 RC 350) print it first.
        first_box = next((n for n, x in enumerate(lines) if x.strip().startswith("❑")), len(lines))
        heading_first = heads[0][0] < first_box
        for h, (n, m) in enumerate(heads):
            if heading_first:
                seg = lines[n + 1:heads[h + 1][0] if h + 1 < len(heads) else len(lines)]
            else:
                seg = lines[start:n]
                if h == len(heads) - 1:
                    # The second column of a one-chart page comes after the heading: it is the normal list again.
                    seg = lines[start:n] + ["__RESET__"] + lines[n + 1:]
            point = (int(m.group(1)), _n(m.group(2)))
            heading = _clean(lines[n])
            duty, prefix, cur = "", "", None
            items: list[list] = []
            for raw in seg:
                s = _clean(raw)
                if not s:
                    continue
                if s == "__RESET__":
                    duty, cur = "", None
                    continue
                if s.startswith("❑"):
                    body = _clean(s.lstrip("❑ "))
                    if re.match(r"inspect the following:?$", body, re.I):
                        prefix, cur = "Inspect", None
                        continue
                    prefix = ""
                    cur = [body, duty]
                    items.append(cur)
                    continue
                if s.startswith("__"):
                    # An "Inspect the following" sub-list never belongs to a special-condition block: when one
                    # follows that block's heading, the text has moved on to the chart's second column.
                    duty = ""
                    body = _clean(s.lstrip("_ "))
                    cur = [f"{prefix or 'Inspect'} {body[:1].lower() + body[1:]}", ""]
                    items.append(cur)
                    continue
                cond = next((k for k, rx in CONDITION_HEAD if rx.match(s)), None)
                if cond and s.endswith(":"):
                    duty, cur = cond, None
                    continue
                if re.match(r"^(note:|if you drive|perform these|special operating|date:|\d+ this service|\d+$)", s, re.I):
                    cur = None
                    continue
                if cur is not None and (raw.startswith(" ") or re.match(r"^[a-z(]", s)):
                    cur[0] = _clean(cur[0] + " " + s)
                    continue
                cur = None
            marks = _footnote_texts(seg)
            for name, d in items:
                mk = re.search(r"(?<=[a-z)])(\d)$", name)
                note = marks.get(mk.group(1), "") if mk else ""
                name = name[:mk.start()] if mk else name
                add(name, d, point, labels[i], f"{heading}: {name}", notes=note)
            text = _join_lines("\n".join(seg))
            note = re.search(r"Note: (If 0W-20 oil was not used[^.]*|If you drive primarily[^.]*)\.", text)
            if note and re.search(r"replace the engine oil", note.group(1), re.I):
                if not special_note or "0W-20" in note.group(0):
                    special_note = note.group(0)
            start = n + 1
    if not any_chart:
        return []
    out = []
    for key in order:
        f = found[key]
        out.append(_item(f["name"], _rule_from_points(f["points"], unit), f["page"], f["quote"], duty=f["duty"],
                         notes=f["notes"]))
    if special_note:
        # "If you drive primarily under any of the conditions noted, you should replace the engine oil
        # and oil filter every six months or 5,000 miles" (Lexus p. 44); the charts repeat it as a note.
        for i, t in enumerate(pages):
            j = _join_lines(t)
            m = re.search(r"replace the engine oil and oil filter every (\w+) (months?|years?) or " + NUM + r"\s*" + UNIT, j, re.I)
            if m:
                start = j.rfind(". ", 0, m.start())
                end = j.find(".", m.end())
                quote = j[start + 2 if start >= 0 else 0:end + 1 if end >= 0 else None]
                out.append(_item("Replace engine oil and oil filter", {"t": "every", "d": _n(m.group(3)),
                                 "m": _months(m.group(1), m.group(2)), "u": _unit(m.group(4))}, labels[i], quote,
                                 duty="special", notes=special_note if "0W-20" in special_note else ""))
                break
    return out


def _footnote_texts(lines: list[str]) -> dict[str, str]:
    """Footnotes printed as a number on its own line (or at the start of one) and their sentence."""
    out: dict[str, str] = {}
    clean = [_clean(x) for x in lines]
    for k, x in enumerate(clean):
        m = re.fullmatch(r"(\d)\s*(.*)", x)
        if not m:
            continue
        text = m.group(2) or (clean[k + 1] if k + 1 < len(clean) else "")
        if re.match(r"(Required under|After initial)", text):
            out[m.group(1)] = text.split(".")[0] + "."
    return out


def read_lines(pages: list[str], labels: list[str], region: list[int]) -> list[dict]:
    """Owner's manual tables and lists (Ford, Honda): a line that starts with
    an operation, with its interval on the same line (stated) or paired from
    the lines around it (review)."""
    out: list[dict] = []
    market = ""
    for i in region:
        lines = [_clean(x) for x in (pages[i] or "").splitlines()]
        heads = [x for x in lines if re.fullmatch(r"(?:[A-Z][\w,\- ]{2,60} )?(?:country )?models", x) and len(x) <= 60]
        page_market = heads[-1] if heads else market
        market = page_market
        duty = ""
        with_oil = False
        blocks: list[list[str]] = []
        prev = ""
        for x in lines:
            if re.match(r"^\*?\d+:", prev) and not re.match(r"^\*?\d+:", x):
                prev = x
                continue
            prev = x
            s = re.sub(r"^\(\s*[\d,]+\s*(?:km|kilometers)\s*\)\s*", "", x)
            s = re.sub(r"^\*+(?=\S)", "", s)
            if not s:
                continue
            if re.match(r"^at every oil change interval", s, re.I):
                with_oil = True
                continue
            if re.match(r"^other maintenance items", s, re.I) or re.match(r"^(\*+|\d)$", s):
                if re.match(r"^other maintenance", s, re.I):
                    with_oil = False
                blocks.append(["__BREAK__"])
                continue
            cond = next((k for k, rx in CONDITION_HEAD if rx.match(s)), None)
            if cond:
                duty, with_oil = cond, False
                blocks.append([f"__DUTY__{cond}"])
                continue
            if re.match(r"^(severe|turbo|non turbo)\b", s, re.I) and blocks and (
                    not blocks[-1][0].startswith("__") or blocks[-1][0].startswith("__VARIANT__")):
                base = blocks[-1][1] if blocks[-1][0].startswith("__VARIANT__") else blocks[-1][0]
                blocks.append([f"__VARIANT__{s}", base])
                continue

            ck = re.match(r"^Check every (\w+)?\s*(months?)$", s)
            if ck:
                blocks.append([f"__CHECK__{_months(ck.group(1) or 'one', 'month')}"])
                continue
            if blocks and blocks[-1][0].startswith("__CHECK__"):
                if re.match(r"^[A-Z]", s) and len(s) < 120 and not ACTION_RE.match(s) and s.endswith("."):
                    blocks.append([f"Check {s[:1].lower()}{s[1:]}", "__CHECKED__" + blocks[-1][0][9:]])
                    blocks.append(blocks[-2])
                    continue
                blocks.append(["__BREAK__"])
            if (ACTION_RE.match(s) and s[:1].isupper() and not re.match(r"^inspect frequently", s, re.I)
                    and not re.search(r"these maintenance items|the services shown|the following|extra maintenance", s, re.I)
                    and not re.match(r"^reset\b", s, re.I)):
                blocks.append([s, f"__OIL__{int(with_oil)}"])
                continue
            if blocks and not blocks[-1][0].startswith("__"):
                blocks[-1].append(s)
        duty = ""
        last_rule = None
        prev_item = None
        for b in blocks:
            head = b[0]
            if head == "__BREAK__":
                last_rule = None
                continue
            if head.startswith("__DUTY__"):
                duty, last_rule = head[8:], None
                continue
            if head.startswith("__CHECK__"):
                continue
            if len(b) > 1 and b[1].startswith("__CHECKED__"):
                it = _item(head, {"t": "every", "m": int(b[1][11:])}, labels[i], head, duty=duty, applies=(
                    {"market": _slug(market)} if market else {}))
                it["_foot"] = ""
                out.append(it)
                continue
            variant = None
            if head.startswith("__VARIANT__"):
                variant, head = head[11:], b[1]
                body_text = variant
                with_oil = False
            else:
                with_oil = b[1] == "__OIL__1"
                body_text = " ".join([head] + [y for y in b[2:]])
            name = head
            if not variant:
                for y in b[2:]:
                    if re.match(r"^[a-z(]", y) and not re.match(r"^(?:or|as required)\b", y):
                        keep = re.search(r"\b[A-Z]-$", name)
                        name = (name if keep else re.sub(r"-$", "", name)) + ("" if name.endswith("-") else " ") + y
                    else:
                        break
                body_text = " ".join([name] + b[2 + sum(1 for _ in _cont(b[2:])):])
            name = re.split(r"\.(?=[A-Z*\d])|\s+as indicated by the information", name)[0]
            # The operation ends where its interval or duty label starts.
            cut = re.search(r"(?:\.|\s)(?=(?:\d)?(?:Every|At)\s+[\d,]+|\s*(?:Non Turbo|Turbo|Normal|Severe|Iridium)\b|\s*•)", name)
            if cut:
                name = name[:cut.start() + 1]
            name = re.sub(r"\s+\d$", "", name.rstrip(" ."))
            foot = re.search(r"(?:\.\s*|\s)(\d)$", head) or re.search(r"\.?(\d)(?=At|Every)", body_text)
            applies: dict = {}
            if market:
                applies["market"] = _slug(market)
            text = body_text if variant else body_text[len(name):] if body_text.startswith(name) else body_text
            if variant:
                if re.match(r"^non turbo", variant, re.I) or re.search(r"\bNon Turbo\b", head):
                    applies["turbo"] = "no"
                if re.match(r"^turbo", variant, re.I):
                    applies["turbo"] = "yes"
                if re.match(r"^severe", variant, re.I) and re.search(r"\bNon Turbo\b", head) and prev_item:
                    applies.update(dict(kv.split("=") for kv in prev_item["applies"].split(";") if kv))
            elif re.search(r"\bNon Turbo\b", head):
                applies["turbo"] = "no"
            d = "severe" if (variant and re.match(r"^severe", variant, re.I)) else duty
            rule, conf = _rule_from_text(text)
            if rule is None and re.search(r"as indicated by the information display", body_text, re.I):
                rule, conf = {"t": "monitor"}, "stated"
            if with_oil and not variant:
                rule, conf = {"t": "with", "a": "oil"}, "stated"
                if re.search(r"engine oil", name, re.I):
                    rule = {"t": "monitor", "u": "mi"}
            if rule is None and re.search(r"inspect frequently|as required", text, re.I):
                rule, conf = {"t": "note"}, "stated"
            if rule is None and re.search(r"•", text):
                rule, conf = {"t": "note"}, "review"
            if rule is None and re.search(r"when indicator comes on", text, re.I):
                rule, conf = {"t": "monitor"}, "stated"
            if rule is None:
                if last_rule is not None:
                    rule, conf = dict(last_rule), "review"
                else:
                    rule, conf = {"t": "note"}, "review"
            else:
                last_rule = rule
            if rule.get("t") == "monitor":
                m = re.search(r"when indicator comes on or (\w+) years?", text, re.I)
                if m:
                    rule["m"] = _months(m.group(1), "year")
            it = _item(name, rule, labels[i], " ".join(b[:1] + b[2:]) if not variant else f"{head} — {variant}",
                       duty=d, confidence=conf, applies=applies)
            it["_foot"] = foot.group(1) if foot else ""
            out.append(it)
            if not variant:
                prev_item = it
    return out


# GM: "Every 36 000 km (22,500 mi)" / "Every Five Years" on a line of its own, then the jobs due as bullets.
HEADED_RE = re.compile(r"^(.*?)\s*\bEvery\s+(?:([\d ]{4,9})\s*km\s*\(([\d,]{4,8})\s*mi\)|(\w+)\s+(years?|months?))$", re.I)


def read_headed(pages: list[str], labels: list[str]) -> tuple[list[dict], list[int]]:
    """Maintenance printed as an interval heading with bulleted jobs under it.  Only when at least three such headings are found."""
    heads = 0
    out: list[dict] = []
    region: list[int] = []
    duty, rule, page, quote = "", None, "", ""
    jobs: list[list] = []        # [text, rule, duty, page, heading]
    open_ = False
    common = Counter(line for t in pages for line in {_clean(x) for x in (t or "").splitlines()} if len(line) > 15)
    for i, t in enumerate(pages):
        lines = [_clean(x) for x in (t or "").splitlines()]
        lines = [x for x in lines if x and common[x] < max(3, len(pages) // 4)]
        k = 0
        while k < len(lines):
            line = lines[k]
            if re.search(r"\bevery$", line, re.I) and k + 1 < len(lines) and re.match(r"^\d", lines[k + 1]):
                line, k = f"{line} {lines[k + 1]}", k + 1
            k += 1
            if re.match(r"^(?:.*[-–—]\s*)?normal service$", line, re.I):
                duty, open_ = "", False
                continue
            if re.match(r"^(?:.*[-–—]\s*)?severe service$", line, re.I):
                duty, open_ = "severe", False
                continue
            if re.match(r"^owner checks and services$", line, re.I):
                duty, open_ = "", False
                continue
            m = None if line.startswith("•") else HEADED_RE.match(line)
            if m:
                if m.group(3):
                    rule = {"t": "every", "d": _n(m.group(3)), "u": "mi"}
                elif _months(m.group(4), m.group(5)):
                    rule = {"t": "every", "m": _months(m.group(4), m.group(5))}
                else:
                    continue
                heads += 1
                open_, page, quote = True, labels[i], line
                if i not in region:
                    region.append(i)
                if re.match(r"^tire rotation\b", m.group(1), re.I):
                    jobs.append(["Rotate tires.", rule, duty, page, quote])
                continue
            if not open_:
                continue
            words = re.findall(r"[A-Za-z-]{4,}", line)
            if (not line.startswith("•") and words and not re.search(r"[.,;:]", line) and len(line) < 60 and len(line.split()) > 1
                    and all(w[:1].isupper() for w in words) and jobs and jobs[-1][0].endswith(".")):
                open_ = False      # the next heading: its bullets aren't due at this interval
                continue
            if line.startswith("•"):
                jobs.append([line.lstrip("• "), rule, duty, labels[i], quote])
            elif jobs and jobs[-1][4] == quote and not (len(line) < 60 and re.match(r"^.{0,40}\b\d{1,3}$", line) and line.istitle()):
                jobs[-1][0] += " " + line
    if heads < 3:
        return [], []
    for text, rule, duty, page, quote in jobs:
        rule = dict(rule)
        shown = re.match(r"^When the .{3,60}? message displays, the (.+?) should be (replaced|changed)\b", text, re.I)
        oil = re.search(r"\bchange engine oil and filter\b", text, re.I)
        first = re.split(r"\.(?:\s|$)", text)[0]
        notes = ""
        if shown:
            name = ("Replace " if shown.group(2).lower() == "replaced" else "Change ") + shown.group(1)
            rule = {"t": "monitor"}
        elif oil:
            name = "Change engine oil and filter"
            once = re.search(r"at least once a year", text, re.I)
            rule = {"t": "monitor", "d": rule.get("d"), "u": "mi", **({"m": 12} if once else {})}
            notes = first + "."
        elif ACTION_RE.match(first):
            name = first
            also = re.search(r"\bOr every (\w+) (months?|years?), whichever\b", text, re.I)
            if also and _months(also.group(1), also.group(2)):
                rule["m"] = _months(also.group(1), also.group(2))
        else:
            continue
        rule = {k: v for k, v in rule.items() if v is not None}
        out.append(_item(re.sub(r"\s+every \w+ years?$", "", name, flags=re.I), rule, page, f"{quote}: {text}", duty=duty, notes=notes))
    return out, region


# Nissan: "7,500 miles/(12,000 km)/" "6 months" heads the jobs due then, split into "Standard maintenance" and what
# "Severe use maintenance" adds, each as "Inspections:" and "Essential:" bullets (which come out of the PDF as "z").
POINT_RE = re.compile(r"^([\d,]{4,7})\s+miles/\s*\([\d,]+\s*km\)\s*/\s*(\d{1,3})\s+months$", re.I)


def read_points(pages: list[str], labels: list[str]) -> tuple[list[dict], list[int]]:
    """Maintenance printed as one list of jobs per mileage.  Only when at least three such headings are found."""
    region: list[int] = []
    heads: list[dict] = []       # {"at": (months, miles), "jobs": [[name, duty, page, heading, marks]], "notes": {mark: text}}
    duty, kind, cur, note = "", "", None, ""
    for i, t in enumerate(pages):
        lines = [x for x in (_clean(x) for x in (t or "").splitlines()) if x]
        cur, note = None, ""
        k = 0
        while k < len(lines):
            line = lines[k]
            k += 1
            m = POINT_RE.match(line)
            if not m and k < len(lines) and re.match(r"^[\d,]{4,7}\s+miles/", line, re.I):
                m = POINT_RE.match(f"{line} {lines[k]}")
                k += 1 if m else 0
            if m:
                heads.append({"at": (int(m.group(2)), _n(m.group(1))), "jobs": [], "notes": {}, "title": f"{m.group(1)} miles / {m.group(2)} months"})
                duty, kind, cur, note = "", "", None, ""
                if i not in region:
                    region.append(i)
                continue
            if not heads or i > region[-1] + 1:
                continue
            h = heads[-1]
            if re.match(r"^(?:standard|severe use) maintenance:?$", line, re.I):
                duty, kind, cur, note = "severe" if line.lower().startswith("severe") else "", "", None, ""
            elif re.match(r"^(?:inspections|essential):$", line, re.I):
                kind, cur, note = line.rstrip(":").lower(), None, ""
            elif kind and re.match(r"^(?:z|•)\s+\S", line):
                cur, note = [line[1:].strip(), duty, labels[i], kind], ""
                h["jobs"].append(cur)
                if i not in region:
                    region.append(i)
            elif re.match(r"^\(\d\)\s", line):
                cur, note = None, line[1]
                h["notes"][note] = line[3:].strip()
            elif re.match(r"^\*\s", line) or re.match(r"^(?:note|additional information)\b", line, re.I):
                cur, note = None, ""
            elif note:
                h["notes"][note] += " " + line
            elif cur and len(cur[0]) < 80:
                cur[0] = (cur[0][:-1] if re.search(r"[a-z]-$", cur[0]) else cur[0] + " ") + line
    if len(heads) < 3:
        return [], []
    found: dict[tuple[str, str], dict] = {}
    for h in heads:
        for text, duty, page, kind in h["jobs"]:
            marks = re.findall(r"\((\d)\)", text)
            name = _clean(re.sub(r"\s*\(\d\)|\*", "", text))
            if re.match(r"^tire rotation$", name, re.I):
                name = "Rotate tires"
            elif kind == "inspections" and not ACTION_RE.match(name):
                name = f"Inspect {name}"
            name = re.sub(r"\b(In-cabin|Front|Rear|Brake|Steering|Axle|Drive|Emergency|Fuel|Exhaust|Coolant|High|Evaporative|Intake|Air)\b", lambda w: w.group(0).lower(), name)
            f = found.setdefault((_norm(name), duty), {"name": name, "page": page, "quote": f"{h['title']}: {name}", "points": [], "note": ""})
            f["points"].append(h["at"])
            f["note"] = f["note"] or " ".join(h["notes"].get(x, "") for x in marks).strip()
    out: list[dict] = []
    for (key, duty), f in found.items():
        points = f["points"]
        if duty and (key, "") in found:
            # The severe list only adds to the standard one, so a job on both is due at the points of both.
            points = points + found[(key, "")]["points"]
            if set(points) == set(found[(key, "")]["points"]):
                continue
        rule = _rule_from_points(points, "mi")
        note = f["note"]
        ms = sorted({p[0] for p in points})
        ds = sorted({p[1] for p in points})
        then = re.search(r"After first replacement, replace every ([\d,]+) miles \([\d,]+ km\) or (\d+) months", note, re.I)
        if then:
            rule = {"t": "every", "d": _n(then.group(1)), "m": int(then.group(2)), "u": "mi", "fd": ds[0], "fm": ms[0]}
        elif re.search(r"\bbased on mileage only\b", note, re.I):
            rule = {"t": "every", "d": ds[0], "u": "mi"}
        elif re.search(r"\bbased on the number of months\b", note, re.I) and len(ms) >= 2:
            step = min(b - a for a, b in zip(ms, ms[1:]))
            rule = {"t": "every", "m": step, **({"fm": ms[0]} if ms[0] != step else {})}
        out.append(_item(f["name"], rule, f["page"], f["quote"], duty=duty, notes=note))
    for i in range(region[-1], min(region[-1] + 2, len(pages))):
        m = re.search(r"\bReplace the ([\w ]{3,50}?) every ([\d,]+)\s*miles\s*\([\d,]+\s*km\) or (\d+)\s+months\.", _join_lines(pages[i]), re.I)
        if m:
            out.append(_item(f"Replace {m.group(1)[:1].lower()}{m.group(1)[1:]}", {"t": "every", "d": _n(m.group(2)), "m": int(m.group(3)), "u": "mi"}, labels[i], m.group(0)))
            break
    before = [i for i in range(max(0, region[0] - 2), region[0]) if re.search(r"severe operating conditions", _join_lines(pages[i]), re.I)]
    return out, before + region


# Kia and Hyundai: "7,500 miles (12,000 km) or 6 months" heads the jobs due then, one box each.  A job can print its own
# interval, one for each engine ("Replace engine oil and filter - MPI/GDI Engine : Every 7,500 miles or 12 months - Turbo GDI
# Engine : At first, replace at 3,000 miles or 6 months, after that, every 5,000 miles or 6 months").  A list that runs into the
# next column or page ends with "(Continued)", and so does the place it goes on from.
LIST_RE = re.compile(r"^([\d,]{4,7})\s*(miles|km)\s*\([\d,]+\s*(?:km|miles)\)\s*or\s*(\d{1,3})\s+months$", re.I)
_PAIR = NUM + r"\s*" + UNIT + r"(?:\s*\([^)]*\))?\s*(?:or|/)\s*(\d{1,3})\s*months?"
OWN_FIRST_RE = re.compile(r"\bfirst\b[^\d]{0,60}" + _PAIR + r"\.?,?\s*after(?:\s+that)?,?\s*every\s+" + _PAIR, re.I)
OWN_EVERY_RE = re.compile(r"\bevery\s+" + _PAIR, re.I)
ENGINE_WORD_RE = re.compile(r"\b(?:T-?GDI|GDI|MPI|turbo|engine|hybrid|diesel|gasoline|V6|V8|\d\.\d\s?L?)\b", re.I)
TURBO_RE = re.compile(r"\bturbo|\bT-?GDI\b", re.I)
JOB_BOX_RE = re.compile(r"^[❑❒❏□☐•]\s*(?=[A-Za-z])")
SEVERE_PAGE_RE = re.compile(r"\bsevere\s+(?:usage|driving)\s+conditions?\b", re.I)
SEVERE_ROW_RE = re.compile(r"\s([RI])\s+((?i:more\s+frequently|every\s+[\d,]+\s*(?:miles|km)(?:\s*\([^)]*\))?(?:\s*or\s*\d+\s*months)?))\s+([A-Z](?:\s*,\s*[A-Z])*)(?![A-Za-z])")
SEVERE_EVERY_RE = re.compile(r"every\s+" + NUM + r"\s*" + UNIT + r"(?:\s*\([^)]*\))?(?:\s*or\s*(\d+)\s*months)?", re.I)
CONDITION_LINE_RE = re.compile(r"^([A-Z])\s?[-:]\s?(\S.*)$")


def _whole(note: str) -> str:
    """A long footnote's first whole sentences."""
    return note if len(note) <= 300 else note[:max(note.rfind(". ", 0, 300) + 1, 0)] or note[:300]


def _own_rule(text: str) -> dict | None:
    """The interval a job prints for itself."""
    m = OWN_FIRST_RE.search(text)
    if m:
        r = {"t": "every", "d": _n(m.group(4)), "m": int(m.group(6)), "u": _unit(m.group(5))}
        if (_n(m.group(1)), int(m.group(3))) != (r["d"], r["m"]):
            r.update(fd=_n(m.group(1)), fm=int(m.group(3)))
        return r
    m = OWN_EVERY_RE.search(text)
    return {"t": "every", "d": _n(m.group(1)), "m": int(m.group(3)), "u": _unit(m.group(2))} if m else None


class _Jobs:
    """The jobs of a list or chart, each with the points it is due at or the interval it prints."""

    def __init__(self) -> None:
        self.found: dict[tuple[str, str], dict] = {}

    def add(self, name: str, engine: str, points: list[tuple[int, int]], rule: dict | None, page: str, quote: str, note: str) -> None:
        if re.search(r"\(if equipped\)|\*\*", name, re.I):
            note = f"{note} If equipped.".strip()
        name = _clean(re.sub(r"\s*\((?:if equipped|for [^)]*)\)|\*+", "", name, flags=re.I)).rstrip(" .,;")
        f = self.found.setdefault((_norm(name), engine), {"name": name, "engine": engine, "points": [], "rule": None, "page": page, "quote": quote, "note": note})
        f["points"] += points
        f["rule"] = f["rule"] or rule

    def items(self, unit: str, severe: list[dict]) -> list[dict]:
        out = []
        turbo = {k for k, engine in self.found if TURBO_RE.search(engine)}

        def one(f: dict, rule: dict, duty: str = "", page: str = "", quote: str = "", notes: str = "") -> dict:
            name, applies = f["name"], {}
            if TURBO_RE.search(f["engine"]):
                applies["turbo"] = "yes"
            elif f["engine"] and _norm(name) in turbo:
                applies["turbo"] = "no"
            elif f["engine"]:
                name = f"{name} ({f['engine']})"
            return _item(name, rule, page or f["page"], quote or f["quote"], duty=duty, applies=applies, notes=notes or f["note"])

        # The same job for two engines that count as one here ("MPI/GDI" with its own interval, "GDI" at one point of it).
        merged: dict[tuple[str, str], dict] = {}
        for (key, engine), f in self.found.items():
            side = ("no" if not TURBO_RE.search(engine) else "yes") if engine and key in turbo else engine
            have = merged.get((key, side))
            if have:
                have["points"] += f["points"]
                have["rule"] = have["rule"] or f["rule"]
            else:
                merged[(key, side)] = f
        for f in merged.values():
            f["rule"] = f["rule"] or _points_rule(f["points"], unit)
            out.append(one(f, f["rule"]))
        for s in severe:
            like = [f for (key, _), f in merged.items() if key.startswith(_norm(s["name"]))]
            if s["engine"]:
                like = [f for f in like if bool(TURBO_RE.search(f["engine"])) == bool(TURBO_RE.search(s["engine"]))]
            if s["rule"]:
                f = {**like[0]} if like else {"name": s["name"], "engine": s["engine"]}
                out.append(one(f, s["rule"], "severe", s["page"], s["quote"], s["note"]))
                continue
            # "More frequently": the everyday interval stays, with what the book says about it.
            for f in like or [{"name": s["name"], "engine": s["engine"]}]:
                out.append(one(f, f.get("rule") or {"t": "note"}, "severe", s["page"], s["quote"], s["note"]))
        return out


def _points_rule(points: list[tuple[int, int]], unit: str) -> dict:
    """(months, distance) points as a rule; months are 0 when the chart gives none."""
    if any(p[0] for p in points):
        return _rule_from_points(points, unit)
    ds = sorted({p[1] for p in points})
    steps = {b - a for a, b in zip([0, *ds], ds, strict=False)}
    return {"t": "every", "d": ds[0], "u": unit} if len(ds) > 1 and len(steps) == 1 else {"t": "points", "d": ds, "m": [], "u": unit}


def _severe_table(pages: list[str], labels: list[str], near: range, none_due: list[str]) -> tuple[list[dict], list[int]]:
    """"ENGINE OIL AND FILTER (Turbo GDI)  R  EVERY 3,000 MILES (5,000 KM) OR 3 MONTHS  A, B, C": what severe use changes."""
    rows: list[tuple] = []
    used: list[int] = []
    letters: dict[str, str] = {}
    for i in near:
        if i >= len(pages) or not SEVERE_PAGE_RE.search(_clean(pages[i])):
            continue
        cur = ""
        for line in (_clean(x) for x in pages[i].splitlines()):
            m = CONDITION_LINE_RE.match(line)
            if m:
                cur = m.group(1)
                letters[cur] = m.group(2)
            elif re.match(r"^maintenance\s+item\b", line, re.I) or not line:
                cur = ""
            elif cur:
                letters[cur] = letters[cur][:-1] + line if re.search(r"[a-z]-$", letters[cur]) else f"{letters[cur]} {line}"
        text = _join_lines(pages[i])
        at = 0
        for m in SEVERE_ROW_RE.finditer(text):
            name = re.split(r"\bcondition\s|\(continued\)", text[at:m.start()], flags=re.I)[-1].strip()
            at = m.end()
            if 3 <= len(name) <= 120:
                rows.append((name, m, i))
                if i not in used:
                    used.append(i)
    out = []
    for name, m, i in rows:
        engine = next((x.group(1) for x in re.finditer(r"\s*\(([^)]*)\)", name) if ENGINE_WORD_RE.search(x.group(1))), "")
        name = re.sub(r"\s*\([^)]*\)", "", name)
        if name.isupper():
            name = name.lower()
        e = SEVERE_EVERY_RE.match(m.group(2))
        rule = {"t": "every", "d": _n(e.group(1)), "u": _unit(e.group(2)), **({"m": int(e.group(3))} if e.group(3) else {})} if e else None
        which = re.findall(r"[A-Z]", m.group(3))
        said = "; ".join(letters[x] for x in which if x in letters)
        when = f"Severe use {', '.join(which)}" + (f": {said}." if said and len(said) <= 160 else f" (listed on {labels[used[-1]]}).")
        note = when if rule else f"More often than this in severe use; the manual gives no interval. {when}"
        if any(_norm(name) == _norm(x) for x in none_due):
            note += " In normal use: no check or service required."
        verb = "Replace" if m.group(1) == "R" else "Inspect"
        out.append({"name": f"{verb} {name[:1].lower()}{name[1:]}", "engine": engine, "rule": rule, "page": labels[i],
                    "quote": f"{name}: {m.group(0).strip()}", "note": note})
    return out, used


def read_lists(pages: list[str], labels: list[str]) -> tuple[list[dict], list[int]]:
    """Maintenance printed as one list of boxed jobs per "N miles (N km) or N months".  Only when at least three such headings are found."""
    heads: set[int] = set()
    region: list[int] = []
    raw: list[dict] = []          # {"text", "at": (months, distance), "page", "title"}
    notes: dict[str, str] = {}
    none_due: list[str] = []
    unit = "mi"
    cur: dict | None = None       # the list being read
    waiting: dict | None = None   # a list that said "(Continued)" and hasn't gone on yet
    for i, t in enumerate(pages):
        lines = [x for x in (_clean(x) for x in (t or "").splitlines()) if x]
        starts = any(LIST_RE.match(x) for x in lines)
        if not starts and not (region and i <= region[-1] + 1 and waiting):
            cur = None
            if not re.search(r"\bmaintenance schedule\b", " ".join(lines[:6]), re.I):
                continue
        job: dict | None = None
        note = ""
        for line in lines:
            m = LIST_RE.match(line)
            if m:
                cur, job, note = {"at": (int(m.group(3)), _n(m.group(1))), "title": line}, None, ""
                unit = _unit(m.group(2))
                heads.add(_n(m.group(1)))
                if i not in region:
                    region.append(i)
            elif re.match(r"^\(continued\)$", line, re.I):
                if waiting:
                    cur, waiting = waiting, None
                else:
                    waiting = cur
                job, note = None, ""
                if i not in region:
                    region.append(i)
            elif re.match(r"^no check,? no service required", line, re.I):
                cur, job, note = {"at": None}, None, ""
            elif re.match(r"^\*\s?(\d)\s?[:.]", line):
                job, note = None, re.sub(r"\D", "", line[:3])
                notes[note] = re.sub(r"^\*\s?\d\s?[:.]\s*", "", line)
            elif JOB_BOX_RE.match(line):
                note, job = "", None
                body = JOB_BOX_RE.sub("", line)
                if cur and cur["at"] is None:
                    none_due.append(re.sub(r"\s*\([^)]*\)", "", body))
                elif cur:
                    job = {"text": body, "at": cur["at"], "title": cur["title"], "page": labels[i]}
                    raw.append(job)
            elif re.match(r"^[❈※]", line) or re.search(r"\bmaintenance schedule\b", line, re.I):
                job, note = None, ""
            elif job and len(job["text"]) < 600:
                job["text"] = job["text"][:-1] + line if re.search(r"[a-z]-$", job["text"]) else f"{job['text']} {line}"
            elif note and len(notes[note]) < 900:
                notes[note] = notes[note][:-1] + line if re.search(r"[a-z]-$", notes[note]) else f"{notes[note]} {line}"
    if len(heads) < 3:
        return [], []
    jobs = _Jobs()
    for j in raw:
        marks = re.findall(r"\*\s?(\d)", j["text"])
        parts = re.split(r"\s+-\s+", _clean(re.sub(r"\*\s?\d", " ", j["text"])))
        name = re.sub(r"\s*\((?:every|first)\b.*$", "", parts[0], flags=re.I)
        engines = [p for p in parts[1:] if ENGINE_WORD_RE.search(p)]
        if len(engines) != len(parts) - 1:
            name, engines = re.sub(r"\s*\((?:every|first)\b.*$", "", " - ".join(parts), flags=re.I), []
        note = " ".join(_whole(notes[x]) for x in marks if x in notes)
        quote = f"{j['title']}: {j['text']}"
        for p in engines or [""]:
            engine = re.sub(r"\s+engines?$", "", re.split(r"\s*[:(]", p)[0].strip(), flags=re.I)
            jobs.add(name, engine, [j["at"]], _own_rule(p or parts[0]), j["page"], quote, note)
    severe, more = _severe_table(pages, labels, range(region[0], region[-1] + 4), none_due)
    before = [i for i in range(max(0, region[0] - 2), region[0]) if re.search(r"maintenance\s+(?:under|schedule|service)", _join_lines(pages[i]), re.I)]
    return jobs.items(unit, severe), before + region + [i for i in more if i not in region]


# A chart of letters: "15,000 miles A B C D" on each row, and what each letter stands for ("D Replace — Climate control air filter**").
LETTER_ROW_RE = re.compile(r"^([\d,]{4,7})\s*(miles|km)((?:\s+[A-Z])+)$", re.I)
LETTER_JOB_RE = re.compile(r"^(?:([A-Z])\s+)?(Inspect|Replace|Perform|Check|Clean|Lubricate|Adjust|Change|Rotate)\s?\*?\s*(?:[-—]\s*(.*))?$")
GLUED_MARK_RE = re.compile(r"(?<=[a-z)*])(\d(?:,\d)*)(?=[\s,;)(]|$)")


def read_letters(pages: list[str], labels: list[str]) -> tuple[list[dict], list[int]]:
    """Maintenance printed as a chart with letters for the jobs.  Only when at least four rows and what their letters mean are found."""
    for i, t in enumerate(pages):
        lines = [x for x in (_clean(x) for x in (t or "").splitlines()) if x]
        rows = [m for m in map(LETTER_ROW_RE.match, lines) if m]
        if len(rows) < 4:
            continue
        due: dict[str, list[tuple[int, int]]] = {}
        for m in rows:
            for letter in m.group(3).split():
                due.setdefault(letter, []).append((0, _n(m.group(1))))
        unit = _unit(rows[0].group(2))
        legend: list[list[str]] = []      # [letter, verb, text]
        notes: dict[str, str] = {}
        extra: list[dict] = []
        letter, open_, note = "", False, ""
        for line in lines:
            m = LETTER_JOB_RE.match(line)
            if m and (m.group(1) or letter):
                letter = m.group(1) or letter
                legend.append([letter, m.group(2), m.group(3) or ""])
                open_, note = True, ""
                continue
            n = re.match(r"^(\d)\s+(\S.*)$", line)
            monthly = re.match(r"^((?:check|inspect)\s.{3,60}?)\s+once\s+a\s+month\b", line, re.I)
            if LETTER_ROW_RE.match(line) or line.startswith("* ") or line.startswith("** "):
                letter, open_, note = "", False, ""
            elif monthly:
                extra.append(_item(monthly.group(1), {"t": "every", "m": 1}, labels[i], line))
                letter, open_, note = "", False, ""
            elif n and not open_ or n and n.group(1) == "1":
                letter, open_, note = "", False, n.group(1)
                notes[note] = n.group(2)
            elif open_:
                legend[-1][2] = f"{legend[-1][2]} {re.sub(r'^[-—]\s*', '', line)}".strip()
            elif note and not (notes[note].endswith(".") and re.match(r"^(?:See|Warranty|Call|©)", line)):
                notes[note] += " " + line
        if not set(due) & {x[0] for x in legend}:
            continue
        jobs = _Jobs()
        for letter, verb, text in legend:
            if letter not in due:
                continue
            rule = _own_rule(text)
            body = re.sub(r"\s*\((?:first|every)\b.*$", "", text, flags=re.I)
            engine = ""
            m = re.search(r"\s*\(([^)]*)\)([\d,]*)$", body)
            if m and ENGINE_WORD_RE.search(m.group(1)):
                engine, body = m.group(1), body[:m.start()] + ("*" + m.group(2) if m.group(2) else "")
            pieces = []
            for piece in re.split(r"\s*;\s*", body):
                small = re.split(r",\s+", piece)
                pieces += small if len(small) >= 4 else [piece]
            for piece in pieces:
                marks = list(dict.fromkeys(",".join(GLUED_MARK_RE.findall(piece)).split(",")))
                plain = GLUED_MARK_RE.sub("", piece).strip()
                if not plain.strip("*"):
                    continue
                name = plain[:1].upper() + plain[1:] if ACTION_RE.match(plain) else f"{verb} {plain[:1].lower()}{plain[1:]}"
                quote = f"{letter} {verb} - {text}"
                said = [_whole(notes[x]) for x in marks if x in notes]
                # A note can give another engine its own interval: "1.6L TGDI - At first replace engine oil ... every 5,000 miles".
                other = [(x.split(" - ")[0], _own_rule(x), x) for x in said if ENGINE_WORD_RE.search(x.split(" - ")[0][:20]) and _own_rule(x)]
                said = [x for x in said if x not in [o[2] for o in other]]
                jobs.add(name, engine, due[letter], rule, labels[i], quote, " ".join(said))
                for label, own, whole in other:
                    jobs.add(name, label, [], own, labels[i], whole, "")
        items = jobs.items(unit, []) + extra
        if len(items) >= 3:
            return items, [i]
    return [], []


def _cont(lines: list[str]):
    for y in lines:
        if re.match(r"^[a-z(]", y) and not re.match(r"^(?:or|as required)\b", y):
            yield y
        else:
            return


def _slug(s: str) -> str:
    return re.sub(r"[^a-z0-9]+", "_", s.lower()).strip("_")[:40]


def _rule_from_text(text: str) -> tuple[dict | None, str]:
    m = HONDA_FT_RE.search(text)
    if m:
        u = _unit(m.group(2))
        return {"t": "every", "d": _n(m.group(4)), "m": _months(m.group(6), "year"), "u": u,
                "fd": _n(m.group(1)), "fm": _months(m.group(3), "year")}, "stated"
    m = EVERY_RE.search(text)
    if m:
        r = {"t": "every", "d": _n(m.group(1)), "u": _unit(m.group(2))}
        if m.group(3):
            mo = _months(m.group(3), m.group(4))
            if mo:
                r["m"] = mo
        return r, "stated"
    m = EVERY_TIME_RE.search(text)
    if m and _months(m.group(1), m.group(2)):
        r = {"t": "every", "m": _months(m.group(1), m.group(2))}
        if m.group(3):
            r.update(d=_n(m.group(3)), u=_unit(m.group(4)))
        return r, "stated"
    m = AT_RE.search(text)
    if m:
        return {"t": "points", "d": [_n(m.group(1))], "m": [], "u": _unit(m.group(2))}, "stated"
    return None, "review"


def schedule_region(pages: list[str], numbers: list[int] | None = None) -> list[int]:
    """The pages that hold the maintenance tables: most interval phrases and
    operation lines, plus their neighbours."""
    score = []
    for t in pages:
        txt = t or ""
        n = len(EVERY_RE.findall(txt)) + len(EVERY_TIME_RE.findall(txt)) + len(AT_RE.findall(txt))
        acts = sum(1 for x in txt.splitlines() if ACTION_RE.match(_clean(x)))
        score.append(n if (n >= 1 and acts >= 2 and re.search(r"maintenance", txt, re.I)) else 0)
    if not any(score):
        return []
    best = max(range(len(pages)), key=lambda i: score[i])
    region = {best}
    for step in (-1, 1):
        j, gap = best, 0
        while 0 <= j + step < len(pages) and gap <= 1:
            if numbers and abs(numbers[j + step] - numbers[j]) != 1:
                break
            j += step
            if score[j] or re.search(r"at every oil change interval|special operating conditions|maintenance schedule",
                                      pages[j] or "", re.I):
                region.add(j)
                gap = 0
            else:
                gap += 1
    return sorted(region)


def _first_then(pages: list[str], labels: list[str], items: list[dict]) -> None:
    """'Initial replacement at six years or 100000 miles, then every three
    years or 50000 miles' — applied to the line it explains (a footnote
    number, or the heading above the sentence)."""
    for i, t in enumerate(pages):
        joined = _join_lines(t)
        for m in FIRST_RE.finditer(joined):
            tail = joined[m.end():m.end() + 220]
            n = THEN_RE.search(tail)
            if not n:
                continue
            fm, fd = _months(m.group(1), m.group(2)), _n(m.group(3))
            mm, dd = _months(n.group(1), n.group(2)), _n(n.group(3))
            rule = {"t": "every", "d": dd, "m": mm, "u": _unit(m.group(4)), "fd": fd, "fm": fm}
            before = joined[:m.start()]
            foot = re.search(r"(\d)\s*$", before)
            heading = None
            lines = [_clean(x) for x in (t or "").splitlines()]
            for k, line in enumerate(lines):
                if re.search(r"initial\s+replacement", line, re.I):
                    for back in range(k - 1, max(-1, k - 45), -1):
                        if re.fullmatch(r"(?:[A-Z][a-z']+)(?: [A-Z][a-z']+){0,3}", lines[back]) and len(lines[back]) < 40:
                            heading = lines[back]
                            break
                    break
            quote = _clean(joined[m.start():m.end() + n.end()])
            for it in items:
                if it["duty"] or it["action"] not in ("replace", "change", "drain", "flush"):
                    continue
                hit = (foot and it.get("_foot") == foot.group(1)) or (
                    heading and heading.split()[-1].lower() in it["name"].lower())
                if hit:
                    it["rule"], it["confidence"] = dict(rule), "stated"
                    it["notes"] = (it["notes"] + " " if it["notes"] else "") + f"{quote} ({labels[i]})"


def _footnotes(pages: list[str], region: list[int], items: list[dict]) -> None:
    """Ford footnote 3: 'After initial inspection, inspect every other oil change until replaced.'"""
    for i in region:
        joined = _join_lines(pages[i])
        for m in re.finditer(r"(?:^|\s)(\d)\s+(After initial inspection[^.]*\.)", joined):
            for it in items:
                if it.get("_foot") == m.group(1):
                    it["notes"] = (it["notes"] + " " if it["notes"] else "") + m.group(2)


def _monitor_caps(pages: list[str], region: list[int], items: list[dict]) -> None:
    for i in region:
        m = CAP_RE.search(_join_lines(pages[i]))
        if m:
            for it in items:
                if it["rule"].get("t") == "monitor" and "d" not in it["rule"] and "m" not in it["rule"]:
                    it["rule"].update(d=_n(m.group(3)), m=_months(m.group(1), m.group(2)), u=_unit(m.group(4)))
            return


def _message(pages: list[str], labels: list[str]) -> list[dict]:
    """Lexus / Toyota manuals: 'The message is shown approximately 4500 miles
    (7200 km) after the message has been reset.'"""
    for i, t in enumerate(pages):
        m = MESSAGE_RE.search(_join_lines(t))
        if m:
            s = _join_lines(t)
            start = s.rfind(". ", 0, m.start()) + 2 if s.rfind(". ", 0, m.start()) >= 0 else 0
            end = s.find(".", m.end())
            quote = s[start:end + 1 if end >= 0 else None]
            it = _item("Maintenance message", {"t": "monitor", "d": _n(m.group(1)), "u": _unit(m.group(2))},
                       labels[i], quote)
            it["action"] = "other"
            return [it]
    return []


# The least lines a table read from its layout must have to be a schedule.
LAYOUT_LINES = 5


def read_layout(grids: dict[int, dict], labels: list[str], kind: str) -> tuple[list[dict], list[int]]:
    """The lines of the maintenance tables drawn as grids of dots, letters or symbols (bike_schedule.py, D187)."""
    jobs, region = bike_schedule.read_grids(grids)
    if sum(1 for j in jobs if j["rule"]["t"] != "note") < LAYOUT_LINES:
        return [], []
    out = []
    for j in jobs:
        it = _item(j["name"], j["rule"], labels[j["page"]], j["quote"], confidence="stated" if j["sure"] else "review", notes=j["notes"])
        verb = j["verb"].lower()
        it["action"] = {"renew": "replace", "service": "other"}.get(verb, verb)
        if kind == "motorcycle":
            it["type_key"] = bike_schedule.type_key(it["name"], verb)
        out.append(it)
    return out, region


def read_document(pages: list[str], numbers: list[int] | None = None, grids: dict[int, dict] | None = None, kind: str = "car") -> dict:
    """Everything the reader found, for the server to store and the owner to review.
    ``numbers``: the PDF page number of each page when only some pages are given (tests).
    ``grids``: the layout of the pages that hold a table, by index in ``pages`` (pdf_worker.page_grid).  A motorcycle's
    schedule is read from it first; any other vehicle's only when the text gives none."""
    pages = repair([p or "" for p in pages])
    labels = page_labels(pages, numbers)
    info = identify(pages, numbers)
    drawn, drawn_region = read_layout(grids, labels, kind) if grids and kind == "motorcycle" else ([], [])
    items = drawn or read_charts(pages, labels)
    region: list[int] = drawn_region
    headed, headed_region = ([], []) if items else read_headed(pages, labels)
    if not items and not headed:
        for reader in (read_points, read_lists, read_letters):
            headed, headed_region = reader(pages, labels)
            if headed:
                break
    if headed:
        items, region = headed, headed_region
    elif not items:
        region = schedule_region(pages, numbers)
        items = read_lines(pages, labels, region)
        _first_then(pages, labels, items)
        _footnotes(pages, region, items)
        _monitor_caps(pages, region, items)
    elif not drawn:
        _first_then(pages, labels, items)
    nums = numbers or list(range(1, len(pages) + 1))
    near_nums = {nums[p] + d for p in region for d in (-1, 0, 1)}
    ref = find_reference(pages, labels, {k for k in range(len(pages)) if nums[k] in near_nums})
    stated = [it for it in items if it["rule"]["t"] in ("every", "points", "monitor", "with")]
    if len(stated) < 3 and grids and not drawn:
        drawn, drawn_region = read_layout(grids, labels, kind)
        if drawn:
            items = stated = drawn
            region = drawn_region
    if drawn:
        state, ref = "included", None
    elif len(stated) >= 3:
        state = "partial" if ref else "included"
    else:
        state = "points_elsewhere" if ref else "none_found"
        items = [] if ref else items
    items += _message(pages, labels) if state in ("points_elsewhere", "none_found") else []
    if state in ("included", "partial"):
        first = items[0]["page"] if items else ""
        heading = ""
        for p in (region or range(len(pages))):
            txt = _join_lines(pages[p])
            m = re.search(r"(?:scheduled maintenance|maintenance schedule|normal maintenance intervals|[\d]+ Months or [\d,]+ Miles)",
                          txt, re.I)
            if m and labels[p] == first or (m and not heading):
                heading = m.group(0)
                if labels[p] == first:
                    break
        state_page = first
        state_quote = f"Maintenance intervals listed from {first}" + (f" ({heading})" if heading else "")
        if ref and state == "partial":
            state_quote = ref["quote"]
            state_page = ref["page"]
    elif ref:
        state_page, state_quote = ref["page"], ref["quote"]
    else:
        state_page, state_quote = "", ""
    # Driving conditions the maintenance pages name.
    region_text = " ".join(_join_lines(pages[p]) for p in (region or _chart_pages(pages)))
    conds = [k for k, _, rx in CONDITIONS if rx.search(region_text)]
    if any(it["duty"] == "severe" for it in items):
        conds.append("severe")
    used = {kv[7:] for it in items for kv in it["applies"].split(";") if kv.startswith("market=")}
    markets = []
    for p in region:
        for x in (pages[p] or "").splitlines():
            x = _clean(x)
            if (re.fullmatch(r"(?:[A-Z][\w,\- ]{2,60} )?(?:country )?models", x) and len(x) <= 60 and x not in markets
                    and _slug(x) in used):
                markets.append(x)
    for n, it in enumerate(items):
        it.pop("_foot", None)
        it["sort"] = n
    return {**{k: v for k, v in info.items() if k != "identity"}, "identity": info["identity"], "pages": len(pages),
            "state": state, "state_page": state_page, "state_quote": state_quote[:400],
            "points_to": (ref or {}).get("points_to", ""), "conditions": ",".join(conds), "markets": "\n".join(markets),
            "items": items}


def _chart_pages(pages: list[str]) -> list[int]:
    return [i for i, t in enumerate(pages) if any(CHART_RE.match(x.strip()) for x in (t or "").splitlines())
            or re.search(r"special operating conditions", t or "", re.I)]


def require_pages(pages: list[str]) -> None:
    if not any((p or "").strip() for p in pages):
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "No text could be read from that document.")
