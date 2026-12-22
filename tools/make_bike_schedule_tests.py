"""make_bike_schedule_tests.py — regenerate the expected lines in catalog/bike_schedule_reads.json from the server's
reader (run from server/: python ../tools/make_bike_schedule_tests.py).  The server tests then check the server still
gives these lines, and the Android tests check the phone gives exactly the same (D187).  Look at the diff before committing.

The "real" cases are the layout of the maintenance pages of four real owner's manuals (Ducati, Honda, Yamaha, Suzuki),
kept in the file.  The others are made up here, in layouts those four don't use, so the reader never leans on a brand.
Add a real page: python ../tools/make_bike_schedule_tests.py "Name of the case" manual.pdf 105-108
"""
import json
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, ".")
from app.bike_schedule import read_grids  # noqa: E402

FILE = Path(__file__).resolve().parents[1] / "catalog" / "bike_schedule_reads.json"
X = [300, 350, 400, 450]


def line(y, items, size=8):
    """Words on one line: [(x, "some words"), ...]."""
    out = []
    for x, text in items:
        for w in text.split(" "):
            out.append([x, x + 4 * len(w), y, size, w])
            x += 4 * len(w) + 2.5
    return out


def marks(y, label, cells, xs=X):
    return line(y, [(40, label)] + [(x, c) for x, c in zip(xs, cells, strict=False) if c])


def page(words, rules=()):
    return {"w": 600, "h": 800, "words": words, "rules": [list(r) for r in rules]}


def made_up() -> dict[str, dict]:
    out = {}
    w = line(80, [(200, "km × 1000"), (300, "1"), (350, "12"), (400, "24"), (450, "36")])
    w += line(90, [(200, "(mile × 1000)"), (296, "(0.6)"), (346, "(7.5)"), (396, "(15)"), (444, "(22.5)")])
    w += marks(110, "Air cleaner element - clean", ["", "•", "•", "•"]) + marks(125, "Engine oil - change", ["•", "•", "•", "•"])
    w += marks(140, "Valve clearance - inspect", ["", "", "•", ""])
    out["Made up: km x1000 with miles in brackets, no ruled lines, \"item - job\""] = {"0": page(w)}

    w = line(80, [(290, "1,000 mi"), (345, "5,000 mi"), (395, "10,000 mi"), (450, "15,000 mi")])
    w += marks(110, "Engine oil and filter", ["R", "R", "R", "R"]) + marks(125, "Primary chaincase lubricant", ["R", "I", "R", "I"])
    w += marks(140, "Front fork oil", ["", "", "X", ""]) + marks(155, "Drive belt", ["I", "I", "I", "I"])
    w += line(300, [(40, "I - Inspect, R - Replace")])
    out["Made up: letters, a legend with dashes, an X"] = {"0": page(w)}

    w = line(70, [(300, "ODOMETER READING (MILES)")]) + line(80, [(300, "600"), (350, "4000"), (400, "8000"), (450, "12000")])
    w += marks(110, "Clutch cable", ["A", "A", "A", "A"]) + marks(125, "Coolant", ["", "", "", "R"]) + marks(140, "Brake fluid", ["I", "I", "I", "R"])
    out["Made up: bare mileages under their unit, letters nothing explains"] = {"0": page(w)}

    rules = [[x - 25, 60, x - 25, 200] for x in [*X, 500]] + [[40, y, 475, y] for y in (60, 95, 115, 130, 145, 200)]
    w = line(70, [(280, "First")]) + line(80, [(280, "600 mi")]) + line(70, [(330, "Every")]) + line(80, [(328, "6,000 mi")])
    w += line(70, [(380, "Every")]) + line(80, [(376, "12,000 mi")]) + line(70, [(430, "Every")]) + line(80, [(430, "year")])
    w += line(107, [(45, "Engine oil"), (300, "✓"), (350, "✓"), (450, "✓")]) + line(124, [(45, "Replace air filter"), (400, "✓")])
    w += line(139, [(45, "Check valve clearance"), (300, "✓"), (400, "✓")]) + line(170, [(45, "Change brake fluid"), (450, "✓")])
    out["Made up: columns headed in words (\"Every 6,000 mi\", \"Every year\")"] = {"0": page(w, rules)}

    w = line(40, [(200, "Every 2 years")]) + line(50, [(180, "Every 20,000 km (12,400 mi)")])
    w += line(60, [(160, "Every 10,000 km (6,200 mi)")]) + line(70, [(140, "After 1,000 km (620 mi)")])
    w += marks(90, "Read out the fault memory", ["○", "●", "●", "●"]) + marks(105, "Change the engine oil and filter", ["○", "●", "●", ""])
    w += marks(120, "Change the brake fluid", ["", "", "", "●"]) + marks(135, "Check the valve clearance", ["", "", "●", ""])
    out["Made up: headings in steps above the columns"] = {"0": page(w)}

    w = line(40, [(40, "• Check the oil every 1000 km (600 mi) and after washing")])
    w += line(50, [(40, "• Tire pressure 36 psi, 1 2 3 miles")]) + line(60, [(40, "• Never ride 5000 km without service")])
    out["Made up: a page of text is not a table"] = {"0": page(w)}
    return out


def expected(grids: dict[str, dict]) -> dict:
    jobs, pages = read_grids({int(k): g for k, g in grids.items()})
    return {"jobs": jobs, "pages": pages}


def main() -> None:
    cases = {c["name"]: c["grids"] for c in json.loads(FILE.read_text(encoding="utf-8"))["cases"]} if FILE.exists() else {}
    cases = {k: g for k, g in cases.items() if not k.startswith("Made up")}
    if len(sys.argv) == 4:
        name, pdf, span = sys.argv[1:]
        a, b = (int(x) for x in span.split("-"))
        got = subprocess.run([sys.executable, "app/pdf_worker.py", "text", "100000", "progress"], input=Path(pdf).read_bytes(),  # noqa: S603
                             capture_output=True, check=True)
        grids = json.loads(got.stdout)["grids"]
        cases[name] = {str(p - 1): grids[str(p - 1)] for p in range(a, b + 1)}
    cases.update(made_up())
    note = ("Maintenance tables as laid out on the page (words [left, right, baseline, size, text], ruled lines; a drawn symbol is "
            "\\u0002 + a code) and the lines read from them.  server/app/bike_schedule.py and android domain/BikeSchedule.kt must both "
            "give exactly these.  Rebuild: tools/make_bike_schedule_tests.py")
    out = {"_comment": note, "cases": [{"name": n, "grids": g, "expect": expected(g)} for n, g in cases.items()]}
    FILE.write_text(json.dumps(out, ensure_ascii=False, separators=(",", ":")).replace('{"name":', '\n{"name":') + "\n", encoding="utf-8")


main()
