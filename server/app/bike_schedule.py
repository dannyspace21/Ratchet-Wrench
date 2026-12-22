"""
bike_schedule.py — read a motorcycle's maintenance table (D187).

A motorcycle owner's manual prints its schedule as a grid: one column per
mileage, one row per job, and a dot, a tick, a letter (I, R, T…) or a small
drawing where the job is due.  The page's text alone loses which column a
mark is in, so this reads the page's layout instead (pdf_worker.page_grid):
where each word, symbol and ruled line sits.

  1. find the heading rows ("km x1000  1 12 24", "months 2 12 24",
     "10000 km / (6000 mi)") and the column each number stands for;
  2. split the table into its rows, and each row into its cells, by the lines
     printed around them;
  3. a mark in a column = due at that mileage; what the mark means comes from
     the book's own legend ("R= Replace"), or from the job's own words;
  4. a row can also say it in words ("Replace every 4 years").

Nothing is guessed: a letter the book doesn't explain is marked "review".
The phone reads the same way (android domain/BikeSchedule.kt): change both
and rebuild catalog/bike_schedule_reads.json (tools/make_bike_schedule_tests.py).
"""

from __future__ import annotations

import re

SHAPE = "\x02"
NUM = re.compile(r"^\(?(\d{1,3}(?:[.,]\d{1,3})*|\d+)\)?$")
UNIT = re.compile(r"^\(?(km|kms|kilometers|kilometres|mi|mls|mile|miles|months?)\)?$", re.I)
THOUSAND = re.compile(r"^[x×]?1[.,]?000$", re.I)
DASH = re.compile(r"^[-–—―]+$")
TICKS = set("•●■◆○◯✓✔√☑×✕✗")
VERBS = ("inspect", "check", "replace", "change", "renew", "clean", "lubricate", "adjust", "tighten", "drain", "flush", "repack",
         "perform", "test", "synchronise", "synchronize", "grease", "service", "rotate", "torque", "retorque")
VERB = re.compile(r"\b(" + "|".join(VERBS) + r")(?:ing|ed|d)?\b", re.I)
# Letters most makers use, for a book whose legend isn't found (those lines are marked "review").
LETTERS = {"I": "Inspect", "R": "Replace", "C": "Clean", "L": "Lubricate", "A": "Adjust", "T": "Tighten"}
REPLACES = {"replace", "change", "renew"}
# The app's service each job counts as, for a motorcycle (checked in order).
TYPES = [
    (r"valve clearance", "valve_adjustment", False),
    (r"engine oil filter|oil filter", "oil_filter", True),
    (r"fork.*\boil\b|front fork", "fork_oil", True),
    (r"final (?:drive|gear).*\boil\b", "final_drive_oil", True),
    (r"primary.*(?:oil|fluid|lubricant)", "primary_oil", True),
    (r"transmission (?:oil|fluid)", "transmission_fluid", True),
    (r"engine oil", "oil_change", True),
    (r"air (?:filter|cleaner)", "air_filter", True),
    (r"fuel filter", "fuel_filter", True),
    (r"spark plug", "spark_plugs", True),
    (r"timing belt", "timing_belt", True),
    (r"drive belt", "drive_belt", True),
    (r"coolant|cooling system", "coolant", True),
    (r"brake fluid|(?:clutch and|and) brake.*fluid", "brake_fluid", True),
    (r"clutch fluid", "clutch_fluid", True),
    (r"brake (?:hose|line)", "brake_lines", True),
    (r"brake pads?", "brake_pads", True),
    (r"drive chain|\bchain\b", "chain_replacement", True),
]


# ---------------------------------------------------------------------------
# Small helpers on words [x0, x1, y, size, text]
# ---------------------------------------------------------------------------
def _cx(w) -> float:
    return (w[0] + w[1]) / 2


def _mid(w) -> float:
    """The middle of the word's height (y is its baseline)."""
    return w[2] - 0.3 * w[3]


def _value(s: str) -> float:
    """"1,000" and "10.000" are thousands; "12.8" and "0.6" are decimals."""
    s = s.strip("()")
    if re.fullmatch(r"\d{1,3}(?:[.,]\d{3})+", s):
        return float(re.sub(r"[.,]", "", s))
    return float(s.replace(",", "."))


def _unit(s: str) -> str:
    s = s.strip("()").lower()
    return "mo" if s.startswith("month") else "km" if s.startswith("k") else "mi"


def _lines(words: list) -> list[list]:
    """Words on the same line, top to bottom."""
    out: list[list] = []
    for w in sorted(words, key=lambda w: (w[2], w[0])):
        if out and w[2] - out[-1][0][2] <= 0.35 * max(w[3], 1.0):
            out[-1].append(w)
        else:
            out.append([w])
    for line in out:
        line.sort(key=lambda w: w[0])
    return out


def _text(words: list) -> str:
    """Words in reading order as one string, without drawn symbols."""
    s = " ".join(w[4] for line in _lines([w for w in words if not w[4].startswith(SHAPE)]) for w in line)
    return re.sub(r"\s+", " ", s).strip()


def _is_tick(t: str) -> bool:
    return len(t) == 1 and (t in TICKS or "\ue000" <= t <= "\uf8ff")


# ---------------------------------------------------------------------------
# 1. The heading: which column is which mileage
# ---------------------------------------------------------------------------
def _heading_rows(words: list) -> list[dict]:
    """Every line that gives numbers for a unit: {"unit", "y", "size", "x", "cells": [(cx, value)]}."""
    rows = []
    for line in _lines(words):
        # "10000 km   20000 km   30000 km", or the same in brackets on the line below
        pairs = []
        for a, b in zip(line, line[1:]):
            if NUM.match(a[4]) and UNIT.match(b[4]) and b[0] - a[1] < a[3] and _unit(b[4]) != "mo":
                pairs.append(((a[0] + b[1]) / 2, _value(a[4]), _unit(b[4]), a))
        if len(pairs) >= 3 and len({p[2] for p in pairs}) == 1:
            rows.append({"unit": pairs[0][2], "y": pairs[0][3][2], "size": pairs[0][3][3], "x": pairs[0][3][0],
                         "cells": [(p[0], p[1]) for p in pairs]})
            continue
        # "Odometer reading (miles)" over a line of bare mileages
        bare = [w for w in line if NUM.match(w[4])]
        if len(bare) >= 3 and not any(UNIT.match(w[4]) for w in line):
            values = [_value(w[4]) for w in bare]
            over = [w for w in words if UNIT.match(w[4]) and 0 < line[0][2] - w[2] < 4 * line[0][3] and _unit(w[4]) != "mo"]
            if over and values[0] >= 300 and values == sorted(set(values)) and all(v % 50 == 0 for v in values):
                rows.append({"unit": _unit(max(over, key=lambda w: w[2])[4]), "y": bare[0][2], "size": bare[0][3], "x": bare[0][0],
                             "cells": [(_cx(w), v) for w, v in zip(bare, values)]})
                continue
        # "km x1000  1 12 24", "× 1,000 mi  0.6 4 8", "months  2 12 24"
        for k, w in enumerate(line):
            if not UNIT.match(w[4]):
                continue
            times, at = 1, k + 1
            if at < len(line) and line[at][4].lower() in ("x", "×"):
                at += 1
            if at < len(line) and THOUSAND.match(line[at][4].strip("()")) and (at > k + 1 or line[at][4].strip("()")[0] in "xX×"):
                times, at = 1000, at + 1
            elif k and THOUSAND.match(line[k - 1][4].strip("()")) and (
                    line[k - 1][4].strip("()")[0] in "xX×" or (k > 1 and line[k - 2][4].strip("()").lower() in ("x", "×"))):
                times, at = 1000, k + 1
            else:
                at = k + 1
            cells = []
            while at < len(line) and NUM.match(line[at][4]):
                cells.append((_cx(line[at]), _value(line[at][4]) * times))
                at += 1
            values = [c[1] for c in cells]
            if cells and values == sorted(values) and len(set(values)) == len(values):
                rows.append({"unit": _unit(w[4]), "y": w[2], "size": w[3], "x": w[0], "cells": cells})
            break
    return rows


def _headings(page: dict) -> list[dict]:
    """The tables' headings on a page: {"top", "bottom", "cols": [{"x", "km", "mi", "mo"}], "gap"}."""
    out: list[dict] = []
    for r in _heading_rows(page["words"]):
        h = out[-1] if out else None
        if h is not None and r["y"] - h["bottom"] <= 4 * r["size"] and r["unit"] not in h["units"] and len(r["cells"]) == len(h["cols"]) \
                and all(abs(c["x"] - x) < max(8.0, h["gap"] / 2) for c, (x, _) in zip(h["cols"], r["cells"])):
            for c, (_, v) in zip(h["cols"], r["cells"]):
                c[r["unit"]] = v
            h["bottom"] = r["y"]
            h["units"].append(r["unit"])
            continue
        xs = [c[0] for c in r["cells"]]
        gaps = sorted(b - a for a, b in zip(xs, xs[1:]))
        out.append({"top": r["y"] - r["size"], "bottom": r["y"], "units": [r["unit"]], "gap": gaps[len(gaps) // 2] if gaps else 30.0,
                    "cols": [{"x": x, r["unit"]: v} for x, v in r["cells"]]})
    # A real heading has a distance row, and either several columns or several rows that line up.  "Every" over a
    # column makes it an interval, not a mileage: _worded_heading reads those.
    def worded(h: dict) -> bool:
        a, b = h["cols"][0]["x"] - h["gap"] / 2, h["cols"][-1]["x"] + h["gap"] / 2
        return any(re.fullmatch(r"every|each", w[4], re.I) and a < _cx(w) < b and h["top"] - 25 < w[2] <= h["bottom"] + 1 for w in page["words"])

    return [h for h in out if ("km" in h["units"] or "mi" in h["units"]) and (len(h["cols"]) >= 3 or len(h["units"]) >= 2) and not worded(h)]


# Headings in words: "Every 5,000 mi", "First service 600 mi", "Annually", "2 years".
FIRST = re.compile(r"\b(?:first|initial|after|run-?in|break-?in|running-?in)\b|\b1st\b", re.I)
YEARLY = re.compile(r"\b(?:annual|annually|yearly|every year|each year|once a year)\b", re.I)


def _phrase(text: str) -> dict | None:
    """What a column headed by these words means: {"once"|"every"|"at", "d", "u", "m"}."""
    found: dict[str, int] = {}
    for d in DIST.finditer(text):
        found.setdefault(_unit(d.group(2)), int(re.sub(r"\D", "", d.group(1))))
    out: dict = {}
    u = "mi" if "mi" in found else "km" if "km" in found else None
    if u and found[u] >= 100:
        out.update(d=found[u], u=u)
    mo = 12 if YEARLY.search(text) else _months(text)
    if mo:
        out["m"] = mo
    if not out:
        return None
    out["kind"] = "once" if FIRST.search(text) else "every" if re.search(r"\bevery\b|\beach\b", text, re.I) or "d" not in out else "at"
    return out


def _mark_rows(page: dict) -> list[list]:
    """Lines that hold two or more dots, ticks or symbols, or one with words before it: [[mark, ...], ...]."""
    rows = []
    for line in _lines_by_middle(page["words"]):
        ms = [w for w in line if w[4].startswith(SHAPE) or _is_tick(w[4]) or w[4] in LETTERS or w[4] == "X"]
        first = min((w[0] for w in line if len(w[4]) > 2 and not w[4].startswith(SHAPE)), default=None)
        ms = [w for w in ms if first is not None and w[0] > first + 20]     # a bullet before the words is not a mark
        if ms:
            rows.append(ms)
    return rows


def _lines_by_middle(words: list) -> list[list]:
    out: list[list] = []
    for w in sorted(words, key=lambda w: (_mid(w), w[0])):
        if out and _mid(w) - _mid(out[-1][0]) <= 0.4 * max(w[3], 1.0):
            out[-1].append(w)
        else:
            out.append([w])
    return out


def _clusters(rows: list[list]) -> list[float]:
    """The x of each column of marks."""
    xs = sorted(_cx(w) for row in rows for w in row)
    groups: list[list[float]] = []
    for x in xs:
        if groups and x - groups[-1][-1] <= 5:
            groups[-1].append(x)
        else:
            groups.append([x])
    return [sum(g) / len(g) for g in groups]


def _line_over(page: dict, x: float, top: float) -> float:
    """The ruled line just above the first row, or the row's own top."""
    return max((r[1] for r in page["rules"] if r[3] - r[1] <= 0.7 and r[0] <= x <= r[2] and top - 30 < r[1] <= top + 3), default=top)


def _worded_heading(page: dict) -> dict | None:
    """A table whose columns are headed by words, one phrase per column: in its own cell, or stacked in steps above
    the columns (the lowest phrase is the first column's)."""
    rows = _mark_rows(page)
    if len(rows) < 3:
        return None
    xs = _clusters(rows)
    if not xs or len(xs) > 12:
        return None
    top = min(_mid(row[0]) - row[0][3] for row in rows)
    gaps = sorted(b - a for a, b in zip(xs, xs[1:]))
    gap = gaps[len(gaps) // 2] if gaps else 60.0
    above = [w for w in page["words"] if top - 130 < _mid(w) < top + 1]
    cells = []
    for x in xs:
        lefts = [r[0] for r in page["rules"] if r[2] - r[0] <= 0.7 and x - 1.5 * gap - 5 < r[0] < x and r[3] > top - 25 and r[1] < top + 25]
        rights = [r[0] for r in page["rules"] if r[2] - r[0] <= 0.7 and x < r[0] < x + 1.5 * gap + 5 and r[3] > top - 25 and r[1] < top + 25]
        a, b = max(lefts, default=x - gap / 2), min(rights, default=x + gap / 2)
        cells.append(_phrase(_text([w for w in above if a - 1 <= _cx(w) <= b + 1])))
    steps: list[dict] = []
    if sum(1 for c in cells if c) < max(1, len(xs) - 1) or (len(xs) > 1 and len({str(c) for c in cells if c}) < sum(1 for c in cells if c)):
        steps = [p for p in (_phrase(" ".join(w[4] for w in line)) for line in _lines(above)) if p]
        if len(steps) != len(xs) or len(xs) < 2:
            return None
        cells = steps[::-1]
    return {"top": top - 1, "bottom": _line_over(page, xs[0], top), "units": [], "gap": gap, "steps": bool(steps), "cols": [{"x": x, "says": c} for x, c in zip(xs, cells) if c]}


def _carried_on(page: dict, h: dict) -> dict | None:
    """The table of the page before, running on without its heading."""
    rows = _mark_rows(page)
    if len(rows) < 3:
        return None
    xs = _clusters(rows)
    for shift in (0.0, xs[-1] - h["cols"][-1]["x"], xs[0] - h["cols"][0]["x"]):
        cols = [{**c, "x": c["x"] + shift} for c in h["cols"]]
        if all(min(abs(c["x"] - x) for c in cols) < min(6.0, h["gap"] / 3) for x in xs):
            top = min(_mid(row[0]) - row[0][3] for row in rows)
            return {**h, "cols": cols, "top": top - 1, "bottom": _line_over(page, xs[0], top)}
    return None


# ---------------------------------------------------------------------------
# 2. Rows and cells
# ---------------------------------------------------------------------------
def _merge(ys: list[float], near: float = 2.5) -> list[float]:
    out: list[float] = []
    for y in sorted(ys):
        if not out or y - out[-1] > near:
            out.append(y)
    return out


def _bands(page: dict, h: dict, left: float, right: float, end: float) -> list[tuple[float, float]]:
    """The table's rows (top, bottom), from the lines ruled across the mileage columns; with none, one per printed line."""
    x = h["cols"][0]["x"]
    ys = _merge([r[1] for r in page["rules"] if r[3] - r[1] <= 0.7 and r[0] <= x <= r[2] and h["bottom"] - 1 < r[1] < end])
    if len(ys) >= 3:
        return list(zip(ys, ys[1:]))
    body = [w for w in page["words"] if h["bottom"] + 1 < _mid(w) < end and w[0] < right]
    lines = _lines(body)
    return [(line[0][2] - line[0][3], line[0][2] + 0.2 * line[0][3]) for line in lines]


def _label_cells(page: dict, band: tuple[float, float], left: float, top: float, start: float) -> list[str]:
    """The cells left of the mileage columns that a row belongs to (a cell can cover several rows)."""
    mid = (band[0] + band[1]) / 2
    xs = _merge([r[0] for r in page["rules"] if r[2] - r[0] <= 0.7 and r[1] - 1 <= mid <= r[3] + 1 and start - 3 <= r[0] < left - 3])
    edges = [start - 3] + [x for x in xs if x > start + 2] + [left]
    cells = []
    for a, b in zip(edges, edges[1:]):
        cx = (a + b) / 2
        ys = [r[1] for r in page["rules"] if r[3] - r[1] <= 0.7 and r[0] - 1 <= cx <= r[2] + 1]
        y0 = max([y for y in ys if y <= band[0] + 2.5] + [top])
        y1 = min([y for y in ys if y >= band[1] - 2.5] + [page["h"]])
        if not ys:
            y0, y1 = band
        cells.append(_text([w for w in page["words"] if a - 1 <= _cx(w) < b and y0 - 0.5 <= _mid(w) < y1 + 0.5]))
    return [c for c in cells if c]


# ---------------------------------------------------------------------------
# 3. What the marks and footnotes mean
# ---------------------------------------------------------------------------
def _verb(s: str) -> str | None:
    m = VERB.search(s)
    if not m:
        return None
    v = m.group(1).lower()
    return v[:1].upper() + v[1:]


def _legend(pages: list[dict]) -> dict[str, str]:
    """"R= Replace", or a drawn symbol followed by ": Replace" -> {mark: verb}."""
    out: dict[str, str] = {}
    for p in pages:
        for line in _lines(p["words"]):
            text = " ".join(w[4] for w in line)
            for m in re.finditer(r"(?:^|[\s;,(])([A-Z])\s*[=:–-]\s*([A-Za-z]+)", text):
                v = _verb(m.group(2))
                if v:
                    out.setdefault(m.group(1), v)
        for w in p["words"]:
            if not (w[4].startswith(SHAPE) or _is_tick(w[4])) or w[4] in out:
                continue
            # The words right after the symbol, on its line, up to the next symbol or a wide gap.
            after = sorted((x for x in p["words"] if x[0] >= w[1] - 0.5 and abs(_mid(x) - _mid(w)) < 0.5 * w[3]), key=lambda x: x[0])
            if not after or after[0][4][:1] not in ":=" or after[0][0] - w[1] > w[3]:
                continue
            first = after[0][4].lstrip(":=") or (after[1][4] if len(after) > 1 else "")
            m = VERB.match(first)
            if m:
                out[w[4]] = _verb(first) or ""
    return out


def _footnotes(pages: list[dict]) -> dict[str, str]:
    """"*2 : Service more frequently when…", "(1) Operation to be carried out only…" -> {"*2": text}."""
    out: dict[str, str] = {}
    for p in pages:
        lines = _lines(p["words"])
        for k, line in enumerate(lines):
            text = " ".join(w[4] for w in line if not w[4].startswith(SHAPE))
            m = re.match(r"^(\*\s?\d|\(\d\))\s*:?\s+([A-Z0-9].*)$", text)
            if not m:
                continue
            key, body = m.group(1).replace(" ", ""), m.group(2)
            for more in lines[k + 1:k + 3]:
                t = " ".join(w[4] for w in more)
                if body.endswith(".") or more[0][2] - line[0][2] > 3.5 * line[0][3] or re.match(r"^(?:\*|\()\s?\d", t):
                    break
                body += " " + t
            out.setdefault(key, body.strip())
    return out


# ---------------------------------------------------------------------------
# 4. Rules and names
# ---------------------------------------------------------------------------
WORDNUM = {"one": 1, "two": 2, "three": 3, "four": 4, "five": 5, "six": 6, "ten": 10, "twelve": 12, "twenty-four": 24}
TIME = re.compile(r"\b(\d{1,3}|" + "|".join(WORDNUM) + r")\s*(years?|months?)\b", re.I)
DIST = re.compile(r"\b(\d{1,3}(?:[., ]\d{3})+|\d+)\s*(km|mi|miles)\b", re.I)


def _months(text: str) -> int | None:
    m = TIME.search(text)
    if not m:
        return None
    n = WORDNUM.get(m.group(1).lower()) or int(m.group(1))
    return n * 12 if m.group(2).lower().startswith("year") else n


def _words_rule(text: str) -> dict | None:
    """"Every 40000 km (24000 mi)", "Replace every 4 years or 48000 km (29000 miles)" -> an "every" rule."""
    m = re.search(r"\bevery\b", text, re.I)
    if not m:
        return None
    part = text[m.end():m.end() + 80]
    found: dict[str, int] = {}
    for d in DIST.finditer(part):
        found.setdefault(_unit(d.group(2)), int(re.sub(r"\D", "", d.group(1))))
    rule: dict = {"t": "every"}
    u = "mi" if "mi" in found else "km" if "km" in found else None
    if u and found[u] > 0:
        rule.update(d=found[u], u=u)
    mo = _months(part) or (12 if re.match(r"\s*year\b", part, re.I) else None)
    if mo:
        rule["m"] = mo
    return rule if len(rule) > 1 else None


def _marks_rule(cols: list[dict], h: dict, months: bool, yearly: int | None) -> dict | None:
    """Due at these columns.  yearly: also due every so many months ("ANNUAL CHECK", "Regular replace 1 year")."""
    if "says" in cols[0]:
        return _worded_rule([c["says"] for c in cols], yearly)
    unit = "mi" if "mi" in h["units"] else "km"
    ds = [int(round(c[unit])) for c in cols]
    ms = [int(c["mo"]) for c in cols] if months and "mo" in h["units"] else []
    first, rest = h["cols"][0], h["cols"][1:]
    running_in = bool(rest) and first[unit] * 3 <= rest[0][unit]
    if len(ds) == 1 and running_in and cols[0] is first:
        return None                                  # only at the first service: nothing repeats
    step = ds[0]
    even = all(d == step * (n + 1) for n, d in enumerate(ds))
    if even and (not ms or all(m == ms[0] * (n + 1) for n, m in enumerate(ms))):
        rule = {"t": "every", "d": step, "u": unit}
        if yearly or ms:
            rule["m"] = yearly or ms[0]
        return rule
    if len(ds) == 2 and running_in and cols[0] is first and 2 * ds[1] > h["cols"][-1][unit]:
        # The first service, then one more: the next is past the table's end.  Without it the gap between the two
        # (600 to 16,000) would look like the interval.
        ds.append(2 * ds[1])
        ms = ms + [2 * ms[1]] if len(ms) == 2 else ms
    rule = {"t": "points", "d": ds, "m": ms, "u": unit}
    # The time it repeats at, for counting from when it was last done.
    gaps = [b - a for a, b in zip(ms, ms[1:])]
    every = yearly or (max(gaps, key=lambda g: (gaps.count(g), g)) if gaps else None)
    if every:
        rule["em"] = every
    return rule


def _worded_rule(says: list[dict], yearly: int | None) -> dict | None:
    """Columns headed "First 600 mi", "Every 6,000 mi", "Every year": the shortest distance and time that repeat."""
    again = [s for s in says if s["kind"] == "every"]
    at = [s for s in says if s["kind"] == "at" and "d" in s]
    if at and not again:
        again = [min(at, key=lambda s: s["d"])]
    ds = [(s["d"], s["u"]) for s in again if "d" in s]
    ms = [s["m"] for s in again if "m" in s] + ([yearly] if yearly else [])
    if not ds and not ms:
        return None
    rule: dict = {"t": "every"}
    if ds:
        rule.update(d=min(ds)[0], u=min(ds)[1])
    if ms:
        rule["m"] = min(ms)
    return rule


def _tidy(s: str) -> str:
    s = re.sub(r"\(\s*[\ue000-\uf8ff]?\s*\d+\s*-\s*\d+\s*\)", "", s)     # a page reference
    s = re.sub(r"[\ue000-\uf8ff\x80-\x9f]", " ", s)
    s = re.sub(r"\s*\*\s?\d?(?=\s|$)|^\*\s*", " ", s)
    s = re.sub(r"\s*\(\d\)", "", s)
    return re.sub(r"\s+", " ", s).strip(" .:")


def _lower(item: str) -> str:
    """"Fuel Line" -> "fuel line"; names in capitals ("PAIR", "EXUP") and brackets stay."""
    out, depth = [], 0
    for w in item.split(" "):
        out.append(w.lower() if depth == 0 and re.fullmatch(r"[A-Z][a-z]+(?:[-/,][A-Za-z]+)*[,]?|[A-Z][a-z]*,|A", w) else w)
        depth += w.count("(") - w.count(")")
    return " ".join(out)


def _job_name(verb: str, item: str) -> str:
    low = item.lower()
    if low == "cooling system" and verb.lower() in REPLACES:
        return f"{verb} coolant"
    if low[:7] == verb.lower()[:7]:
        return item                       # "Lubrication", with "Lubricate every 1000 km" beside it
    return f"{verb} {_lower(item)}"


def type_key(name: str, verb: str) -> str | None:
    low = name.lower()
    if "lubricate" in low and "chain" in low and "chain" == low.split(" ")[-1]:
        return "chain_lube"
    for pat, key, only_new in TYPES:
        if re.search(pat, low):
            return key if verb.lower() in REPLACES or not only_new else None
    return None


def _say(s: dict) -> str:
    what = " or ".join(([f"{s['d']:,} {s['u']}"] if "d" in s else []) + ([f"{s['m']} months"] if "m" in s else []))
    return {"once": "first at ", "every": "every ", "at": ""}[s["kind"]] + what


def _show(h: dict, cols: list[dict]) -> str:
    if "says" in cols[0]:
        return ", ".join(_say(c["says"]) for c in cols)
    unit = "mi" if "mi" in h["units"] else "km"
    return ", ".join(f"{int(round(c[unit])):,}" for c in cols) + f" {unit}"


def _split_jobs(job: str) -> list[str]:
    """The bulleted jobs in a cell."""
    parts = [x.strip() for x in re.split(r"[\x80-\x9f•\uf06c\uf0b7]", job)]
    return [x for x in parts if x]


def read_table(page: dict, h: dict, end: float, legend: dict[str, str], notes: dict[str, str]) -> list[dict]:
    """The jobs of one table: {"name", "verb", "rule", "notes", "quote", "sure"}."""
    cols, gap = h["cols"], h["gap"]
    lefts = [r[0] for r in page["rules"] if r[2] - r[0] <= 0.7 and r[3] >= h["bottom"] - 2 and r[1] < h["bottom"] + 40
             and cols[0]["x"] - gap * 1.2 < r[0] < cols[0]["x"] - 3]
    left = max(lefts) if lefts else cols[0]["x"] - gap / 2
    last = cols[-1]["x"]
    # Columns after the mileages: a yearly check, a regular replacement; a page number is left out.
    yearly_x = regular_x = None
    for w in page["words"]:
        if h["top"] - 3 * w[3] <= w[2] <= h["bottom"] + 2 * w[3] and _cx(w) > last + gap * 0.4:
            if re.fullmatch(r"annual|yearly", w[4], re.I):
                yearly_x = _cx(w)
            elif re.fullmatch(r"regular", w[4], re.I):
                regular_x = _cx(w)
    right = max([last + gap / 2] + [x + gap / 2 for x in (yearly_x, regular_x) if x])
    # The table's left edge: along its ruled lines, which can be drawn cell by cell.
    across = sorted((r for r in page["rules"] if r[3] - r[1] <= 0.7 and h["bottom"] - 60 < r[1] < end), key=lambda r: (-r[2], r[0]))
    begins: dict[int, int] = {}
    for y in _merge([r[1] for r in across]):
        a = left
        for r in across:
            if abs(r[1] - y) <= 2.5 and r[0] < a and r[2] >= a - 3:
                a = r[0]
        if a < left - 20:
            begins[int(a)] = begins.get(int(a), 0) + 1
    start = float(max(begins, key=lambda k: (begins[k], -k))) if begins else left
    if start > left - 20:
        start = min((w[0] for w in page["words"] if h["bottom"] < w[2] < end), default=0.0)
    drawn = any(k.startswith(SHAPE) for k in legend)
    out: list[dict] = []
    for band in _bands(page, h, left, right, end):
        inside = [w for w in page["words"] if band[0] - 0.5 <= _mid(w) < band[1] + 0.5 and left - 1 <= _cx(w) <= right]
        if not inside:
            continue
        marks: dict[str, list[dict]] = {}
        plain, yearly, regular = [], False, []
        for w in inside:
            t, x = w[4], _cx(w)
            if regular_x and abs(x - regular_x) < gap * 0.7 and x > last + gap / 2:
                regular.append(w)
                continue
            is_mark = t.startswith(SHAPE) or _is_tick(t) or re.fullmatch(r"[A-Z](?:[/,&+][A-Z])*", t)
            if DASH.match(t):
                continue
            if yearly_x and abs(x - yearly_x) < gap * 0.7 and x > last + gap / 2:
                if is_mark:
                    yearly = True
                else:
                    plain.append(w)
                continue
            if not is_mark:
                plain.append(w)
                continue
            if t not in legend and (_is_tick(t) or t == "X" or (t.startswith(SHAPE) and not drawn)):
                t = "•"                               # any dot, tick or cross the book doesn't explain: due here
            col = min(cols, key=lambda c: abs(c["x"] - x))
            for one in (re.split(r"[/,&+]", t) if not t.startswith(SHAPE) else [t]):
                marks.setdefault(one, [])
                if col not in marks[one]:
                    marks[one].append(col)
        says = _text(plain)
        cells = [c for c in _label_cells(page, band, left, h["bottom"], start) if not re.fullmatch(r"\*|\d{1,3}\.?", c)]
        if not cells or not (marks or says):
            continue
        refs = re.findall(r"\*\s?\d|\(\d\)", " ".join(cells))
        refs = [r.replace(" ", "") for r in refs]
        told = [notes[r] for r in refs if r in notes]
        item = _tidy(cells[0])
        jobs = _split_jobs(cells[1]) if len(cells) > 1 else []
        named = re.match(r"^(.*\w\)?)\s*(?:\s[-–—]|:)\s+(\S.*)$", item)
        if named and not jobs and not VERB.match(item) and VERB.match(named.group(2)):      # "Engine oil - change"
            item, jobs = named.group(1), [named.group(2)]
        detail = ""
        if jobs and not any(_verb(j) for j in jobs):      # not a job but which one it is ("SUZUKI SUPER LONG LIFE COOLANT")
            detail, jobs = _tidy(" ".join(cells[1:])).replace("“", "").replace("”", ""), []
        if not re.search(r"[A-Za-z]{3}", item):
            continue
        months = not any(re.search(r"\bonly at the specified distance", t, re.I) for t in told)
        own = VERB.match(item) or re.match(r"^General\b|^Road test\b", item)
        in_words = _words_rule(says) if re.search(r"\bevery\b", says, re.I) else None

        def add(verb: str, rule: dict | None, shown: str, sure: bool, extra: str = "") -> None:
            """One line for the schedule."""
            if (own and not jobs) or verb == "Service":       # its own words say it, or nothing says what to do
                name, v = item, (_verb(item) or ("Perform" if own else "Service"))
            else:
                name, v = _job_name(verb, item), verb
            if detail:
                name += f": {detail}"
            told_job = " ".join(jobs)
            text = [told_job] if told_job.rstrip(".").lower() not in ("", v.lower()) else []
            text += [extra] if extra else []
            if rule is None:
                rule = {"t": "note"}
                text.append(f"Only once: {shown}.")
            elif "says" in h["cols"][0] and "first at" in shown:
                text.append(f"Due {shown}.")
            out.append({"name": name, "verb": v.split(" ")[0], "rule": rule, "notes": " ".join(text + told).strip(),
                        "job": jobs[0].rstrip(".") if jobs else "", "quote": f"{item}: {shown}", "sure": sure})

        if in_words:
            verbs = [m.group(1) for m in VERB.finditer(says)] or [v for v in (legend.get(k) for k in marks) if v] \
                or [v for v in (_verb(j) for j in jobs) if v]
            sure = bool(verbs or own)
            verbs = [v.lower() for v in dict.fromkeys(verbs)] or ["service"]
            if jobs and not VERB.search(says):
                verbs = verbs[:1]
            joined = " and ".join(verbs)
            longer = says if len(re.sub(r"\([^)]*\)", "", says)) > 60 else ""
            add(joined[:1].upper() + joined[1:], in_words, says, sure, longer)
        else:
            limits = ""
            if re.search(r"\bonly\b", says, re.I) and plain:       # "(CA. only)" under one mark
                near = min(cols, key=lambda c: abs(c["x"] - _cx(plain[0])))
                limits = f"{_show(h, [near])}: {says.strip('*() ')}."
            wait = _months(_text(regular)) if regular else None
            for mark, at in marks.items():
                at = sorted(at, key=lambda c: c["x"])
                if mark in legend or mark in LETTERS:
                    verb, sure = legend.get(mark) or LETTERS[mark], mark in legend
                elif mark.startswith(SHAPE):
                    continue                          # a drawing the legend doesn't give a job for
                else:
                    first = next((v for v in (_verb(j) for j in jobs) if v), None)
                    verb, sure = first or "Service", bool(first or own)
                also = wait if wait and verb.lower() in REPLACES else None
                # Columns told by words stacked above them can't be checked against a ruled cell: the owner does.
                sure = sure and not h.get("steps")
                add(verb, _marks_rule(at, h, months, also or (12 if yearly else None)), _show(h, at), sure, limits)
                if also:
                    wait = None
            if wait:
                add("Replace", {"t": "every", "m": wait}, f"every {_text(regular)}", True, "")
            elif yearly and not marks:
                add(next((v for v in (_verb(j) for j in jobs) if v), "Service"), {"t": "every", "m": 12}, "every year", True, "")
    return out


def read_grids(grids: dict[int, dict]) -> tuple[list[dict], list[int]]:
    """Every maintenance table in the book: (jobs with their page index, the pages they are on).
    grids: {page index: the page's layout}."""
    order = sorted(grids)
    heads = {i: _headings(grids[i]) for i in order}
    for i in order:
        if not heads[i]:
            before = heads.get(i - 1)
            h = (_carried_on(grids[i], before[-1]) if before else None) or _worded_heading(grids[i])
            heads[i] = [h] if h else []
    with_table = [i for i in order if heads[i]]
    near = [grids[i] for i in order if any(abs(i - j) <= 1 for j in with_table)]
    legend, notes = _legend(near), _footnotes(near)
    tables: list[tuple[int, list[dict]]] = []
    for i in with_table:
        hs = heads[i]
        for n, h in enumerate(hs):
            end = hs[n + 1]["top"] - 2 if n + 1 < len(hs) else grids[i]["h"]
            rows = read_table(grids[i], h, end, legend, notes)
            if rows:
                tables.append((i, rows))
    out: list[dict] = []
    seen: dict[str, dict] = {}
    for i, rows in tables:
        for r in rows:
            r["page"] = i
            before = seen.get(r["name"])
            if before is not None and r["job"] and before["job"] != r["job"]:
                r["name"] += f": {r['job'][:1].lower()}{r['job'][1:]}"
            elif before is not None:
                if before["rule"] == r["rule"]:
                    continue
                # The same job in another list (Ducati: the dealer's list, then the owner's): told apart by when it is due.
                d, m, u = r["rule"].get("d"), r["rule"].get("m"), r["rule"].get("u", "mi")
                if r["rule"]["t"] == "every":
                    r["name"] += f" (every {d:,} {u})" if d else f" (every {m} months)"
            seen[r["name"]] = r
            out.append(r)
    return out, sorted({r["page"] for r in out})
