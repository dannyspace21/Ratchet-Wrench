"""Service Schedule (issue #82): the reader on real manufacturer documents, and the API.

The documents are short excerpts of real PDFs (tests/real_schedule_excerpts.json):
Ford 2017 F-150 owner's manual, Lexus 2022 IS Warranty and Services Guide,
Honda UK 2016 Civic owner's manual, Lexus LC 500 owner's manual.
"""

import json
from pathlib import Path

import pytest
from conftest import make_user, make_vehicle

from app.schedules import check_rule, fit_check, identify, read_document

DOCS = json.loads((Path(__file__).parent / "real_schedule_excerpts.json").read_text(encoding="utf-8"))["docs"]


def read(key):
    d = DOCS[key]
    return read_document(d["pages"], d["numbers"])


def find(items, name, duty="", applies=None):
    hits = [i for i in items if i["name"] == name and i["duty"] == duty and (applies is None or i["applies"] == applies)]
    assert hits, f"{name!r} ({duty}) not found in {[i['name'] for i in items]}"
    return hits[0]


# --- 1. What the document is, and whether the schedule is in it ----------------------------------
def test_lexus_guide_is_identified_and_holds_the_schedule():
    r = read("lexus_mms_22is")
    assert (r["title"], r["doc_type"]) == ("Warranty and Services Guide", "maintenance_guide")
    assert (r["models"], r["years"], r["edition"]) == ("IS 300 AWD, IS 350", "2022", "Printed 7/21")
    assert r["state"] == "included" and r["state_page"] == "p. 48" and r["points_to"] == ""
    assert set(r["conditions"].split(",")) == {"towing", "idling", "dusty", "short_trips"}


def test_lexus_lc_manual_points_to_another_guide():
    r = read("toyota_OM11533U")
    assert r["title"] == "Owner's Manual" and r["models"] == "LC500, LC500h" and r["market"] == "U.S."
    assert r["state"] == "points_elsewhere" and r["state_page"] == "PDF p. 293"
    assert r["state_quote"].startswith("For details about maintenance items and schedules, refer to")
    assert r["points_to"] == "Warranty and Service Guide or Owner's Manual Supplement or Scheduled Maintenance"
    # The manual's own rule is kept: the message about 4,500 mi after reset.
    assert [(i["name"], i["rule"], i["page"]) for i in r["items"]] == [
        ("Maintenance message", {"t": "monitor", "d": 4500, "u": "mi"}, "PDF p. 357")]


def test_honda_uk_is_partial_with_market_sections():
    r = read("honda_uk_civic_2016")
    assert r["state"] == "partial" and r["state_page"] == "p. 610" and r["points_to"] == "Service Book"
    assert r["state_quote"].startswith("If your vehicle comes with the service book")
    assert r["markets"].split("\n") == ["GCC country models", "Except European and GCC country models"]


def test_ford_identity_from_cover_and_running_line():
    r = read("ford_f150_2017")
    assert (r["title"], r["models"], r["years"]) == ("Owner's Manual", "F-150", "2017")
    assert r["market"] == "Canada/United States of America" and r["edition"] == "201607, Second Printing"
    assert r["state"] == "included" and r["state_page"] == "p. 535"
    assert set(r["conditions"].split(",")) == {"towing", "idling", "dusty", "offroad", "e85"}


# --- 2. Lines and rules ------------------------------------------------------------------------
def test_lexus_charts_become_rules():
    items = read("lexus_mms_22is")["items"]
    # Charts every 5,000 mi / 6 months; a line in every chart repeats evenly.
    assert find(items, "Rotate tires")["rule"] == {
        "t": "every", "d": 5000, "m": 6, "u": "mi"}
    assert find(items, "Replace cabin air filter")["rule"] == {"t": "every", "d": 10000, "m": 12, "u": "mi"}
    assert find(items, "Replace brake fluid")["rule"] == {"t": "every", "d": 30000, "m": 36, "u": "mi"}
    plugs = find(items, "Replace spark plugs")
    assert plugs["rule"] == {"t": "every", "d": 60000, "m": 72, "u": "mi"} and plugs["page"] == "p. 55"
    assert plugs["notes"] == "Required under the terms of the Emission Control Warranty."
    # First then repeat: the charts (100,000 and 150,000 mi) agree with the explanation on p. 69.
    coolant = find(items, "Replace engine coolant (see page 69)")
    assert coolant["rule"] == {"t": "every", "d": 50000, "m": 60, "u": "mi", "fd": 100000, "fm": 120}
    assert "Initial replacement is at 120 months/100,000 miles" in coolant["notes"] and coolant["type_key"] == "coolant"


def test_lexus_applicability_and_special_conditions():
    items = read("lexus_mms_22is")["items"]
    assert find(items, "Add EFI fuel tank additive")["applies"] == "region=hawaii_pr"
    assert find(items, "Rotate tires")["applies"] == "tires=same_size"
    assert find(items, "Inspect front differential oil for signs of leakage")["applies"] == "drivetrain=awd"
    # Dusty roads: its own items, listed only in some charts.
    boots = find(items, "Inspect axle shaft boots", duty="dusty")
    assert boots["rule"]["t"] == "points" and 15000 not in boots["rule"]["d"] and 10000 in boots["rule"]["d"]
    # Driven primarily under special conditions: oil every 6 months / 5,000 mi (p. 44), with the 0W-20 note.
    oil = find(items, "Replace engine oil and oil filter", duty="special")
    assert oil["rule"] == {"t": "every", "d": 5000, "m": 6, "u": "mi"} and oil["page"] == "p. 44"
    assert oil["notes"].startswith("Note: If 0W-20 oil was not used at last oil change")
    assert find(items, "Replace engine oil with 0W-20 oil; replace oil filter")["rule"] == {"t": "every", "d": 10000, "m": 12, "u": "mi"}


def test_ford_monitor_items_tied_to_oil_changes_and_footnotes():
    items = read("ford_f150_2017")["items"]
    oil = find(items, "Change engine oil and filter")
    assert oil["rule"] == {"t": "monitor", "u": "mi", "d": 10000, "m": 12}     # "Never exceed one year or 10000 miles"
    assert find(items, "Rotate tires, inspect tire wear and measure tread depth")["rule"] == {"t": "with", "a": "oil"}
    assert find(items, "Replace cabin air filter")["rule"] == {"t": "every", "d": 20000, "u": "mi"}
    coolant = find(items, "Change engine coolant")      # footnote 2
    assert coolant["rule"] == {"t": "every", "d": 50000, "m": 36, "u": "mi", "fd": 100000, "fm": 72}
    belt = find(items, "Inspect accessory drive belt(s)")      # footnote 3; interval cell shared with spark plugs
    assert belt["confidence"] == "review" and "inspect every other oil change" in belt["notes"]
    axle = find(items, "Change front axle fluid")
    assert axle["applies"] == "drivetrain=4wd" and axle["confidence"] == "review" and axle["rule"]["d"] == 150000
    assert find(items, "Check engine oil level")["rule"] == {"t": "every", "m": 1}
    # Special operating conditions, each its own duty.
    assert find(items, "Change engine oil and filter", duty="dusty")["rule"] == {"t": "every", "d": 5000, "u": "mi", "m": 6}
    assert find(items, "Change transfer case fluid", duty="towing")["rule"]["d"] == 60000
    assert find(items, "Replace engine air filter", duty="idling")["rule"] == {"t": "note"}
    assert find(items, "Replace front wheel bearing grease and grease seals if non-sealed bearings are used",
                duty="offroad")["applies"] == "drivetrain=2wd"


def test_honda_tables_variants_and_dotted_columns():
    items = read("honda_uk_civic_2016")["items"]
    gcc, other = "market=gcc_country_models", "market=except_european_and_gcc_country_models"
    assert find(items, "Replace engine oil", applies=gcc)["rule"] == {"t": "every", "d": 10000, "u": "km", "m": 12}
    assert find(items, "Replace engine oil", duty="severe", applies=gcc)["rule"] == {"t": "every", "d": 5000, "u": "km", "m": 6}
    assert find(items, "Replace engine oil", applies=other + ";turbo=no")["rule"]["d"] == 10000
    assert find(items, "Replace engine oil", duty="severe", applies=other + ";turbo=no")["rule"]["d"] == 5000
    assert find(items, "Replace engine oil", applies=other + ";turbo=yes")["rule"] == {"t": "monitor", "m": 12}
    assert find(items, "Replace engine oil filter", applies=gcc)["type_key"] == "oil_filter"
    assert find(items, "Replace engine coolant", applies=gcc)["rule"] == {
        "t": "every", "d": 100000, "m": 60, "u": "km", "fd": 200000, "fm": 120}
    assert find(items, "Replace brake fluid", applies=gcc)["rule"] == {"t": "every", "m": 36}
    dots = find(items, "Replace fuel filter", applies=gcc)
    assert dots["rule"] == {"t": "note"} and dots["confidence"] == "review"   # dot positions need the page


# --- 3. Fit check --------------------------------------------------------------------------------
@pytest.mark.parametrize("year,model,verdict", [
    (2022, "IS 350", "ok"), (2022, "IS 300 AWD", "ok"), (2022, "IS 350 F Sport", "ok"),
    (2022, "LC 500", "mismatch"), (2019, "IS 350", "mismatch"), (None, None, "unknown"),
])
def test_fit_check_lexus_guide(year, model, verdict):
    d = DOCS["lexus_mms_22is"]
    assert fit_check(identify(d["pages"], d["numbers"]), year, model)[0] == verdict


def test_fit_check_rows_say_what_differs():
    d = DOCS["lexus_mms_22is"]
    _, rows = fit_check(identify(d["pages"], d["numbers"]), 2022, "LC 500")
    assert rows == [{"field": "Model", "doc": "IS 300 AWD, IS 350", "car": "LC 500", "ok": False},
                    {"field": "Year", "doc": "2022", "car": "2022", "ok": True}]
    assert fit_check(identify(DOCS["toyota_OM11533U"]["pages"]), None, "LC 500")[0] == "ok"
    assert fit_check(identify(DOCS["ford_f150_2017"]["pages"]), 2017, "F-150 XLT")[0] == "ok"


def test_check_rule_rejects_bad_shapes():
    for good in ('{"t":"every","d":5000,"m":6,"u":"mi"}', '{"t":"note"}', '{"t":"with","a":"oil"}',
                 '{"t":"points","d":[100000,150000],"m":[120,180],"u":"mi"}', '{"t":"every","m":36}'):
        check_rule(good)
    for bad in ("nope", '{"t":"magic"}', '{"t":"every"}', '{"t":"every","d":-5}', '{"t":"every","d":5000,"u":"furlongs"}',
                '{"t":"points","d":[]}', "[]"):
        with pytest.raises(ValueError):
            check_rule(bad)


# --- 4. API --------------------------------------------------------------------------------------
def _read_text(client, headers, vid, key, n=20):
    pages = DOCS[key]["pages"][:n]
    return client.post(f"/api/vehicles/{vid}/schedule/read", headers=headers, data={"text": pages})


def test_read_saves_document_lines_pending_and_settings(client, admin):
    v = make_vehicle(client, admin, year=2022, make="Lexus", model="IS 350")
    r = _read_text(client, admin, v["id"], "lexus_mms_22is")
    assert r.status_code == 200, r.text
    body = r.json()
    doc = body["doc"]
    assert doc["title"] == "Warranty and Services Guide" and doc["state"] == "included" and doc["fit"] == "ok" and doc["in_use"]
    assert body["items"] and all(i["review"] == "pending" for i in body["items"])
    assert body["settings"]["vehicle_id"] == v["id"]
    # Lines and documents are ordinary synced records.
    assert len(client.get(f"/api/schedule_items?vehicle_id={v['id']}", headers=admin).json()) == len(body["items"])
    pulled = client.get("/api/sync", headers=admin).json()
    assert {d["id"] for d in pulled["schedule_docs"]} == {doc["id"]} and len(pulled["schedule_settings"]) == 1
    # The owner accepts one and says another doesn't apply; reading again keeps those, replaces the rest.
    a, b = body["items"][0], body["items"][1]
    assert client.patch(f"/api/schedule_items/{a['id']}", headers=admin, json={"review": "accepted"}).status_code == 200
    client.patch(f"/api/schedule_items/{b['id']}", headers=admin, json={"review": "not_applicable"})
    again = _read_text(client, admin, v["id"], "lexus_mms_22is").json()
    assert again["doc"]["id"] == doc["id"]
    by_id = {i["id"]: i for i in again["items"]}
    assert by_id[a["id"]]["review"] == "accepted" and by_id[b["id"]]["review"] == "not_applicable"
    assert len(again["items"]) == len(body["items"])


def test_guide_for_another_model_is_not_used_and_can_move(client, admin):
    lc = make_vehicle(client, admin, year=2022, make="Lexus", model="LC 500")
    body = _read_text(client, admin, lc["id"], "lexus_mms_22is").json()
    assert body["doc"]["fit"] == "mismatch" and body["doc"]["in_use"] is False
    rows = json.loads(body["doc"]["fit_note"])
    assert rows[0] == {"field": "Model", "doc": "IS 300 AWD, IS 350", "car": "LC 500", "ok": False}
    isv = make_vehicle(client, admin, year=2022, make="Lexus", model="IS 350")
    moved = client.post(f"/api/schedule_docs/{body['doc']['id']}/move", headers=admin, data={"vehicle_id": isv["id"]}).json()
    assert moved["doc"]["vehicle_id"] == isv["id"] and moved["doc"]["fit"] == "ok" and moved["doc"]["in_use"]
    assert len(moved["items"]) == len(body["items"])
    assert client.get(f"/api/schedule_items?vehicle_id={lc['id']}", headers=admin).json() == []


def test_manual_that_points_elsewhere(client, admin):
    lc = make_vehicle(client, admin, year=2021, make="Lexus", model="LC 500")
    body = client.post(f"/api/vehicles/{lc['id']}/schedule/read", headers=admin,
                       data={"text": DOCS["toyota_OM11533U"]["pages"]}).json()
    assert body["doc"]["state"] == "points_elsewhere" and "Warranty and Service Guide" in body["doc"]["points_to"]
    assert [i["name"] for i in body["items"]] == ["Maintenance message"]


def test_schedule_is_private_and_validated(client, admin):
    v = make_vehicle(client, admin, year=2022, make="Lexus", model="IS 350")
    body = _read_text(client, admin, v["id"], "lexus_mms_22is").json()
    bob = make_user(client, admin, "bob")
    assert client.post(f"/api/vehicles/{v['id']}/schedule/read", headers=bob, data={"text": ["x"]}).status_code == 404
    assert client.get("/api/schedule_items", headers=bob).json() == []
    item = body["items"][0]
    assert client.patch(f"/api/schedule_items/{item['id']}", headers=bob, json={"review": "accepted"}).status_code == 404
    assert client.patch(f"/api/schedule_items/{item['id']}", headers=admin, json={"rule": '{"t":"magic"}'}).status_code == 422
    assert client.patch(f"/api/schedule_items/{item['id']}", headers=admin,
                        json={"rule": '{"t":"every","d":7500,"m":12,"u":"mi"}', "review": "accepted"}).status_code == 200
    # An item can't point at someone else's document.
    bv = make_vehicle(client, bob, make="Ford")
    r = client.post("/api/schedule_items", headers=bob, json={"vehicle_id": bv["id"], "doc_id": body["doc"]["id"], "name": "x"})
    assert r.status_code == 400
    s = body["settings"]
    assert client.patch(f"/api/schedule_settings/{s['id']}", headers=admin,
                        json={"conditions": "towing,dusty", "answers": "drivetrain=awd;tires=same_size"}).status_code == 200
    assert client.patch(f"/api/schedule_settings/{s['id']}", headers=admin, json={"answers": "x=<b>"}).status_code == 422
    # Deleting the vehicle takes its schedule with it.
    client.delete(f"/api/vehicles/{v['id']}", headers=admin)
    assert client.get("/api/schedule_items", headers=admin).json() == []
    assert client.get("/api/schedule_docs", headers=admin).json() == []


def test_removing_a_document_removes_its_lines(client, admin):
    v = make_vehicle(client, admin, year=2022, make="Lexus", model="IS 350")
    body = _read_text(client, admin, v["id"], "lexus_mms_22is").json()
    assert body["items"]
    assert client.delete(f"/api/schedule_docs/{body['doc']['id']}", headers=admin).status_code == 200
    assert client.get(f"/api/schedule_items?vehicle_id={v['id']}", headers=admin).json() == []
    # the vehicle's answers row stays (it belongs to the vehicle, not the document)
    assert len(client.get(f"/api/schedule_settings?vehicle_id={v['id']}", headers=admin).json()) == 1


def test_every_excerpt_reads_as_the_shared_file_says():
    """catalog/schedule_reads.json is what the phone must match, so the server must still give it."""
    shared = json.loads((Path(__file__).resolve().parents[2] / "catalog" / "schedule_reads.json").read_text(encoding="utf-8"))["docs"]
    assert set(shared) == set(DOCS)
    for key, want in shared.items():
        got = json.loads(json.dumps(read_document(DOCS[key]["pages"], DOCS[key]["numbers"])))
        assert {k: got[k] for k in want if k != "items"} == {k: v for k, v in want.items() if k != "items"}, key
        assert [{k: i.get(k) for k in w if k != "sort"} for i, w in zip(got["items"], want["items"])] == [{k: v for k, v in w.items() if k != "sort"} for w in want["items"]], key
        assert len(got["items"]) == len(want["items"]), key


def test_nissan_severe_jobs_are_due_at_the_points_of_both_lists():
    d = DOCS["nissan_rogue_phev_2026"]
    items = {(i["name"], i["duty"]): i for i in read_document(d["pages"], d["numbers"])["items"]}
    assert items[("Replace engine oil and oil filter", "")]["rule"] == {"t": "every", "d": 7500, "m": 6, "u": "mi"}
    assert items[("Replace engine oil and oil filter", "severe")]["rule"] == {"t": "every", "d": 3750, "m": 3, "u": "mi"}
    assert items[("Replace spark plugs", "")]["rule"] == {"t": "every", "d": 105000, "u": "mi"}      # by mileage only
    assert items[("Replace engine coolant", "")]["rule"] == {"t": "every", "d": 90000, "m": 72, "u": "mi", "fd": 120000, "fm": 96}
    assert items[("Rotate tires", "")]["type_key"] == "tire_rotation"


# --- Kia: a list of boxed jobs per mileage with a severe-use table, and a chart of letters (D207) ----------------
def _kia(key):
    return {(i["name"], i["duty"], i["applies"]): i for i in read(key)["items"]}


def test_kia_lists_become_rules():
    r = read("kia_forte_2014")
    assert (r["title"], r["state"], r["state_page"]) == ("Owner's Manual", "included", "PDF p. 375")
    items = _kia("kia_forte_2014")
    rule = lambda name, duty="", applies="": items[(name, duty, applies)]["rule"]  # noqa: E731
    # The interval a job prints for itself wins over the lists it is in, one for each engine.
    assert rule("Replace engine oil and filter", applies="turbo=no") == {"t": "every", "d": 7500, "m": 12, "u": "mi"}
    assert rule("Replace engine oil and filter", applies="turbo=yes") == {"t": "every", "d": 5000, "m": 6, "u": "mi", "fd": 3000, "fm": 6}
    assert rule("Rotate tires") == {"t": "every", "d": 7500, "m": 12, "u": "mi"}
    assert rule("Replace coolant") == {"t": "every", "d": 30000, "m": 24, "u": "mi", "fd": 120000, "fm": 120}
    assert rule("Inspect drive belt") == {"t": "every", "d": 15000, "m": 24, "u": "mi", "fd": 60000, "fm": 72}
    # "(Continued)" in the next column or page still belongs to its own list.
    assert rule("Replace air cleaner filter") == {"t": "every", "d": 30000, "m": 24, "u": "mi"}
    assert rule("Replace spark plugs (iridium coated)", applies="turbo=yes") == {"t": "every", "d": 45000, "m": 36, "u": "mi"}
    assert rule("Replace spark plugs (iridium coated)", applies="turbo=no") == {"t": "every", "d": 105000, "m": 84, "u": "mi"}
    assert 30000 not in rule("Inspect air cleaner filter")["d"]
    assert items[("Replace climate control air filter", "", "")]["type_key"] == "cabin_filter"


def test_kia_severe_use_table():
    items = _kia("kia_forte_2014")
    assert items[("Replace engine oil and filter", "severe", "turbo=no")]["rule"] == {"t": "every", "d": 3750, "m": 6, "u": "mi"}
    assert items[("Replace engine oil and filter", "severe", "turbo=yes")]["rule"] == {"t": "every", "d": 3000, "m": 3, "u": "mi"}
    fluid = items[("Replace automatic transaxle fluid", "severe", "")]
    assert fluid["rule"] == {"t": "every", "d": 60000, "u": "mi"} and "no check or service required" in fluid["notes"]
    # "More frequently" keeps the everyday interval and says so.
    air = items[("Replace air cleaner filter", "severe", "")]
    assert air["rule"]["d"] == 30000 and air["notes"].startswith("More often than this in severe use") and "sandy areas" in air["notes"]


def test_kia_chart_of_letters():
    r = read("kia_forte_guide_2014")
    assert (r["title"], r["models"], r["state"]) == ("Features & Functions Guide", "Forte", "included")
    items = _kia("kia_forte_guide_2014")
    assert items[("Replace engine oil and engine oil filter", "", "turbo=no")]["rule"] == {"t": "every", "d": 7500, "u": "mi"}
    assert items[("Replace engine oil and engine oil filter", "", "turbo=yes")]["rule"] == {"t": "every", "d": 5000, "m": 6, "u": "mi", "fd": 3000, "fm": 6}
    assert items[("Replace spark plugs", "", "")]["rule"] == {"t": "points", "d": [105000], "m": [], "u": "mi"}
    assert items[("Replace engine coolant", "", "")]["rule"]["d"] == [120000]
    assert items[("Inspect disc brakes and pads", "", "")]["notes"] == "If equipped."
    assert items[("Check tire pressure", "", "")]["rule"] == {"t": "every", "m": 1}
