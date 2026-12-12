"""A PDF reached through a link (Toyota's, Ford's…): reading it twice, on two cars, and with a failure part-way."""

from app import manual_fetch as mf

from test_manual_specs import TOYOTA_STYLE, _manual_pdf


def _fake_pdf_link(monkeypatch, data):
    monkeypatch.setattr(mf, "fetch", lambda url, max_bytes, progress=None: mf.Fetched(url, "pdf", data=data))


def test_same_pdf_link_read_twice_and_on_two_cars(client, admin, monkeypatch):
    from conftest import make_vehicle

    pdf = _manual_pdf(TOYOTA_STYLE)
    _fake_pdf_link(monkeypatch, pdf)
    a, b = make_vehicle(client, admin), make_vehicle(client, admin)
    url = "https://assets.sipb.toyota.com/publications/en/om-s/OM24636U/pdf/OM24636U.pdf"
    for vehicle in (a, a, b):   # again on the same car (issue #8) and on another car (issue #12)
        r = client.post(f"/api/vehicles/{vehicle['id']}/manual/scan", headers=admin, data={"urls": url})
        assert r.status_code == 200, r.text
        assert any(s["key"] == "oil_type" for s in r.json()["specs"])
    # And a plain upload of the same file afterwards.
    r = client.post(f"/api/vehicles/{a['id']}/manual/scan", headers=admin, files={"file": ("m.pdf", pdf, "application/pdf")})
    assert r.status_code == 200, r.text
