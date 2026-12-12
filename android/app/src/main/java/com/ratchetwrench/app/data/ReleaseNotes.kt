// ReleaseNotes.kt — "What's new" for each version, read from the notes file
// bundled in the app (assets/release_notes.json).  Works offline; nothing is
// downloaded.  The same file is used for the GitHub release page.
package com.ratchetwrench.app.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class Release(
    val version: String,
    val date: String = "",
    val new: List<String> = emptyList(),
    val improved: List<String> = emptyList(),
    val fixed: List<String> = emptyList(),
)

@Serializable
private data class ReleaseFile(val releases: List<Release>)

object ReleaseNotes {
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var cached: List<Release>? = null

    /** Every release, newest first (empty if the file can't be read). */
    fun all(context: Context): List<Release> = cached ?: runCatching {
        json.decodeFromString(ReleaseFile.serializer(),
            context.assets.open("release_notes.json").bufferedReader().use { it.readText() }).releases
    }.getOrDefault(emptyList()).also { cached = it }

    /** The last number of a version ("1.0.N", "2.0.N", "2.1.N", "2.2.N"). */
    fun patch(version: String): Int = version.substringAfterLast('.').toIntOrNull() ?: -1

    /**
     * The build number (version code / 1000) of a notes entry.  Versions were 1.0.N where N is the build number; from 2.0.0 they restart
     * (2.0.0, 2.0.1, ...) while the build number keeps going up, so an entry of the same family as the running version is counted back
     * from the running build, and an old 1.0.N entry is its own N.
     */
    fun build(entry: String, running: String, runningBuild: Int): Int = when {
        entry.substringBeforeLast('.') == running.substringBeforeLast('.') -> runningBuild - (patch(running) - patch(entry))
        entry.startsWith("1.0.") -> patch(entry)
        else -> FAMILY_BASE[entry.substringBeforeLast('.')]?.let { it + patch(entry) } ?: -1
    }

    /** The build that published the first version of each family (.github/version-base when that family began). */
    private val FAMILY_BASE = mapOf("2.0" to 95, "2.1" to 111, "2.2" to 132)

    /**
     * Everything new since the version this phone last showed notes for:
     * this version plus any in between (skipped updates, or a version that
     * was never published), newest first.  seenCode 0 = only this version.
     * [runningBuild] is this app's build number (default: the last number of [version], right for 1.0.N).
     */
    fun since(context: Context, version: String, seenCode: Int, runningBuild: Int = patch(version)): List<Release> {
        val seen = if (seenCode <= 0) runningBuild - 1 else seenCode / 1000
        return all(context).filter { build(it.version, version, runningBuild) in (seen + 1)..runningBuild }
    }

    /** Notes for one version, or null. */
    fun forVersion(context: Context, version: String): Release? = all(context).firstOrNull { it.version == version }
}
