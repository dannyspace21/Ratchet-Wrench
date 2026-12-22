// Backup.kt — Settings → Backup and restore: Back up, Restore and Erase everything (issues #126, #127, D158).
//
// A backup is one zip file (".rwbackup") holding EVERYTHING the app keeps on the phone, copied as it is rather than
// re-written record by record, so nothing can be left out by accident:
//   manifest.json            format, app version, database version, the folder it came from, counts for the screen
//   db/ratchet-wrench.db     the whole database (vehicles, history, parts, specs, reminders, schedule, warranty,
//   db/ratchet-wrench.db-wal  recalls, Basket, Service Board, Pulse codes and readings ...), copied while no one writes
//   files/...                every file the app saved: photos, receipts, manuals, Carfax reports, read documents
//   prefs/<name>.json        the app's own settings (theme, units, choices), as typed values
// Restore unpacks into a staging folder first and checks it; only then does it swap the phone's data for the backup's,
// keeping the old data aside until the swap has finished, so a failed restore puts everything back as it was.
// Photo paths are stored as full paths, which differ between the Play app and the direct app: restore rewrites them.
// Erase removes the database, every saved file, the caches and the app's settings, as on a fresh install.
// After Restore or Erase the app restarts (the open database belongs to the old data).
package com.ratchetwrench.app.data

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BackupException(message: String) : Exception(message)
class BackupCancelled : Exception("Cancelled")

/** What a backup holds, for the screens ("1 vehicle, 64 service records ..."). */
data class BackupSummary(val vehicles: Int, val records: Int, val photos: Int, val documents: Int, val reminders: Int, val files: Int, val bytes: Long) {
    fun lines(): List<Pair<String, String>> = listOf(
        "Vehicles" to "$vehicles", "Service records" to "$records", "Photos and receipts" to "$photos",
        "Documents" to "$documents", "Reminders and schedule items" to "$reminders")
}

object Backup {
    const val FORMAT = 1
    const val EXTENSION = "rwbackup"
    private const val DB = "ratchet-wrench.db"
    /** The app's own settings files.  "rw_updates" is the self-updater's bookkeeping and is not the user's. */
    private val PREFS = listOf("rw_prefs", "manual-viewer")
    /** Files that are only the app's working copies, not the user's (cleared by Erase, not backed up). */
    private val SKIP_DIRS = setOf("updates")

    fun fileName(today: java.time.LocalDate = java.time.LocalDate.now()) = "ratchet-wrench-backup-$today.$EXTENSION"

    // ---------------------------------------------------------------- counts

    /** Counts of what is on the phone now (things not deleted). */
    fun summary(context: Context): BackupSummary {
        val db = AppDatabase.get(context).openHelper.readableDatabase
        fun n(sql: String) = runCatching { db.query(sql).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 } }.getOrDefault(0)
        val files = File(context.filesDir.path).walkTopDown().filter { it.isFile }.toList()
        return BackupSummary(
            vehicles = n("SELECT COUNT(*) FROM vehicles WHERE deleted_at IS NULL"),
            records = n("SELECT COUNT(*) FROM entries WHERE deleted_at IS NULL"),
            photos = n("SELECT COUNT(*) FROM attachments WHERE deleted_at IS NULL AND category IN ('photo','receipt')"),
            documents = n("SELECT COUNT(*) FROM attachments WHERE deleted_at IS NULL AND category NOT IN ('photo','receipt')"),
            reminders = n("SELECT COUNT(*) FROM reminders WHERE deleted_at IS NULL") + n("SELECT COUNT(*) FROM schedule_items WHERE deleted_at IS NULL"),
            files = files.size, bytes = files.sumOf { it.length() })
    }

    fun hasData(context: Context): Boolean = summary(context).let { it.vehicles + it.records + it.files > 0 }

    // ---------------------------------------------------------------- back up

    /**
     * Writes the whole backup to [out].  [progress] gets a line for the screen and 0..1; [cancelled] is checked
     * between files.  Nothing on the phone changes.
     */
    fun write(context: Context, out: OutputStream, appVersion: String, progress: (String, Float) -> Unit = { _, _ -> },
              cancelled: () -> Boolean = { false }): BackupSummary {
        val app = context.applicationContext
        val summary = summary(app)
        val room = AppDatabase.get(app)
        val sql = room.openHelper.writableDatabase
        val files = app.filesDir.walkTopDown().filter { it.isFile && !skipped(app, it) }.toList()
        val total = (files.sumOf { it.length() } + File(app.getDatabasePath(DB).path).length()).coerceAtLeast(1)
        var done = 0L
        ZipOutputStream(out.buffered()).use { zip ->
            fun entry(name: String, write: (OutputStream) -> Unit) { zip.putNextEntry(ZipEntry(name)); write(zip); zip.closeEntry() }
            entry("manifest.json") { it.write(manifest(app, appVersion, summary, sql.version).toString().toByteArray()) }
            progress("Packing up your records…", 0f)
            // The database: fold the write-ahead log in, then copy the file while holding the write lock so the copy
            // is one consistent moment (readers carry on; writers wait a second).
            runCatching { sql.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() } }
            sql.beginTransaction()
            try {
                for (suffix in listOf("", "-wal")) {
                    val f = File(app.getDatabasePath(DB).path + suffix)
                    if (f.isFile && (suffix.isEmpty() || f.length() > 0)) entry("db/$DB$suffix") { o -> f.inputStream().use { it.copyTo(o) } }
                }
            } finally { sql.endTransaction() }
            done += File(app.getDatabasePath(DB).path).length()
            // Every saved file.
            files.forEachIndexed { i, f ->
                if (cancelled()) throw BackupCancelled()
                val rel = f.relativeTo(app.filesDir).invariantSeparatorsPath
                progress(fileLine(rel, i + 1, files.size), done.toFloat() / total)
                entry("files/$rel") { o -> f.inputStream().use { it.copyTo(o) } }
                done += f.length()
            }
            for (name in PREFS) entry("prefs/$name.json") { it.write(prefsToJson(app, name).toString().toByteArray()) }
            progress("Checking the file…", 1f)
        }
        return summary
    }

    private fun fileLine(rel: String, i: Int, n: Int): String = when {
        rel.startsWith("photos/") -> "Adding photos… ($i of $n files)"
        rel.startsWith("manuals/") || rel.startsWith("carfax/") -> "Adding documents… ($i of $n files)"
        else -> "Adding files… ($i of $n)"
    }

    private fun skipped(app: Context, f: File): Boolean {
        val top = f.relativeTo(app.filesDir).invariantSeparatorsPath.substringBefore('/')
        return top in SKIP_DIRS
    }

    private fun manifest(app: Context, appVersion: String, s: BackupSummary, dbVersion: Int) = buildJsonObject {
        put("format", FORMAT)
        put("app", "Ratchet Wrench")
        put("app_version", appVersion)
        put("package", app.packageName)
        put("db_version", dbVersion)
        put("files_dir", app.filesDir.absolutePath)
        put("created", java.time.Instant.now().toString())
        put("vehicles", s.vehicles); put("records", s.records); put("photos", s.photos)
        put("documents", s.documents); put("reminders", s.reminders); put("files", s.files)
    }

    // ---------------------------------------------------------------- restore

    /** What a backup file holds, read from its manifest (for "Replace everything with this backup?"). */
    data class Checked(val summary: BackupSummary, val created: String, val staging: File)

    /**
     * Step 1 of Restore: unpacks the file into a staging folder and checks it.  Nothing on the phone changes.
     * Throws [BackupException] with a plain message when the file is not a backup, is damaged, or is from a newer app.
     */
    fun unpack(context: Context, input: InputStream, progress: (String, Float) -> Unit = { _, _ -> },
               cancelled: () -> Boolean = { false }): Checked {
        val app = context.applicationContext
        val staging = File(app.cacheDir, "restore-staging").apply { deleteRecursively(); mkdirs() }
        try {
            var manifest: JsonObject? = null
            ZipInputStream(input.buffered()).use { zip ->
                var e = zip.nextEntry
                var n = 0
                while (e != null) {
                    if (cancelled()) throw BackupCancelled()
                    val name = e.name
                    // Only our own three folders and the manifest; nothing may land outside the staging folder.
                    val ok = name == "manifest.json" || name.startsWith("db/") || name.startsWith("files/") || name.startsWith("prefs/")
                    val target = File(staging, name).canonicalFile
                    if (!ok || !target.path.startsWith(staging.canonicalPath + File.separator) || name.contains("..")) throw BackupException("This file isn't a Ratchet Wrench backup.")
                    if (!e.isDirectory) {
                        target.parentFile?.mkdirs()
                        target.outputStream().use { zip.copyTo(it) }
                        if (name == "manifest.json") manifest = runCatching { Json.parseToJsonElement(target.readText()).jsonObject }.getOrNull()
                        n++; if (n % 10 == 0) progress("Reading the backup… ($n files)", 0f)
                    }
                    e = zip.nextEntry
                }
            }
            val m = manifest ?: throw BackupException("This file isn't a Ratchet Wrench backup.")
            val format = m["format"]?.jsonPrimitive?.intOrNull ?: 0
            if (format < 1) throw BackupException("This file isn't a Ratchet Wrench backup.")
            if (format > FORMAT) throw BackupException("This backup was made by a newer Ratchet Wrench. Update the app, then restore it.")
            val db = File(staging, "db/$DB")
            if (!db.isFile) throw BackupException("This backup is damaged: it has no records in it.")
            val version = SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.version }
            val current = AppDatabase.get(app).openHelper.readableDatabase.version
            if (version > current) throw BackupException("This backup was made by a newer Ratchet Wrench. Update the app, then restore it.")
            fun i(k: String) = m[k]?.jsonPrimitive?.intOrNull ?: 0
            val files = File(staging, "files").walkTopDown().filter { it.isFile }.toList()
            return Checked(BackupSummary(i("vehicles"), i("records"), i("photos"), i("documents"), i("reminders"), files.size, files.sumOf { it.length() }),
                m["created"]?.jsonPrimitive?.contentOrNull ?: "", staging)
        } catch (e: Exception) {
            staging.deleteRecursively()
            if (e is BackupException || e is BackupCancelled) throw e
            throw BackupException("This backup couldn't be read: ${e.message ?: "the file is damaged"}.")
        }
    }

    /**
     * Step 2 of Restore: replaces everything on the phone with the unpacked backup.  The phone's own data is moved
     * aside first and put back if anything fails.  The open database is closed: restart the app afterwards
     * ([restartApp]).
     */
    fun apply(context: Context, checked: Checked) {
        val app = context.applicationContext
        val staging = checked.staging
        val aside = File(app.cacheDir, "restore-previous").apply { deleteRecursively(); mkdirs() }
        val oldPrefs = PREFS.associateWith { prefsToJson(app, it) }
        val dbFile = File(app.getDatabasePath(DB).path)
        val dbFiles = listOf("", "-wal", "-shm", "-journal").map { File(dbFile.path + it) }
        AppDatabase.closeForRestore()
        var moved = false
        try {
            // 1. Move the phone's data aside (same disk, so these are renames).
            File(aside, "db").mkdirs(); File(aside, "files").mkdirs()
            dbFiles.filter { it.exists() }.forEach { moveOrCopy(it, File(aside, "db/${it.name}")) }
            app.filesDir.listFiles()?.forEach { moveOrCopy(it, File(aside, "files/${it.name}")) }
            moved = true
            // 2. Put the backup in place.
            dbFile.parentFile?.mkdirs()
            File(staging, "db").listFiles()?.forEach { moveOrCopy(it, File(dbFile.parentFile, it.name)) }
            File(staging, "files").listFiles()?.forEach { moveOrCopy(it, File(app.filesDir, it.name)) }
            // 3. Photo paths name the folder they were saved in; point them at this app's folder.
            val from = runCatching { Json.parseToJsonElement(File(staging, "manifest.json").readText()).jsonObject["files_dir"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            val to = app.filesDir.absolutePath
            if (from != null && from != to) SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL("UPDATE attachments SET localPath = ? || substr(localPath, ?) WHERE localPath LIKE ? || '%'", arrayOf(to, from.length + 1, from))
            }
            // 4. Settings.
            for (name in PREFS) {
                val f = File(staging, "prefs/$name.json")
                val json = if (f.isFile) runCatching { Json.parseToJsonElement(f.readText()).jsonObject }.getOrNull() else null
                jsonToPrefs(app, name, json ?: JsonObject(emptyMap()))
            }
            // A backup from a phone that synced with a computer: the sign-in can't move to another phone (it is locked
            // to that phone's keystore), so this phone starts as "this phone only" and can connect again in Settings.
            val store = SecureStore(app)
            if (store.mode == "server" && store.token == null) store.mode = "local"
            if (store.mode.isEmpty()) store.mode = "local"
            if (store.walkthroughPending) store.walkthroughPending = false
            aside.deleteRecursively(); staging.deleteRecursively()
        } catch (e: Exception) {
            // Put the phone back as it was.
            runCatching {
                AppDatabase.closeForRestore()
                dbFiles.forEach { it.delete() }
                app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
                if (moved) {
                    File(aside, "db").listFiles()?.forEach { moveOrCopy(it, File(dbFile.parentFile, it.name)) }
                    File(aside, "files").listFiles()?.forEach { moveOrCopy(it, File(app.filesDir, it.name)) }
                }
                oldPrefs.forEach { (name, json) -> jsonToPrefs(app, name, json) }
            }
            throw BackupException("Restore didn't finish, so nothing was changed: ${e.message ?: "unknown problem"}.")
        }
    }

    // ---------------------------------------------------------------- erase

    /** Removes everything the app keeps on the phone, as on a fresh install.  Restart the app afterwards. */
    fun eraseAll(context: Context, step: (Int) -> Unit = {}) {
        val app = context.applicationContext
        runCatching { androidx.work.WorkManager.getInstance(app).cancelAllWork() }
        runCatching { Pulse.disconnect() }
        step(0) // vehicles and history
        AppDatabase.closeForRestore()
        app.deleteDatabase(DB)
        step(1) // photos and documents
        app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        step(2) // reminders, schedule and specs live in the database; caches go here
        app.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        step(3) // Pulse readings are in the database too; the adapter choice is a setting
        step(4) // settings and saved choices
        for (name in PREFS + "rw_updates") app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        runCatching { java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("ratchet_wrench_token_key") }
        runCatching { (app.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager).cancelAll() }
    }

    /** Starts the app again from its first screen (after Restore or Erase), in a fresh process. */
    fun restartApp(context: Context) {
        val app = context.applicationContext
        val intent = app.packageManager.getLaunchIntentForPackage(app.packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        } ?: return
        app.startActivity(intent)
        Runtime.getRuntime().exit(0)
    }

    // ---------------------------------------------------------------- helpers

    private fun moveOrCopy(from: File, to: File) {
        to.parentFile?.mkdirs()
        if (to.exists()) to.deleteRecursively()
        if (!from.renameTo(to)) { from.copyRecursively(to, overwrite = true); from.deleteRecursively() }
    }

    /** A settings file as typed JSON: {"key": {"t": "s|b|i|l|f|set", "v": ...}}. */
    /** Settings that never go into a backup or come out of one: Pro belongs to the Google account, and only Google Play's
     *  answer sets it (D165), so a backup restored on another phone can't turn Pro on there. */
    internal val NOT_BACKED_UP = setOf("pro_unlocked", "full_send_v1", "full_send_v2")   // the full-send marks stay with this phone (D174, D178)

    internal fun prefsToJson(app: Context, name: String): JsonObject {
        val all = app.getSharedPreferences(name, Context.MODE_PRIVATE).all
        return buildJsonObject {
            for ((k, v) in all) if (k !in NOT_BACKED_UP) put(k, when (v) {
                is String -> buildJsonObject { put("t", "s"); put("v", v) }
                is Boolean -> buildJsonObject { put("t", "b"); put("v", v) }
                is Int -> buildJsonObject { put("t", "i"); put("v", v) }
                is Long -> buildJsonObject { put("t", "l"); put("v", v.toString()) }
                is Float -> buildJsonObject { put("t", "f"); put("v", v.toString()) }
                is Set<*> -> buildJsonObject { put("t", "set"); put("v", kotlinx.serialization.json.JsonArray(v.map { JsonPrimitive(it.toString()) })) }
                else -> continue
            })
        }
    }

    internal fun jsonToPrefs(app: Context, name: String, json: JsonObject) {
        val prefs = app.getSharedPreferences(name, Context.MODE_PRIVATE)
        val kept = prefs.all.filterKeys { it in NOT_BACKED_UP }
        val ed = prefs.edit().clear()
        kept.forEach { (k, v) -> if (v is Boolean) ed.putBoolean(k, v) }
        for ((k, el) in json) {
            if (k in NOT_BACKED_UP) continue
            val o = el as? JsonObject ?: continue
            val v = o["v"] ?: continue
            when (o["t"]?.jsonPrimitive?.contentOrNull) {
                "s" -> ed.putString(k, v.jsonPrimitive.content)
                "b" -> v.jsonPrimitive.booleanOrNull?.let { ed.putBoolean(k, it) }
                "i" -> ed.putInt(k, v.jsonPrimitive.int)
                "l" -> v.jsonPrimitive.content.toLongOrNull()?.let { ed.putLong(k, it) }
                "f" -> v.jsonPrimitive.content.toFloatOrNull()?.let { ed.putFloat(k, it) }
                "set" -> ed.putStringSet(k, (v as kotlinx.serialization.json.JsonArray).map { it.jsonPrimitive.content }.toSet())
            }
        }
        ed.commit()
    }
}
