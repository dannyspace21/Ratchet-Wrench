"""
report.py — builds the downloadable "Vehicle History Report" PDF.

Layout (top to bottom):
  1. Logo, title, vehicle name, date generated
  2. Vehicle summary box + cost totals
  3. Specs table, each value with its source label (From VIN, ...)
  4. Every maintenance and repair entry in date order, each with its type
     icon, a clear heading, date / mileage / cost / who did it, details, and
     all photos attached to that entry
  5. Page numbers in the footer

Uses fpdf2, a maintained pure-Python PDF library.  Only our own sanitized
images (already stripped of metadata on upload) are embedded.
"""

from __future__ import annotations

import base64
import io
import re
from datetime import date
from pathlib import Path

from fpdf import FPDF
from sqlalchemy import select
from sqlalchemy.orm import Session

from .catalog import load_catalog, spec_label, type_label
from .config import asset_path
from .report_config import ReportConfig, from_query
from .models import Attachment, Entry, EntryPart, User, UserSettings, Vehicle, VehicleSpec
from .report_config import presets
from .uploads import file_path, run_pdf_worker

BRAND = (234, 88, 12)  # orange
INK = (17, 24, 39)
MUTED = (100, 116, 139)
LINE = (226, 232, 240)
MAINT = (13, 148, 136)  # teal for maintenance
REPAIR = (220, 38, 38)  # red for repairs
INSPECT = (37, 99, 235)  # blue for inspections
EXPENSE = (124, 58, 237)  # violet for ownership expenses
KIND_COLOR = {"maintenance": MAINT, "repair": REPAIR, "inspection": INSPECT, "expense": EXPENSE}
KIND_LABEL = {"maintenance": "Maintenance", "repair": "Repair", "inspection": "Inspection", "expense": "Ownership expense"}


def _repo_dir(name: str) -> Path:
    """Locate /icons or /brand — repo, Docker or desktop app."""
    return asset_path(name)


_REPLACEMENTS = {"—": "-", "–": "-", "‘": "'", "’": "'", "“": '"', "”": '"',
                 "•": "-", "…": "...", " ": " ", "→": "->"}


def safe(text) -> str:
    """The built-in PDF fonts only cover Latin-1; replace other characters."""
    text = "" if text is None else str(text)
    for a, b in _REPLACEMENTS.items():
        text = text.replace(a, b)
    return text.encode("latin-1", "replace").decode("latin-1")


def money(cents: int | None, currency: str = "USD") -> str:
    """1234567 -> '$12,345.67' (other currencies get their code)."""
    if cents is None:
        cents = 0  # no cost entered shows as $0.00
    symbol = "$" if currency == "USD" else currency + " "
    return f"{symbol}{cents / 100:,.2f}"


ORIGIN_LABEL = {"oem": "OEM", "aftermarket": "aftermarket"}


def breakdown_line(parts_cents: int | None, labor_cents: int | None, other_cents: int | None, currency: str = "USD") -> str:
    """"Parts $12.00 | Labor $40.00" — only what was itemized ("" if nothing was; a missing amount is never shown as $0.00).

    The phone's report (LocalReport.kt) builds the same lines; both are checked against catalog/entry_detail_tests.json."""
    items = (("Parts", parts_cents), ("Labor", labor_cents), ("Other", other_cents))
    return " | ".join(f"{label} {money(c, currency)}" for label, c in items if c is not None)


def part_line(name: str, brand: str, part_number: str, origin: str, quantity: int, unit_cost_cents: int | None,
              currency: str = "USD") -> str:
    """"2 x Brake pad set (Akebono, ACT1234, aftermarket) - $45.00 each" — exactly what the owner entered, nothing added."""
    text = f"{quantity} x {name}" if quantity and quantity > 1 else name
    details = [x for x in (brand.strip(), part_number.strip(), ORIGIN_LABEL.get(origin, "")) if x]
    if details:
        text += f" ({', '.join(details)})"
    if unit_cost_cents is not None:
        text += f" - {money(unit_cost_cents, currency)}" + (" each" if quantity and quantity > 1 else "")
    return text


def _svg_icon(key: str, color: tuple[int, int, int]) -> io.BytesIO | None:
    """Load a type icon and color it (fpdf2 doesn't know 'currentColor')."""
    path = _repo_dir("icons") / "types" / f"{key}.svg"
    if not path.is_file():
        path = _repo_dir("icons") / "types" / "custom.svg"
    if not path.is_file():
        return None
    hexcolor = "#%02x%02x%02x" % color
    svg = path.read_text(encoding="utf-8").replace("currentColor", hexcolor)
    svg = re.sub(r'<svg ', '<svg width="24" height="24" ', svg, count=1) if 'width="' not in svg else svg
    return io.BytesIO(svg.encode("utf-8"))


class HistoryPDF(FPDF):
    """FPDF with our footer (page numbers + app name)."""

    vehicle_title = ""

    placeholders: set[int] = set()  # pages that become pages of an attached document
    front = False  # the complete report starts with a cover (no footer) and a contents page (issue #86)
    toc_notes: dict[str, str] = {}  # contents page: the line under each section

    def footer(self) -> None:
        if self.page_no() in self.placeholders or (self.front and self.page_no() == 1):
            return
        self.set_y(-12)
        self.set_font("Helvetica", "", 8)
        self.set_text_color(*MUTED)
        self.cell(0, 6, safe(f"Ratchet Wrench - {self.vehicle_title}"), align="L")
        self.cell(0, 6, f"Page {self.page_no()} of {{nb}}", align="R")


def _day(d: date) -> str:
    return d.strftime("%B %d, %Y")


def build_report(db: Session, user: User, vehicle: Vehicle, currency: str = "USD", unit: str = "mi",
                 config: ReportConfig | None = None, progress=None) -> bytes:
    """Create the PDF and return its bytes.  No config = the complete report (the same as before #86).
    `progress(done, total)` is called after each record, for the phone's progress bar."""
    cfg = config or from_query({})
    unit = vehicle.mileage_unit or unit
    specs = db.scalars(select(VehicleSpec).where(VehicleSpec.vehicle_id == vehicle.id, VehicleSpec.deleted_at.is_(None))).all()
    entries = db.scalars(
        select(Entry).where(Entry.vehicle_id == vehicle.id, Entry.deleted_at.is_(None)).order_by(Entry.date, Entry.mileage)
    ).all()
    entries = [e for e in entries if cfg.includes(e.kind, e.date)]
    photos: dict[str, list[Attachment]] = {}
    for att in db.scalars(
        select(Attachment).where(Attachment.vehicle_id == vehicle.id, Attachment.deleted_at.is_(None), Attachment.has_file.is_(True))
    ).all():
        if att.entry_id and att.content_type in ("image/jpeg", "image/png") and cfg.photo_ok(att.id):
            photos.setdefault(att.entry_id, []).append(att)

    installed: dict[str, list[EntryPart]] = {}
    for ep in db.scalars(
        select(EntryPart).where(EntryPart.vehicle_id == vehicle.id, EntryPart.deleted_at.is_(None)).order_by(EntryPart.created_at)
    ).all():
        installed.setdefault(ep.entry_id, []).append(ep)

    title = vehicle.nickname or " ".join(str(x) for x in (vehicle.year, vehicle.make, vehicle.model) if x)
    full_name = " ".join(str(x) for x in (vehicle.year, vehicle.make, vehicle.model, vehicle.trim) if x)

    pdf = HistoryPDF(format="Letter")
    pdf.placeholders = set()
    pdf.toc_notes = {}
    pdf.front = cfg.front_matter
    pdf.vehicle_title = title
    pdf.set_auto_page_break(True, margin=18)
    pdf.set_margins(16, 16, 16)
    pdf.alias_nb_pages()
    width = pdf.w - pdf.l_margin - pdf.r_margin
    if pdf.front:
        settings = db.get(UserSettings, user.id)
        prepared = " ".join((settings.report_name if settings else "").split())
        n_photos = sum(len(photos.get(e.id, [])) for e in entries)
        _cover(pdf, db, vehicle, cfg, entries, full_name, prepared, currency, unit, width, n_photos)
        pdf.add_page()
        pdf.insert_toc_placeholder(lambda p, outline: _contents(p, outline, cfg, width, n_photos), pages=1, reset_page_indices=False)
        _notes_for_contents(pdf, cfg, entries, specs, photos)
    else:
        pdf.add_page()

    # ---- 1. Header ------------------------------------------------------
    logo = _repo_dir("brand") / "logo-mark.svg"
    if logo.is_file():
        pdf.image(str(logo), x=pdf.l_margin, y=14, w=14, h=14)
    pdf.set_xy(pdf.l_margin + 18, 14)
    pdf.set_font("Helvetica", "B", 18)
    pdf.set_text_color(*INK)
    pdf.cell(0, 8, safe(cfg.title), new_x="LEFT", new_y="NEXT")
    pdf.set_font("Helvetica", "", 10)
    pdf.set_text_color(*MUTED)
    span = f"  -  {_day(cfg.date_from) if cfg.date_from else 'start'} to {_day(cfg.date_to)}" if cfg.date_to else ""
    pdf.cell(0, 6, safe(f"{title}{span}  -  generated {date.today().strftime('%B %d, %Y')}"), new_x="LMARGIN", new_y="NEXT")
    pdf.ln(4)
    pdf.set_draw_color(*BRAND)
    pdf.set_line_width(0.8)
    pdf.line(pdf.l_margin, pdf.get_y(), pdf.l_margin + width, pdf.get_y())
    pdf.ln(5)

    # ---- 2. Summary -----------------------------------------------------
    _section(pdf, "Summary")
    cost = {k: sum(e.cost_cents or 0 for e in entries if e.kind == k) for k in KIND_LABEL}
    count = {k: sum(e.kind == k for e in entries) for k in KIND_LABEL}
    shown = [k for k in KIND_LABEL if cfg.has(k)]
    summary = [
        ("Vehicle", full_name or "-"),
        ("Nickname", vehicle.nickname or "-"),
        ("Type", "Motorcycle" if vehicle.kind == "motorcycle" else "Car"),
        ("VIN", vehicle.vin or "-"),
        ("Current mileage", f"{vehicle.current_mileage:,} {unit}" if vehicle.current_mileage is not None else "-"),
        ("Records", ", ".join(f"{count[k]} {KIND_LABEL[k].lower()}" for k in shown if count[k] or k in ("maintenance", "repair")) or "-"),
        *[(f"{KIND_LABEL[k] if k in ('inspection', 'expense') else k.title()} cost", money(cost[k], currency))
          for k in shown if k in ("maintenance", "repair") or count[k]],
        ("Total cost", money(sum(cost.values()), currency)),
    ]
    if not cfg.has("summary"):
        summary = [row for row in summary if row[0] in ("Vehicle", "VIN", "Current mileage")]
    pdf.set_font("Helvetica", "B", 13)
    pdf.set_text_color(*INK)
    pdf.cell(0, 8, "Summary", new_x="LMARGIN", new_y="NEXT")
    col = width / 2
    for row in range(0, len(summary), 2):
        top = pdf.get_y()
        bottom = top + 7
        for j, (label, value) in enumerate(summary[row:row + 2]):
            x = pdf.l_margin + j * col
            pdf.set_xy(x, top)
            pdf.set_font("Helvetica", "", 9)
            pdf.set_text_color(*MUTED)
            pdf.cell(42, 7, safe(label))
            pdf.set_text_color(*INK)
            pdf.set_font("Helvetica", "B", 10)
            if pdf.get_string_width(safe(value)) <= col - 44:
                pdf.cell(col - 42, 7, safe(value))
            else:  # a long value (e.g. the record counts) wraps instead of running off the page
                pdf.set_font("Helvetica", "B", 9)
                pdf.set_xy(x + 42, top + 1.2)
                pdf.multi_cell(col - 44, 4.6, safe(value), align="L", new_x="LMARGIN", new_y="NEXT")
                bottom = max(bottom, pdf.get_y() + 1)
        pdf.set_y(bottom)
    pdf.ln(5)

    # ---- 2b. Costs & metrics (issue #86): only when ticked -------------
    if cfg.has("metrics"):
        _metrics(pdf, entries, installed, currency, unit, width)

    # ---- 3. Specs -------------------------------------------------------
    if not cfg.has("specs"):
        specs = None
    sources = load_catalog()["spec_sources"]
    order = {s["key"]: i for i, s in enumerate(load_catalog()["specs"])}
    if specs is not None:
        _section(pdf, "Specifications")
        _specs(pdf, specs, sources, order, width)

    # ---- 4. Entries -----------------------------------------------------
    _section(pdf, "Service history")
    pdf.set_font("Helvetica", "B", 13)
    pdf.set_text_color(*INK)
    pdf.cell(0, 8, "Service history", new_x="LMARGIN", new_y="NEXT")
    if not entries:
        pdf.set_font("Helvetica", "I", 10)
        pdf.set_text_color(*MUTED)
        full = cfg.date_to is None and all(cfg.has(k) for k in KIND_LABEL)
        pdf.cell(0, 7, "No records yet." if full else "No records match these choices.", new_x="LMARGIN", new_y="NEXT")

    for n, e in enumerate(entries):
        _entry(pdf, e, cfg, photos, installed, width, unit, currency)
        if progress:
            progress(n + 1, len(entries))

    exhibits = _documents(db, pdf, vehicle, cfg, width) if cfg.docs else {}
    if pdf.front:
        _about(pdf, cfg, width)

    out = bytes(pdf.output())
    return _insert_exhibits(out, exhibits) if exhibits else out


DOC_LIMIT_PAGES = 5000  # a document this long is still listed; its first pages can be attached


def _documents(db: Session, pdf: "HistoryPDF", vehicle: Vehicle, cfg: ReportConfig, width: float) -> dict[int, bytes]:
    """Supporting documents (issue #86): a list of the chosen ones, then each attached one as an exhibit.
    Returns {first placeholder page number: PDF bytes of the pages that go there}."""
    rules = presets()["documents"]
    labels = rules["categories"]
    docs = db.scalars(select(Attachment).where(
        Attachment.vehicle_id == vehicle.id, Attachment.deleted_at.is_(None), Attachment.has_file.is_(True),
        Attachment.category.in_(list(labels))).order_by(Attachment.created_at, Attachment.id)).all()
    by_id = {d.id: d for d in docs}
    plan = cfg.plan_documents([(d.id, 1 if d.content_type.startswith("image/") else d.page_count) for d in docs])
    if not plan:
        return {}
    # Read the attached PDFs first (in the sandboxed helper), so the list says what really went in.
    pages: dict[str, bytes] = {}
    got: dict[str, int] = {}
    for doc_id, mode, n in plan:
        d = by_id[doc_id]
        if mode != "att" or d.content_type != "application/pdf":
            continue
        try:
            res = run_pdf_worker(file_path(d.stored_name).read_bytes(), "pages", DOC_LIMIT_PAGES, keep=n)
            pages[doc_id] = base64.b64decode(res["pdf"])
            got[doc_id] = int(res["kept"])
        except Exception:
            got[doc_id] = 0  # can't be read: listed only
    pdf.add_page()
    _section(pdf, "Supporting documents")
    pdf.set_font("Helvetica", "B", 13)
    pdf.set_text_color(*INK)
    pdf.cell(0, 8, "Supporting documents", new_x="LMARGIN", new_y="NEXT")
    pdf.set_font("Helvetica", "", 9)
    pdf.set_text_color(*MUTED)
    pdf.multi_cell(width, 5, "Documents the owner chose to include. Attached ones follow this list as exhibits; listed ones are kept in Ratchet Wrench.",
                   new_x="LMARGIN", new_y="NEXT")
    pdf.ln(2)
    exhibit = 0
    rows = []
    for doc_id, mode, n in plan:
        d = by_id[doc_id]
        name = d.caption or d.original_name or labels.get(d.category, "Document")
        total = 1 if d.content_type.startswith("image/") else d.page_count
        if mode == "att" and d.content_type.startswith("image/"):
            exhibit += 1
            how = f"Attached as Exhibit {exhibit}"
        elif mode == "att" and got.get(doc_id):
            exhibit += 1
            k = got[doc_id]
            how = (f"Attached as Exhibit {exhibit} ({k} page{'s' if k != 1 else ''})" if not total or k >= total
                   else f"Attached as Exhibit {exhibit} (first {k} of {total} pages; the rest is kept in Ratchet Wrench)")
        elif mode == "att":
            how = "Listed only: the file couldn't be read, so it isn't attached"
        else:
            how = "Listed only: kept in Ratchet Wrench"
        rows.append((d, name, total, how, exhibit if how.startswith("Attached") else None))
    for d, name, total, how, _ in rows:
        if pdf.get_y() > pdf.h - 40:
            pdf.add_page()
        pdf.set_draw_color(*LINE)
        pdf.line(pdf.l_margin, pdf.get_y(), pdf.l_margin + width, pdf.get_y())
        pdf.ln(2)
        pdf.set_font("Helvetica", "B", 10)
        pdf.set_text_color(*INK)
        pdf.multi_cell(width, 5, safe(name), new_x="LMARGIN", new_y="NEXT")
        pdf.set_font("Helvetica", "", 9)
        pdf.set_text_color(*MUTED)
        added = d.created_at.strftime("%b %d, %Y") if d.created_at else ""
        size = "image" if d.content_type.startswith("image/") else (f"{total} page{'s' if total != 1 else ''}" if total else "PDF")
        pdf.multi_cell(width, 5, safe("   |   ".join(x for x in (labels.get(d.category, "Document"), f"added {added}" if added else "", size) if x)),
                       new_x="LMARGIN", new_y="NEXT")
        pdf.set_text_color(*INK)
        pdf.multi_cell(width, 5, safe(how), new_x="LMARGIN", new_y="NEXT")
        pdf.ln(2)
    # The exhibits: a title page for each; an image goes on it, a PDF's pages follow it.
    inserts: dict[int, bytes] = {}
    for d, name, _total, _how, number in rows:
        if number is None:
            continue
        pdf.add_page()
        _section(pdf, f"Exhibit {number} - {name}", level=1)
        pdf.set_font("Helvetica", "B", 16)
        pdf.set_text_color(*INK)
        pdf.cell(0, 9, f"Exhibit {number}", new_x="LMARGIN", new_y="NEXT")
        pdf.set_font("Helvetica", "", 10)
        pdf.set_text_color(*MUTED)
        pdf.multi_cell(width, 6, safe(name), new_x="LMARGIN", new_y="NEXT")
        pdf.ln(4)
        if d.content_type.startswith("image/"):
            ratio = (d.height / d.width) if d.width and d.height else 1.3
            w = width
            h = min(w * ratio, pdf.h - pdf.get_y() - 20)
            try:
                pdf.image(str(file_path(d.stored_name)), x=pdf.l_margin, y=pdf.get_y(), w=h / ratio, h=h)
            except Exception:
                pdf.cell(0, 7, "The image couldn't be read.", new_x="LMARGIN", new_y="NEXT")
        else:
            pdf.cell(0, 7, f"{got[d.id]} page{'s' if got[d.id] != 1 else ''} follow.", new_x="LMARGIN", new_y="NEXT")
            first = pdf.page_no() + 1
            for _ in range(got[d.id]):
                pdf.add_page()
                pdf.placeholders.add(pdf.page_no())
            inserts[first] = pages[d.id]
    return inserts


def _insert_exhibits(report: bytes, inserts: dict[int, bytes]) -> bytes:
    """Put each attached document's pages in place of its blank placeholder pages."""
    from pypdf import PdfReader, PdfWriter

    main = PdfReader(io.BytesIO(report))
    writer = PdfWriter()
    skip = 0
    for number, page in enumerate(main.pages, start=1):
        if number in inserts:
            doc = PdfReader(io.BytesIO(inserts[number]))
            for p in doc.pages:
                writer.add_page(p)
            skip = len(doc.pages) - 1
            continue
        if skip:
            skip -= 1
            continue
        writer.add_page(page)
    out = io.BytesIO()
    writer.write(out)
    return out.getvalue()


# ---- Cover, contents and "About this report" (issue #86): the complete report only ----------

def _section(pdf, name: str, level: int = 0) -> None:
    """Mark where a section starts, for the contents page (and the PDF's bookmarks)."""
    if not pdf.front:
        return
    if level == 0 and pdf.get_y() > pdf.h - 40:
        pdf.add_page()
    pdf.start_section(safe(name)[:120], level)


def _cover_photo(db, vehicle, cfg) -> Path | None:
    """The chosen cover photo, else the vehicle's own photo; "none" = no photo."""
    if cfg.cover == "none":
        return None
    att = db.get(Attachment, cfg.cover or vehicle.photo_attachment_id or "")
    if (att is None or att.vehicle_id != vehicle.id or att.deleted_at is not None or not att.has_file
            or att.content_type not in ("image/jpeg", "image/png")):
        return None
    path = file_path(att.stored_name)
    return path if path.is_file() else None


def _span(entries) -> str:
    if not entries:
        return ""
    lo, hi = min(e.date for e in entries), max(e.date for e in entries)
    return lo.strftime("%b %Y") if (lo.year, lo.month) == (hi.year, hi.month) else f"{lo.strftime('%b %Y')} - {hi.strftime('%b %Y')}"


def _cover(pdf, db, vehicle, cfg, entries, full_name, prepared, currency, unit, width, n_photos) -> None:
    pdf.add_page()
    pdf.set_auto_page_break(False)
    left = pdf.l_margin
    pdf.set_fill_color(*BRAND)
    pdf.rect(0, 0, pdf.w, 6, style="F")
    logo = _repo_dir("brand") / "logo-mark.svg"
    if logo.is_file():
        pdf.image(str(logo), x=left, y=22, w=18, h=18)
    pdf.set_xy(left + 22, 24)
    pdf.set_font("Helvetica", "B", 12)
    pdf.set_text_color(*INK)
    pdf.cell(0, 6, "Ratchet Wrench")
    pdf.set_xy(left + 22, 30)
    pdf.set_font("Helvetica", "", 9)
    pdf.set_text_color(*MUTED)
    pdf.cell(0, 5, "Vehicle records report")
    pdf.set_xy(left, 58)
    pdf.set_font("Helvetica", "", 11)
    pdf.set_text_color(*BRAND)
    pdf.cell(0, 6, safe(cfg.title.upper()), new_x="LMARGIN", new_y="NEXT")
    pdf.set_font("Helvetica", "B", 28)
    pdf.set_text_color(*INK)
    pdf.multi_cell(width, 13, safe(full_name or vehicle.nickname or "Vehicle"), new_x="LMARGIN", new_y="NEXT")
    pdf.set_font("Helvetica", "", 12)
    pdf.set_text_color(*MUTED)
    if vehicle.vin:
        pdf.cell(0, 7, safe(f"VIN  {vehicle.vin}"), new_x="LMARGIN", new_y="NEXT")
    if prepared:  # left out entirely when no name is set
        pdf.set_font("Helvetica", "", 10.5)
        pdf.cell(0, 7, safe(f"Prepared by {prepared}"), new_x="LMARGIN", new_y="NEXT")
    y = pdf.get_y() + 8
    photo = _cover_photo(db, vehicle, cfg)
    if photo is not None:
        box_h = pdf.h - 80 - y
        try:
            pdf.image(str(photo), x=left, y=y, w=width, h=box_h, keep_aspect_ratio=True)
            y += box_h + 8
        except Exception:
            pass
    else:
        y += 6
    known = [e.cost_cents for e in entries if e.cost_cents is not None]
    facts = [
        ("Current mileage", f"{vehicle.current_mileage:,} {unit}" if vehicle.current_mileage is not None else "-"),
        ("Records", f"{len(entries)}" + (f", {_span(entries)}" if entries else "")),
        ("Recorded spending", money(sum(known), currency) if known else "No costs recorded"),
        ("Report date", date.today().strftime("%B %d, %Y")),
    ]
    shares = (0.22, 0.32, 0.22, 0.24)
    x = left
    for (label, value), share in zip(facts, shares, strict=True):
        pdf.set_xy(x, y)
        pdf.set_font("Helvetica", "", 8.5)
        pdf.set_text_color(*MUTED)
        pdf.cell(width * share, 5, label)
        pdf.set_xy(x, y + 6)
        pdf.set_font("Helvetica", "B", 12)
        pdf.set_text_color(*INK)
        pdf.cell(width * share, 6, safe(value))
        x += width * share
    pdf.set_draw_color(*LINE)
    pdf.set_line_width(0.2)
    pdf.line(left, y + 17, left + width, y + 17)
    pdf.set_xy(left, y + 20)
    pdf.set_font("Helvetica", "", 8.5)
    pdf.set_text_color(*MUTED)
    pdf.multi_cell(width, 4.5, safe(_covers_line(cfg, n_photos)), align="L", new_x="LMARGIN", new_y="NEXT")
    pdf.set_xy(left, pdf.h - 24)
    pdf.multi_cell(width, 4.2, "Kept by the owner in Ratchet Wrench. Please read \"About this report\" at the end for what the records "
                   "are based on and what they don't show.", align="L")
    pdf.set_auto_page_break(True, margin=18)


def _dates_text(cfg) -> str:
    if not cfg.date_to:
        return "all records"
    return f"{_day(cfg.date_from) if cfg.date_from else 'the first record'} to {_day(cfg.date_to)}"


def _covers_line(cfg, n_photos) -> str:
    parts = []
    if cfg.has("specs"):
        parts.append("specifications")
    parts.append("service history")
    if n_photos:
        parts.append("photos")
    if cfg.has("metrics"):
        parts.append("costs & metrics")
    if cfg.docs:
        parts.append(f"{len(cfg.docs)} supporting document{'s' if len(cfg.docs) != 1 else ''}")
    covers = "Covers all records." if not cfg.date_to else f"Covers {_dates_text(cfg)}."
    return f"{covers} Includes {', '.join(parts[:-1]) + ' and ' + parts[-1] if len(parts) > 1 else parts[0]}."


def _notes_for_contents(pdf, cfg, entries, specs, photos) -> None:
    count = {k: sum(e.kind == k for e in entries) for k in KIND_LABEL}
    kinds = ", ".join(f"{count[k]} {KIND_LABEL[k].lower().replace('ownership ', '')}" for k in KIND_LABEL if count[k])
    pdf.toc_notes = {
        "Summary": "Vehicle, mileage and cost totals",
        "Costs & metrics": "Spending by type, category and year; cost per mile",
        "Specifications": f"{len(specs)} value{'s' if len(specs) != 1 else ''}, each with where it came from",
        "Service history": f"{len(entries)} record{'s' if len(entries) != 1 else ''}" + (f": {kinds}" if kinds else ""),
        "Supporting documents": f"{len(cfg.docs)} document{'s' if len(cfg.docs) != 1 else ''}",
        "About this report": "What the records are based on and what they don't show",
    }


def _contents(pdf, outline, cfg, width, n_photos) -> None:
    pdf.set_auto_page_break(False)
    pdf.set_xy(pdf.l_margin, 20)
    pdf.set_font("Helvetica", "B", 18)
    pdf.set_text_color(*INK)
    pdf.cell(0, 10, "Contents", new_x="LMARGIN", new_y="NEXT")
    pdf.set_fill_color(*BRAND)
    pdf.rect(pdf.l_margin, pdf.get_y() + 1, width, 0.8, style="F")
    pdf.ln(7)
    shown = 0
    for sec in outline:
        if pdf.get_y() > pdf.h - 70:
            break  # one page; a very long exhibit list stops here (every exhibit is also on the Supporting documents page)
        sub = sec.level > 0
        name = sec.name
        indent = 8 if sub else 0
        pdf.set_x(pdf.l_margin + indent)
        pdf.set_font("Helvetica", "" if sub else "B", 10.5 if sub else 12)
        pdf.set_text_color(*INK)
        tw = min(pdf.get_string_width(name), width - indent - 30)
        pdf.cell(tw, 8, name)
        pdf.set_font("Helvetica", "", 10)
        pdf.set_text_color(*LINE)
        room = width - indent - tw - 14
        dots = max(0, int(room / pdf.get_string_width(". ")))
        pdf.cell(room + 2, 8, ". " * dots)
        pdf.set_font("Helvetica", "B", 11)
        pdf.set_text_color(*INK)
        pdf.cell(12, 8, str(sec.page_number), align="R", new_x="LMARGIN", new_y="NEXT")
        note = pdf.toc_notes.get(name)
        if note:
            pdf.set_x(pdf.l_margin + indent)
            pdf.set_font("Helvetica", "", 8.5)
            pdf.set_text_color(*MUTED)
            pdf.cell(0, 4.5, safe(note), new_x="LMARGIN", new_y="NEXT")
        pdf.ln(2.5)
        shown += 1
    # How the report was set up.
    labels = {s["key"]: s["label"] for s in presets()["sections"]}
    left_out = [labels[k] for k in labels if not cfg.has(k)]
    photos = {"all": f"all ({n_photos})" if n_photos else "all", "none": "none", "selected": f"{n_photos} chosen"}[cfg.photos]
    text = (f"Started from: {cfg.title}.  Dates: {_dates_text(cfg)}.  Photos: {photos}.  Owner's notes: "
            f"{'included' if cfg.notes else 'left out'}.\nLeft out: {', '.join(left_out) if left_out else 'nothing'}.")
    pdf.ln(5)
    y = pdf.get_y()
    pdf.set_fill_color(248, 250, 252)
    pdf.set_draw_color(*LINE)
    pdf.set_line_width(0.2)
    pdf.set_xy(pdf.l_margin + 4, y + 3)
    pdf.set_font("Helvetica", "B", 9.5)
    pdf.set_text_color(*INK)
    pdf.cell(0, 5, "Report choices", new_x="LMARGIN", new_y="NEXT")
    pdf.set_x(pdf.l_margin + 4)
    pdf.set_font("Helvetica", "", 8.5)
    pdf.set_text_color(*MUTED)
    pdf.multi_cell(width - 8, 4.6, safe(text), align="L", new_x="LMARGIN", new_y="NEXT")
    pdf.rect(pdf.l_margin, y, width, pdf.get_y() - y + 3)
    pdf.set_auto_page_break(True, margin=18)


ABOUT = [
    ("Where the records come from",
     "The records were entered by the owner in Ratchet Wrench, or imported from a Carfax report (marked \"Imported from Carfax\"). "
     "Ratchet Wrench has not inspected the vehicle and does not check that the work was done as described."),
    ("Specifications",
     "Each value says where it came from: the VIN (decoded by the U.S. NHTSA), the door sticker, the owner's manual, or the owner. "
     "Values from the VIN describe the model as built, not this vehicle's current state."),
    ("Costs",
     "Amounts are as entered. A record with no cost says \"cost not recorded\" and is not counted as $0.00. Parts listed on a record "
     "are part of its total and are not added again."),
    ("Calculated figures",
     "Cost per mile and average cost per year are worked out from the records in this report only. Each figure shows how it was "
     "calculated; it is left out when there are too few records to give a fair number."),
    ("What this report doesn't show",
     "Work that was never recorded, accidents or damage not entered by the owner, open recalls after the report date, and anything "
     "outside the dates chosen for this report ({dates})."),
    ("Supporting documents",
     "Attached pages are copies of the owner's files; at most {per} pages per document and {total} in all. Links and form fields in "
     "attached files are removed."),
]


def _about(pdf, cfg, width) -> None:
    """The limitations statement: the last page of the complete report."""
    pdf.add_page()
    _section(pdf, "About this report")
    pdf.set_font("Helvetica", "B", 18)
    pdf.set_text_color(*INK)
    pdf.cell(0, 10, "About this report", new_x="LMARGIN", new_y="NEXT")
    pdf.set_fill_color(*BRAND)
    pdf.rect(pdf.l_margin, pdf.get_y() + 1, width, 0.8, style="F")
    pdf.ln(7)
    rules = presets()["documents"]
    for head, body in ABOUT:
        if head == "Supporting documents" and not cfg.docs:
            continue
        pdf.set_font("Helvetica", "B", 10.5)
        pdf.set_text_color(*INK)
        pdf.cell(0, 6, head, new_x="LMARGIN", new_y="NEXT")
        pdf.set_font("Helvetica", "", 9.5)
        pdf.set_text_color(55, 65, 81)
        pdf.multi_cell(width, 5, safe(body.format(dates=_dates_text(cfg), per=rules["pages_per_document"], total=rules["pages_total"])),
                       align="L", new_x="LMARGIN", new_y="NEXT")
        pdf.ln(3)
    pdf.set_draw_color(*LINE)
    pdf.set_line_width(0.2)
    pdf.line(pdf.l_margin, pdf.get_y(), pdf.l_margin + width, pdf.get_y())
    pdf.ln(3)
    pdf.set_font("Helvetica", "", 8.5)
    pdf.set_text_color(*MUTED)
    pdf.multi_cell(width, 4.5, f"Generated by Ratchet Wrench on {date.today().strftime('%B %d, %Y')}. This report is information from the "
                   "owner's records, not a warranty, inspection or appraisal.", align="L")


REASONS = {
    "none": "no service records in this report",
    "miles": "needs at least two mileage readings {min_miles:,} {unit} apart",
    "costs": "too many records have no cost ({missing} of {count})",
    "days": "the records cover less than a year",
}


def _metrics(pdf, entries, installed, currency, unit, width) -> None:
    """The "Costs & metrics" page: figures from report_metrics.py, each with what it is based on."""
    from .report_metrics import Rec, compute

    catalog = load_catalog()
    rules = catalog["report"]["metrics"]
    m = compute([Rec(e.kind, e.type_key, e.date, e.mileage, e.cost_cents) for e in entries], catalog)
    if pdf.get_y() > pdf.h - 90:
        pdf.add_page()
    _section(pdf, "Costs & metrics")
    pdf.set_font("Helvetica", "B", 13)
    pdf.set_text_color(*INK)
    pdf.cell(0, 8, "Costs & metrics", new_x="LMARGIN", new_y="NEXT")
    pdf.set_font("Helvetica", "", 9)
    pdf.set_text_color(*MUTED)
    span = f" from {_day(m.first)} to {_day(m.last)}" if m.first else ""
    pdf.multi_cell(width, 5, safe(f"Calculated from the {m.service.count} service record{'s' if m.service.count != 1 else ''} in this report{span}. "
                                  "Totals count only records with a recorded cost: a missing cost is never counted as $0.00, and parts listed "
                                  "on a record are part of its total, not added again. Ownership expenses are shown separately."),
                   new_x="LMARGIN", new_y="NEXT")
    pdf.ln(2)
    # Cards: one per kind with records, then other expenses.
    cards = [(KIND_LABEL[k] if k != "expense" else "Other expenses", m.by_kind[k]) for k in KIND_LABEL if k in m.by_kind]
    cw = (width - 4 * (len(cards) - 1)) / max(1, len(cards))
    top = pdf.get_y()
    pdf.set_line_width(0.2)
    for i, (label, t) in enumerate(cards):
        x = pdf.l_margin + i * (cw + 4)
        pdf.set_draw_color(*LINE)
        pdf.rect(x, top, cw, 20)
        pdf.set_xy(x + 2, top + 1.5)
        pdf.set_font("Helvetica", "", 8)
        pdf.set_text_color(*MUTED)
        pdf.cell(cw - 4, 4, safe(label))
        pdf.set_xy(x + 2, top + 6)
        pdf.set_font("Helvetica", "B", 12)
        pdf.set_text_color(*INK)
        pdf.cell(cw - 4, 6, money(t.total, currency) if t.with_cost else "No cost recorded")
        pdf.set_xy(x + 2, top + 13)
        pdf.set_font("Helvetica", "", 7.5)
        pdf.set_text_color(*MUTED)
        pdf.cell(cw - 4, 4, safe(f"{t.with_cost} of {t.count} record{'s' if t.count != 1 else ''} with a cost"))
    if cards:
        pdf.set_y(top + 24)

    def table(title, rows, bar_of=None):
        if not rows:
            return
        if pdf.get_y() > pdf.h - 50:
            pdf.add_page()
        pdf.set_font("Helvetica", "B", 10.5)
        pdf.set_text_color(*INK)
        pdf.cell(0, 7, title, new_x="LMARGIN", new_y="NEXT")
        biggest = max((r[3] for r in rows), default=0) or 1
        for label, count, with_cost, total in rows:
            if pdf.get_y() > pdf.h - 25:
                pdf.add_page()
            y = pdf.get_y()
            pdf.set_font("Helvetica", "", 9)
            pdf.set_text_color(*INK)
            pdf.cell(width * 0.30, 6, safe(label))
            bar_w = width * 0.30 * total / biggest
            if bar_w > 0:
                pdf.set_fill_color(*BRAND)
                pdf.rect(pdf.l_margin + width * 0.30, y + 1.5, bar_w, 3, style="F")
            pdf.set_x(pdf.l_margin + width * 0.62)
            pdf.set_text_color(*MUTED)
            pdf.cell(width * 0.20, 6, safe(f"{with_cost} of {count} with a cost"))
            pdf.set_text_color(*INK)
            pdf.set_font("Helvetica", "B", 9)
            pdf.cell(width * 0.18, 6, money(total, currency) if with_cost else "not recorded", align="R", new_x="LMARGIN", new_y="NEXT")
        pdf.ln(2)

    table("Service spending by category", [(label, *t.row()) for _, label, t in m.by_group])
    table("Service spending by year", [(str(y), *t.row()) for y, t in m.by_year])

    # Calculated values, each with its basis or the reason it isn't shown.
    if pdf.get_y() > pdf.h - 40:
        pdf.add_page()
    pdf.set_font("Helvetica", "B", 10.5)
    pdf.set_text_color(*INK)
    pdf.cell(0, 7, "Calculated values", new_x="LMARGIN", new_y="NEXT")
    missing = m.service.count - m.service.with_cost
    why = {k: v.format(min_miles=rules["min_miles"], unit=unit, missing=missing, count=m.service.count) for k, v in REASONS.items()}
    if m.per_mile_tenths_cent is not None:
        driven = m.miles[1] - m.miles[0]
        value = f"{m.per_mile_tenths_cent / 10:.1f} cents per {unit}"
        basis = f"{money(m.service.total, currency)} of service spending / {driven:,} {unit} between the lowest and highest readings ({m.miles[0]:,} to {m.miles[1]:,})"
    else:
        value, basis = "Not shown", why[m.per_mile_reason]
    calc = [("Service cost per " + ("mile" if unit == "mi" else unit), value, basis)]
    if m.per_year_cents is not None:
        calc.append(("Average service cost per year", money(m.per_year_cents, currency),
                     f"{money(m.service.total, currency)} over {(m.last - m.first).days:,} days ({_day(m.first)} to {_day(m.last)})"))
    else:
        calc.append(("Average service cost per year", "Not shown", why[m.per_year_reason]))
    for label, value, basis in calc:
        pdf.set_font("Helvetica", "", 9)
        pdf.set_text_color(*INK)
        pdf.cell(width * 0.36, 6, safe(label))
        pdf.set_font("Helvetica", "B", 9.5)
        pdf.cell(0, 6, safe(value), new_x="LMARGIN", new_y="NEXT")
        pdf.set_x(pdf.l_margin + width * 0.36)
        pdf.set_font("Helvetica", "", 8)
        pdf.set_text_color(*MUTED)
        pdf.multi_cell(width * 0.64, 4.5, safe("Calculated: " + basis), new_x="LMARGIN", new_y="NEXT")
        pdf.ln(1)

    # Mileage readings over time, as a simple line with the readings listed under it.
    pts = sorted((e.date, e.mileage) for e in entries if e.mileage is not None and e.kind in ("maintenance", "repair", "inspection"))
    if len(pts) >= 2:
        if pdf.get_y() > pdf.h - 60:
            pdf.add_page()
        pdf.ln(2)
        pdf.set_font("Helvetica", "B", 10.5)
        pdf.set_text_color(*INK)
        pdf.cell(0, 7, "Mileage over time", new_x="LMARGIN", new_y="NEXT")
        x0, y0, w, h = pdf.l_margin + 18, pdf.get_y() + 2, width - 22, 30
        d0, d1 = pts[0][0].toordinal(), pts[-1][0].toordinal()
        lo, hi = min(p[1] for p in pts), max(p[1] for p in pts)
        pdf.set_draw_color(*LINE)
        pdf.rect(x0, y0, w, h)
        pdf.set_font("Helvetica", "", 7)
        pdf.set_text_color(*MUTED)
        pdf.set_xy(pdf.l_margin, y0 - 1)
        pdf.cell(17, 4, f"{hi:,}", align="R")
        pdf.set_xy(pdf.l_margin, y0 + h - 3)
        pdf.cell(17, 4, f"{lo:,}", align="R")
        pdf.set_draw_color(*BRAND)
        pdf.set_line_width(0.6)
        xy = [(x0 + w * ((d.toordinal() - d0) / max(1, d1 - d0)), y0 + h - h * ((mi - lo) / max(1, hi - lo))) for d, mi in pts]
        for (ax, ay), (bx, by) in zip(xy, xy[1:], strict=False):
            pdf.line(ax, ay, bx, by)
        pdf.set_line_width(0.2)
        pdf.set_xy(x0, y0 + h + 1)
        pdf.cell(w / 2, 4, _day(pts[0][0]))
        pdf.cell(w / 2, 4, _day(pts[-1][0]), align="R", new_x="LMARGIN", new_y="NEXT")
        pdf.set_y(y0 + h + 7)

    if m.repeats:
        if pdf.get_y() > pdf.h - 30:
            pdf.add_page()
        pdf.set_font("Helvetica", "B", 10.5)
        pdf.set_text_color(*INK)
        pdf.cell(0, 7, "Repairs done more than once", new_x="LMARGIN", new_y="NEXT")
        pdf.set_font("Helvetica", "", 9)
        for key, n, days in m.repeats:
            pdf.multi_cell(width, 5, safe(f"{type_label(key)}: {n} times ({', '.join(d.strftime('%b %d, %Y') for d in days)})"),
                           new_x="LMARGIN", new_y="NEXT")
        pdf.ln(2)

    # Parts installed (component replacement history), from the parts listed on the records.
    parts = [(e, p) for e in entries for p in installed.get(e.id, [])]
    if parts:
        if pdf.get_y() > pdf.h - 30:
            pdf.add_page()
        pdf.set_font("Helvetica", "B", 10.5)
        pdf.set_text_color(*INK)
        pdf.cell(0, 7, "Parts installed", new_x="LMARGIN", new_y="NEXT")
        for e, p in parts:
            if pdf.get_y() > pdf.h - 20:
                pdf.add_page()
            pdf.set_font("Helvetica", "", 9)
            pdf.set_text_color(*INK)
            pdf.cell(width * 0.55, 5.5, safe(part_line(p.name, p.brand, p.part_number, p.origin, p.quantity, p.unit_cost_cents, currency)))
            pdf.set_text_color(*MUTED)
            pdf.cell(0, 5.5, safe("   |   ".join(x for x in (e.date.strftime("%b %d, %Y"), f"{e.mileage:,} {unit}" if e.mileage is not None else "") if x)),
                     new_x="LMARGIN", new_y="NEXT")
    pdf.ln(4)


def _specs(pdf, specs, sources, order, width) -> None:
    specs = sorted((s for s in specs if s.value), key=lambda s: order.get(s.key, 999))
    pdf.set_font("Helvetica", "B", 13)
    pdf.cell(0, 8, "Specifications", new_x="LMARGIN", new_y="NEXT")
    if not specs:
        pdf.set_font("Helvetica", "I", 10)
        pdf.set_text_color(*MUTED)
        pdf.cell(0, 7, "No specs recorded yet.", new_x="LMARGIN", new_y="NEXT")
    for i, s in enumerate(specs):
        if i % 2 == 0:
            pdf.set_fill_color(248, 250, 252)
        else:
            pdf.set_fill_color(255, 255, 255)
        pdf.set_font("Helvetica", "", 9)
        pdf.set_text_color(*MUTED)
        pdf.cell(width * 0.42, 7, safe(spec_label(s.key)), fill=True)
        pdf.set_font("Helvetica", "B", 10)
        pdf.set_text_color(*INK)
        pdf.cell(width * 0.36, 7, safe(s.value), fill=True)
        pdf.set_font("Helvetica", "", 8)
        pdf.set_text_color(*MUTED)
        pdf.cell(width * 0.22, 7, safe(sources.get(s.source, s.source)), fill=True, align="R", new_x="LMARGIN", new_y="NEXT")
    pdf.ln(6)


def _entry(pdf, e, cfg, photos, installed, width, unit, currency) -> None:
    """One record: icon, heading, date / mileage / cost / who, details and photos."""
    if pdf.get_y() > pdf.h - 60:
        pdf.add_page()
    color = KIND_COLOR.get(e.kind, MAINT)
    top = pdf.get_y()
    pdf.set_draw_color(*LINE)
    pdf.set_line_width(0.3)
    pdf.line(pdf.l_margin, top, pdf.l_margin + width, top)
    pdf.ln(3)
    y = pdf.get_y()
    icon = _svg_icon(e.type_key, color)
    if icon is not None:
        try:
            pdf.image(icon, x=pdf.l_margin, y=y, w=9, h=9)
        except Exception:
            pass
    pdf.set_xy(pdf.l_margin + 12, y)
    name = e.custom_type if (e.type_key == "custom" and e.custom_type) else type_label(e.type_key)
    pdf.set_font("Helvetica", "B", 12)
    pdf.set_text_color(*INK)
    pdf.cell(width - 50, 6, safe(name))
    pdf.set_font("Helvetica", "B", 8)
    pdf.set_text_color(*color)
    pdf.cell(38, 6, KIND_LABEL.get(e.kind, "Maintenance").upper(), align="R", new_x="LMARGIN", new_y="NEXT")
    pdf.set_x(pdf.l_margin + 12)
    pdf.set_font("Helvetica", "", 9)
    pdf.set_text_color(*MUTED)
    who = f"Shop: {e.shop_name}" if e.performed_by == "shop" and e.shop_name else ("Shop" if e.performed_by == "shop" else "DIY")
    meta = [e.date.strftime("%b %d, %Y"), f"{e.mileage:,} {unit}" if e.mileage is not None else None,
            money(e.cost_cents, currency) if e.cost_cents is not None else "cost not recorded", who,
            "Imported from Carfax" if e.source == "carfax" else None]
    pdf.cell(0, 5, safe("   |   ".join(m for m in meta if m)), new_x="LMARGIN", new_y="NEXT")
    pdf.ln(1)
    text_x = pdf.l_margin + 12
    lines = [("", e.description), ("Parts: ", e.parts_used)]
    if cfg.has("parts"):
        lines += [("Installed: ", part_line(p.name, p.brand, p.part_number, p.origin, p.quantity, p.unit_cost_cents, currency))
                  for p in installed.get(e.id, [])]
        lines += [("Cost breakdown: ", breakdown_line(e.parts_cost_cents, e.labor_cost_cents, e.other_cost_cents, currency))]
    if cfg.notes:
        lines += [("Notes: ", e.notes)]
    for label, value in lines:
        if value:
            pdf.set_x(text_x)
            pdf.set_font("Helvetica", "B" if label else "", 9.5)
            pdf.set_text_color(*INK)
            pdf.multi_cell(width - 12, 5, safe(label + value), new_x="LMARGIN", new_y="NEXT")
    # Photos, two per row.
    pics = photos.get(e.id, [])
    if pics:
        pdf.ln(2)
        pic_w = (width - 12 - 6) / 2
        for i, att in enumerate(pics):
            ratio = (att.height / att.width) if att.width and att.height else 0.75
            pic_h = min(pic_w * ratio, 70)
            w = pic_h / ratio
            if i % 2 == 0:
                if pdf.get_y() + pic_h > pdf.h - 20:
                    pdf.add_page()
                row_y = pdf.get_y()
            x = text_x + (i % 2) * (pic_w + 6)
            try:
                pdf.image(str(file_path(att.stored_name)), x=x, y=row_y, w=w, h=pic_h)
            except Exception:
                pass
            if i % 2 == 1 or i == len(pics) - 1:
                pdf.set_y(row_y + pic_h + 3)
    pdf.ln(3)
