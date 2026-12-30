package eu.kanade.tachiyomi.source

/**
 * A source that explicitly doesn't require traffic considerations.
 *
 * This typically applies for self-hosted sources. Marker interface only
 * (upstream does not extend [Source] — sources implement both).
 */
interface UnmeteredSource
