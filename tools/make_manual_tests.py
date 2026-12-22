"""make_manual_tests.py — regenerate catalog/manual_tests.json and
catalog/manual_link_tests.json from the server's reader (run from server/:
python ../tools/make_manual_tests.py).  The server tests then check the
server still gives these results, and the Android tests check the phone
gives exactly the same.  Look at the diff before committing."""
import json
import sys
from pathlib import Path

sys.path.insert(0, "tests")
sys.path.insert(0, ".")
from app.manual_fetch import html_to_text, topic_links, topic_text  # noqa: E402
from app.manual_specs import find_specs  # noqa: E402
import test_bike_specs as B  # noqa: E402
import test_manual_specs as T  # noqa: E402

CAT = Path(__file__).resolve().parents[1] / "catalog"
links = json.loads((CAT / "manual_link_tests.json").read_text(encoding="utf-8"))
toc = links["toc"]
toc["expect"] = [list(x) for x in topic_links(toc["html"], toc["base_url"])]
toc["expect_prefer"] = [list(x) for x in topic_links(toc["html"], toc["base_url"], toc.get("prefer", "2.0"))]
toc["prefer"] = toc.get("prefer", "2.0")
for x in links["html_to_text"]:
    x["expect"] = html_to_text(x["html"])
tt = links["topic_text"]
tt["text"] = links["html_to_text"][0]["expect"]
tt["expect"] = topic_text(tt["text"], tt["title"])
(CAT / "manual_link_tests.json").write_text(json.dumps(links, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")

cases = []
for name in ["TOYOTA_STYLE", "KIA_STYLE", "TOYOTA_TABLE", "KIA_SENTENCES", "MOTORCYCLE", "CAR_EXTRAS", "BIKE_TORQUES", "DRIVERS_WORDS"]:
    v = getattr(T, name)
    pages = v if isinstance(v, list) else [v]
    cases.append({"name": name, "pages": pages, "titles": None, "expect": find_specs(pages)})
real_lexus = list(json.loads((Path("tests") / "real_lexus_excerpts.json").read_text(encoding="utf-8"))["pages"].values())
cases.append({"name": "real_lexus_rc350_excerpts", "pages": real_lexus, "titles": None, "expect": find_specs(real_lexus)})
real_mazda = json.loads((Path("tests") / "real_mazda_excerpts.json").read_text(encoding="utf-8"))["pages"]
cases.append({"name": "real_mazda6_2021_excerpts", "pages": real_mazda, "titles": None, "expect": find_specs(real_mazda)})
rf = json.loads((Path("tests") / "real_ford_excerpts.json").read_text(encoding="utf-8"))
cases.append({"name": "real_ford_escape_topic_pages", "pages": rf["pages"], "titles": rf["titles"], "expect": find_specs(rf["pages"], rf["titles"])})
ford = [tt["expect"], "Engine Oil Capacity and Specification - 1.5L EcoBoost™/2.0L EcoBoost™\nCapacities\nIncluding the Oil Filter\nAll.\n5.7 qt (5.4 L)"]
cases.append({"name": "ford_topic_pages", "pages": ford, "titles": None, "expect": find_specs(ford)})
bikes = [("real_ducati_monster_696_excerpts", B.DUCATI)] + [(n, [getattr(B, n)]) for n in ["YAMAHA_STYLE", "KTM_STYLE", "BMW_STYLE", "KAWASAKI_STYLE", "HARLEY_STYLE", "KAWASAKI_REAL", "TRIUMPH_REAL", "BMW_REAL", "HONDA_REAL", "INDIAN_REAL", "INDIAN_CHIEF_REAL", "YAMAHA_REAL", "SUZUKI_REAL"]]
cases += [{"name": name, "kind": "motorcycle", "pages": pages, "titles": None, "expect": find_specs(pages, None, "motorcycle")} for name, pages in bikes]
# Cars with the owner's vehicle named, so the right model's values come first (car_specs.py).
real_cars = json.loads((Path("tests") / "real_car_excerpts.json").read_text(encoding="utf-8"))["docs"]
for name, d in real_cars.items():
    vehicles = [d["vehicle"], ""] + (["2021 BMW M550i 4.4L"] if name == "bmw" else [])
    cases += [{"name": f"real_{name}_{v or 'no vehicle'}", "vehicle": v, "pages": d["pages"], "titles": None, "expect": find_specs(d["pages"], None, "car", v)} for v in vehicles]
(CAT / "manual_tests.json").write_text(json.dumps({
    "_comment": "Owner's manual reader: every case must give exactly this result on the server (manual_specs.find_specs) and on Android (ManualSpecs.find). Regenerate with tools/make_manual_tests.py.",
    "cases": cases}, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
print({c["name"]: {s["key"]: s["options"][0]["value"] for s in c["expect"]} for c in cases[-1:]})
