package eu.kanade.tachiyomi.source.model

/**
 * Mihon source-api 1.6 shape. The list property is named `list` (upstream
 * has no `filters` property) and the class also delegates [List].
 *
 * Deviations: upstream annotates `@Stable` (androidx.compose, unavailable
 * here) and overrides equals() to always return false; both are omitted —
 * data-class equality by [list] is used instead.
 */
data class FilterList(val list: List<Filter<*>>) : List<Filter<*>> by list {

    constructor(vararg fs: Filter<*>) : this(if (fs.isNotEmpty()) fs.asList() else emptyList())
}
