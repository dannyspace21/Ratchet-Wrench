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
from .models import Attachment, Entry, EntryPart, User, Vehicle, VehicleSpec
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

    def footer(self) -> None:
        if self.page_no() in self.placeholders:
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
    pdf.vehicle_title = title
    pdf.set_auto_page_break(True, margin=18)
    pdf.set_margins(16, 16, 16)
    pdf.alias_nb_pages()
    pdf.add_page()
    width = pdf.w - pdf.l_margin - pdf.r_margin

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
    for i, (label, value) in enumerate(summary):
        x = pdf.l_margin + (i % 2) * col
        if i % 2 == 0 and i:
            pdf.ln(7)
        pdf.set_x(x)
        pdf.set_font("Helvetica", "", 9)
        pdf.set_text_color(*MUTED)
        pdf.cell(36, 7, safe(label))
        pdf.set_font("Helvetica", "B", 10)
        pdf.set_text_color(*INK)
        pdf.cell(col - 36, 7, safe(value))
    pdf.ln(12)

    # ---- 3. Specs -------------------------------------------------------
    if not cfg.has("specs"):
        specs = None
    sources = load_catalog()["spec_sources"]
    order = {s["key"]: i for i, s in enumerate(load_catalog()["specs"])}
    if specs is not None:
        _specs(pdf, specs, sources, order, width)

    # ---- 4. Entries -----------------------------------------------------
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
            money(e.cost_cents or 0, currency), who]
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
