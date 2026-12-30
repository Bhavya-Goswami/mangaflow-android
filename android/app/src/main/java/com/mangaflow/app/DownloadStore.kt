package com.mangaflow.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class DownloadEntry(
    val mangaTitle: String,
    val mangaUrl: String,
    val coverUrl: String,
    val sourceId: String,
    val chapterId: String,
    val chapterUrl: String,
    val chapterTitle: String,
    val dir: String,
    val count: Int,
    val createdAt: Long
) {
    val key: String get() = "$sourceId|$chapterId"
}

class DownloadStore(context: Context) {

    private val root = File(context.filesDir, "downloads").apply { mkdirs() }
    private val indexFile = File(root, "index.json")

    private var cached: List<DownloadEntry>? = null
    private var cachedStamp = -1L

    @Synchronized
    fun list(): List<DownloadEntry> {
        val stamp = if (indexFile.exists()) indexFile.lastModified() else -1L
        cached?.let { if (cachedStamp == stamp) return it }
        val parsed = if (!indexFile.exists()) {
            emptyList()
        } else {
            try {
                val array = JSONArray(indexFile.readText())
                (0 until array.length()).mapNotNull { i ->
                    val o = array.optJSONObject(i) ?: return@mapNotNull null
                    DownloadEntry(
                        mangaTitle = o.optString("mt"),
                        mangaUrl = o.optString("mu"),
                        coverUrl = o.optString("cv"),
                        sourceId = o.optString("s"),
                        chapterId = o.optString("ci"),
                        chapterUrl = o.optString("cu"),
                        chapterTitle = o.optString("ct"),
                        dir = o.optString("dir"),
                        count = o.optInt("n", 0),
                        createdAt = o.optLong("t", 0L)
                    )
                }.filter { File(root, it.dir).isDirectory }
            } catch (_: Exception) {
                try {
                    val corrupt = File(root, "index.corrupt-${System.currentTimeMillis()}.json")
                    indexFile.renameTo(corrupt)
                } catch (_: Exception) {
                    // Best effort quarantine; fall through to empty.
                }
                emptyList()
            }
        }
        cached = parsed
        cachedStamp = stamp
        return parsed
    }

    fun find(sourceId: String, chapterId: String): DownloadEntry? =
        list().firstOrNull { it.sourceId == sourceId && it.chapterId == chapterId }

    fun forSeries(sourceId: String, mangaUrl: String): List<DownloadEntry> =
        list().filter { it.sourceId == sourceId && it.mangaUrl == mangaUrl }

    fun isDownloaded(sourceId: String, chapterId: String): Boolean =
        find(sourceId, chapterId) != null

    fun files(entry: DownloadEntry): List<File> {
        val dir = File(root, entry.dir)
        return dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".img") && it.length() > 0 }
            ?.sortedBy { it.name }
            ?: emptyList()
    }

    @Synchronized
    fun add(entry: DownloadEntry) {
        val all = list().toMutableList()
        all.removeAll { it.key == entry.key }
        all.add(0, entry)
        write(all)
    }

    @Synchronized
    fun remove(entry: DownloadEntry) {
        val all = list().toMutableList()
        all.removeAll { it.key == entry.key }
        write(all)
        try {
            File(root, entry.dir).deleteRecursively()
        } catch (_: Exception) {
            // Best effort.
        }
    }

    @Synchronized
    fun removeSeries(sourceId: String, mangaUrl: String) {
        val all = list().toMutableList()
        val removed = all.filter { it.sourceId == sourceId && it.mangaUrl == mangaUrl }
        all.removeAll(removed)
        write(all)
        for (entry in removed) {
            try {
                File(root, entry.dir).deleteRecursively()
            } catch (_: Exception) {
                // Best effort.
            }
        }
    }

    /** Batch remove: one index write, then directory deletes. Call off main. */
    fun removeMany(entries: List<DownloadEntry>) {
        if (entries.isEmpty()) return
        val keys = entries.map { it.key }.toSet()
        synchronized(this) {
            val all = list().toMutableList()
            all.removeAll { it.key in keys }
            write(all)
        }
        for (entry in entries) {
            try {
                File(root, entry.dir).deleteRecursively()
            } catch (_: Exception) {
                // Best effort.
            }
        }
    }

    /**
     * Re-keys a downloaded series onto its replacement source. Page files and
     * their directories are untouched — only index metadata changes — so
     * downloads stay readable offline under the new source. Entries whose
     * chapter already exists on the new source are left in place.
     * Returns how many chapter entries moved.
     */
    @Synchronized
    fun migrateSeries(
        oldSourceId: String,
        oldMangaUrl: String,
        newSourceId: String,
        newMangaUrl: String,
        newTitle: String,
        newCover: String,
        chapterMap: Map<String, ChapterRef>
    ): Int {
        if (oldSourceId == newSourceId && oldMangaUrl == newMangaUrl) return 0
        val all = list().toMutableList()
        val taken = all.map { it.key }.toHashSet()
        var changed = false
        var migrated = 0
        for (i in all.indices) {
            val entry = all[i]
            if (entry.sourceId != oldSourceId || entry.mangaUrl != oldMangaUrl) continue
            val ref = chapterMap[entry.chapterId] ?: continue
            val newKey = "$newSourceId|${ref.id}"
            if (newKey in taken) continue
            taken.add(newKey)
            all[i] = entry.copy(
                mangaTitle = newTitle,
                mangaUrl = newMangaUrl,
                coverUrl = newCover.ifBlank { entry.coverUrl },
                sourceId = newSourceId,
                chapterId = ref.id,
                chapterUrl = ref.url,
                chapterTitle = ref.title
            )
            migrated++
            changed = true
        }
        if (changed) write(all)
        return migrated
    }

    /** Repairs the cover stored on every download of a series. */
    @Synchronized
    fun updateSeriesCover(sourceId: String, mangaUrl: String, coverUrl: String) {
        val cover = coverUrl.trim()
        if (cover.isEmpty()) return
        val all = list().toMutableList()
        var changed = false
        for (i in all.indices) {
            val entry = all[i]
            if (entry.sourceId == sourceId &&
                entry.mangaUrl == mangaUrl &&
                entry.coverUrl != cover
            ) {
                all[i] = entry.copy(coverUrl = cover)
                changed = true
            }
        }
        if (changed) write(all)
    }

    /** First usable cover URL stored for a downloaded series. */
    @Synchronized
    fun coverHint(sourceId: String, mangaUrl: String): String? =
        list()
            .firstOrNull { it.sourceId == sourceId && it.mangaUrl == mangaUrl }
            ?.coverUrl
            ?.takeIf { it.isNotBlank() }

    fun newDirName(sourceId: String, chapterId: String): String {
        val safe = (sourceId + "_" + chapterId).replace(Regex("[^A-Za-z0-9_.-]"), "_")
        return safe.take(80) + "_" + System.currentTimeMillis()
    }

    fun dir(name: String): File = File(root, name)

    private fun write(all: List<DownloadEntry>) {
        val array = JSONArray()
        for (e in all) {
            array.put(
                JSONObject().apply {
                    put("mt", e.mangaTitle)
                    put("mu", e.mangaUrl)
                    put("cv", e.coverUrl)
                    put("s", e.sourceId)
                    put("ci", e.chapterId)
                    put("cu", e.chapterUrl)
                    put("ct", e.chapterTitle)
                    put("dir", e.dir)
                    put("n", e.count)
                    put("t", e.createdAt)
                }
            )
        }
        AtomicFile.writeText(indexFile, array.toString())
        cached = all
        cachedStamp = if (indexFile.exists()) indexFile.lastModified() else -1L
    }
}
