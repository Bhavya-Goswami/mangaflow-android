@file:Suppress("PropertyName")

package eu.kanade.tachiyomi.source.model

import kotlinx.serialization.json.JsonObject

class SChapterImpl : SChapter {

    override var url: String = ""

    override var name: String = ""

    override var chapter_number: Float = -1f

    override var scanlator: String? = null

    override var date_upload: Long = 0

    override var memo: JsonObject = JsonObject(emptyMap())

    override var thumbnail: SChapter.Thumbnail? = null

    override var hasMusic: Boolean = false

    override var scanlators: List<String>? = null

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SChapter) return false
        return url == other.url && name == other.name
    }

    override fun hashCode(): Int {
        var result = url.hashCode()
        result = 31 * result + name.hashCode()
        return result
    }
}
