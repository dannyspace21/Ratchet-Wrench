"""Automated test-garage coverage: deterministic data, cost invariants and API persistence."""
from __future__ import annotations
import json
from vehicle_garage import build_garage, validate


def test_default_garage_has_120_diverse_vehicles_and_edge_cases():
    data=build_garage()
    report=validate(data)
    assert report["vehicles"]==120
    assert report["manufacturers"]>=20
    assert report["distinct_models"]>=100
    assert {"car","motorcycle"}<=set(report["vehicle_types"])
    assert {"gasoline","hybrid","electric","diesel"}<=set(report["powertrains"])
    assert report["maintenance_and_repair_records"]>=200
    assert {"missing_vin","high_mileage","no_history","zero_cost_service"}<=set(report["edge_cases"])


def test_generation_is_reproducible_for_same_seed():
    assert json.dumps(build_garage(seed=42),sort_keys=True)==json.dumps(build_garage(seed=42),sort_keys=True)


def test_lifetime_totals_and_itemized_costs_reconcile_independently():
    for vehicle in build_garage()["vehicles"]:
        assert sum((e["cost_cents"] or 0) for e in vehicle["entries"])==vehicle["expected_total_cost_cents"]
        for entry in vehicle["entries"]:
            split=[entry["parts_cost_cents"],entry["labor_cost_cents"],entry["other_cost_cents"]]
            if entry["cost_cents"] is not None and not entry["total_override"] and any(x is not None for x in split):
                assert entry["cost_cents"]==sum(x or 0 for x in split)


def test_nhtsa_match_is_not_claimed_without_a_catalog():
    data=build_garage()
    assert data["nhtsa_catalog"]["status"]=="not_checked"
    assert all(v["nhtsa_model_match"] is None for v in data["vehicles"])
    assert all(v["specification_provenance"].startswith("Synthetic") for v in data["vehicles"])


def test_motorcycles_and_evs_have_distinct_scenario_profiles():
    data=build_garage()
    motorcycles=[v for v in data["vehicles"] if v["kind"]=="motorcycle"]
    electric=[v for v in data["vehicles"] if v["specs"]["fuel_type"]["value"]=="electric"]
    assert motorcycles and electric
    assert all("door_count" not in v["specs"] for v in motorcycles)
    assert all(v["specs"]["engine"]["source"]=="synthetic_test_profile" for v in electric)


def test_partial_nhtsa_failure_is_not_reported_as_a_missing_model(tmp_path):
    catalog=tmp_path/"nhtsa.json"
    catalog.write_text(json.dumps({"status":"partial","makes":{
        "BMW":{"status":"error","models":[]},"Toyota":{"status":"ok","models":["Camry"]}}}))
    data=build_garage(nhtsa_catalog=str(catalog))
    bmw=next(v for v in data["vehicles"] if v["make"]=="BMW")
    camry=next(v for v in data["vehicles"] if v["make"]=="Toyota" and v["model"]=="Camry")
    corolla=next(v for v in data["vehicles"] if v["make"]=="Toyota" and v["model"]=="Corolla")
    assert bmw["nhtsa_model_match"] is None
    assert camry["nhtsa_model_match"] is True
    assert corolla["nhtsa_model_match"] is False


def test_bad_dataset_size_is_rejected():
    import pytest
    with pytest.raises(ValueError): build_garage(count=0)
    with pytest.raises(ValueError): build_garage(count=1000)


def test_full_garage_round_trips_through_isolated_application_database(client,admin):
    """Create all 120 vehicle scenarios and persist entries, parts and reminders.

    conftest.py points RW_DATA_DIR at pytest's temporary directory and disables
    sample seeding. No user's live or production database is reachable here.
    """
    data=build_garage(count=120,seed=20261129)
    created=[]; expected_cost=0; expected_entries=0; expected_parts=0
    for scenario in data["vehicles"]:
        payload={"kind":scenario["kind"],"year":scenario["year"],"make":scenario["make"],
                 "model":scenario["model"],"trim":scenario["trim"],"nickname":scenario["nickname"],
                 "current_mileage":scenario["current_mileage"],"mileage_unit":"mi","vin":scenario["vin"] or ""}
        response=client.post("/api/vehicles",json=payload,headers=admin)
        assert response.status_code==201,response.text
        vehicle=response.json(); created.append(vehicle["id"])
        if len(created)<=10:
            for spec_key in ("engine","fuel_type","drive_type","body_style"):
                spec_response=client.post("/api/specs",headers=admin,json={
                    "vehicle_id":vehicle["id"],"key":spec_key,
                    "value":scenario["specs"][spec_key]["value"],"source":"unverified"})
                assert spec_response.status_code==201,spec_response.text
        is_bike=scenario["kind"]=="motorcycle"
        reminder=client.post("/api/reminders",headers=admin,json={
            "vehicle_id":vehicle["id"],"type_key":"chain_lube" if is_bike else "oil_change",
            "title":"Test service reminder","interval_miles":5000,"interval_months":6,
            "last_done_date":"2025-01-01","last_done_mileage":max(0,scenario["current_mileage"]-5000),
            "enabled":True})
        assert reminder.status_code==201,reminder.text

        for source in scenario["entries"][:2]:
            entry_payload={"vehicle_id":vehicle["id"],"kind":source["kind"],
                "type_key":source["type_key"],"date":source["date"],
                "mileage":source["mileage"],"description":"Automated test-garage API round-trip",
                "cost_cents":source["cost_cents"],"parts_cost_cents":source["parts_cost_cents"],
                "labor_cost_cents":source["labor_cost_cents"],"other_cost_cents":source["other_cost_cents"],
                "performed_by":"shop"}
            saved=client.post("/api/entries",json=entry_payload,headers=admin)
            assert saved.status_code==201,saved.text
            entry=saved.json(); expected_entries+=1; expected_cost+=entry["cost_cents"] or 0
            part=source["parts"][0]
            part_response=client.post("/api/entry_parts",headers=admin,json={
                "vehicle_id":vehicle["id"],"entry_id":entry["id"],"name":part["name"],
                "brand":part["brand"],"part_number":part["part_number"],"origin":part["origin"],
                "quantity":part["quantity"],"unit_cost_cents":part["unit_cost_cents"]})
            assert part_response.status_code==201,part_response.text
            expected_parts+=1

    vehicles=client.get("/api/vehicles",headers=admin)
    entries=client.get("/api/entries",headers=admin)
    reminders=client.get("/api/reminders",headers=admin)
    parts=client.get("/api/entry_parts",headers=admin)
    assert vehicles.status_code==200 and len(vehicles.json())==120
    assert entries.status_code==200 and len(entries.json())==expected_entries
    assert reminders.status_code==200 and len(reminders.json())==120
    assert parts.status_code==200 and len(parts.json())==expected_parts
    assert sum(x["cost_cents"] or 0 for x in entries.json())==expected_cost
    assert len(set(created))==120
    pdf=client.get(f"/api/vehicles/{created[0]}/report.pdf",headers=admin)
    assert pdf.status_code==200 and pdf.content[:4]==b"%PDF"
