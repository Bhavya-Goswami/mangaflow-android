package eu.kanade.tachiyomi.source.preference

/**
 * Minimal host stub so [eu.kanade.tachiyomi.source.ConfigurableSource]
 * compiles without AndroidX.
 *
 * KNOWN INCOMPATIBILITY (by design): upstream's parameter type is
 * `androidx.preference.PreferenceScreen`. A compiled extension overriding
 * `setupPreferenceScreen(androidx.preference.PreferenceScreen)` does NOT
 * override this method (different descriptor), and cannot link its
 * androidx preference calls in a no-AndroidX host. MangaFlow v1 therefore
 * does not support ConfigurableSource preference screens; the host must
 * not call `setupPreferenceScreen`. Extensions that merely read
 * preferences via `getSourcePreferences()` still work.
 */
open class PreferenceScreen
