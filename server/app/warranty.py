"""
warranty.py — read the coverages out of a warranty booklet (issue #117).

A booklet (or the warranty pages of an owner's manual) names each coverage
and its term: "Powertrain Limited Warranty ... 5 years or 60,000 miles,
whichever comes first", "Corrosion ... 5 years, unlimited miles",
"10-year/100,000-mile Powertrain".  This finds, for each kind of coverage,
the first place it is printed with a term, and returns the term as data
with the page and the line it came from.  The owner checks every row
before it is saved.

IDENTICAL rules on Android (domain/WarrantyReader.kt); both are checked
against catalog/warranty_tests.json ("read" cases).
"""

from __future__ import annotations

import re

from .car_specs import repair

# Coverage kinds, most specific first: the first that matches a line names it.
KINDS: list[tuple[str, str, str]] = [
    ("noise", "Noise control", r"noise\s+(?:emissions?|control)"),
    ("emissions_performance", "Emissions: performance", r"emissions?\s+(?:control\s+)?(?:system\s+)?performance"),
    ("emissions_california", "Emissions: California", r"california\s+emissions?"),
    ("emissions_major", "Emissions: major components", r"emissions?\s+(?:select|specified\s+major|major)\s+components?|specified\s+major\s+components?"),
    ("emissions", "Emissions: defects", r"emissions?"),
    ("hybrid", "Hybrid or EV battery", r"hybrid|high[\s-]voltage|ev\s+battery|electric\s+vehicle\s+(?:battery|components?)"),
    ("restraints", "Seat belts and airbags", r"seat\s*belts?|air\s*bags?|restraint"),
    ("corrosion_surface", "Corrosion (surface rust)", r"surface\s+(?:corrosion|rust)|\bagainst\s+rust\b"),
    ("corrosion", "Corrosion (rust-through)", r"corrosion|perforation|rusts?[\s-]through"),
    ("powertrain", "Powertrain", r"power\s*train|drive\s*train"),
    ("accessories", "Accessories", r"accessor(?:y|ies)"),
    ("parts", "Replacement parts", r"replacement\s+parts?|genuine\s+parts?"),
    ("audio", "Audio and navigation", r"audio|navigation"),
    ("tires", "Tires", r"\btires?\b"),
    ("roadside", "Roadside assistance", r"roadside"),
    ("basic", "Basic (bumper to bumper)", r"bumper[\s-]to[\s-]bumper|basic|new\s+vehicle\s+limited|comprehensive|limited\s+warranty\s+coverage|(?:complete|entire)\s+vehicle\s+is\s+covered"
     r"|\b(?:motorcycles?|scooter|motorcycle\s+limited)\b[^.]{0,60}\bwarrant|\bwarrant\w*\b[^.]{0,60}\b(?:motorcycles?|scooter)\b|unlimited[\s-]mileage\s+warranty"),
]
_KIND_RE = [(k, n, re.compile(p, re.I)) for k, n, p in KINDS]

WORDS = {"one": 1, "two": 2, "three": 3, "four": 4, "five": 5, "six": 6, "seven": 7, "eight": 8, "nine": 9, "ten": 10,
         "eleven": 11, "twelve": 12, "fifteen": 15, "twenty": 20}
_N = r"(\d{1,3}|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|fifteen|twenty)"
_TIME = _N + r"[\s-]*(years?|yrs?\.?|months?|mos?\.?)"
_DIST = r"(\d{1,3}(?:,\d{3})+|\d{4,7})[\s-]*(miles?|mi\b|kilometers?|kilometres?|km\b)"
_UNLIMITED = r"(?:unlimited|any|regardless[\s-]+of)[\s-]+(?:miles?|mileage|kilometers?|kilometres?|km|distance)|no\s+(?:mileage|distance)\s+limit"
# "3 years or 36,000 miles", "36 months/36,000 miles", "5 years, unlimited miles"
_TIME_FIRST = re.compile(_TIME + r"(?:[^.\n]{0,40}?(?:" + _DIST + r"|(" + _UNLIMITED + r")))?", re.I)
# "100,000-mile/10-year", "60,000 miles or 5 years"
_DIST_FIRST = re.compile(_DIST + r"[^.\n]{0,25}?" + _TIME, re.I)


def _num(s: str) -> int:
    s = s.lower()
    return WORDS[s] if s in WORDS else int(s)


def _months(n: str, unit: str) -> int:
    return _num(n) * (1 if unit.lower().startswith("mo") else 12)


def _dist(n: str, unit: str) -> tuple[int, str]:
    return int(n.replace(",", "")), "km" if unit.lower().startswith("k") else "mi"


_NUMBER_WORD = r"(?:(?:twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety)(?:[\s-][a-z]+)?|eighteen|" + "|".join(WORDS) + ")"
_TWICE = re.compile(r"\b(\d{1,3})\s*\(\s*" + _NUMBER_WORD + r"\s*\)|\b" + _NUMBER_WORD + r"\s*\(\s*(\d{1,3})\s*\)", re.I)


def _once(line: str) -> str:
    """"5 (five) years" and "five (5) years" -> "5 years"."""
    return _TWICE.sub(lambda m: m.group(1) or m.group(2), line)


def _term(line: str) -> dict | None:
    """The first term printed on a line: {months, distance, unit} (distance None = unlimited)."""
    best = None
    m = _DIST_FIRST.search(line)
    if m:
        d, u = _dist(m.group(1), m.group(2))
        best = (m.start(), {"months": _months(m.group(3), m.group(4)), "distance": d, "unit": u})
    m = _TIME_FIRST.search(line)
    if m and (best is None or m.start() < best[0]):
        months = _months(m.group(1), m.group(2))
        if m.group(3):
            d, u = _dist(m.group(3), m.group(4))
            best = (m.start(), {"months": months, "distance": d, "unit": u})
        elif m.group(5):
            best = (m.start(), {"months": months, "distance": None, "unit": ""})
        elif best is None:
            best = (m.start(), {"months": months, "distance": None, "unit": "", "time_only": True})
    if best is None:
        return None
    t = best[1]
    # A bare "2 years" with no distance and no "unlimited" is too loose to be a coverage term
    # unless the line says it's a warranty or coverage.
    if t.pop("time_only", False) and not re.search(r"warrant|coverage|covered", line, re.I):
        return None
    if not 1 <= t["months"] <= 600:
        return None
    return t


def _kind(text: str) -> tuple[str, str] | None:
    for k, n, rx in _KIND_RE:
        if rx.search(text):
            return k, n
    return None


def _lines(page: str) -> list[str]:
    return [_once(" ".join(ln.split())) for ln in (page or "").splitlines() if ln.strip()]


# A maintenance schedule says "warranty" in passing, next to "67,500 miles / 54 months".
_SCHEDULE_PAGE = re.compile(r"maintenance\s+(?:and\s+)?(?:schedules?|intervals?|chart)", re.I)
_ABOUT = re.compile(r"warrant(?:y|ies|s|ed)\b|\bcoverages?\b", re.I)


def _booklet(pages: list[str]) -> bool:
    """Whether the document is about its warranty: a good part of its pages mention it.  In an owner's manual only the
    pages that mention a warranty are read, so "120,000 miles or 8 years" for coolant is never taken for one."""
    read = [p for p in pages if (p or "").strip()]
    return 4 * sum(1 for p in read if _ABOUT.search(p)) >= len(read)


# The heading a coverage is under: "Powertrain Component Coverage", "Restraint System Warranty".
_HEADING_RE = re.compile(r"^[A-Z][^.:;,•]{3,60}\b(?:Coverages?|Warranty|Warranties)$"
                         r"|^[A-Z][^.:;,•]{0,40}\b[Ww]arranty\s+(?:on|for)\s+[^.:;,•]{3,60}$")
_CALIFORNIA_RE = re.compile(r"^California\s+Emissions?\b", re.I)
_FEDERAL_RE = re.compile(r"^Federal\s+Emissions?\b", re.I)
_ROADSIDE_RE = re.compile(r"\broadside\s+assistance\s+is\s+provided\s+for\s+the\s+duration\s+of\s+the\s+([^.]{3,60}?)\s+warranty\b", re.I)
_HEADING_LINES = 30
_GENERAL = re.compile(r"warrant|\bcovered\b", re.I)
_PART_ONLY = re.compile(r"batter(?:y|ies)|paint|chrome|repairs?\b|rental", re.I)


def _start(text: str) -> int:
    return min([m.start() for rx in (_TIME_FIRST, _DIST_FIRST) if (m := rx.search(text))] or [len(text)])


def find_warranty(pages: list[str]) -> list[dict]:
    """Each coverage found: {key, name, months, distance, unit, page, quote}, in the order printed."""
    found: dict[str, dict] = {}
    general: dict | None = None         # "The warranty period is 36 months": the whole vehicle, when nothing else says so
    california = False
    pages = repair(pages)
    booklet = _booklet(pages)
    for p, page in enumerate(pages, start=1):
        lines = _lines(page)
        about = booklet or bool(_ABOUT.search(page or "") and not _SCHEDULE_PAGE.search(page or ""))
        for i, line in enumerate(lines):
            if _CALIFORNIA_RE.match(line) or _FEDERAL_RE.match(line):
                california = bool(_CALIFORNIA_RE.match(line))
            if not re.search(r"warrant|coverage|covered|years?|months?|\d$", line, re.I):
                continue
            # A term can go on to the next line: "... for 5 years or" / "60,000 miles, whichever comes first".
            both = line if re.search(r"[.:]$", line) or i + 1 >= len(lines) else f"{line} {lines[i + 1]}"
            text = both if _start(both) < len(line) else line
            term = _term(text)
            if term is None:
                continue
            quote = line if _term(line) == term else both
            # The coverage is named on the line itself, before the term, or in a heading just above it.
            kind = _kind(text[:_start(text)]) or _kind(line) or _kind(quote)
            j = i - 1
            while kind is None and j >= 0 and j >= i - 3:
                kind = _kind(lines[j])
                j -= 1
            j = i - 1
            while kind is None and j >= 0 and j >= i - _HEADING_LINES:
                if _HEADING_RE.match(lines[j]):
                    kind = _kind(lines[j])
                    break
                j -= 1
            if kind and kind[0] == "emissions" and california:
                kind = ("emissions_california", "Emissions: California")
                old = found.get(kind[0])
                if old and term["months"] > old["months"]:
                    kind = ("emissions_california_long", "Emissions: California, high-cost parts")
            if kind and kind[0] == "emissions" and i and re.search(r"\bnoise$", lines[i - 1], re.I):
                kind = ("noise", "Noise control")          # "applicable noise / emission standards for one year or 3,730 miles"
            if kind is None and general is None and about and _GENERAL.search(text) and not _PART_ONLY.search(text):
                general = {"key": "basic", "name": "Basic (bumper to bumper)", **term, "page": str(p), "quote": quote[:300]}
            if kind is None or kind[0] in found or not (about or kind[0] == "noise"):
                continue
            found[kind[0]] = {"key": kind[0], "name": kind[1], **term, "page": str(p), "quote": quote[:300]}
        m = _ROADSIDE_RE.search(" ".join(lines))
        like = _kind(m.group(1)) if m else None
        if like and like[0] in found and "roadside" not in found:
            same = found[like[0]]
            found["roadside"] = {"key": "roadside", "name": "Roadside assistance", "months": same["months"], "distance": same["distance"],
                                 "unit": same["unit"], "page": str(p), "quote": m.group(0)[:300]}
    if general and "basic" not in found:
        found["basic"] = general
    return list(found.values())


# "• Motorcycle Limited Warranty" in a list, and the page that sends the owner to a separate booklet.
_NAMED = re.compile(r"[•●▪■◆]\s*((?:[A-Z][\w-]*\s+){1,9}Warranty)\b")
_BOOKLET_RE = re.compile(r"warrant(?:y|ies)\s+(?:policy\s+|information\s+)?booklet", re.I)


def named_only(pages: list[str]) -> dict:
    """Warranties a book lists by name while their length is in a separate booklet (D187): {names, page}.
    Empty when it doesn't send the owner to one."""
    names: list[str] = []
    first = 0
    for p, page in enumerate(repair(pages), start=1):
        text = " ".join(re.sub(r"(\w)-\s*\n\s*([a-z])", r"\1\2", page or "").split())
        if not _BOOKLET_RE.search(text):
            continue
        here = [n for n in (" ".join(m.group(1).split()) for m in _NAMED.finditer(text)) if n not in names]
        if not first or (here and not names):
            first = p
        names += here
    return {"names": names[:12], "page": str(first) if first else ""}
