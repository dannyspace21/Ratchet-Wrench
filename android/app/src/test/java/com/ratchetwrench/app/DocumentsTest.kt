// DocumentsTest.kt — which saved files are the Owner's Manual, Service Schedule and Warranty (issue #116), and that a
// deleted file leaves what was saved from it (same rules as web/js/documents.js).
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.DocFile
import com.ratchetwrench.app.domain.DocSchedule
import com.ratchetwrench.app.domain.Documents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentsTest {
    private val manual = DocFile("m", "manual", "application/pdf", "Owner's manual", "2026-12-01T10:00:00Z", true)
    private val booklet = DocFile("w", "manual", "application/pdf", "Warranty booklet", "2026-12-02T10:00:00Z", true)
    private val guide = DocFile("g", "manual", "application/pdf", "Maintenance document", "2026-12-03T10:00:00Z", true)
    private val photo = DocFile("p", "receipt", "image/jpeg", "", "2026-12-04T10:00:00Z", true)

    @Test fun usedFor() {
        val docs = listOf(DocSchedule("d1", "m", "owners_manual", true), DocSchedule("d2", "g", "maintenance_guide", true))
        val u = Documents.uses(listOf(manual, booklet, guide, photo), docs, listOf("w", "w"))
        assertEquals(setOf("schedule", "manual"), u["m"])
        assertEquals(setOf("warranty"), u["w"])
        assertEquals(setOf("schedule"), u["g"])
        assertEquals(emptySet<String>(), u["p"])
    }

    @Test fun importedAndGone() {
        val docs = listOf(DocSchedule("d1", "m", "owners_manual", true))
        val all = Documents.imported(listOf(manual, booklet), docs, setOf("d1"), listOf("w"))
        assertEquals("m", all.manual?.id); assertTrue(all.schedule); assertTrue(all.warranty)
        assertFalse(all.goneSchedule); assertFalse(all.goneWarranty)
        // The files are deleted: the schedule and warranty stay, and say their document is gone; the manual needs importing again.
        val after = Documents.imported(listOf(manual.copy(deleted = true), booklet.copy(deleted = true)), docs, setOf("d1"), listOf("w"))
        assertNull(after.manual); assertTrue(after.schedule); assertTrue(after.warranty)
        assertTrue(after.goneSchedule); assertTrue(after.goneWarranty)
        // Nothing accepted yet: the schedule isn't imported.
        assertFalse(Documents.imported(listOf(manual), docs, emptySet(), emptyList()).schedule)
    }
}
