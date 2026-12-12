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
  * size limit (RW_MAX_PDF_MB), max 20 links.  A big manual (600+ pages,
    40 MB) may take minutes: there is no limit on the whole download, only on
    a connection that stops sending for TIMEOUT_S (issue #115);
  * only PDF and HTML/text are accepted; HTML is turned into plain text
    (scripts and styles dropped) — nothing in it is ever run.
"""

from __future__ import annotations

import http.client
import re
import ipaddress
import socket
import ssl
import urllib.parse
from dataclasses import dataclass
from html.parser import HTMLParser

MAX_LINKS = 20
MAX_REDIRECTS = 3
TIMEOUT_S = 60
CHUNK = 256 * 1024
# Makers' download sites (Honda's, behind Akamai) stall or refuse a request that doesn't look like a browser's,
# which showed up as a time-out after 20 s (issue #115).  The owner's server fetches the owner's own manual on
# their behalf, so it asks the way their browser would.
HEADERS = {
    "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36",
    "Accept": "application/pdf,text/html;q=0.9,text/plain;q=0.8,*/*;q=0.5",
    "Accept-Language": "en-US,en;q=0.9",
    "Accept-Encoding": "identity",
}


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


def _public_address(host: str) -> str:
    """Resolve the host and return one address, refusing anything that
    isn't on the public internet."""
    try:
        infos = socket.getaddrinfo(host, 443, type=socket.SOCK_STREAM)
    except socket.gaierror:
        raise LinkError(f"Couldn't find the website {host}.") from None
    addrs = [i[4][0] for i in infos]
    for a in addrs:
        ip = ipaddress.ip_address(a.split("%")[0])
        if not ip.is_global or ip.is_multicast:
            raise LinkError(f"{host} points to a private or local address, which isn't allowed.")
    return addrs[0]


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
    """HTTPS to an already-checked address, verifying the real host's certificate."""

    def __init__(self, host: str, address: str, **kw):
        super().__init__(host, 443, timeout=TIMEOUT_S, context=ssl.create_default_context(), **kw)
        self._address = address

    def connect(self) -> None:
        sock = socket.create_connection((self._address, 443), self.timeout)
        self.sock = self._context.wrap_socket(sock, server_hostname=self.host)


class Cancelled(Exception):
    """The owner pressed Cancel."""


def _read_body(res, max_bytes: int, progress: Progress) -> bytes:
    """The whole body, in chunks, reporting progress and stopping on Cancel."""
    total = res.getheader("Content-Length")
    total = int(total) if total and total.isdigit() else None
    if total is not None and total > max_bytes:
        raise LinkError("That file is too large.")
    buf = bytearray()
    while True:
        if progress.cancelled():
            raise Cancelled
        chunk = res.read(CHUNK)
        if not chunk:
            break
        buf += chunk
        if len(buf) > max_bytes:
            raise LinkError("That file is too large.")
        progress.bytes(len(buf), total)
    return bytes(buf)


def fetch(url: str, max_bytes: int, progress: Progress = NO_PROGRESS) -> Fetched:
    for _ in range(MAX_REDIRECTS + 1):
        u = _check_url(url)
        conn = _PinnedHTTPS(u.hostname, _public_address(u.hostname))
        try:
            path = urllib.parse.urlunsplit(("", "", u.path or "/", u.query, ""))
            conn.request("GET", path, headers=HEADERS)
            res = conn.getresponse()
            if res.status in (301, 302, 303, 307, 308):
                loc = res.getheader("Location")
                if not loc:
                    raise LinkError("The website redirected without saying where.")
                url = urllib.parse.urljoin(url, loc)
                continue
            if res.status != 200 and _looks_blocked(res.status, res.getheaders(), res.read(4000)):
                raise LinkError(BROWSER_ONLY.format(host=u.hostname))
            if res.status != 200:
                raise LinkError(f"The website answered {res.status} for {u.hostname}{u.path[:60]}." +
                                (" It may need you to sign in — download the PDF and upload it instead." if res.status in (401, 403) else ""))
            data = _read_body(res, max_bytes, progress)
            ctype = (res.getheader("Content-Type") or "").split(";")[0].strip().lower()
        except TimeoutError:
            raise LinkError(f"{u.hostname} stopped sending for {TIMEOUT_S} seconds. Try again, or download the PDF in your "
                            "browser and use Upload PDF.") from None
        except (OSError, http.client.HTTPException, ssl.SSLError) as e:
            if isinstance(e, LinkError):
                raise
            raise LinkError(f"Couldn't download from {u.hostname}.") from None
        finally:
            conn.close()
        if data[:5] == b"%PDF-":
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


def read_link(url: str, max_bytes: int, prefer: str | None = None, progress: Progress = NO_PROGRESS) -> list[Fetched]:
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
