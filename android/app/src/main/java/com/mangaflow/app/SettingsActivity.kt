package com.mangaflow.app
import com.mangaflow.app.mihon.MihonAdapter
import com.mangaflow.app.mihon.MihonExtensionLoader

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import kotlin.math.roundToInt

class SettingsActivity : Activity() {

    private data class Choice(val value: String, val label: Int)

    private class SectionRecord(
        val header: TextView,
        val page: LinearLayout,
        val panel: LinearLayout,
        val railItem: LinearLayout,
        val railBar: View,
        val railLabel: TextView,
        val rows: MutableList<View> = mutableListOf()
    )

    private data class SearchRow(val view: View, val record: SectionRecord, val text: String)

    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var search: EditText
    private lateinit var noMatch: TextView
    private lateinit var rail: LinearLayout
    private lateinit var railDivider: View
    private val rows = mutableListOf<SearchRow>()
    private val sectionRecords = mutableListOf<SectionRecord>()
    private var currentRecord: SectionRecord? = null
    private var isWide = false
    private var selectedSection = 0
    private var appliedSection = 0
    private var lastSearchAnchor: View? = null
    private var wideMeasuredWidth = 0
    private var widthCapBaseStart = -1
    private var widthCapBaseEnd = -1
    private var migrationOldSource: String? = null
    private var migrationOldCount = 0
    private var notifSwitch: Switch? = null
    private var lite = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyAppTheme()
        setContentView(R.layout.activity_settings)
        applySystemInsets()

        lite = resources.getBoolean(R.bool.lite_enabled)
        content = findViewById(R.id.settingsContent)
        scroll = findViewById(R.id.settingsScroll)
        rail = findViewById(R.id.settingsRail)
        railDivider = findViewById(R.id.settingsDivider)
        isWide = !lite && resources.configuration.screenWidthDp >= 840
        rail.visible(isWide)
        railDivider.visible(isWide)
        if (isWide) setupWideWidthCap() else applyTabletWidthCap()
        search = findViewById(R.id.settingsSearch)
        val clearSearch = findViewById<ImageButton>(R.id.btnClearSettingsSearch)
        if (lite) {
            // Lite is a single barebones page: no settings search, no section rail.
            (search.parent as? View)?.visible(false)
            clearSearch.visible(false)
        }
        val back = findViewById<ImageButton>(R.id.btnBack)
        back.setOnClickListener { finish() }
        back.pressScale(0.9f)

        buildSettings()
        if (isWide) applySelectedSection()
        if (!lite) buildSearch(clearSearch)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (lite) {
            applyTabletWidthCap()
            return
        }
        if ((newConfig.screenWidthDp >= 840) != isWide) {
            recreate()
            return
        }
        if (isWide) applyWideWidthCap() else applyTabletWidthCap()
    }

    /**
     * Tablet: cap the scroll content at ~680dp wide by padding it
     * symmetrically. No-op at <=680dp; original padding is restored when the
     * width drops back (activities handle configChanges without recreation).
     */
    private fun applyTabletWidthCap() {
        if (!::scroll.isInitialized || isWide) return
        val widthDp = resources.configuration.screenWidthDp
        if (widthCapBaseStart < 0) {
            widthCapBaseStart = scroll.paddingStart
            widthCapBaseEnd = scroll.paddingEnd
            if (widthDp <= 680) return
        }
        val cap = if (widthDp > 680) dp((widthDp - 680) / 2) else 0
        scroll.setPaddingRelative(
            maxOf(widthCapBaseStart, cap),
            scroll.paddingTop,
            maxOf(widthCapBaseEnd, cap),
            scroll.paddingBottom
        )
    }

    /** Wide (>=840dp): cap the detail column at 640dp by the measured scroll width. */
    private fun setupWideWidthCap() {
        if (widthCapBaseStart < 0) {
            widthCapBaseStart = scroll.paddingStart
            widthCapBaseEnd = scroll.paddingEnd
        }
        scroll.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val measuredWidth = right - left
            if (measuredWidth != wideMeasuredWidth) {
                wideMeasuredWidth = measuredWidth
                applyWideWidthCap()
            }
        }
    }

    private fun applyWideWidthCap() {
        if (!::scroll.isInitialized || !isWide) return
        if (widthCapBaseStart < 0) {
            widthCapBaseStart = scroll.paddingStart
            widthCapBaseEnd = scroll.paddingEnd
        }
        val measuredDp = (scroll.width / resources.displayMetrics.density).toInt()
        val cap = if (measuredDp > 640) dp((measuredDp - 640) / 2) else 0
        scroll.setPaddingRelative(
            maxOf(widthCapBaseStart, cap),
            scroll.paddingTop,
            maxOf(widthCapBaseEnd, cap),
            scroll.paddingBottom
        )
    }

    private fun buildSettings() {
        if (resources.getBoolean(R.bool.lite_enabled)) {
            buildLiteSettings()
            return
        }
        section(R.string.settings_appearance)
        addChoice(
            R.string.theme,
            R.string.theme_adaptive_desc,
            listOf(
                Choice(Prefs.THEME_ADAPTIVE, R.string.theme_adaptive),
                Choice(Prefs.THEME_MONO, R.string.theme_mono)
            ),
            App.prefs.themeMode
        ) { value ->
            if (value != App.prefs.themeMode) {
                App.prefs.themeMode = value
                restartApp()
            }
        }
        addAccent(
            App.prefs.accentPalette,
            listOf(
                Triple(Prefs.ACCENT_VIOLET, R.string.accent_violet, 0xFFD9B8FF.toInt()),
                Triple(Prefs.ACCENT_MINT, R.string.accent_mint, 0xFF9BE7D5.toInt()),
                Triple(Prefs.ACCENT_SKY, R.string.accent_sky, 0xFFA9D4FF.toInt()),
                Triple(Prefs.ACCENT_ROSE, R.string.accent_rose, 0xFFFFB3C8.toInt()),
                Triple(Prefs.ACCENT_AMBER, R.string.accent_amber, 0xFFFFD59B.toInt())
            )
        ) { value ->
            if (value != App.prefs.accentPalette) {
                App.prefs.accentPalette = value
                restartApp()
            }
        }
        addSwitch(
            R.string.reduce_motion,
            R.string.reduce_motion_desc,
            App.prefs.reduceMotion
        ) {
            App.prefs.reduceMotion = it
            MOTION_ENABLED = !it && android.animation.ValueAnimator.areAnimatorsEnabled()
        }
        addSwitch(
            R.string.nav_labels,
            R.string.nav_labels_desc,
            App.prefs.showNavLabels
        ) { App.prefs.showNavLabels = it }

        section(R.string.settings_layout)
        addChoice(
            R.string.library_columns,
            R.string.library_columns_desc,
            listOf(
                Choice("2", R.string.two),
                Choice("3", R.string.three),
                Choice("4", R.string.four),
                Choice("5", R.string.five)
            ),
            App.prefs.libraryColumns.toString()
        ) { App.prefs.libraryColumns = it.toIntOrNull() ?: 3 }
        addChoice(
            R.string.browse_columns,
            R.string.browse_columns_desc,
            listOf(
                Choice("2", R.string.two),
                Choice("3", R.string.three),
                Choice("4", R.string.four),
                Choice("5", R.string.five)
            ),
            App.prefs.browseColumns.toString()
        ) { App.prefs.browseColumns = it.toIntOrNull() ?: 3 }
        addChoice(
            R.string.cover_size,
            R.string.cover_size_desc,
            listOf(
                Choice(Prefs.COVER_SMALL, R.string.cover_small),
                Choice(Prefs.COVER_MEDIUM, R.string.cover_medium),
                Choice(Prefs.COVER_LARGE, R.string.cover_large)
            ),
            App.prefs.coverSize
        ) { App.prefs.coverSize = it }
        addSwitch(
            R.string.show_authors,
            R.string.show_authors_desc,
            App.prefs.showAuthors
        ) { App.prefs.showAuthors = it }
        addSwitch(
            R.string.show_badges,
            R.string.show_badges_desc,
            App.prefs.showProgressBadges
        ) { App.prefs.showProgressBadges = it }
        addChoice(
            R.string.daily_goal,
            R.string.daily_goal_desc,
            listOf(
                Choice("10", R.string.goal_ten),
                Choice("20", R.string.goal_twenty),
                Choice("30", R.string.goal_thirty),
                Choice("50", R.string.goal_fifty),
                Choice("100", R.string.goal_hundred)
            ),
            App.prefs.dailyGoal.toString()
        ) { App.prefs.dailyGoal = it.toIntOrNull() ?: 20 }

        section(R.string.settings_browse)
        addSwitch(
            R.string.browse_featured_setting,
            R.string.browse_featured_desc,
            App.prefs.browseFeatured
        ) { App.prefs.browseFeatured = it }
        addSwitch(
            R.string.browse_infinite,
            R.string.browse_infinite_desc,
            App.prefs.browseInfinite
        ) { App.prefs.browseInfinite = it }
        addSwitch(
            R.string.global_search,
            R.string.global_search_desc,
            App.prefs.globalSearch
        ) { App.prefs.globalSearch = it }
        addSwitch(
            R.string.show_source_badges,
            R.string.show_source_badges_desc,
            App.prefs.showSourceBadges
        ) { App.prefs.showSourceBadges = it }
        addChoice(
            R.string.search_bar_style,
            R.string.search_bar_style_desc,
            listOf(
                Choice(Prefs.SEARCH_FIELD, R.string.search_style_field),
                Choice(Prefs.SEARCH_BUTTON, R.string.search_style_button)
            ),
            App.prefs.searchBarMode
        ) { App.prefs.searchBarMode = it }
        addChoice(
            R.string.search_bar_size,
            R.string.search_bar_size_desc,
            listOf(
                Choice(Prefs.SEARCH_SLIM, R.string.search_size_slim),
                Choice(Prefs.SEARCH_NORMAL, R.string.search_size_normal),
                Choice(Prefs.SEARCH_LARGE, R.string.search_size_large)
            ),
            App.prefs.searchBarSize
        ) { App.prefs.searchBarSize = it }

        section(R.string.settings_details)
        var parallaxRow: View? = null
        addSwitch(
            R.string.details_backdrop,
            R.string.details_backdrop_desc,
            App.prefs.detailsBackdrop
        ) { checked ->
            App.prefs.detailsBackdrop = checked
            parallaxRow?.let { setRowGated(it, checked) }
        }
        parallaxRow = addSwitch(
            R.string.details_parallax,
            R.string.details_parallax_desc,
            App.prefs.detailsParallax
        ) { App.prefs.detailsParallax = it }
        parallaxRow?.let { setRowGated(it, App.prefs.detailsBackdrop) }
        addSwitch(
            R.string.details_rating,
            R.string.details_rating_desc,
            App.prefs.detailsRating
        ) { App.prefs.detailsRating = it }
        addSwitch(
            R.string.details_tags,
            R.string.details_tags_desc,
            App.prefs.detailsTags
        ) { App.prefs.detailsTags = it }
        addSwitch(
            R.string.details_progress,
            R.string.details_progress_desc,
            App.prefs.detailsProgress
        ) { App.prefs.detailsProgress = it }
        addSwitch(
            R.string.details_dots,
            R.string.details_dots_desc,
            App.prefs.detailsUnreadDots
        ) { App.prefs.detailsUnreadDots = it }

        section(R.string.settings_reader)
        addSwitch(
            R.string.reader_keep_awake,
            R.string.reader_keep_awake_desc,
            App.prefs.readerKeepAwake
        ) { App.prefs.readerKeepAwake = it }
        addChoice(
            R.string.image_quality,
            R.string.image_quality_desc,
            listOf(
                Choice(Prefs.IMAGE_HIGH, R.string.image_high),
                Choice(Prefs.IMAGE_BALANCED, R.string.image_balanced),
                Choice(Prefs.IMAGE_SAVER, R.string.image_saver)
            ),
            App.prefs.imageQuality
        ) { App.prefs.imageQuality = it }
        addChoice(
            R.string.reader_mode,
            R.string.reader_mode_desc,
            listOf(
                Choice(Prefs.MODE_RTL, R.string.mode_rtl),
                Choice(Prefs.MODE_LTR, R.string.mode_ltr),
                Choice(Prefs.MODE_VERTICAL, R.string.mode_vertical),
                Choice(Prefs.MODE_WEBTOON, R.string.mode_webtoon)
            ),
            App.prefs.readerMode
        ) { App.prefs.readerMode = it }
        addChoice(
            R.string.page_fit,
            R.string.page_fit_desc,
            listOf(
                Choice(Prefs.FIT_SCREEN, R.string.fit_screen),
                Choice(Prefs.FIT_WIDTH, R.string.fit_width)
            ),
            App.prefs.fitMode
        ) { App.prefs.fitMode = it }
        addChoice(
            R.string.reader_bg,
            R.string.reader_bg_desc,
            listOf(
                Choice(Prefs.BG_BLACK, R.string.bg_black),
                Choice(Prefs.BG_DARK, R.string.bg_dark),
                Choice(Prefs.BG_WHITE, R.string.bg_white)
            ),
            App.prefs.readerBackground
        ) { App.prefs.readerBackground = it }
        addSwitch(
            R.string.auto_next,
            R.string.auto_next_desc,
            App.prefs.autoNextChapter
        ) { App.prefs.autoNextChapter = it }
        addSwitch(
            R.string.pinch_zoom,
            R.string.pinch_zoom_desc,
            App.prefs.pinchZoom
        ) { App.prefs.pinchZoom = it }

        section(R.string.settings_taps_volume)
        val tapOptions = listOf(
            Choice(Prefs.TAP_AUTO, R.string.tap_auto),
            Choice(Prefs.TAP_NEXT, R.string.tap_next),
            Choice(Prefs.TAP_PREV, R.string.tap_prev),
            Choice(Prefs.TAP_CHROME, R.string.tap_chrome),
            Choice(Prefs.TAP_NONE, R.string.tap_none)
        )
        addChoice(
            R.string.tap_left,
            R.string.tap_left_desc,
            tapOptions,
            App.prefs.tapLeft
        ) { App.prefs.tapLeft = it }
        addChoice(
            R.string.tap_right,
            R.string.tap_right_desc,
            tapOptions,
            App.prefs.tapRight
        ) { App.prefs.tapRight = it }
        addChoice(
            R.string.tap_center,
            R.string.tap_center_desc,
            tapOptions,
            App.prefs.tapCenter
        ) { App.prefs.tapCenter = it }
        var volumeActionRow: View? = null
        var volumeInvertRow: View? = null
        var volumeHoldRow: View? = null
        var volumeSpeedRow: View? = null
        addSwitch(
            R.string.volume_keys,
            R.string.volume_keys_desc,
            App.prefs.volumeKeys
        ) { checked ->
            App.prefs.volumeKeys = checked
            listOfNotNull(volumeActionRow, volumeInvertRow, volumeHoldRow, volumeSpeedRow)
                .forEach { setRowGated(it, checked) }
        }
        volumeActionRow = addChoice(
            R.string.volume_action,
            R.string.volume_action_desc,
            listOf(
                Choice(Prefs.VOLUME_AUTO, R.string.volume_auto),
                Choice(Prefs.VOLUME_PAGES, R.string.volume_pages),
                Choice(Prefs.VOLUME_SCROLL, R.string.volume_scroll)
            ),
            App.prefs.volumeAction,
            subordinate = true
        ) { App.prefs.volumeAction = it }
        volumeInvertRow = addSwitch(
            R.string.volume_invert,
            R.string.volume_invert_desc,
            App.prefs.volumeInvert,
            subordinate = true
        ) { App.prefs.volumeInvert = it }
        volumeHoldRow = addSwitch(
            R.string.volume_hold,
            R.string.volume_hold_desc,
            App.prefs.volumeHoldScroll,
            subordinate = true
        ) { App.prefs.volumeHoldScroll = it }
        volumeSpeedRow = addChoice(
            R.string.volume_speed,
            R.string.volume_speed_desc,
            listOf(
                Choice(Prefs.VOLUME_SLOW, R.string.speed_slow),
                Choice(Prefs.VOLUME_NORMAL, R.string.speed_normal),
                Choice(Prefs.VOLUME_FAST, R.string.speed_fast)
            ),
            App.prefs.volumeSpeed,
            subordinate = true
        ) { App.prefs.volumeSpeed = it }
        listOfNotNull(volumeActionRow, volumeInvertRow, volumeHoldRow, volumeSpeedRow)
            .forEach { setRowGated(it, App.prefs.volumeKeys) }

        section(R.string.settings_data)
        addSwitch(
            R.string.confirm_delete,
            R.string.confirm_delete_desc,
            App.prefs.confirmDelete
        ) { App.prefs.confirmDelete = it }
        addSwitch(
            R.string.incognito,
            R.string.incognito_desc,
            App.prefs.incognito
        ) { enabled ->
            App.prefs.incognito = enabled
            if (enabled) {
                try {
                    getSystemService(ShortcutManager::class.java)?.dynamicShortcuts = emptyList()
                } catch (_: Throwable) {
                }
            }
        }
        val notifRow = addSwitch(
            R.string.update_notifications,
            R.string.update_notifications_desc,
            App.prefs.updateNotifications
        ) { enabled ->
            if (enabled) {
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    App.prefs.updateNotifications = false
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
                } else {
                    App.prefs.updateNotifications = true
                    UpdateCheckReceiver.schedule(this)
                }
            } else {
                App.prefs.updateNotifications = false
                UpdateCheckReceiver.cancel(this)
            }
        }
        notifSwitch = notifRow.findViewById<Switch>(R.id.settingSwitch)
        addAction(
            R.string.clear_image_cache,
            R.string.clear_image_cache_desc
        ) {
            App.bg {
                ImageLoader.clearDiskCache()
                App.ui { toast(getString(R.string.image_cache_cleared)) }
            }
        }
        addAction(
            R.string.clear_details_cache,
            R.string.clear_details_cache_desc
        ) {
            App.bg {
                App.details.clear()
                App.ui { toast(getString(R.string.details_cache_cleared)) }
            }
        }
        addAction(R.string.storage_title, R.string.storage_desc) {
            startActivity(Intent(this, StorageActivity::class.java))
        }
        addAction(R.string.clear_history_action, R.string.clear_history_desc) {
            confirmClearHistory()
        }
        addAction(R.string.forget_session, R.string.forget_session_desc, danger = true) {
            confirmForgetSession()
        }
        if (resources.getBoolean(R.bool.mihon_enabled)) {
            addAction(R.string.import_mihon, R.string.import_mihon_desc) {
                importMihonExtension()
            }
            addAction(R.string.mihon_store, R.string.mihon_store_desc) {
                startActivity(Intent(this, MihonStoreActivity::class.java))
            }
        }
        addAction(R.string.export_backup, R.string.export_desc) { exportBackup() }
        addAction(R.string.import_backup, R.string.import_desc) { importBackup() }
        addAction(R.string.share_diagnostics, R.string.share_diagnostics_desc) {
            shareDiagnostics()
        }
        addAction(R.string.migrate_source_action, R.string.migrate_source_desc) { pickMigrationSource() }

        section(R.string.settings_advanced)
        addAction(R.string.open_sources, R.string.open_sources_desc) {
            startActivity(Intent(this, SourceActivity::class.java))
        }
        addAction(R.string.reset_settings, R.string.reset_settings_desc, danger = true) {
            confirmReset()
        }
        restyleDividers()

        noMatch = TextView(this).apply {
            text = getString(R.string.no_results)
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.muted))
            textSize = 13f
            setPadding(0, dp(32), 0, dp(32))
            visibility = View.GONE
        }
        content.addView(noMatch)

        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        } catch (_: Throwable) {
            ""
        }
        val footer = TextView(this).apply {
            text = getString(R.string.about_line) +
                if (version.isNotBlank()) "\nVersion $version" else ""
            setTextColor(getColor(R.color.faint))
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, dp(28), 0, dp(8))
        }
        (currentRecord?.page ?: content).addView(footer)
    }

    /**
     * Lite: barebones settings only — sources + NSFW switch, importing
     * settings/library from the full app (also automatic on first launch),
     * clearing the cover cache, and the app version. Deliberately contains
     * no notifications/update scheduling, Mihon import, migration, stats or
     * appearance/reader/layout customization.
     */
    private fun buildLiteSettings() {
        addSection("Sources")
        addAction(getString(R.string.open_sources), "Change the active source.") {
            startActivity(Intent(this, SourceActivity::class.java))
        }
        addSwitch(
            "Show NSFW sources",
            "Include adult sources in the source list.",
            App.prefs.nsfw
        ) { enabled -> App.prefs.nsfw = enabled }

        if (isLiquid()) buildLiquidGlassSection()

        // Automatic on first launch (see App.onCreate); this row re-imports
        // on demand or after installing the full app later.
        addSection(getString(R.string.import_from_mangaflow))
        addAction(
            R.string.import_from_mangaflow,
            R.string.import_from_mangaflow_desc
        ) { confirmImportFromStandard() }
        addAction(R.string.import_backup, R.string.import_desc) { importBackup() }

        addSection(getString(R.string.storage_title))
        addAction(R.string.clear_image_cache, R.string.clear_image_cache_desc) {
            App.bg {
                ImageLoader.clearDiskCache()
                App.ui { toast(getString(R.string.image_cache_cleared)) }
            }
        }

        addSection(getString(R.string.about))
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        } catch (_: Throwable) {
            ""
        }
        val about = TextView(this).apply {
            text = getString(R.string.about_line) +
                if (version.isNotBlank()) "\nVersion $version" else ""
            setTextColor(getColor(R.color.faint))
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(24))
        }
        (currentRecord?.page ?: content).addView(about)
        restyleDividers()
    }

    /**
     * MangaFlow Liquid only: live controls for the LiquidDroid glass material
     * (appearance, transparency, refraction, adaptive color, diffusion and
     * haptics). Every change is pushed to the running chrome immediately so
     * the dock, switches, segments and sliders re-render in place.
     */
    private fun buildLiquidGlassSection() {
        addSection(getString(R.string.liquid_glass))
        addChoice(
            R.string.glass_appearance,
            R.string.glass_appearance_desc,
            listOf(
                Choice(Prefs.GLASS_SYSTEM, R.string.glass_system),
                Choice(Prefs.GLASS_LIGHT, R.string.glass_light),
                Choice(Prefs.GLASS_DARK, R.string.glass_dark)
            ),
            App.prefs.glassAppearance
        ) { value ->
            if (value != App.prefs.glassAppearance) {
                App.prefs.glassAppearance = value
                LiquidBridge.chrome?.refreshGlassSettings()
            }
        }
        addSwitch(
            R.string.glass_reduce_transparency,
            R.string.glass_reduce_transparency_desc,
            App.prefs.glassReducedTransparency
        ) { enabled ->
            App.prefs.glassReducedTransparency = enabled
            LiquidBridge.chrome?.refreshGlassSettings()
        }
        addSwitch(
            R.string.glass_refraction,
            R.string.glass_refraction_desc,
            App.prefs.glassRefraction
        ) { enabled ->
            App.prefs.glassRefraction = enabled
            LiquidBridge.chrome?.refreshGlassSettings()
        }
        addSwitch(
            R.string.glass_adaptive_color,
            R.string.glass_adaptive_color_desc,
            App.prefs.glassAdaptiveColor
        ) { enabled ->
            App.prefs.glassAdaptiveColor = enabled
            LiquidBridge.chrome?.refreshGlassSettings()
        }
        addSlider(
            title = R.string.glass_diffusion,
            desc = R.string.glass_diffusion_desc,
            value = App.prefs.glassDiffusion,
            min = 0f,
            max = 1f,
            valueText = { v ->
                getString(R.string.glass_percent_value, (v * 100f).roundToInt())
            },
            keywords = "diffusion blur glass"
        ) { v ->
            App.prefs.glassDiffusion = v
            LiquidBridge.chrome?.refreshGlassSettings()
        }
        addSwitch(
            R.string.glass_haptics,
            R.string.glass_haptics_desc,
            App.prefs.glassHaptics
        ) { enabled ->
            App.prefs.glassHaptics = enabled
            LiquidBridge.chrome?.refreshGlassSettings()
        }
    }

    private fun buildSearch(clear: ImageButton) {
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                clear.visible(!s.isNullOrBlank())
                filter(s?.toString().orEmpty())
            }
        })
        clear.setOnClickListener {
            search.setText("")
            scroll.scrollTo(0, 0)
            hideKeyboard(search)
        }
        clear.pressScale(0.9f)
    }

    private fun filter(raw: String) {
        if (!::noMatch.isInitialized) return
        val query = raw.trim().lowercase()
        val visibleRecords = HashSet<SectionRecord>()
        var firstMatch: View? = null
        for (row in rows) {
            val match = query.isBlank() || row.text.lowercase().contains(query)
            row.view.visible(match)
            if (match) {
                visibleRecords.add(row.record)
                if (firstMatch == null) firstMatch = row.view
            }
        }
        if (query.isBlank()) {
            lastSearchAnchor = null
            for (rec in sectionRecords) {
                rec.header.visible(true)
                rec.panel.visible(true)
            }
            if (isWide) {
                applySelectedSection()
            } else {
                for (rec in sectionRecords) rec.page.visible(true)
            }
        } else {
            for (rec in sectionRecords) {
                rec.page.visible(true)
                val show = rec in visibleRecords
                rec.header.visible(show)
                rec.panel.visible(show)
            }
            if (isWide) styleRail(-1)
        }
        restyleDividers()
        noMatch.text = getString(R.string.settings_no_match, raw.trim())
        noMatch.visible(query.isNotBlank() && visibleRecords.isEmpty())
        if (query.isNotBlank()) {
            val anchor = firstMatch
            if (anchor != null && anchor !== lastSearchAnchor) {
                lastSearchAnchor = anchor
                // Land on the first matching row, not the top of the list.
                scroll.post {
                    val target = absTop(anchor, content) - dp(4)
                    scroll.scrollTo(0, target.coerceAtLeast(0))
                }
            }
            if (anchor == null) lastSearchAnchor = null
        }
    }

    private fun absTop(view: View, ancestor: View): Int {
        var top = 0
        var current: View? = view
        while (current != null && current !== ancestor) {
            top += current.top
            current = current.parent as? View
        }
        return top
    }

    private fun styleRail(selected: Int) {
        for ((i, rec) in sectionRecords.withIndex()) {
            val active = i == selected
            rec.railBar.visible(active)
            rec.railLabel.setTextColor(getColor(if (active) R.color.text else R.color.muted))
        }
    }

    private fun applySelectedSection() {
        if (!isWide || sectionRecords.isEmpty()) return
        val indexChanged = appliedSection != selectedSection
        for ((i, rec) in sectionRecords.withIndex()) {
            rec.page.visible(i == selectedSection)
        }
        appliedSection = selectedSection
        if (indexChanged) {
            sectionRecords.getOrNull(selectedSection)?.page?.enterUp(distance = 6, duration = 240)
        }
        styleRail(selectedSection)
        restyleDividers()
        scroll.scrollTo(0, 0)
    }

    private fun selectSection(index: Int) {
        selectedSection = index
        if (::search.isInitialized && !search.text.isNullOrBlank()) {
            // Clearing the query re-applies the selected page via filter().
            search.setText("")
        } else if (isWide) {
            applySelectedSection()
        }
    }

    private fun section(title: Int) = addSection(getString(title))

    private fun addSection(sectionTitle: String) {
        val isFirst = sectionRecords.isEmpty()
        val header = TextView(this, null, 0, R.style.Text_MangaFlow_Label).apply {
            text = sectionTitle.uppercase()
            setTextColor(attrColor(R.attr.accent))
            letterSpacing = 0.08f
            setPaddingRelative(
                dp(12),
                if (isFirst) dp(12) else dp(28),
                0,
                dp(8)
            )
        }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        content.addView(
            page,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        page.addView(
            header,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_panel)
            elevation = 0f
            setPadding(0, 0, 0, 0)
        }
        page.addView(
            panel,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        val railBar = View(this).apply {
            setBackgroundColor(attrColor(R.attr.accent))
            visibility = View.GONE
        }
        val railLabel = TextView(this).apply {
            text = sectionTitle
            textSize = 15f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val railItem = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(resources.getDimensionPixelSize(R.dimen.space_lg), 0, 0, 0)
            isClickable = true
            isFocusable = true
        }
        railItem.addView(
            railBar,
            LinearLayout.LayoutParams(dp(4), dp(24)).apply { marginEnd = dp(12) }
        )
        railItem.addView(
            railLabel,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        val index = sectionRecords.size
        railItem.setOnClickListener { it.tickHaptic(); selectSection(index) }
        rail.addView(
            railItem,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52))
        )
        val record = SectionRecord(header, page, panel, railItem, railBar, railLabel)
        sectionRecords.add(record)
        currentRecord = record
    }

    /** Per panel: sole/first/last visible rows get panel-corner ripples; middles a divider. */
    private fun restyleDividers() {
        for (rec in sectionRecords) {
            val shown = rec.rows.filter { it.isShown }
            shown.forEachIndexed { i, row ->
                row.setBackgroundResource(
                    when {
                        shown.size == 1 -> R.drawable.bg_panel_row_sole
                        i == 0 -> R.drawable.bg_panel_row_top
                        i == shown.lastIndex -> R.drawable.bg_panel_row_bottom
                        else -> R.drawable.bg_row_divider
                    }
                )
            }
        }
    }

    private fun setRowGated(row: View, enabled: Boolean) {
        row.alpha = if (enabled) 1f else 0.45f
        row.setOnClickListener(if (enabled) row.tag as? View.OnClickListener else null)
        // The liquid layout replaces the Switch widget with a host container,
        // so resolve the widget defensively before touching it.
        (row.findViewById(R.id.settingSwitch) as? Switch)?.isEnabled = enabled
        row.findViewById<View>(R.id.settingSwitchHost)?.isEnabled = enabled
        row.findViewById<View>(R.id.settingSliderHost)?.let { host ->
            host.isEnabled = enabled
            (host as? ViewGroup)?.let { group ->
                for (i in 0 until group.childCount) group.getChildAt(i).isEnabled = enabled
            }
        }
        row.findViewById<View>(R.id.settingSlider)?.isEnabled = enabled
        row.findViewById<ViewGroup>(R.id.choiceRow)?.let { group ->
            for (i in 0 until group.childCount) group.getChildAt(i).isEnabled = enabled
        }
    }

    private fun addSwitch(
        title: Int,
        desc: Int,
        value: Boolean,
        subordinate: Boolean = false,
        onChange: (Boolean) -> Unit
    ): View = addSwitch(getString(title), getString(desc), value, subordinate, onChange)

    private fun addSwitch(
        title: String,
        desc: String,
        value: Boolean,
        subordinate: Boolean = false,
        onChange: (Boolean) -> Unit
    ): View {
        val view = layoutInflater.inflate(
            R.layout.item_settings_switch,
            currentRecord?.panel ?: content,
            false
        )
        view.findViewById<TextView>(R.id.settingTitle).text = title
        view.findViewById<TextView>(R.id.settingDesc).text = desc
        val liquid = LiquidBridge.chrome
        if (isLiquid() && liquid != null) {
            // LiquidDroid glass switch in place of the platform Switch. The
            // row itself keeps driving the toggle so the whole row stays
            // tappable exactly like the stock layout.
            val host = view.findViewById<FrameLayout>(R.id.settingSwitchHost)
            val handle = liquid.createSwitch(this, value) { checked ->
                onChange(checked)
            }
            host.addView(
                handle.view,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )
            val listener = View.OnClickListener { handle.toggle() }
            view.setOnClickListener(listener)
            view.tag = listener
        } else {
            val toggle = view.findViewById<Switch>(R.id.settingSwitch)
            toggle.isChecked = value
            toggle.setOnCheckedChangeListener { _, checked ->
                toggle.tickHaptic()
                onChange(checked)
            }
            val listener = View.OnClickListener { toggle.isChecked = !toggle.isChecked }
            view.setOnClickListener(listener)
            view.tag = listener
        }
        if (subordinate) {
            view.setPaddingRelative(
                view.paddingStart + dp(12),
                view.paddingTop,
                view.paddingEnd,
                view.paddingBottom
            )
        }
        addRow(view, title, desc)
        return view
    }

    private fun addChoice(
        title: Int,
        desc: Int,
        options: List<Choice>,
        current: String,
        subordinate: Boolean = false,
        onSelect: (String) -> Unit
    ): View {
        val view = layoutInflater.inflate(
            R.layout.item_settings_choice,
            currentRecord?.panel ?: content,
            false
        )
        view.findViewById<TextView>(R.id.settingTitle).setText(title)
        view.findViewById<TextView>(R.id.settingDesc).setText(desc)
        val track = view.findViewById<FrameLayout>(R.id.choiceTrack)
        val indicator = view.findViewById<View>(R.id.choiceIndicator)
        val row = view.findViewById<LinearLayout>(R.id.choiceRow)
        var selected = current
        val liquid = LiquidBridge.chrome
        if (isLiquid() && liquid != null) {
            // LiquidDroid glass segments replace the drawn pill track. The
            // host lives inside choiceRow so setRowGated() still disables it.
            indicator.visible(false)
            track.setBackgroundResource(0)
            row.gravity = Gravity.CENTER_VERTICAL
            val handle = liquid.createSegments(
                this,
                options.map { it.value to getString(it.label) },
                current
            ) { value ->
                selected = value
                onSelect(value)
            }
            row.addView(
                handle.view,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            if (subordinate) {
                view.setPaddingRelative(
                    view.paddingStart + dp(12),
                    view.paddingTop,
                    view.paddingEnd,
                    view.paddingBottom
                )
            }
            addRow(
                view,
                getString(title),
                getString(desc),
                options.joinToString(" ") { getString(it.label) }
            )
            return view
        }
        val segments = mutableListOf<TextView>()
        for (option in options) {
            val segment = TextView(this).apply {
                text = getString(option.label)
                textSize = 13f
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                isClickable = true
                isFocusable = true
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            row.addView(
                segment,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            )
            segments.add(segment)
        }
        fun place(animate: Boolean) {
            val index = options.indexOfFirst { it.value == selected }.coerceAtLeast(0)
            for ((i, segment) in segments.withIndex()) {
                val active = i == index
                segment.isSelected = active
                if (Build.VERSION.SDK_INT >= 30) {
                    segment.stateDescription =
                        if (active) getString(R.string.state_selected) else null
                }
                segment.setTextColor(
                    if (active) getColor(R.color.text)
                    else getColor(R.color.muted)
                )
            }
            if (track.width == 0) return
            val segWidth = (track.width - dp(8)) / options.size
            indicator.layoutParams = indicator.layoutParams.apply {
                width = segWidth
                height = track.height - dp(8)
            }
            val target = index * segWidth.toFloat()
            if (animate) indicator.slideXTo(target) else indicator.translationX = target
        }
        segments.forEachIndexed { i, segment ->
            segment.setOnClickListener {
                if (selected == options[i].value) return@setOnClickListener
                selected = options[i].value
                it.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                onSelect(options[i].value)
                place(true)
            }
        }
        var measured = 0
        track.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (track.width != measured) {
                measured = track.width
                place(false)
            }
        }
        track.post { place(false) }
        if (subordinate) {
            view.setPaddingRelative(
                view.paddingStart + dp(12),
                view.paddingTop,
                view.paddingEnd,
                view.paddingBottom
            )
        }
        addRow(view, getString(title), getString(desc), options.joinToString(" ") { getString(it.label) })
        return view
    }

    /**
     * A titled slider row. Liquid build hosts a LiquidDroid LiquidSlider;
     * every other build (and a failed chrome) uses the stock SeekBar.
     */
    private fun addSlider(
        title: Int,
        desc: Int,
        value: Float,
        min: Float,
        max: Float,
        valueText: (Float) -> String,
        keywords: String = "",
        onChange: (Float) -> Unit
    ): View {
        val view = layoutInflater.inflate(
            R.layout.item_settings_slider,
            currentRecord?.panel ?: content,
            false
        )
        view.findViewById<TextView>(R.id.settingTitle).setText(title)
        view.findViewById<TextView>(R.id.settingDesc).setText(desc)
        val valueView = view.findViewById<TextView>(R.id.settingSliderValue)
        valueView.text = valueText(value)
        val bar = view.findViewById<SeekBar>(R.id.settingSlider)
        val host: FrameLayout? = view.findViewById(R.id.settingSliderHost)
        val liquid = LiquidBridge.chrome
        if (isLiquid() && liquid != null && host != null) {
            bar.visible(false)
            val handle = liquid.createSlider(this, value, min, max) { v ->
                valueView.text = valueText(v)
                onChange(v)
            }
            host.addView(
                handle.view,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        } else {
            bar.visible(true)
            bar.max = 1000
            bar.progress = if (max > min) {
                (((value - min) / (max - min)) * 1000f).roundToInt().coerceIn(0, 1000)
            } else {
                0
            }
            bar.contentDescription = getString(title)
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val v = min + (max - min) * (progress / 1000f)
                    valueView.text = valueText(v)
                    if (fromUser) onChange(v)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        addRow(view, getString(title), getString(desc), keywords)
        return view
    }

    private fun addAccent(
        current: String,
        colors: List<Triple<String, Int, Int>>,
        onSelect: (String) -> Unit
    ) {
        val view = layoutInflater.inflate(
            R.layout.item_settings_accent,
            currentRecord?.panel ?: content,
            false
        )
        val accentEnabled = App.prefs.themeMode != Prefs.THEME_MONO
        if (!accentEnabled) view.alpha = 0.45f
        view.findViewById<TextView>(R.id.settingTitle).setText(R.string.accent_color)
        view.findViewById<TextView>(R.id.settingDesc).setText(R.string.accent_desc)
        val row = view.findViewById<LinearLayout>(R.id.accentRow)
        var selected = current
        val holders = mutableListOf<Triple<View, ImageView, TextView>>()
        val items = mutableListOf<View>()
        fun styleAccent() {
            for ((i, holder) in holders.withIndex()) {
                val active = colors[i].first == selected
                items[i].isSelected = active
                if (Build.VERSION.SDK_INT >= 30) {
                    items[i].stateDescription =
                        if (active) getString(R.string.state_selected) else null
                }
                (holder.first.background as? GradientDrawable)?.setStroke(
                    dp(if (active) 2 else 1),
                    if (active) getColor(R.color.text) else 0x26FFFFFF.toInt()
                )
                holder.second.visible(active)
                holder.third.setTextColor(
                    if (active) getColor(R.color.text) else getColor(R.color.muted)
                )
            }
        }
        for ((value, label, color) in colors) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                contentDescription = getString(R.string.accent_swatch, getString(label))
            }
            val frame = FrameLayout(this)
            val circle = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                }
            }
            val check = ImageView(this).apply {
                setImageResource(R.drawable.ic_check)
                imageTintList = android.content.res.ColorStateList.valueOf(
                    getColor(R.color.accent_ink)
                )
            }
            frame.addView(circle, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER))
            frame.addView(check, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            item.addView(
                frame,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44))
            )
            val text = TextView(this).apply {
                this.text = getString(label)
                textSize = 11f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, 0)
            }
            item.addView(text)
            row.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            item.pressScale(0.94f)
            if (accentEnabled) {
                item.setOnClickListener {
                    if (selected == value) return@setOnClickListener
                    selected = value
                    it.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    onSelect(value)
                    styleAccent()
                }
            }
            holders.add(Triple(circle, check, text))
            items.add(item)
        }
        styleAccent()
        addRow(
            view,
            getString(R.string.accent_color),
            getString(R.string.accent_desc),
            colors.joinToString(" ") { getString(it.second) }
        )
    }

    private fun addAction(
        title: Int,
        desc: Int,
        danger: Boolean = false,
        onClick: () -> Unit
    ) = addAction(getString(title), getString(desc), danger, onClick)

    private fun addAction(
        title: String,
        desc: String,
        danger: Boolean = false,
        onClick: () -> Unit
    ) {
        val view = layoutInflater.inflate(
            R.layout.item_settings_action,
            currentRecord?.panel ?: content,
            false
        )
        val titleView = view.findViewById<TextView>(R.id.settingTitle)
        titleView.text = title
        if (danger) {
            titleView.setTextColor(attrColor(R.attr.warn))
            view.findViewById<TextView>(R.id.settingChevron)
                .setTextColor(attrColor(R.attr.warn))
        }
        view.findViewById<TextView>(R.id.settingDesc).text = desc
        view.setOnClickListener { onClick() }
        addRow(view, title, desc)
    }

    private fun addRow(view: View, title: String, desc: String, keywords: String = "") {
        val record = currentRecord ?: sectionRecords.lastOrNull() ?: return
        view.foreground = null
        view.setBackgroundResource(R.drawable.bg_row_divider)
        record.panel.addView(view)
        record.rows.add(view)
        rows.add(
            SearchRow(
                view = view,
                record = record,
                text = record.header.text.toString() + " " + title + " " +
                    desc + " " + keywords
            )
        )
    }

    private fun confirmClearHistory() {
        val run = {
            App.library.clearHistory()
            toast(getString(R.string.history_cleared))
        }
        if (!App.prefs.confirmDelete) {
            run()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.clear_history)
            .setMessage(R.string.clear_history_confirm)
            .setPositiveButton(R.string.clear_history) { _, _ -> run() }
            .setNegativeButton(R.string.cancel, null)
            .show().withBlurBehind()
    }

    private fun confirmForgetSession() {
        AlertDialog.Builder(this)
            .setTitle(R.string.forget_session)
            .setMessage(R.string.forget_session_message)
            .setPositiveButton(R.string.forget_session) { _, _ ->
                App.bg {
                    App.library.clearHistory()
                    App.library.clearReadingLog()
                    App.library.clearReadChapters()
                    App.prefs.recentSearches = emptyList()
                    App.details.clear()
                    ImageLoader.clearDiskCache()
                    try {
                        getSystemService(ShortcutManager::class.java)
                            ?.dynamicShortcuts = emptyList()
                    } catch (_: Throwable) {
                    }
                    App.ui { toast(getString(R.string.forget_session_done)) }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show().withBlurBehind()
    }

    private fun confirmReset() {
        if (lite) return
        AlertDialog.Builder(this)
            .setTitle(R.string.reset_settings)
            .setMessage(R.string.reset_confirm)
            .setPositiveButton(R.string.reset_settings) { _, _ ->
                App.prefs.resetSettings()
                UpdateCheckReceiver.cancel(this)
                MOTION_ENABLED = android.animation.ValueAnimator.areAnimatorsEnabled()
                toast(getString(R.string.reset_done))
                restartApp()
            }
            .setNegativeButton(R.string.cancel, null)
            .show().withBlurBehind()
    }

    private fun restartApp() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
    }

    private fun shareDiagnostics() {
        val report = Diagnostics.buildReport(this)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.share_diagnostics))
            putExtra(Intent.EXTRA_TEXT, report)
        }
        startActivity(Intent.createChooser(send, getString(R.string.share_with)))
    }

    private fun importMihonExtension() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(
                    Intent.EXTRA_MIME_TYPES,
                    arrayOf(
                        "application/vnd.android.package-archive",
                        "application/octet-stream",
                        "application/zip"
                    )
                )
            },
            REQ_IMPORT_MIHON
        )
    }

    private fun importMihonFrom(uri: Uri) {
        val busy = showBusyDialog()
        App.bg {
            val result = runCatching {
                MihonExtensionLoader.importFromUri(this@SettingsActivity, uri)
            }.getOrElse {
                MihonExtensionLoader.ImportResult.Failed(it.message ?: "Import failed")
            }
            when (result) {
                is MihonExtensionLoader.ImportResult.NeedsTrust -> App.ui {
                    dismissBusy(busy)
                    AlertDialog.Builder(this@SettingsActivity)
                        .setTitle(R.string.import_mihon_trust_title)
                        .setMessage(
                            getString(
                                R.string.import_mihon_trust_msg,
                                result.label,
                                result.packageName,
                                result.fingerprintSha256
                            )
                        )
                        .setPositiveButton(R.string.trust) { _, _ ->
                            trustMihonExtension(result.fingerprintSha256, uri)
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .show().withBlurBehind()
                }
                is MihonExtensionLoader.ImportResult.Success -> App.ui {
                    dismissBusy(busy)
                    toast(getString(R.string.import_mihon_ok))
                }
                is MihonExtensionLoader.ImportResult.Rejected -> App.ui {
                    dismissBusy(busy)
                    toast(getString(R.string.import_mihon_rejected))
                }
                is MihonExtensionLoader.ImportResult.Failed -> App.ui {
                    dismissBusy(busy)
                    toast(getString(R.string.import_mihon_failed))
                }
            }
        }
    }

    private fun trustMihonExtension(fingerprintSha256: String, uri: Uri) {
        val busy = showBusyDialog()
        App.bg {
            MihonExtensionLoader.trust(this@SettingsActivity, fingerprintSha256)
            val result = runCatching {
                MihonExtensionLoader.importFromUri(this@SettingsActivity, uri)
            }.getOrElse {
                MihonExtensionLoader.ImportResult.Failed(it.message ?: "Import failed")
            }
            val ok = result is MihonExtensionLoader.ImportResult.Success
            App.ui {
                dismissBusy(busy)
                toast(getString(if (ok) R.string.import_mihon_ok else R.string.import_mihon_failed))
            }
        }
    }

    private fun exportBackup() {
        startActivityForResult(
            Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, "mangaflow-backup.json")
            },
            REQ_EXPORT
        )
    }

    private fun importBackup() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            },
            REQ_IMPORT
        )
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (resources.getBoolean(R.bool.lite_enabled)) return
        if (requestCode != REQ_NOTIF) return
        val granted = grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        if (granted) {
            App.prefs.updateNotifications = true
            // Fires the listener (which schedules) only if the switch was off;
            // it is usually already on from the tap that requested permission,
            // so also schedule directly. schedule() replaces the alarm, so a
            // possible double-schedule is harmless.
            notifSwitch?.isChecked = true
            UpdateCheckReceiver.schedule(this)
        } else {
            // Setting isChecked=false fires the listener (pref=false + cancel);
            // set both here too in case the switch was already off (no refire).
            App.prefs.updateNotifications = false
            UpdateCheckReceiver.cancel(this)
            notifSwitch?.isChecked = false
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        // Lite has no export/Mihon/migration flows, but backup-FILE import
        // works there too (same transfer JSON Standard exports, so a file
        // dropped from the full app lands here even across signing keys).
        if (resources.getBoolean(R.bool.lite_enabled) && requestCode != REQ_IMPORT) return
        if (resultCode != RESULT_OK) return
        if (requestCode == REQ_MIGRATE_TARGET) {
            val target = data?.getStringExtra(SourceActivity.EXTRA_PICKED_SOURCE)
            if (!target.isNullOrBlank()) confirmMigration(target)
            return
        }
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_EXPORT -> exportTo(uri)
            REQ_IMPORT -> confirmImport(uri)
            REQ_IMPORT_MIHON -> importMihonFrom(uri)
        }
    }

    /** Non-cancelable spinner for background work with no progress of its own. */
    private fun showBusyDialog(): AlertDialog {
        val bar = ProgressBar(this).apply {
            setPadding(dp(24), dp(28), dp(24), dp(28))
        }
        return AlertDialog.Builder(this)
            .setTitle(R.string.loading)
            .setView(bar)
            .setCancelable(false)
            .show().withBlurBehind()
    }

    private fun dismissBusy(dialog: AlertDialog?) {
        if (dialog?.isShowing == true) dialog.dismiss()
    }

    private fun confirmImportFromStandard() {
        AlertDialog.Builder(this)
            .setTitle(R.string.import_from_mangaflow)
            .setMessage(R.string.import_from_mangaflow_confirm)
            .setPositiveButton(R.string.import_backup) { _, _ -> importFromStandardNow() }
            .setNegativeButton(R.string.cancel, null)
            .show().withBlurBehind()
    }

    private fun importFromStandardNow() {
        val busy = showBusyDialog()
        App.bg {
            val result = SettingsTransfer.importFromStandard(this@SettingsActivity)
            App.ui {
                dismissBusy(busy)
                when {
                    result >= 0 -> {
                        SettingsTransfer.markAutoImported(this@SettingsActivity)
                        toast(getString(R.string.backup_restored, result))
                        recreate()
                    }
                    result == -2 -> toast(getString(R.string.import_from_mangaflow_missing))
                    else -> toast(getString(R.string.import_from_mangaflow_failed))
                }
            }
        }
    }

    private fun exportTo(uri: Uri) {
        val busy = showBusyDialog()
        App.bg {
            val json = SettingsTransfer.snapshotJson(this@SettingsActivity)
            val ok = try {
                contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) } != null
            } catch (_: Exception) {
                false
            }
            App.ui {
                dismissBusy(busy)
                toast(getString(if (ok) R.string.backup_saved else R.string.backup_failed))
            }
        }
    }

    private fun confirmImport(uri: Uri) {
        AlertDialog.Builder(this)
            .setTitle(R.string.import_backup)
            .setMessage(R.string.import_confirm)
            .setPositiveButton(R.string.import_backup) { _, _ -> importFrom(uri) }
            .setNegativeButton(R.string.cancel, null)
            .show().withBlurBehind()
    }

    private fun importFrom(uri: Uri) {
        val busy = showBusyDialog()
        App.bg {
            val text = try {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                    val builder = StringBuilder()
                    val buffer = CharArray(8192)
                    while (true) {
                        val read = reader.read(buffer)
                        if (read < 0) break
                        builder.append(buffer, 0, read)
                        if (builder.length > 10_000_001) return@use null
                    }
                    builder.toString()
                }
            } catch (_: Exception) {
                null
            }
            val count = if (text != null) {
                SettingsTransfer.applySnapshotJson(this@SettingsActivity, text)
            } else {
                -1
            }
            App.ui {
                dismissBusy(busy)
                toast(
                    if (count >= 0) getString(R.string.backup_restored, count)
                    else getString(R.string.backup_failed)
                )
            }
        }
    }

    private fun safeSourceName(sourceId: String): String =
        if (MihonAdapter.isMihonSource(sourceId)) {
            MihonExtensionLoader.sourceById(sourceId)?.name
                ?: sourceId.removePrefix("mihon:").substringBefore('#')
        } else {
            try {
                Engine.sourceName(sourceId)
            } catch (_: Throwable) {
                sourceId.substringAfter(':').lowercase().replace('_', ' ')
                    .replaceFirstChar { it.uppercase() }
            }
        }

    private fun pickMigrationSource() {
        val busy = showBusyDialog()
        App.bg {
            val labels = SourceMigrator.sourcesWithTitles()
                .filter { !MihonAdapter.isMihonSource(it.sourceId) }
                .map { safeSourceName(it.sourceId) to it }
            App.ui {
                dismissBusy(busy)
                if (labels.isEmpty()) {
                    toast(getString(R.string.migrate_no_titles))
                    return@ui
                }
                AlertDialog.Builder(this)
                    .setTitle(R.string.migrate_pick_old)
                    .setItems(labels.map { "${it.first} (${it.second.titleCount})" }.toTypedArray()) { _, which ->
                        val picked = labels[which].second
                        migrationOldSource = picked.sourceId
                        migrationOldCount = picked.titleCount
                        startActivityForResult(
                            Intent(this, SourceActivity::class.java)
                                .putExtra(SourceActivity.EXTRA_PICK_MODE, true),
                            REQ_MIGRATE_TARGET
                        )
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show().withBlurBehind()
            }
        }
    }

    private fun confirmMigration(targetId: String) {
        val old = migrationOldSource ?: return
        if (targetId == old) {
            toast(getString(R.string.migrate_same_source))
            return
        }
        val busy = showBusyDialog()
        App.bg {
            val known = runCatching { Engine.isKnown(targetId) }.getOrDefault(false)
            val oldName = safeSourceName(old)
            val targetName = safeSourceName(targetId)
            App.ui {
                dismissBusy(busy)
                if (!known) {
                    toast(getString(R.string.migrate_target_failed))
                    return@ui
                }
                AlertDialog.Builder(this)
                    .setTitle(R.string.migrate_source_action)
                    .setMessage(getString(R.string.migrate_confirm, oldName, targetName, migrationOldCount))
                    .setPositiveButton(R.string.migrate_start) { _, _ -> runMigration(old, targetId) }
                    .setNegativeButton(R.string.cancel, null)
                    .show().withBlurBehind()
            }
        }
    }

    private fun runMigration(oldSourceId: String, targetSourceId: String) {
        val text = TextView(this).apply {
            textSize = 14f
            setTextColor(getColor(R.color.text))
            setPadding(dp(24), dp(12), dp(24), dp(8))
        }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = migrationOldCount.coerceAtLeast(1)
        }
        bar.progressDrawable = getDrawable(R.drawable.bg_accent_bar)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(12))
            addView(text)
            addView(
                bar,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    leftMargin = dp(24)
                    rightMargin = dp(24)
                }
            )
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.migrate_source_action)
            .setView(box)
            .setCancelable(false)
            .setNegativeButton(R.string.cancel) { _, _ -> SourceMigrator.cancel() }
            .show().withBlurBehind()
        App.bg {
            val result = try {
                SourceMigrator.migrate(oldSourceId, targetSourceId) { done, total, title ->
                App.ui {
                    val shownTotal = total.coerceAtLeast(1)
                    text.text = getString(
                        R.string.migrate_progress,
                        (done + 1).coerceAtMost(shownTotal),
                        shownTotal,
                        title
                    )
                    bar.max = shownTotal
                    bar.progress = done
                }
            }
            } catch (_: Throwable) {
                MigrationResult(0, 0, migrationOldCount, false, 0)
            }
            App.ui {
                dialog.dismiss()
                if (result.migrated > 0) App.prefs.setSourceRemap(oldSourceId, targetSourceId)
                toast(
                    when {
                        result.cancelled -> getString(R.string.migrate_cancelled, result.migrated)
                        result.migrated == 0 && result.failed > 0 && result.unmatched == 0 ->
                            getString(R.string.migrate_target_failed)
                        else -> getString(
                            R.string.migrate_done,
                            result.migrated,
                            result.unmatched + result.failed
                        )
                    }
                )
            }
        }
    }

    private companion object {
        const val REQ_EXPORT = 41
        const val REQ_IMPORT = 42
        const val REQ_MIGRATE_TARGET = 43
        const val REQ_NOTIF = 44
        const val REQ_IMPORT_MIHON = 45
    }
}
