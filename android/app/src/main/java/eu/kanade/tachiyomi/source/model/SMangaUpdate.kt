package eu.kanade.tachiyomi.source.model

import kotlinx.coroutines.runBlocking

/**
 * Mihon source-api shape: primary (SManga, List) constructor (descriptor
 * preserved for compiled extensions) plus the suspend-lambda secondary
 * constructor newer extensions invoke.
 */
@Suppress("UNUSED")
class SMangaUpdate(val manga: SManga, val chapters: List<SChapter>) {

    var related: List<SManga>? = null

    constructor(
        mangaUpdate: suspend () -> SManga,
        chaptersUpdate: suspend () -> List<SChapter>,
        relatedUpdate: suspend () -> List<SManga>,
    ) : this(runBlocking { mangaUpdate() }, runBlocking { chaptersUpdate() }) {
        related = runBlocking { relatedUpdate() }
    }
}
