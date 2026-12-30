package eu.kanade.tachiyomi.source.online

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import uy.kohesive.injekt.injectLazy
import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest

/**
 * A simple implementation for sources from a website.
 *
 * Mihon source-api 1.6 member shapes (mihonapp/mihon v0.20.4), with ONE
 * structural deviation forced by the absent RxJava classpath:
 *
 * Upstream, `HttpSource` overrides the Rx `fetchPopularManga(page):
 * Observable<...>` (etc.) methods by executing `popularMangaRequest(page)`
 * and mapping the response through `popularMangaParse(response)`, and
 * `CatalogueSource` bridges those Observables into the suspend API.
 * RxJava cannot be referenced here, so instead this class overrides the
 * SUSPEND methods directly with the same body shape:
 * execute the `*Request` helper, then run the `*Parse` helper.
 *
 * Consequences:
 *  - 1.6 extensions overriding the suspend methods (the current style)
 *    are unaffected — they override these too.
 *  - Extensions overriding only the `*Request`/`*Parse` helpers (including
 *    every [ParsedHttpSource]) keep working through these defaults.
 *  - The helpers themselves still default to throwing
 *    [UnsupportedOperationException], exactly like upstream.
 *  - Any extension compiled against the Rx `fetch*` methods will not link;
 *    v1 rejects those (libVersion 1.4) at load time.
 *
 * [network] is resolved lazily via Injekt, so the host must register a
 * [NetworkHelper] before a source's network is first touched (not merely
 * before instantiation).
 */
abstract class HttpSource : CatalogueSource {

    /**
     * Network service.
     */
    protected val network: NetworkHelper by injectLazy()

    /**
     * Base url of the website without the trailing slash, like: http://mysite.com
     */
    abstract val baseUrl: String

    /**
     * Returns the base (home) URL of the website as a string.
     * Defaults to [baseUrl].
     */
    open fun getHomeUrl(): String = baseUrl

    /**
     * Version id used to generate the source id.
     */
    open val versionId: Int = 1

    /**
     * ID of the source. By default it uses a generated id using the first
     * 16 characters (64 bits) of the MD5 of the string
     * `"${name.lowercase()}/$lang/$versionId"`, sign bit cleared.
     */
    override val id: Long by lazy { generateId(name, lang, versionId) }

    /**
     * Headers used for requests.
     */
    val headers: Headers by lazy { headersBuilder().build() }

    /**
     * Default network client for doing requests.
     */
    open val client: OkHttpClient get() = network.client

    /**
     * Generates a unique ID for the source based on [name], [lang], [versionId].
     * @since extensions-lib 1.5
     */
    @Suppress("MemberVisibilityCanBePrivate")
    protected fun generateId(name: String, lang: String, versionId: Int): Long {
        val key = "${name.lowercase()}/$lang/$versionId"
        val bytes = MessageDigest.getInstance("MD5").digest(key.toByteArray())
        return (0..7).map { bytes[it].toLong() and 0xff shl 8 * (7 - it) }.reduce(Long::or) and Long.MAX_VALUE
    }

    /**
     * Headers builder for requests. Implementations can override this method for custom headers.
     */
    protected open fun headersBuilder(): Headers.Builder = Headers.Builder().apply {
        add("User-Agent", network.defaultUserAgentProvider())
    }

    /**
     * Visible name of the source.
     */
    override fun toString(): String = "$name (${lang.uppercase()})"

    // ------------------------------------------------------------------
    // Suspend API defaults (see class KDoc for the Rx deviation).
    // ------------------------------------------------------------------

    @Suppress("DEPRECATION")
    override suspend fun getPopularManga(page: Int): MangasPage {
        return popularMangaParse(client.newCall(popularMangaRequest(page)).awaitSuccess())
    }

    @Suppress("DEPRECATION")
    override suspend fun getLatestUpdates(page: Int): MangasPage {
        return latestUpdatesParse(client.newCall(latestUpdatesRequest(page)).awaitSuccess())
    }

    @Suppress("DEPRECATION")
    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage {
        return searchMangaParse(client.newCall(searchMangaRequest(page, query, filters)).awaitSuccess())
    }

    @Suppress("DEPRECATION")
    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate = supervisorScope {
        val asyncManga = if (fetchDetails) {
            async {
                mangaDetailsParse(client.newCall(mangaDetailsRequest(manga)).awaitSuccess())
                    .apply { initialized = true }
            }
        } else {
            null
        }
        val asyncChapters = if (fetchChapters) {
            async {
                chapterListParse(client.newCall(chapterListRequest(manga)).awaitSuccess())
            }
        } else {
            null
        }
        SMangaUpdate(asyncManga?.await() ?: manga, asyncChapters?.await() ?: chapters)
    }

    @Suppress("DEPRECATION")
    override suspend fun getPageList(chapter: SChapter): List<Page> {
        return pageListParse(client.newCall(pageListRequest(chapter)).awaitSuccess())
    }

    // ------------------------------------------------------------------
    // Request/parse helpers (upstream: protected open, throw by default).
    // ------------------------------------------------------------------

    @Deprecated(
        message = "The helper functions are inherently limiting and hides the underlying implementation. " +
            "Source developers should make their own implementation according to their needs.",
    )
    protected open fun popularMangaRequest(page: Int): Request = throw UnsupportedOperationException()

    @Deprecated(
        message = "The helper functions are inherently limiting and hides the underlying implementation. " +
            "Source developers should make their own implementation according to their needs.",
    )
    protected open fun popularMangaParse(response: Response): MangasPage = throw UnsupportedOperationException()

    @Deprecated(
        message = "The helper functions are inherently limiting and hides the underlying implementation. " +
            "Source developers should make their own implementation according to their needs.",
    )
    protected open fun searchMangaRequest(
        page: Int,
        query: String,
        filters: FilterList,
    ): Request = throw UnsupportedOperationException()

    @Deprecated(
        message = "The helper functions are inherently limiting and hides the underlying implementation. " +
            "Source developers should make their own implementation according to their needs.",
    )
    protected open fun searchMangaParse(response: Response): MangasPage = throw UnsupportedOperationException()

    @Deprecated(
        message = "The helper functions are inherently limiting and hides the underlying implementation. " +
            "Source developers should make their own implementation according to their needs.",
    )
    protected open fun latestUpdatesRequest(page: Int): Request = throw UnsupportedOperationException()

    @Deprecated(
        message = "The helper functions are inherently limiting and hides the underlying implementation. " +
            "Source developers should make their own implementation according to their needs.",
    )
    protected open fun latestUpdatesParse(response: Response): MangasPage = throw UnsupportedOperationException()

    /**
     * Returns the request for the details of a manga. Override only if it's
     * needed to change the url, send different headers or request method like POST.
     * @param manga the manga to be updated.
     */
    @Deprecated(
        message = "The helper functions are inherently limiting and hides the underlying implementation. " +
            "Source developers should make their own implementation according to their needs.",
    )
    open fun mangaDetailsRequest(manga: SManga): Request {
        return GET(baseUrl + manga.url, headers)
    }

    @Deprecated(
        message = "The helper functions are inherently limiting and hides the underlying implementation. " +
            "Source developers should make their own implementation according to their needs.",
    )
    protected open fun mangaDetailsParse(response: Response): SManga = throw UnsupportedOperationException()

    @Deprecated(
        message = "The helper functions are inherently limiting and hides the underlying implementation. " +
            "Source developers should make their own implementation according to their needs.",
    )
    protected open fun chapterListRequest(manga: SManga): Request {
        return GET(baseUrl + manga.url, headers)
    }

    @Deprecated(
        message = "The helper functions are inherently limiting and hides the underlying implementation. " +
            "Source developers should make their own implementation according to their needs.",
    )
    protected open fun chapterListParse(response: Response): List<SChapter> = throw UnsupportedOperationException()

    @Deprecated(
        message = "The helper functions are inherently limiting and hides the underlying implementation. " +
            "Source developers should make their own implementation according to their needs.",
    )
    protected open fun pageListRequest(chapter: SChapter): Request {
        return GET(baseUrl + chapter.url, headers)
    }

    @Deprecated(
        message = "The helper functions are inherently limiting and hides the underlying implementation. " +
            "Source developers should make their own implementation according to their needs.",
    )
    protected open fun pageListParse(response: Response): List<Page> = throw UnsupportedOperationException()

    /**
     * Returns the image url for the provided [page]. The function is only
     * called if [Page.imageUrl] is null.
     * @since tachiyomix 1.6
     */
    @Suppress("DEPRECATION")
    open suspend fun getImageUrl(page: Page): String {
        return imageUrlParse(client.newCall(imageUrlRequest(page)).awaitSuccess())
    }

    @Deprecated(
        message = "The helper functions are inherently limiting and hides the underlying implementation. " +
            "Source developers should make their own implementation according to their needs.",
    )
    protected open fun imageUrlRequest(page: Page): Request {
        return GET(page.url, headers)
    }

    @Deprecated(
        message = "The helper functions are inherently limiting and hides the underlying implementation. " +
            "Source developers should make their own implementation according to their needs.",
    )
    protected open fun imageUrlParse(response: Response): String = throw UnsupportedOperationException()

    /**
     * DEVIATION: upstream routes through a cacheless progress call that
     * honours [existingSize] as a Range offset; here it is a plain call.
     */
    @Suppress("UNUSED_PARAMETER", "DEPRECATION")
    suspend fun getImage(page: Page, existingSize: Long = 0L): Response {
        return client.newCall(imageRequest(page)).awaitSuccess()
    }

    /**
     * Returns the request for getting the source image.
     */
    open fun imageRequest(page: Page): Request {
        return GET(page.imageUrl!!, headers)
    }

    /**
     * Assigns the url of the chapter without the scheme and domain.
     */
    @Suppress("Unused")
    fun SChapter.setUrlWithoutDomain(url: String) {
        this.url = getUrlWithoutDomain(url)
    }

    /**
     * Assigns the url of the manga without the scheme and domain.
     */
    @Suppress("Unused")
    fun SManga.setUrlWithoutDomain(url: String) {
        this.url = getUrlWithoutDomain(url)
    }

    /**
     * Returns the url of the given string without the scheme and domain.
     */
    private fun getUrlWithoutDomain(orig: String): String {
        return try {
            val uri = URI(orig.replace(" ", "%20"))
            var out = uri.path
            if (uri.query != null) {
                out += "?" + uri.query
            }
            if (uri.fragment != null) {
                out += "#" + uri.fragment
            }
            out
        } catch (_: URISyntaxException) {
            orig
        }
    }

    /**
     * Returns the url of the provided manga
     * @since extensions-lib 1.4
     */
    @Suppress("DEPRECATION")
    open fun getMangaUrl(manga: SManga): String {
        return mangaDetailsRequest(manga).url.toString()
    }

    /**
     * Returns the url of the provided chapter
     * @since extensions-lib 1.4
     */
    @Suppress("DEPRECATION")
    open fun getChapterUrl(chapter: SChapter): String {
        return pageListRequest(chapter).url.toString()
    }

    /**
     * Called before inserting a new chapter into database.
     * @deprecated All modifications should be done when constructing the chapter
     */
    @Deprecated("All modifications should be done when constructing the chapter")
    open fun prepareNewChapter(chapter: SChapter, manga: SManga) {}
}
