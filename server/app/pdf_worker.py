"""
pdf_worker.py — a tiny helper program that opens ONE untrusted PDF.

It is started by uploads.run_pdf_worker() as a separate process with strict
memory, CPU and time limits.  If a malicious PDF makes the parser misbehave,
only this throw-away process is affected — never the main server.

Input : the PDF bytes on standard input.
Args  : mode ("info", "text", "layout" or "pages") and the maximum allowed page count;
        "pages" also takes how many pages to keep.
Output: one JSON object on standard output, e.g. {"pages": 3, "text": [...]}.
        "layout" also returns where each piece of text sits on the page
        ({"w": page width, "items": [[x, y, text], ...]}), which is needed
        for reports printed from a web page in two columns.

The parser is pypdf, a widely used, actively maintained pure-Python library.
It only reads text; it never runs JavaScript or opens embedded files.
"""

import hashlib
import io
import json
import re
import sys

MAX_TEXT_CHARS_PER_PAGE = 20_000
MAX_ITEMS_PER_PAGE = 4_000      # text pieces with positions ("layout" mode)
MAX_ITEM_CHARS = 300


def _page_layout(page) -> dict:
    """Every piece of text on the page with its (x, y) position.
    y grows upwards (PDF convention).  Limited in count and length."""
    items: list = []

    def visit(text, cm, tm, _font, _size):
        text = (text or "").strip()
        if not text or len(items) >= MAX_ITEMS_PER_PAGE:
            return
        # Position = text matrix combined with the current transformation matrix.
        x = tm[4] * cm[0] + tm[5] * cm[2] + cm[4]
        y = tm[4] * cm[1] + tm[5] * cm[3] + cm[5]
        items.append([round(float(x), 1), round(float(y), 1), text[:MAX_ITEM_CHARS]])

    text = page.extract_text(visitor_text=visit) or ""
    return {"w": round(float(page.mediabox.width), 1), "items": items, "text": text[:MAX_TEXT_CHARS_PER_PAGE]}


# ---------------------------------------------------------------------------
# Where every word, symbol and ruled line sits, for a maintenance table ("text" mode with progress, D187)
# ---------------------------------------------------------------------------
# A motorcycle's maintenance schedule is a grid: a dot, a tick, a letter or a drawn symbol under each mileage.  Its
# text alone loses which column a mark is in, so the pages that look like one also give positions:
#   {"w", "h", "words": [[x0, x1, y, size, text], ...], "rules": [[x0, y0, x1, y1], ...]}
# in points from the top-left corner of the page as it is shown (turned pages are turned back).  A drawn symbol is a
# word whose text is SHAPE + a code; the same drawing always has the same code.  The phone gives the same
# (android data/PdfGridReader.kt); server/app/bike_schedule.py reads it.
SHAPE = "\x02"
SYMBOL_MAX = 24.0               # points: a drawing bigger than this isn't a symbol in a table
MAX_GLYPHS = 30_000
MAX_RULES = 6_000
GRID_UNIT_RE = re.compile(r"\b(?:km|mi|miles?)\b\s*\)?\s*[x×]\s*1[.,]?000|[x×]\s*1[.,]?000\s*\(?\s*(?:km|mi|miles?)\b", re.I)
GRID_ROW_RE = re.compile(r"\b(?:km|mi|miles)\b[ :]*(?:\d[\d.,]*\s+){2,}\d", re.I)
GRID_MARK_RE = re.compile("[•●■◆○◯✓✔√☑×✕✗\ue000-\uf8ff]")
GRID_COL_RE = re.compile(r"\b\d{1,3}(?:[ .,]?\d{3})\s*(?:km|mi|miles)\b", re.I)

GRID_BARE_RE = re.compile(r"(?<![\d.,])\d{1,3}(?:[.,]?\d{3})?(?![\d.,]*\d)")
GRID_WORDS_RE = re.compile(r"\b(?:inspect|replace|lubricate|adjust|check|change|renew|maintenance)\b", re.I)


def looks_like_grid(text: str) -> bool:
    """Could this page hold a table with a column per mileage?  (Generous: the reader decides.)"""
    if GRID_UNIT_RE.search(text) or GRID_ROW_RE.search(text):
        return True
    # The text can come column by column: "miles km 600 1000 4000 6000..." with the jobs under it.
    if GRID_WORDS_RE.search(text) and re.search(r"\b(?:km|mi|miles)\b", text, re.I):
        if len({n for n in (int(re.sub(r"\D", "", m)) for m in GRID_BARE_RE.findall(text)) if n >= 500 and n % 50 == 0}) >= 5:
            return True
    distances = len({re.sub(r"\D", "", m) for m in GRID_COL_RE.findall(text)})
    return distances >= 5 or (distances >= 2 and len(GRID_MARK_RE.findall(text)) >= 6)


def grid_pages(texts: list[str]) -> list[int]:
    """The pages to look at closely: the likely ones, and the page on each side (a table runs on without its heading)."""
    hits = [i for i, t in enumerate(texts) if looks_like_grid(t)]
    return sorted({j for i in hits for j in (i - 1, i, i + 1) if 0 <= j < len(texts)})


def _mul(a, b):
    """a then b (PDF row-vector matrices)."""
    return (a[0] * b[0] + a[1] * b[2], a[0] * b[1] + a[1] * b[3], a[2] * b[0] + a[3] * b[2], a[2] * b[1] + a[3] * b[3],
            a[4] * b[0] + a[5] * b[2] + b[4], a[4] * b[1] + a[5] * b[3] + b[5])


def _at(m, x, y):
    return m[0] * x + m[2] * y + m[4], m[1] * x + m[3] * y + m[5]


def words_from_glyphs(glyphs: list) -> list:
    """Letters [x0, x1, y, size, text] put together as words, top to bottom.  Same as android domain/PdfGrid.kt."""
    lines: list[list] = []
    for g in sorted(glyphs, key=lambda g: (g[2], g[0])):
        if not lines or g[2] - lines[-1][0][2] > max(1.0, 0.3 * min(g[3], lines[-1][0][3])):
            lines.append([])
        lines[-1].append(g)
    words = []
    for line in lines:
        cur, spaced = None, False
        for g in sorted(line, key=lambda g: g[0]):
            if not g[4].strip():
                spaced = True
                continue
            alone = g[4].startswith(SHAPE) or (cur is not None and cur[4].startswith(SHAPE))
            if cur is not None and g[4] == cur[5] and abs(g[0] - cur[6]) < 0.15 * g[3]:
                continue        # bold printed as the same letter twice
            gap = g[0] - cur[1] if cur is not None else 0.0
            if cur is None or alone or gap > (0.1 if spaced else 0.2) * g[3]:
                cur = [g[0], g[1], g[2], g[3], g[4], g[4], g[0]]
                words.append(cur)
            else:
                cur[1], cur[4], cur[5], cur[6] = max(cur[1], g[1]), cur[4] + g[4], g[4], g[0]
            spaced = False
    return [[round(w[0], 1), round(w[1], 1), round(w[2], 1), round(w[3], 1), w[4][:MAX_ITEM_CHARS]] for w in words]


class _GridPage:
    """Walks one page's drawing commands and keeps its letters, symbols and ruled lines."""

    def __init__(self, page, font_class):
        self.font_class = font_class
        self.fonts: dict = {}
        self.glyphs: list = []
        self.rules: list = []
        box = page.mediabox
        x0, y0, w, h = float(box.left), float(box.bottom), float(box.width), float(box.height)
        turn = int(page.get("/Rotate") or 0) % 360
        # From the PDF's own coordinates to the page as shown, y downwards.
        self.view = {90: (0, 1, 1, 0, -y0, -x0), 180: (-1, 0, 0, 1, x0 + w, -y0), 270: (0, -1, -1, 0, y0 + h, x0 + w)}.get(
            turn, (1, 0, 0, -1, -x0, y0 + h))
        self.w, self.h = (h, w) if turn in (90, 270) else (w, h)

    def _font(self, res, name):
        try:
            obj = res["/Font"][name].get_object()
            key = id(obj)
            if key not in self.fonts:
                self.fonts[key] = self.font_class.from_font_resource(obj)
            return self.fonts[key]
        except Exception:
            return None

    def _show(self, raw, st, tm, ctm):
        """One string: a glyph for each letter.  Returns the text matrix after it."""
        font, size = st["font"], st["size"]
        if font is None or not isinstance(raw, (bytes, str)):
            return tm
        if isinstance(raw, str):
            raw = getattr(raw, "original_bytes", raw.encode("latin-1", "replace"))
        if isinstance(font.encoding, str):
            codes = raw.decode(font.encoding, "replace")
        else:
            codes = "".join(font.encoding.get(b, chr(b)) for b in raw)
        full = _mul(ctm, self.view)
        for n, code in enumerate(codes):
            text = font.character_map.get(code, code)
            wide = font.character_widths.get(code)
            if wide is None:
                wide = font.character_widths.get("default", 500)
            adv = (float(wide) / 1000 * size + st["tc"] + (st["tw"] if len(raw) == len(codes) and raw[n] == 32 else 0)) * st["tz"]
            m = _mul(tm, full)
            ax, ay = _at(m, 0, st["rise"])
            bx, by = _at(m, float(wide) / 1000 * size * st["tz"], st["rise"])
            high = abs(size) * (m[2] ** 2 + m[3] ** 2) ** 0.5
            if len(self.glyphs) < MAX_GLYPHS and bx >= ax and abs(by - ay) <= 0.05 * high + 0.01 and high > 0.5:   # upright text only
                self.glyphs.append([ax, bx, ay, high, text])
            tm = _mul((1, 0, 0, 1, adv, 0), tm)
        return tm

    def _paint(self, path, ctm):
        """A drawn path: straight lines are the table's rules, a small drawing is a symbol."""
        full = _mul(ctm, self.view)
        curved = any(seg[0] == "c" for seg in path)
        lines, pts = [], []
        last = start = None
        for seg in path:
            p = [_at(full, seg[k], seg[k + 1]) for k in range(1, len(seg), 2)]
            pts += p
            if seg[0] == "m":
                last = start = p[0]
            elif seg[0] == "l":
                if last is not None:
                    lines.append((last, p[0]))
                last = p[0]
            elif seg[0] == "h":
                if last is not None and start is not None:
                    lines.append((last, start))
                last = start
            else:
                last = p[-1]
        if not pts:
            return
        x0, x1 = min(p[0] for p in pts), max(p[0] for p in pts)
        y0, y1 = min(p[1] for p in pts), max(p[1] for p in pts)
        slanted = any(abs(a[0] - b[0]) > 0.7 and abs(a[1] - b[1]) > 0.7 for a, b in lines)
        if (curved or slanted) and 1.5 <= x1 - x0 <= SYMBOL_MAX and 1.5 <= y1 - y0 <= SYMBOL_MAX:
            code = "".join(seg[0] for seg in path) + "".join(
                f"{round(8 * (x - x0) / (x1 - x0))}{round(8 * (y - y0) / (y1 - y0))}" for x, y in pts)
            self._symbol(x0, y0, x1, y1, hashlib.sha256(code.encode()).hexdigest()[:8])
            return
        for a, b in lines:
            if len(self.rules) >= MAX_RULES:
                return
            if abs(a[1] - b[1]) <= 0.7 < abs(a[0] - b[0]) or abs(a[0] - b[0]) <= 0.7 < abs(a[1] - b[1]):
                self.rules.append([round(min(a[0], b[0]), 1), round(min(a[1], b[1]), 1), round(max(a[0], b[0]), 1), round(max(a[1], b[1]), 1)])

    def _symbol(self, x0, y0, x1, y1, code):
        if len(self.glyphs) < MAX_GLYPHS:
            high = y1 - y0
            self.glyphs.append([x0, x1, y1 - 0.15 * high, high, SHAPE + code])

    def _box(self, box, m):
        c = [_at(m, x, y) for x in (float(box[0]), float(box[2])) for y in (float(box[1]), float(box[3]))]
        return min(p[0] for p in c), min(p[1] for p in c), max(p[0] for p in c), max(p[1] for p in c)

    def run(self, content, res, ctm, depth=0):
        from pypdf.generic import ContentStream

        st = {"font": None, "size": 1.0, "tc": 0.0, "tw": 0.0, "tz": 1.0, "tl": 0.0, "rise": 0.0}
        stack: list = []
        tm = lm = (1, 0, 0, 1, 0, 0)
        path: list = []
        for args, op in content.operations:
            try:
                if op == b"q":
                    stack.append((ctm, dict(st)))
                elif op == b"Q":
                    if stack:
                        ctm, st = stack.pop()
                elif op == b"cm":
                    ctm = _mul(tuple(float(x) for x in args), ctm)
                elif op == b"BT":
                    tm = lm = (1, 0, 0, 1, 0, 0)
                elif op == b"Tf":
                    st["font"], st["size"] = self._font(res, args[0]), float(args[1])
                elif op == b"Tc":
                    st["tc"] = float(args[0])
                elif op == b"Tw":
                    st["tw"] = float(args[0])
                elif op == b"Tz":
                    st["tz"] = float(args[0]) / 100
                elif op == b"TL":
                    st["tl"] = float(args[0])
                elif op == b"Ts":
                    st["rise"] = float(args[0])
                elif op == b"Tm":
                    tm = lm = tuple(float(x) for x in args)
                elif op in (b"Td", b"TD"):
                    if op == b"TD":
                        st["tl"] = -float(args[1])
                    tm = lm = _mul((1, 0, 0, 1, float(args[0]), float(args[1])), lm)
                elif op in (b"T*", b"'", b'"'):
                    if op == b'"':
                        st["tw"], st["tc"] = float(args[0]), float(args[1])
                    tm = lm = _mul((1, 0, 0, 1, 0, -st["tl"]), lm)
                    if op != b"T*":
                        tm = self._show(args[-1], st, tm, ctm)
                elif op == b"Tj":
                    tm = self._show(args[0], st, tm, ctm)
                elif op == b"TJ":
                    for x in args[0]:
                        if isinstance(x, (bytes, str)):
                            tm = self._show(x, st, tm, ctm)
                        else:
                            tm = _mul((1, 0, 0, 1, -float(x) / 1000 * st["size"] * st["tz"], 0), tm)
                elif op == b"m":
                    path.append(("m", float(args[0]), float(args[1])))
                elif op == b"l":
                    path.append(("l", float(args[0]), float(args[1])))
                elif op in (b"c", b"v", b"y"):
                    path.append(("c", *(float(x) for x in args)))
                elif op == b"h":
                    path.append(("h",))
                elif op == b"re":
                    x, y, w, h = (float(v) for v in args)
                    path += [("m", x, y), ("l", x + w, y), ("l", x + w, y + h), ("l", x, y + h), ("h",)]
                elif op in (b"f", b"F", b"f*", b"S", b"s", b"B", b"B*", b"b", b"b*"):
                    if op in (b"s", b"b", b"b*"):
                        path.append(("h",))
                    self._paint(path, ctm)
                    path = []
                elif op == b"n":
                    path = []
                elif op == b"Do":
                    x = res["/XObject"][args[0]].get_object()
                    if x.get("/Subtype") == "/Image":
                        b = self._box((0, 0, 1, 1), _mul(ctm, self.view))
                        if b[2] - b[0] <= SYMBOL_MAX and b[3] - b[1] <= SYMBOL_MAX:
                            self._symbol(*b, hashlib.sha256(x._data).hexdigest()[:8])
                    elif x.get("/Subtype") == "/Form":
                        m = _mul(tuple(float(v) for v in x.get("/Matrix", (1, 0, 0, 1, 0, 0))), ctm)
                        b = self._box(x["/BBox"], _mul(m, self.view))
                        if b[2] - b[0] <= SYMBOL_MAX and b[3] - b[1] <= SYMBOL_MAX:
                            self._symbol(*b, hashlib.sha256(x.get_data()).hexdigest()[:8])
                        elif depth < 5:
                            inner = x.get("/Resources")
                            self.run(ContentStream(x, None),
                                     inner.get_object() if inner is not None else res, m, depth + 1)
            except (KeyError, IndexError, TypeError, ValueError, AttributeError, ArithmeticError):
                continue        # one bad command doesn't stop the page

    def result(self) -> dict:
        return {"w": round(self.w, 1), "h": round(self.h, 1), "words": words_from_glyphs(self.glyphs), "rules": self.rules}


def page_grid(page) -> dict | None:
    """The words, symbols and ruled lines of a page (above), or None when it can't be read that way."""
    font_class = None
    for name in ("pypdf.generic._font", "pypdf._font"):     # where pypdf keeps it depends on its version (tests/test_bike_schedule.py checks)
        try:
            font_class = __import__(name, fromlist=["Font"]).Font
            break
        except (ImportError, AttributeError):
            continue
    if font_class is None:
        return None
    try:
        p = _GridPage(page, font_class)
        content = page.get_contents()
        if content is None:
            return None
        p.run(content, page["/Resources"].get_object(), (1, 0, 0, 1, 0, 0))
        return p.result()
    except Exception:
        return None


def main() -> int:
    """Read the PDF from stdin and print the requested information as JSON."""
    mode = sys.argv[1] if len(sys.argv) > 1 else "info"
    max_pages = int(sys.argv[2]) if len(sys.argv) > 2 else 200
    data = sys.stdin.buffer.read()
    try:
        from pypdf import PdfReader

        reader = PdfReader(io.BytesIO(data), strict=False)
        if reader.is_encrypted:
            # Many PDFs are "encrypted" with an empty password just to block
            # editing; try that, otherwise reject.
            try:
                if not reader.decrypt(""):
                    raise ValueError
            except Exception:
                print(json.dumps({"error": "Password-protected PDFs are not supported."}))
                return 0
        pages = len(reader.pages)
        if pages == 0:
            print(json.dumps({"error": "The PDF has no pages."}))
            return 0
        if pages > max_pages:
            print(json.dumps({"error": f"The PDF has too many pages ({pages}; limit {max_pages})."}))
            return 0
        result: dict = {"pages": pages}
        if mode == "text":
            # "progress": one "p <done> <total>" line on stderr per page, for a long read's progress bar (issue #115).
            report = len(sys.argv) > 3 and sys.argv[3] == "progress"
            texts = []
            for n, page in enumerate(reader.pages, start=1):
                try:
                    text = page.extract_text() or ""
                except Exception:
                    text = ""  # one damaged page doesn't stop a 600-page manual
                texts.append(text[:MAX_TEXT_CHARS_PER_PAGE])
                if report:
                    sys.stderr.write(f"p {n} {pages}\n")
                    sys.stderr.flush()
            result["text"] = texts
            if report:
                grids = {}
                for n in grid_pages(texts):
                    g = page_grid(reader.pages[n])
                    if g is not None:
                        grids[str(n)] = g
                result["grids"] = grids
        elif mode == "layout":
            layouts = [_page_layout(page) for page in reader.pages]
            result["text"] = [lay.pop("text") for lay in layouts]
            result["layout"] = layouts
        elif mode == "pages":
            # The first N pages as a new PDF, for a report exhibit (issue #86).  Links and other page
            # actions are dropped: only what is printed on the page is kept.
            import base64

            from pypdf import PdfWriter

            keep = max(1, min(int(sys.argv[3]) if len(sys.argv) > 3 else 1, pages))
            writer = PdfWriter()
            for page in reader.pages[:keep]:
                added = writer.add_page(page)
                for key in ("/Annots", "/AA"):
                    if key in added:
                        del added[key]
            out = io.BytesIO()
            writer.write(out)
            result["kept"] = keep
            result["pdf"] = base64.b64encode(out.getvalue()).decode("ascii")
        print(json.dumps(result))
        return 0
    except Exception:
        print(json.dumps({"error": "The PDF could not be read."}))
        return 0


if __name__ == "__main__":
    sys.exit(main())
