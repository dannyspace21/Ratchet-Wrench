// DocCache.kt — the files behind Documents, the manual viewer and its search (issue #116).
//
// A PDF read on this phone is kept in filesDir/manuals (Attachment.localPath) until it is deleted.  A PDF that is
// only on the computer is downloaded here the first time it is opened, so it opens offline afterwards.  The text
// of a manual's pages (for search) and its contents (chapters) are kept next to it, worked out once.
package com.ratchetwrench.app.data

import android.content.Context
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

object DocCache {
    private fun dir(ctx: Context) = File(ctx.filesDir, "doc-cache").apply { mkdirs() }
    private fun pdf(ctx: Context, id: String, type: String = "application/pdf") =
        File(dir(ctx), id + when { type == "application/pdf" -> ".pdf"; type == "image/png" -> ".png"; type.startsWith("image/") -> ".jpg"; else -> ".bin" })
    private fun text(ctx: Context, id: String) = File(dir(ctx), "$id.text.json")
    private fun toc(ctx: Context, id: String) = File(dir(ctx), "$id.toc.json")

    /** The file on this phone, if it is here. */
    fun local(ctx: Context, a: Attachment): File? =
        a.localPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0 } ?: pdf(ctx, a.id, a.content_type).takeIf { it.exists() && it.length() > 0 }

    /** The file, downloaded from the computer when it isn't on this phone yet.  Offline and not here: says so. */
    fun get(ctx: Context, store: SecureStore, a: Attachment, onBytes: ((Long, Long) -> Unit)? = null): File {
        local(ctx, a)?.let { return it }
        if (store.mode != "server" || !a.has_file) throw java.io.IOException("This file isn't on this phone.")
        val out = pdf(ctx, a.id, a.content_type)
        try { Api(store).download("/api/attachments/${a.id}/file", out, onBytes) }
        catch (e: ApiException) { throw java.io.IOException("Your computer couldn't send the file (${e.message}).") }
        catch (e: java.io.IOException) { throw java.io.IOException("The file is on your computer, which can't be reached right now. Connect to it once to open it here; after that it opens offline.") }
        return out
    }

    private val list = ListSerializer(String.serializer())

    /** The text of each page, when it was read (for search). */
    fun pages(ctx: Context, id: String): List<String>? = runCatching { Json.decodeFromString(list, text(ctx, id).readText()) }.getOrNull()
    fun savePages(ctx: Context, id: String, pages: List<String>) { runCatching { text(ctx, id).writeText(Json.encodeToString(list, pages)) } }

    /** The manual's contents: "title\tpage" lines (page counted from 1). */
    fun contents(ctx: Context, id: String): List<Pair<String, Int>>? = runCatching {
        toc(ctx, id).takeIf { it.exists() }?.readLines()?.mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1].toInt() } }
    }.getOrNull()
    fun saveContents(ctx: Context, id: String, toc: List<Pair<String, Int>>) {
        runCatching { toc(ctx, id).writeText(toc.joinToString("\n") { "${it.first.replace('\t', ' ').replace('\n', ' ')}\t${it.second}" }) }
    }

    /** Forget everything kept for a file (it was deleted). */
    fun forget(ctx: Context, id: String) { dir(ctx).listFiles { f -> f.name.startsWith("$id.") }?.forEach { it.delete() } }
}
