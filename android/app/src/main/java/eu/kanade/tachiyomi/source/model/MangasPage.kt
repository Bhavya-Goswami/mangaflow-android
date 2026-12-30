package eu.kanade.tachiyomi.source.model

/**
 * Mihon source-api 1.6 shape: a regular class (not a data class) whose list
 * property is named `mangas` (plural). The deprecated component/copy helpers
 * are kept so destructuring / copy() call sites in compiled 1.6 extensions
 * still link.
 */
@Suppress("DEPRECATION")
class MangasPage(val mangas: List<SManga>, val hasNextPage: Boolean) {

    @Deprecated("MangasPage is now a regular class")
    operator fun component1(): List<SManga> = mangas

    @Deprecated("MangasPage is now a regular class")
    operator fun component2(): Boolean = hasNextPage

    @Deprecated("MangasPage is now a regular class")
    fun copy(
        mangas: List<SManga> = this.mangas,
        hasNextPage: Boolean = this.hasNextPage,
    ): MangasPage = MangasPage(
        mangas = mangas,
        hasNextPage = hasNextPage,
    )
}
