package com.mangaflow.app
import com.mangaflow.app.mihon.MihonAdapter
import com.mangaflow.app.mihon.MihonExtensionLoader

import android.widget.ImageView
import com.nyora.hasan72341.shared.model.Manga
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Finds and repairs cover art for titles that are already in the library,
 * history, downloads or the download queue.
 *
 * Parser-provided cover links are not always complete (some sources return a
 * blank field, a protocol-relative URL, or a URL that only works with the
 * manga page as Referer). Older versions also stored those blank links, which
 * is why only Library and Downloads looked broken while Browse was fine.
 * This resolver tries every cover it can discover locally, remembers the one
 * that actually decoded, and as a last resort re-scrapes the details page.
 */
object CoverResolver {

    private val hints = ConcurrentHashMap<String, String>()

    // Preferred-independent candidates per "$sourceId|$url" (see candidates()).
    private val candidatesMemo = ConcurrentHashMap<String, List<String>>()
    // A few repair scrapes in parallel: on a single thread, the first dead
    // source's slow details page delayed every other title's repair by
    // minutes while their covers sat blank.
    private val repairExecutor = Executors.newFixedThreadPool(3)
    private val attempted = Collections.synchronizedSet(HashSet<String>())

    private fun key(sourceId: String, mangaUrl: String) = "$sourceId|$mangaUrl"

    /**
     * Absolute, normalised cover URL. Parsers occasionally hand back a
     * root-relative or page-relative path; resolve it against the manga page
     * instead of discarding it and leaving the cover blank.
     */
    private fun resolveCoverUrl(raw: String?, base: String): String? {
        ImageLoader.normalizeUrl(raw)?.let { return it }
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        return try {
            val baseUrl = java.net.URL(base)
            if (baseUrl.protocol != "http" && baseUrl.protocol != "https") return null
            ImageLoader.normalizeUrl(java.net.URL(baseUrl, value).toString())
        } catch (_: Exception) {
            null
        }
    }

    /** Best URL for storing in a favorite/download task. May be empty. */
    fun bestCover(sourceId: String, mangaUrl: String, preferred: String? = null): String {
        val candidates = candidates(sourceId, mangaUrl, preferred)
        return candidates.firstOrNull() ?: ""
    }

    /**
     * All plausible cover URLs, best first, de-duplicated and normalised.
     *
     * The preferred-independent portion (hint, details, store hints) is
     * memoized per "$sourceId|$url", including an empty result; bestCover()
     * therefore benefits from the memo without caching its preferred-arg
     * result. The per-call [preferred] URL is merged in after the live hint
     * below, preserving the original ordering and avoiding stale-preferred
     * bugs. On a memo miss the details cover uses peek() (memory-map only):
     * disk-resolved covers are picked up later via the remember/repair paths,
     * which invalidate this memo, instead of parsing DetailsCache JSON per bind.
     */
    fun candidates(sourceId: String, mangaUrl: String, preferred: String? = null): List<String> {
        val key = key(sourceId, mangaUrl)
        val base = candidatesMemo[key] ?: run {
            val ordered = LinkedHashSet<String>()

            fun add(raw: String?) {
                resolveCoverUrl(raw, mangaUrl)?.let { ordered.add(it) }
            }

            add(hints[key])
            add(App.details.peek(sourceId, mangaUrl)?.info?.coverUrl)
            add(App.library.coverHint(sourceId, mangaUrl))
            add(App.downloads.coverHint(sourceId, mangaUrl))
            add(App.queue.coverHint(sourceId, mangaUrl))
            val computed = ordered.toList()
            if (candidatesMemo.size > 500) candidatesMemo.clear()
            candidatesMemo[key] = computed
            computed
        }
        if (preferred == null) return base
        val normalizedPreferred = resolveCoverUrl(preferred, mangaUrl) ?: return base
        val ordered = LinkedHashSet<String>()
        resolveCoverUrl(hints[key], mangaUrl)?.let { ordered.add(it) }
        ordered.add(normalizedPreferred)
        ordered.addAll(base)
        return ordered.toList()
    }

    /**
     * Referer for cover fetches: many CDNs hotlink-check against the exact
     * origin of the title page (verified live: wrong origin -> 403, exact
     * origin -> 200). Relative parser URLs (e.g. ComicK slugs) get none;
     * the no-Referer fallback in ImageLoader covers the rest.
     */
    fun refererHeaders(url: String): Map<String, String> {
        val parsed = try {
            java.net.URL(url)
        } catch (_: Exception) {
            return emptyMap()
        }
        if (parsed.protocol != "http" && parsed.protocol != "https") return emptyMap()
        val host = if (parsed.host.contains(':')) "[${parsed.host}]" else parsed.host
        val origin = "${parsed.protocol}://$host" +
            (if (parsed.port > 0) ":${parsed.port}" else "") + "/"
        return mapOf("Referer" to origin)
    }

    /** Loads a cover for a stored title, repairing it if no URL works. */
    fun load(
        sourceId: String,
        mangaUrl: String,
        title: String,
        preferred: String?,
        into: ImageView
    ) {
        val urls = candidates(sourceId, mangaUrl, preferred)
        if (urls.isEmpty()) {
            // Tag the view even before a load starts: without it, a repair
            // finishing after the view is recycled onto another title would
            // paint this title's cover into the wrong card.
            val token = Any()
            into.tag = token
            into.animate().cancel()
            into.alpha = 1f
            into.setImageDrawable(null)
            into.clearBlur()
            requestRepair(sourceId, mangaUrl) {
                reload(sourceId, mangaUrl, title, preferred, into, token)
            }
            return
        }

        var token: Any? = null
        token = ImageLoader.loadAny(
            candidates = urls,
            headers = refererHeaders(mangaUrl),
            into = into,
            onSuccess = { working ->
                remember(sourceId, mangaUrl, working)
            },
            onFailure = {
                requestRepair(sourceId, mangaUrl) {
                    reload(sourceId, mangaUrl, title, preferred, into, token)
                }
            }
        )
    }

    /** Browse cards can use the large cover as a fallback. */
    fun loadManga(sourceId: String, manga: Manga, into: ImageView) {
        val urls = buildList {
            resolveCoverUrl(manga.coverUrl, manga.url)?.let(::add)
            resolveCoverUrl(manga.largeCoverUrl, manga.url)?.let(::add)
            addAll(candidates(sourceId, manga.url, null))
        }.distinct()
        if (urls.isEmpty()) {
            // Invalidate any in-flight load for this (recycled) view first,
            // exactly like the empty branch in load().
            into.tag = Any()
            into.animate().cancel()
            into.alpha = 1f
            into.setImageDrawable(null)
            into.clearBlur()
            return
        }
        ImageLoader.loadAny(
            candidates = urls,
            headers = refererHeaders(manga.url),
            into = into,
            onSuccess = { working ->
                remember(sourceId, manga.url, working)
            }
        )
    }

    private fun reload(
        sourceId: String,
        mangaUrl: String,
        title: String,
        preferred: String?,
        into: ImageView,
        expectedToken: Any? = null
    ) {
        if (expectedToken != null && into.tag !== expectedToken) return
        load(sourceId, mangaUrl, title, preferred, into)
    }

    /**
     * Last-resort repair: re-read the details page on a small background
     * pool and persist whatever cover it returns. Each title is attempted
     * at most once per process, so a dead source cannot cause a retry storm.
     */
    fun requestRepair(sourceId: String, mangaUrl: String, onResolved: (String) -> Unit = {}) {
        if (mangaUrl.isBlank()) return
        val repairKey = key(sourceId, mangaUrl)
        if (!attempted.add(repairKey)) return
        repairExecutor.execute {
            try {
                val details = if (MihonAdapter.isMihonSource(sourceId)) {
                    if (MihonExtensionLoader.sourceById(sourceId) == null &&
                        MihonAdapter.enabled(App.instance)
                    ) {
                        runCatching { MihonExtensionLoader.loadAll(App.instance) }
                    }
                    MihonAdapter.details(sourceId, mangaUrl)
                } else {
                    Engine.details(sourceId, mangaUrl)
                }
                val manga = details.manga
                val cover = resolveCoverUrl(manga.coverUrl, mangaUrl)
                    ?: resolveCoverUrl(manga.largeCoverUrl, mangaUrl)
                if (cover != null) {
                    App.details.put(details.toCached(sourceId))
                    rememberNow(sourceId, mangaUrl, cover)
                    App.ui { onResolved(cover) }
                }
            } catch (_: Throwable) {
                // Offline or the source is gone: the placeholder stays.
            }
        }
    }

    private fun remember(sourceId: String, mangaUrl: String, coverUrl: String) {
        val cover = ImageLoader.normalizeUrl(coverUrl) ?: return
        val key = key(sourceId, mangaUrl)
        if (hints.put(key, cover) == cover) return
        candidatesMemo.remove(key)
        App.bg { rememberNow(sourceId, mangaUrl, cover) }
    }

    private fun rememberNow(sourceId: String, mangaUrl: String, coverUrl: String) {
        val cover = ImageLoader.normalizeUrl(coverUrl) ?: return
        val key = key(sourceId, mangaUrl)
        hints[key] = cover
        candidatesMemo.remove(key)
        try {
            if (!App.prefs.incognito) {
                App.library.updateCover(sourceId, mangaUrl, cover)
                App.downloads.updateSeriesCover(sourceId, mangaUrl, cover)
                App.details.updateCover(sourceId, mangaUrl, cover)
                App.queue.updateCover(sourceId, mangaUrl, cover)
            }
        } catch (_: Throwable) {
            // Persisting the hint is best effort.
        }
    }
}
