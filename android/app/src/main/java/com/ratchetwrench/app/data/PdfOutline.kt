// PdfOutline.kt — a PDF's contents (its bookmarks: "Maintenance · page 501"), for the manual viewer's chapter list
// (issue #116).  Android's PDF reader draws pages but can't list a PDF's bookmarks, so this reads them itself: it finds
// the objects in the file (plain or packed in compressed object streams), follows the catalog to the outline and the
// page tree, and turns each bookmark into its title and page number.  Anything it can't follow is skipped; a PDF
// without bookmarks simply has no contents (the viewer still pages and searches).
package com.ratchetwrench.app.data

import java.io.File
import java.util.zip.Inflater

object PdfOutline {
    /** The biggest file read for its contents (a bigger one still opens; it just has no chapter list). */
    const val MAX_BYTES = 300L * 1024 * 1024
    private const val MAX_ITEMS = 400

    /** Top-level chapters and the sections under them (indented with two spaces), with their page (from 1). */
    fun read(file: File, isCancelled: () -> Boolean = { false }): List<Pair<String, Int>> {
        if (file.length() > MAX_BYTES) return emptyList()
        return try { Reader(file.readBytes(), isCancelled).outline() } catch (e: Exception) { emptyList() }
    }

    /** Same, from bytes (tests). */
    fun read(bytes: ByteArray): List<Pair<String, Int>> = try { Reader(bytes) { false }.outline() } catch (e: Exception) { emptyList() }

    private data class Ref(val num: Int, val gen: Int)
    private class Name(val v: String) { override fun equals(other: Any?) = other is Name && other.v == v; override fun hashCode() = v.hashCode() }
    private class Str(val b: ByteArray)

    private class Reader(val buf: ByteArray, val isCancelled: () -> Boolean) {
        private val direct = HashMap<Int, Int>()            // object number -> offset of "N G obj"
        private val packed = HashMap<Int, Pair<Int, Int>>() // object number -> (object stream number, index)
        private val streams = HashMap<Int, Pair<ByteArray, IntArray>>()
        private val cache = HashMap<Int, Any?>()
        private val pageIndex = HashMap<Int, Int>()

        init { index() }   // after every field above (Kotlin runs initializers in order)

        // ---- finding the objects ---------------------------------------------------------------
        private fun isWs(c: Int) = c == 0x20 || c == 0x0a || c == 0x0d || c == 0x09 || c == 0x0c || c == 0x00
        private fun isDigit(c: Int) = c in 0x30..0x39
        private fun at(i: Int) = buf[i].toInt() and 0xff

        private fun index() {
            var i = 0
            val n = buf.size
            while (i < n - 3) {
                if (buf[i] == 'o'.code.toByte() && buf[i + 1] == 'b'.code.toByte() && buf[i + 2] == 'j'.code.toByte() &&
                    (i + 3 >= n || !isLetter(at(i + 3)))) {
                    // walk back over "num ws gen ws"
                    var j = i - 1
                    while (j >= 0 && isWs(at(j))) j--
                    val genEnd = j
                    while (j >= 0 && isDigit(at(j))) j--
                    if (j < genEnd && j >= 0 && isWs(at(j))) {
                        while (j >= 0 && isWs(at(j))) j--
                        val numEnd = j
                        while (j >= 0 && isDigit(at(j))) j--
                        if (j < numEnd && (j < 0 || !isLetter(at(j)) && !isDigit(at(j)))) {
                            val num = String(buf, j + 1, numEnd - j, Charsets.ISO_8859_1).toIntOrNull()
                            if (num != null) direct[num] = i + 3   // later copies (incremental saves) win
                        }
                    }
                }
                i++
                if (i and 0xFFFFF == 0 && isCancelled()) throw InterruptedException()
            }
            // Objects packed in object streams (PDF 1.5+): most modern manuals keep their outline there.
            for ((num, _) in direct.toList()) {
                val d = obj(num) as? Map<*, *> ?: continue
                if ((d["Type"] as? Name)?.v != "ObjStm") continue
                val count = (d["N"] as? Number)?.toInt() ?: continue
                val (data, offs) = objStream(num, d, count) ?: continue
                for (k in 0 until count) packed.putIfAbsent(offs[2 * k], num to k)
                streams[num] = data to offs
            }
        }

        private fun isLetter(c: Int) = c in 0x41..0x5a || c in 0x61..0x7a

        private fun objStream(num: Int, d: Map<*, *>, count: Int): Pair<ByteArray, IntArray>? {
            val raw = streamBytes(num, d) ?: return null
            val first = (d["First"] as? Number)?.toInt() ?: return null
            val p = Parser(raw, 0)
            val offs = IntArray(count * 2)
            for (k in 0 until count) {
                offs[2 * k] = (p.value() as? Number)?.toInt() ?: return null
                offs[2 * k + 1] = first + ((p.value() as? Number)?.toInt() ?: return null)
            }
            return raw to offs
        }

        /** The (decompressed) data of stream object [num]; only FlateDecode (what object streams use). */
        private fun streamBytes(num: Int, d: Map<*, *>): ByteArray? {
            val start = direct[num] ?: return null
            val p = Parser(buf, start); p.value()
            var i = p.pos
            while (i < buf.size && isWs(at(i))) i++
            if (String(buf, i, minOf(6, buf.size - i), Charsets.ISO_8859_1) != "stream") return null
            i += 6
            if (i < buf.size && at(i) == 0x0d) i++
            if (i < buf.size && at(i) == 0x0a) i++
            val len = (resolve(d["Length"]) as? Number)?.toInt() ?: return null
            if (len < 0 || i + len > buf.size) return null
            val data = buf.copyOfRange(i, i + len)
            val filter = d["Filter"].let { if (it is List<*>) it.firstOrNull() else it } as? Name
            return when (filter?.v) {
                null -> data
                "FlateDecode" -> inflate(data)
                else -> null
            }
        }

        private fun inflate(data: ByteArray): ByteArray? = try {
            val inf = Inflater(); inf.setInput(data)
            val out = java.io.ByteArrayOutputStream(data.size * 4)
            val chunk = ByteArray(64 * 1024)
            while (!inf.finished()) { val n = inf.inflate(chunk); if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break; out.write(chunk, 0, n) }
            inf.end(); out.toByteArray()
        } catch (e: Exception) { null }

        fun obj(num: Int): Any? = cache.getOrPut(num) {
            direct[num]?.let { return@getOrPut Parser(buf, it).value() }
            val (s, k) = packed[num] ?: return@getOrPut null
            val (data, offs) = streams[s] ?: return@getOrPut null
            Parser(data, offs[2 * k + 1]).value()
        }

        fun resolve(v: Any?, depth: Int = 0): Any? = if (v is Ref && depth < 32) resolve(obj(v.num), depth + 1) else v

        // ---- the catalog, pages and outline --------------------------------------------------------
        private fun root(): Map<*, *>? {
            // The last /Root in the file (the trailer, or the cross-reference stream's dictionary) is the current one.
            val key = "/Root".toByteArray(Charsets.ISO_8859_1)
            var i = buf.size - key.size
            while (i >= 0) {
                var hit = true
                for (k in key.indices) if (buf[i + k] != key[k]) { hit = false; break }
                if (hit) {
                    val r = Parser(buf, i + key.size).value()
                    (resolve(r) as? Map<*, *>)?.let { if ((it["Type"] as? Name)?.v == "Catalog" || it["Pages"] != null) return it }
                }
                i--
            }
            return null
        }

        private fun pages(node: Any?, seen: HashSet<Int> = HashSet()) {
            val ref = node as? Ref
            if (ref != null && !seen.add(ref.num)) return
            val d = resolve(node) as? Map<*, *> ?: return
            val kids = resolve(d["Kids"]) as? List<*>
            if (kids != null) { for (k in kids) pages(k, seen); return }
            if (ref != null) pageIndex[ref.num] = pageIndex.size
        }

        private fun names(node: Any?, out: HashMap<String, Any?>, depth: Int = 0) {
            if (depth > 20) return
            val d = resolve(node) as? Map<*, *> ?: return
            (resolve(d["Names"]) as? List<*>)?.let { l -> var k = 0; while (k + 1 < l.size) { key(l[k])?.let { out[it] = l[k + 1] }; k += 2 } }
            (resolve(d["Kids"]) as? List<*>)?.forEach { names(it, out, depth + 1) }
        }

        private fun key(v: Any?): String? = when (val x = resolve(v)) { is Str -> String(x.b, Charsets.ISO_8859_1); is Name -> x.v; else -> null }

        fun outline(): List<Pair<String, Int>> {
            val cat = root() ?: return emptyList()
            pages(cat["Pages"])
            if (pageIndex.isEmpty()) return emptyList()
            val named = HashMap<String, Any?>()
            (resolve(cat["Names"]) as? Map<*, *>)?.let { names(it["Dests"], named) }
            (resolve(cat["Dests"]) as? Map<*, *>)?.forEach { (k, v) -> (k as? String)?.let { named[it] = v } }

            fun page(dest: Any?, depth: Int = 0): Int? {
                if (depth > 4) return null
                return when (val d = resolve(dest)) {
                    is List<*> -> when (val p = d.firstOrNull()) {
                        is Ref -> pageIndex[p.num]
                        is Number -> p.toInt()            // a page number (remote-style destinations)
                        else -> null
                    }
                    is Map<*, *> -> page(d["D"], depth + 1)
                    is Str, is Name -> named[key(d)]?.let { page(it, depth + 1) }
                    else -> null
                }
            }

            val out = mutableListOf<Pair<String, Int>>()
            val seen = HashSet<Int>()
            fun walk(first: Any?, level: Int) {
                var cur = first
                while (cur is Ref && seen.add(cur.num) && out.size < MAX_ITEMS) {
                    val item = obj(cur.num) as? Map<*, *> ?: break
                    val title = (resolve(item["Title"]) as? Str)?.let { text(it.b) }.orEmpty()
                    val action = resolve(item["A"]) as? Map<*, *>
                    val p = page(item["Dest"]) ?: action?.takeIf { (it["S"] as? Name)?.v == "GoTo" }?.let { page(it["D"]) }
                    if (title.isNotBlank() && p != null) out += ("  ".repeat(level) + title) to (p + 1)
                    if (level < 1) walk(item["First"], level + 1)
                    cur = item["Next"]
                }
            }
            val outlines = resolve(cat["Outlines"]) as? Map<*, *> ?: return emptyList()
            // A manual that puts everything under one bookmark with its own name (Lexus/Toyota): what is under it (2.5.3, as on the computer).
            val only = (outlines["First"] as? Ref)?.let { obj(it.num) as? Map<*, *> }
            if (only != null && only["Next"] == null && only["First"] is Ref) walk(only["First"], 0) else walk(outlines["First"], 0)
            return out
        }

        private fun text(b: ByteArray): String {
            val s = if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) String(b, 2, b.size - 2, Charsets.UTF_16BE)
                else if (b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte()) String(b, 3, b.size - 3, Charsets.UTF_8)
                else String(b, Charsets.ISO_8859_1)
            return s.replace(Regex("\\s+"), " ").trim().take(120)
        }
    }

    /** Reads one PDF value from [pos]. */
    private class Parser(val b: ByteArray, var pos: Int) {
        private fun c(i: Int = pos) = if (i < b.size) b[i].toInt() and 0xff else -1
        private fun ws(x: Int) = x == 0x20 || x == 0x0a || x == 0x0d || x == 0x09 || x == 0x0c || x == 0x00
        private fun delim(x: Int) = x == '('.code || x == ')'.code || x == '<'.code || x == '>'.code || x == '['.code || x == ']'.code ||
            x == '{'.code || x == '}'.code || x == '/'.code || x == '%'.code

        private fun skip() {
            while (pos < b.size) {
                val x = c()
                if (ws(x)) pos++
                else if (x == '%'.code) { while (pos < b.size && c() != 0x0a && c() != 0x0d) pos++ }
                else break
            }
        }

        private fun token(): String {
            val s = pos
            while (pos < b.size && !ws(c()) && !delim(c())) pos++
            return String(b, s, pos - s, Charsets.ISO_8859_1)
        }

        fun value(depth: Int = 0): Any? {
            if (depth > 64) throw IllegalStateException("too deep")
            skip()
            val x = c()
            return when {
                x < 0 -> null
                x == '<'.code && c(pos + 1) == '<'.code -> { pos += 2; dict(depth) }
                x == '<'.code -> { pos++; hex() }
                x == '['.code -> { pos++; val l = mutableListOf<Any?>(); while (true) { skip(); if (c() == ']'.code || c() < 0) { pos++; break }; l += value(depth + 1) }; l }
                x == '('.code -> { pos++; literal() }
                x == '/'.code -> { pos++; name() }
                x == '+'.code || x == '-'.code || x == '.'.code || x in 0x30..0x39 -> number()
                else -> when (val t = token()) { "true" -> true; "false" -> false; "null" -> null; "" -> { pos++; null }; else -> t }
            }
        }

        private fun dict(depth: Int): Map<String, Any?> {
            val m = HashMap<String, Any?>()
            while (true) {
                skip()
                if (c() < 0) break
                if (c() == '>'.code && c(pos + 1) == '>'.code) { pos += 2; break }
                val k = value(depth + 1)
                val v = value(depth + 1)
                if (k is Name) m[k.v] = v
            }
            return m
        }

        private fun number(): Any {
            val t = token()
            val n: Number = t.toIntOrNull() ?: t.toDoubleOrNull() ?: 0
            if (n is Int) {
                // "12 0 R" is a reference
                val save = pos
                skip()
                val s2 = pos
                val g = if (c() in 0x30..0x39) token().toIntOrNull() else null
                if (g != null && pos > s2) {
                    skip()
                    if (c() == 'R'.code && (c(pos + 1) < 0 || ws(c(pos + 1)) || delim(c(pos + 1)))) { pos++; return Ref(n, g) }
                }
                pos = save
            }
            return n
        }

        private fun name(): Name {
            val s = token()
            val out = StringBuilder()
            var i = 0
            while (i < s.length) {
                val code = if (s[i] == '#' && i + 2 < s.length) s.substring(i + 1, i + 3).toIntOrNull(16) else null
                if (code != null) { out.append(code.toChar()); i += 3; continue }
                out.append(s[i]); i++
            }
            return Name(out.toString())
        }

        private fun hex(): Str {
            val out = java.io.ByteArrayOutputStream()
            var hi = -1
            while (pos < b.size) {
                val x = c(); pos++
                if (x == '>'.code) break
                val d = Character.digit(x, 16)
                if (d < 0) continue
                if (hi < 0) hi = d else { out.write(hi * 16 + d); hi = -1 }
            }
            if (hi >= 0) out.write(hi * 16)
            return Str(out.toByteArray())
        }

        private fun literal(): Str {
            val out = java.io.ByteArrayOutputStream()
            var depth = 1
            while (pos < b.size) {
                val x = c(); pos++
                when {
                    x == '\\'.code -> {
                        val e = c(); pos++
                        when (e) {
                            'n'.code -> out.write(0x0a); 'r'.code -> out.write(0x0d); 't'.code -> out.write(0x09)
                            'b'.code -> out.write(0x08); 'f'.code -> out.write(0x0c)
                            0x0d -> { if (c() == 0x0a) pos++ }
                            0x0a -> Unit
                            in 0x30..0x37 -> {
                                var v = e - 0x30; var k = 1
                                while (k < 3 && c() in 0x30..0x37) { v = v * 8 + (c() - 0x30); pos++; k++ }
                                out.write(v and 0xff)
                            }
                            else -> if (e >= 0) out.write(e)
                        }
                    }
                    x == '('.code -> { depth++; out.write(x) }
                    x == ')'.code -> { depth--; if (depth == 0) break; out.write(x) }
                    else -> out.write(x)
                }
            }
            return Str(out.toByteArray())
        }
    }
}
