// ManualReaderTest.kt — the phone's owner's-manual reader must give EXACTLY
// the server's result for every shared case (catalog/manual_tests.json and
// catalog/manual_link_tests.json, generated from the server's reader).
package com.ratchetwrench.app

import com.ratchetwrench.app.data.ManualFetch
import com.ratchetwrench.app.domain.ManualSpecs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress

class ManualReaderTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/manual_tests.json").isFile }
    private fun load(name: String) = Json.parseToJsonElement(File(root, "catalog/$name").readText()).jsonObject

    @Test fun sameSpecsAsTheServer() {
        val cases = load("manual_tests.json")["cases"]!!.jsonArray
        assertTrue(cases.size >= 8)
        for (c in cases) {
            val o = c.jsonObject
            val pages = o["pages"]!!.jsonArray.map { it.jsonPrimitive.content }
            val expect = o["expect"]!!.jsonArray.map { s ->
                val x = s.jsonObject
                Triple(x["key"]!!.jsonPrimitive.content, x["label"]!!.jsonPrimitive.content,
                    x["options"]!!.jsonArray.map { op -> op.jsonObject.let { Triple(it["value"]!!.jsonPrimitive.content, it["page"]!!.jsonPrimitive.int, it["snippet"]!!.jsonPrimitive.content) } })
            }
            val titles = o["titles"]?.let { t -> if (t is kotlinx.serialization.json.JsonNull) null else t.jsonArray.map { x -> if (x is kotlinx.serialization.json.JsonNull) null else x.jsonPrimitive.content } }
            val got = ManualSpecs.find(pages, titles, o["kind"]?.jsonPrimitive?.content ?: "car", o["vehicle"]?.jsonPrimitive?.content ?: "").map { s -> Triple(s.key, s.label, s.options.map { Triple(it.value, it.page, it.snippet) }) }
            assertEquals(o["name"]!!.jsonPrimitive.content, expect, got)
        }
    }

    @Test fun sameLinksAndTextAsTheServer() {
        val c = load("manual_link_tests.json")
        val toc = c["toc"]!!.jsonObject
        val expect = toc["expect"]!!.jsonArray.map { (it as JsonArray).let { p -> p[0].jsonPrimitive.content to p[1].jsonPrimitive.content } }
        assertEquals(expect, ManualFetch.topicLinks(toc["html"]!!.jsonPrimitive.content, toc["base_url"]!!.jsonPrimitive.content))
        val expectPrefer = toc["expect_prefer"]!!.jsonArray.map { (it as JsonArray).let { p -> p[0].jsonPrimitive.content to p[1].jsonPrimitive.content } }
        assertTrue("the engine preference changes the choice", expectPrefer != expect)
        assertEquals(expectPrefer, ManualFetch.topicLinks(toc["html"]!!.jsonPrimitive.content, toc["base_url"]!!.jsonPrimitive.content, toc["prefer"]!!.jsonPrimitive.content))
        val notToc = c["not_toc"]!!.jsonObject
        assertEquals(emptyList<Pair<String, String>>(), ManualFetch.topicLinks(notToc["html"]!!.jsonPrimitive.content, notToc["base_url"]!!.jsonPrimitive.content))
        for (x in c["html_to_text"]!!.jsonArray) {
            assertEquals(x.jsonObject["expect"]!!.jsonPrimitive.content, ManualFetch.htmlToText(x.jsonObject["html"]!!.jsonPrimitive.content))
        }
        val tt = c["topic_text"]!!.jsonObject
        assertEquals(tt["expect"]!!.jsonPrimitive.content, ManualFetch.topicText(tt["text"]!!.jsonPrimitive.content, tt["title"]!!.jsonPrimitive.content))
    }

    @Test fun unsafeLinksAreRefused() {
        for (url in listOf("http://example.com/m.pdf", "https://user:pw@example.com/m.pdf", "https://example.com:8443/m.pdf",
                           "https://127.0.0.1/m.pdf", "https://[::1]/m.pdf", "file:///etc/passwd")) {
            assertTrue(url, runCatching { ManualFetch.checkUrl(url) }.isFailure)
        }
        ManualFetch.checkUrl("https://www.fordservicecontent.com/Ford_Content/vdirsnet/OwnerManual/Home/Index?Variantid=10278")
    }

    @Test fun onlyPublicAddresses() {
        for (a in listOf("127.0.0.1", "192.168.1.1", "10.0.0.5", "172.16.3.4", "169.254.169.254", "100.64.0.1", "0.0.0.0", "::1", "fd00::1", "fe80::1", "::ffff:192.168.1.1"))
            assertFalse(a, ManualFetch.isPublic(InetAddress.getByName(a)))
        for (a in listOf("93.184.215.14", "8.8.8.8", "2606:4700:4700::1111"))
            assertTrue(a, ManualFetch.isPublic(InetAddress.getByName(a)))
    }

    @Test fun linkList() {
        assertEquals(listOf("https://a/1", "https://a/2"), ManualFetch.parseLinks("https://a/1\n https://a/2 , https://a/1"))
        assertTrue(runCatching { ManualFetch.parseLinks((0..20).joinToString("\n") { "https://a/$it" }) }.isFailure)
    }
}
