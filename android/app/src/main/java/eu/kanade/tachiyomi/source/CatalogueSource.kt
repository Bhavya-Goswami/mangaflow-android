package eu.kanade.tachiyomi.source

/**
 * Mihon source-api 1.6 (mihonapp/mihon v0.20.4).
 *
 * DEVIATION: upstream `CatalogueSource` supplies default suspend
 * implementations that bridge the RxJava `fetch*` methods
 * (`getPopularManga = fetchPopularManga(page).awaitSingle()`, and a
 * combined `getMangaUpdate` built from `fetchMangaDetails` +
 * `fetchChapterList`). With RxJava absent those defaults cannot exist, so
 * the suspend methods stay abstract here (exactly as declared on [Source]).
 * Concrete help is provided one level down: [eu.kanade.tachiyomi.source.online.HttpSource]
 * implements the suspend methods on top of its non-Rx request/parse helpers,
 * which is the path both modern suspend extensions (they override the
 * suspend methods) and legacy ParsedHttpSource extensions (they override
 * the parse helpers) actually exercise.
 *
 * `getFilterList()` is NOT redeclared here: in 1.6 it lives on [Source]
 * with a default.
 */
interface CatalogueSource : Source {

    /**
     * An ISO 639-1 compliant language code (two letters in lower case).
     */
    override val lang: String
}
