"""Owner's manual from pasted links or pasted text — and the safety rules
that stop a pasted link from reaching the home network."""

import socket

import pytest

from app import manual_fetch as mf
from app.manual_fetch import LinkError, fetch, html_to_text, parse_links

MANUAL_HTML = """<html><head><title>x</title><style>p{color:red}</style><script>alert('Engine oil 99W-99')</script></head>
<body><h2>Capacities and specifications</h2><table>
<tr><td>Engine oil</td><td>Oil grade 0W-20 API SP</td></tr>
<tr><td>Oil capacity with filter</td><td>4.8 L (5.1 qt)</td></tr>
<tr><td>Brake fluid</td><td>DOT 3</td></tr></table></body></html>"""


def _resolves_to(monkeypatch, address):
    monkeypatch.setattr(socket, "getaddrinfo", lambda host, *a, **k: [(socket.AF_INET, socket.SOCK_STREAM, 6, "", (address, 443))])


def test_html_becomes_text_without_scripts():
    t = html_to_text(MANUAL_HTML)
    assert "Engine oil Oil grade 0W-20 API SP" in t and "99W-99" not in t and "color" not in t


@pytest.mark.parametrize("url, words", [
    ("http://example.com/manual.pdf", "https"),
    ("https://user:pw@example.com/m.pdf", "normal web address"),
    ("https://example.com:8443/m.pdf", "standard https port"),
    ("https://127.0.0.1/m.pdf", "numeric address"),
    ("https://[::1]/m.pdf", "numeric address"),
    ("file:///etc/passwd", "https"),
])
def test_unsafe_links_are_refused(url, words):
    with pytest.raises(LinkError, match=words):
        fetch(url, 1000)


@pytest.mark.parametrize("address", ["127.0.0.1", "192.168.1.1", "10.0.0.5", "169.254.169.254", "100.64.0.1", "::1", "fd00::1"])
def test_names_pointing_home_are_refused(monkeypatch, address):
    _resolves_to(monkeypatch, address)
    with pytest.raises(LinkError, match="private or local"):
        fetch("https://router.example.com/", 1000)


class _FakeResponse:
    def __init__(self, status, headers, body=b""):
        self.status, self._h, self._b = status, headers, body

    def getheader(self, k, default=None):
        return self._h.get(k, default)

    def getheaders(self):
        return list(self._h.items())

    def read(self, n):
        out, self._b = self._b[:n], self._b[n:]
        return out


def _fake_web(monkeypatch, routes):
    """routes: {host: (status, headers, body)}; every host resolves to a public address."""
    _resolves_to(monkeypatch, "93.184.215.14")
    seen = []

    class Conn:
        def __init__(self, host, address):
            self.host = host

        def request(self, method, path, headers):
            seen.append(self.host + path)

        def getresponse(self):
            return _FakeResponse(*routes[self.host])

        def close(self):
            pass

    monkeypatch.setattr(mf, "_PinnedHTTPS", Conn)
    return seen


def test_redirect_to_a_private_address_is_refused(monkeypatch):
    _fake_web(monkeypatch, {"cdn.example.com": (302, {"Location": "https://192.168.1.1/admin"})})
    with pytest.raises(LinkError, match="numeric address"):
        fetch("https://cdn.example.com/manual", 1000)


def test_web_page_and_pdf_are_recognised(monkeypatch):
    _fake_web(monkeypatch, {"a.example.com": (200, {"Content-Type": "text/html; charset=utf-8"}, MANUAL_HTML.encode()),
                            "b.example.com": (200, {"Content-Type": "application/octet-stream"}, b"%PDF-1.7 ...")})
    page = fetch("https://a.example.com/specs", 100_000)
    assert page.kind == "text" and "4.8 L (5.1 qt)" in page.text
    assert fetch("https://b.example.com/m", 100_000).kind == "pdf"


def test_too_big_and_sign_in_pages(monkeypatch):
    _fake_web(monkeypatch, {"a.example.com": (200, {"Content-Type": "text/html"}, b"<p>" + b"x" * 5000),
                            "b.example.com": (403, {})})
    with pytest.raises(LinkError, match="too large"):
        fetch("https://a.example.com/", 1000)
    with pytest.raises(LinkError, match="b.example.com blocked the app from reading this manual"):
        fetch("https://b.example.com/", 1000)


def test_link_list():
    assert parse_links("https://a/1\n https://a/2 , https://a/1") == ["https://a/1", "https://a/2"]
    with pytest.raises(LinkError):
        parse_links("\n".join(f"https://a/{i}" for i in range(21)))


def test_scan_from_links_and_from_pasted_text(client, admin, monkeypatch):
    from conftest import make_vehicle

    v = make_vehicle(client, admin)
    pages = {"https://owners.example.com/p1": "<p>Engine oil: Oil grade 0W-20</p>",
             "https://owners.example.com/p2": "<p>Brake fluid DOT 4</p>"}
    monkeypatch.setattr(mf, "fetch", lambda url, max_bytes, progress=None: mf.Fetched(url, "text", text=html_to_text(pages[url])))
    r = client.post(f"/api/vehicles/{v['id']}/manual/scan", headers=admin, data={"urls": "\n".join(pages)})
    assert r.status_code == 200, r.text
    found = {s["key"]: s["options"][0] for s in r.json()["specs"]}
    assert found["oil_type"]["value"] == "0W-20" and found["oil_type"]["where"] == "link 1 (owners.example.com)"
    assert found["brake_fluid_type"]["value"] == "DOT 4" and found["brake_fluid_type"]["where"].startswith("link 2")

    r = client.post(f"/api/vehicles/{v['id']}/manual/scan", headers=admin, data={"text": "Coolant capacity 7.2 L (7.6 qt)"})
    assert r.status_code == 200
    opt = r.json()["specs"][0]["options"][0]
    assert opt["value"] == "7.2 L (7.6 qt)" and opt["where"] == "pasted text"


def test_links_can_be_turned_off(client, admin, monkeypatch):
    from conftest import make_vehicle
    from app.config import get_settings

    v = make_vehicle(client, admin)
    monkeypatch.setenv("RW_MANUAL_LINKS_ENABLED", "false")
    get_settings.cache_clear()
    r = client.post(f"/api/vehicles/{v['id']}/manual/scan", headers=admin, data={"urls": "https://owners.example.com/p1"})
    assert r.status_code == 403


APP_SHELL = b"""<!doctype html><html><head><title></title><script>(function(){ /* router */ })();</script>
<link rel="stylesheet" href="styles.css"></head><body><app-root></app-root><script src="main.js" type="module"></script></body></html>"""
WAF_403 = b"""<HTML><HEAD><TITLE>ERROR: The request could not be satisfied</TITLE></HEAD><BODY><H1>403 ERROR</H1>
Generated by cloudfront (CloudFront)</BODY></HTML>"""


def test_javascript_only_manual_sites_get_clear_advice(monkeypatch):
    """Like ownersmanual.audi.com: the page is an empty app shell, and its data requests are bot-protected."""
    _fake_web(monkeypatch, {"ownersmanual.example.com": (200, {"Content-Type": "text/html"}, APP_SHELL),
                            "api.example.com": (403, {"Content-Type": "text/html", "Server": "CloudFront"}, WAF_403)})
    with pytest.raises(LinkError, match="Paste text") as e:
        fetch("https://ownersmanual.example.com/app/nar/?language=en_US", 100_000)
    assert "only shows its manual inside a web browser" in str(e.value)
    with pytest.raises(LinkError, match="blocked the app from reading this manual.*download the PDF, then upload it here"):
        fetch("https://api.example.com/web/models/", 100_000)


def test_several_pasted_sections_are_read_together(client, admin):
    from conftest import make_vehicle

    v = make_vehicle(client, admin)
    r = client.post(f"/api/vehicles/{v['id']}/manual/scan", headers=admin, data={"text": [
        "Technical data\nEngine oil: Oil grade 0W-20 API SP", "Light bulbs\nLow beam H7  High beam H15", ""]})
    assert r.status_code == 200, r.text
    found = {s["key"]: s["options"][0] for s in r.json()["specs"]}
    assert found["oil_type"]["where"] == "pasted section 1"
    assert found["bulb_low_beam"]["value"] == "H7" and found["bulb_low_beam"]["where"] == "pasted section 2"


def _shared(name):
    from pathlib import Path
    import json
    return json.loads((Path(__file__).resolve().parents[2] / "catalog" / name).read_text(encoding="utf-8"))


def test_shared_link_cases_match_android():
    from app.manual_fetch import topic_links, topic_text
    c = _shared("manual_link_tests.json")
    assert [list(x) for x in topic_links(c["toc"]["html"], c["toc"]["base_url"])] == c["toc"]["expect"]
    assert [list(x) for x in topic_links(c["toc"]["html"], c["toc"]["base_url"], c["toc"]["prefer"])] == c["toc"]["expect_prefer"]
    assert c["toc"]["expect_prefer"] != c["toc"]["expect"]   # the engine preference matters when there are more topics than the limit
    assert topic_links(c["not_toc"]["html"], c["not_toc"]["base_url"]) == []
    for x in c["html_to_text"]:
        assert html_to_text(x["html"]) == x["expect"]
    assert topic_text(c["topic_text"]["text"], c["topic_text"]["title"]) == c["topic_text"]["expect"]


def test_shared_reader_cases_match_android():
    from app.manual_specs import find_specs
    for c in _shared("manual_tests.json")["cases"]:
        assert find_specs(c["pages"], c.get("titles"), c.get("kind", "car"), c.get("vehicle") or "") == c["expect"], c["name"]


def test_table_of_contents_link_follows_spec_topics(client, admin, monkeypatch):
    """Ford-style manual: the link is a table of contents; its spec topics are opened and labelled."""
    from conftest import make_vehicle

    c = _shared("manual_link_tests.json")
    toc = c["toc"]
    topic = c["html_to_text"][0]["html"]
    seen = []

    def fake_fetch(url, max_bytes, progress=None):
        seen.append(url)
        if url == toc["base_url"]:
            return mf.Fetched(url, "text", text=html_to_text(toc["html"]), html=toc["html"])
        return mf.Fetched(url, "text", text=html_to_text(topic), html=topic)

    monkeypatch.setattr(mf, "fetch", fake_fetch)
    v = make_vehicle(client, admin)
    r = client.post(f"/api/vehicles/{v['id']}/manual/scan", headers=admin, data={"urls": toc["base_url"]})
    assert r.status_code == 200, r.text
    assert len(seen) == 1 + len(toc["expect"])                          # the contents + each spec topic, nothing else
    found = {s["key"]: s["options"] for s in r.json()["specs"]}
    assert found["oil_capacity"][0]["value"] == "5.7 qt (5.4 L)"
    assert found["oil_type"][0]["where"] in {t for _, t in toc["expect"]}  # labelled with a topic title


# --- Issue #115: big manuals from a maker's site (Honda's, 600+ pages, ~40 MB) -------------------------------------

class _Stalls:
    """A response that sends `upto` bytes of `body` (from `start`) and then stalls like a dropped connection."""

    def __init__(self, status, headers, body, start=0, upto=None):
        self.status, self._h = status, headers
        self._b = body[start:upto] if upto is not None else body[start:]
        self._stall = upto is not None

    def getheader(self, k, default=None):
        return self._h.get(k, default)

    def getheaders(self):
        return list(self._h.items())

    def read(self, n):
        if not self._b and self._stall:
            raise TimeoutError("timed out")
        out, self._b = self._b[:n], self._b[n:]
        return out


def _scripted(monkeypatch, answer):
    """answer(headers, n) -> a response; n counts requests.  Records each request's headers."""
    _resolves_to(monkeypatch, "93.184.215.14")
    monkeypatch.setattr(mf, "_wait", lambda s, p: None)
    seen = []

    class Conn:
        def __init__(self, host, addresses):
            pass

        def request(self, method, path, headers):
            seen.append(dict(headers))

        def getresponse(self):
            return answer(seen[-1], len(seen))

        def close(self):
            pass

    monkeypatch.setattr(mf, "_PinnedHTTPS", Conn)
    return seen


def test_a_big_pdf_has_no_size_limit_and_resumes_where_it_stopped(monkeypatch):
    pdf = b"%PDF-1.6\n" + bytes(range(256)) * 40_000          # ~10 MB
    cut = [3_000_000, 7_000_000]

    def answer(headers, n):
        rng = headers.get("Range")
        start = int(rng.split("=")[1].rstrip("-")) if rng else 0
        upto = cut[n - 1] if n - 1 < len(cut) else None
        status = 206 if rng else 200
        return _Stalls(status, {"Content-Length": str(len(pdf) - start), "ETag": '"v1"', "Content-Type": "application/pdf"},
                       pdf, start, upto)

    seen = _scripted(monkeypatch, answer)
    got = fetch("https://content.example.com/OM/manual.PDF", 1000)   # the cap is for web pages only
    assert got.kind == "pdf" and got.data == pdf
    assert [h.get("Range") for h in seen] == [None, "bytes=3000000-", "bytes=7000000-"]
    assert seen[1]["If-Range"] == '"v1"'


def test_a_site_that_cant_resume_starts_over(monkeypatch):
    pdf = b"%PDF-1.4\n" + b"x" * 2_000_000

    def answer(headers, n):
        return _Stalls(200, {"Content-Length": str(len(pdf))}, pdf, 0, 500_000 if n == 1 else None)

    _scripted(monkeypatch, answer)
    assert fetch("https://content.example.com/m.pdf").data == pdf


def test_a_download_that_keeps_moving_is_never_given_up(monkeypatch):
    pdf = b"%PDF-1.4\n" + b"y" * 3_000_000
    step = 200_000                                              # more drops than MAX_RESUMES, but each one gets further

    def answer(headers, n):
        rng = headers.get("Range")
        start = int(rng.split("=")[1].rstrip("-")) if rng else 0
        end = start + step
        return _Stalls(206 if rng else 200, {"Content-Length": str(len(pdf) - start)}, pdf, start, end if end < len(pdf) else None)

    seen = _scripted(monkeypatch, answer)
    assert fetch("https://content.example.com/m.pdf").data == pdf
    assert len(seen) > mf.MAX_RESUMES + 1


def test_a_download_that_gets_nowhere_stops_with_a_clear_message(monkeypatch):
    pdf = b"%PDF-1.4\n" + b"z" * 1_000_000

    def answer(headers, n):
        return _Stalls(206 if headers.get("Range") else 200, {"Content-Length": str(len(pdf))}, pdf, 0, 10 if n == 1 else 0)

    _scripted(monkeypatch, answer)
    with pytest.raises(LinkError, match="kept stopping"):
        fetch("https://content.example.com/m.pdf")


def test_a_site_that_refuses_the_browser_headers_is_asked_as_a_download_program(monkeypatch):
    def answer(headers, n):
        if "Mozilla" in headers["User-Agent"]:
            return _Stalls(403, {"Server": "AkamaiGHost"}, b"<html>Access Denied</html>")
        return _Stalls(200, {"Content-Type": "application/pdf"}, b"%PDF-1.7 ok")

    seen = _scripted(monkeypatch, answer)
    assert fetch("https://content.example.com/m.pdf").kind == "pdf"
    assert "Mozilla" in seen[0]["User-Agent"] and "Chrome/131.0.0.0" in seen[0]["User-Agent"]
    assert seen[1]["User-Agent"].startswith("RatchetWrench/")


def test_a_site_that_never_answers_says_so(monkeypatch):
    def answer(headers, n):
        raise TimeoutError("timed out")

    _scripted(monkeypatch, answer)
    with pytest.raises(LinkError, match="didn't answer"):
        fetch("https://content.example.com/m.pdf")


def test_ipv4_addresses_are_tried_first(monkeypatch):
    monkeypatch.setattr(socket, "getaddrinfo", lambda host, *a, **k: [
        (socket.AF_INET6, socket.SOCK_STREAM, 6, "", ("2600:1408:c400::1", 443, 0, 0)),
        (socket.AF_INET, socket.SOCK_STREAM, 6, "", ("23.15.8.1", 443))])
    assert mf._public_addresses("content.example.com") == ["23.15.8.1", "2600:1408:c400::1"]


def test_connection_falls_back_to_the_next_address(monkeypatch):
    tried = []

    def connect(addr, timeout):
        tried.append(addr[0])
        if addr[0] == "2600:1408:c400::1":
            raise OSError("network unreachable")
        raise ConnectionRefusedError("refused")

    monkeypatch.setattr(socket, "create_connection", connect)
    conn = mf._PinnedHTTPS("content.example.com", ["2600:1408:c400::1", "23.15.8.1"])
    with pytest.raises(OSError):
        conn.connect()
    assert tried == ["2600:1408:c400::1", "23.15.8.1"]


def test_link_caption_says_what_the_file_was_added_as():
    """A schedule or warranty read from a link is named for where it was added, not 'Owner's manual' (2.5.3)."""
    from app.routers.attachments import manual_caption, manual_link
    url = "https://assets.sipb.toyota.com/publications/en/omms-s/L-MMS-15RC350/pdf/L-MMS-15RC350.pdf"
    cap = manual_caption("assets.sipb.toyota.com", url, "Service schedule")
    assert cap == f"Service schedule (from assets.sipb.toyota.com) {url}" and manual_link(cap) == url
    assert manual_caption("h.com", "https://h.com/w.pdf", "Warranty booklet").startswith("Warranty booklet (from h.com)")
    assert manual_caption("h.com", "https://h.com/m.pdf").startswith("Owner's manual (from h.com)")
