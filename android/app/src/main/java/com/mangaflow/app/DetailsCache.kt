package com.mangaflow.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Disk-backed cache of manga metadata + chapter lists. This is what makes a
 * downloaded title openable when the phone has no internet.
 */
class DetailsCache(private val context: Context) {

    private val prefs by lazy { Prefs(context) }
    private val dir = File(context.filesDir, "details").apply { mkdirs() }
    private val memory = LinkedHashMap<String, CachedDetails>()

    /** Serial disk writer: preserves put order without stalling callers. */
    private val writeExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    @Volatile
    private var writeGen = 0

    @Synchronized
    fun get(sourceId: String, url: String): CachedDetails? {
        val key = key(sourceId, url)
        memory[key]?.let { return it }
        val file = fileFor(sourceId, url)
        if (!file.exists()) return null
        return try {
            val cached = fromJson(JSONObject(file.readText()))
            remember(key, cached)
            cached
        } catch (_: Exception) {
            try {
                val corrupt = File(dir, file.name + ".corrupt-${System.currentTimeMillis()}")
                file.renameTo(corrupt)
            } catch (_: Exception) {
                // Best effort quarantine; fall through to null.
            }
            null
        }
    }

    @Synchronized
    fun peek(sourceId: String, url: String): CachedDetails? {
        return memory[key(sourceId, url)]
    }

    @Synchronized
    fun put(details: CachedDetails) {
        val key = key(details.info.sourceId, details.info.url)
        remember(key, details)
        if (!prefs.incognito) {
            val gen = writeGen
            val target = fileFor(details.info.sourceId, details.info.url)
            // Serialization + write + prune run on the serial writer so UI
            // callers (Details refresh lands on App.ui) never stall on disk.
            writeExecutor.execute {
                if (gen != writeGen) return@execute
                try {
                    AtomicFile.writeText(target, toJson(details).toString())
                    prune()
                } catch (_: Exception) {
                    // Cache is best effort.
                }
            }
        }
    }

    /** Replaces a blank/stale cover on an already cached details page. */
    @Synchronized
    fun updateCover(sourceId: String, url: String, coverUrl: String) {
        val cover = coverUrl.trim()
        if (cover.isEmpty()) return
        val cached = get(sourceId, url) ?: return
        if (cached.info.coverUrl == cover) return
        put(cached.copy(info = cached.info.copy(coverUrl = cover)))
    }

    /** Drops one cached details page, in memory and on disk. */
    @Synchronized
    fun remove(sourceId: String, url: String) {
        writeGen++
        memory.remove(key(sourceId, url))
        try {
            fileFor(sourceId, url).delete()
        } catch (_: Exception) {
            // Cache is best effort.
        }
    }

    /** Drops every cached details page, in memory and on disk. */
    @Synchronized
    fun clear() {
        writeGen++
        memory.clear()
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun remember(key: String, details: CachedDetails) {        memory.remove(key)
        memory[key] = details
        while (memory.size > 20) {
            val oldest = memory.keys.firstOrNull() ?: break
            memory.remove(oldest)
        }
    }

    private fun prune() {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        if (files.size <= 100) return
        files.sortedBy { it.lastModified() }.take(files.size - 80).forEach { it.delete() }
    }

    private fun key(sourceId: String, url: String) = "$sourceId|$url"

    private fun fileFor(sourceId: String, url: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(key(sourceId, url).toByteArray(Charsets.UTF_8))
        return File(dir, digest.joinToString("") { "%02x".format(it) } + ".json")
    }

    private fun toJson(details: CachedDetails): JSONObject {
        val info = details.info
        val chapters = JSONArray()
        for (c in details.chapters) {
            chapters.put(
                JSONObject().apply {
                    put("id", c.id)
                    put("u", c.url)
                    put("t", c.title)
                    put("n", c.number.toDouble())
                    put("v", c.volume)
                    put("s", c.scanlator)
                    put("d", c.uploadDate)
                    put("i", c.index)
                }
            )
        }
        return JSONObject().apply {
            put(
                "info",
                JSONObject().apply {
                    put("t", info.title)
                    put("u", info.url)
                    put("c", info.coverUrl)
                    put("s", info.sourceId)
                    put("a", info.author)
                    put("d", info.description)
                    put("st", info.state)
                    put("tg", info.tags)
                    put("r", info.rating.toDouble())
                }
            )
            put("ch", chapters)
        }
    }

    private fun fromJson(json: JSONObject): CachedDetails {
        val infoJson = json.getJSONObject("info")
        val info = MangaInfo(
            title = infoJson.optString("t"),
            url = infoJson.optString("u"),
            coverUrl = infoJson.optString("c"),
            sourceId = infoJson.optString("s", Prefs.DEFAULT_SOURCE),
            author = infoJson.optString("a"),
            description = infoJson.optString("d"),
            state = infoJson.optString("st"),
            tags = infoJson.optString("tg"),
            rating = infoJson.optDouble("r", 0.0).toFloat()
        )
        val array = json.optJSONArray("ch") ?: JSONArray()
        val chapters = (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            ChapterRef(
                id = o.optString("id"),
                url = o.optString("u"),
                title = o.optString("t"),
                number = o.optDouble("n", 0.0).toFloat(),
                volume = o.optInt("v", 0),
                scanlator = o.optString("s"),
                uploadDate = o.optLong("d", 0L),
                index = o.optInt("i", 0)
            )
        }
        return CachedDetails(info, chapters)
    }
}
