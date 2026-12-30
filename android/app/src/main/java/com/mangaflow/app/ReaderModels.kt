package com.mangaflow.app

import com.nyora.hasan72341.shared.extension.MangaDetails
import com.nyora.hasan72341.shared.model.Manga
import com.nyora.hasan72341.shared.model.MangaChapter
import java.io.File

/** A page that can come from a local download or the network. */
sealed class PageSource {
    data class Local(val file: File) : PageSource()
    data class Remote(val url: String, val headers: Map<String, String>) : PageSource()
}

/** Chapter metadata kept in the offline cache (no parser object needed). */
data class ChapterRef(
    val id: String,
    val url: String,
    val title: String,
    val number: Float = 0f,
    val volume: Int = 0,
    val scanlator: String = "",
    val uploadDate: Long = 0L,
    val index: Int = 0
) {
    fun toChapter(): MangaChapter = MangaChapter(
        id,
        title,
        number,
        volume,
        url,
        scanlator.ifBlank { null },
        uploadDate,
        null,
        emptyList(),
        index
    )
}

data class MangaInfo(
    val title: String,
    val url: String,
    val coverUrl: String,
    val sourceId: String,
    val author: String = "",
    val description: String = "",
    val state: String = "",
    val tags: String = "",
    val rating: Float = 0f
)

data class CachedDetails(
    val info: MangaInfo,
    val chapters: List<ChapterRef>
)

fun Manga.toInfo(sourceId: String): MangaInfo = MangaInfo(
    title = title,
    url = url,
    coverUrl = coverUrl,
    sourceId = sourceId,
    author = authors.joinToString(", "),
    description = description.orEmpty(),
    state = state.label(),
    tags = tags.take(8).joinToString(" · ") { it.title },
    rating = rating
)

fun MangaChapter.toRef(): ChapterRef = ChapterRef(
    id = id,
    url = url,
    title = title,
    number = number,
    volume = volume,
    scanlator = scanlator.orEmpty(),
    uploadDate = uploadDate,
    index = index
)

fun MangaDetails.toCached(sourceId: String): CachedDetails =
    CachedDetails(manga.toInfo(sourceId), chapters.map { it.toRef() })

private val CHAPTER_LABEL_RE = Regex("(?i)(?:ch(?:apter)?|ep(?:isode)?|#|no\\.?)\\s*(\\d+(?:\\.\\d+)?)")
private val CHAPTER_LEADING_RE = Regex("^\\s*(\\d+(?:\\.\\d+)?)\\b")

private fun chapterSortNumber(chapter: ChapterRef): Float {
    if (chapter.number > 0f) return chapter.number
    val match = CHAPTER_LABEL_RE.find(chapter.title) ?: CHAPTER_LEADING_RE.find(chapter.title)
    return match?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: Float.MAX_VALUE
}

/**
 * Reading order is always oldest -> newest, regardless of how a source lists
 * chapters. Details can show the reverse. Chapter numbers are used when the
 * source provides them; otherwise we parse from the title or fall back to
 * upload date / original index so local/offline lists stay in reading order.
 */
fun orderedChapters(chapters: List<ChapterRef>, newestFirst: Boolean): List<ChapterRef> {
    val ascending = chapters.sortedWith(
        compareBy<ChapterRef> { chapterSortNumber(it) }
            .thenBy { it.uploadDate.takeIf { date -> date > 0L } ?: Long.MAX_VALUE }
            .thenBy { it.index }
    )
    return if (newestFirst) ascending.asReversed() else ascending
}
