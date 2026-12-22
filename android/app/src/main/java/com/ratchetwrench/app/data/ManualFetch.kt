// ManualFetch.kt — read an owner's manual from links the owner pastes, ON
// THE PHONE (no computer needed).  Port of server/app/manual_fetch.py; shared
// cases in catalog/manual_link_tests.json.
//
// Only the exact links pasted are fetched, plus — when a link is a manual's
// table of contents (e.g. Ford's, one page per topic) — at most 30 of its
// specification topics on the same website.  Nothing is fetched unless the
// owner presses "Read".
//
// Safety: https on port 443 only; no numeric addresses or user:password@;
// the site's name is resolved once and EVERY address must be public (never
// the home network, the phone itself or cloud-metadata addresses); OkHttp
// then connects to exactly those checked addresses; redirects are followed
// by hand (max 3) and checked again; a PDF has no size or time limit (a
// stalled or dropped download picks up where it stopped); only PDF and
// web pages / text are accepted, and web pages are turned into plain text
// (scripts and styles dropped, nothing run).
package com.ratchetwrench.app.data

import com.ratchetwrench.app.domain.uRegex
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

open class LinkError(message: String) : IOException(message)

/** The site refused or ignored this way of asking (blocked, 403, no answer): worth asking the other way (issue #115). */
class Refused(message: String) : LinkError(message)

object ManualFetch {
    const val MAX_LINKS = 20
    const val MAX_TOPICS = 30
    private const val MAX_REDIRECTS = 3
    /** Tries in a row without getting any further before a download is given up on (one that keeps moving keeps going). */
    const val MAX_RESUMES = 8

    // Makers' download sites (Honda's, behind Akamai) stall or refuse a request whose headers don't add up (issue #115).
    // First ask exactly the way the phone's browser would; a site that still refuses or stalls is asked once more as a
    // plain download program.
    private val BROWSER_HEADERS = listOf(
        "User-Agent" to "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
        "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,application/pdf,*/*;q=0.8",
        "Accept-Language" to "en-US,en;q=0.9",
        "Upgrade-Insecure-Requests" to "1",
        "Sec-Fetch-Dest" to "document", "Sec-Fetch-Mode" to "navigate", "Sec-Fetch-Site" to "none", "Sec-Fetch-User" to "?1")
    private val PLAIN_HEADERS = listOf("User-Agent" to "RatchetWrench/2.5 (owner's manual download)", "Accept" to "*/*")
    val PROFILES = listOf(BROWSER_HEADERS, PLAIN_HEADERS)

    /** A downloaded page: a PDF (bytes) or a web page / text (plain text). */
    class Fetched(val url: String, val kind: String, val data: ByteArray = ByteArray(0), val text: String = "",
                  val html: String = "", val title: String = "", val file: java.io.File? = null)

    /** A PDF is streamed to a file (never held in memory) and has no size limit (issue #115). */
    const val MAX_PDF_BYTES = Long.MAX_VALUE

    /** The size the website gave for the PDF being downloaded on this thread (0 = not said): shown as "12.4 of 38.6 MB". */
    val lastSize: ThreadLocal<Long> = ThreadLocal.withInitial { 0L }

    /**
     * Copy [input] to [out] (after the already-read [head]), stopping with a LinkError past [cap] bytes.  [onProgress] gets the
     * running total.  Returns the number of bytes written.
     */
    fun streamToFile(head: ByteArray, input: java.io.InputStream, out: java.io.File, cap: Long, append: Boolean = false,
                     onProgress: ((Long) -> Unit)? = null): Long {
        var total = if (append) out.length() else 0L
        java.io.FileOutputStream(out, append).use { o ->
            o.write(head); total += head.size
            val chunk = ByteArray(64 * 1024)
            var lastReport = 0L
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                total += n
                if (total > cap) { out.delete(); throw LinkError("That PDF is larger than ${cap / 1_000_000} MB.") }
                o.write(chunk, 0, n)
                if (onProgress != null && total - lastReport >= 512 * 1024) { lastReport = total; onProgress(total) }
            }
        }
        onProgress?.invoke(total)
        return total
    }

    private const val BROWSER_ONLY = "%s only shows its manual inside a web browser (it builds the pages with JavaScript and blocks " +
        "automatic downloads), so it can't be read from a link. Open it in your browser, go to the Technical data / " +
        "Specifications section, select the text and use “Paste text” — or Share → Ratchet Wrench. You can paste several sections."

    /** Daniel's wording (D183): the site refused the link. */
    private const val BLOCKED = "%s blocked the app from reading this manual. Open the link in your browser, download the PDF, then upload it here."

    private val SPEC_TOPIC_RE = uRegex("capacit|specification|technical\\s+data|bulb|lubricant|fluids?\\b|wheel\\s+nuts?|lug\\s+nuts?|tire\\s+pressure|" +
        "inflation\\s+pressure|wiper\\s+blades?\\s+(?:size|specification)|motorcraft\\s+parts|replacement\\s+parts|parts\\s+list|" +
        "battery\\s+(?:size|specification|type)|towing\\s+weights?|weight\\s+ratings?|spark\\s+plugs?", true)
    private val NOT_SPEC_TOPIC_RE = uRegex("warning\\s+lamps|information\\s+messages|precautions|troubleshooting|frequently\\s+asked|limitations|locating|" +
        "checking|adding|cleaning|recycl|what\\s+is|how\\s+does|overview|changing|viewing|roof\\s+rack|\\bmexico\\b", true)
    // Which topics matter most when there are more than MAX_TOPICS: the "Capacity and Specification" pages first.
    private val TOPIC_SCORES = listOf(
        uRegex("capacity\\s+and\\s+specification", true) to 6, uRegex("bulb", true) to 5,
        uRegex("specifications?\\b", true) to 4, uRegex("capacit", true) to 3,
        uRegex("wheel\\s+nuts?|lug\\s+nuts?|motorcraft\\s+parts|replacement\\s+parts|parts\\s+list", true) to 3)
    private val ENGINE_SIZE_RE = uRegex("\\b(\\d\\.\\d)\\s?L\\b", true)

    private fun topicScore(title: String, prefer: String?): Int {
        var score = TOPIC_SCORES.sumOf { (rx, pts) -> if (rx.containsMatchIn(title)) pts else 0 }
        if (prefer != null) {
            val sizes = ENGINE_SIZE_RE.findAll(title).map { it.groupValues[1] }.toList()
            if (prefer in sizes) score += 4        // the vehicle's own engine
            else if (sizes.isNotEmpty()) score -= 1  // another engine's page: still useful if there's room
        }
        return score
    }

    fun parseLinks(raw: String): List<String> {
        val links = raw.replace(",", "\n").split(Regex("\\s+")).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (links.size > MAX_LINKS) throw LinkError("Paste up to $MAX_LINKS links at a time.")
        return links
    }

    // ---- Addresses ------------------------------------------------------------------------

    /** True only for addresses on the public internet. */
    fun isPublic(a: InetAddress): Boolean {
        if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return false
        val b = a.address.map { it.toInt() and 0xff }
        if (a is Inet4Address) return !(b[0] == 0 || b[0] == 10 || b[0] == 127 || (b[0] == 100 && b[1] in 64..127) ||
            (b[0] == 169 && b[1] == 254) || (b[0] == 172 && b[1] in 16..31) || (b[0] == 192 && b[1] == 168) ||
            (b[0] == 192 && b[1] == 0 && b[2] in setOf(0, 2)) || (b[0] == 198 && b[1] in 18..19) ||
            (b[0] == 198 && b[1] == 51 && b[2] == 100) || (b[0] == 203 && b[1] == 0 && b[2] == 113) || b[0] >= 224)
        if (a is Inet6Address) {
            if ((b[0] and 0xfe) == 0xfc) return false                        // unique local fc00::/7
            if (b[0] == 0xfe && (b[1] and 0xc0) == 0x80) return false        // link local fe80::/10
            if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x0d && b[3] == 0xb8) return false  // documentation
            if (b.subList(0, 10).all { it == 0 } && b[10] == 0xff && b[11] == 0xff)       // IPv4-mapped
                return isPublic(InetAddress.getByAddress(a.address.copyOfRange(12, 16)))
            if (b.subList(0, 12).all { it == 0 }) return false               // ::, ::1, IPv4-compatible
            if (b[0] == 0x00 && b[1] == 0x64 && b[2] == 0xff && b[3] == 0x9b) return false  // NAT64 (may reach a private v4)
            return (b[0] and 0xe0) == 0x20                                   // global unicast 2000::/3
        }
        return false
    }

    /** Resolves a site's name and refuses anything not public; OkHttp connects to exactly these addresses. */
    private val publicDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = try { Dns.SYSTEM.lookup(hostname) } catch (e: UnknownHostException) { throw LinkError("Couldn't find the website $hostname.") }
            if (all.isEmpty() || !all.all { isPublic(it) }) throw LinkError("$hostname points to a private or local address, which isn't allowed.")
            return all.sortedBy { it is Inet6Address }   // IPv4 first: a home network without working IPv6 would hang
        }
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder().dns(publicDns).followRedirects(false).followSslRedirects(false)
            // No limit on the whole download (issue #115: a 600-page manual took longer than the old 60 s and was cut off);
            // only a site that stops sending for a minute is given up on.
            .connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).callTimeout(0, TimeUnit.SECONDS).build()
    }

    fun checkUrl(url: String): HttpUrl {
        val raw = url.trim()
        if (!raw.lowercase().startsWith("https://")) throw LinkError("Only https:// links can be read.")
        val u = raw.toHttpUrlOrNull() ?: throw LinkError("That link isn't a normal web address.")
        if (u.username.isNotEmpty() || u.password.isNotEmpty()) throw LinkError("That link isn't a normal web address.")
        if (u.port != 443) throw LinkError("Only links on the standard https port can be read.")
        if (Regex("^[0-9.]+$").matches(u.host) || ":" in u.host) throw LinkError("Use the website's name, not a numeric address.")
        return u
    }

    private fun looksBlocked(code: Int, headers: String, body: ByteArray): Boolean {
        if (code !in setOf(202, 403, 405, 429, 503)) return false
        val text = String(body, 0, minOf(body.size, 4000), Charsets.ISO_8859_1).lowercase() + " " + headers.lowercase()
        return listOf("awswaf", "cloudfront", "cf-chl", "cloudflare", "captcha", "request could not be satisfied", "challenge", "x-amzn-waf").any { it in text }
    }

    // ---- Fetching -------------------------------------------------------------------------

    /**
     * [workDir]: where a PDF is streamed to (a temp file, returned in Fetched.file); without it a PDF is read into memory.
     * [maxBytes] caps a web page only: a PDF has no size limit.  [onProgress] reports the bytes received so far.
     * Asked first the way a browser asks; a site that refuses that (blocked, 403, no answer) is asked once more as a plain
     * download program (issue #115).
     */
    fun fetch(start: String, maxBytes: Int, workDir: java.io.File? = null, onProgress: ((Long) -> Unit)? = null): Fetched {
        var refused: Refused? = null
        for (headers in PROFILES) {
            try { return fetchWith(start, maxBytes, workDir, onProgress, headers) } catch (e: Refused) { refused = e }
        }
        throw LinkError(refused?.message ?: "Couldn't download that link.")
    }

    private fun request(u: HttpUrl, headers: List<Pair<String, String>>, extra: List<Pair<String, String>> = emptyList()): Request {
        val b = Request.Builder().url(u)
        (headers + extra).forEach { (k, v) -> b.header(k, v) }
        return b.get().build()
    }

    private fun why(e: Throwable): String = (e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName).take(120)

    private fun fetchWith(start: String, maxBytes: Int, workDir: java.io.File?, onProgress: ((Long) -> Unit)?,
                          headers: List<Pair<String, String>>): Fetched {
        var url = start
        repeat(MAX_REDIRECTS + 1) {
            val u = checkUrl(url)
            val res = try { client.newCall(request(u, headers)).execute() }
                catch (e: LinkError) { throw e }
                catch (e: java.io.InterruptedIOException) { throw Refused("${u.host} didn't answer. Try again, or download the PDF in your browser and pick it from the phone.") }
                catch (e: IOException) { throw Refused("Couldn't connect to ${u.host} (${why(e)}).") }
            val (code, location, ctypeFull, body, hdrs, pdfFile) = res.use {
                val stream = res.body.byteStream()
                // Look at the first bytes: a PDF goes straight to a file, anything else is read into memory (web pages are small).
                val head = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(16 * 1024)
                try {
                    while (head.size() < 8192) { val n = stream.read(chunk, 0, minOf(chunk.size, 8192 - head.size())); if (n < 0) break; head.write(chunk, 0, n) }
                } catch (e: IOException) {
                    if (res.code == 200) throw Refused("${u.host} stopped sending (${why(e)}).") else throw LinkError("Couldn't download from ${u.host}.")
                }
                val first = head.toByteArray()
                if (res.code == 200 && workDir != null && first.size >= 5 && String(first, 0, 5, Charsets.ISO_8859_1) == "%PDF-") {
                    val f = java.io.File.createTempFile("manual-", ".pdf", workDir)
                    val total = res.body.contentLength().takeIf { it > 0 }
                    total?.let { lastSize.set(it) }
                    val validator = res.header("ETag") ?: res.header("Last-Modified")
                    try {
                        val err = try { streamToFile(first, stream, f, MAX_PDF_BYTES, onProgress = onProgress); null } catch (e: LinkError) { throw e } catch (e: IOException) { e }
                        if (err != null || (total != null && f.length() < total)) resume(u, headers, f, total, validator, onProgress, err)
                    } catch (e: Throwable) { f.delete(); throw e }
                    Five(res.code, res.header("Location"), res.header("Content-Type") ?: "", ByteArray(0), res.headers.toString(), f)
                } else {
                    val buf = java.io.ByteArrayOutputStream(); buf.write(first)
                    try {
                        while (buf.size() <= maxBytes) { val n = stream.read(chunk); if (n < 0) break; buf.write(chunk, 0, n) }
                    } catch (e: IOException) { throw LinkError("Couldn't download from ${u.host} (${why(e)}).") }
                    Five(res.code, res.header("Location"), res.header("Content-Type") ?: "", buf.toByteArray(), res.headers.toString(), null)
                }
            }
            if (pdfFile != null) return Fetched(url, "pdf", file = pdfFile)
            if (code in setOf(301, 302, 303, 307, 308)) {
                url = location?.let { u.resolve(it)?.toString() } ?: throw LinkError("The website redirected without saying where.")
                return@repeat
            }
            if (code == 401 || code == 403 || code != 200 && looksBlocked(code, hdrs, body)) throw Refused(BLOCKED.format(u.host))
            if (code != 200) {
                val msg = "The website answered $code for ${u.host}${u.encodedPath.take(60)}."
                throw if (code in setOf(405, 406, 429, 503)) Refused(msg) else LinkError(msg)
            }
            val ctype = ctypeFull.substringBefore(";").trim().lowercase()
            if (body.size >= 5 && String(body, 0, 5, Charsets.ISO_8859_1) == "%PDF-") {
                // A PDF read into memory (no work folder): read the rest, with no size limit.
                return Fetched(url, "pdf", data = body)
            }
            if (body.size > maxBytes) throw LinkError("That web page is too large.")
            if (ctype in setOf("text/html", "application/xhtml+xml", "text/plain") || String(body, Charsets.ISO_8859_1).trimStart().startsWith("<")) {
                val text = String(body, charset(ctypeFull))
                if (ctype == "text/plain") return Fetched(url, "text", text = text)
                val plain = htmlToText(text)
                // An empty "app shell" (the real content is loaded by JavaScript).
                if (plain.length < 100 && Regex("<script\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) throw LinkError(BROWSER_ONLY.format(u.host))
                return Fetched(url, "text", text = plain, html = text)
            }
            throw LinkError("${u.host} sent something that isn't a PDF or a web page.")
        }
        throw LinkError("Too many redirects.")
    }

    /**
     * A PDF download that stalled or dropped part way: open it again and pick up where it stopped (a Range request), for as
     * long as it keeps getting further (MAX_RESUMES tries in a row without progress); a site that can't resume starts over.
     * No limit on the whole time (issue #115).
     */
    private fun resume(u: HttpUrl, headers: List<Pair<String, String>>, f: java.io.File, startTotal: Long?, validator: String?,
                       onProgress: ((Long) -> Unit)?, firstError: IOException?) {
        var total = startTotal
        var tries = 0
        var kept = -1L
        var last: Throwable? = firstError
        while (true) {
            if (total != null && f.length() >= total) return
            tries = if (f.length() > kept) 1 else tries + 1
            kept = f.length()
            if (tries > MAX_RESUMES) {
                val got = "%.1f".format(java.util.Locale.US, f.length() / 1e6) + (total?.let { " of " + "%.1f".format(java.util.Locale.US, it / 1e6) } ?: "")
                throw LinkError("The download from ${u.host} kept stopping ($got MB received; last: ${last?.let { why(it) } ?: "cut short"}). " +
                    "Try again later, or download the PDF in your browser and pick it from the phone.")
            }
            Thread.sleep(minOf(1000L shl tries, 30_000L))
            val extra = mutableListOf("Range" to "bytes=${f.length()}-")
            validator?.let { extra += "If-Range" to it }
            try {
                client.newCall(request(u, headers, extra)).execute().use { res ->
                    when (res.code) {
                        206 -> { streamToFile(ByteArray(0), res.body.byteStream(), f, MAX_PDF_BYTES, append = true, onProgress = onProgress); if (total == null) return }
                        200 -> {
                            total = res.body.contentLength().takeIf { it > 0 }
                            total?.let { lastSize.set(it) }
                            streamToFile(ByteArray(0), res.body.byteStream(), f, MAX_PDF_BYTES, onProgress = onProgress)
                            if (total == null) return
                        }
                        else -> throw LinkError("The website answered ${res.code} for ${u.host}${u.encodedPath.take(60)} part way through the download.")
                    }
                }
            } catch (e: LinkError) { throw e } catch (e: IOException) { last = e }
        }
    }

    private data class Five(val code: Int, val location: String?, val ctype: String, val body: ByteArray, val headers: String, val pdfFile: java.io.File?)

    private fun charset(ctype: String): java.nio.charset.Charset {
        val name = Regex("charset=\"?([\\w.:-]+)", RegexOption.IGNORE_CASE).find(ctype)?.groupValues?.get(1)
        return runCatching { java.nio.charset.Charset.forName(name ?: "utf-8") }.getOrDefault(Charsets.UTF_8)
    }

    /** The pasted link, plus — if it's a table of contents — its spec topics. */
    fun readLink(url: String, maxBytes: Int, prefer: String? = null, workDir: java.io.File? = null, onProgress: ((Long) -> Unit)? = null): List<Fetched> {
        val first = fetch(url, maxBytes, workDir, onProgress)
        val out = mutableListOf(first)
        if (first.kind == "text" && first.html.isNotEmpty()) {
            for ((topicUrl, title) in topicLinks(first.html, first.url, prefer)) {
                val page = try { fetch(topicUrl, maxBytes) } catch (e: LinkError) { continue }  // one topic that won't load doesn't stop the rest
                if (page.kind == "text") out += Fetched(page.url, "text", text = topicText(page.text, title), title = title)
            }
        }
        return out
    }

    // ---- HTML ---------------------------------------------------------------------------

    private val BLOCK = setOf("p", "div", "br", "tr", "li", "h1", "h2", "h3", "h4", "h5", "h6", "table", "section", "article", "dt", "dd")
    private val SKIP = setOf("script", "style", "noscript", "template", "svg", "head")
    private val TAG = Regex("<!--.*?-->|<!\\[CDATA\\[.*?]]>|<![^>]*>|<\\?[^>]*>|<(/?)([a-zA-Z][a-zA-Z0-9-]*)((?:[^>\"']|\"[^\"]*\"|'[^']*')*)>", RegexOption.DOT_MATCHES_ALL)

    /** Walk the HTML like Python's HTMLParser: text pieces and tags (script/style content is raw text). */
    private fun walk(html: String, onText: (String) -> Unit, onTag: (end: Boolean, name: String, attrs: String) -> Unit) {
        var i = 0
        while (i < html.length) {
            val m = TAG.find(html, i)
            if (m == null) { onText(unescape(html.substring(i))); break }
            if (m.range.first > i) onText(unescape(html.substring(i, m.range.first)))
            val name = m.groupValues[2].lowercase()
            i = m.range.last + 1
            if (name.isEmpty()) continue  // comment / doctype
            val end = m.groupValues[1] == "/"
            onTag(end, name, m.groupValues[3])
            // "<svg/>" / "<br/>": opened and closed at once (like Python's handle_startendtag).
            if (!end && m.groupValues[3].trimEnd().endsWith("/")) { onTag(true, name, ""); continue }
            if (!end && (name == "script" || name == "style")) {
                val close = Regex("</$name\\s*>", RegexOption.IGNORE_CASE).find(html, i)
                val stop = close?.range?.first ?: html.length
                onText(html.substring(i, stop))  // raw (never shown: inside SKIP)
                if (close != null) { onTag(true, name, ""); i = close.range.last + 1 } else i = html.length
            }
        }
    }

    /** Visible text of a web page, one line per paragraph / table row. */
    fun htmlToText(html: String): String {
        val out = StringBuilder()
        var skip = 0
        walk(html, onText = { if (skip == 0) out.append(it) }) { end, name, _ ->
            when {
                name in SKIP -> if (!end) skip++ else if (skip > 0) skip--
                name in BLOCK -> out.append('\n')
                !end && (name == "td" || name == "th") -> out.append(' ')
            }
        }
        val ws = uRegex("\\s+")
        return out.toString().split(Regex("\r\n|[\n\r\u000B\u000C\u001C\u001D\u001E\u0085\u2028\u2029]"))
            .map { it.split(ws).filter { w -> w.isNotEmpty() }.joinToString(" ") }.filter { it.isNotEmpty() }.joinToString("\n")
    }

    /** If the page is a manual's table of contents (20+ links on the same site), its spec topics. */
    fun topicLinks(html: String, baseUrl: String, prefer: String? = null): List<Pair<String, String>> {
        val base = baseUrl.toHttpUrlOrNull() ?: return emptyList()
        val anchors = mutableListOf<Pair<String?, StringBuilder>>()
        var open: Pair<String?, StringBuilder>? = null
        walk(html, onText = { open?.second?.append(it) }) { end, name, attrs ->
            if (name != "a") return@walk
            if (!end) {
                val m = Regex("(?i)(?:^|\\s)href\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))").find(attrs)
                val href = m?.let { unescape(it.groupValues[1].ifEmpty { it.groupValues[2] }.ifEmpty { it.groupValues[3] }) }
                open = (href to StringBuilder()).also { anchors += it }
            } else open = null
        }
        val ws = uRegex("\\s+")
        val same = anchors.mapNotNull { (href, text) ->
            if (href.isNullOrEmpty() || href.startsWith("#") || href.startsWith("javascript:") || href.startsWith("mailto:")) return@mapNotNull null
            val u = base.resolve(href) ?: return@mapNotNull null
            if (u.scheme != "https" || u.host != base.host) return@mapNotNull null
            u.newBuilder().fragment(null).build().toString() to text.toString().split(ws).filter { it.isNotEmpty() }.joinToString(" ")
        }
        if (same.size < 20) return emptyList()
        val out = mutableListOf<Pair<String, String>>()
        val seen = mutableSetOf<String>()
        for ((url, title) in same) {
            if (url in seen || url == baseUrl || title.isEmpty() || !SPEC_TOPIC_RE.containsMatchIn(title) || NOT_SPEC_TOPIC_RE.containsMatchIn(title)) continue
            seen += url
            out += url to title.take(120)
        }
        if (out.size > MAX_TOPICS) {
            val keep = out.indices.sortedWith(compareBy({ -topicScore(out[it].second, prefer) }, { it })).take(MAX_TOPICS).sorted()
            return keep.map { out[it] }   // the most relevant, back in the manual's own order
        }
        return out
    }

    /** A topic page usually repeats the table of contents first; keep the text from the topic's own heading on. */
    private val FEEDBACK_RE = uRegex("\\n\\s*(?:Owner[’']s Manual\\s+)?Feedback\\b", true)

    /** A topic page repeats the contents first and ends with a feedback form: keep the topic's own text. */
    fun topicText(text: String, title: String): String {
        val i = text.lastIndexOf(title)
        val t = if (i > 0) text.substring(i) else text
        val m = FEEDBACK_RE.find(t)
        return if (m != null) t.substring(0, m.range.first) else t
    }

    private val ENTITIES = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to "\u00A0", "ndash" to "–", "mdash" to "—",
        "deg" to "°", "plusmn" to "±", "times" to "×", "trade" to "™", "reg" to "®", "copy" to "©", "frac12" to "½", "frac14" to "¼",
        "frac34" to "¾", "micro" to "µ", "middot" to "·", "bull" to "•", "hellip" to "…", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“",
        "rdquo" to "”", "sup2" to "²", "sup3" to "³", "eacute" to "é", "egrave" to "è", "ecirc" to "ê", "aacute" to "á", "agrave" to "à",
        "acirc" to "â", "auml" to "ä", "ouml" to "ö", "uuml" to "ü", "szlig" to "ß", "ccedil" to "ç", "ntilde" to "ñ", "iacute" to "í",
        "oacute" to "ó", "uacute" to "ú", "le" to "≤", "ge" to "≥", "minus" to "−", "shy" to "\u00AD", "ensp" to "\u2002", "emsp" to "\u2003",
        "thinsp" to "\u2009",
    )

    /** HTML character references -> text (the common named ones and all numeric ones). */
    fun unescape(s: String): String {
        if ('&' !in s) return s
        return Regex("&(#[0-9]{1,7};?|#[xX][0-9a-fA-F]{1,6};?|[a-zA-Z][a-zA-Z0-9]{1,31};)").replace(s) { m ->
            val body = m.groupValues[1].trimEnd(';')
            when {
                body.startsWith("#x") || body.startsWith("#X") -> body.substring(2).toIntOrNull(16)?.takeIf { it in 1..0x10FFFF }?.let { String(Character.toChars(it)) }
                body.startsWith("#") -> body.substring(1).toIntOrNull()?.takeIf { it in 1..0x10FFFF }?.let { String(Character.toChars(it)) }
                else -> ENTITIES[body]
            } ?: m.value
        }
    }
}
