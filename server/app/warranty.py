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
    if booklet and (sections := _read_sections(pages)):
        return sections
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


# --- A booklet in sections ----------------------------------------------------
# Kia and Hyundai print one section per warranty, with its name at the edge of each page ("Federal / Emission Control
# Warranty 18"), and inside it a sentence per coverage under a bullet ("• Paint": "... covered for the first 36 Months/36,000
# miles").  Which coverage a term is for comes from the section and the bullet, not from the lines just above it.
_SECTIONS = [
    ("corrosion", re.compile(r"perforation|corrosion|rust", re.I)), ("california", re.compile(r"california\s+emission", re.I)),
    ("federal", re.compile(r"emissions?\b", re.I)), ("parts", re.compile(r"replacement\s+parts", re.I)),
    ("roadside", re.compile(r"roadside", re.I)), ("vehicle", re.compile(r"new\s+vehicle|vehicle\s+limited|basic", re.I)),
]
_VEHICLE_KINDS = [
    ("powertrain", "Powertrain", re.compile(r"power\s*train", re.I)),
    ("adjustments", "Service adjustments", re.compile(r"adjustments?\s+(?:coverage|are\s+covered)", re.I)),
    ("ac_refrigerant", "A/C refrigerant", re.compile(r"refrigerant", re.I)),
    ("audio", "Audio and entertainment", re.compile(r"audio|entertainment|navigation|\bradio\b", re.I)),
    ("brake_linings", "Brake and clutch linings", re.compile(r"\b(?:brake|clutch)\b.{0,20}\blinings?\b", re.I)),
    ("battery", "Original battery", re.compile(r"\bbattery\b", re.I)),
    ("paint", "Paint", re.compile(r"\bpaint\b", re.I)),
    ("restraints", "Seat belts and airbags", re.compile(r"seat\s*belts?|air\s*bags?|restraint", re.I)),
    ("basic", "Basic (bumper to bumper)", re.compile(r"\bbasic\b|\ball\s+components\b", re.I)),
]
_COVER_RE = re.compile(r"\bcover(?:s|ed|age)?\b|warrant|\bperiod\b|\beffective\b|\bprovided\s+on\b|^for\b", re.I)
_SECTION_TERM = re.compile(_TIME + r"[^.\n]{0,90}?(?:" + _DIST + r"|(" + _UNLIMITED + r"))|" + _DIST + r"[^.\n]{0,25}?" + _TIME, re.I)
_NOT_YET_RE = re.compile(r"(?:expiration\s+of(?:\s+the)?|more\s+than|less\s+than|except\s+the|last)\s+$", re.I)
_PARTS_LIST_RE = re.compile(r"^[^.]{0,40}\bparts\s+list\b", re.I)
_LATER_OWNER_RE = re.compile(r"\bsubsequent\s+owners?(?:\s*\(s\))?\s+(?=\d)", re.I)
_UNIT_START_RE = re.compile(r"^(?:[•●▪■◆-]\s|\d{1,2}\.\s|\([a-z]\)\s|NOTE\s+\d)", re.I)
_PERFORMANCE_RE = re.compile(r"^emissions?\s+performance\s+warranty$", re.I)


def _edge(line: str) -> str:
    return re.sub(r"^\d{1,3}\s+|\s*\d{1,3}$", "", line).strip()


def _find_sections(pages: list[list[str]]) -> tuple[list[str], set[str]]:
    """The section each page is in, from the title printed at its edge ("" when it has none), and every line printed at the edge of two pages."""
    edges = [[_edge(x) for x in [*lines[:4], *lines[4:][-3:]]] for lines in pages]
    seen: dict[str, int] = {}
    for es in edges:
        for e in set(es):
            seen[e] = seen.get(e, 0) + 1
    out = []
    for es in edges:
        title = " ".join(dict.fromkeys(e for e in es if len(e) > 3 and seen[e] >= 2 and e[:1].isupper() and not re.search(r"[.,:;]", e)))
        about = re.search(r"\bwarranty\b|\broadside\s+assistance\b", title, re.I)
        out.append(next((k for k, rx in _SECTIONS if rx.search(title)), "") if about else "")
    return out, {e for e, n in seen.items() if n >= 2}


def _terms(sentence: str) -> list[tuple[dict, str]]:
    """Every coverage term in a sentence, with the part of a long sentence it is printed in."""
    out = []
    for m in _SECTION_TERM.finditer(sentence):
        if _NOT_YET_RE.search(sentence[:m.start()]) or _PARTS_LIST_RE.match(sentence[m.end():]):
            continue
        if m.group(1):
            t = {"months": _months(m.group(1), m.group(2)), "distance": None, "unit": ""}
            if m.group(3):
                t["distance"], t["unit"] = _dist(m.group(3), m.group(4))
        else:
            t = {"months": _months(m.group(8), m.group(9)), "distance": None, "unit": ""}
            t["distance"], t["unit"] = _dist(m.group(6), m.group(7))
        if 1 <= t["months"] <= 600:
            cut = 0 if len(sentence) <= 300 or m.start() < 150 else sentence.rfind(" ", 0, m.start() - 100) + 1
            out.append((t, ("… " if cut else "") + sentence[cut:]))
    return out


def _read_sections(pages: list[str]) -> list[dict]:
    """The coverages of a booklet printed in sections; [] when it isn't one (at least the vehicle's own and two others)."""
    tidy = [_lines(p) for p in pages]
    sections, titles = _find_sections(tidy)
    if "vehicle" not in sections or len(set(sections) - {""}) < 3:
        return []
    found: dict[str, dict] = {}

    def keep(key: str, name: str, term: dict, page: int, quote: str) -> None:
        found.setdefault(key, {"key": key, "name": name, **term, "page": str(page), "quote": quote[:300]})

    # One unit per bullet, numbered paragraph or start of a section: [section, performance?, heading, text, [(where a page starts, page)]]
    units: list[list] = []
    performance, last = False, ""
    for p, lines in enumerate(tidy, start=1):
        sec = sections[p - 1]
        heads = any(_PERFORMANCE_RE.match(x) for x in lines)
        if sec != last or heads and not performance:
            performance, last = heads, sec
            units.append([sec, performance, "", "", []])
        if not sec:
            continue
        units[-1][4].append((len(units[-1][3]), p))
        for k, line in enumerate(lines):
            if (k < 4 or k >= len(lines) - 3) and (not _edge(line) or _edge(line) in titles) or _PERFORMANCE_RE.match(line):
                continue
            start = _UNIT_START_RE.match(line)
            if start:
                line = line[start.end():].strip()
                units.append([sec, performance, line if len(line) <= 60 and not re.search(r"[.,]", line) else "", line, [(0, p)]])
            else:
                units[-1][3] = f"{units[-1][3]} {line}".strip()
    for sec, perf, head, text, starts in units:
        at = 0
        for sentence in re.split(r"(?<=[.:])\s+(?=[A-Z(\d])", text) if sec else []:
            page = [n for begin, n in starts if begin <= text.index(sentence, at)][-1]
            at = text.index(sentence, at) + len(sentence)
            terms = _terms(sentence) if _COVER_RE.search(sentence) else []
            if not terms:
                continue
            term, quote = terms[0]
            if sec == "vehicle":
                kind = next((x for x in _VEHICLE_KINDS if x[2].search(head)), None) or next((x for x in _VEHICLE_KINDS if x[2].search(sentence)), None)
                if kind is None:
                    continue
                name = kind[1]
                state = re.search(r"\bsold\s+in\s+the\s+State\s+of\s+([A-Z][a-z]+)", sentence)
                if state:
                    name = f"{name.split(' and ')[0]} (sold in {state.group(1)} only)"
                if kind[0] == "powertrain" and re.search(r"\boriginal\s+owner", sentence, re.I):
                    name += " (original owner)"
                keep(kind[0], name, term, page, quote)
            elif sec == "corrosion":
                keep("corrosion", "Corrosion (rust-through)", term, page, quote)
            elif sec == "parts":
                keep("parts", "Replacement parts and accessories", term, page, quote)
            elif sec == "roadside":
                if re.search(r"roadside", sentence, re.I):
                    keep("roadside", "Roadside assistance", term, page, quote)
            elif sec == "california" and re.search(r"\bSULEV\b|\bPZEV\b", sentence):
                keep("emissions_california_sulev", "Emissions: California, SULEV/PZEV cars only", terms[-1][0], page, terms[-1][1])
            else:
                # The first term is for any emission part; a longer one is for the parts the booklet lists.
                base, more = {"california": (("emissions_california", "Emissions: California"),
                                             ("emissions_california_long", "Emissions: California, high-cost parts"))}.get(
                    sec, (("emissions_performance", "Emissions: performance"), ("emissions_performance_major", "Emissions: performance, major components"))
                    if perf else (("emissions", "Emissions: defects"), ("emissions_major", "Emissions: major components")))
                for t, quote in terms:
                    if base[0] not in found:
                        keep(*base, t, page, quote)
                    elif t["months"] > found[base[0]]["months"]:
                        keep(*more, t, page, quote)
    if "powertrain" in found:
        for p, lines in enumerate(tidy, start=1):
            for line in lines:
                m = _LATER_OWNER_RE.search(line)
                t = _terms(line[m.end():]) if m else []
                if t:
                    keep("powertrain_later_owner", "Powertrain (second or later owner)", t[0][0], p, line)
    order = list(found)
    if "powertrain_later_owner" in order:
        order.insert(order.index("powertrain") + 1, order.pop())
    return [found[k] for k in order]


# "• Motorcycle Limited Warranty" in a list, and the page that sends the owner to a separate booklet.
_NAMED = re.compile(r"[•●▪■◆]\s*((?:[A-Z][\w-]*\s+){1,9}Warranty)\b")
_BOOKLET_RE = re.compile(r"warrant(?:y|ies)\s+(?:policy\s+|information\s+)?booklet|warranty\s*(?:and|&)\s*consumer\s+information\s+(?:manual|booklet)", re.I)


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
