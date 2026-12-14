"""In-app bug reports -> the relay -> GitHub issues (the relay call itself is replaced by a fake)."""

import pytest

from app.config import get_settings
from app.routers import bugs


RELAY = "https://ratchet-wrench-reports.dsm-develops.workers.dev/"


def _key(monkeypatch, value):
    monkeypatch.setenv("RW_REPORT_RELAY_URL", value)
    get_settings.cache_clear()


@pytest.fixture(autouse=True)
def _restore():
    yield
    get_settings.cache_clear()


@pytest.fixture
def github(monkeypatch):
    sent = []
    _key(monkeypatch, RELAY)
    monkeypatch.setattr(bugs, "send_issue", lambda relay, title, body, kind, client, timeout=15.0: sent.append(
                            (relay, client, title, body, kind)) or {"number": 42, "url": "https://github.com/o/r/issues/42"})
    bugs._sent.clear()
    return sent


def test_report_becomes_an_issue(client, admin, github):
    assert client.get("/api/bug-report", headers=admin).json()["enabled"] is True
    r = client.post("/api/bug-report", headers=admin, json={
        "summary": "Camera buttons hard to see", "what_happened": "Ping @someone please", "steps": "1. Scan VIN",
        "details": "Browser: test"})
    assert r.status_code == 200 and r.json()["number"] == 42
    relay, client, title, body, kind = github[0]
    assert relay == RELAY and len(client) == 32 and admin_id_not_in(client)
    assert title == "[Bug] Camera buttons hard to see"
    assert kind == "bug"  # the relay labels it bug + user-report
    assert "@​someone" in body and "## Steps to reproduce" in body and "Browser: test" in body


def test_rate_limited_and_validated(client, admin, github):
    assert client.post("/api/bug-report", headers=admin, json={"summary": "x"}).status_code == 422  # too short
    assert client.post("/api/bug-report", headers=admin, json={"summary": "First report"}).status_code == 200
    assert client.post("/api/bug-report", headers=admin, json={"summary": "Second report"}).status_code == 429


def test_needs_sign_in_and_a_key(client, admin, monkeypatch):
    assert client.post("/api/bug-report", json={"summary": "No login here"}).status_code == 401
    _key(monkeypatch, "")
    assert client.get("/api/bug-report", headers=admin).json()["enabled"] is False
    assert client.post("/api/bug-report", headers=admin, json={"summary": "No key set up"}).status_code == 503


def test_feature_request_becomes_an_issue_labelled_user_report(client, admin, github):
    r = client.post("/api/feature-request", headers=admin, json={
        "title": "Dark mode for the phone app", "description": "Please add it, cc @someone",
        "problem": "Too bright at night"})
    assert r.status_code == 200 and r.json()["number"] == 42
    relay, client, title, body, kind = github[0]
    assert relay == RELAY
    assert title == "[Feature] Dark mode for the phone app"
    assert kind == "feature"                     # the relay labels it user-report only, never "bug"
    assert "@​someone" in body and "## Suggestion" in body and "Too bright at night" in body


def test_feature_request_optional_details_and_validation(client, admin, github):
    assert client.post("/api/feature-request", headers=admin, json={"title": "abc"}).status_code == 422
    assert client.post("/api/feature-request", headers=admin, json={"title": "Export to PDF", "extra": 1}).status_code == 422
    assert client.post("/api/feature-request", headers=admin, json={"title": "Export to PDF"}).status_code == 200
    assert "## The problem" not in github[0][3]


def test_feature_request_shares_the_rate_limit_and_needs_sign_in_and_key(client, admin, github, monkeypatch):
    assert client.post("/api/feature-request", json={"title": "No login here"}).status_code == 401
    assert client.post("/api/feature-request", headers=admin, json={"title": "First idea"}).status_code == 200
    assert client.post("/api/bug-report", headers=admin, json={"summary": "A bug right after"}).status_code == 429
    _key(monkeypatch, "")
    assert client.post("/api/feature-request", headers=admin, json={"title": "No key set up"}).status_code == 503


def admin_id_not_in(client):
    return "-" not in client  # a hex hash, not the account id


def test_relay_is_the_default_and_no_key_is_needed(monkeypatch):
    monkeypatch.delenv("RW_REPORT_RELAY_URL", raising=False)
    get_settings.cache_clear()
    s = get_settings()
    assert s.report_relay_url == RELAY
    assert not hasattr(s, "issue_token")


def test_send_issue_posts_to_the_relay(monkeypatch):
    seen = {}
    class R:
        def __enter__(s): return s
        def __exit__(s, *a): pass
        def read(s): return b'{"number": 7, "url": "https://github.com/o/r/issues/7"}'
    def fake(req, timeout=0):
        import json as j; seen["url"] = req.full_url; seen["data"] = j.loads(req.data); seen["auth"] = req.get_header("Authorization"); return R()
    monkeypatch.setattr(bugs.urllib.request, "urlopen", fake)
    assert bugs.send_issue(RELAY, "T", "B", "feature", "c1") == {"number": 7, "url": "https://github.com/o/r/issues/7"}
    assert seen["url"] == RELAY and seen["auth"] is None
    assert seen["data"] == {"title": "T", "body": "B", "kind": "feature", "client": "c1"}
    with pytest.raises(ValueError):
        bugs.send_issue("http://plain.example/", "T", "B", "bug", "c1")


def test_relay_limit_is_passed_on(client, admin, monkeypatch):
    import io
    import urllib.error
    _key(monkeypatch, RELAY)
    bugs._sent.clear()
    def refuse(req, timeout=0):
        raise urllib.error.HTTPError(req.full_url, 429, "Too Many", {}, io.BytesIO(b'{"error": "Please wait a minute before sending another report."}'))
    monkeypatch.setattr(bugs.urllib.request, "urlopen", refuse)
    r = client.post("/api/bug-report", headers=admin, json={"summary": "Relay says slow down"})
    assert r.status_code == 429 and "wait a minute" in r.json()["detail"]
