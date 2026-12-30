package com.mangaflow.app

import com.nyora.hasan72341.shared.model.Manga
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.roundToInt

data class SourceTitleCount(val sourceId: String, val titleCount: Int)

data class MigrationResult(
    val migrated: Int,
    val unmatched: Int,
    val failed: Int,
    val cancelled: Boolean,
    val downloadChapters: Int
)

/**
 * Transfers every library series from one source to another — used when a
 * source dies (e.g. Asura Scans). Each title is searched on the target
 * source and matched by normalized title (author conflicts rejected);
 * when the target details page loads, chapters are mapped by chapter
 * number so read marks, bookmarks, resume points and downloaded chapters
 * carry over. Titles with no plausible match stay untouched.
 *
 * [migrate] BLOCKS on network calls and must run off the main thread.
 */
object SourceMigrator {

    @Volatile
    private var cancelled = false

    fun cancel() {
        cancelled = true
    }

    /** Distinct series per source across favorites + history + downloads. */
    fun sourcesWithTitles(): List<SourceTitleCount> {
        val urlsBySource = LinkedHashMap<String, MutableSet<String>>()
        fun add(sourceId: String, url: String) {
            if (url.isBlank()) return
            urlsBySource.getOrPut(sourceId) { mutableSetOf() }.add(url)
        }
        for (m in App.library.favorites()) add(m.sourceId, m.url)
        for (h in App.library.history()) add(h.manga.sourceId, h.manga.url)
        for (d in App.downloads.list()) add(d.sourceId, d.mangaUrl)
        return urlsBySource.entries
            .map { SourceTitleCount(it.key, it.value.size) }
            .sortedByDescending { it.titleCount }
    }

    private fun seriesFor(sourceId: String): List<StoredManga> {
        val seen = LinkedHashMap<String, StoredManga>()
        for (m in App.library.favorites()) {
            if (m.sourceId == sourceId) seen[m.url] = m
        }
        for (h in App.library.history()) {
            val m = h.manga
            if (m.sourceId == sourceId) seen.putIfAbsent(m.url, m)
        }
        for (e in App.downloads.list()) {
            if (e.sourceId == sourceId) {
                seen.putIfAbsent(
                    e.mangaUrl,
                    StoredManga(e.mangaTitle, e.mangaUrl, e.coverUrl, sourceId)
                )
            }
        }
        return seen.values.toList()
    }

    fun migrate(
        oldSourceId: String,
        targetSourceId: String,
        onProgress: (done: Int, total: Int, title: String) -> Unit
    ): MigrationResult {
        cancelled = false
        val series = seriesFor(oldSourceId)
        // Engine silently falls back to the default source for unknown ids,
        // so never search through an unvalidated target.
        if (oldSourceId == targetSourceId || !Engine.isKnown(targetSourceId)) {
            return MigrationResult(0, 0, series.size, false, 0)
        }

        var migrated = 0
        var unmatched = 0
        var failed = 0
        var downloadChapters = 0
        var consecutiveFailures = 0

        for ((index, candidate) in series.withIndex()) {
            if (cancelled) {
                return MigrationResult(migrated, unmatched, failed, true, downloadChapters)
            }
            onProgress(index, series.size, candidate.title)

            val cachedInfo = App.details.get(oldSourceId, candidate.url)?.info
            val query = candidate.title.trim().ifBlank { cachedInfo?.title?.trim().orEmpty() }
            val oldAuthor = candidate.author.ifBlank { cachedInfo?.author.orEmpty() }
            if (query.isBlank()) {
                unmatched++
                continue
            }

            val entries = try {
                Engine.search(targetSourceId, query, 1).entries
            } catch (_: Throwable) {
                failed++
                consecutiveFailures++
                // Dead-target signature: stop instead of burning every title.
                if (consecutiveFailures >= 3) {
                    failed += (series.size - index - 1).coerceAtLeast(0)
                    return MigrationResult(migrated, unmatched, failed, false, downloadChapters)
                }
                continue
            }
            consecutiveFailures = 0

            val match = bestMatch(query, oldAuthor, entries)
            if (match == null) {
                unmatched++
                continue
            }

            val details = try {
                Engine.details(targetSourceId, match.url).toCached(targetSourceId)
            } catch (_: Throwable) {
                null
            }
            // Without a real chapter list there is no safe mapping: skip
            // the title so read marks/bookmarks survive on the old source.
            if (details == null || details.chapters.isEmpty()) {
                failed++
                continue
            }
            val info = details.info
            val replacement = StoredManga(
                title = info.title.ifBlank { candidate.title },
                url = info.url,
                coverUrl = info.coverUrl
                    .ifBlank { match.coverUrl }
                    .ifBlank { match.largeCoverUrl.orEmpty() }
                    .ifBlank { candidate.coverUrl },
                sourceId = targetSourceId,
                author = info.author,
                description = info.description,
                chapterCount = details.chapters.size,
                state = info.state
            )
            downloadChapters += transferSeries(
                oldSourceId, candidate.url, replacement,
                details.chapters, details
            )
            migrated++
        }

        onProgress(series.size, series.size, "")
        return MigrationResult(migrated, unmatched, failed, cancelled, downloadChapters)
    }

    /**
     * Applies one confirmed transfer: re-keys library + downloads from the
     * old series to [replacement], mapping chapters by number against
     * [newChapters]. Returns how many downloaded chapters moved. BLOCKS on
     * store IO — call off the main thread.
     */
    fun transferSeries(
        oldSourceId: String,
        oldUrl: String,
        replacement: StoredManga,
        newChapters: List<ChapterRef>,
        cacheDetails: CachedDetails?
    ): Int {
        if (newChapters.isEmpty()) return 0
        val chapterMap = buildChapterMap(oldSourceId, oldUrl, newChapters)
        App.queue.migrateSeries(
            oldSourceId, oldUrl,
            replacement.sourceId, replacement.url, replacement.title,
            chapterMap
        )
        App.library.migrateSeries(oldSourceId, oldUrl, replacement, chapterMap)
        val moved = App.downloads.migrateSeries(
            oldSourceId, oldUrl,
            replacement.sourceId, replacement.url,
            replacement.title, replacement.coverUrl,
            chapterMap
        )
        if (cacheDetails != null) App.details.put(cacheDetails)
        App.details.remove(oldSourceId, oldUrl)
        return moved
    }

    private fun buildChapterMap(
        oldSourceId: String,
        oldUrl: String,
        newChapters: List<ChapterRef>
    ): Map<String, ChapterRef> {
        if (newChapters.isEmpty()) return emptyMap()
        val byNumber = HashMap<Int, ChapterRef>()
        for (ref in newChapters) {
            val key = chapterNumberKey(ref) ?: continue
            byNumber.putIfAbsent(key, ref)
        }

        val titleHints = HashMap<String, String>()
        // The old source's cached chapter list is the most reliable
        // id -> number/title source; read sets store bare ids only.
        val cachedById = App.details.get(oldSourceId, oldUrl)?.chapters
            ?.associateBy { it.id }
            ?: emptyMap()
        for (h in App.library.history()) {
            if (h.manga.sourceId == oldSourceId && h.manga.url == oldUrl &&
                h.chapterTitle.isNotBlank()
            ) {
                titleHints[h.chapterId] = h.chapterTitle
            }
        }
        for (e in App.downloads.forSeries(oldSourceId, oldUrl)) {
            if (e.chapterTitle.isNotBlank()) titleHints.putIfAbsent(e.chapterId, e.chapterTitle)
        }
        for (ref in cachedById.values) {
            if (ref.title.isNotBlank()) titleHints.putIfAbsent(ref.id, ref.title)
        }

        val oldIds = LinkedHashSet<String>()
        oldIds.addAll(App.library.readChapters(oldSourceId, oldUrl))
        oldIds.addAll(titleHints.keys)
        oldIds.addAll(App.downloads.forSeries(oldSourceId, oldUrl).map { it.chapterId })
        val bookmarkPrefix = "$oldSourceId|$oldUrl|"
        for (mark in App.library.bookmarks()) {
            if (mark.startsWith(bookmarkPrefix)) {
                oldIds.add(mark.removePrefix(bookmarkPrefix))
            }
        }

        val map = HashMap<String, ChapterRef>()
        for (id in oldIds) {
            val cachedNumber = cachedById[id]?.let { ref ->
                if (ref.number > 0f) ref.number else parseChapterNumber(ref.title)
            }
            val number = cachedNumber
                ?: titleHints[id]?.let { parseChapterNumber(it) }
                ?: parseIdNumber(id)
                ?: continue
            byNumber[(number * 1000).roundToInt()]?.let { map[id] = it }
        }
        return map
    }

    private fun chapterNumberKey(ref: ChapterRef): Int? {
        val number = if (ref.number > 0f) ref.number else parseChapterNumber(ref.title) ?: return null
        return (number * 1000).roundToInt()
    }

    private val LABEL_RE = Regex("(?i)(?:ch(?:apter)?|ep(?:isode)?|#|no\\.?)\\s*(\\d+(?:\\.\\d+)?)")
    private val NUMBER_RE = Regex("\\d+(?:\\.\\d+)?")

    private fun parseChapterNumber(text: String): Float? {
        val labelled = LABEL_RE.find(text)?.groupValues?.getOrNull(1)
        val raw = labelled ?: NUMBER_RE.find(text.trim())?.value ?: return null
        return raw.toFloatOrNull()
    }

    private fun parseIdNumber(id: String): Float? {
        val labelled = LABEL_RE.find(id)?.groupValues?.getOrNull(1)
        val raw = labelled
            ?: NUMBER_RE.findAll(id).lastOrNull()?.value
            ?: return null
        return raw.toFloatOrNull()
    }

    private fun normalizeTitle(title: String): String {
        val decomposed = Normalizer.normalize(title.lowercase(), Normalizer.Form.NFKD)
        val sb = StringBuilder()
        var lastSpace = true
        for (c in decomposed) {
            when {
                c.isLetterOrDigit() -> {
                    sb.append(c)
                    lastSpace = false
                }
                !lastSpace -> {
                    sb.append(' ')
                    lastSpace = true
                }
            }
        }
        return sb.toString().trim()
    }

    private fun authorTokens(author: String): Set<String> =
        normalizeTitle(author).split(' ').filter { it.length >= 3 }.toSet()

    private fun authorConflict(oldAuthor: String, authors: List<String>): Boolean {
        val old = authorTokens(oldAuthor)
        val next = authorTokens(authors.joinToString(" "))
        if (old.isEmpty() || next.isEmpty()) return false
        return old.intersect(next).isEmpty()
    }

    private fun authorConfirmed(oldAuthor: String, authors: List<String>): Boolean {
        val old = authorTokens(oldAuthor)
        val next = authorTokens(authors.joinToString(" "))
        return old.isNotEmpty() && next.isNotEmpty() && old.intersect(next).isNotEmpty()
    }

    private fun bestMatch(query: String, oldAuthor: String, entries: List<Manga>): Manga? {
        if (entries.isEmpty()) return null
        val target = normalizeTitle(query)
        if (target.isBlank()) return null
        val normalized = entries.map { normalizeTitle(it.title) }

        // Exact title, rejected only on an author conflict (remakes/seasons).
        val exact = entries.indices.filter { normalized[it] == target }
        if (exact.isNotEmpty()) {
            val ok = exact.firstOrNull { !authorConflict(oldAuthor, entries[it].authors) }
            return ok?.let { entries[it] }
        }

        // Same words, different order/punctuation.
        val targetTokens = target.split(' ').filter { it.isNotEmpty() }.sorted()
        val tokenEqual = entries.indices.firstOrNull {
            normalized[it].split(' ').filter { s -> s.isNotEmpty() }.sorted() == targetTokens &&
                !authorConflict(oldAuthor, entries[it].authors)
        }
        if (tokenEqual != null) return entries[tokenEqual]

        // Containment/prefix only counts when the author confirms the match.
        var bestIdx = -1
        var bestScore = Int.MAX_VALUE
        for (i in entries.indices) {
            val n = normalized[i]
            if (n.isEmpty()) continue
            val containment = n.contains(target) || target.contains(n)
            val prefix = n.startsWith(target) || target.startsWith(n)
            if (!containment && !prefix) continue
            if (!authorConfirmed(oldAuthor, entries[i].authors)) continue
            val score = abs(n.length - target.length)
            if (score < bestScore) {
                bestScore = score
                bestIdx = i
            }
        }
        return if (bestIdx >= 0) entries[bestIdx] else null
    }
}
