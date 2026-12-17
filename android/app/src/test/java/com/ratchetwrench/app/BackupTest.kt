// BackupTest.kt — Back up, Restore and Erase (issues #126, #127, D158) must not lose or change anything.
//
// The round trip puts a row in EVERY table the app has (read from the live database, so a table added later is
// covered without touching this test), saves files where the app keeps photos and documents, sets app settings,
// backs it all up, erases the phone, checks it is empty, restores, and compares every table, every file and every
// setting with what was there before.
package com.ratchetwrench.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.ratchetwrench.app.data.AppDatabase
import com.ratchetwrench.app.data.Backup
import com.ratchetwrench.app.data.BackupException
import com.ratchetwrench.app.data.SecureStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TestApp::class)
class BackupTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun freshPhone() {
        AppDatabase.resetForTests()
        ctx.deleteDatabase("ratchet-wrench.db")
        ctx.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        ctx.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        for (p in listOf("rw_prefs", "manual-viewer")) ctx.getSharedPreferences(p, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun tables(): List<String> = AppDatabase.get(ctx).openHelper.readableDatabase
        .query("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT IN ('android_metadata','room_master_table') ORDER BY name")
        .use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    /** One row in every table, every column filled with a value of its type. */
    private fun fillEveryTable() {
        val db = AppDatabase.get(ctx).openHelper.writableDatabase
        for (t in tables()) {
            val cols = db.query("PRAGMA table_info(`$t`)").use { c -> buildList { while (c.moveToNext()) add(c.getString(1) to c.getString(2)) } }
            val values: List<Any?> = cols.map { (name, type) ->
                when {
                    name == "localPath" -> File(ctx.filesDir, "photos/job.jpg").absolutePath
                    name == "deleted_at" -> null
                    type.contains("INT", true) -> 7
                    type.contains("REAL", true) -> 1.5
                    else -> "$t.$name ñ ✓"   // non-ASCII on purpose
                }
            }
            db.execSQL("INSERT INTO `$t` (${cols.joinToString { "`${it.first}`" }}) VALUES (${cols.joinToString { "?" }})", values.toTypedArray<Any?>())
        }
    }

    /** Every row of every table, as text, in a fixed order. */
    private fun dump(): String {
        val db = AppDatabase.get(ctx).openHelper.readableDatabase
        return tables().joinToString("\n") { t ->
            db.query("SELECT * FROM `$t` ORDER BY 1").use { c ->
                buildString {
                    append("# $t\n")
                    while (c.moveToNext()) {
                        for (i in 0 until c.columnCount) append(c.getColumnName(i)).append('=').append(if (c.isNull(i)) "NULL" else c.getString(i)).append('|')
                        append('\n')
                    }
                }
            }
        }
    }

    private fun files(): Map<String, String> = ctx.filesDir.walkTopDown().filter { it.isFile }
        .associate { it.relativeTo(ctx.filesDir).invariantSeparatorsPath to it.readBytes().contentHashCode().toString() + ":" + it.length() }

    private fun prefs(): String = listOf("rw_prefs", "manual-viewer").joinToString("\n") { n ->
        ctx.getSharedPreferences(n, Context.MODE_PRIVATE).all.toSortedMap().toString()
    }

    private fun backup(): ByteArray = ByteArrayOutputStream().also { Backup.write(ctx, it, "test") }.toByteArray()

    @Test fun backUpEraseAndRestoreBringsBackEveryTableFileAndSetting() {
        freshPhone()
        fillEveryTable()
        File(ctx.filesDir, "photos").mkdirs(); File(ctx.filesDir, "photos/job.jpg").writeBytes(ByteArray(300_000) { (it % 251).toByte() })
        File(ctx.filesDir, "manuals").mkdirs(); File(ctx.filesDir, "manuals/owners-manual.pdf").writeText("%PDF-1.7 manual")
        File(ctx.filesDir, "carfax").mkdirs(); File(ctx.filesDir, "carfax/report.pdf").writeText("%PDF-1.7 carfax")
        File(ctx.filesDir, "doc-cache").mkdirs(); File(ctx.filesDir, "doc-cache/a.txt").writeText("read text")
        val store = SecureStore(ctx)
        store.mode = "local"; store.theme = "dark"
        ctx.getSharedPreferences("rw_prefs", Context.MODE_PRIVATE).edit().putLong("a_long", 1234567890123L).putFloat("a_float", 2.5f)
            .putStringSet("a_set", setOf("x", "y")).putBoolean("a_bool", true).putInt("an_int", 42).commit()
        ctx.getSharedPreferences("manual-viewer", Context.MODE_PRIVATE).edit().putInt("page", 17).commit()

        val tableCount = tables().size
        assertTrue("expected the app's tables, got $tableCount", tableCount >= 18)
        val beforeRows = dump(); val beforeFiles = files(); val beforePrefs = prefs()
        assertEquals(1, Backup.summary(ctx).vehicles)

        val bytes = backup()

        Backup.eraseAll(ctx)
        AppDatabase.resetForTests()
        assertEquals(0, Backup.summary(ctx).vehicles)
        assertTrue("files left after erase: ${files().keys}", files().isEmpty())
        assertEquals("", SecureStore(ctx).mode)

        val checked = Backup.unpack(ctx, ByteArrayInputStream(bytes))
        assertEquals(1, checked.summary.vehicles)
        assertEquals(4, checked.summary.files)
        Backup.apply(ctx, checked)
        AppDatabase.resetForTests()

        assertEquals(beforeRows, dump())
        assertEquals(beforeFiles, files())
        assertEquals(beforePrefs, prefs())
        assertEquals("local", SecureStore(ctx).mode)
        assertFalse(File(ctx.cacheDir, "restore-staging").exists())
        assertFalse(File(ctx.cacheDir, "restore-previous").exists())
    }

    @Test fun restoreOntoAnotherAppPointsPhotosAtThisAppsFolder() {
        freshPhone()
        fillEveryTable()
        File(ctx.filesDir, "photos").mkdirs(); File(ctx.filesDir, "photos/job.jpg").writeText("jpeg")
        val bytes = backup()
        freshPhone()
        val checked = Backup.unpack(ctx, ByteArrayInputStream(bytes))
        // As if the backup came from the other build (com.ratchetwrench.app ↔ com.dsmlabs.ratchetwrench).
        val m = File(checked.staging, "manifest.json")
        m.writeText(m.readText().replace(ctx.filesDir.absolutePath.replace("/", "\\/"), "/data/user/0/other.app/files").replace(ctx.filesDir.absolutePath, "/data/user/0/other.app/files"))
        SQLiteDatabase.openDatabase(File(checked.staging, "db/ratchet-wrench.db").path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("UPDATE attachments SET localPath = '/data/user/0/other.app/files/photos/job.jpg'")
        }
        Backup.apply(ctx, checked)
        AppDatabase.resetForTests()
        val path = AppDatabase.get(ctx).openHelper.readableDatabase.query("SELECT localPath FROM attachments").use { it.moveToFirst(); it.getString(0) }
        assertEquals(File(ctx.filesDir, "photos/job.jpg").absolutePath, path)
        assertTrue(File(path).isFile)
    }

    /** D165: Pro is never in a backup, and restoring one leaves this phone's Pro as it was (Google Play decides it). */
    @Test fun proIsNotBackedUpOrRestored() {
        freshPhone()
        fillEveryTable()
        SecureStore(ctx).proUnlocked = true
        val bytes = backup()
        assertFalse("backup holds Pro", String(bytes, Charsets.ISO_8859_1).contains("pro_unlocked"))
        // Restored on a phone without Pro: still without Pro.
        SecureStore(ctx).proUnlocked = false
        Backup.apply(ctx, Backup.unpack(ctx, ByteArrayInputStream(bytes)))
        assertFalse(SecureStore(ctx).proUnlocked)
        // Restored on a phone with Pro: keeps it.
        SecureStore(ctx).proUnlocked = true
        Backup.apply(ctx, Backup.unpack(ctx, ByteArrayInputStream(bytes)))
        assertTrue(SecureStore(ctx).proUnlocked)
        AppDatabase.resetForTests()
    }

    @Test fun aFileThatIsNotABackupChangesNothing() {
        freshPhone()
        fillEveryTable()
        val before = dump()
        for (bad in listOf("hello".toByteArray(), zip("evil/../../x" to "x"), zip("manifest.json" to """{"format":99}"""), zip("manifest.json" to """{"format":1}"""))) {
            try { Backup.unpack(ctx, ByteArrayInputStream(bad)); fail("accepted a bad file") } catch (_: BackupException) {}
        }
        assertEquals(before, dump())
    }

    @Test fun aBackupFromANewerDatabaseIsRefused() {
        freshPhone()
        fillEveryTable()
        val bytes = backup()
        val checked = Backup.unpack(ctx, ByteArrayInputStream(bytes))
        SQLiteDatabase.openDatabase(File(checked.staging, "db/ratchet-wrench.db").path, null, SQLiteDatabase.OPEN_READWRITE).use { it.version = 999 }
        // Re-zip the edited staging folder and read it again.
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> checked.staging.walkTopDown().filter { it.isFile }.forEach { f ->
            z.putNextEntry(ZipEntry(f.relativeTo(checked.staging).invariantSeparatorsPath)); f.inputStream().use { it.copyTo(z) }; z.closeEntry() } }
        try { Backup.unpack(ctx, ByteArrayInputStream(out.toByteArray())); fail("accepted a newer backup") }
        catch (e: BackupException) { assertTrue(e.message!!.contains("newer")) }
    }

    private fun zip(vararg entries: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> for ((n, t) in entries) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
    }.toByteArray()
}
