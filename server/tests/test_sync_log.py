"""D176: the server log says what a phone sent and what it refused, so a sync problem can be seen."""

import logging
import uuid

from conftest import login_android


def test_sync_log_names_received_and_refused(client, caplog):
    phone = login_android(client)
    good = {"id": str(uuid.uuid4()), "kind": "car", "make": "Honda", "model": "Civic", "updated_at": "2026-12-21T10:00:00Z"}
    bad = {"id": str(uuid.uuid4()), "kind": "car", "updated_at": "2026-12-21T10:00:00Z"}
    with caplog.at_level(logging.INFO, logger="ratchet.sync"):
        r = client.post("/api/sync", json={"vehicles": [good, bad]}, headers=phone)
    assert r.status_code == 200, r.text
    statuses = [x["status"] for x in r.json()["results"]["vehicles"]]
    assert statuses == ["applied", "rejected"]
    text = caplog.text
    assert "received 2 vehicles" in text
    assert "refused 1 vehicles: Give the vehicle a make or a nickname." in text
