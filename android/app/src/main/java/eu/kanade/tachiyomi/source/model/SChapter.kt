@file:Suppress("PropertyName")

package eu.kanade.tachiyomi.source.model

import kotlinx.serialization.json.JsonObject
import java.io.Serializable

/**
 * Mihon source-api 1.6 shape (mihonapp/mihon v0.20.4). Note there is no
 * `source_order` field here (that is an app database model, not source-api).
 */
interface SChapter : Serializable {

    var url: String

    var name: String

    var chapter_number: Float

    var scanlator: String?

    var date_upload: Long

    /**
     * Extra metadata associated with the chapter.
     * @since tachiyomix 1.6
     */
    var memo: JsonObject

    var thumbnail: Thumbnail?

    var hasMusic: Boolean

    var scanlators: List<String>?

    data class Thumbnail(val url: String, val aspectRatio: Double)

    fun copyFrom(other: SChapter) {
        name = other.name
        url = other.url
        date_upload = other.date_upload
        chapter_number = other.chapter_number
        scanlator = other.scanlator
        memo = other.memo
        thumbnail = other.thumbnail
        hasMusic = other.hasMusic
        scanlators = other.scanlators
    }

    companion object {
        fun create(): SChapter {
            return SChapterImpl()
        }
    }
}
