"""The models built into the app (D193): the cases shared with the phone, the real list, and the Add vehicle form's endpoint."""

import json
from pathlib import Path

from app import catalog
from app.routers import vehicles

ROOT = Path(__file__).resolve().parents[2]


def test_shared_cases(monkeypatch):
    t = json.loads((ROOT / "catalog" / "vehicle_models_tests.json").read_text(encoding="utf-8"))
    monkeypatch.setattr(catalog, "vehicle_models", lambda: t["list"])
    for c in t["cases"]:
        assert catalog.built_in_models(c["make"], c["year"], c["kind"]) == c["models"], c


def test_every_make_offered_has_models():
    for kind, makes in catalog.load_catalog()["make_names"].items():
        for make in makes:
            assert catalog.built_in_models(make, None, kind), f"{kind} {make}"
    assert "Corolla" in catalog.built_in_models("Toyota", 2015, "car")


def test_endpoint_works_without_nhtsa(client, admin, monkeypatch):
    def down(*_):
        raise RuntimeError("Could not reach the NHTSA vehicle database. Type the model instead.")

    monkeypatch.setattr(vehicles, "nhtsa_models", down)
    r = client.get("/api/vehicle-models?make=Toyota&year=2015", headers=admin)
    assert r.status_code == 200 and "Corolla" in r.json()["models"] and r.json()["checked"] is False
    assert client.get("/api/vehicle-models?make=Nobody", headers=admin).status_code == 502
    monkeypatch.setattr(vehicles, "nhtsa_models", lambda *_: ["COROLLA", "Newest"])
    r = client.get("/api/vehicle-models?make=Toyota&year=2015", headers=admin).json()
    assert "Newest" in r["models"] and "COROLLA" not in r["models"] and r["checked"] is True
    assert "Newest" not in client.get("/api/vehicle-models?make=Toyota&year=2015&live=false", headers=admin).json()["models"]
