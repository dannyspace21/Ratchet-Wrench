"""The person can delete a saved owner's-manual PDF themselves; a link is kept; the specs are NEVER touched."""

from app import manual_fetch as mf
from app.uploads import file_path

from conftest import make_user, make_vehicle
from test_manual_specs import TOYOTA_STYLE, _manual_pdf

URL = "https://assets.sipb.toyota.com/publications/en/om-s/OM24636U/pdf/OM24636U.pdf"


def _specs(client, admin, vehicle):
    return sorted((s["key"], s["value"], s["source"]) for s in client.get(f"/api/specs?vehicle_id={vehicle['id']}", headers=admin).json())


def _save_specs(client, admin, vehicle):
    r = client.post(f"/api/vehicles/{vehicle['id']}/manual/apply", headers=admin,
                    json={"fields": [{"key": "oil_type", "value": "0W-20 (API SN)"}, {"key": "brake_fluid_type", "value": "DOT 3"}]})
    assert r.status_code == 200, r.text


def _manual_attachments(client, admin, vehicle):
    return [a for a in client.get(f"/api/attachments?vehicle_id={vehicle['id']}", headers=admin).json() if a["category"] == "manual"]


def test_uploaded_manual_pdf_can_be_deleted_and_specs_stay(client, admin):
    v = make_vehicle(client, admin, year=2015)
    r = client.post(f"/api/vehicles/{v['id']}/manual/scan", headers=admin, files={"file": ("m.pdf", _manual_pdf(TOYOTA_STYLE), "application/pdf")})
    att = r.json()["attachment"]
    assert att["has_file"] and file_path(_stored_name(att["id"])).exists()
    _save_specs(client, admin, v)
    before = _specs(client, admin, v)
    assert before

    d = client.delete(f"/api/attachments/{att['id']}/file", headers=admin)
    assert d.status_code == 200 and d.json() == {"removed": True, "kept_link": None, "attachment": None}
    assert _manual_attachments(client, admin, v) == []                     # no link to keep, so the record goes too
    assert not file_path(_stored_name(att["id"], deleted=True)).exists()   # and the PDF is gone from disk
    assert _specs(client, admin, v) == before                              # the specs are untouched, whatever happened to the PDF


def test_manual_from_a_link_keeps_its_link_and_can_be_read_again(client, admin, monkeypatch):
    pdf = _manual_pdf(TOYOTA_STYLE)
    monkeypatch.setattr(mf, "fetch", lambda url, max_bytes, progress=None: mf.Fetched(url, "pdf", data=pdf))
    v = make_vehicle(client, admin, year=2015)
    r = client.post(f"/api/vehicles/{v['id']}/manual/scan", headers=admin, data={"urls": URL})
    att = r.json()["attachment"]
    assert att["caption"].endswith(URL), att["caption"]                    # the link is stored with the manual
    _save_specs(client, admin, v)
    before = _specs(client, admin, v)

    d = client.delete(f"/api/attachments/{att['id']}/file", headers=admin)
    assert d.status_code == 200 and d.json()["kept_link"] == URL
    left = _manual_attachments(client, admin, v)
    assert len(left) == 1 and left[0]["id"] == att["id"] and left[0]["has_file"] is False and left[0]["caption"].endswith(URL)
    assert _specs(client, admin, v) == before
    # The kept link can be read again.
    again = client.post(f"/api/vehicles/{v['id']}/manual/scan", headers=admin, data={"urls": URL})
    assert again.status_code == 200 and any(s["key"] == "oil_type" for s in again.json()["specs"])


def test_only_the_owner_can_delete_and_only_a_saved_manual_file(client, admin):
    v = make_vehicle(client, admin, year=2015)
    att = client.post(f"/api/vehicles/{v['id']}/manual/scan", headers=admin,
                      files={"file": ("m.pdf", _manual_pdf(TOYOTA_STYLE), "application/pdf")}).json()["attachment"]
    other = make_user(client, admin, "someone-else")
    assert client.delete(f"/api/attachments/{att['id']}/file", headers=other).status_code == 404
    assert client.delete(f"/api/attachments/{att['id']}/file").status_code == 401
    assert client.delete(f"/api/attachments/{att['id']}/file", headers=admin).status_code == 200
    assert client.delete(f"/api/attachments/{att['id']}/file", headers=admin).status_code in (404, 409)   # already gone
    photo = client.post("/api/attachments", headers=admin, data={"vehicle_id": v["id"], "category": "photo"},
                        files={"file": ("p.png", _png(), "image/png")})
    assert photo.status_code == 201
    assert client.delete(f"/api/attachments/{photo.json()['id']}/file", headers=admin).status_code == 400   # photos aren't touched by this


def _png():
    import io

    from PIL import Image
    buf = io.BytesIO()
    Image.new("RGB", (8, 8), (200, 30, 30)).save(buf, "PNG")
    return buf.getvalue()


def _stored_name(attachment_id, deleted=False):
    """The stored file name of an attachment (read from the database, since the API doesn't expose it)."""
    from sqlalchemy import select

    from app.database import session_scope
    from app.models import Attachment
    with session_scope() as db:
        if deleted:
            return _LAST.get(attachment_id, "0" * 32)
        name = db.scalar(select(Attachment.stored_name).where(Attachment.id == attachment_id))
        _LAST[attachment_id] = name
        return name


_LAST: dict[str, str] = {}
