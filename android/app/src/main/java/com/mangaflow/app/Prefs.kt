package com.mangaflow.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.json.JSONArray
import org.json.JSONObject

/** Recently observed load outcomes for one source; [failing] needs a streak, not one strike. */
data class SourceHealth(
    val consecutiveFailures: Int = 0,
    val lastSuccessAt: Long = 0L,
    val lastFailureAt: Long = 0L
) {
    val failing: Boolean
        get() = consecutiveFailures >= 3 && lastFailureAt > lastSuccessAt
}

class Prefs(context: Context) {

    private val appContext = context.applicationContext
    private val sp = context.getSharedPreferences("mangaflow", Context.MODE_PRIVATE)

    private var healthCache: Map<String, SourceHealth>? = null

    var sourceId: String
        get() = sp.getString("source_id", null) ?: DEFAULT_SOURCE
        set(value) {
            sp.edit().putString("source_id", value).apply()
        }

    /** RTL, LTR, VERTICAL or WEBTOON. */
    var readerMode: String
        get() = sp.getString("reader_mode", MODE_RTL) ?: MODE_RTL
        set(value) {
            sp.edit().putString("reader_mode", value).apply()
        }

    /** SCREEN or WIDTH. */
    var fitMode: String
        get() = sp.getString("reader_fit", FIT_SCREEN) ?: FIT_SCREEN
        set(value) {
            sp.edit().putString("reader_fit", value).apply()
        }

    /** BLACK, DARK or WHITE. */
    var readerBackground: String
        get() = sp.getString("reader_bg", BG_BLACK) ?: BG_BLACK
        set(value) {
            sp.edit().putString("reader_bg", value).apply()
        }

    var autoNextChapter: Boolean
        get() = sp.getBoolean("auto_next_chapter", true)
        set(value) {
            sp.edit().putBoolean("auto_next_chapter", value).apply()
        }

    /** Pinch/double-tap zoom in the reader. */
    var pinchZoom: Boolean
        get() = sp.getBoolean("pinch_zoom", true)
        set(value) {
            sp.edit().putBoolean("pinch_zoom", value).apply()
        }

    var nsfw: Boolean
        get() = sp.getBoolean("show_nsfw", false)
        set(value) {
            sp.edit().putBoolean("show_nsfw", value).apply()
        }

    /** When true, reading is not recorded in history. */
    var incognito: Boolean
        get() = sp.getBoolean("incognito", false)
        set(value) {
            sp.edit().putBoolean("incognito", value).apply()
        }

    /** ADAPTIVE (cover-tinted Details) or MONO (grayscale accents). */
    var themeMode: String
        get() = sp.getString("theme_mode", THEME_ADAPTIVE) ?: THEME_ADAPTIVE
        set(value) {
            sp.edit().putString("theme_mode", value).apply()
        }

    /** Library filter: ALL, UNREAD, DOWNLOADED, BOOKMARKED or COMPLETED. */
    var libraryFilter: String
        get() = sp.getString("library_filter", FILTER_ALL) ?: FILTER_ALL
        set(value) {
            sp.edit().putString("library_filter", value).apply()
        }

    /** Active library shelf; empty means all shelves. */
    var libraryCategory: String
        get() = sp.getString("library_category", "") ?: ""
        set(value) {
            sp.edit().putString("library_category", value).apply()
        }

    /** Dense list rows instead of the cover grid. */
    var libraryListView: Boolean
        get() = sp.getBoolean("library_list_view", false)
        set(value) {
            sp.edit().putBoolean("library_list_view", value).apply()
        }

    /** Library grid: RECENT (favorites order) or TITLE (A-Z). */
    var librarySort: String
        get() = sp.getString("library_sort", LIBRARY_RECENT) ?: LIBRARY_RECENT
        set(value) {
            sp.edit().putString("library_sort", value).apply()
        }

    /** Details chapter list: true = newest chapter first. */
    var chapterNewestFirst: Boolean
        get() = sp.getBoolean("chapter_newest_first", true)
        set(value) {
            sp.edit().putBoolean("chapter_newest_first", value).apply()
        }

    /** Sources searched together on Browse; empty = active source only. */
    var pinnedSources: List<String>
        get() {
            val raw = sp.getString("pinned_sources", null) ?: return emptyList()
            return try {
                val array = JSONArray(raw)
                (0 until array.length()).map { array.getString(it) }
            } catch (_: Exception) {
                emptyList()
            }
        }
        set(value) {
            val array = JSONArray()
            for (id in value) array.put(id)
            sp.edit().putString("pinned_sources", array.toString()).apply()
        }

    fun togglePinned(sourceId: String): Boolean {
        val list = pinnedSources.toMutableList()
        val added = !list.remove(sourceId)
        if (added) list.add(sourceId)
        pinnedSources = list
        return added
    }

    @Synchronized
    fun recordSourceSuccess(sourceId: String) {
        val health = readHealth().toMutableMap()
        val prev = health[sourceId]
        health[sourceId] = SourceHealth(0, System.currentTimeMillis(), prev?.lastFailureAt ?: 0L)
        writeHealth(health)
    }

    @Synchronized
    fun recordSourceFailure(sourceId: String) {
        val health = readHealth().toMutableMap()
        val prev = health[sourceId]
        health[sourceId] = SourceHealth(
            (prev?.consecutiveFailures ?: 0) + 1,
            prev?.lastSuccessAt ?: 0L,
            System.currentTimeMillis()
        )
        writeHealth(health)
    }

    @Synchronized
    fun sourceHealth(sourceId: String): SourceHealth = readHealth()[sourceId] ?: SourceHealth()

    fun isSourceFailing(sourceId: String): Boolean = sourceHealth(sourceId).failing

    private fun readHealth(): Map<String, SourceHealth> {
        healthCache?.let { return it }
        val raw = sp.getString("source_health", null) ?: return emptyMap()
        return try {
            val obj = JSONObject(raw)
            val map = HashMap<String, SourceHealth>()
            for (key in obj.keys()) {
                val arr = obj.optJSONArray(key) ?: continue
                map[key] = SourceHealth(arr.optInt(0), arr.optLong(1), arr.optLong(2))
            }
            healthCache = map
            map
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun writeHealth(health: Map<String, SourceHealth>) {
        val obj = JSONObject()
        for ((id, h) in health) {
            obj.put(
                id,
                JSONArray().put(h.consecutiveFailures).put(h.lastSuccessAt).put(h.lastFailureAt)
            )
        }
        sp.edit().putString("source_health", obj.toString()).apply()
        healthCache = health
    }

    /** Preferred replacement source recorded after a successful transfer. */
    @Synchronized
    fun setSourceRemap(fromSourceId: String, toSourceId: String) {
        if (fromSourceId.isBlank() || toSourceId.isBlank() || fromSourceId == toSourceId) return
        val obj = try {
            JSONObject(sp.getString("source_remaps", null) ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        obj.put(fromSourceId, toSourceId)
        sp.edit().putString("source_remaps", obj.toString()).apply()
    }

    fun sourceRemap(fromSourceId: String): String? {
        val raw = sp.getString("source_remaps", null) ?: return null
        return try {
            JSONObject(raw).optString(fromSourceId).ifBlank { null }
        } catch (_: Exception) {
            null
        }
    }

    /** Browse search scope: true = search every pinned source at once. */
    var globalSearch: Boolean
        get() = sp.getBoolean("global_search", true)
        set(value) {
            sp.edit().putBoolean("global_search", value).apply()
        }

    /** Daily page goal shown in the stats sheet. */
    var dailyGoal: Int
        get() = sp.getInt("daily_goal", 20)
        set(value) {
            sp.edit().putInt("daily_goal", value).apply()
        }

    /** Accent palette: VIOLET, MINT, SKY, ROSE or AMBER. */
    var accentPalette: String
        get() = sp.getString("accent_palette", ACCENT_VIOLET) ?: ACCENT_VIOLET
        set(value) {
            sp.edit().putString("accent_palette", value).apply()
        }

    /** Shortens or disables entrance/press animations. */
    var reduceMotion: Boolean
        get() = sp.getBoolean("reduce_motion", false)
        set(value) {
            sp.edit().putBoolean("reduce_motion", value).apply()
        }

    /** Show text labels under the bottom navigation icons. */
    var showNavLabels: Boolean
        get() = sp.getBoolean("nav_labels", false)
        set(value) {
            sp.edit().putBoolean("nav_labels", value).apply()
        }

    /** Library grid columns (2-5). */
    var libraryColumns: Int
        get() = sp.getInt("library_columns", 3).coerceIn(2, 5)
        set(value) {
            sp.edit().putInt("library_columns", value.coerceIn(2, 5)).apply()
        }

    /** Browse grid columns (2-5). */
    var browseColumns: Int
        get() = sp.getInt("browse_columns", 3).coerceIn(2, 5)
        set(value) {
            sp.edit().putInt("browse_columns", value.coerceIn(2, 5)).apply()
        }

    /** Cover art size: SMALL, MEDIUM or LARGE. */
    var coverSize: String
        get() = sp.getString("cover_size", COVER_MEDIUM) ?: COVER_MEDIUM
        set(value) {
            sp.edit().putString("cover_size", value).apply()
        }

    /** Show author names under covers. */
    var showAuthors: Boolean
        get() = sp.getBoolean("show_authors", true)
        set(value) {
            sp.edit().putBoolean("show_authors", value).apply()
        }

    /** Show the reading-progress badge on library covers. */
    var showProgressBadges: Boolean
        get() = sp.getBoolean("show_badges", true)
        set(value) {
            sp.edit().putBoolean("show_badges", value).apply()
        }

    /** Show source badges on multi-source search results. */
    var showSourceBadges: Boolean
        get() = sp.getBoolean("show_source_badges", true)
        set(value) {
            sp.edit().putBoolean("show_source_badges", value).apply()
        }

    /** Browse: show the featured spotlight card above popular results. */
    var browseFeatured: Boolean
        get() = sp.getBoolean("browse_featured", true)
        set(value) {
            sp.edit().putBoolean("browse_featured", value).apply()
        }

    /** Browse: auto-load the next page when scrolling. */
    var browseInfinite: Boolean
        get() = sp.getBoolean("browse_infinite", true)
        set(value) {
            sp.edit().putBoolean("browse_infinite", value).apply()
        }

    /** Browse search deck: FIELD (full bar) or BUTTON (tap to expand). */
    var searchBarMode: String
        get() = sp.getString("search_mode", SEARCH_FIELD) ?: SEARCH_FIELD
        set(value) {
            sp.edit().putString("search_mode", value).apply()
        }

    /** Browse search deck height: SLIM, NORMAL or LARGE. */
    var searchBarSize: String
        get() = sp.getString("search_size", SEARCH_NORMAL) ?: SEARCH_NORMAL
        set(value) {
            sp.edit().putString("search_size", value).apply()
        }

    /** Details: show the blurred cover backdrop behind the hero. */
    var detailsBackdrop: Boolean
        get() = sp.getBoolean("details_backdrop", true)
        set(value) {
            sp.edit().putBoolean("details_backdrop", value).apply()
        }

    /** Details: parallax the backdrop while scrolling. */
    var detailsParallax: Boolean
        get() = sp.getBoolean("details_parallax", true)
        set(value) {
            sp.edit().putBoolean("details_parallax", value).apply()
        }

    /** Details: show the star rating pill. */
    var detailsRating: Boolean
        get() = sp.getBoolean("details_rating", true)
        set(value) {
            sp.edit().putBoolean("details_rating", value).apply()
        }

    /** Details: show genre tag chips. */
    var detailsTags: Boolean
        get() = sp.getBoolean("details_tags", true)
        set(value) {
            sp.edit().putBoolean("details_tags", value).apply()
        }

    /** Details: show the reading-progress bar in the hero. */
    var detailsProgress: Boolean
        get() = sp.getBoolean("details_progress", true)
        set(value) {
            sp.edit().putBoolean("details_progress", value).apply()
        }

    /** Details: show unread dots on chapter rows. */
    var detailsUnreadDots: Boolean
        get() = sp.getBoolean("details_dots", true)
        set(value) {
            sp.edit().putBoolean("details_dots", value).apply()
        }

    /** Reader: keep the screen awake while reading. */
    var readerKeepAwake: Boolean
        get() = sp.getBoolean("reader_keep_awake", true)
        set(value) {
            sp.edit().putBoolean("reader_keep_awake", value).apply()
        }

    /** Page image decoding: HIGH (2x for zoom), BALANCED or SAVER. */
    var imageQuality: String
        get() = sp.getString("image_quality", IMAGE_BALANCED) ?: IMAGE_BALANCED
        set(value) {
            sp.edit().putString("image_quality", value).apply()
        }

    /** Daily new-chapter notification check. */
    var updateNotifications: Boolean
        get() = sp.getBoolean("update_notifications", false)
        set(value) {
            sp.edit().putBoolean("update_notifications", value).apply()
        }

    /** When each favorite was last included in a daily update check. */
    var updateCheckedAt: Map<String, Long>
        get() {
            val raw = sp.getString("update_checked_at", null) ?: return emptyMap()
            return try {
                val obj = JSONObject(raw)
                val result = HashMap<String, Long>()
                for (key in obj.keys()) result[key] = obj.optLong(key, 0L)
                result
            } catch (_: Exception) {
                emptyMap()
            }
        }
        set(value) {
            val obj = JSONObject()
            for ((key, ts) in value) obj.put(key, ts)
            sp.edit().putString("update_checked_at", obj.toString()).apply()
        }

    /** When the daily new-chapter check last ran; 0 = never. */
    var lastUpdateCheckAt: Long
        get() = sp.getLong("last_update_check_at", 0L)
        set(value) {
            sp.edit().putLong("last_update_check_at", value).apply()
        }

    /**
     * Decode quality to actually use right now. Stored HIGH is downgraded to
     * the default quality (BALANCED) on metered cellular data; any other
     * stored value passes through unchanged, as does HIGH on unmetered or
     * non-cellular networks. Never writes the stored preference.
     */
    @Suppress("DEPRECATION")
    fun effectiveImageQuality(): String {
        val pref = imageQuality
        if (pref != IMAGE_HIGH) return pref
        return try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return pref
            val cellular = cm.getNetworkCapabilities(cm.activeNetwork)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
            if (cellular && cm.isActiveNetworkMetered) IMAGE_BALANCED else pref
        } catch (_: Throwable) {
            pref
        }
    }

    /** Volume buttons act as reader controls. */
    var volumeKeys: Boolean
        get() = sp.getBoolean("volume_keys", true)
        set(value) {
            sp.edit().putBoolean("volume_keys", value).apply()
        }

    /** Volume action: AUTO, PAGES or SCROLL. */
    var volumeAction: String
        get() = sp.getString("volume_action", VOLUME_AUTO) ?: VOLUME_AUTO
        set(value) {
            sp.edit().putString("volume_action", value).apply()
        }

    /** Swap volume-up/down reading directions. */
    var volumeInvert: Boolean
        get() = sp.getBoolean("volume_invert", false)
        set(value) {
            sp.edit().putBoolean("volume_invert", value).apply()
        }

    /** Holding a volume button scrolls the page continuously. */
    var volumeHoldScroll: Boolean
        get() = sp.getBoolean("volume_hold_scroll", true)
        set(value) {
            sp.edit().putBoolean("volume_hold_scroll", value).apply()
        }

    /** Continuous volume scroll speed: SLOW, NORMAL or FAST. */
    var volumeSpeed: String
        get() = sp.getString("volume_speed", VOLUME_NORMAL) ?: VOLUME_NORMAL
        set(value) {
            sp.edit().putString("volume_speed", value).apply()
        }

    /** Most recent Browse queries, newest first (max 8). */
    var recentSearches: List<String>
        get() {
            val raw = sp.getString("recent_searches", null) ?: return emptyList()
            return try {
                val array = JSONArray(raw)
                (0 until array.length()).map { array.getString(it) }
            } catch (_: Exception) {
                emptyList()
            }
        }
        set(value) {
            val array = JSONArray()
            for (q in value) array.put(q)
            sp.edit().putString("recent_searches", array.toString()).apply()
        }

    fun rememberSearch(query: String) {
        val q = query.trim()
        if (q.isEmpty() || incognito) return
        val list = recentSearches.toMutableList()
        list.remove(q)
        list.add(0, q)
        recentSearches = list.take(8)
    }

    /** Reader tap zones: AUTO, NEXT, PREV, CHROME or NONE. */
    var tapLeft: String
        get() = sp.getString("tap_left", TAP_AUTO) ?: TAP_AUTO
        set(value) {
            sp.edit().putString("tap_left", value).apply()
        }

    var tapRight: String
        get() = sp.getString("tap_right", TAP_AUTO) ?: TAP_AUTO
        set(value) {
            sp.edit().putString("tap_right", value).apply()
        }

    var tapCenter: String
        get() = sp.getString("tap_center", TAP_AUTO) ?: TAP_AUTO
        set(value) {
            sp.edit().putString("tap_center", value).apply()
        }

    /** Hands-free reading scroll speed in dp per second (30-400). */
    var autoScrollSpeed: Int
        get() = sp.getInt("auto_scroll_speed", 100).coerceIn(30, 400)
        set(value) {
            sp.edit().putInt("auto_scroll_speed", value.coerceIn(30, 400)).apply()
        }

    /** Reader window brightness override; negative means follow the system. */
    var readerBrightness: Float
        get() = sp.getFloat("reader_brightness", -1f)
        set(value) {
            sp.edit().putFloat("reader_brightness", value).apply()
        }

    /** Vertical gap between webtoon pages, in dp. */
    var webtoonGap: Int
        get() = sp.getInt("webtoon_gap", 0).coerceIn(0, 48)
        set(value) {
            sp.edit().putInt("webtoon_gap", value.coerceIn(0, 48)).apply()
        }

    /** Ask before deleting downloads/history. */
    var confirmDelete: Boolean
        get() = sp.getBoolean("confirm_delete", true)
        set(value) {
            sp.edit().putBoolean("confirm_delete", value).apply()
        }

    // Liquid build only: LiquidDroid glass material controls. Defaults match
    // the original fixed dark glass look; non-liquid builds simply ignore
    // these preferences (still shared so they travel with backups/transfer).
    var glassAppearance: String
        get() = sp.getString("glass_appearance", GLASS_DARK) ?: GLASS_DARK
        set(value) {
            sp.edit().putString("glass_appearance", value).apply()
        }

    var glassReducedTransparency: Boolean
        get() = sp.getBoolean("glass_reduced_transparency", false)
        set(value) {
            sp.edit().putBoolean("glass_reduced_transparency", value).apply()
        }

    var glassRefraction: Boolean
        get() = sp.getBoolean("glass_refraction", true)
        set(value) {
            sp.edit().putBoolean("glass_refraction", value).apply()
        }

    var glassAdaptiveColor: Boolean
        get() = sp.getBoolean("glass_adaptive_color", false)
        set(value) {
            sp.edit().putBoolean("glass_adaptive_color", value).apply()
        }

    var glassHaptics: Boolean
        get() = sp.getBoolean("glass_haptics", true)
        set(value) {
            sp.edit().putBoolean("glass_haptics", value).apply()
        }

    /** Glass diffusion amount, 0..1 (default 0.5). */
    var glassDiffusion: Float
        get() = sp.getFloat("glass_diffusion", 0.5f).coerceIn(0f, 1f)
        set(value) {
            sp.edit().putFloat("glass_diffusion", value.coerceIn(0f, 1f)).apply()
        }

    /**
     * Settings-only snapshot for the cross-flavor transfer (see
     * [SettingsTransfer]). Deliberately excludes transient state: source
     * health, source remaps and update-check bookkeeping are per-install
     * history, not preferences worth copying between apps.
     */
    fun exportTransferJson(): JSONObject {
        val o = JSONObject()
        o.put("source_id", sourceId)
        o.put("reader_mode", readerMode)
        o.put("reader_fit", fitMode)
        o.put("reader_bg", readerBackground)
        o.put("auto_next_chapter", autoNextChapter)
        o.put("pinch_zoom", pinchZoom)
        o.put("show_nsfw", nsfw)
        o.put("incognito", incognito)
        o.put("theme_mode", themeMode)
        o.put("library_filter", libraryFilter)
        o.put("library_category", libraryCategory)
        o.put("library_list_view", libraryListView)
        o.put("library_sort", librarySort)
        o.put("chapter_newest_first", chapterNewestFirst)
        o.put("pinned_sources", JSONArray(pinnedSources))
        o.put("global_search", globalSearch)
        o.put("daily_goal", dailyGoal)
        o.put("accent_palette", accentPalette)
        o.put("reduce_motion", reduceMotion)
        o.put("nav_labels", showNavLabels)
        o.put("library_columns", libraryColumns)
        o.put("browse_columns", browseColumns)
        o.put("cover_size", coverSize)
        o.put("show_authors", showAuthors)
        o.put("show_badges", showProgressBadges)
        o.put("show_source_badges", showSourceBadges)
        o.put("browse_featured", browseFeatured)
        o.put("browse_infinite", browseInfinite)
        o.put("search_mode", searchBarMode)
        o.put("search_size", searchBarSize)
        o.put("details_backdrop", detailsBackdrop)
        o.put("details_parallax", detailsParallax)
        o.put("details_rating", detailsRating)
        o.put("details_tags", detailsTags)
        o.put("details_progress", detailsProgress)
        o.put("details_dots", detailsUnreadDots)
        o.put("reader_keep_awake", readerKeepAwake)
        o.put("image_quality", imageQuality)
        o.put("update_notifications", updateNotifications)
        o.put("volume_keys", volumeKeys)
        o.put("volume_action", volumeAction)
        o.put("volume_invert", volumeInvert)
        o.put("volume_hold_scroll", volumeHoldScroll)
        o.put("volume_speed", volumeSpeed)
        o.put("recent_searches", JSONArray(recentSearches))
        o.put("tap_left", tapLeft)
        o.put("tap_right", tapRight)
        o.put("tap_center", tapCenter)
        o.put("auto_scroll_speed", autoScrollSpeed)
        o.put("reader_brightness", readerBrightness.toDouble())
        o.put("webtoon_gap", webtoonGap)
        o.put("confirm_delete", confirmDelete)
        o.put("glass_appearance", glassAppearance)
        o.put("glass_reduced_transparency", glassReducedTransparency)
        o.put("glass_refraction", glassRefraction)
        o.put("glass_adaptive_color", glassAdaptiveColor)
        o.put("glass_diffusion", glassDiffusion.toDouble())
        o.put("glass_haptics", glassHaptics)
        return o
    }

    /**
     * Applies a snapshot from [exportTransferJson]. Values are type-checked
     * and enum-ish strings are whitelisted, so a malformed snapshot can never
     * strand the reader in an unknown mode. When [liteTarget] is set, Mihon
     * sources (unusable in Lite) and the notification toggle are skipped.
     * Returns how many settings were applied.
     */
    fun importTransferJson(obj: JSONObject, liteTarget: Boolean): Int {
        var applied = 0
        fun str(key: String, allowed: Set<String>? = null, set: (String) -> Unit) {
            if (!obj.has(key)) return
            val v = obj.optString(key)
            if (v.isBlank() || (allowed != null && v !in allowed)) return
            set(v)
            applied++
        }
        fun bool(key: String, set: (Boolean) -> Unit) {
            if (!obj.has(key) || obj.opt(key) !is Boolean) return
            set(obj.optBoolean(key))
            applied++
        }
        fun int(key: String, set: (Int) -> Unit) {
            if (!obj.has(key) || obj.opt(key) !is Number) return
            set(obj.optInt(key))
            applied++
        }
        // Source is free-form, but Lite can never use a Mihon extension source.
        if (obj.has("source_id")) {
            val v = obj.optString("source_id")
            if (v.isNotBlank() && !(liteTarget && v.startsWith("mihon:"))) {
                sourceId = v
                applied++
            }
        }
        str("reader_mode", setOf(MODE_RTL, MODE_LTR, MODE_VERTICAL, MODE_WEBTOON)) { readerMode = it }
        str("reader_fit", setOf(FIT_SCREEN, FIT_WIDTH)) { fitMode = it }
        str("reader_bg", setOf(BG_BLACK, BG_DARK, BG_WHITE)) { readerBackground = it }
        bool("auto_next_chapter") { autoNextChapter = it }
        bool("pinch_zoom") { pinchZoom = it }
        bool("show_nsfw") { nsfw = it }
        bool("incognito") { incognito = it }
        str("theme_mode", setOf(THEME_ADAPTIVE, THEME_MONO)) { themeMode = it }
        str("library_filter", setOf(FILTER_ALL, FILTER_UNREAD, FILTER_DOWNLOADED, FILTER_BOOKMARKED, FILTER_COMPLETED, FILTER_UNAVAILABLE)) { libraryFilter = it }
        if (obj.has("library_category")) {
            val v = obj.optString("library_category")
            if (v in setOf("", CAT_READING, CAT_COMPLETED, CAT_ON_HOLD)) {
                libraryCategory = v
                applied++
            }
        }
        bool("library_list_view") { libraryListView = it }
        str("library_sort", setOf(LIBRARY_RECENT, LIBRARY_TITLE, LIBRARY_LAST_READ, LIBRARY_LAST_UPDATED, LIBRARY_UNREAD, LIBRARY_ADDED, LIBRARY_SOURCE, LIBRARY_PROGRESS)) { librarySort = it }
        bool("chapter_newest_first") { chapterNewestFirst = it }
        if (obj.has("pinned_sources")) {
            obj.optJSONArray("pinned_sources")?.let { arr ->
                pinnedSources = (0 until arr.length()).map { arr.optString(it) }
                    .filter { it.isNotBlank() && !(liteTarget && it.startsWith("mihon:")) }
                applied++
            }
        }
        bool("global_search") { globalSearch = it }
        int("daily_goal") { dailyGoal = it }
        str("accent_palette", setOf(ACCENT_VIOLET, ACCENT_MINT, ACCENT_SKY, ACCENT_ROSE, ACCENT_AMBER)) { accentPalette = it }
        bool("reduce_motion") { reduceMotion = it }
        bool("nav_labels") { showNavLabels = it }
        int("library_columns") { libraryColumns = it }
        int("browse_columns") { browseColumns = it }
        str("cover_size", setOf(COVER_SMALL, COVER_MEDIUM, COVER_LARGE)) { coverSize = it }
        bool("show_authors") { showAuthors = it }
        bool("show_badges") { showProgressBadges = it }
        bool("show_source_badges") { showSourceBadges = it }
        bool("browse_featured") { browseFeatured = it }
        bool("browse_infinite") { browseInfinite = it }
        str("search_mode", setOf(SEARCH_FIELD, SEARCH_BUTTON)) { searchBarMode = it }
        str("search_size", setOf(SEARCH_SLIM, SEARCH_NORMAL, SEARCH_LARGE)) { searchBarSize = it }
        bool("details_backdrop") { detailsBackdrop = it }
        bool("details_parallax") { detailsParallax = it }
        bool("details_rating") { detailsRating = it }
        bool("details_tags") { detailsTags = it }
        bool("details_progress") { detailsProgress = it }
        bool("details_dots") { detailsUnreadDots = it }
        bool("reader_keep_awake") { readerKeepAwake = it }
        str("image_quality", setOf(IMAGE_HIGH, IMAGE_BALANCED, IMAGE_SAVER)) { imageQuality = it }
        // Lite has no update machinery; never resurrect its toggle.
        if (!liteTarget) bool("update_notifications") { updateNotifications = it }
        bool("volume_keys") { volumeKeys = it }
        str("volume_action", setOf(VOLUME_AUTO, VOLUME_PAGES, VOLUME_SCROLL)) { volumeAction = it }
        bool("volume_invert") { volumeInvert = it }
        bool("volume_hold_scroll") { volumeHoldScroll = it }
        str("volume_speed", setOf(VOLUME_SLOW, VOLUME_NORMAL, VOLUME_FAST)) { volumeSpeed = it }
        if (obj.has("recent_searches")) {
            obj.optJSONArray("recent_searches")?.let { arr ->
                recentSearches = (0 until arr.length()).map { arr.optString(it) }
                    .filter { it.isNotBlank() }.take(8)
                applied++
            }
        }
        val tapValues = setOf(TAP_AUTO, TAP_NEXT, TAP_PREV, TAP_CHROME, TAP_NONE)
        str("tap_left", tapValues) { tapLeft = it }
        str("tap_right", tapValues) { tapRight = it }
        str("tap_center", tapValues) { tapCenter = it }
        int("auto_scroll_speed") { autoScrollSpeed = it }
        if (obj.has("reader_brightness") && obj.opt("reader_brightness") is Number) {
            readerBrightness = obj.optDouble("reader_brightness", -1.0).toFloat()
            applied++
        }
        int("webtoon_gap") { webtoonGap = it }
        bool("confirm_delete") { confirmDelete = it }
        str("glass_appearance", setOf(GLASS_SYSTEM, GLASS_LIGHT, GLASS_DARK)) { glassAppearance = it }
        bool("glass_reduced_transparency") { glassReducedTransparency = it }
        bool("glass_refraction") { glassRefraction = it }
        bool("glass_adaptive_color") { glassAdaptiveColor = it }
        if (obj.has("glass_diffusion") && obj.opt("glass_diffusion") is Number) {
            glassDiffusion = obj.optDouble("glass_diffusion", 0.5).toFloat()
            applied++
        }
        bool("glass_haptics") { glassHaptics = it }
        healthCache = null
        return applied
    }

    /** Removes user-facing settings but keeps source choices, pins and remaps. */
    fun resetSettings() {
        val keepSource = sourceId
        val keepPins = sp.getString("pinned_sources", null)
        val keepRemaps = sp.getString("source_remaps", null)
        sp.edit().clear().apply()
        healthCache = null
        sp.edit().putString("source_id", keepSource).apply()
        if (keepPins != null) sp.edit().putString("pinned_sources", keepPins).apply()
        if (keepRemaps != null) sp.edit().putString("source_remaps", keepRemaps).apply()
    }

    companion object {
        const val DEFAULT_SOURCE = "parser:ASURASCANS"

        const val MODE_RTL = "RTL"
        const val MODE_LTR = "LTR"
        const val MODE_VERTICAL = "VERTICAL"
        const val MODE_WEBTOON = "WEBTOON"

        const val LIBRARY_RECENT = "RECENT"
        const val LIBRARY_TITLE = "TITLE"
        const val LIBRARY_LAST_READ = "LAST_READ"
        const val LIBRARY_LAST_UPDATED = "LAST_UPDATED"
        const val LIBRARY_UNREAD = "UNREAD"
        const val LIBRARY_ADDED = "ADDED"
        const val LIBRARY_SOURCE = "SOURCE"
        const val LIBRARY_PROGRESS = "PROGRESS"

        const val FILTER_ALL = "ALL"
        const val FILTER_UNREAD = "UNREAD"
        const val FILTER_DOWNLOADED = "DOWNLOADED"
        const val FILTER_BOOKMARKED = "BOOKMARKED"
        const val FILTER_COMPLETED = "COMPLETED"
        const val FILTER_UNAVAILABLE = "UNAVAILABLE"

        const val CAT_READING = "reading"
        const val CAT_COMPLETED = "completed"
        const val CAT_ON_HOLD = "on_hold"

        const val THEME_ADAPTIVE = "ADAPTIVE"
        const val THEME_MONO = "MONO"

        const val ACCENT_VIOLET = "VIOLET"
        const val ACCENT_MINT = "MINT"
        const val ACCENT_SKY = "SKY"
        const val ACCENT_ROSE = "ROSE"
        const val ACCENT_AMBER = "AMBER"

        const val COVER_SMALL = "SMALL"
        const val COVER_MEDIUM = "MEDIUM"
        const val COVER_LARGE = "LARGE"

        const val SEARCH_FIELD = "FIELD"
        const val SEARCH_BUTTON = "BUTTON"
        const val SEARCH_SLIM = "SLIM"
        const val SEARCH_NORMAL = "NORMAL"
        const val SEARCH_LARGE = "LARGE"

        const val IMAGE_HIGH = "HIGH"
        const val IMAGE_BALANCED = "BALANCED"
        const val IMAGE_SAVER = "SAVER"

        const val VOLUME_AUTO = "AUTO"
        const val VOLUME_PAGES = "PAGES"
        const val VOLUME_SCROLL = "SCROLL"
        const val VOLUME_SLOW = "SLOW"
        const val VOLUME_NORMAL = "NORMAL"
        const val VOLUME_FAST = "FAST"

        const val TAP_AUTO = "AUTO"
        const val TAP_NEXT = "NEXT"
        const val TAP_PREV = "PREV"
        const val TAP_CHROME = "CHROME"
        const val TAP_NONE = "NONE"

        const val FIT_SCREEN = "SCREEN"
        const val FIT_WIDTH = "WIDTH"

        const val BG_BLACK = "BLACK"
        const val BG_DARK = "DARK"
        const val BG_WHITE = "WHITE"

        const val GLASS_SYSTEM = "SYSTEM"
        const val GLASS_LIGHT = "LIGHT"
        const val GLASS_DARK = "DARK"
    }
}
