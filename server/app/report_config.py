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
    photos: str  # "all", "none" or "selected"
    notes: bool
    date_from: date | None
    date_to: date | None
    photo_ids: frozenset[str] = frozenset()  # the ticked photos when photos == "selected"
    docs: tuple[tuple[str, str], ...] = ()  # (attachment id, "ref" = listed | "att" = pages attached)
    cover: str | None = None  # cover photo: an attachment id, "none", or None = the vehicle's photo

    @property
    def front_matter(self) -> bool:
        """Cover, contents and "About this report": the complete report only."""
        return self.preset == "complete"

    def photo_ok(self, attachment_id: str) -> bool:
        """Does this photo (of a record already in the report) go in?"""
        return self.photos == "all" or (self.photos == "selected" and attachment_id in self.photo_ids)

    def plan_documents(self, documents: list[tuple[str, int | None]]) -> list[tuple[str, str, int]]:
        """documents = (id, page count or None) in the order they were added.  Returns, for each chosen one,
        (id, mode, pages attached): at most pages_per_document each and pages_total in all; an unknown
        page count counts as the most a document can add."""
        rules = presets()["documents"]
        chosen = dict(self.docs)
        left = rules["pages_total"]
        out = []
        for doc_id, pages in documents:
            mode = chosen.get(doc_id)
            if mode is None:
                continue
            n = 0
            if mode == "att":
                n = min(pages if pages is not None else rules["pages_per_document"], rules["pages_per_document"], left)
                left -= n
            out.append((doc_id, mode, n))
        return out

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
    photos = q.get("photos") if q.get("photos") in ("all", "none", "selected") else preset["photos"]
    photo_ids = frozenset(x.strip() for x in str(q.get("photo_ids") or "").split(",") if x.strip())
    docs = []
    for part in str(q.get("docs") or "").split(","):
        mode, _, doc_id = part.strip().partition(":")
        if mode in ("ref", "att") and doc_id and doc_id not in dict(docs):
            docs.append((doc_id, mode))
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
    cover = str(q.get("cover") or "").strip() or None
    return ReportConfig(preset["key"], preset["title"], sections, photos, notes, lo, hi, photo_ids, tuple(docs), cover)
