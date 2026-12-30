package com.mangaflow.app

import com.nyora.hasan72341.shared.extension.KotatsuParserExtensionService
import com.nyora.hasan72341.shared.extension.MangaDetails
import com.nyora.hasan72341.shared.extension.MangaSearchPage
import com.nyora.hasan72341.shared.model.MangaChapter
import com.nyora.hasan72341.shared.model.MangaPage
import com.nyora.hasan72341.shared.model.MangaSource
import com.nyora.hasan72341.shared.net.HelperNetworkConfig
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.Collections
import java.util.concurrent.Semaphore

/**
 * On-device access to the bundled kotatsu-parsers engine (960 sources).
 * Suspend calls are wrapped in [runBlocking] and MUST only run off the main
 * thread (see [App.run] / [App.download]).
 */
object Engine {

    val catalog: List<MangaSource> by lazy {
        // nativeParserCatalog() is Kotlin-internal in the bundled engine, so call
        // the (public on the JVM) top-level function reflectively.
        val holder = Class.forName("com.nyora.hasan72341.shared.extension.NativeParserCatalogKt")
        @Suppress("UNCHECKED_CAST")
        holder.getMethod("nativeParserCatalog").invoke(null) as List<MangaSource>
    }

    private val services = Collections.synchronizedMap(HashMap<String, KotatsuParserExtensionService>())

    private fun source(sourceId: String): MangaSource {
        return catalog.firstOrNull { it.id == sourceId }
            ?: catalog.firstOrNull { it.id == Prefs.DEFAULT_SOURCE }
            ?: catalog.first()
    }

    @Synchronized
    private fun service(source: MangaSource): KotatsuParserExtensionService {
        services[source.id]?.let { return it }
        return KotatsuParserExtensionService(source, HelperNetworkConfig()).also {
            services[source.id] = it
        }
    }

    fun sourceName(sourceId: String): String = source(sourceId).name

    /** True when [sourceId] really exists in the catalog (no silent fallback). */
    fun isKnown(sourceId: String): Boolean = catalog.any { it.id == sourceId }

    private val gate = Semaphore(2, true)
    private val domainLast = HashMap<String, Long>()

    private const val TIMEOUT_MS = 60_000L

    /**
     * Network calls fail fast on unknown ids instead of silently querying
     * the default source and attributing its results to the requested id.
     * Display lookups ([sourceName]) keep the forgiving fallback.
     */
    private fun requireSource(sourceId: String): MangaSource =
        catalog.firstOrNull { it.id == sourceId }
            ?: throw IllegalArgumentException("Unknown source: $sourceId")

    // Pinned multi-source search fires several requests at once; bursts trip
    // Cloudflare/rate limits on some hosts. Two at a time, >=300ms per source.
    // The start slot is reserved under the lock, but the wait happens outside
    // it so unrelated sources are not serialized behind another source's sleep.
    private fun <T> throttled(sourceId: String, op: String, block: () -> T): T {
        // Reserve the per-domain start slot first so the throttle sleep
        // never holds a global permit.
        val waitMs = synchronized(domainLast) {
            val domain = sourceId.substringAfter(':')
            val now = System.currentTimeMillis()
            val startAt = maxOf(now, (domainLast[domain] ?: 0L) + 300L)
            domainLast[domain] = startAt
            startAt - now
        }
        if (waitMs > 0) Thread.sleep(waitMs)
        // Bounded wait: the 60s call timeout only starts once a permit is
        // held, so an unbounded acquire could park the pool forever.
        if (!gate.tryAcquire(70, java.util.concurrent.TimeUnit.SECONDS)) {
            throw IllegalStateException("Engine busy for $sourceId $op")
        }
        try {
            try {
                return block()
            } catch (t: Throwable) {
                Diagnostics.e(
                    "Engine",
                    "$sourceId $op failed: ${t.javaClass.simpleName}: " +
                        "${t.message?.take(200).orEmpty()}",
                    t
                )
                throw t
            }
        } finally {
            gate.release()
        }
    }

    fun popular(sourceId: String, page: Int): MangaSearchPage {
        val source = requireSource(sourceId)
        return throttled(sourceId, "popular") {
            runBlocking { withTimeout(TIMEOUT_MS) { service(source).getPopular(page) } }
        }
    }

    fun search(sourceId: String, query: String, page: Int): MangaSearchPage {
        val source = requireSource(sourceId)
        return throttled(sourceId, "search") {
            runBlocking { withTimeout(TIMEOUT_MS) { service(source).search(query, page, emptyList()) } }
        }
    }

    fun details(sourceId: String, url: String): MangaDetails {
        val source = requireSource(sourceId)
        return throttled(sourceId, "details") {
            runBlocking { withTimeout(TIMEOUT_MS) { service(source).getDetails(url) } }
        }
    }

    fun pages(sourceId: String, chapter: MangaChapter): List<MangaPage> {
        val source = requireSource(sourceId)
        return throttled(sourceId, "pages") {
            runBlocking { withTimeout(TIMEOUT_MS) { service(source).getPageList(chapter) } }
        }
    }
}
