package com.mangaflow.app.mihon

import com.mangaflow.app.Diagnostics
import com.nyora.hasan72341.shared.extension.MangaDetails
import com.nyora.hasan72341.shared.extension.MangaSearchPage
import com.nyora.hasan72341.shared.model.Manga
import com.nyora.hasan72341.shared.model.MangaChapter
import com.nyora.hasan72341.shared.model.MangaPage
import com.nyora.hasan72341.shared.model.MangaSourceRef
import com.nyora.hasan72341.shared.model.MangaState
import com.nyora.hasan72341.shared.model.MangaTag
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Headers

/**
 * Adapter from loaded Mihon sources (see [MihonExtensionLoader]) to the
 * bundled jar models ([Manga]/[MangaChapter]/[MangaPage]) the rest of the
 * app consumes, mirroring `Engine`'s surface.
 *
 * Suspend calls are wrapped in [runBlocking] with a 60s timeout and MUST
 * only run off the main thread (see `Engine` / `App.run`).
 */
object MihonAdapter {

    private const val TIMEOUT_MS = 60_000L

    fun isMihonSource(sourceId: String): Boolean = sourceId.startsWith("mihon:")

    private inline fun <T> logged(op: String, sourceId: String, block: () -> T): T {
        try {
            return block()
        } catch (t: Throwable) {
            Diagnostics.e(
                "MihonAdapter",
                "$op $sourceId failed: ${t.javaClass.simpleName}: ${t.message?.take(240).orEmpty()}",
                t
            )
            throw t
        }
    }

    /** True only in the experimental mihon-flavor build (resValue gate). */
    fun enabled(context: android.content.Context): Boolean =
        context.resources.getBoolean(com.mangaflow.app.R.bool.mihon_enabled)

    fun popular(sourceId: String, page: Int): MangaSearchPage =
        logged("popular", sourceId) { popularInternal(sourceId, page) }

    private fun popularInternal(sourceId: String, page: Int): MangaSearchPage {
        // getPopularManga is declared on Source itself (CatalogueSource extends it).
        val source = requireSource(sourceId)
        val result = runBlocking { withTimeout(TIMEOUT_MS) { source.getPopularManga(page) } }
        return result.toSearchPage(sourceRef(source))
    }

    fun latest(sourceId: String, page: Int): MangaSearchPage =
        logged("latest", sourceId) { latestInternal(sourceId, page) }

    private fun latestInternal(sourceId: String, page: Int): MangaSearchPage {
        val source = requireCatalogue(sourceId)
        val result = runBlocking { withTimeout(TIMEOUT_MS) { source.getLatestUpdates(page) } }
        return result.toSearchPage(sourceRef(source))
    }

    fun search(sourceId: String, query: String, page: Int): MangaSearchPage =
        logged("search", sourceId) { searchInternal(sourceId, query, page) }

    private fun searchInternal(sourceId: String, query: String, page: Int): MangaSearchPage {
        val source = requireCatalogue(sourceId)
        val result = runBlocking {
            withTimeout(TIMEOUT_MS) {
                source.getSearchManga(query = query, page = page, filters = FilterList())
            }
        }
        return result.toSearchPage(sourceRef(source))
    }

    fun details(sourceId: String, url: String): MangaDetails =
        logged("details", sourceId) { detailsInternal(sourceId, url) }

    private fun detailsInternal(sourceId: String, url: String): MangaDetails {
        val source = requireCatalogue(sourceId)
        val smanga = SManga.create().apply { this.url = url }
        val update = runBlocking {
            withTimeout(TIMEOUT_MS) {
                source.getMangaUpdate(
                    manga = smanga,
                    chapters = emptyList(),
                    fetchDetails = true,
                    fetchChapters = true,
                )
            }
        }
        val chapters = update.chapters.map { it.toJarChapter() }
        return MangaDetails(
            manga = update.manga.toJarManga(sourceRef(source), chapters),
            chapters = chapters,
        )
    }

    fun pages(sourceId: String, chapter: MangaChapter): List<MangaPage> =
        logged("pages", sourceId) { pagesInternal(sourceId, chapter) }

    private fun pagesInternal(sourceId: String, chapter: MangaChapter): List<MangaPage> {
        val source = requireSource(sourceId)
        val schapter = SChapter.create().apply {
            url = chapter.url
            name = chapter.title
            date_upload = chapter.uploadDate
            chapter_number = chapter.number
            scanlator = chapter.scanlator.orEmpty()
        }
        val http = source as? HttpSource
        return runBlocking {
            withTimeout(TIMEOUT_MS) {
                val pages = source.getPageList(schapter)
                // Returned order is display order (Page.index is ignored upstream).
                pages.map { page ->
                    if (page.imageUrl == null && http != null) {
                        runCatching { page.imageUrl = http.getImageUrl(page) }
                    }
                    val request = http?.let {
                        runCatching { it.imageRequest(page) }.getOrNull()
                    }
                    MangaPage(
                        url = request?.url?.toString()
                            ?: page.imageUrl?.takeIf { it.isNotBlank() }
                            ?: page.url,
                        headers = request?.headers?.let { headersToMap(it) } ?: emptyMap(),
                    )
                }
            }
        }
    }

    private fun requireSource(sourceId: String): Source =
        MihonExtensionLoader.sourceById(sourceId)
            ?: throw IllegalArgumentException("Unknown Mihon source: $sourceId")

    private fun requireCatalogue(sourceId: String): CatalogueSource {
        val source = requireSource(sourceId)
        return source as? CatalogueSource
            ?: throw IllegalStateException("Mihon source is not a CatalogueSource: $sourceId")
    }

    private fun sourceRef(source: Source): MangaSourceRef =
        MangaSourceRef.Mihon(name = source.name, sourceId = source.id)

    private fun MangasPage.toSearchPage(ref: MangaSourceRef): MangaSearchPage =
        MangaSearchPage(
            entries = mangas.map { it.toJarManga(ref) },
            hasNextPage = hasNextPage,
        )

    private fun SManga.toJarManga(
        ref: MangaSourceRef,
        chapters: List<MangaChapter> = emptyList(),
    ): Manga {
        val url = this.url.orEmpty()
        val thumb = thumbnail_url.orEmpty()
        return Manga(
            // Jar Manga.id is required with no default; the url is the stable id.
            id = url,
            title = title.orEmpty(),
            url = url,
            publicUrl = url,
            coverUrl = thumb,
            largeCoverUrl = thumb,
            state = mapStatus(status),
            authors = listOfNotNull(author, artist)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct(),
            source = ref,
            description = description.orEmpty(),
            tags = (genres?.takeIf { it.isNotEmpty() }
                ?: genre.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() })
                .distinct()
                .map { MangaTag(key = it.lowercase(), title = it) },
            chapters = chapters,
        )
    }

    private fun SChapter.toJarChapter(): MangaChapter = MangaChapter(
        // Jar MangaChapter.id is required (no default); stable id = chapter url.
        id = url,
        title = name.orEmpty(),
        number = chapter_number,
        url = url,
        scanlator = scanlator.orEmpty().ifBlank { null },
        uploadDate = date_upload,
        index = 0,
    )

    // Raw SManga status ints (extensions-lib: UNKNOWN=0, ONGOING=1, COMPLETED=2,
    // LICENSED=3, PUBLISHING_FINISHED=4, CANCELLED=5, ON_HIATUS=6; Mihon adds
    // DROPPED=7, UPCOMING=8). Jar MangaState has no UNKNOWN, so 0/else -> null.
    private fun mapStatus(status: Int): MangaState? = when (status) {
        1 -> MangaState.ONGOING
        2 -> MangaState.FINISHED
        3 -> MangaState.RESTRICTED // LICENSED: jar has no licensed state.
        4 -> MangaState.FINISHED
        5 -> MangaState.ABANDONED
        6 -> MangaState.PAUSED
        7 -> MangaState.ABANDONED
        8 -> MangaState.UPCOMING
        else -> null
    }

    // Bundled okhttp3.Headers has no toMap(); names()/values() are the stable API.
    private fun headersToMap(headers: Headers): Map<String, String> =
        headers.names().associateWith { name -> headers.values(name).joinToString(", ") }
}
