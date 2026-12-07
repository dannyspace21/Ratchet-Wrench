"""report_config.py — the owner's report choices (issue #86).

The phone (ReportConfig.kt) applies the same rules; the shared cases are
catalog/report_filter_tests.json.  No choices at all gives the complete
report, exactly as before the choices existed.
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import date

from .catalog import load_catalog


def presets() -> dict:
    """catalog.json -> "report" (built from catalog/report_presets.json)."""
    return load_catalog()["report"]


KINDS = ("maintenance", "repair", "inspection", "expense")


@dataclass(frozen=True)
class ReportConfig:
    preset: str
    title: str
    sections: tuple[str, ...]
    photos: str  # "all" or "none"
    notes: bool
    date_from: date | None
    date_to: date | None

    def has(self, section: str) -> bool:
        return section in self.sections

    def includes(self, kind: str, when: date) -> bool:
        """Is a record of this kind on this date in the report?"""
        if kind not in self.sections:
            return False
        if self.date_from and when < self.date_from:
            return False
        return not (self.date_to and when > self.date_to)


def _day(text) -> date | None:
    try:
        return date.fromisoformat(str(text)[:10]) if text else None
    except ValueError:
        return None


def from_query(q: dict, today: date | None = None) -> ReportConfig:
    """Read the choices sent with the report request.  Anything missing or unknown falls back to the preset."""
    today = today or date.today()
    data = presets()
    by_key = {p["key"]: p for p in data["presets"]}
    preset = by_key.get(q.get("preset") or "complete", by_key["complete"])
    known = [s["key"] for s in data["sections"]]
    if q.get("sections") is not None and str(q.get("sections")).strip() != "":
        asked = {s.strip() for s in str(q["sections"]).split(",")}
        sections = tuple(k for k in known if k in asked)
    else:
        sections = tuple(k for k in known if k in preset["sections"])
    photos = q.get("photos") if q.get("photos") in ("all", "none") else preset["photos"]
    notes = preset["notes"] if q.get("notes") in (None, "") else str(q["notes"]).lower() in ("1", "true", "yes")
    rng = q.get("range") or "all"
    lo = hi = None
    if rng == "last12":
        try:
            lo = today.replace(year=today.year - 1)
        except ValueError:  # 29 February
            lo = today.replace(year=today.year - 1, day=28)
        hi = today
    elif rng == "custom":
        lo, hi = _day(q.get("from")), _day(q.get("to"))
        if lo or hi:
            hi = hi or today
            if lo and lo > hi:
                lo, hi = hi, lo
    return ReportConfig(preset["key"], preset["title"], sections, photos, notes, lo, hi)
