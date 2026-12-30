@file:Suppress("PropertyName")

package eu.kanade.tachiyomi.source.model

import kotlinx.serialization.json.JsonObject

/**
 * Host implementation returned by [SManga.create]. Upstream defaults
 * url/title to uninitialized lateinit; "" defaults here avoid crashes when
 * the host reads an untouched field. Equality is url+title (host
 * convenience for de-duplication; upstream source-api impl used identity).
 */
class SMangaImpl : SManga {

    override var url: String = ""

    override var title: String = ""

    override var thumbnail_url: String? = null

    override var artist: String? = null

    override var author: String? = null

    override var status: Int = SManga.UNKNOWN

    override var description: String? = null

    override var genre: String? = null

    override var update_strategy: UpdateStrategy = UpdateStrategy.ALWAYS_UPDATE

    override var initialized: Boolean = false

    override var memo: JsonObject = JsonObject(emptyMap())

    override var banner: String? = null

    override var contentRating: SManga.ContentRating? = null

    override var readingMode: SManga.ReadingMode = SManga.ReadingMode.DEFAULT

    override var genres: List<String>? = null

    override var trackers: Map<String, String>? = null

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SManga) return false
        return url == other.url && title == other.title
    }

    override fun hashCode(): Int {
        var result = url.hashCode()
        result = 31 * result + title.hashCode()
        return result
    }
}
