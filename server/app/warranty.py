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

# Coverage kinds, most specific first: the first that matches a line names it.
KINDS: list[tuple[str, str, str]] = [
    ("emissions_performance", "Emissions: performance", r"emissions?\s+(?:control\s+)?(?:system\s+)?performance"),
    ("emissions_california", "Emissions: California", r"california\s+emissions?"),
    ("emissions", "Emissions: defects", r"emissions?"),
    ("hybrid", "Hybrid or EV battery", r"hybrid|high[\s-]voltage|ev\s+battery|electric\s+vehicle\s+(?:battery|components?)"),
    ("restraints", "Seat belts and airbags", r"seat\s*belts?|air\s*bags?|restraint"),
    ("corrosion", "Corrosion (rust-through)", r"corrosion|perforation|rust[\s-]through"),
    ("powertrain", "Powertrain", r"power\s*train|drive\s*train"),
    ("accessories", "Accessories", r"accessor(?:y|ies)"),
    ("parts", "Replacement parts", r"replacement\s+parts?|genuine\s+parts?"),
    ("audio", "Audio and navigation", r"audio|navigation"),
    ("tires", "Tires", r"\btires?\b"),
    ("roadside", "Roadside assistance", r"roadside"),
    ("basic", "Basic (bumper to bumper)", r"bumper[\s-]to[\s-]bumper|basic|new\s+vehicle\s+limited|comprehensive|limited\s+warranty\s+coverage"),
]
_KIND_RE = [(k, n, re.compile(p, re.I)) for k, n, p in KINDS]

WORDS = {"one": 1, "two": 2, "three": 3, "four": 4, "five": 5, "six": 6, "seven": 7, "eight": 8, "nine": 9, "ten": 10,
         "eleven": 11, "twelve": 12, "fifteen": 15, "twenty": 20}
_N = r"(\d{1,3}|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|fifteen|twenty)"
_TIME = _N + r"[\s-]*(years?|yrs?\.?|months?|mos?\.?)"
_DIST = r"(\d{1,3}(?:,\d{3})+|\d{4,7})[\s-]*(miles?|mi\b|kilometers?|kilometres?|km\b)"
_UNLIMITED = r"(?:unlimited|any|regardless[\s-]+of)[\s-]+(?:miles?|mileage|kilometers?|kilometres?|km|distance)"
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
    return [" ".join(ln.split()) for ln in (page or "").splitlines() if ln.strip()]


def find_warranty(pages: list[str]) -> list[dict]:
    """Each coverage found: {key, name, months, distance, unit, page, quote}, in the order printed."""
    found: dict[str, dict] = {}
    for p, page in enumerate(pages, start=1):
        lines = _lines(page)
        for i, line in enumerate(lines):
            if not re.search(r"warrant|coverage|covered|years?|months?", line, re.I):
                continue
            term = _term(line)
            if term is None:
                continue
            # The coverage is named on the line itself, before the term, or in a heading just above it.
            cut = min([m.start() for rx in (_TIME_FIRST, _DIST_FIRST) if (m := rx.search(line))] or [len(line)])
            kind = _kind(line[:cut]) or _kind(line)
            j = i - 1
            while kind is None and j >= 0 and j >= i - 3:
                kind = _kind(lines[j])
                j -= 1
            if kind is None or kind[0] in found:
                continue
            found[kind[0]] = {"key": kind[0], "name": kind[1], **term, "page": str(p), "quote": line[:300]}
    return list(found.values())
