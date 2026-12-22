"""
manual_fetch.py — fetch an owner's manual from links the owner pastes.

Owner's manuals come in many shapes: one PDF, a PDF per chapter, or a web
manual with one page per link.  The owner pastes the link(s); this module
downloads each one and returns its text, one "page" per web page (a PDF is
handed back as bytes for the sandboxed PDF reader).  Nothing is crawled:
only the exact links pasted are fetched, and only when the owner presses
"Read".

Safety (the server sits on a home network, so a pasted link must never be
able to reach the router, NAS or the server itself):
  * https only, standard port 443, no user:password@ in the link;
  * the host name is resolved ONCE and every address must be public — the
    connection then goes to that checked address (so DNS tricks can't swap
    in a private one afterwards), with normal certificate checking for the
    real host name;
  * redirects are followed by hand (max 3) and every hop is checked again;
  * max 20 links.  A PDF has no size limit and the download no time limit
    (a 600-page, 40 MB manual takes minutes): a connection that stops sending
    for TIMEOUT_S or drops is picked up again where it stopped (a Range
    request), up to MAX_RESUMES times (issue #115).  Web pages keep a size cap;
  * only PDF and HTML/text are accepted; HTML is turned into plain text
    (scripts and styles dropped) — nothing in it is ever run.
"""

from __future__ import annotations

import http.client
import re
import ipaddress
import socket
import ssl
import time
import urllib.parse
from dataclasses import dataclass
from html.parser import HTMLParser

MAX_LINKS = 20
MAX_REDIRECTS = 3
TIMEOUT_S = 60
CONNECT_TIMEOUT_S = 20
MAX_RESUMES = 8
CHUNK = 256 * 1024
# Makers' download sites (Honda's, behind Akamai) stall or refuse a request whose headers don't add up, which showed up
# as a time-out (issue #115).  The owner's server fetches the owner's own manual on their behalf, so it first asks the
# way their browser would, with a complete and consistent set of a browser's headers; a site that still refuses or
# stalls is asked once more as a plain download program (some file servers only let those through).
BROWSER_HEADERS = {
    "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
    "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,application/pdf,*/*;q=0.8",
    "Accept-Language": "en-US,en;q=0.9",
    "Accept-Encoding": "identity",
    "Upgrade-Insecure-Requests": "1",
    "Sec-Fetch-Dest": "document",
    "Sec-Fetch-Mode": "navigate",
    "Sec-Fetch-Site": "none",
    "Sec-Fetch-User": "?1",
}
PLAIN_HEADERS = {
    "User-Agent": "RatchetWrench/2.5 (owner's manual download)",
    "Accept": "*/*",
    "Accept-Encoding": "identity",
}
HEADERS = BROWSER_HEADERS
PROFILES = (BROWSER_HEADERS, PLAIN_HEADERS)


class Progress:
    """Hooks a long read reports to (a background read job, issue #115).  The default does nothing."""

    def bytes(self, done: int, total: int | None) -> None:  # noqa: D102
        pass

    def cancelled(self) -> bool:  # noqa: D102
        return False


NO_PROGRESS = Progress()


class LinkError(ValueError):
    """A link that can't or mustn't be fetched (message is shown to the owner)."""


# Shown when a site builds its manual with JavaScript or blocks automatic
# downloads (bot protection) — e.g. Audi's ownersmanual.audi.com.  The
# owner's own browser can open it, so the way in is copying the text.
BROWSER_ONLY = ("{host} only shows its manual inside a web browser (it builds the pages with JavaScript and blocks "
                "automatic downloads), so it can't be read from a link. Open it in your browser, go to the "
                "Technical data / Specifications section, select the text and use “Paste text” — or on your phone, "
                "Share → Ratchet Wrench. You can paste several sections.")


# Daniel's wording (D183): the site refused the link.
BLOCKED = "{host} blocked the app from reading this manual. Open the link in your browser, download the PDF, then upload it here."


def _looks_blocked(status: int, headers, body: bytes) -> bool:
    """Bot protection (AWS WAF / CloudFront / Cloudflare challenge pages)."""
    if status not in (202, 403, 405, 429, 503):
        return False
    text = body[:4000].decode("latin-1", "replace").lower()
    names = " ".join(f"{k}:{v}" for k, v in (headers or [])).lower()
    return any(w in text or w in names for w in ("awswaf", "cloudfront", "cf-chl", "cloudflare", "captcha",
                                                    "request could not be satisfied", "challenge", "x-amzn-waf"))


@dataclass
class Fetched:
    url: str
    kind: str          # "pdf" or "text"
    data: bytes = b""  # PDF bytes
    text: str = ""     # page text
    html: str = ""     # the page's HTML (to find its table of contents)
    title: str = ""    # the topic's title when reached from a table of contents


# Web manuals split into one page per topic (e.g. Ford's): the pasted link is
# a table of contents, and only these topics are opened.  Same rules on the
# phone (ManualFetch.kt); shared cases in catalog/manual_link_tests.json.
MAX_TOPICS = 30
SPEC_TOPIC_RE = re.compile(
    r"capacit|specification|technical\s+data|bulb|lubricant|fluids?\b|wheel\s+nuts?|lug\s+nuts?|tire\s+pressure|"
    r"inflation\s+pressure|wiper\s+blades?\s+(?:size|specification)|motorcraft\s+parts|replacement\s+parts|parts\s+list|"
    r"battery\s+(?:size|specification|type)|towing\s+weights?|weight\s+ratings?|spark\s+plugs?", re.IGNORECASE)
NOT_SPEC_TOPIC_RE = re.compile(
    r"warning\s+lamps|information\s+messages|precautions|troubleshooting|frequently\s+asked|limitations|locating|"
    r"checking|adding|cleaning|recycl|what\s+is|how\s+does|overview|changing|viewing|roof\s+rack|\bmexico\b", re.IGNORECASE)
# Which topics matter most when there are more than MAX_TOPICS: the "Capacity and Specification" pages first.
TOPIC_SCORES = [(re.compile(r"capacity\s+and\s+specification", re.I), 6), (re.compile(r"bulb", re.I), 5),
                (re.compile(r"specifications?\b", re.I), 4), (re.compile(r"capacit", re.I), 3), (re.compile(r"wheel\s+nuts?|lug\s+nuts?|motorcraft\s+parts|replacement\s+parts|parts\s+list", re.I), 3)]
ENGINE_SIZE_RE = re.compile(r"\b(\d\.\d)\s?L\b", re.IGNORECASE)


def parse_links(raw: str) -> list[str]:
    links = []
    for part in (raw or "").replace(",", "\n").split():
        part = part.strip()
        if part and part not in links:
            links.append(part)
    if len(links) > MAX_LINKS:
        raise LinkError(f"Paste up to {MAX_LINKS} links at a time.")
    return links


def _public_addresses(host: str) -> list[str]:
    """Resolve the host and return its addresses (IPv4 first), refusing
    anything that isn't on the public internet."""
    try:
        infos = socket.getaddrinfo(host, 443, type=socket.SOCK_STREAM)
    except socket.gaierror:
        raise LinkError(f"Couldn't find the website {host}.") from None
    addrs: list[str] = []
    for i in infos:
        a = i[4][0]
        ip = ipaddress.ip_address(a.split("%")[0])
        if not ip.is_global or ip.is_multicast:
            raise LinkError(f"{host} points to a private or local address, which isn't allowed.")
        if a not in addrs:
            addrs.append(a)
    # IPv4 first: a home network without working IPv6 would otherwise hang on a big site's IPv6 address
    # (browsers race both; this tries them in turn).
    return sorted(addrs, key=lambda a: ":" in a)


def _public_address(host: str) -> str:
    return _public_addresses(host)[0]


def _check_url(url: str) -> urllib.parse.SplitResult:
    u = urllib.parse.urlsplit(url.strip())
    if u.scheme != "https":
        raise LinkError("Only https:// links can be read.")
    if not u.hostname or u.username or u.password:
        raise LinkError("That link isn't a normal web address.")
    if u.port not in (None, 443):
        raise LinkError("Only links on the standard https port can be read.")
    try:
        ipaddress.ip_address(u.hostname)
        numeric = True
    except ValueError:
        numeric = False
    if numeric:
        raise LinkError("Use the website's name, not a numeric address.")
    return u


class _PinnedHTTPS(http.client.HTTPSConnection):
    """HTTPS to already-checked addresses (tried in turn), verifying the real host's certificate."""

    def __init__(self, host: str, addresses, **kw):
        super().__init__(host, 443, timeout=TIMEOUT_S, context=ssl.create_default_context(), **kw)
        self._addresses = [addresses] if isinstance(addresses, str) else list(addresses)

    def connect(self) -> None:
        last: OSError | None = None
        for address in self._addresses:
            try:
                sock = socket.create_connection((address, 443), CONNECT_TIMEOUT_S)
            except OSError as e:
                last = e
                continue
            sock.settimeout(self.timeout)
            self.sock = self._context.wrap_socket(sock, server_hostname=self.host)
            return
        raise last or OSError("no address")


class Cancelled(Exception):
    """The owner pressed Cancel."""


class _Refused(LinkError):
    """The site refused or ignored this way of asking (blocked, 403, no answer): worth asking the other way."""


def _is_pdf(head: bytes) -> bool:
    return head[:5] == b"%PDF-"


def _read_body(res, max_bytes: int | None, progress: Progress, buf: bytearray | None = None,
               total: int | None = None) -> bytes:
    """The whole body, in chunks, appended to `buf` (a resumed download), reporting progress and stopping on Cancel.
    A PDF has no size limit (issue #115); anything else (a web page) stops past `max_bytes`."""
    if total is None:
        length = res.getheader("Content-Length")
        total = int(length) if length and length.isdigit() else None
    buf = bytearray() if buf is None else buf
    while True:
        if progress.cancelled():
            raise Cancelled
        chunk = res.read(CHUNK)
        if not chunk:
            break
        buf += chunk
        if max_bytes is not None and len(buf) > max_bytes and not _is_pdf(bytes(buf[:5])):
            raise LinkError("That file is too large.")
        progress.bytes(len(buf), total)
    return bytes(buf)


def _wait(seconds: float, progress: Progress) -> None:
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        if progress.cancelled():
            raise Cancelled
        time.sleep(0.2)


def fetch(url: str, max_bytes: int | None = None, progress: Progress = NO_PROGRESS) -> Fetched:
    """Download one link.  Asked first the way a browser asks; a site that refuses that (blocked, 403, no answer) is
    asked once more as a plain download program."""
    refused: _Refused | None = None
    for headers in PROFILES:
        if progress.cancelled():
            raise Cancelled
        try:
            return _fetch(url, max_bytes, progress, headers)
        except _Refused as e:
            refused = e
    raise LinkError(str(refused))


def _connect(host: str) -> _PinnedHTTPS:
    return _PinnedHTTPS(host, _public_addresses(host))


def _fetch(url: str, max_bytes: int | None, progress: Progress, headers: dict) -> Fetched:
    for _ in range(MAX_REDIRECTS + 1):
        u = _check_url(url)
        conn = _connect(u.hostname)
        path = urllib.parse.urlunsplit(("", "", u.path or "/", u.query, ""))
        try:
            try:
                conn.request("GET", path, headers=headers)
                res = conn.getresponse()
            except TimeoutError:
                raise _Refused(f"{u.hostname} didn't answer for {TIMEOUT_S} seconds. Try again, or download the PDF in "
                               "your browser and use Upload PDF.") from None
            except (OSError, http.client.HTTPException) as e:
                raise _Refused(f"Couldn't connect to {u.hostname} ({_why(e)}).") from None
            if res.status in (301, 302, 303, 307, 308):
                loc = res.getheader("Location")
                if not loc:
                    raise LinkError("The website redirected without saying where.")
                url = urllib.parse.urljoin(url, loc)
                continue
            if res.status != 200:
                body = _safe_read(res, 4000)
                if res.status in (401, 403) or _looks_blocked(res.status, res.getheaders(), body):
                    raise _Refused(BLOCKED.format(host=u.hostname))
                raise (_Refused if res.status in (405, 406, 429, 503) else LinkError)(
                    f"The website answered {res.status} for {u.hostname}{u.path[:60]}.")
            data, conn = _download(conn, res, u, path, headers, max_bytes, progress)
            ctype = (res.getheader("Content-Type") or "").split(";")[0].strip().lower()
            encoding = (res.getheader("Content-Encoding") or "").strip().lower()
        finally:
            conn.close()
        if encoding in ("gzip", "x-gzip", "deflate") and not _is_pdf(data):
            import zlib

            try:
                data = zlib.decompress(data, 47 if encoding != "deflate" else 15)
            except zlib.error:
                pass
        if _is_pdf(data):
            return Fetched(url, "pdf", data=data)
        if ctype in ("text/html", "application/xhtml+xml", "text/plain") or data.lstrip()[:1] == b"<":
            text = data.decode(_charset(res.getheader("Content-Type")), errors="replace")
            plain = html_to_text(text) if ctype != "text/plain" else text
            # An empty "app shell" (the real content is loaded by JavaScript).
            if ctype != "text/plain" and len(plain) < 100 and re.search(r"<script\b", text, re.I):
                raise LinkError(BROWSER_ONLY.format(host=u.hostname))
            return Fetched(url, "text", text=plain, html=text if ctype != "text/plain" else "")
        raise LinkError(f"{u.hostname} sent something that isn't a PDF or a web page.")
    raise LinkError("Too many redirects.")


def _safe_read(res, n: int) -> bytes:
    try:
        return res.read(n)
    except (OSError, http.client.HTTPException):
        return b""


def _why(e: BaseException) -> str:
    text = str(e).strip() or type(e).__name__
    return text[:120]


def _download(conn, res, u, path: str, headers: dict, max_bytes: int | None, progress: Progress):
    """The body of a 200 answer.  A connection that stalls or drops part way is opened again and the download picks up
    where it stopped (a Range request), as often as it keeps moving (MAX_RESUMES tries in a row without progress); a site that can't resume starts it again from the
    beginning.  There is no limit on the whole time (issue #115).  Returns (data, the connection now in use)."""
    length = res.getheader("Content-Length")
    total = int(length) if length and length.isdigit() else None
    validator = res.getheader("ETag") or res.getheader("Last-Modified")
    buf = bytearray()
    tries = 0
    kept = 0
    while True:
        try:
            if res is None:
                raise OSError("no answer")
            _read_body(res, max_bytes, progress, buf, total)
            if total is not None and len(buf) < total:
                raise http.client.IncompleteRead(b"", total - len(buf))
            return bytes(buf), conn
        except (TimeoutError, OSError, http.client.HTTPException) as e:
            # Only a download that stops getting anywhere is given up on: one that keeps moving keeps going.
            tries = 1 if len(buf) > kept else tries + 1
            kept = len(buf)
            if tries > MAX_RESUMES:
                got = f"{len(buf) / 1e6:.1f}" + (f" of {total / 1e6:.1f}" if total else "")
                raise LinkError(f"The download from {u.hostname} kept stopping ({got} MB received; last: {_why(e)}). "
                                "Try again later, or download the PDF in your browser and use Upload PDF.") from None
        conn.close()
        _wait(min(2 ** tries, 30), progress)
        res = None
        again = dict(headers)
        if buf:
            again["Range"] = f"bytes={len(buf)}-"
            if validator:
                again["If-Range"] = validator
        try:
            conn = _connect(u.hostname)
            conn.request("GET", path, headers=again)
            res = conn.getresponse()
        except (TimeoutError, OSError, http.client.HTTPException):
            continue                       # counted as another try on the next pass
        if res.status == 206 and buf:
            continue                       # picks up after the bytes already received
        if res.status == 200:
            buf.clear()                    # the site can't resume: start over
            length = res.getheader("Content-Length")
            total = int(length) if length and length.isdigit() else None
            continue
        raise LinkError(f"The website answered {res.status} for {u.hostname}{u.path[:60]} part way through the download.")


def _charset(ctype: str | None) -> str:
    for part in (ctype or "").split(";")[1:]:
        k, _, v = part.strip().partition("=")
        if k.lower() == "charset" and v:
            try:
                "".encode(v.strip('"'))
                return v.strip('"')
            except LookupError:
                break
    return "utf-8"


class _Text(HTMLParser):
    BLOCK = {"p", "div", "br", "tr", "li", "h1", "h2", "h3", "h4", "h5", "h6", "table", "section", "article", "dt", "dd"}
    SKIP = {"script", "style", "noscript", "template", "svg", "head"}

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.out: list[str] = []
        self.skip = 0

    def handle_starttag(self, tag, attrs):
        if tag in self.SKIP:
            self.skip += 1
        elif tag in self.BLOCK:
            self.out.append("\n")
        elif tag in ("td", "th"):
            self.out.append(" ")

    def handle_endtag(self, tag):
        if tag in self.SKIP and self.skip:
            self.skip -= 1
        elif tag in self.BLOCK:
            self.out.append("\n")

    def handle_data(self, data):
        if not self.skip:
            self.out.append(data)


class _Anchors(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.links: list[tuple[str, str]] = []
        self._href: str | None = None
        self._text: list[str] = []

    def handle_starttag(self, tag, attrs):
        if tag == "a":
            self._href = dict(attrs).get("href")
            self._text = []

    def handle_data(self, data):
        if self._href is not None:
            self._text.append(data)

    def handle_endtag(self, tag):
        if tag == "a" and self._href is not None:
            self.links.append((self._href, " ".join("".join(self._text).split())))
            self._href = None


def _topic_score(title: str, prefer: str | None) -> int:
    score = sum(pts for rx, pts in TOPIC_SCORES if rx.search(title))
    if prefer:
        sizes = ENGINE_SIZE_RE.findall(title)
        if prefer in sizes:
            score += 4        # the vehicle's own engine
        elif sizes:
            score -= 1        # another engine's page: still useful if there's room
    return score


def topic_links(html: str, base_url: str, prefer: str | None = None) -> list[tuple[str, str]]:
    """If the page is a manual's table of contents (20+ links on the same
    site), the (url, title) of its specification topics, at most MAX_TOPICS —
    the most relevant first-come (in page order).  `prefer` is the vehicle's
    engine size ("2.0"): that engine's pages rank first.  Otherwise []."""
    p = _Anchors()
    p.feed(html)
    p.close()
    host = urllib.parse.urlsplit(base_url).hostname
    same = []
    for href, title in p.links:
        if not href or href.startswith(("#", "javascript:", "mailto:")):
            continue
        url = urllib.parse.urljoin(base_url, href)
        u = urllib.parse.urlsplit(url)
        if u.scheme == "https" and u.hostname == host:
            same.append((urllib.parse.urlunsplit((u.scheme, u.netloc, u.path, u.query, "")), title))
    if len(same) < 20:
        return []
    out, seen = [], set()
    for url, title in same:
        if url in seen or url == base_url or not title or not SPEC_TOPIC_RE.search(title) or NOT_SPEC_TOPIC_RE.search(title):
            continue
        seen.add(url)
        out.append((url, title[:120]))
    if len(out) > MAX_TOPICS:
        keep = sorted(range(len(out)), key=lambda i: (-_topic_score(out[i][1], prefer), i))[:MAX_TOPICS]
        out = [out[i] for i in sorted(keep)]   # the most relevant, back in the manual's own order
    return out


FEEDBACK_RE = re.compile(r"\n\s*(?:Owner[’']s Manual\s+)?Feedback\b", re.IGNORECASE)


def topic_text(text: str, title: str) -> str:
    """A topic page usually repeats the whole table of contents first, and ends with a feedback
    form and contact list: keep the text from the topic's own heading (its last mention) up to that."""
    i = text.rfind(title)
    text = text[i:] if i > 0 else text
    m = FEEDBACK_RE.search(text)
    return text[:m.start()] if m else text


def read_link(url: str, max_bytes: int | None, prefer: str | None = None, progress: Progress = NO_PROGRESS) -> list[Fetched]:
    """The pasted link, plus — if it's a table of contents — its spec topics."""
    first = fetch(url, max_bytes, progress)
    out = [first]
    if first.kind == "text" and first.html:
        for topic_url, title in topic_links(first.html, first.url, prefer):
            if progress.cancelled():
                raise Cancelled
            try:
                page = fetch(topic_url, max_bytes)
            except LinkError:
                continue  # one topic that won't load doesn't stop the rest
            if page.kind == "text":
                out.append(Fetched(page.url, "text", text=topic_text(page.text, title), title=title))
    return out


def html_to_text(html: str) -> str:
    """Visible text of a web page, one line per paragraph / table row."""
    p = _Text()
    p.feed(html)
    p.close()
    lines = [" ".join(ln.split()) for ln in "".join(p.out).splitlines()]
    return "\n".join(ln for ln in lines if ln)
