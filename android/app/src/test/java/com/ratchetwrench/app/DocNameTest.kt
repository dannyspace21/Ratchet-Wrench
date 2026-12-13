// DocNameTest.kt — the name Documents shows for a saved file: the shared cases in catalog/doc_name_tests.json,
// the same ones web/tests/doc-name.test.mjs runs.
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.DocFile
import com.ratchetwrench.app.domain.Documents
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class DocNameTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "catalog/doc_name_tests.json").isFile }
    private val cases = Json.parseToJsonElement(File(root, "catalog/doc_name_tests.json").readText()).jsonObject["cases"]!!.jsonArray

    @Test fun sharedCases() {
        for (c in cases.map { it.jsonObject }) {
            val uses = c["uses"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet()
            assertEquals(c["name"]!!.jsonPrimitive.content, c["want"]!!.jsonPrimitive.content,
                Documents.name(c["caption"]!!.jsonPrimitive.content, c["original"]!!.jsonPrimitive.content, uses))
        }
    }

    @Test fun scheduleOrWarrantyFromALinkIsNotTheManual() {
        val s = DocFile("s", "manual", "application/pdf", "Service schedule (from h.com) https://h.com/s.pdf", "2026-12-01T10:00:00Z", true)
        val w = DocFile("w", "manual", "application/pdf", "Warranty booklet (from h.com) https://h.com/w.pdf", "2026-12-01T10:00:00Z", true)
        val u = Documents.uses(listOf(s, w), emptyList(), emptyList())
        assertEquals(emptySet<String>(), u["s"]); assertEquals(emptySet<String>(), u["w"])
    }
}
