package com.mangaflow.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

data class StoredManga(
    val title: String,
    val url: String,
    val coverUrl: String,
    val sourceId: String,
    val author: String = "",
    val description: String = "",
    val dateAdded: Long = 0L,
    val lastUpdated: Long = 0L,
    val chapterCount: Int = 0,
    val readCount: Int = 0,
    val state: String = "",
    val category: String = ""
)

data class HistoryEntry(
    val manga: StoredManga,
    val chapterId: String,
    val chapterUrl: String,
    val chapterTitle: String,
    val page: Int,
    val total: Int,
    val updatedAt: Long
)

class LibraryStore(context: Context) {

    private val sp = context.getSharedPreferences("library_v1", Context.MODE_PRIVATE)

    private var favoritesCache: List<StoredManga>? = null
    private var historyCache: List<HistoryEntry>? = null
    private var bookmarksCache: Set<String>? = null
    private var readingLogCache: Map<String, Int>? = null
    private var readChaptersCache: MutableMap<String, MutableSet<String>>? = null

    private val historyHandler = Handler(Looper.getMainLooper())
    private val historyFlushRunnable = Runnable { flushHistory() }
    private var historyFlushPending = false
    private var historyPendingSince = 0L

    private val readingLogFlushRunnable = Runnable { flushReadingLog() }
    private var readingLogDirty = false
    private var readingLogPendingSince = 0L

    /** Serializes snapshot writes (read map / reading log) with a generation
     *  fence: snapshots queued before an import/clear are dropped instead of
     *  landing afterwards and reverting newer state. */
    private val storeWriteExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    @Volatile
    private var storeWriteGen = 0

    private fun quarantine(key: String, raw: String?) {
        if (raw.isNullOrBlank()) return
        try {
            val corruptKey = "$key.corrupt"
            if (!sp.contains(corruptKey)) {
                sp.edit().putString(corruptKey, raw).apply()
            }
        } catch (_: Exception) {
            // Best effort quarantine.
        }
    }

    @Synchronized
    fun favorites(): List<StoredManga> {
        favoritesCache?.let { return it }
        val parsed = readMangas(sp.getString(KEY_FAVORITES, null))
        favoritesCache = parsed
        return parsed
    }

    fun isFavorite(sourceId: String, url: String): Boolean =
        favorites().any { it.sourceId == sourceId && it.url == url }

    /** Adds or removes [manga]; returns true when it is now a favorite. */
    @Synchronized
    fun toggleFavorite(manga: StoredManga): Boolean {
        val list = favorites().toMutableList()
        val existing = list.indexOfFirst { it.sourceId == manga.sourceId && it.url == manga.url }
        if (existing >= 0) {
            list.removeAt(existing)
            writeMangas(KEY_FAVORITES, list)
            return false
        }
        list.add(0, manga.copy(dateAdded = System.currentTimeMillis()))
        writeMangas(KEY_FAVORITES, list)
        return true
    }

    @Synchronized
    fun history(): List<HistoryEntry> {
        historyCache?.let { return it }
        val raw = sp.getString(KEY_HISTORY, null)
        val parsed = if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            try {
                val array = JSONArray(raw)
                (0 until array.length()).mapNotNull { i ->
                    val o = array.optJSONObject(i) ?: return@mapNotNull null
                    val manga = mangaFrom(o.optJSONObject("m")) ?: return@mapNotNull null
                    HistoryEntry(
                        manga = manga,
                        chapterId = o.optString("ci"),
                        chapterUrl = o.optString("cu"),
                        chapterTitle = o.optString("ct"),
                        page = o.optInt("p", 0),
                        total = o.optInt("n", 0),
                        updatedAt = o.optLong("t", 0L)
                    )
                }
            } catch (_: Exception) {
                quarantine(KEY_HISTORY, raw)
                emptyList()
            }
        }
        historyCache = parsed
        return parsed
    }

    @Synchronized
    fun recordHistory(entry: HistoryEntry) {
        val list = history().toMutableList()
        list.removeAll { it.manga.sourceId == entry.manga.sourceId && it.manga.url == entry.manga.url }
        list.add(0, entry)
        while (list.size > 200) list.removeAt(list.size - 1)
        historyCache = list
        if (!historyFlushPending) {
            historyFlushPending = true
            historyPendingSince = System.currentTimeMillis()
            historyHandler.postDelayed(historyFlushRunnable, 1500L)
        } else {
            val remaining = 5000L - (System.currentTimeMillis() - historyPendingSince)
            historyHandler.removeCallbacks(historyFlushRunnable)
            historyHandler.postDelayed(historyFlushRunnable, remaining.coerceIn(0L, 1500L))
        }
    }

    @Synchronized
    fun flushHistory() {
        historyHandler.removeCallbacks(historyFlushRunnable)
        // The reading log shares the pause-flush point (ReaderActivity
        // onPause); flush it even when no history write is pending.
        flushReadingLog()
        if (!historyFlushPending) return
        historyFlushPending = false
        writeHistory(historyCache ?: history())
    }

    @Synchronized
    fun clearHistory() {
        historyHandler.removeCallbacks(historyFlushRunnable)
        historyFlushPending = false
        storeWriteGen++
        sp.edit()
            .remove(KEY_HISTORY)
            .remove("pre_import_backup")
            .remove("${KEY_HISTORY}.corrupt")
            .apply()
        historyCache = emptyList()
    }

    /** Clears the reading log (forget-session). */
    @Synchronized
    fun clearReadingLog() {
        storeWriteGen++
        historyHandler.removeCallbacks(readingLogFlushRunnable)
        readingLogDirty = false
        readingLogCache = emptyMap()
        sp.edit().putString(KEY_READING_LOG, "{}").apply()
    }

    /** Clears all per-chapter read marks (forget-session). */
    @Synchronized
    fun clearReadChapters() {
        storeWriteGen++
        readChaptersCache = mutableMapOf()
        sp.edit().remove(KEY_READ_CHAPTERS).apply()
    }

    @Synchronized
    fun removeHistory(sourceId: String, url: String) {
        historyHandler.removeCallbacks(historyFlushRunnable)
        historyFlushPending = false
        val list = history().toMutableList()
        list.removeAll { it.manga.sourceId == sourceId && it.manga.url == url }
        writeHistory(list)
    }

    @Synchronized
    fun removeFavorite(sourceId: String, url: String) {
        val list = favorites().toMutableList()
        list.removeAll { it.sourceId == sourceId && it.url == url }
        writeMangas(KEY_FAVORITES, list)
    }

    /**
     * Persists a cover discovered by [CoverResolver]. Old library entries were
     * saved with a blank/invalid cover URL; this repairs them in place so the
     * grid stays correct even after a restart.
     */
    @Synchronized
    fun updateCover(sourceId: String, url: String, coverUrl: String) {
        val cover = coverUrl.trim()
        if (cover.isEmpty()) return

        val favorites = favorites().toMutableList()
        val favoriteIndex = favorites.indexOfFirst { it.sourceId == sourceId && it.url == url }
        if (favoriteIndex >= 0 && favorites[favoriteIndex].coverUrl != cover) {
            favorites[favoriteIndex] = favorites[favoriteIndex].copy(coverUrl = cover)
            writeMangas(KEY_FAVORITES, favorites)
        }

        val history = history().toMutableList()
        var historyChanged = false
        for (i in history.indices) {
            val entry = history[i]
            if (entry.manga.sourceId == sourceId &&
                entry.manga.url == url &&
                entry.manga.coverUrl != cover
            ) {
                history[i] = entry.copy(manga = entry.manga.copy(coverUrl = cover))
                historyChanged = true
            }
        }
        if (historyChanged) writeHistory(history)
    }

    /** First cover URL known locally for a title, from favorites then history. */
    @Synchronized
    fun coverHint(sourceId: String, url: String): String? {
        favorites()
            .firstOrNull { it.sourceId == sourceId && it.url == url }
            ?.coverUrl
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        return history()
            .firstOrNull { it.manga.sourceId == sourceId && it.manga.url == url }
            ?.manga
            ?.coverUrl
            ?.takeIf { it.isNotBlank() }
    }

    /** Refreshes sort/filter metadata discovered on Details/Reader. */
    @Synchronized
    fun updateMeta(
        sourceId: String,
        url: String,
        lastUpdated: Long? = null,
        chapterCount: Int? = null,
        readCount: Int? = null,
        state: String? = null
    ) {
        val list = favorites().toMutableList()
        val i = list.indexOfFirst { it.sourceId == sourceId && it.url == url }
        if (i < 0) return
        val m = list[i]
        val updated = m.copy(
            lastUpdated = lastUpdated ?: m.lastUpdated,
            chapterCount = chapterCount ?: m.chapterCount,
            readCount = readCount ?: m.readCount,
            state = state ?: m.state
        )
        if (updated != m) {
            list[i] = updated
            writeMangas(KEY_FAVORITES, list)
        }
    }

    /**
     * Moves one series from a dead source to its replacement on a live one.
     * Favorites/history/read marks/bookmarks are re-keyed to [replacement];
     * chapter ids are remapped through [chapterMap] (old id -> new chapter)
     * where known. Returns true when a favorite or history entry existed.
     */
    @Synchronized
    fun migrateSeries(
        oldSourceId: String,
        oldUrl: String,
        replacement: StoredManga,
        chapterMap: Map<String, ChapterRef>
    ): Boolean {
        val newSourceId = replacement.sourceId
        val newUrl = replacement.url
        if (oldSourceId == newSourceId && oldUrl == newUrl) return false

        val oldKey = readKey(oldSourceId, oldUrl)
        val newKey = readKey(newSourceId, newUrl)
        val map = readMap()
        val oldRead = map[oldKey]?.toSet() ?: emptySet()
        val mappedRead = oldRead.mapNotNull { chapterMap[it]?.id }.toSet()

        var existed = false

        // Favorites: replace in place, or merge away when already favorited on the new source.
        val favoritesList = favorites().toMutableList()
        val oldFavIdx = favoritesList.indexOfFirst { it.sourceId == oldSourceId && it.url == oldUrl }
        if (oldFavIdx >= 0) {
            existed = true
            val oldFav = favoritesList[oldFavIdx]
            val newFavIdx = favoritesList.indexOfFirst { it.sourceId == newSourceId && it.url == newUrl }
            if (newFavIdx >= 0) {
                favoritesList.removeAt(oldFavIdx)
                val at = favoritesList.indexOfFirst { it.sourceId == newSourceId && it.url == newUrl }
                if (at >= 0) {
                    val dest = favoritesList[at]
                    val unionRead = (map[newKey] ?: emptySet()).union(mappedRead).size
                    favoritesList[at] = dest.copy(
                        dateAdded = listOf(dest.dateAdded, oldFav.dateAdded)
                            .filter { it > 0 }
                            .minOrNull() ?: dest.dateAdded,
                        category = dest.category.ifBlank { oldFav.category },
                        readCount = unionRead
                    )
                }
            } else {
                favoritesList[oldFavIdx] = replacement.copy(
                    dateAdded = oldFav.dateAdded,
                    category = oldFav.category,
                    readCount = mappedRead.size
                )
            }
            writeMangas(KEY_FAVORITES, favoritesList)
        }

        // History: re-key, remap the resume chapter where known, dedupe by series.
        val historyList = history().toMutableList()
        var historyChanged = false
        for (i in historyList.indices) {
            val entry = historyList[i]
            if (entry.manga.sourceId == oldSourceId && entry.manga.url == oldUrl) {
                existed = true
                val ref = chapterMap[entry.chapterId]
                historyList[i] = entry.copy(
                    manga = replacement.copy(
                        dateAdded = entry.manga.dateAdded,
                        category = entry.manga.category,
                        readCount = entry.manga.readCount
                    ),
                    chapterId = ref?.id ?: entry.chapterId,
                    chapterUrl = ref?.url ?: entry.chapterUrl,
                    chapterTitle = ref?.title ?: entry.chapterTitle
                )
                historyChanged = true
            }
        }
        if (historyChanged) {
            val seen = HashSet<String>()
            val deduped = historyList.filter { seen.add(readKey(it.manga.sourceId, it.manga.url)) }
            writeHistory(deduped)
        }

        // Read marks: mapped ids move onto the new series, merging with any existing set.
        if (map.containsKey(oldKey)) {
            map.remove(oldKey)
            if (mappedRead.isNotEmpty()) {
                map.getOrPut(newKey) { mutableSetOf() }.addAll(mappedRead)
            }
            persistReadMap(map)
        }

        // Bookmarks: rewrite "oldSource|oldUrl|chapterId" keys with mapped ids.
        val marks = bookmarks()
        val prefix = "$oldSourceId|$oldUrl|"
        if (marks.any { it.startsWith(prefix) }) {
            val updated = marks.toMutableSet()
            for (key in marks.filter { it.startsWith(prefix) }) {
                updated.remove(key)
                val oldChapterId = key.removePrefix(prefix)
                val ref = chapterMap[oldChapterId]
                // Unmapped bookmarks keep their old chapter id under the new
                // source rather than being silently deleted.
                updated.add(bookmarkKey(newSourceId, newUrl, ref?.id ?: oldChapterId))
            }
            val array = JSONArray()
            for (k in updated) array.put(k)
            sp.edit().putString(KEY_BOOKMARKS, array.toString()).apply()
            bookmarksCache = updated
        }

        return existed
    }

    private fun readKey(sourceId: String, url: String) = "$sourceId|$url"

    @Synchronized
    fun setCategory(sourceId: String, url: String, category: String) {
        val list = favorites().toMutableList()
        val i = list.indexOfFirst { it.sourceId == sourceId && it.url == url }
        if (i < 0) return
        if (list[i].category == category) return
        list[i] = list[i].copy(category = category)
        writeMangas(KEY_FAVORITES, list)
    }

    /** Explicitly-read chapter ids for a title; empty when never marked. */
    @Synchronized
    fun readChapters(sourceId: String, url: String): Set<String> =
        readMap()[readKey(sourceId, url)]?.toSet() ?: emptySet()

    @Synchronized
    fun hasReadSet(sourceId: String, url: String): Boolean =
        readMap().containsKey(readKey(sourceId, url))

    @Synchronized
    fun writeReadChapters(sourceId: String, url: String, ids: Set<String>) {
        val map = readMap()
        map[readKey(sourceId, url)] = ids.toMutableSet()
        persistReadMap(map)
    }

    @Synchronized
    fun markChaptersRead(sourceId: String, url: String, ids: Collection<String>, read: Boolean) {
        if (ids.isEmpty()) return
        val map = readMap()
        val set = map.getOrPut(readKey(sourceId, url)) { mutableSetOf() }
        if (read) set.addAll(ids) else set.removeAll(ids.toSet())
        persistReadMap(map)
    }

    private fun readMap(): MutableMap<String, MutableSet<String>> {
        readChaptersCache?.let { return it }
        val map = HashMap<String, MutableSet<String>>()
        val raw = sp.getString(KEY_READ_CHAPTERS, null)
        if (!raw.isNullOrBlank()) {
            try {
                val obj = JSONObject(raw)
                for (key in obj.keys()) {
                    val arr = obj.optJSONArray(key) ?: continue
                    val set = mutableSetOf<String>()
                    for (i in 0 until arr.length()) {
                        arr.optString(i).takeIf { it.isNotBlank() }?.let { set.add(it) }
                    }
                    map[key] = set
                }
            } catch (_: Exception) {
                quarantine(KEY_READ_CHAPTERS, raw)
            }
        }
        readChaptersCache = map
        return map
    }

    /** Blocks briefly until queued snapshot writes have landed in prefs. */
    private fun drainStoreWrites() {
        try {
            storeWriteExecutor.submit { }.get(5, java.util.concurrent.TimeUnit.SECONDS)
        } catch (_: Throwable) {
            // Best effort: fall back to whatever prefs currently holds.
        }
    }

    @Synchronized
    private fun persistReadMap(map: MutableMap<String, MutableSet<String>>) {
        // Keep the live map as the cache (callers keep mutating it under
        // @Synchronized), but hand the background writer a deep copy so
        // serialization there cannot race those mutations.
        readChaptersCache = map
        val snapshot: Map<String, Set<String>> =
            map.entries.associate { (key, ids) -> key to ids.toSet() }
        val gen = storeWriteGen
        storeWriteExecutor.execute {
            if (gen != storeWriteGen) return@execute
            val obj = JSONObject()
            for ((key, ids) in snapshot) {
                val arr = JSONArray()
                for (id in ids) arr.put(id)
                obj.put(key, arr)
            }
            sp.edit().putString(KEY_READ_CHAPTERS, obj.toString()).apply()
        }
    }

    fun bookmarkKey(sourceId: String, url: String, chapterId: String) =
        "$sourceId|$url|$chapterId"

    @Synchronized
    fun bookmarks(): Set<String> {
        bookmarksCache?.let { return it }
        val raw = sp.getString(KEY_BOOKMARKS, null)
        val parsed = if (raw.isNullOrBlank()) {
            emptySet()
        } else {
            try {
                val array = JSONArray(raw)
                (0 until array.length()).mapNotNull { array.optString(it).takeIf { s -> s.isNotBlank() } }.toSet()
            } catch (_: Exception) {
                quarantine(KEY_BOOKMARKS, raw)
                emptySet()
            }
        }
        bookmarksCache = parsed
        return parsed
    }

    fun isBookmarked(sourceId: String, url: String, chapterId: String): Boolean =
        bookmarkKey(sourceId, url, chapterId) in bookmarks()

    fun hasBookmarks(sourceId: String, url: String): Boolean =
        bookmarks().any { it.startsWith("$sourceId|$url|") }

    /** Adds or removes a chapter bookmark; returns true when now bookmarked. */
    @Synchronized
    fun toggleBookmark(sourceId: String, url: String, chapterId: String): Boolean {
        val key = bookmarkKey(sourceId, url, chapterId)
        val set = bookmarks().toMutableSet()
        val added = set.add(key)
        if (!added) set.remove(key)
        val array = JSONArray()
        for (k in set) array.put(k)
        sp.edit().putString(KEY_BOOKMARKS, array.toString()).apply()
        bookmarksCache = set
        return added
    }

    @Synchronized
    fun readingLog(): Map<String, Int> {
        readingLogCache?.let { return it }
        val raw = sp.getString(KEY_READING_LOG, null)
        val parsed = if (raw.isNullOrBlank()) {
            emptyMap()
        } else {
            try {
                val obj = JSONObject(raw)
                val map = HashMap<String, Int>()
                for (key in obj.keys()) map[key] = obj.optInt(key, 0)
                map
            } catch (_: Exception) {
                quarantine(KEY_READING_LOG, raw)
                emptyMap()
            }
        }
        readingLogCache = parsed
        return parsed
    }

    @Synchronized
    fun logPagesRead(pages: Int) {
        if (pages <= 0) return
        val today = dayKey(System.currentTimeMillis())
        val log = readingLog().toMutableMap()
        log[today] = (log[today] ?: 0) + pages
        val trimmed = if (log.size > 400) {
            log.entries.sortedBy { it.key }.takeLast(400).associate { it.key to it.value }
        } else {
            log
        }
        // Cache only here; serialization + the prefs write are debounced
        // like history and run on App.bg (see flushReadingLog).
        readingLogCache = trimmed
        if (!readingLogDirty) {
            readingLogDirty = true
            readingLogPendingSince = System.currentTimeMillis()
            historyHandler.postDelayed(readingLogFlushRunnable, 1500L)
        } else {
            val remaining = 5000L - (System.currentTimeMillis() - readingLogPendingSince)
            historyHandler.removeCallbacks(readingLogFlushRunnable)
            historyHandler.postDelayed(readingLogFlushRunnable, remaining.coerceIn(0L, 1500L))
        }
    }

    @Synchronized
    private fun flushReadingLog() {
        historyHandler.removeCallbacks(readingLogFlushRunnable)
        if (!readingLogDirty) return
        readingLogDirty = false
        val snapshot: Map<String, Int> = HashMap(readingLog())
        val gen = storeWriteGen
        storeWriteExecutor.execute {
            if (gen != storeWriteGen) return@execute
            val obj = JSONObject()
            for ((day, count) in snapshot) obj.put(day, count)
            sp.edit().putString(KEY_READING_LOG, obj.toString()).apply()
        }
    }

    fun pagesToday(): Int = readingLog()[dayKey(System.currentTimeMillis())] ?: 0

    /** Consecutive days with reading, counting back from today (or yesterday). */
    fun streak(): Int {
        val log = readingLog()
        if (log.isEmpty()) return 0
        val cal = java.util.Calendar.getInstance()
        if (log[dayKey(cal.timeInMillis)] == null) cal.add(java.util.Calendar.DAY_OF_YEAR, -1)
        var count = 0
        while (log[dayKey(cal.timeInMillis)] != null) {
            count++
            cal.add(java.util.Calendar.DAY_OF_YEAR, -1)
        }
        return count
    }

    private fun dayKey(millis: Long): String =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(millis))

    /** Snapshot of favorites, history, bookmarks and reading log for backup. */
    fun exportJson(): String {
        flushHistory()
        drainStoreWrites()
        val root = JSONObject()
        root.put("version", 1)
        root.put("favorites", rawArray(KEY_FAVORITES))
        root.put("history", rawArray(KEY_HISTORY))
        root.put("bookmarks", rawArray(KEY_BOOKMARKS))
        root.put("readingLog", rawObject(KEY_READING_LOG))
        root.put("readChapters", rawObject(KEY_READ_CHAPTERS))
        return root.toString(2)
    }

    /** Replaces local stores from a backup; returns favorite count, or -1 on failure. */
    @Synchronized
    fun importJson(text: String): Int {
        return try {
            if (text.length > 10 * 1024 * 1024) return -1
            val root = JSONObject(text)
            if (root.has("version") && root.optInt("version", Int.MIN_VALUE) != 1) return -1
            // Validate all sections before touching prefs.
            val favoritesArray = root.getJSONArray("favorites")
            val historyArray = root.getJSONArray("history")
            val bookmarksArray = root.getJSONArray("bookmarks")
            val readingLogObject = root.getJSONObject("readingLog")
            val readChaptersObject = root.getJSONObject("readChapters")
            val favoriteCount = (0 until favoritesArray.length()).count {
                mangaFrom(favoritesArray.optJSONObject(it)) != null
            }
            flushHistory()
            drainStoreWrites()
            val backup = JSONObject()
            backup.put(KEY_FAVORITES, sp.getString(KEY_FAVORITES, null) ?: "[]")
            backup.put(KEY_HISTORY, sp.getString(KEY_HISTORY, null) ?: "[]")
            backup.put(KEY_BOOKMARKS, sp.getString(KEY_BOOKMARKS, null) ?: "[]")
            backup.put(KEY_READING_LOG, sp.getString(KEY_READING_LOG, null) ?: "{}")
            backup.put(KEY_READ_CHAPTERS, sp.getString(KEY_READ_CHAPTERS, null) ?: "{}")
            storeWriteGen++
            val edit = sp.edit()
            edit.putString("pre_import_backup", backup.toString())
            edit.putString(KEY_FAVORITES, favoritesArray.toString())
            edit.putString(KEY_HISTORY, historyArray.toString())
            edit.putString(KEY_BOOKMARKS, bookmarksArray.toString())
            edit.putString(KEY_READING_LOG, readingLogObject.toString())
            edit.putString(KEY_READ_CHAPTERS, readChaptersObject.toString())
            if (!edit.commit()) return -1
            historyHandler.removeCallbacks(historyFlushRunnable)
            historyFlushPending = false
            historyHandler.removeCallbacks(readingLogFlushRunnable)
            readingLogDirty = false
            favoritesCache = null
            historyCache = null
            bookmarksCache = null
            readingLogCache = null
            readChaptersCache = null
            favoriteCount
        } catch (_: Exception) {
            -1
        }
    }

    private fun rawArray(key: String): JSONArray =
        try {
            JSONArray(sp.getString(key, "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }

    private fun rawObject(key: String): JSONObject =
        try {
            JSONObject(sp.getString(key, "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }

    private fun readMangas(raw: String?): List<StoredManga> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i -> mangaFrom(array.optJSONObject(i)) }
        } catch (_: Exception) {
            quarantine(KEY_FAVORITES, raw)
            emptyList()
        }
    }

    @Synchronized
    private fun writeMangas(key: String, list: List<StoredManga>) {
        val array = JSONArray()
        for (m in list) array.put(mangaTo(m))
        sp.edit().putString(key, array.toString()).apply()
        if (key == KEY_FAVORITES) favoritesCache = list
    }

    @Synchronized
    private fun writeHistory(list: List<HistoryEntry>) {
        val array = JSONArray()
        for (h in list) {
            array.put(
                JSONObject().apply {
                    put("m", mangaTo(h.manga))
                    put("ci", h.chapterId)
                    put("cu", h.chapterUrl)
                    put("ct", h.chapterTitle)
                    put("p", h.page)
                    put("n", h.total)
                    put("t", h.updatedAt)
                }
            )
        }
        sp.edit().putString(KEY_HISTORY, array.toString()).apply()
        historyCache = list
        historyFlushPending = false
    }

    private fun mangaTo(m: StoredManga) = JSONObject().apply {
        put("t", m.title)
        put("u", m.url)
        put("c", m.coverUrl)
        put("s", m.sourceId)
        put("a", m.author)
        put("d", m.description)
        put("da", m.dateAdded)
        put("lu", m.lastUpdated)
        put("cc", m.chapterCount)
        put("rc", m.readCount)
        put("st", m.state)
        put("cat", m.category)
    }

    private fun mangaFrom(o: JSONObject?): StoredManga? {
        if (o == null) return null
        val url = o.optString("u")
        if (url.isBlank()) return null
        return StoredManga(
            title = o.optString("t"),
            url = url,
            coverUrl = o.optString("c"),
            sourceId = o.optString("s", Prefs.DEFAULT_SOURCE),
            author = o.optString("a"),
            description = o.optString("d"),
            dateAdded = o.optLong("da", 0L),
            lastUpdated = o.optLong("lu", 0L),
            chapterCount = o.optInt("cc", 0),
            readCount = o.optInt("rc", 0),
            state = o.optString("st"),
            category = o.optString("cat")
        )
    }

    private companion object {
        const val KEY_FAVORITES = "favorites"
        const val KEY_HISTORY = "history"
        const val KEY_BOOKMARKS = "bookmarks"
        const val KEY_READING_LOG = "reading_log"
        const val KEY_READ_CHAPTERS = "read_chapters"
    }
}
