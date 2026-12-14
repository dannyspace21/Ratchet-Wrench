// JobPhotoTest.kt — job photos are named for the job, the date and the mileage, and every folder a saved file lives
// in can be opened from Documents (photos and Carfax reports failed with "Failed to find configured root").
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.Documents
import com.ratchetwrench.app.ui.screens.renameJobPhoto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class JobPhotoTest {
    @Test fun nameIsJobDateAndMileage() {
        assertEquals("Oil Change 2026-12-13 85000 mi", Documents.jobPhotoName("Oil Change", "2026-12-13", 85000, "mi"))
        assertEquals("Oil Change 2026-12-13 136000 km", Documents.jobPhotoName("Oil Change", "2026-12-13", 136000, "km"))
        assertEquals("no mileage (an expense): left out", "Registration 2026-12-13", Documents.jobPhotoName("Registration", "2026-12-13", null))
        assertEquals("Photo 2026-12-13 5 mi", Documents.jobPhotoName("  ", "2026-12-13", 5))
    }

    @Test fun nameIsSafeForAnyFileSystem() {
        assertEquals("Brakes-rotors 2026-12-13 1 mi", Documents.jobPhotoName("Brakes/rotors", "2026-12-13", 1))
        assertEquals("a-b-c-d-e-f-g-h-i x", Documents.safeFileName("a\\b:c*d?e\"f<g>h|i x"))
        assertEquals("no leading or trailing dots", "Fix", Documents.safeFileName("..Fix.."))
        assertEquals("control characters", "a-b", Documents.safeFileName("a\tb"))
        assertTrue(Documents.safeFileName("x".repeat(300)).length <= 100)
    }

    @Test fun duplicatesGetACounter() {
        val taken = setOf("Oil 2026-12-13 1 mi.jpg", "Oil 2026-12-13 1 mi (2).jpg")
        assertEquals("Oil 2026-12-13 1 mi (3).jpg", Documents.uniqueFileName("Oil 2026-12-13 1 mi", "jpg") { it in taken })
        assertEquals("Oil 2026-12-13 1 mi.pdf", Documents.uniqueFileName("Oil 2026-12-13 1 mi", "pdf") { it in taken })
    }

    @Test fun photoIsRenamedOnDiskAndTwoPhotosDontClash() {
        val dir = Files.createTempDirectory("photos").toFile()
        val a = File(dir, "00d66e5e-3610-4c87-9994-b011a55f2a00.jpg").apply { writeText("a") }
        val b = File(dir, "11d66e5e-3610-4c87-9994-b011a55f2a00.jpg").apply { writeText("b") }
        val ra = renameJobPhoto(a, "Oil Change 2026-12-13 85000 mi")
        val rb = renameJobPhoto(b, "Oil Change 2026-12-13 85000 mi")
        assertEquals("Oil Change 2026-12-13 85000 mi.jpg", ra.name); assertEquals("a", ra.readText())
        assertEquals("Oil Change 2026-12-13 85000 mi (2).jpg", rb.name); assertEquals("b", rb.readText())
        assertFalse(a.exists())
        // A file that isn't there keeps its path (nothing to rename, nothing lost).
        val gone = File(dir, "missing.jpg")
        assertEquals(gone, renameJobPhoto(gone, "Oil"))
        dir.deleteRecursively()
    }

    @Test fun oldCodeNamesAreRecognised() {
        assertTrue(Documents.isCodeName("00d66e5e-3610-4c87-9994-b011a55f2a"))
        assertFalse(Documents.isCodeName("Oil Change 2026-12-13 85000 mi"))
        assertFalse(Documents.isCodeName("Door sticker"))
    }

    /** Every folder of filesDir that holds a saved document can be handed to the phone's viewer. */
    @Test fun everyDocumentFolderCanBeOpened() {
        val xml = File("src/main/res/xml/shared_files.xml").readText()
        val src = File("src/main/java").walkTopDown().filter { it.extension == "kt" }.map { it.readText() }.joinToString("\n")
        val folders = Regex("""File\((?:ctx|context|app)\.filesDir,\s*"([a-z-]+)"\)""").findAll(src).map { it.groupValues[1] }.toSet()
        assertTrue("photos and carfax are folders", folders.containsAll(setOf("photos", "carfax", "manuals", "doc-cache")))
        for (f in folders) assertTrue("$f/ is in shared_files.xml", xml.contains("""path="$f/""""))
    }
}
