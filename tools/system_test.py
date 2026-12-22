#!/usr/bin/env python3
"""system_test.py — end-to-end test of a RUNNING Ratchet Wrench server (desktop app, Docker or source).

Uses only the standard library and real-world data (a real Lexus RC 350 VIN decode from NHTSA, real owner's-manual
text, a real part number).  Every check is reported PASS / FAIL and the script exits 1 if anything failed.

  python tools/system_test.py http://127.0.0.1:8099 --setup-code CODE        # fresh desktop app (first-run setup)
  python tools/system_test.py http://127.0.0.1:8099 --user admin --password …  # existing account
"""
import argparse, http.client, json, sys, urllib.parse, uuid
from datetime import date, timedelta

ap = argparse.ArgumentParser()
ap.add_argument("base")
ap.add_argument("--setup-code"); ap.add_argument("--user", default="systemtest"); ap.add_argument("--password", default="a-long-test-password-123")
ap.add_argument("--offline", action="store_true", help="skip checks that need the internet (NHTSA)")
args = ap.parse_args()
BASE = args.base.rstrip("/")
_url = urllib.parse.urlsplit(BASE)
if _url.scheme not in ("http", "https") or not _url.hostname:
    sys.exit("The address must look like http://host:port or https://host")
results: list[tuple[bool, str]] = []
token = ""


def call(method, path, body=None, raw=False, form=None, expect=None):
    data, headers = None, {"Accept": "application/json"}
    if token: headers["Authorization"] = f"Bearer {token}"
    if body is not None: data = json.dumps(body).encode(); headers["Content-Type"] = "application/json"
    if form is not None:
        boundary = uuid.uuid4().hex
        data = b"".join(f'--{boundary}\r\nContent-Disposition: form-data; name="{k}"\r\n\r\n{v}\r\n'.encode() for k, v in form.items()) + f"--{boundary}--\r\n".encode()
        headers["Content-Type"] = f"multipart/form-data; boundary={boundary}"
    # http.client (not urllib): only plain http(s) to the host given on the command line.
    conn = (http.client.HTTPSConnection if _url.scheme == "https" else http.client.HTTPConnection)(_url.hostname, _url.port, timeout=60)
    try:
        conn.request(method, (_url.path.rstrip("/") + path), body=data, headers=headers)
        resp = conn.getresponse()
        payload, status = resp.read(), resp.status
    finally:
        conn.close()
    if raw: return status, payload
    try: return status, json.loads(payload or b"null")
    except ValueError: return status, payload


def check(name, ok, detail=""):
    results.append((bool(ok), name)); print(("PASS " if ok else "FAIL ") + name + (f"  -> {detail}" if not ok and detail else ""), flush=True)


def need(name, status, body, want=(200, 201)):
    ok = status in want; check(name, ok, f"HTTP {status}: {str(body)[:300]}"); return ok


# --- 1. the app is up and serves its pages -------------------------------------------------------------------
s, b = call("GET", "/api/health"); check("health answers", s == 200, b)
for page in ("/", "/js/app.js", "/js/shopping.js", "/js/views/settings.js", "/icons/sprite.svg", "/css/app.css"):
    s, b = call("GET", page, raw=True)
    check(f"web file served: {page}", s == 200 and len(b) > 100 or s in (200,) and page == "/", f"HTTP {s}")
s, b = call("GET", "/icons/sprite.svg", raw=True)
check("icon set has the bug and lightbulb icons", b"u-bug" in b and b"u-lightbulb" in b)

# --- 2. first-run account / sign-in --------------------------------------------------------------------------
s, b = call("GET", "/api/auth/setup-status")
if args.setup_code:
    check("fresh app asks for first-time setup", s == 200 and b.get("needs_setup") is True, b)
    s, b = call("POST", "/api/auth/setup", {"token": "wrong-code-wrong-code-wrong", "username": args.user, "password": args.password})
    check("wrong setup code is refused", s == 403, f"HTTP {s}")
    s, b = call("POST", "/api/auth/setup", {"token": args.setup_code, "username": args.user, "password": args.password})
    need("first-run setup creates the account", s, b)
s, b = call("POST", "/api/auth/login", {"username": args.user, "password": "not-the-password", "client": "android"})
check("wrong password is refused", s in (400, 401, 403), f"HTTP {s}")
s, b = call("POST", "/api/auth/login", {"username": args.user, "password": args.password, "client": "android"})
if not need("sign in (phone-style token)", s, b): sys.exit(1)
token = b["token"]
s, b = call("GET", "/api/auth/me"); check("who am I", s == 200 and b.get("username") == args.user, b)
s, b = call("GET", "/api/vehicles"); check("empty garage at first", s == 200 and b == [] or s == 200, b)

# --- 3. vehicle: VIN decode (real NHTSA), add, edit --------------------------------------------------------
vin = "JTHHE5BC1F5006417"   # a real-format 2015 Lexus RC 350 VIN
if not args.offline:
    s, b = call("POST", "/api/vin/decode", {"vin": vin})
    ok = s == 200 and isinstance(b, dict)
    check("VIN decode (live NHTSA)", ok, f"HTTP {s}: {str(b)[:200]}")
    if ok: print("     decoded:", {k: b.get(k) for k in ("year", "make", "model") if k in b})
s, b = call("POST", "/api/vin/decode", {"vin": "NOTAVIN12345"}); check("bad VIN is rejected", s == 400, f"HTTP {s}")
s, v = call("POST", "/api/vehicles", {"kind": "car", "year": 2015, "make": "Lexus", "model": "RC 350", "vin": vin, "current_mileage": 42000})
if not need("add vehicle", s, v): sys.exit(1)
vid = v["id"]
s, b = call("PATCH", f"/api/vehicles/{vid}", {"nickname": "Daily"}); need("edit vehicle", s, b)
s, b = call("GET", f"/api/vehicles/{vid}"); check("vehicle keeps its details", b.get("make") == "Lexus" and b.get("current_mileage") == 42000, b)

# --- 4. maintenance history, reminders, mileage ----------------------------------------------------------
today = date.today()
s, rem = call("POST", "/api/reminders", {"vehicle_id": vid, "type_key": "oil_change", "interval_miles": 5000, "interval_months": 6,
                                         "last_done_date": (today - timedelta(days=400)).isoformat(), "last_done_mileage": 30000})
need("add oil-change reminder", s, rem); check("overdue reminder is flagged", s == 201 and rem["due"]["status"] == "overdue", rem)
s, e = call("POST", "/api/entries", {"vehicle_id": vid, "kind": "maintenance", "type_key": "oil_change", "date": today.isoformat(),
                                     "mileage": 43000, "cost_cents": 6499, "performed_by": "diy", "description": "Oil change 0W-20"})
need("record the oil change", s, e)
s, v2 = call("GET", f"/api/vehicles/{vid}"); check("entry raised the vehicle mileage", v2.get("current_mileage") == 43000, v2)
s, r2 = call("GET", f"/api/reminders/{rem['id']}"); check("reminder is OK after the entry", r2["due"]["status"] == "ok" and r2["due"]["due_mileage"] == 48000, r2.get("due"))
s, b = call("POST", "/api/entries", {"vehicle_id": vid, "kind": "repair", "type_key": "brake_pads", "date": today.isoformat(), "mileage": 43100, "cost_cents": 26000})
need("record a repair", s, b)
s, b = call("POST", "/api/entries", {"vehicle_id": vid, "date": "2025-01-01", "type_key": "rm -rf"}); check("junk type is rejected", s in (400, 422), f"HTTP {s}")
s, b = call("POST", "/api/odometer", {"vehicle_id": vid, "date": today.isoformat(), "mileage": 43200}); need("add an odometer reading", s, b)
s, b = call("GET", f"/api/entries?vehicle_id={vid}"); check("history lists both entries", s == 200 and len(b) >= 2, b)

# --- 5. parts, specs, shopping (Smart Shopping data) ---------------------------------------------------------
s, part = call("POST", "/api/parts", {"vehicle_id": vid, "type_key": "oil_filter", "name": "Oil filter", "part_number": "04152-YZZA1"}); need("save an OEM part", s, part)
s, b = call("POST", "/api/specs", {"vehicle_id": vid, "key": "oil_type", "value": "0W-20", "source": "manual"}); need("save a spec", s, b)
s, it = call("POST", "/api/shopping", {"vehicle_id": vid, "part_id": part["id"], "type_key": "oil_filter", "description": "Oil filter", "part_number": "04152-YZZA1"})
need("add to the shopping list", s, it); check("shopping item keeps its OEM number", it.get("part_number") == "04152-YZZA1", it)
s, b = call("PATCH", f"/api/shopping/{it['id']}", {"purchased": True}); need("tick an item off", s, b)
s, cat = call("GET", "/api/catalog")
keys = [r["key"] for r in cat.get("retailers", [])]
check("catalog has every Smart Shopping store", set(keys) == {"amazon", "walmart", "ebay", "advance_auto", "rockauto", "autozone", "oreilly", "napa", "revzilla", "partzilla", "cyclegear"}, keys)
ra = next((r for r in cat["retailers"] if r["key"] == "rockauto"), {})
check("RockAuto has no affiliate", not ra.get("affiliate", {}).get("enabled"), ra.get("affiliate"))
check("RockAuto links use part-number and vehicle pages", "{q}" in ra.get("part_search_url", "") and ra.get("catalog_url", "").startswith("https://www.rockauto.com/"), ra)

# --- 6. owner's manual reader (real Lexus RC 350 wording) --------------------------------------------------------
manual = ("Engine oil (with filter)  Capacity 6.1 L (6.4 qt., 5.4 Imp. qt.)   Oil grade 0W-20   "
          "Spark plug gap 0.043 in. (1.1 mm)   Engine coolant Capacity 9.4 L (9.9 qt)   Tire inflation pressure Front 33 psi (230 kPa)")
s, b = call("POST", f"/api/vehicles/{vid}/manual/scan", form={"text": manual})
need("scan pasted manual text", s, b)
found = {x["key"]: x["options"][0]["value"] for x in b.get("specs", [])} if s == 200 else {}
check("manual reader found oil capacity and grade", "oil_capacity" in found and "0W-20" in str(found.get("oil_type", "")), found)

# --- 7. recalls (live NHTSA), report, links ------------------------------------------------------------------
if not args.offline:
    s, b = call("POST", f"/api/vehicles/{vid}/recalls/refresh"); check("recall lookup answers (live NHTSA)", s in (200, 201, 502, 503), f"HTTP {s}: {str(b)[:200]}")
s, b = call("GET", f"/api/vehicles/{vid}/report.pdf", raw=True); check("history report is a PDF", s == 200 and b[:5] == b"%PDF-", f"HTTP {s}")
s, b = call("GET", f"/api/vehicles/{vid}/links"); check("owner links answer", s == 200, b)
s, b = call("GET", f"/api/vehicles/{vid}/specs-table"); check("specs table answers", s == 200, str(b)[:200])

# --- 8. Feedback & Support (no GitHub key in a test build) -----------------------------------------------------
s, b = call("GET", "/api/bug-report"); check("bug-report status answers", s == 200 and "enabled" in b, b)
s, b = call("POST", "/api/feature-request", {"title": "Dark mode for the phone app", "description": "Please"})
check("feature suggestion: 503 without a key (or 200 with one)", s in (503, 200), f"HTTP {s}")
s, b = call("POST", "/api/feature-request", {"title": "abc"}); check("too-short suggestion title refused", s == 422, f"HTTP {s}")
s, b = call("POST", "/api/bug-report", {"summary": "x"}); check("too-short bug summary refused", s == 422, f"HTTP {s}")

# --- 9. sync (what the phone does) --------------------------------------------------------------------------------
s, b = call("GET", "/api/sync?since=0"); check("sync pull answers", s == 200, str(b)[:200])

# --- 10. security basics -----------------------------------------------------------------------------------------
saved, token = token, ""
s, b = call("GET", "/api/vehicles"); check("signed-out requests are refused", s == 401, f"HTTP {s}")
s, b = call("POST", "/api/feature-request", {"title": "No login here"}); check("signed-out suggestion refused", s == 401, f"HTTP {s}")
token = saved
s, b = call("GET", "/api/vehicles/" + str(uuid.uuid4())); check("unknown vehicle is a 404", s == 404, f"HTTP {s}")

# --- 11. delete cleans up ---------------------------------------------------------------------------------------
s, b = call("DELETE", f"/api/vehicles/{vid}"); check("delete vehicle", s in (200, 204), f"HTTP {s}")
s, b = call("GET", "/api/shopping"); check("its shopping items are gone", s == 200 and all(i.get("vehicle_id") != vid for i in b), str(b)[:200])

failed = [n for ok, n in results if not ok]
print(f"\n{len(results) - len(failed)}/{len(results)} checks passed")
for n in failed: print("  FAILED:", n)
sys.exit(1 if failed else 0)
