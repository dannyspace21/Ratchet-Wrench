"""In-app bug reports -> GitHub issues (the GitHub call itself is replaced by a fake)."""

import pytest

from app.config import get_settings
from app.routers import bugs


def _key(monkeypatch, value):
    monkeypatch.setenv("RW_ISSUE_TOKEN", value)
    get_settings.cache_clear()


@pytest.fixture(autouse=True)
def _restore():
    yield
    get_settings.cache_clear()


@pytest.fixture
def github(monkeypatch):
    sent = []
    _key(monkeypatch, "test-token")
    monkeypatch.setattr(bugs, "send_issue", lambda repo, token, title, body, timeout=15.0, labels=None: sent.append(
                            (repo, token, title, body, labels)) or {"number": 42, "url": f"https://github.com/{repo}/issues/42"})
    bugs._sent.clear()
    return sent


def test_report_becomes_an_issue(client, admin, github):
    assert client.get("/api/bug-report", headers=admin).json()["enabled"] is True
    r = client.post("/api/bug-report", headers=admin, json={
        "summary": "Camera buttons hard to see", "what_happened": "Ping @someone please", "steps": "1. Scan VIN",
        "details": "Browser: test"})
    assert r.status_code == 200 and r.json()["number"] == 42
    repo, token, title, body, labels = github[0]
    assert repo == "dannyspace21/Ratchet-Wrench" and token == "test-token"
    assert title == "[Bug] Camera buttons hard to see"
    assert labels is None  # the sender's default: bug + user-report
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
    repo, token, title, body, labels = github[0]
    assert repo == "dannyspace21/Ratchet-Wrench" and token == "test-token"
    assert title == "[Feature] Dark mode for the phone app"
    assert labels == ["user-report"]            # never "bug"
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


def test_send_issue_labels(monkeypatch):
    seen = {}
    class R:
        def __enter__(s): return s
        def __exit__(s, *a): pass
        def read(s): return b'{"number": 7, "html_url": "https://github.com/o/r/issues/7"}'
    def fake(req, timeout=0):
        import json as j; seen["labels"] = j.loads(req.data)["labels"]; return R()
    monkeypatch.setattr(bugs.urllib.request, "urlopen", fake)
    bugs.send_issue("o/r", "t", "T", "B"); assert seen["labels"] == ["bug", "user-report"]
    bugs.send_issue("o/r", "t", "T", "B", labels=["user-report"]); assert seen["labels"] == ["user-report"]
