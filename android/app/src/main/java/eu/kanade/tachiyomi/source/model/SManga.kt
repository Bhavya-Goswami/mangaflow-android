@file:Suppress("PropertyName")

package eu.kanade.tachiyomi.source.model

import kotlinx.serialization.json.JsonObject
import java.io.Serializable

/**
 * Mihon source-api 1.6 shape (verified against mihonapp/mihon v0.20.4
 * `source-api/.../model/SManga.kt`). This is an *interface*; extensions use
 * [create]. The 1.7 fields (genres/banner/language/trackers/...) are
 * deliberately absent: v1 hosts libVersion 1.6 extensions only.
 */
interface SManga : Serializable {

    var url: String

    var title: String

    var thumbnail_url: String?

    var artist: String?

    var author: String?

    var status: Int

    var description: String?

    var genre: String?

    var update_strategy: UpdateStrategy

    var initialized: Boolean

    /**
     * Extra metadata associated with the manga.
     * @since tachiyomix 1.6
     */
    var memo: JsonObject

    var banner: String?

    var contentRating: ContentRating?

    var readingMode: ReadingMode

    var genres: List<String>?

    var trackers: Map<String, String>?

    enum class ContentRating {
        SAFE,
        SUGGESTIVE,
        NSFW,
        UNKNOWN
    }

    enum class ReadingMode {
        DEFAULT,
        LEFT_TO_RIGHT,
        RIGHT_TO_LEFT,
        VERTICAL,
        WEBTOON
    }

    fun copy() = create().also {
        it.url = url
        it.title = title
        it.artist = artist
        it.author = author
        it.description = description
        it.genre = genre
        it.status = status
        it.thumbnail_url = thumbnail_url
        it.update_strategy = update_strategy
        it.initialized = initialized
        it.memo = memo
        it.banner = banner
        it.contentRating = contentRating
        it.readingMode = readingMode
        it.genres = genres
        it.trackers = trackers
    }

    /**
     * Host convenience (upstream app code calls this on impls): copy every
     * field from [other]. Extra default method; harmless to 1.6 extensions.
     */
    fun copyFrom(other: SManga) {
        url = other.url
        title = other.title
        thumbnail_url = other.thumbnail_url
        artist = other.artist
        author = other.author
        status = other.status
        description = other.description
        genre = other.genre
        update_strategy = other.update_strategy
        initialized = other.initialized
        memo = other.memo
        banner = other.banner
        contentRating = other.contentRating
        readingMode = other.readingMode
        genres = other.genres
        trackers = other.trackers
    }

    companion object {
        const val UNKNOWN = 0
        const val ONGOING = 1
        const val COMPLETED = 2
        const val LICENSED = 3
        const val PUBLISHING_FINISHED = 4
        const val CANCELLED = 5
        const val ON_HIATUS = 6

        fun create(): SManga {
            return SMangaImpl()
        }
    }
}
