// PdfOutlineTest.kt — the manual viewer's chapter list read from a PDF's bookmarks (issue #116): a plain PDF, one whose
// objects are packed in a compressed object stream (as most modern manuals are), named destinations, and a PDF without any.
package com.ratchetwrench.app

import com.ratchetwrench.app.data.PdfOutline
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

class PdfOutlineTest {
    /** A PDF of [pages] pages with the given objects (number to body); object 1 is the catalog, 2 the page tree. */
    private fun pdf(pages: Int, extra: Map<Int, String>, catalogExtra: String, packed: Boolean = false): ByteArray {
        val firstPage = 100
        val objs = LinkedHashMap<Int, String>()
        objs[1] = "<< /Type /Catalog /Pages 2 0 R $catalogExtra >>"
        objs[2] = "<< /Type /Pages /Kids [3 0 R] /Count $pages >>"
        // two levels of page tree, so pages are found through /Kids
        objs[3] = "<< /Type /Pages /Kids [${(0 until pages).joinToString(" ") { "${firstPage + it} 0 R" }}] /Count $pages >>"
        for (i in 0 until pages) objs[firstPage + i] = "<< /Type /Page /Parent 3 0 R /MediaBox [0 0 612 792] >>"
        objs.putAll(extra)
        val out = ByteArrayOutputStream()
        out.write("%PDF-1.5\n%âã\n".toByteArray(Charsets.ISO_8859_1))
        if (!packed) {
            for ((n, body) in objs) out.write("$n 0 obj\n$body\nendobj\n".toByteArray(Charsets.ISO_8859_1))
            out.write("trailer\n<< /Root 1 0 R /Size ${objs.size + 1} >>\n%%EOF\n".toByteArray(Charsets.ISO_8859_1))
        } else {
            // Everything but the catalog in one compressed object stream (no plain "N 0 obj" for them).
            val inside = objs.filterKeys { it != 1 }
            val bodies = StringBuilder(); val header = StringBuilder()
            for ((n, body) in inside) { header.append("$n ${bodies.length} "); bodies.append(body).append('\n') }
            val raw = (header.toString() + bodies).toByteArray(Charsets.ISO_8859_1)
            val first = header.length
            val d = Deflater(); d.setInput(raw); d.finish()
            val z = ByteArray(raw.size * 2 + 64); val zn = d.deflate(z); d.end()
            out.write("1 0 obj\n${objs[1]}\nendobj\n".toByteArray(Charsets.ISO_8859_1))
            out.write("900 0 obj\n<< /Type /ObjStm /N ${inside.size} /First $first /Length $zn /Filter /FlateDecode >>\nstream\n".toByteArray(Charsets.ISO_8859_1))
            out.write(z, 0, zn)
            out.write("\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1))
            out.write("901 0 obj\n<< /Type /XRef /Root 1 0 R /Size 902 /Length 0 >>\nstream\n\nendstream\nendobj\n%%EOF\n".toByteArray(Charsets.ISO_8859_1))
        }
        return out.toByteArray()
    }

    private val outline = mapOf(
        10 to "<< /Type /Outlines /First 11 0 R /Last 13 0 R /Count 3 >>",
        11 to "<< /Title (Safety) /Parent 10 0 R /Next 12 0 R /Dest [100 0 R /XYZ 0 792 0] >>",
        12 to "<< /Title <FEFF004D00610069006E00740065006E0061006E00630065> /Parent 10 0 R /Prev 11 0 R /Next 13 0 R /First 14 0 R /A << /S /GoTo /D [104 0 R /Fit] >> >>",
        13 to "<< /Title (Specifications \\(capacities\\)) /Parent 10 0 R /Prev 12 0 R /Dest (specs) >>",
        14 to "<< /Title (Oil) /Parent 12 0 R /Dest [105 0 R /Fit] >>",
        20 to "<< /Names [(specs) [107 0 R /Fit]] >>",
    )
    private val catalog = "/Outlines 10 0 R /Names << /Dests 20 0 R >>"
    private val want = listOf("Safety" to 1, "Maintenance" to 5, "  Oil" to 6, "Specifications (capacities)" to 8)

    @Test fun plainPdf() = assertEquals(want, PdfOutline.read(pdf(9, outline, catalog)))

    @Test fun compressedObjectStream() = assertEquals(want, PdfOutline.read(pdf(9, outline, catalog, packed = true)))

    // Lexus/Toyota manuals put every chapter under one bookmark with the manual's name: its chapters and their sections are shown.
    @Test fun oneRootBookmark() {
        val lexus = mapOf(
            10 to "<< /Type /Outlines /First 11 0 R /Last 11 0 R /Count 1 >>",
            11 to "<< /Title (2015 RC F / RC 350 Owner's Manual) /Parent 10 0 R /First 12 0 R /Last 13 0 R /Dest [100 0 R /Fit] >>",
            12 to "<< /Title (3. Operation of each component) /Parent 11 0 R /Next 13 0 R /First 14 0 R /Dest [102 0 R /Fit] >>",
            13 to "<< /Title (4. Driving) /Parent 11 0 R /Prev 12 0 R /Dest [106 0 R /Fit] >>",
            14 to "<< /Title (3-1. Key information) /Parent 12 0 R /Dest [103 0 R /Fit] >>",
        )
        assertEquals(listOf("3. Operation of each component" to 3, "  3-1. Key information" to 4, "4. Driving" to 7),
            PdfOutline.read(pdf(9, lexus, "/Outlines 10 0 R")))
    }

    @Test fun noBookmarks() = assertEquals(emptyList<Pair<String, Int>>(), PdfOutline.read(pdf(3, emptyMap(), "")))

    @Test fun notAPdf() = assertEquals(emptyList<Pair<String, Int>>(), PdfOutline.read("hello".toByteArray()))

    /** A loop in the bookmarks (a damaged file) ends instead of running forever. */
    @Test fun loopEnds() {
        val bad = outline + (13 to "<< /Title (Again) /Parent 10 0 R /Next 11 0 R /Dest [101 0 R /Fit] >>")
        assertEquals(listOf("Safety" to 1, "Maintenance" to 5, "  Oil" to 6, "Again" to 2), PdfOutline.read(pdf(9, bad, catalog)))
    }
}
