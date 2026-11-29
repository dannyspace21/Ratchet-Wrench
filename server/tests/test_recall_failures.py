"""When NHTSA can't be reached, the error says WHY (issue #11) and the lookup retries before giving up."""

import socket
import ssl
import urllib.error

import pytest

from app import vin


@pytest.fixture(autouse=True)
def _no_waiting(monkeypatch):
    import time

    monkeypatch.setattr(time, "sleep", lambda s: None)
    vin._RECALL_CACHE.clear()


def _always(monkeypatch, exc):
    calls = []

    def fake(req, timeout=None):
        calls.append(req.full_url)
        raise exc

    monkeypatch.setattr(vin.urllib.request, "urlopen", fake)
    return calls


@pytest.mark.parametrize("exc, words", [
    (urllib.error.HTTPError("u", 503, "Service Unavailable", {}, None), "HTTP 503"),
    (urllib.error.HTTPError("u", 403, "Forbidden", {}, None), "HTTP 403"),
    (urllib.error.URLError(socket.gaierror(-2, "Name or service not known")), "address couldn't be found"),
    (urllib.error.URLError(ssl.SSLCertVerificationError("bad cert")), "certificate was rejected"),
    (urllib.error.URLError(ssl.SSLError("handshake")), "secure connection failed"),
    (TimeoutError("timed out"), "too long to answer"),
    (urllib.error.URLError(TimeoutError("timed out")), "too long to answer"),
    (urllib.error.URLError(ConnectionRefusedError()), "connection was refused"),
    (ConnectionResetError(), "connection was dropped"),
])
def test_the_real_reason_is_in_the_message_and_it_tries_three_times(monkeypatch, exc, words):
    calls = _always(monkeypatch, exc)
    with pytest.raises(RuntimeError) as e:
        vin.nhtsa_recalls("Kia", "Forte", 2014)
    assert len(calls) == 3
    assert words in str(e.value) and "Could not reach the NHTSA recall database" in str(e.value)
    assert "Check my VIN on NHTSA" in str(e.value)


def test_a_flaky_first_two_requests_still_work(monkeypatch):
    import io
    import json

    n = {"i": 0}

    class Resp(io.BytesIO):
        def __enter__(self):
            return self

        def __exit__(self, *a):
            return False

    def fake(req, timeout=None):
        n["i"] += 1
        if n["i"] < 3:
            raise urllib.error.HTTPError("u", 503, "busy", {}, None)
        return Resp(json.dumps({"results": [{"NHTSACampaignNumber": "20V750000", "Component": "ENGINE", "Summary": "x",
                                             "ReportReceivedDate": "02/12/2020"}]}).encode())

    monkeypatch.setattr(vin.urllib.request, "urlopen", fake)
    got = vin.nhtsa_recalls("Kia", "Forte", 2014)
    assert n["i"] == 3 and got[0]["campaign"] == "20V750000"


def test_the_refresh_endpoint_passes_the_reason_on(client, admin, monkeypatch):
    from conftest import make_vehicle

    v = make_vehicle(client, admin, year=2014)
    _always(monkeypatch, urllib.error.HTTPError("u", 503, "busy", {}, None))
    r = client.post(f"/api/vehicles/{v['id']}/recalls/refresh", headers=admin)
    assert r.status_code == 502 and "HTTP 503" in r.json()["detail"]


def test_vin_decode_failure_names_the_reason_and_retries(monkeypatch):
    calls = _always(monkeypatch, urllib.error.HTTPError("u", 503, "busy", {}, None))
    with pytest.raises(RuntimeError) as e:
        vin.decode_with_nhtsa("3VV2B7AX3KM000000")
    assert len(calls) == 2 and "HTTP 503" in str(e.value) and "NHTSA VIN service" in str(e.value)


def _http_400(body: bytes | None):
    import io

    return urllib.error.HTTPError("u", 400, "Bad Request", {}, io.BytesIO(body) if body is not None else None)


def test_issue_26_nhtsa_400_with_an_empty_result_means_no_recalls_not_a_failure(monkeypatch):
    """Real answer for the 2021 Mazda6 (VIN JM1GL1WYXM1617267): HTTP 400 with {"Count":0,"Message":"Results returned successfully","results":[]}."""
    calls = _always(monkeypatch, _http_400(b'{"Count":0,"Message":"Results returned successfully","results":[]}'))
    assert vin.nhtsa_recalls("Mazda", "Mazda6", 2021) == []
    assert len(calls) == 1          # an answer: no retries


@pytest.mark.parametrize("body", [None, b"", b"<html>Bad Request</html>", b'{"error":"bad"}', b'{"results":"x"}'])
def test_a_400_that_is_not_the_no_recalls_answer_is_still_a_failure(monkeypatch, body):
    calls = _always(monkeypatch, _http_400(body))
    with pytest.raises(RuntimeError) as e:
        vin.nhtsa_recalls("Mazda", "Mazda6", 2021)
    assert "HTTP 400" in str(e.value) and len(calls) == 3


def test_the_refresh_endpoint_reports_zero_recalls_for_a_400_no_recalls_answer(client, admin, monkeypatch):
    from conftest import make_vehicle

    v = make_vehicle(client, admin, year=2021)
    _always(monkeypatch, _http_400(b'{"Count":0,"Message":"Results returned successfully","results":[]}'))
    r = client.post(f"/api/vehicles/{v['id']}/recalls/refresh", headers=admin)
    assert r.status_code == 200 and r.json()["total"] == 0
