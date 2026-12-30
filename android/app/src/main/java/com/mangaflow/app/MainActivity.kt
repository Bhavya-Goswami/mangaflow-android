package com.mangaflow.app
import com.mangaflow.app.mihon.MihonAdapter
import com.mangaflow.app.mihon.MihonExtensionLoader

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.HapticFeedbackConstants
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.widget.GridView
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.graphics.drawable.GradientDrawable
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.RadioGroup
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import com.nyora.hasan72341.shared.model.Manga
import java.text.Normalizer

class MainActivity : Activity() {

    private companion object {
        private const val SMART_CATCHUP = "smart_catchup"
        private const val SMART_ALMOST = "smart_almost_done"
        private const val SMART_DORMANT = "smart_dormant"
    }

    private enum class Tab { LIBRARY, BROWSE, HISTORY, DOWNLOADS }

    private lateinit var screenTitle: TextView
    private lateinit var btnTopUpdates: ImageButton
    private lateinit var btnTopClear: ImageButton
    private lateinit var btnTopQueue: ImageButton
    private lateinit var btnTopIncognito: ImageButton
    private lateinit var btnTopStats: ImageButton
    private lateinit var btnTopSettings: ImageButton
    private val shelfChips = mutableListOf<TextView>()
    private var shelfLabels: List<String> = emptyList()
    private var shelfCounts: Map<String, Int> = emptyMap()
    private lateinit var shelfTrack: FrameLayout
    private lateinit var shelfIndicator: View
    private lateinit var shelfScroll: HorizontalScrollView
    private lateinit var btnLibraryLayout: ImageButton
    private lateinit var btnClearLibrarySearch: ImageButton
    private lateinit var librarySearchRow: View
    private lateinit var libraryCountLine: TextView
    private var libraryEmptyHint: TextView? = null
    private lateinit var btnLibraryFilter: ImageButton
    private lateinit var filterDot: View
    private lateinit var libraryEmptyWrap: View
    private lateinit var libraryEmptyAction: Button

    private lateinit var libraryTab: View
    private lateinit var browseTab: View
    private lateinit var historyTab: View
    private lateinit var downloadsTab: View

    private lateinit var librarySearch: EditText
    private lateinit var libraryGrid: GridView
    private lateinit var libraryList: ListView
    private lateinit var libraryEmpty: TextView
    private lateinit var resumeFab: ImageButton
    private lateinit var navLibraryIcon: ImageView
    private lateinit var navLibraryLabel: TextView
    private lateinit var navBrowseIcon: ImageView
    private lateinit var navBrowseLabel: TextView
    private lateinit var navHistoryIcon: ImageView
    private lateinit var navHistoryLabel: TextView
    private lateinit var navDownloadsIcon: ImageView
    private lateinit var navDownloadsLabel: TextView
    private lateinit var navBar: LinearLayout
    private lateinit var navPill: View

    private lateinit var browseList: ListView
    private lateinit var browseHeader: View
    private lateinit var featuredCard: View
    private lateinit var featuredBg: ImageView
    private lateinit var featuredTitle: TextView
    private lateinit var featuredAuthor: TextView
    private lateinit var featuredDesc: TextView
    private lateinit var contextBar: View
    private lateinit var sourceCell: View
    private lateinit var sectionTitle: TextView
    private lateinit var sectionMeta: TextView
    private lateinit var footerProgress: ProgressBar
    private lateinit var footerText: TextView
    private lateinit var browseSkeleton: SkeletonView
    private lateinit var emptyPanel: View
    private lateinit var empty: TextView
    private lateinit var emptyHint: TextView
    private lateinit var btnEmptyAction: Button
    private lateinit var sourceChip: TextView
    private lateinit var scopeChip: TextView
    private lateinit var sourceFilterScroll: View
    private lateinit var sourceFilterRow: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var searchRow: View
    private lateinit var searchFieldWrap: View
    private lateinit var searchLauncher: TextView
    private lateinit var btnSearch: ImageButton
    private lateinit var btnClearSearch: ImageButton
    private lateinit var btnBrowseRefresh: ImageButton
    private lateinit var browseFooter: View
    private lateinit var recentScroll: View
    private lateinit var recentRow: LinearLayout

    // Wide-screen (>=840dp) browse preview pane; set only by setupWideBrowsePreview().
    private var previewActive = false
    private var previewGeneration = 0
    private var previewRow: BrowseRow? = null
    private var previewDetails: CachedDetails? = null
    private var previewEmpty: TextView? = null
    private var previewScroll: View? = null
    private var previewCover: ImageView? = null
    private var previewTitle: TextView? = null
    private var previewAuthor: TextView? = null
    private var previewMeta: TextView? = null
    private var previewTags: TextView? = null
    private var previewDesc: TextView? = null
    private var previewChaptersTitle: TextView? = null
    private var previewChapters: LinearLayout? = null
    private var previewOpen: Button? = null
    private var previewRead: Button? = null
    private var previewFavorite: Button? = null
    private var previewSkeleton: SkeletonView? = null

    private lateinit var historyList: ListView
    private lateinit var historyEmpty: TextView
    private lateinit var historyEmptyWrap: View
    private lateinit var btnHistoryEmptyBrowse: Button
    private lateinit var historyHint: TextView

    private lateinit var queueBanner: View
    private lateinit var queueSummary: TextView
    private lateinit var queueBar: ProgressBar
    private lateinit var downloadsList: ListView
    private lateinit var downloadsEmpty: TextView
    private lateinit var downloadsMeta: TextView
    private var downloadsEmptyWrap: View? = null
    private var btnDownloadsEmptyBrowse: Button? = null

    private var tab = Tab.LIBRARY
    private var liquidDock: LiquidChrome.DockHandle? = null
    private val tabScroll = HashMap<Tab, Pair<Int, Int>>()
    private var restoreGen = 0

    private val libraryItems = mutableListOf<StoredManga>()
    private val historyMap = HashMap<String, HistoryEntry>()
    private val searchHaystacks = HashMap<String, String>()
    private var lastRecentKey: String? = null
    private var libraryLoadedOnce = false
    private var lastShortcutKey: String? = null
    private var shortcutPublishGen = 0
    private val searchReloadRunnable = Runnable { reloadLibrary(animateEntrance = false) }

    private val browseItems = mutableListOf<BrowseRow>()
    private val browseRows = mutableListOf<List<BrowseRow>>()
    private var page = 0
    private var hasNext = false
    private var loading = false
    private var appendLoading = false
    private var appendFailed = false
    private var lastAppendFailAt = 0L
    private var browseScrolledDuringLoad = false
    private var query = ""
    private var sourceId = ""
    private var resolvedSourceName: String? = null
    private var browseLoaded = false
    private var browsePins: List<String> = emptyList()
    private var multiSearch = false
    private val sourceBuckets = LinkedHashMap<String, MutableList<BrowseRow>>()
    private val waveBuckets = LinkedHashMap<String, MutableList<BrowseRow>>()
    private val sourcePages = HashMap<String, Int>()
    private val exhaustedSources = HashSet<String>()
    private var appendBase: List<BrowseRow> = emptyList()
    private var waveAppend = false
    private var resultFilter: String? = null
    private var loadGeneration = 0
    private var streamingFailed = 0
    private var searchExpanded = false
    private var displaySignature = ""
    private var navLabelsShown: Boolean? = null
    private var navRail = false
    private var lastNavIcon: android.widget.ImageView? = null
    private var pinchAccum = 1f

    private val libraryEntrance = ItemEntrance()
    private val browseEntrance = ItemEntrance()
    private val historyEntrance = ItemEntrance()
    private val downloadsEntrance = ItemEntrance()
    private var libraryEntrancePrimed = false
    private var historyEntrancePrimed = false
    private var downloadsEntrancePrimed = false
    private var downloadsSignature: Pair<Int, Int>? = null

    private val historyRows = mutableListOf<HistoryRow>()
    private val seriesRows = mutableListOf<SeriesRow>()

    private lateinit var libraryAdapter: LibraryAdapter
    private lateinit var libraryListAdapter: LibraryListAdapter
    private lateinit var browseAdapter: BrowseRowAdapter
    private lateinit var historyAdapter: HistoryAdapter
    private lateinit var downloadsAdapter: DownloadsAdapter

    private val queueListener: () -> Unit = {
        updateQueueBanner()
        if (tab == Tab.DOWNLOADS) {
            val signature = App.downloads.list()
                .let { it.size to it.sumOf { entry -> entry.count } }
            if (signature != downloadsSignature) {
                downloadsSignature = signature
                reloadDownloads()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyAppTheme()
        setContentView(R.layout.activity_main)
        // Replaces android:animateLayoutChanges on these two containers: the
        // XML flag animates even with Reduce Motion on, and Lite's layout copy
        // never had it, so the nav dock and search deck animate differently
        // per flavor. One code path, gated on motion being enabled.
        findViewById<ViewGroup>(R.id.navDock)?.applyMotionLayoutTransition()
        findViewById<ViewGroup>(R.id.searchDeck)?.applyMotionLayoutTransition()
        applySystemInsets()
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) {
                if (!handleBackGesture()) finishAfterTransition()
            }
        }

        screenTitle = findViewById(R.id.screenTitle)
        btnTopUpdates = findViewById(R.id.btnTopUpdates)
        btnTopClear = findViewById(R.id.btnTopClear)
        btnTopQueue = findViewById(R.id.btnTopQueue)
        btnTopIncognito = findViewById(R.id.btnTopIncognito)
        btnTopStats = findViewById(R.id.btnTopStats)
        btnTopSettings = findViewById(R.id.btnTopSettings)

        libraryTab = findViewById(R.id.libraryTab)
        browseTab = findViewById(R.id.browseTab)
        historyTab = findViewById(R.id.historyTab)
        downloadsTab = findViewById(R.id.downloadsTab)

        librarySearch = findViewById(R.id.librarySearch)
        librarySearchRow = findViewById(R.id.librarySearchRow)
        btnClearLibrarySearch = findViewById(R.id.btnClearLibrarySearch)
        btnLibraryLayout = findViewById(R.id.btnLibraryLayout)
        libraryCountLine = findViewById(R.id.libraryCountLine)
        libraryEmptyHint = findViewById<TextView>(R.id.libraryEmptyHint)
        libraryGrid = findViewById(R.id.libraryGrid)
        libraryEmpty = findViewById(R.id.libraryEmpty)
        resumeFab = findViewById(R.id.resumeFab)
        navLibraryIcon = findViewById(R.id.navLibraryIcon)
        navLibraryLabel = findViewById(R.id.navLibraryLabel)
        navBrowseIcon = findViewById(R.id.navBrowseIcon)
        navBrowseLabel = findViewById(R.id.navBrowseLabel)
        navHistoryIcon = findViewById(R.id.navHistoryIcon)
        navHistoryLabel = findViewById(R.id.navHistoryLabel)
        navDownloadsIcon = findViewById(R.id.navDownloadsIcon)
        navDownloadsLabel = findViewById(R.id.navDownloadsLabel)
        navBar = findViewById(R.id.navBar)
        navPill = findViewById(R.id.navPill)

        browseList = findViewById(R.id.browseList)
        browseHeader = layoutInflater.inflate(R.layout.view_browse_hero, browseList, false)
        browseFooter = layoutInflater.inflate(R.layout.view_browse_footer, browseList, false)
        browseList.addHeaderView(browseHeader, null, false)
        browseList.addFooterView(browseFooter, null, false)
        featuredCard = browseHeader.findViewById(R.id.featuredCard)
        featuredBg = browseHeader.findViewById(R.id.featuredBg)
        featuredTitle = browseHeader.findViewById(R.id.featuredTitle)
        featuredAuthor = browseHeader.findViewById(R.id.featuredAuthor)
        featuredDesc = browseHeader.findViewById(R.id.featuredDesc)
        contextBar = browseHeader.findViewById(R.id.contextBar)
        sourceCell = browseHeader.findViewById(R.id.sourceCell)
        sectionTitle = browseHeader.findViewById(R.id.sectionTitle)
        sectionMeta = browseHeader.findViewById(R.id.sectionMeta)
        footerProgress = browseFooter.findViewById(R.id.footerProgress)
        footerText = browseFooter.findViewById(R.id.footerText)
        browseSkeleton = findViewById(R.id.browseSkeleton)
        browseSkeleton.cardMode = true
        emptyPanel = findViewById(R.id.emptyPanel)
        empty = findViewById(R.id.empty)
        emptyHint = findViewById(R.id.emptyHint)
        btnEmptyAction = findViewById(R.id.btnEmptyAction)
        sourceChip = browseHeader.findViewById(R.id.sourceChip)
        scopeChip = browseHeader.findViewById(R.id.scopeChip)
        sourceFilterScroll = browseHeader.findViewById(R.id.sourceFilterScroll)
        sourceFilterRow = browseHeader.findViewById(R.id.sourceFilterRow)
        scopeChip.compoundDrawablesRelative[0]?.setBounds(0, 0, dp(15), dp(15))
        searchInput = findViewById(R.id.searchInput)
        searchRow = findViewById(R.id.searchRow)
        searchFieldWrap = findViewById(R.id.searchFieldWrap)
        searchLauncher = findViewById(R.id.searchLauncher)
        btnSearch = findViewById(R.id.btnSearch)
        btnClearSearch = findViewById(R.id.btnClearSearch)
        btnBrowseRefresh = browseHeader.findViewById(R.id.btnBrowseRefresh)
        recentScroll = findViewById(R.id.recentScroll)
        recentRow = findViewById(R.id.recentRow)
        setupWideBrowsePreview()

        historyList = findViewById(R.id.historyList)
        historyEmpty = findViewById(R.id.historyEmpty)
        historyEmptyWrap = findViewById(R.id.historyEmptyWrap)
        btnHistoryEmptyBrowse = findViewById(R.id.btnHistoryEmptyBrowse)
        historyHint = findViewById(R.id.historyHint)
        historyHint.text = getString(R.string.history_hint_resume_remove)
        btnHistoryEmptyBrowse.setOnClickListener { select(Tab.BROWSE) }
        btnHistoryEmptyBrowse.pressScale()

        queueBanner = findViewById(R.id.queueBanner)
        queueSummary = findViewById(R.id.queueSummary)
        queueBar = findViewById(R.id.queueBar)
        downloadsList = findViewById(R.id.downloadsList)
        downloadsEmpty = findViewById(R.id.downloadsEmpty)
        downloadsMeta = findViewById(R.id.downloadsMeta)
        downloadsEmptyWrap = findViewById<View>(R.id.downloadsEmptyWrap)
        btnDownloadsEmptyBrowse = findViewById<Button>(R.id.btnDownloadsEmptyBrowse)
        btnDownloadsEmptyBrowse?.setOnClickListener { select(Tab.BROWSE) }
        btnDownloadsEmptyBrowse?.pressScale()

        libraryAdapter = LibraryAdapter(
            context = this,
            items = libraryItems,
            historyMap = historyMap,
            entrance = libraryEntrance,
            applyCoverHeight = ::applyCoverHeight,
            onOptions = ::showLibraryOptions
        )
        libraryGrid.adapter = libraryAdapter
        libraryGrid.setOnItemClickListener { _, _, position, _ ->
            val manga = libraryItems.getOrNull(position) ?: return@setOnItemClickListener
            openDetails(manga, downloadedOnly = false)
        }
        libraryGrid.setOnItemLongClickListener { _, _, position, _ ->
            val manga = libraryItems.getOrNull(position) ?: return@setOnItemLongClickListener false
            libraryGrid.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            showLibraryOptions(manga)
            true
        }

        libraryList = findViewById(R.id.libraryList)
        libraryListAdapter = LibraryListAdapter(
            context = this,
            items = libraryItems,
            historyMap = historyMap,
            entrance = libraryEntrance,
            onOptions = ::showLibraryOptions,
            onResume = { openReader(it.manga, it.chapterId, it.chapterUrl, it.chapterTitle, it.page) },
            onMoveToShelf = ::showShelfDialog,
            onTransfer = { m -> transferFlow.start(m.sourceId, m.url, m.title) },
            onUnfavorite = ::confirmUnfavorite
        )
        libraryList.adapter = libraryListAdapter
        libraryList.setOnItemClickListener { _, _, position, _ ->
            val manga = libraryItems.getOrNull(position) ?: return@setOnItemClickListener
            openDetails(manga, downloadedOnly = false)
        }
        libraryList.setOnItemLongClickListener { _, _, position, _ ->
            val manga = libraryItems.getOrNull(position) ?: return@setOnItemLongClickListener false
            libraryList.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            showLibraryOptions(manga)
            true
        }

        librarySearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                btnClearLibrarySearch.visible(!s.isNullOrBlank())
                librarySearch.removeCallbacks(searchReloadRunnable)
                librarySearch.postDelayed(searchReloadRunnable, 120L)
            }
        })
        btnClearLibrarySearch.setOnClickListener {
            // Watcher reloads (deferred 120ms, animateEntrance=false); keep focus/keyboard.
            librarySearch.setText("")
        }
        btnClearLibrarySearch.pressScale(0.9f)
        btnLibraryLayout.setOnClickListener {
            tabScroll.remove(Tab.LIBRARY)
            App.prefs.libraryListView = !App.prefs.libraryListView
            applyDisplayPrefs()
        }
        btnLibraryLayout.pressScale(0.9f)

        browseAdapter = BrowseRowAdapter(
            context = this,
            rows = browseRows,
            entrance = browseEntrance,
            isMultiSearch = { multiSearch },
            prettySource = ::prettySource,
            applyCoverHeight = ::applyCoverHeight,
            onOpen = { item ->
                if (previewActive) updatePreview(item)
                else openDetails(storedManga(item), downloadedOnly = false)
            },
            onOptions = ::showBrowseOptions
        )
        browseList.adapter = browseAdapter
        browseList.setOnScrollListener(object : android.widget.AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: android.widget.AbsListView?, state: Int) = Unit
            override fun onScroll(
                view: android.widget.AbsListView?,
                firstVisibleItem: Int,
                visibleItemCount: Int,
                totalItemCount: Int
            ) {
                if (loading && firstVisibleItem > 0) browseScrolledDuringLoad = true
                if (loading || !hasNext || browseItems.isEmpty()) return
                if (appendFailed && System.currentTimeMillis() - lastAppendFailAt < 30_000L) return
                if (!App.prefs.browseInfinite) return
                if (firstVisibleItem + visibleItemCount >= totalItemCount - 3) {
                    load(page + 1, reset = false, append = true)
                }
            }
        })
        featuredCard.setOnClickListener {
            browseItems.firstOrNull()?.let { row ->
                if (previewActive) updatePreview(row)
                else openDetails(storedManga(row), downloadedOnly = false)
            }
        }
        footerText.setOnClickListener {
            if (loading) return@setOnClickListener
            if (appendFailed || (!App.prefs.browseInfinite && hasNext)) {
                load(page + 1, reset = false, append = true)
            }
        }
        searchLauncher.setOnClickListener { expandSearch() }

        historyAdapter = HistoryAdapter(
            context = this,
            rows = historyRows,
            entrance = historyEntrance,
            onRemove = ::confirmRemoveHistory
        )
        historyList.adapter = historyAdapter
        historyList.setOnItemClickListener { _, _, position, _ ->
            val row = historyRows.getOrNull(position) ?: return@setOnItemClickListener
            openReader(row.manga, row.chapterId, row.chapterUrl, row.chapterTitle, row.page)
        }
        historyList.setOnItemLongClickListener { _, _, position, _ ->
            val row = historyRows.getOrNull(position) ?: return@setOnItemLongClickListener false
            historyList.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            confirmRemoveHistory(row)
            true
        }

        downloadsAdapter = DownloadsAdapter(
            context = this,
            rows = seriesRows,
            entrance = downloadsEntrance,
            onDelete = ::confirmDeleteSeries
        )
        downloadsList.adapter = downloadsAdapter
        downloadsList.setOnItemClickListener { _, _, position, _ ->
            val row = seriesRows.getOrNull(position) ?: return@setOnItemClickListener
            openDetails(row.manga, downloadedOnly = true)
        }
        downloadsList.setOnItemLongClickListener { _, _, position, _ ->
            val row = seriesRows.getOrNull(position) ?: return@setOnItemLongClickListener false
            downloadsList.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            confirmDeleteSeries(row)
            true
        }

        findViewById<LinearLayout>(R.id.navLibrary).setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            select(Tab.LIBRARY)
        }
        findViewById<LinearLayout>(R.id.navBrowse).setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            select(Tab.BROWSE)
        }
        findViewById<LinearLayout>(R.id.navHistory).setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            select(Tab.HISTORY)
        }
        findViewById<LinearLayout>(R.id.navDownloads).setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            select(Tab.DOWNLOADS)
        }

        btnTopUpdates.setOnClickListener {
            startActivity(Intent(this, UpdatesActivity::class.java))
        }
        btnTopSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        buildShelfChips()
        btnLibraryFilter = findViewById(R.id.btnLibraryFilter)
        filterDot = findViewById(R.id.filterDot)
        if (isLite()) applyLiteChrome()
        btnLibraryFilter.setOnClickListener { showLibraryOptionsSheet() }
        btnLibraryFilter.pressScale(0.9f)
        libraryEmptyWrap = findViewById(R.id.libraryEmptyWrap)
        libraryEmptyAction = findViewById(R.id.libraryEmptyAction)
        libraryEmptyAction.setOnClickListener { select(Tab.BROWSE) }
        libraryEmptyAction.pressScale()
        // After libraryEmptyWrap is bound: the lite empty-state decoration
        // touches every tab's wrap, and library's is the last one initialised.
        if (isLite()) applyLiteEmptyStates()
        btnTopClear.setOnClickListener { confirmClearHistory() }
        btnTopQueue.setOnClickListener { openQueue() }
        btnTopIncognito.setOnClickListener { toggleIncognito() }
        btnTopStats.setOnClickListener { openStats() }
        queueBanner.setOnClickListener { openQueue() }
        queueBanner.pressScale(0.98f)

        sourceCell.setOnClickListener {
            startActivity(Intent(this, SourceActivity::class.java))
        }
        sourceCell.setOnLongClickListener {
            if (isLite()) return@setOnLongClickListener true
            val pins = App.prefs.pinnedSources
            if (pins.isEmpty()) {
                toast(getString(R.string.quick_switch_no_pins))
                return@setOnLongClickListener true
            }
            if (pins.size == 1) {
                toast(getString(R.string.source_pin_at_least_two))
                return@setOnLongClickListener true
            }
            val next = pins[(pins.indexOf(sourceId) + 1) % pins.size]
            App.prefs.sourceId = next
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            toast(getString(R.string.source_switched, prettySource(next)))
            browseLoaded = false
            ensureBrowse()
            true
        }
        scopeChip.setOnClickListener {
            App.prefs.globalSearch = !App.prefs.globalSearch
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            updateSourceLabel()
            if (App.prefs.globalSearch) {
                toast(getString(R.string.search_pinned_hint, App.prefs.pinnedSources.size))
            } else {
                toast(getString(R.string.source_searching_only, prettySource(sourceId)))
            }
            if (query.isNotBlank()) load(1, reset = true, append = false)
        }
        btnSearch.setOnClickListener { submitSearch() }
        findViewById<Button>(R.id.btnOpenQueue).setOnClickListener { openQueue() }

        for (b in listOf(btnTopUpdates, btnTopClear, btnTopQueue, btnTopIncognito, btnTopStats, btnTopSettings)) {
            b.pressScale(0.9f)
        }
        for (navTab in listOf(
            findViewById<View>(R.id.navLibrary), findViewById<View>(R.id.navBrowse),
            findViewById<View>(R.id.navHistory), findViewById<View>(R.id.navDownloads)
        )) {
            navTab.pressScale(0.94f)
            navTab.foreground = getDrawable(R.drawable.bg_hover_round)
        }
        resumeFab.pressScale(0.9f)
        scopeChip.pressScale()
        btnSearch.pressScale(0.9f)

        navBar.post { layoutNavPill() }
        updateAdaptiveNav()
        if (isLiquid()) installLiquidDock()

        val pinch = android.view.ScaleGestureDetector(
            this,
            object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScaleBegin(detector: android.view.ScaleGestureDetector): Boolean {
                    pinchAccum = 1f
                    return true
                }

                override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
                    pinchAccum *= detector.scaleFactor
                    val ceiling = if (resources.configuration.screenWidthDp < 600) 3 else 5
                    val current = effectiveLibraryColumns()
                    val next = when {
                        pinchAccum > 1.3f -> (current - 1).coerceIn(2, ceiling)
                        pinchAccum < 0.77f -> (current + 1).coerceIn(2, ceiling)
                        else -> current
                    }
                    if (next != current) {
                        pinchAccum = 1f
                        App.prefs.libraryColumns = next
                        libraryGrid.numColumns = effectiveColumns(next)
                        libraryGrid.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        libraryAdapter.notifyDataSetChanged()
                    }
                    return true
                }
            }
        )
        libraryGrid.setOnTouchListener { _, event ->
            pinch.onTouchEvent(event)
            false
        }

        searchInput.setOnFocusChangeListener { _, _ -> updateRecentRow() }

        searchInput.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER &&
                event.action == KeyEvent.ACTION_DOWN
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH || enter) {
                submitSearch()
                true
            } else {
                false
            }
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                btnClearSearch.visible(
                    !s.isNullOrBlank() ||
                        (!isLite() && searchExpanded &&
                            App.prefs.searchBarMode == Prefs.SEARCH_BUTTON)
                )
                updateRecentRow()
            }
        })

        btnClearSearch.setOnClickListener {
            searchInput.setText("")
            query = ""
            hideKeyboard(searchInput)
            if (!isLite() && App.prefs.searchBarMode == Prefs.SEARCH_BUTTON) {
                collapseSearch()
            } else {
                applySearchDeck()
            }
            load(1, reset = true, append = false)
        }
        btnClearSearch.pressScale(0.9f)
        btnBrowseRefresh.pressScale(0.9f)
        btnEmptyAction.pressScale()
        searchLauncher.pressScale(0.98f)

        btnBrowseRefresh.setOnClickListener {
            if (!loading) load(1, reset = true, append = false)
        }

        sourceId = App.prefs.sourceId
        applyDisplayPrefs(force = true)
        select(Tab.LIBRARY)
        handleShortcut(intent)
        if (tab == Tab.LIBRARY) libraryLoadedOnce = true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcut(intent)
    }

    /** Launcher shortcuts: search, downloads, settings. */
    private fun handleShortcut(intent: Intent?) {
        val target = intent?.getStringExtra("mf_shortcut") ?: return
        intent.removeExtra("mf_shortcut")
        when (target) {
            "search" -> {
                select(Tab.BROWSE)
                expandSearch()
            }
            "downloads" -> select(Tab.DOWNLOADS)
            "library" -> select(Tab.LIBRARY)
            "history" -> select(Tab.HISTORY)
            "continue" -> {
                val h = App.library.history().firstOrNull()
                if (h != null && !App.prefs.incognito) {
                    openReader(h.manga, h.chapterId, h.chapterUrl, h.chapterTitle, h.page)
                }
            }
            "settings" -> startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        App.queue.addListener(queueListener)
        previewRow?.let { row ->
            previewFavorite?.isSelected =
                App.library.isFavorite(row.sourceId, row.manga.url)
        }
        applyDisplayPrefs()
        if (tab == Tab.LIBRARY && libraryLoadedOnce) {
            // First onResume after onCreate: select() above already reloaded.
            libraryLoadedOnce = false
        } else {
            when (tab) {
                Tab.LIBRARY -> reloadLibrary()
                Tab.BROWSE -> ensureBrowse()
                Tab.HISTORY -> reloadHistory()
                Tab.DOWNLOADS -> reloadDownloads()
            }
        }
        updateContinueReadingShortcut()
        updateQueueBanner()
    }

    override fun onPause() {
        super.onPause()
        App.queue.removeListener(queueListener)
    }

    /** Lite keeps only the essentials: text search, settings, and the tabs. */
    private fun applyLiteChrome() {        for (b in listOf(
            btnTopUpdates, btnTopClear, btnTopQueue, btnTopIncognito, btnTopStats,
            btnLibraryFilter, btnLibraryLayout
        )) {
            b.visible(false)
        }
        filterDot.visible(false)
        shelfTrack.visible(false)
        recentScroll.visible(false)
        resumeFab.visible(false)
    }

    /**
     * Lite only: turns the empty states into boxed ASCII readouts on dot grid
     * paper (reference: telemetry panels). The library headline is rebuilt on
     * every refresh, so it goes through [setEmptyText]; history and downloads
     * use static strings and are converted once here.
     */
    private fun applyLiteEmptyStates() {
        for (wrap in listOfNotNull(libraryEmptyWrap, historyEmptyWrap, downloadsEmptyWrap)) {
            wrap.background = gridPaper(this)
        }
        setEmptyText(historyEmpty, historyEmpty.text.toString())
        setEmptyText(downloadsEmpty, downloadsEmpty.text.toString())
    }

    /**
     * Renders an empty-state headline as a mono ASCII box on the lite build.
     * Standard/mihon keep the plain string and their own typography. Line
     * breaks in the source string become separate box rows.
     */
    private fun setEmptyText(view: TextView, text: String) {
        if (!isLite()) {
            view.text = text
            return
        }
        view.typeface = appTypeface("monospace")
        view.textSize = 10f
        view.letterSpacing = 0f
        view.setTextColor(getColor(R.color.muted))
        val rows = text.split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { it.uppercase() }
        view.text = Ascii.box(*rows.toTypedArray())
    }

    /** Applies layout/cover/search preferences and refreshes when they changed. */
    private fun applyDisplayPrefs(force: Boolean = false) {
        val p = App.prefs
        val signature = listOf(
            p.libraryColumns, p.browseColumns, p.coverSize, p.showAuthors,
            p.showProgressBadges, p.showSourceBadges, p.showNavLabels,
            p.searchBarMode, p.searchBarSize, p.browseFeatured, p.browseInfinite,
            p.libraryListView
        ).joinToString("|")
        val changed = force || signature != displaySignature
        displaySignature = signature

        val libraryCols = effectiveLibraryColumns()
        if (libraryGrid.numColumns != libraryCols) {
            libraryGrid.numColumns = libraryCols
        }
        val listMode = !isLite() && p.libraryListView
        libraryGrid.visible(!listMode)
        libraryList.visible(listMode)
        updateLayoutToggleIcon()
        applyNavLabels()
        applySearchDeck()

        if (changed) {
            libraryAdapter.notifyDataSetChanged()
            libraryListAdapter.notifyDataSetChanged()
            if (browseItems.isNotEmpty()) {
                browseEntrance.reset()
                renderBrowse(keepScroll = true)
            } else {
                updateBrowseHeader()
                updateBrowseFooter()
            }
        }
    }

    private fun updateLayoutToggleIcon() {
        val listView = App.prefs.libraryListView
        btnLibraryLayout.setImageResource(if (listView) R.drawable.ic_grid else R.drawable.ic_list)
        btnLibraryLayout.contentDescription =
            getString(if (listView) R.string.grid_view else R.string.list_view)
    }

    /** Adapts tab padding, icon size and the pill to the label visibility. */
    private fun applyNavLabels() {
        // Wide layouts use a rail, where labels aid icon recognition.
        // Lite always shows compact mono labels: they carry the tab structure.
        val show = isLite() || App.prefs.showNavLabels || navRail
        if (navLabelsShown == show) return
        navLabelsShown = show
        val tabs = listOf(
            Triple(findViewById<LinearLayout>(R.id.navLibrary), navLibraryIcon to navLibraryLabel, R.string.library),
            Triple(findViewById<LinearLayout>(R.id.navBrowse), navBrowseIcon to navBrowseLabel, R.string.browse),
            Triple(findViewById<LinearLayout>(R.id.navHistory), navHistoryIcon to navHistoryLabel, R.string.history),
            Triple(findViewById<LinearLayout>(R.id.navDownloads), navDownloadsIcon to navDownloadsLabel, R.string.downloads)
        )
        val pad = dp(if (show) 6 else 8)
        val iconSize = dp(24)
        for ((tabView, views, labelRes) in tabs) {
            views.second.visible(show)
            // Icon-only mode still needs a spoken label for TalkBack.
            views.first.contentDescription = if (show) null else getString(labelRes)
            tabView.setPadding(tabView.paddingStart, pad, tabView.paddingEnd, pad)
            views.first.layoutParams = views.first.layoutParams.apply {
                width = iconSize
                height = iconSize
            }
        }
        navBar.postDelayed({ layoutNavPill() }, 120)
    }

    /**
     * Liquid build: replace the XML dock (bar, pill, four tab rows) with the
     * LiquidDroid glass dock. The XML pieces stay for their ids but are kept
     * gone; the glass dock draws its own floating material and calls back
     * into the same select()/search flow as the stock tabs.
     */
    private fun installLiquidDock() {
        val chrome = LiquidBridge.chrome ?: return
        navBar.visible(false)
        navPill.visible(false)
        val dock = chrome.createDock(
            this,
            listOf(
                getString(R.string.library),
                getString(R.string.browse),
                getString(R.string.history),
                getString(R.string.downloads)
            ),
            tab.ordinal,
            onSelect = { index ->
                Tab.entries.getOrNull(index)?.let { if (it != tab) select(it) }
            },
            onSearch = { openLiquidSearch() }
        )
        liquidDock = dock
        dock.view.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        val navDock = findViewById<FrameLayout>(R.id.navDock)
        navDock.addView(dock.view)
        // The glass dock brings its own surface; drop the drawn shelf so it
        // does not double up behind the floating bar.
        navDock.setBackgroundResource(0)
    }

    private fun openLiquidSearch() {
        if (tab != Tab.BROWSE) select(Tab.BROWSE)
        searchInput.post {
            searchInput.requestFocus()
            showKeyboard(searchInput)
        }
    }


    /** Bottom dock on phones; a left navigation rail on tablets and ChromeOS widths. */
    private fun updateAdaptiveNav() {
        // The liquid dock always floats at the bottom; never reshape the
        // container into a tablet rail while it is installed.
        if (isLiquid()) return
        val wide = resources.configuration.screenWidthDp >= 600
        val dock = findViewById<FrameLayout>(R.id.navDock)
        val dockLp = dock.layoutParams as FrameLayout.LayoutParams
        val tabs = listOf(
            findViewById<LinearLayout>(R.id.navLibrary),
            findViewById<LinearLayout>(R.id.navBrowse),
            findViewById<LinearLayout>(R.id.navHistory),
            findViewById<LinearLayout>(R.id.navDownloads)
        )
        val panels = listOf(libraryTab, browseTab, historyTab, downloadsTab)
        val pillLp = navPill.layoutParams as FrameLayout.LayoutParams
        if (wide) {
            dockLp.width = dp(100)
            dockLp.height = FrameLayout.LayoutParams.MATCH_PARENT
            dockLp.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            dockLp.marginStart = dp(12)
            dockLp.marginEnd = 0
            dockLp.topMargin = dp(16)
            dockLp.bottomMargin = dp(16)
            navBar.orientation = LinearLayout.VERTICAL
            (navBar.layoutParams as FrameLayout.LayoutParams).height =
                FrameLayout.LayoutParams.MATCH_PARENT
            pillLp.gravity = Gravity.TOP
            for (t in tabs) {
                t.layoutParams = (t.layoutParams as LinearLayout.LayoutParams).apply {
                    width = LinearLayout.LayoutParams.MATCH_PARENT
                    height = 0
                    weight = 1f
                }
            }
            for (p in panels) {
                (p.layoutParams as FrameLayout.LayoutParams).marginStart = dp(124)
            }
            (resumeFab.layoutParams as FrameLayout.LayoutParams).bottomMargin = dp(16)
        } else {
            dockLp.width = FrameLayout.LayoutParams.MATCH_PARENT
            dockLp.height = FrameLayout.LayoutParams.WRAP_CONTENT
            dockLp.gravity = Gravity.BOTTOM
            dockLp.marginStart = resources.getDimensionPixelSize(R.dimen.space_lg)
            dockLp.marginEnd = resources.getDimensionPixelSize(R.dimen.space_lg)
            dockLp.topMargin = 0
            dockLp.bottomMargin = resources.getDimensionPixelSize(R.dimen.space_lg)
            navBar.orientation = LinearLayout.HORIZONTAL
            (navBar.layoutParams as FrameLayout.LayoutParams).height =
                FrameLayout.LayoutParams.WRAP_CONTENT
            pillLp.gravity = Gravity.CENTER_VERTICAL
            for (t in tabs) {
                t.layoutParams = (t.layoutParams as LinearLayout.LayoutParams).apply {
                    width = 0
                    height = LinearLayout.LayoutParams.WRAP_CONTENT
                    weight = 1f
                }
            }
            for (p in panels) {
                (p.layoutParams as FrameLayout.LayoutParams).marginStart = 0
            }
            (resumeFab.layoutParams as FrameLayout.LayoutParams).bottomMargin = dp(84)
        }
        dock.layoutParams = dockLp
        navRail = wide
        val listBottom = dp(if (wide) 16 else 106)
        val browseBottom = dp(if (wide) 16 else 88)
        libraryGrid.setPaddingRelative(
            libraryGrid.paddingStart, libraryGrid.paddingTop, libraryGrid.paddingEnd, listBottom
        )
        libraryList.setPaddingRelative(
            libraryList.paddingStart, libraryList.paddingTop, libraryList.paddingEnd, listBottom
        )
        historyList.setPaddingRelative(
            historyList.paddingStart, historyList.paddingTop, historyList.paddingEnd, listBottom
        )
        downloadsList.setPaddingRelative(
            downloadsList.paddingStart, downloadsList.paddingTop, downloadsList.paddingEnd, listBottom
        )
        browseList.setPaddingRelative(
            browseList.paddingStart, browseList.paddingTop, browseList.paddingEnd, browseBottom
        )
        navLabelsShown = null
        applyNavLabels()
        navBar.post { layoutNavPill() }
        updateNavColors()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if ((newConfig.screenWidthDp >= 840) != previewActive) {
            recreate()
            return
        }
        updateAdaptiveNav()
        val libraryCols = effectiveLibraryColumns()
        if (libraryGrid.numColumns != libraryCols) {
            libraryGrid.numColumns = libraryCols
            libraryAdapter.notifyDataSetChanged()
        }
        if (browseLoaded) renderBrowse(keepScroll = true)
        navBar.post { layoutNavPill() }
        updateNavColors()
    }

    /** Hardware-keyboard shortcuts: Ctrl+F search, Ctrl+1..4 tabs, Ctrl+, settings. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (event?.isCtrlPressed == true) {
            when (keyCode) {
                KeyEvent.KEYCODE_1 -> {
                    select(Tab.LIBRARY)
                    return true
                }
                KeyEvent.KEYCODE_2 -> {
                    select(Tab.BROWSE)
                    return true
                }
                KeyEvent.KEYCODE_3 -> {
                    select(Tab.HISTORY)
                    return true
                }
                KeyEvent.KEYCODE_4 -> {
                    select(Tab.DOWNLOADS)
                    return true
                }
                KeyEvent.KEYCODE_F -> {
                    if (tab != Tab.BROWSE) select(Tab.BROWSE)
                    expandSearch()
                    return true
                }
                KeyEvent.KEYCODE_COMMA -> {
                    startActivity(Intent(this, SettingsActivity::class.java))
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun layoutNavPill() {
        if (navBar.width == 0 || navBar.height == 0) return
        val pillLp = navPill.layoutParams as FrameLayout.LayoutParams
        if (navRail) {
            val tabHeight = (navBar.height - dp(12)) / 4
            val pillHeight = dp(if (navLabelsShown == true) 64 else 48)
            pillLp.width = navBar.width - dp(12)
            pillLp.height = pillHeight
            navPill.layoutParams = pillLp
            navPill.translationX = dp(6).toFloat()
            navPill.translationY =
                dp(6) + tab.ordinal * tabHeight + (tabHeight - pillHeight) / 2f
        } else {
            val tabWidth = (navBar.width - dp(8)) / 4
            val pillWidth = tabWidth
            pillLp.width = pillWidth
            pillLp.height = navBar.height - dp(8)
            navPill.layoutParams = pillLp
            navPill.translationX = (dp(4) + tab.ordinal * tabWidth).toFloat()
            navPill.translationY = 0f
        }
    }

    private fun applySearchDeck() {
        val target = dp(
            when (App.prefs.searchBarSize) {
                Prefs.SEARCH_SLIM -> 40
                Prefs.SEARCH_LARGE -> 56
                else -> 48
            }
        )
        searchFieldWrap.layoutParams = searchFieldWrap.layoutParams.apply {
            height = target
        }
        btnSearch.layoutParams = btnSearch.layoutParams.apply {
            width = target
            height = target
        }
        searchLauncher.layoutParams = searchLauncher.layoutParams.apply {
            height = target
        }
        if (isLite()) {
            // Lite always shows the search field; no launcher/recent-chip deck.
            searchRow.visible(true)
            searchLauncher.visible(false)
            btnClearSearch.visible(!searchInput.text.isNullOrBlank())
            updateRecentRow()
            return
        }
        val buttonMode = App.prefs.searchBarMode == Prefs.SEARCH_BUTTON
        val showField = !buttonMode || searchExpanded || query.isNotBlank()
        searchRow.visible(showField)
        searchLauncher.visible(!showField)
        // In button mode the ✕ doubles as Close while the expanded field is
        // empty; otherwise an empty expanded search has no visible exit.
        btnClearSearch.visible(
            searchInput.text?.isNotBlank() == true || (buttonMode && searchExpanded)
        )
        updateRecentRow()
    }

    private fun updateRecentRow() {
        if (isLite()) {
            recentScroll.animateVisible(false)
            lastRecentKey = null
            return
        }
        val recents = App.prefs.recentSearches
        val focusedOrExpanded = searchInput.hasFocus() ||
            (App.prefs.searchBarMode == Prefs.SEARCH_BUTTON && searchExpanded)
        val show = focusedOrExpanded && searchInput.text.isNullOrBlank() &&
            recents.isNotEmpty()
        recentScroll.animateVisible(show)
        if (!show) {
            lastRecentKey = null
            return
        }
        val key = recents.joinToString("\n")
        if (key == lastRecentKey) return
        lastRecentKey = key
        recentRow.removeAllViews()
        for (q in recents) {
            recentRow.addView(recentEntry(q))
        }
        recentRow.addView(
            recentChip(getString(R.string.clear_recent_searches)) {
                App.prefs.recentSearches = emptyList()
                updateRecentRow()
            }
        )
    }

    private fun recentChip(label: String, onClick: () -> Unit): TextView {
        val chip = TextView(this)
        chip.text = label
        chip.textSize = 12f
        chip.maxLines = 1
        chip.ellipsize = android.text.TextUtils.TruncateAt.END
        chip.maxWidth = dp(220)
        chip.setBackgroundResource(R.drawable.bg_chip)
        // setBackgroundResource resets view padding to the drawable's (0), so apply padding after.
        chip.setPadding(dp(14), dp(4), dp(14), dp(4))
        chip.minHeight = dp(44)
        chip.gravity = Gravity.CENTER_VERTICAL
        chip.setTextColor(getColor(R.color.text))
        chip.typeface = appTypeface("sans-serif-medium")
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.marginEnd = dp(8)
        chip.layoutParams = lp
        chip.setOnClickListener { onClick() }
        chip.pressScale(0.94f)
        return chip
    }

    /** Recent query: tap the label to search, tap × (or long-press) to forget just this query. */
    private fun recentEntry(q: String): View {
        val wrap = LinearLayout(this)
        wrap.orientation = LinearLayout.HORIZONTAL
        wrap.gravity = Gravity.CENTER_VERTICAL
        wrap.setBackgroundResource(R.drawable.bg_chip)
        // setBackgroundResource resets view padding to the drawable's (0), so apply padding after.
        wrap.setPadding(dp(14), dp(4), dp(4), dp(4))
        wrap.minimumHeight = dp(44)
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.marginEnd = dp(8)
        wrap.layoutParams = lp
        wrap.setOnLongClickListener {
            removeRecentSearch(q)
            true
        }

        val label = TextView(this)
        label.text = q
        label.textSize = 12f
        label.maxLines = 1
        label.ellipsize = android.text.TextUtils.TruncateAt.END
        label.maxWidth = dp(200)
        label.gravity = Gravity.CENTER_VERTICAL
        label.setTextColor(getColor(R.color.text))
        label.typeface = appTypeface("sans-serif-medium")
        label.setOnClickListener {
            searchInput.setText(q)
            submitSearch()
        }
        label.setOnLongClickListener {
            removeRecentSearch(q)
            true
        }
        label.rowAction(getString(R.string.queue_remove)) { removeRecentSearch(q) }
        label.pressScale(0.94f)
        wrap.addView(label)

        val remove = TextView(this)
        remove.text = "×"
        remove.textSize = 16f
        remove.gravity = Gravity.CENTER
        remove.setTextColor(getColor(R.color.muted))
        remove.minimumWidth = dp(36)
        remove.minimumHeight = dp(44)
        remove.contentDescription = "${getString(R.string.queue_remove)} $q"
        remove.setOnClickListener { removeRecentSearch(q) }
        remove.pressScale(0.9f)
        wrap.addView(remove)
        return wrap
    }

    private fun removeRecentSearch(q: String) {
        App.prefs.recentSearches = App.prefs.recentSearches.filter { it != q }
        window.decorView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        toast(getString(R.string.recent_removed, q))
        updateRecentRow()
    }

    private fun expandSearch() {
        if (searchExpanded) return
        searchExpanded = true
        applySearchDeck()
        // Wait for the deck swap to lay out before asking for the keyboard;
        // showSoftInput silently fails on a view that is not laid out yet.
        searchInput.postDelayed({
            searchInput.requestFocus()
            val imm = getSystemService(INPUT_METHOD_SERVICE)
                as? android.view.inputmethod.InputMethodManager
            imm?.showSoftInput(searchInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }, 150)
    }

    private fun collapseSearch() {
        searchExpanded = false
        searchInput.clearFocus()
        hideKeyboard(searchInput)
        applySearchDeck()
    }

    /**
     * Tablet column floor: stored prefs stay in 2..5, but layout never drops
     * below 4 columns at >=600dp wide or 5 at >=1000dp. Below 600dp the floor
     * is 2 (the prefs minimum), so phone layout is unchanged.
     */
    private fun effectiveColumns(userColumns: Int, subtractPreviewPane: Boolean = false): Int {
        val widthDp = resources.configuration.screenWidthDp
        // Browse two-pane: columns must fit the column left of the pane.
        val basisDp = if (subtractPreviewPane && widthDp >= 840) {
            widthDp - (if (widthDp >= 600) 124 else 0) - 400
        } else {
            widthDp
        }
        val floor = when {
            basisDp >= 1000 -> 5
            basisDp >= 600 -> 4
            else -> 2
        }
        val result = maxOf(userColumns, floor).coerceAtMost(5)
        return if (basisDp < 600) result.coerceAtMost(3) else result
    }

    private fun effectiveLibraryColumns(): Int = effectiveColumns(App.prefs.libraryColumns)

    private fun coverHeightFor(columns: Int, spacingDp: Int): Int {
        val screen = resources.displayMetrics.widthPixels
        val widthDp = resources.configuration.screenWidthDp
        val railPx = if (widthDp >= 600) dp(124) else 0
        val panePx = if (spacingDp == 12 && widthDp >= 840) dp(400) else 0
        val spacing = dp(spacingDp) * (columns - 1)
        val available = (screen - railPx - panePx - dp(32) - spacing).coerceAtLeast(dp(60))
        val cell = available / columns
        val scale = when (App.prefs.coverSize) {
            Prefs.COVER_SMALL -> 0.86f
            Prefs.COVER_LARGE -> 1.16f
            else -> 1f
        }
        return (cell * 1.42f * scale).toInt().coerceIn(dp(96), dp(360))
    }

    private fun applyCoverHeight(cell: View, columns: Int, spacingDp: Int) {
        val box = cell.findViewById<View>(R.id.coverBox) ?: return
        // LibraryAdapter passes the stored libraryColumns pref with 14dp
        // spacing; translate that caller to the effective tablet columns so
        // cover heights match the grid. BrowseRowAdapter passes 12dp and the
        // stored browseColumns: its per-row cell count is read from prefs in
        // MainAdapters.kt (not owned here), so browse layout cannot be raised
        // from this file without the adapter dropping row items past the pref.
        val effective = if (spacingDp == 14) effectiveLibraryColumns() else columns
        val target = coverHeightFor(effective, spacingDp)
        if (box.layoutParams.height != target) {
            box.layoutParams = box.layoutParams.apply { height = target }
        }
    }

    private fun select(newTab: Tab) {
        val previousTab = tab
        if (previousTab != newTab) saveTabScroll()
        tab = newTab
        liquidDock?.setSelected(newTab.ordinal)
        val shown = when (newTab) {
            Tab.LIBRARY -> libraryTab
            Tab.BROWSE -> browseTab
            Tab.HISTORY -> historyTab
            Tab.DOWNLOADS -> downloadsTab
        }
        val previous = when (previousTab) {
            Tab.LIBRARY -> libraryTab
            Tab.BROWSE -> browseTab
            Tab.HISTORY -> historyTab
            Tab.DOWNLOADS -> downloadsTab
        }
        if (previousTab != newTab && MOTION_ENABLED) {
            // Crossfade: the outgoing panel fades/blurs out while the incoming
            // one rises in. Any other panel is hidden at once (it can only be
            // a stale fade-out from a rapid A->B->C switch).
            val panels = listOf(libraryTab, browseTab, historyTab, downloadsTab)
            for (panel in panels) {
                if (panel !== shown && panel !== previous) {
                    panel.animate().cancel()
                    panel.visibility = View.GONE
                    panel.alpha = 1f
                    panel.translationY = 0f
                    panel.clearBlur()
                }
            }
            if (previous.visibility == View.VISIBLE) {
                previous.animate().cancel()
                previous.animate().alpha(0f).setDuration(120)
                    .setInterpolator(DECELERATE)
                    .withEndAction {
                        // Guard against rapid re-selection: only hide the
                        // outgoing panel if this tab is still the target.
                        if (tab == newTab) {
                            previous.visibility = View.GONE
                            previous.alpha = 1f
                            previous.translationY = 0f
                            previous.clearBlur()
                        }
                    }.start()
            } else {
                previous.animate().cancel()
                previous.visibility = View.GONE
                previous.alpha = 1f
                previous.translationY = 0f
                previous.clearBlur()
            }
            shown.visible(true)
            shown.enterUp(distance = 8, duration = 280)
        } else {
            val wasShown = shown.isShown
            libraryTab.visible(newTab == Tab.LIBRARY)
            browseTab.visible(newTab == Tab.BROWSE)
            historyTab.visible(newTab == Tab.HISTORY)
            downloadsTab.visible(newTab == Tab.DOWNLOADS)
            shown.animate().cancel()
            if (MOTION_ENABLED && !wasShown) {
                shown.enterUp(distance = 10)
            } else {
                shown.alpha = 1f
                shown.translationY = 0f
                shown.clearBlur()
            }
        }
        btnTopUpdates.visible(!isLite() && newTab == Tab.LIBRARY)
        btnTopClear.visible(!isLite() && newTab == Tab.HISTORY)
        btnTopQueue.visible(!isLite() && newTab == Tab.DOWNLOADS)
        screenTitle.setText(
            when (newTab) {
                Tab.LIBRARY -> R.string.library
                Tab.BROWSE -> R.string.browse
                Tab.HISTORY -> R.string.history
                Tab.DOWNLOADS -> R.string.downloads
            }
        )
        if (MOTION_ENABLED && previousTab != newTab) {
            screenTitle.animate().cancel()
            screenTitle.alpha = 0f
            screenTitle.translationX = -dp(6).toFloat()
            screenTitle.animate().alpha(1f).translationX(0f)
                .setDuration(220).setInterpolator(DECELERATE).start()
        }
        updateNavColors()
        updateIncognitoIcon()
        when (newTab) {
            Tab.LIBRARY -> reloadLibrary()
            Tab.BROWSE -> ensureBrowse()
            Tab.HISTORY -> reloadHistory()
            Tab.DOWNLOADS -> reloadDownloads()
        }
        updateQueueBanner()
        updateResumeFab()
        if (previousTab != newTab) restoreTabScroll()
    }

    private fun listForTab(t: Tab): AbsListView? = when (t) {
        Tab.LIBRARY -> if (App.prefs.libraryListView) libraryList else libraryGrid
        Tab.BROWSE -> browseList
        Tab.HISTORY -> historyList
        Tab.DOWNLOADS -> downloadsList
    }

    private fun saveTabScroll() {
        val lv = listForTab(tab) ?: return
        if (lv.childCount == 0) return
        tabScroll[tab] = lv.firstVisiblePosition to (lv.getChildAt(0)?.top ?: 0)
    }

    private fun restoreTabScroll() {
        val saved = tabScroll[tab] ?: return
        if (saved.first == 0 && saved.second == 0) return
        val lv = listForTab(tab) ?: return
        val gen = ++restoreGen
        val targetTab = tab
        // Reloads repopulate the list asynchronously; apply once data has landed.
        lv.postDelayed({
            if (gen == restoreGen && tab == targetTab && saved.first < lv.count) {
                lv.setSelectionFromTop(saved.first, saved.second)
            }
        }, 80L)
    }

    private fun updateNavColors() {
        val items = listOf(
            Triple(Tab.LIBRARY, navLibraryIcon to navLibraryLabel, findViewById<LinearLayout>(R.id.navLibrary)),
            Triple(Tab.BROWSE, navBrowseIcon to navBrowseLabel, findViewById<LinearLayout>(R.id.navBrowse)),
            Triple(Tab.HISTORY, navHistoryIcon to navHistoryLabel, findViewById<LinearLayout>(R.id.navHistory)),
            Triple(Tab.DOWNLOADS, navDownloadsIcon to navDownloadsLabel, findViewById<LinearLayout>(R.id.navDownloads))
        )
        for ((target, views, container) in items) {
            val selected = tab == target
            val color = if (isLite()) {
                if (selected) 0xFFF2F2F2.toInt() else 0xFF6E6E6E.toInt()
            } else {
                if (selected) 0xFFFFFFFF.toInt() else 0x8CFFFFFF.toInt()
            }
            views.first.setColorFilter(color)
            views.second.setTextColor(color)
            container.isSelected = selected
            container.isActivated = selected
            if (Build.VERSION.SDK_INT >= 30) {
                container.stateDescription =
                    if (selected) getString(R.string.state_selected) else null
            }
        }
        if (navBar.width > 0 && navPill.width > 0) {
            if (navRail) {
                val tabHeight = (navBar.height - dp(12)) / 4
                navPill.slideYTo(
                    dp(6) + tab.ordinal * tabHeight + (tabHeight - navPill.height) / 2f
                )
            } else {
                val tabWidth = (navBar.width - dp(8)) / 4
                navPill.slideXTo((dp(4) + tab.ordinal * tabWidth).toFloat())
            }
        }
        val icon = when (tab) {
            Tab.LIBRARY -> navLibraryIcon
            Tab.BROWSE -> navBrowseIcon
            Tab.HISTORY -> navHistoryIcon
            Tab.DOWNLOADS -> navDownloadsIcon
        }
        if (icon !== lastNavIcon) {
            lastNavIcon = icon
            if (MOTION_ENABLED) {
                icon.animate().cancel()
                icon.scaleX = 0.8f
                icon.scaleY = 0.8f
                icon.animate().scaleX(1f).scaleY(1f)
                    .setDuration(240).setInterpolator(OvershootInterpolator(1.15f)).start()
            }
        }
    }

    private fun reloadLibrary(animateEntrance: Boolean = true) {
        val favorites = App.library.favorites()
        historyMap.clear()
        for (entry in App.library.history()) {
            historyMap[key(entry.manga.sourceId, entry.manga.url)] = entry
        }
        val now = System.currentTimeMillis()
        val shelfCountMap = HashMap<String, Int>(shelfValues.size)
        for (shelf in shelfValues) shelfCountMap[shelf] = 0
        for (m in favorites) {
            for (shelf in shelfValues) {
                if (matchesShelf(m, shelf, now)) {
                    shelfCountMap[shelf] = (shelfCountMap[shelf] ?: 0) + 1
                }
            }
        }
        shelfCounts = shelfCountMap

        updateResumeFab()

        val queryText = librarySearch.text?.toString().orEmpty()
        val filter = queryText.trim()
        val queryTokens = normalizeSearchText(queryText)
            .split(' ').filter { it.isNotEmpty() }
        val punctuationOnlyQuery = filter.isNotEmpty() && queryTokens.isEmpty()
        val filterMode = App.prefs.libraryFilter
        val shelf = App.prefs.libraryCategory
        val downloadedSeriesKeys: Set<String> =
            if (filterMode == Prefs.FILTER_DOWNLOADED) {
                App.downloads.list().map { it.sourceId + "|" + it.mangaUrl }.toSet()
            } else {
                emptySet()
            }
        val bookmarkSeriesKeys: Set<String> =
            if (filterMode == Prefs.FILTER_BOOKMARKED) {
                App.library.bookmarks().map { it.substringBeforeLast('|') }.toSet()
            } else {
                emptySet()
            }
        val filtered = favorites.filter { m ->
            matchesShelf(m, shelf, now) &&
            !punctuationOnlyQuery &&
            (queryTokens.isEmpty() || run {
                val haystackKey =
                    m.sourceId + "|" + m.url + "|" + (m.title.hashCode() + m.author.hashCode())
                val haystack = searchHaystacks[haystackKey] ?: run {
                    if (searchHaystacks.size > 2000) searchHaystacks.clear()
                    val computed = normalizeSearchText(
                        m.title + " " + m.author + " " + prettySource(m.sourceId)
                    )
                    searchHaystacks[haystackKey] = computed
                    computed
                }
                queryTokens.all { haystack.contains(it) }
            }) &&
                when (filterMode) {
                    Prefs.FILTER_UNREAD -> isUnread(m)
                    Prefs.FILTER_DOWNLOADED ->
                        downloadedSeriesKeys.contains(m.sourceId + "|" + m.url)
                    Prefs.FILTER_BOOKMARKED ->
                        bookmarkSeriesKeys.contains(m.sourceId + "|" + m.url)
                    Prefs.FILTER_COMPLETED ->
                        m.state.contains("completed", true) || m.state.contains("finished", true)
                    Prefs.FILTER_UNAVAILABLE -> App.prefs.isSourceFailing(m.sourceId)
                    else -> true
                }
        }
        val ordered = when (App.prefs.librarySort) {
            Prefs.LIBRARY_TITLE -> filtered.sortedBy { it.title.lowercase() }
            Prefs.LIBRARY_LAST_READ -> filtered.sortedByDescending {
                historyMap[key(it.sourceId, it.url)]?.updatedAt ?: 0L
            }
            Prefs.LIBRARY_LAST_UPDATED -> filtered.sortedByDescending { it.lastUpdated }
            Prefs.LIBRARY_UNREAD -> filtered.sortedByDescending { unreadCount(it) }
            Prefs.LIBRARY_ADDED -> filtered.sortedByDescending { it.dateAdded }
            Prefs.LIBRARY_SOURCE -> filtered.sortedWith(
                compareBy<StoredManga>(
                    { prettySource(it.sourceId).lowercase() },
                    { it.title.lowercase() }
                )
            )
            Prefs.LIBRARY_PROGRESS -> filtered.sortedWith(
                compareByDescending<StoredManga> { m ->
                    val h = historyMap[key(m.sourceId, m.url)]
                    progressPercent(m, h?.page ?: -1, h?.total ?: -1) ?: -1
                }.thenBy { it.title.lowercase() }
            )
            else -> filtered
        }

        libraryItems.clear()
        libraryItems.addAll(ordered)
        if (animateEntrance && !libraryEntrancePrimed) {
            libraryEntrance.reset()
            libraryEntrancePrimed = true
        }
        libraryListAdapter.notifyDataSetChanged()
        libraryAdapter.notifyDataSetChanged()
        styleShelfChips()

        val trueEmpty = favorites.isEmpty()
        librarySearchRow.visible(!trueEmpty)
        if (::shelfTrack.isInitialized) shelfTrack.visible(!isLite() && !trueEmpty)
        if (trueEmpty && librarySearch.hasFocus()) hideKeyboard(librarySearch)
        val showCount = !trueEmpty &&
            (filter.isNotEmpty() ||
                (!isLite() && (shelf.isNotEmpty() || filterMode != Prefs.FILTER_ALL)))
        libraryCountLine.visible(showCount)
        if (showCount) {
            libraryCountLine.text = if (ordered.size == favorites.size) {
                getString(R.string.result_count, ordered.size)
            } else {
                getString(R.string.library_of_titles, ordered.size, favorites.size)
            }
        }

        libraryEmptyWrap.animateVisible(libraryItems.isEmpty())
        setEmptyText(
            libraryEmpty,
            getString(if (favorites.isEmpty()) R.string.library_empty else R.string.library_no_match)
        )
        libraryEmptyHint?.text = getString(
            if (favorites.isEmpty()) R.string.library_empty_hint else R.string.library_no_match_hint
        )
        // Filtered-to-empty also gets a next action: clear shelf + filter +
        // search text instead of stranding the user on "No titles match".
        libraryEmptyAction.visible(libraryItems.isEmpty())
        libraryEmptyAction.text = getString(
            if (favorites.isEmpty()) R.string.browse_sources else R.string.clear_filter
        )
        libraryEmptyAction.setOnClickListener {
            if (favorites.isEmpty()) {
                select(Tab.BROWSE)
            } else {
                App.prefs.libraryCategory = ""
                App.prefs.libraryFilter = Prefs.FILTER_ALL
                styleShelfChips()
                // Clearing the text re-runs reloadLibrary via its watcher.
                if (librarySearch.text.isNotEmpty()) librarySearch.setText("") else reloadLibrary()
            }
        }
        updateFilterIndicators()
        updateQueueBanner()
    }

    private fun normalizeSearchText(text: String): String {
        val decomposed = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFKD)
        val sb = StringBuilder()
        var lastSpace = true
        for (c in decomposed) {
            when {
                Character.getType(c) == Character.NON_SPACING_MARK.toInt() -> Unit
                c.isLetterOrDigit() -> {
                    sb.append(c)
                    lastSpace = false
                }
                !lastSpace -> {
                    sb.append(' ')
                    lastSpace = true
                }
            }
        }
        return sb.toString().trim()
    }

    private val transferFlow = TransferFlow(this) { reloadLibrary() }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        transferFlow.onResult(requestCode, resultCode, data)
    }

    private fun showLibraryOptions(manga: StoredManga) {
        if (isLite()) {
            val liteEntries = listOf(
                getString(R.string.open) to { openDetails(manga, downloadedOnly = false) },
                getString(R.string.unfavorite) to { confirmUnfavorite(manga) }
            )
            AlertDialog.Builder(this)
                .setTitle(manga.title)
                .setItems(liteEntries.map { it.first }.toTypedArray()) { _, which ->
                    liteEntries.getOrNull(which)?.second?.invoke()
                }
                .show().withBlurBehind()
            return
        }
        val entries = listOf(
            getString(R.string.open) to { openDetails(manga, downloadedOnly = false) },
            getString(R.string.move_to_shelf) to { showShelfDialog(manga) },
            getString(R.string.transfer_action) to {
                transferFlow.start(manga.sourceId, manga.url, manga.title)
            },
            getString(R.string.unfavorite) to { confirmUnfavorite(manga) }
        )
        val orderedEntries = when {
            MihonAdapter.isMihonSource(manga.sourceId) ->
                entries.filterIndexed { index, _ -> index != 2 }
            App.prefs.isSourceFailing(manga.sourceId) ->
                listOf(entries[2], entries[0], entries[1], entries[3])
            else -> entries
        }
        AlertDialog.Builder(this)
            .setTitle(manga.title)
            .setItems(orderedEntries.map { it.first }.toTypedArray()) { _, which ->
                orderedEntries.getOrNull(which)?.second?.invoke()
            }
            .show().withBlurBehind()
    }

    private fun confirmUnfavorite(manga: StoredManga) {
        val remove = {
            App.library.removeFavorite(manga.sourceId, manga.url)
            reloadLibrary()
        }
        if (!App.prefs.confirmDelete) {
            remove()
            toast(getString(R.string.favorite_removed))
            return
        }
        AlertDialog.Builder(this)
            .setTitle(manga.title)
            .setMessage(getString(R.string.unfavorite) + "?")
            .setPositiveButton(R.string.unfavorite) { _, _ -> remove() }
            .setNegativeButton(R.string.cancel, null)
            .show().withBlurBehind()
    }

    private fun showShelfDialog(manga: StoredManga) {
        val values = listOf(Prefs.CAT_READING, Prefs.CAT_COMPLETED, Prefs.CAT_ON_HOLD, "")
        val labels = arrayOf(
            getString(R.string.shelf_reading),
            getString(R.string.shelf_completed),
            getString(R.string.shelf_on_hold),
            getString(R.string.shelf_none)
        )
        val checked = values.indexOf(manga.category).coerceAtLeast(3)
        AlertDialog.Builder(this)
            .setTitle(R.string.move_to_shelf)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                App.library.setCategory(manga.sourceId, manga.url, values[which])
                window.decorView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                toast(getString(R.string.category_assigned, labels[which]))
                reloadLibrary()
                dialog.dismiss()
            }
            .show().withBlurBehind()
    }

    // Virtual smart shelves are filters only: selected through the same
    // libraryCategory pref as manual shelves, never written to
    // StoredManga.category (showShelfDialog above stays manual-only).
    private val shelfValues: List<String> by lazy {
        if (isLite()) {
            listOf("")
        } else {
            listOf(
                "", Prefs.CAT_READING, Prefs.CAT_COMPLETED, Prefs.CAT_ON_HOLD,
                SMART_CATCHUP, SMART_ALMOST, SMART_DORMANT
            )
        }
    }

    private fun matchesShelf(
        m: StoredManga,
        shelf: String,
        now: Long = System.currentTimeMillis()
    ): Boolean = when (shelf) {
        "" -> true
        SMART_CATCHUP ->
            m.chapterCount >= 20 && m.readCount >= 1 &&
                m.readCount < m.chapterCount * 0.5
        SMART_ALMOST ->
            m.chapterCount > 0 && m.readCount >= m.chapterCount * 0.9 &&
                m.readCount < m.chapterCount
        SMART_DORMANT ->
            m.category == Prefs.CAT_ON_HOLD ||
                (m.lastUpdated > 0 &&
                    m.lastUpdated < now - 45L * 24 * 60 * 60 * 1000 &&
                    m.readCount >= 1 && m.readCount < m.chapterCount)
        else -> m.category == shelf
    }

    private fun buildShelfChips() {
        shelfTrack = findViewById(R.id.shelfTrack)
        shelfIndicator = findViewById(R.id.shelfIndicator)
        shelfScroll = findViewById(R.id.shelfScroll)
        val row = findViewById<LinearLayout>(R.id.shelfRow)
        val labels = listOf(
            getString(R.string.filter_all),
            getString(R.string.shelf_reading),
            getString(R.string.shelf_completed),
            getString(R.string.shelf_on_hold),
            getString(R.string.shelf_catchup),
            getString(R.string.shelf_almost_done),
            getString(R.string.shelf_dormant)
        )
        shelfLabels = labels
        for ((index, pair) in shelfValues.zip(labels).withIndex()) {
            val (value, label) = pair
            val seg = TextView(this)
            seg.text = label
            seg.textSize = 12f
            seg.maxLines = 1
            seg.ellipsize = android.text.TextUtils.TruncateAt.END
            seg.gravity = Gravity.CENTER
            seg.minHeight = dp(44)
            seg.setBackgroundResource(R.drawable.bg_chip)
            // setBackgroundResource resets padding, so apply Start/End after it.
            seg.setPaddingRelative(dp(12), dp(8), dp(12), dp(8))
            seg.setTypeface(appTypeface("sans-serif-medium"))
            seg.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                App.prefs.libraryCategory = value
                styleShelfChips()
                reloadLibrary()
            }
            seg.pressScale(0.94f)
            val segLp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            segLp.marginEnd = if (index == shelfValues.lastIndex) 0 else dp(8)
            row.addView(seg, segLp)
            shelfChips.add(seg)
        }
        styleShelfChips()
    }

    private fun shelfIndex(): Int =
        shelfValues.indexOf(App.prefs.libraryCategory).coerceAtLeast(0)

    private fun styleShelfChips() {
        if (shelfChips.isEmpty()) return
        var activeChip: TextView? = null
        for ((i, seg) in shelfChips.withIndex()) {
            val active = i < shelfValues.size &&
                App.prefs.libraryCategory == shelfValues[i]
            if (active) activeChip = seg
            val baseLabel = shelfLabels.getOrNull(i).orEmpty()
            if (baseLabel.isNotEmpty() && i < shelfValues.size) {
                seg.text = baseLabel + " · " + (shelfCounts[shelfValues[i]] ?: 0)
            }
            val topPadding = seg.paddingTop
            val bottomPadding = seg.paddingBottom
            seg.setBackgroundResource(
                if (active) R.drawable.bg_chip_active else R.drawable.bg_chip
            )
            seg.setPaddingRelative(dp(12), topPadding, dp(12), bottomPadding)
            seg.setTextColor(
                if (active) attrColor(R.attr.on_primary_container) else getColor(R.color.muted)
            )
            seg.setTypeface(
                appTypeface("sans-serif-medium"),
                if (active) Typeface.BOLD else Typeface.NORMAL
            )
            seg.isSelected = active
            if (Build.VERSION.SDK_INT >= 30) {
                seg.stateDescription =
                    if (active) getString(R.string.state_selected) else null
            }
        }
        val target = activeChip ?: shelfChips.getOrNull(shelfIndex()) ?: return
        shelfScroll.post {
            val viewportLeft = shelfScroll.scrollX
            val viewportRight = viewportLeft + shelfScroll.width
            if (shelfScroll.width == 0 || target.left < viewportLeft ||
                target.right > viewportRight
            ) {
                val destX = (target.left - dp(16)).coerceAtLeast(0)
                if (MOTION_ENABLED) {
                    shelfScroll.smoothScrollTo(destX, 0)
                } else {
                    shelfScroll.scrollTo(destX, 0)
                }
            }
        }
    }

    private fun ensureBrowse() {
        val current = App.prefs.sourceId
        val pins = App.prefs.pinnedSources
        if (current != sourceId || pins != browsePins) {
            sourceId = current
            browsePins = pins
            browseLoaded = false
        }
        if (!browseLoaded) {
            updateSourceLabel()
            load(1, reset = true, append = false)
        }
    }

    private fun prettySource(id: String): String =
        if (MihonAdapter.isMihonSource(id)) {
            MihonExtensionLoader.sourceById(id)?.name
                ?: id.removePrefix("mihon:").substringBefore('#').ifBlank { "Mihon" }
        } else {
            id.substringAfter(':').lowercase()
                .replace('_', ' ')
                .replaceFirstChar { it.uppercase() }
        }

    private fun withSourceHealth(name: String): String =
        if (App.prefs.isSourceFailing(sourceId)) "$name ⚠" else name

    private fun updateSourceLabel() {
        val lite = isLite()
        val pins = if (lite) emptyList() else App.prefs.pinnedSources
        resolvedSourceName = null
        sourceChip.text = withSourceHealth(prettySource(sourceId))
        sourceCell.contentDescription = getString(R.string.cd_choose_source) +
            if (pins.size > 1) getString(R.string.source_longpress_cycle_hint_suffix) else ""
        val global = !lite && App.prefs.globalSearch
        scopeChip.visible(!lite && pins.isNotEmpty())
        scopeChip.contentDescription = getString(R.string.cd_search_scope) + ": " +
            getString(if (global) R.string.search_scope_all else R.string.search_scope_single)
        scopeChip.text = getString(
            if (global) R.string.scope_all_short else R.string.scope_single_short
        )
        scopeChip.setBackgroundResource(
            if (global) R.drawable.bg_chip_active else R.drawable.bg_chip
        )
        val scopeColor =
            if (global) attrColor(R.attr.on_primary_container) else getColor(R.color.muted)
        scopeChip.setTextColor(scopeColor)
        scopeChip.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(scopeColor)
        val hint = if (global && pins.isNotEmpty()) {
            getString(R.string.search_hint_global, pins.size)
        } else {
            getString(R.string.search_hint_single, resolvedSourceName ?: prettySource(sourceId))
        }
        searchInput.hint = hint
        searchLauncher.text = hint
        val requested = sourceId
        App.bg {
            val name = if (MihonAdapter.isMihonSource(requested)) {
                if (MihonExtensionLoader.sourceById(requested) == null &&
                    MihonAdapter.enabled(applicationContext)
                ) {
                    runCatching { MihonExtensionLoader.loadAll(applicationContext) }
                }
                MihonExtensionLoader.sourceById(requested)?.name ?: prettySource(requested)
            } else {
                runCatching { Engine.sourceName(requested) }
                    .getOrDefault(prettySource(requested))
            }
            App.ui {
                if (requested == sourceId) {
                    resolvedSourceName = name
                    sourceChip.text = withSourceHealth(name)
                    val freshHint = if (!isLite() && App.prefs.globalSearch && App.prefs.pinnedSources.isNotEmpty()) {
                        getString(R.string.search_hint_global, App.prefs.pinnedSources.size)
                    } else {
                        getString(R.string.search_hint_single, name)
                    }
                    searchInput.hint = freshHint
                    searchLauncher.text = freshHint
                    updateBrowseHeader()
                }
            }
        }
    }

    private fun submitSearch() {
        query = searchInput.text?.toString()?.trim().orEmpty()
        if (!isLite()) App.prefs.rememberSearch(query)
        hideKeyboard(searchInput)
        // Submitting an empty query in launcher mode just closes the field,
        // mirroring ✕/Back, instead of leaving an empty field stranded open.
        if (!isLite() && query.isEmpty() &&
            App.prefs.searchBarMode == Prefs.SEARCH_BUTTON) {
            collapseSearch()
        } else {
            applySearchDeck()
        }
        load(1, reset = true, append = false)
    }

    private fun storedManga(row: BrowseRow): StoredManga {
        val manga = row.manga
        return StoredManga(
            title = manga.title,
            url = manga.url,
            coverUrl = CoverResolver.bestCover(
                row.sourceId,
                manga.url,
                manga.coverUrl.ifBlank { manga.largeCoverUrl }
            ),
            sourceId = row.sourceId,
            author = manga.authors.joinToString(", "),
            description = manga.description.orEmpty()
        )
    }

    /**
     * Wide-screen two-pane browse: moves the existing browse column beside a
     * 400dp preview pane. Existing views are reparented, never recreated, so
     * every field bound in onCreate stays valid. Runs once per instance.
     */
    private fun setupWideBrowsePreview() {
        if (previewActive) return
        if (resources.configuration.screenWidthDp < 840) return
        val tab = browseTab as? LinearLayout ?: return
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1f
            )
        }
        // Preserve each child's LayoutParams (both parents are vertical
        // LinearLayouts, so type and weights carry over unchanged).
        while (tab.childCount > 0) {
            val child = tab.getChildAt(0)
            val lp = child.layoutParams
            tab.removeView(child)
            if (lp != null) left.addView(child, lp) else left.addView(child)
        }
        tab.orientation = LinearLayout.HORIZONTAL
        tab.addView(left, left.layoutParams)
        val divider = View(this).apply {
            setBackgroundColor(getColor(R.color.divider))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = LinearLayout.LayoutParams(
                dp(1).coerceAtLeast(1),
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        tab.addView(divider, divider.layoutParams)
        val pane = layoutInflater.inflate(R.layout.view_browse_preview, tab, false)
        tab.addView(pane, pane.layoutParams)
        previewEmpty = pane.findViewById(R.id.previewEmpty)
        previewScroll = pane.findViewById(R.id.previewScroll)
        previewCover = pane.findViewById(R.id.previewCover)
        previewTitle = pane.findViewById(R.id.previewTitle)
        previewAuthor = pane.findViewById(R.id.previewAuthor)
        previewMeta = pane.findViewById(R.id.previewMeta)
        previewTags = pane.findViewById(R.id.previewTags)
        previewDesc = pane.findViewById(R.id.previewDesc)
        previewChaptersTitle = pane.findViewById(R.id.previewChaptersTitle)
        previewChapters = pane.findViewById(R.id.previewChapters)
        previewOpen = pane.findViewById(R.id.previewOpen)
        previewRead = pane.findViewById(R.id.previewRead)
        previewFavorite = pane.findViewById(R.id.previewFavorite)
        previewSkeleton = pane.findViewById(R.id.previewSkeleton)
        previewOpen?.setOnClickListener {
            val row = previewRow ?: return@setOnClickListener
            openDetails(storedManga(row), downloadedOnly = false)
        }
        previewRead?.setOnClickListener {
            val row = previewRow ?: return@setOnClickListener
            val first = orderedChapters(
                previewDetails?.chapters ?: emptyList(),
                newestFirst = false
            ).firstOrNull()
            if (first == null) {
                toast(getString(R.string.empty_chapters))
                return@setOnClickListener
            }
            val stored = storedManga(row)
            startActivity(
                Intent(this, ReaderActivity::class.java).apply {
                    putExtra(ReaderActivity.EXTRA_SOURCE_ID, stored.sourceId)
                    putExtra(ReaderActivity.EXTRA_MANGA_URL, stored.url)
                    putExtra(ReaderActivity.EXTRA_MANGA_TITLE, stored.title)
                    putExtra(
                        ReaderActivity.EXTRA_COVER,
                        CoverResolver.bestCover(stored.sourceId, stored.url, stored.coverUrl)
                    )
                    putExtra(ReaderActivity.EXTRA_CHAPTER_ID, first.id)
                    putExtra(ReaderActivity.EXTRA_CHAPTER_URL, first.url)
                    putExtra(ReaderActivity.EXTRA_CHAPTER_TITLE, first.title)
                    putExtra(ReaderActivity.EXTRA_START_PAGE, 0)
                }
            )
        }
        previewFavorite?.setOnClickListener {
            val row = previewRow ?: return@setOnClickListener
            val stored = storedManga(row)
            val enriched = stored.copy(
                chapterCount = previewDetails?.chapters?.size ?: stored.chapterCount,
                readCount = App.library.readChapters(row.sourceId, row.manga.url).size,
                lastUpdated = previewDetails?.chapters?.maxOfOrNull { it.uploadDate }
                    ?: stored.lastUpdated,
                state = previewDetails?.info?.state ?: stored.state
            )
            val nowFavorite = App.library.toggleFavorite(enriched)
            toast(
                getString(
                    if (nowFavorite) R.string.favorite_added else R.string.favorite_removed
                )
            )
            previewFavorite?.isSelected = nowFavorite
        }
        previewActive = true
    }

    private fun invalidatePreview() {
        previewGeneration++
        previewRow = null
        previewDetails = null
        previewFavorite?.isSelected = false
        previewSkeleton?.stop()
        previewScroll?.visible(false)
        previewEmpty?.visible(true)
        previewEmpty?.text = getString(R.string.preview_select_cover)
    }

    /** Loads details for the wide preview pane; stale responses are dropped. */
    private fun updatePreview(row: BrowseRow) {
        if (!previewActive) return
        val generation = ++previewGeneration
        previewRow = row
        previewDetails = null
        previewEmpty?.text = getString(R.string.preview_select_cover)
        previewEmpty?.visible(false)
        previewScroll?.visible(false)
        previewSkeleton?.apply {
            detailsMode = true
            play()
        }
        App.bg {
            val cachedFirst = App.details.get(row.sourceId, row.manga.url)
            if (cachedFirst != null) {
                App.ui {
                    if (generation != previewGeneration) return@ui
                    previewSkeleton?.stop()
                    bindPreview(row, cachedFirst)
                    previewScroll?.visible(true)
                    previewEmpty?.visible(false)
                }
            }
            val isMihon = MihonAdapter.isMihonSource(row.sourceId)
            val outcome = try {
                if (isMihon && MihonExtensionLoader.sourceById(row.sourceId) == null &&
                    MihonAdapter.enabled(applicationContext)
                ) {
                    runCatching { MihonExtensionLoader.loadAll(applicationContext) }
                }
                val fetched = if (isMihon) {
                    MihonAdapter.details(row.sourceId, row.manga.url)
                } else {
                    Engine.details(row.sourceId, row.manga.url)
                }
                val cached = fetched.toCached(row.sourceId)
                App.details.put(cached)
                Result.success(cached)
            } catch (t: Throwable) {
                Result.failure(t)
            }
            App.ui {
                if (generation != previewGeneration) return@ui
                outcome.onSuccess { cached ->
                    if (!isMihon) App.prefs.recordSourceSuccess(row.sourceId)
                    previewSkeleton?.stop()
                    bindPreview(row, cached)
                    previewScroll?.visible(true)
                }.onFailure {
                    if (!isMihon) App.prefs.recordSourceFailure(row.sourceId)
                    previewSkeleton?.stop()
                    if (previewDetails == null) {
                        previewScroll?.visible(false)
                        previewEmpty?.text = getString(R.string.preview_load_failed)
                        previewEmpty?.visible(true)
                    }
                }
            }
        }
    }

    private fun bindPreview(row: BrowseRow, cached: CachedDetails) {
        previewDetails = cached
        val info = cached.info
        val stored = storedManga(row)
        previewFavorite?.isSelected = App.library.isFavorite(stored.sourceId, stored.url)
        previewCover?.let { CoverResolver.loadManga(row.sourceId, row.manga, it) }
        previewTitle?.text = info.title.ifBlank { row.manga.title }
        previewAuthor?.text = info.author.ifBlank { getString(R.string.unknown_author) }
        previewMeta?.text = listOf(
            info.state,
            prettySource(row.sourceId),
            getString(R.string.chapters_heading, cached.chapters.size)
        ).filter { it.isNotBlank() }.joinToString(" · ")
        val tags = info.tags.trim()
        previewTags?.text = tags
        previewTags?.visible(tags.isNotBlank())
        val desc = info.description.trim()
        previewDesc?.text = desc
        previewDesc?.visible(desc.isNotBlank())
        previewChapters?.removeAllViews()
        for (chapter in orderedChapters(cached.chapters, newestFirst = false)
            .takeLast(5).reversed()) {
            val label = TextView(this)
            label.text = chapter.title
            label.textSize = 13f
            label.setTextColor(getColor(R.color.muted))
            label.setPadding(0, dp(6), 0, dp(6))
            previewChapters?.addView(
                label,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        val hasChapters = cached.chapters.isNotEmpty()
        previewChaptersTitle?.visible(hasChapters)
        previewChapters?.visible(hasChapters)
        previewScroll?.scrollTo(0, 0)
        previewScroll?.fadeIn(260, blur = false)
    }

    private fun load(targetPage: Int, reset: Boolean, append: Boolean) {
        if (append && (loading || !hasNext)) return
        val generation = ++loadGeneration
        loading = true
        appendLoading = append
        appendFailed = false
        streamingFailed = 0
        browseLoaded = true
        if (reset) {
            browseItems.clear()
            browseRows.clear()
            sourceBuckets.clear()
            sourcePages.clear()
            exhaustedSources.clear()
            invalidatePreview()
            resultFilter = null
            sourceFilterScroll.visible(false)
            browseAdapter.notifyDataSetChanged()
            browseScrolledDuringLoad = false
            browseEntrance.reset()
            emptyPanel.animateVisible(false)
            browseSkeleton.columns =
                effectiveColumns(App.prefs.browseColumns, subtractPreviewPane = true)
            browseSkeleton.minDisplayMs = 250L
            browseSkeleton.play()
            updateBrowseHeader()
        }
        waveBuckets.clear()
        waveAppend = append
        if (append) appendBase = browseItems.toList()
        btnBrowseRefresh.isEnabled = false
        updateBrowseFooter()

        val requestedSource = sourceId
        val requestedQuery = query
        val requestedPins = App.prefs.pinnedSources
        val multi = !isLite() && requestedQuery.isNotEmpty() && requestedPins.isNotEmpty() &&
            App.prefs.globalSearch
        multiSearch = multi
        val allSources = if (multi) requestedPins else listOf(requestedSource)
        val sources = if (append) allSources.filter { it !in exhaustedSources } else allSources
        val totalSources = sources.size
        var remaining = totalSources
        var failed = 0
        var lastError: Throwable? = null

        for (sid in sources) {
            val sidPage = if (append) {
                (sourcePages[sid] ?: 0) + 1
            } else {
                targetPage
            }
            App.bg {
                val isMihon = MihonAdapter.isMihonSource(sid)
                val outcome = try {
                    if (isMihon && MihonExtensionLoader.sourceById(sid) == null &&
                        MihonAdapter.enabled(applicationContext)
                    ) {
                        runCatching { MihonExtensionLoader.loadAll(applicationContext) }
                    }
                    val result = if (isMihon) {
                        if (requestedQuery.isEmpty()) {
                            MihonAdapter.popular(sid, sidPage)
                        } else {
                            MihonAdapter.search(sid, requestedQuery, sidPage)
                        }
                    } else if (requestedQuery.isEmpty()) {
                        Engine.popular(sid, sidPage)
                    } else {
                        Engine.search(sid, requestedQuery, sidPage)
                    }
                    Result.success(result.entries.map { BrowseRow(it, sid) } to result.hasNextPage)
                } catch (t: Throwable) {
                    Result.failure(t)
                }
                App.ui {
                    if (generation != loadGeneration) return@ui
                    remaining--
                    outcome.onSuccess { (rows, next) ->
                        if (!isMihon) App.prefs.recordSourceSuccess(sid)
                        sourcePages[sid] = sidPage
                        if (next) exhaustedSources.remove(sid) else exhaustedSources.add(sid)
                        sourceBuckets.getOrPut(sid) { mutableListOf() }.addAll(rows)
                        waveBuckets.getOrPut(sid) { mutableListOf() }.addAll(rows)
                        rebuildBrowseItems()
                        renderBrowse(keepScroll = append || browseScrolledDuringLoad)
                        updateSourceFilterRow()
                    }.onFailure { error ->
                        if (!isMihon) App.prefs.recordSourceFailure(sid)
                        failed++
                        streamingFailed = failed
                        lastError = error
                        // Surface partial failures as results stream in, not
                        // only in the end-of-load toast.
                        updateBrowseHeader()
                    }
                    if (browseItems.isEmpty() && remaining > 0) browseSkeleton.play()
                    else browseSkeleton.stop()
                    if (remaining == 0) {
                        loading = false
                        appendLoading = false
                        page = targetPage
                        hasNext = allSources.any { it !in exhaustedSources }
                        btnBrowseRefresh.isEnabled = true
                        browseSkeleton.stop()
                        appendFailed = append && failed > 0 && browseItems.isNotEmpty()
                        if (appendFailed) lastAppendFailAt = System.currentTimeMillis()
                        if (browseItems.isEmpty()) {
                            showEmpty(failed > 0, lastError)
                        } else {
                            emptyPanel.animateVisible(false)
                            renderBrowse(keepScroll = append || browseScrolledDuringLoad)
                            if (reset && !browseScrolledDuringLoad) browseList.setSelection(0)
                            if (reset && previewActive && previewRow == null) {
                                browseItems.firstOrNull()?.let { updatePreview(it) }
                            }
                        }
                        if (multi && failed > 0) {
                            toast(getString(R.string.some_sources_failed, failed))
                        }
                    }
                }
            }
        }
    }

    /** Round-robin merge so the fastest source doesn't dominate the top. */
    private fun interleave(buckets: Map<String, List<BrowseRow>>): List<BrowseRow> {
        val lists = buckets.values.filter { it.isNotEmpty() }
        val out = ArrayList<BrowseRow>(lists.sumOf { it.size })
        var round = 0
        var added = true
        while (added) {
            added = false
            for (list in lists) {
                if (round < list.size) {
                    out.add(list[round])
                    added = true
                }
            }
            round++
        }
        return out
    }

    private fun rebuildBrowseItems() {
        val merged = when {
            !multiSearch -> sourceBuckets.values.flatten()
            waveAppend -> appendBase + interleave(waveBuckets)
            else -> interleave(sourceBuckets)
        }
        val filter = resultFilter
        browseItems.clear()
        browseItems.addAll(
            if (filter == null) merged else merged.filter { it.sourceId == filter }
        )
    }

    /** A single source-scope chip that opens the filter sheet while global results stream in. */
    private fun updateSourceFilterRow() {
        val show = multiSearch && sourceBuckets.isNotEmpty()
        sourceFilterScroll.animateVisible(show)
        if (!show) return
        sourceFilterRow.removeAllViews()
        val total = sourceBuckets.values.sumOf { it.size }
        val sid = resultFilter
        val label = if (sid == null) {
            getString(R.string.source_filter_all, total)
        } else {
            "${prettySource(sid)} (${sourceBuckets[sid]?.size ?: 0})"
        }
        sourceFilterRow.addView(
            sourceFilterChip(label, sid != null, dropdown = true) { showSourceFilterDialog() }
        )
    }

    private fun showSourceFilterDialog() {
        val total = sourceBuckets.values.sumOf { it.size }
        val ids = sourceBuckets.keys.toList()
        val labels = ArrayList<String>(ids.size + 1)
        labels.add(getString(R.string.source_filter_all, total))
        for (sid in ids) {
            labels.add("${prettySource(sid)} (${sourceBuckets[sid]?.size ?: 0})")
        }
        val checked = if (resultFilter == null) 0 else ids.indexOf(resultFilter) + 1
        AlertDialog.Builder(this)
            .setTitle(R.string.filter_by_source)
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                resultFilter = if (which == 0) null else ids[which - 1]
                dialog.dismiss()
                applyResultFilter()
            }
            .show().withBlurBehind()
    }

    private fun applyResultFilter() {
        window.decorView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        invalidatePreview()
        rebuildBrowseItems()
        browseEntrance.reset()
        renderBrowse(keepScroll = false)
        updateSourceFilterRow()
    }

    private fun sourceFilterChip(
        label: String,
        active: Boolean,
        dropdown: Boolean = false,
        onClick: () -> Unit
    ): TextView {
        val chip = TextView(this)
        chip.text = label
        chip.textSize = 12f
        chip.maxLines = 1
        chip.setPadding(dp(13), dp(4), dp(13), dp(4))
        chip.setBackgroundResource(if (active) R.drawable.bg_chip_active else R.drawable.bg_chip)
        chip.minHeight = dp(44)
        chip.isSelected = active
        if (Build.VERSION.SDK_INT >= 30) {
            chip.stateDescription =
                if (active) getString(R.string.state_selected) else null
        }
        chip.gravity = Gravity.CENTER_VERTICAL
        val color = if (active) attrColor(R.attr.on_primary_container) else getColor(R.color.muted)
        chip.setTextColor(color)
        chip.typeface = appTypeface("sans-serif-medium")
        if (dropdown) {
            chip.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_arrow_down, 0)
            chip.compoundDrawablePadding = dp(6)
            chip.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(color)
        }
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.marginEnd = dp(8)
        chip.layoutParams = lp
        chip.setOnClickListener { onClick() }
        chip.pressScale(0.94f)
        return chip
    }

    /** Re-chunks results into three-across rows and refreshes the header/footer. */
    private fun renderBrowse(keepScroll: Boolean) {
        val first = if (keepScroll) browseList.firstVisiblePosition else 0
        val top = if (keepScroll) browseList.getChildAt(0)?.top ?: 0 else 0
        browseRows.clear()
        val showFeatured = !isLite() && browseItems.firstOrNull() != null && query.isBlank() &&
            !multiSearch && App.prefs.browseFeatured
        val gridItems = if (showFeatured) browseItems.drop(1) else browseItems
        browseRows.addAll(gridItems.chunked(effectiveColumns(App.prefs.browseColumns, subtractPreviewPane = true)))
        browseAdapter.notifyDataSetChanged()
        updateBrowseHeader()
        updateBrowseFooter()
        if (keepScroll) {
            if (first > 0) browseList.setSelectionFromTop(first, top)
        } else {
            browseList.setSelection(0)
        }
    }

    private fun updateBrowseHeader() {
        val first = browseItems.firstOrNull()
        val showFeatured = !isLite() && browseItems.firstOrNull() != null && query.isBlank() &&
            !multiSearch && App.prefs.browseFeatured
        val featuredWasVisible = featuredCard.visibility == View.VISIBLE
        featuredDesc.visible(false)
        featuredCard.visible(showFeatured)
        if (showFeatured && !featuredWasVisible) featuredCard.popIn()
        if (showFeatured) {
            val manga = first!!.manga
            featuredTitle.text = manga.title
            val author = manga.authors.joinToString(", ")
            featuredAuthor.text = author
            featuredAuthor.visible(author.isNotBlank())
            CoverResolver.loadManga(first.sourceId, manga, featuredBg)
        }

        val count = browseItems.size
        contextBar.visible(count > 0)
        if (count == 0) return
        sectionTitle.text = if (query.isBlank()) {
            getString(R.string.browse_popular)
        } else {
            getString(R.string.browse_results_for, query)
        }
        sectionMeta.text = when {
            multiSearch && loading -> {
                val base = getString(
                    R.string.searching_sources, sourceBuckets.size, App.prefs.pinnedSources.size
                )
                if (streamingFailed > 0) {
                    "$base · ${getString(R.string.some_sources_failed, streamingFailed)}"
                } else {
                    base
                }
            }
            multiSearch && streamingFailed > 0 && resultFilter == null -> {
                val base = getString(R.string.browse_meta_multi, sourceBuckets.size, count)
                "$base · ${getString(R.string.some_sources_failed, streamingFailed)}"
            }
            resultFilter != null ->
                getString(R.string.browse_meta, prettySource(resultFilter!!), count)
            multiSearch ->
                getString(R.string.browse_meta_multi, sourceBuckets.size, count)
            else -> getString(R.string.browse_meta, resolvedSourceName ?: prettySource(sourceId), count)
        }
    }

    private fun updateBrowseFooter() {
        footerProgress.visible(appendLoading)
        footerText.setTextColor(getColor(R.color.faint))
        footerText.text = when {
            appendLoading -> getString(R.string.browse_loading_more)
            appendFailed -> {
                footerText.setTextColor(attrColor(R.attr.accent))
                getString(R.string.browse_load_more_failed)
            }
            !App.prefs.browseInfinite && hasNext && !loading ->
                getString(R.string.browse_load_more)
            browseItems.isNotEmpty() && !loading && !hasNext -> getString(R.string.browse_end)
            else -> ""
        }
    }

    private fun showEmpty(isError: Boolean, error: Throwable?) {
        emptyPanel.animateVisible(true)
        if (isError) {
            empty.text = getString(R.string.error)
            val hintParts = mutableListOf<String>()
            error?.message?.takeIf { it.isNotBlank() }?.let { hintParts.add(it) }
            if (App.prefs.isSourceFailing(sourceId)) {
                hintParts.add(getString(R.string.source_unavailable_hint))
            }
            emptyHint.text = hintParts.joinToString("\n")
            val remap = App.prefs.sourceRemap(sourceId)?.takeIf { it != sourceId }
            if (remap != null) {
                btnEmptyAction.text = getString(R.string.source_switch_to, prettySource(remap))
                btnEmptyAction.setOnClickListener {
                    App.prefs.sourceId = remap
                    sourceId = remap
                    updateSourceLabel()
                    load(1, reset = true, append = false)
                }
            } else {
                btnEmptyAction.text = getString(R.string.retry)
                btnEmptyAction.setOnClickListener { load(1, reset = true, append = false) }
            }
        } else {
            empty.text = if (query.isBlank()) {
                getString(R.string.no_results)
            } else {
                getString(R.string.browse_empty_for, query)
            }
            emptyHint.text = getString(R.string.browse_empty_hint)
            btnEmptyAction.text = getString(R.string.browse_change_source)
            btnEmptyAction.setOnClickListener {
                startActivity(Intent(this, SourceActivity::class.java))
            }
        }
    }

    private fun showBrowseOptions(row: BrowseRow) {
        val stored = storedManga(row)
        val favorite = App.library.isFavorite(stored.sourceId, stored.url)
        AlertDialog.Builder(this)
            .setTitle(row.manga.title)
            .setItems(
                arrayOf(
                    getString(R.string.open),
                    getString(if (favorite) R.string.unfavorite else R.string.favorite)
                )
            ) { _, which ->
                if (which == 0) {
                    openDetails(stored, downloadedOnly = false)
                } else {
                    val nowFavorite = App.library.toggleFavorite(stored)
                    previewRow?.let { current ->
                        if (current.sourceId == row.sourceId &&
                            current.manga.url == row.manga.url
                        ) {
                            previewFavorite?.isSelected = nowFavorite
                        }
                    }
                    toast(
                        getString(
                            if (nowFavorite) R.string.favorite_added else R.string.favorite_removed
                        )
                    )
                }
            }
            .show().withBlurBehind()
    }

    private fun reloadHistory() {
        historyRows.clear()
        for (h in App.library.history()) {
            val progressText = if (h.total > 0) {
                " · " + getString(R.string.page_of, h.page + 1, h.total)
            } else {
                ""
            }
            val subtitle = buildString {
                append(h.chapterTitle)
                append(progressText)
            }
            historyRows.add(
                HistoryRow(
                    manga = h.manga,
                    subtitle = subtitle,
                    chapterId = h.chapterId,
                    chapterUrl = h.chapterUrl,
                    chapterTitle = h.chapterTitle,
                    page = h.page,
                    total = h.total,
                    updatedAt = h.updatedAt
                )
            )
        }
        if (!historyEntrancePrimed) {
            historyEntrance.reset()
            historyEntrancePrimed = true
        }
        historyAdapter.notifyDataSetChanged()
        historyEmpty.animateVisible(historyRows.isEmpty())
        historyEmptyWrap.animateVisible(historyRows.isEmpty())
        historyHint.visible(historyRows.isNotEmpty())
        historyList.visible(historyRows.isNotEmpty())
        updateContinueReadingShortcut()
    }

    /** Publishes the most-recent history entry as the launcher continue-reading shortcut. */
    private fun updateContinueReadingShortcut() {
        val latest = if (App.prefs.incognito) null else App.library.history().firstOrNull()
        val key = latest?.let {
            "${it.manga.sourceId}|${it.manga.url}|${it.chapterId}|${it.page}|${it.manga.coverUrl}"
        } ?: "EMPTY"
        if (key == lastShortcutKey) return
        lastShortcutKey = key
        val publishGen = ++shortcutPublishGen
        App.bg {
            try {
                val shortcutManager =
                    getSystemService(SHORTCUT_SERVICE) as? ShortcutManager ?: return@bg
                if (publishGen != shortcutPublishGen) return@bg
                if (latest == null) {
                    shortcutManager.dynamicShortcuts = emptyList()
                    return@bg
                }
                val rawTitle = latest.manga.title.ifBlank { latest.chapterTitle }
                val truncatedTitle =
                    if (rawTitle.length > 25) rawTitle.take(24) + "…" else rawTitle
                val label = getString(R.string.continue_reading_shortcut, truncatedTitle)
                val intent = Intent(this@MainActivity, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    putExtra("mf_shortcut", "continue")
                }
                // Warm the memoized cover off the main thread; the Main route
                // re-resolves it fresh in openReader() when tapped.
                CoverResolver.bestCover(
                    latest.manga.sourceId,
                    latest.manga.url,
                    latest.manga.coverUrl
                )
                val info = ShortcutInfo.Builder(this@MainActivity, "continue_reading")
                    .setShortLabel(label)
                    .setLongLabel(label)
                    .setIcon(Icon.createWithResource(this@MainActivity, R.mipmap.ic_launcher))
                    .setIntent(intent)
                    .build()
                if (publishGen != shortcutPublishGen) return@bg
                shortcutManager.setDynamicShortcuts(listOf(info))
            } catch (_: Throwable) {
                // Best effort: a launcher rejecting the shortcut must not break History.
            }
        }
    }

    private fun confirmRemoveHistory(row: HistoryRow) {
        val remove = {
            App.library.removeHistory(row.manga.sourceId, row.manga.url)
            reloadHistory()
        }
        if (!App.prefs.confirmDelete) {
            remove()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(row.manga.title)
            .setMessage(getString(R.string.remove_from_history_confirm, row.manga.title))
            .setPositiveButton(R.string.delete) { _, _ -> remove() }
            .setNegativeButton(R.string.cancel, null)
            .show().withBlurBehind()
    }

    private fun confirmClearHistory() {
        val clear = {
            App.library.clearHistory()
            reloadHistory()
        }
        if (!App.prefs.confirmDelete) {
            clear()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.clear_history)
            .setMessage(R.string.clear_history_confirm)
            .setPositiveButton(R.string.clear_history) { _, _ -> clear() }
            .setNegativeButton(R.string.cancel, null)
            .show().withBlurBehind()
    }

    private fun reloadDownloads() {
        downloadsSignature = App.downloads.list()
            .let { it.size to it.sumOf { entry -> entry.count } }
        val groups = App.downloads.list()
            .groupBy { it.sourceId to it.mangaUrl }
            .toList()
            .sortedByDescending { (_, entries) -> entries.maxOfOrNull { it.createdAt } ?: 0L }

        seriesRows.clear()
        for ((_, entries) in groups) {
            val first = entries.first()
            seriesRows.add(
                SeriesRow(
                    manga = StoredManga(
                        title = first.mangaTitle,
                        url = first.mangaUrl,
                        coverUrl = first.coverUrl,
                        sourceId = first.sourceId
                    ),
                    entries = entries
                )
            )
        }
        if (!downloadsEntrancePrimed) {
            downloadsEntrance.reset()
            downloadsEntrancePrimed = true
        }
        downloadsAdapter.notifyDataSetChanged()
        downloadsEmpty.animateVisible(seriesRows.isEmpty())
        downloadsEmptyWrap?.animateVisible(seriesRows.isEmpty())
        downloadsList.visible(seriesRows.isNotEmpty())
        downloadsMeta.visible(seriesRows.isNotEmpty())
        val totalPages = groups.sumOf { (_, entries) -> entries.sumOf { it.count } }
        val baseMeta = getString(
            R.string.downloads_meta,
            seriesRows.size,
            groups.sumOf { it.second.size }
        )
        downloadsMeta.text = if (totalPages > 0) {
            baseMeta + " · " + getString(R.string.downloads_pages, totalPages)
        } else {
            baseMeta
        }
        updateQueueBanner()
    }

    private fun updateQueueBanner() {
        if (!::queueBanner.isInitialized) return
        val tasks = App.queue.snapshot()
        val pending = tasks.count { it.status == DownloadQueue.PENDING }
        val active = tasks.firstOrNull { it.status == DownloadQueue.ACTIVE }
        val unfinished = pending + if (active != null) 1 else 0
        val failed = tasks.count { it.status == DownloadQueue.FAILED }
        queueBanner.animateVisible(unfinished > 0 || failed > 0)
        if (unfinished == 0 && failed == 0) return

        if (unfinished > 0) {
            var summary = getString(
                R.string.queue_now,
                if (active != null) 1 else 0,
                pending
            )
            if (failed > 0) {
                summary += " · " + getString(R.string.queue_failed_count, failed)
            }
            if (App.queue.paused) {
                summary += " · " + getString(R.string.queue_paused)
            }
            queueSummary.text = summary
        } else {
            queueSummary.text = getString(R.string.queue_failed_count, failed)
        }
        queueBar.progress = if (active != null && active.total > 0) {
            (active.done * 100 / active.total).coerceIn(0, 100)
        } else {
            0
        }
    }

    private fun isUnread(m: StoredManga): Boolean =
        historyMap[key(m.sourceId, m.url)] == null ||
            m.chapterCount == 0 ||
            m.readCount < m.chapterCount

    private fun unreadCount(m: StoredManga): Int = when {
        m.chapterCount > 0 -> (m.chapterCount - m.readCount).coerceAtLeast(0)
        historyMap[key(m.sourceId, m.url)] == null -> 1
        else -> 0
    }

    private fun updateFilterIndicators() {
        if (isLite()) {
            filterDot.visible(false)
            btnLibraryFilter.visible(false)
            return
        }
        // Any non-empty shelf (manual or smart) counts as an active filter.
        val filterActive = App.prefs.libraryFilter != Prefs.FILTER_ALL ||
            App.prefs.libraryCategory.isNotEmpty()
        val sortActive = App.prefs.librarySort != Prefs.LIBRARY_RECENT
        val active = filterActive || sortActive
        filterDot.visible(active)
        btnLibraryFilter.setColorFilter(
            if (active) attrColor(R.attr.accent) else getColor(R.color.muted)
        )
        btnLibraryFilter.contentDescription = getString(R.string.cd_filter) +
            (if (filterActive) getString(R.string.active_suffix) else "") +
            (if (sortActive) " — ${librarySortLabel()}" else "")
    }

    private fun librarySortLabel(): String = getString(
        when (App.prefs.librarySort) {
            Prefs.LIBRARY_TITLE -> R.string.sort_title
            Prefs.LIBRARY_LAST_READ -> R.string.sort_last_read
            Prefs.LIBRARY_LAST_UPDATED -> R.string.sort_last_updated
            Prefs.LIBRARY_UNREAD -> R.string.sort_unread
            Prefs.LIBRARY_ADDED -> R.string.sort_added
            Prefs.LIBRARY_SOURCE -> R.string.sort_source
            Prefs.LIBRARY_PROGRESS -> R.string.sort_progress
            else -> R.string.sort_recent
        }
    )

    private fun showLibraryOptionsSheet() {
        val view = layoutInflater.inflate(R.layout.dialog_library_options, null)
        val showGroup = view.findViewById<RadioGroup>(R.id.showGroup)
        val shelfGroup = view.findViewById<RadioGroup>(R.id.shelfGroup)
        val sortGroup = view.findViewById<RadioGroup>(R.id.sortGroup)
        showGroup.check(
            when (App.prefs.libraryFilter) {
                Prefs.FILTER_UNREAD -> R.id.showUnread
                Prefs.FILTER_DOWNLOADED -> R.id.showDownloaded
                Prefs.FILTER_BOOKMARKED -> R.id.showBookmarked
                Prefs.FILTER_COMPLETED -> R.id.showCompleted
                Prefs.FILTER_UNAVAILABLE -> R.id.showUnavailable
                else -> R.id.showAll
            }
        )
        shelfGroup.check(
            when (App.prefs.libraryCategory) {
                Prefs.CAT_READING -> R.id.shelfReading
                Prefs.CAT_COMPLETED -> R.id.shelfCompleted
                Prefs.CAT_ON_HOLD -> R.id.shelfOnHold
                SMART_CATCHUP -> R.id.shelfCatchup
                SMART_ALMOST -> R.id.shelfAlmost
                SMART_DORMANT -> R.id.shelfDormant
                else -> R.id.shelfAll
            }
        )
        sortGroup.check(
            when (App.prefs.librarySort) {
                Prefs.LIBRARY_TITLE -> R.id.sortTitle
                Prefs.LIBRARY_LAST_READ -> R.id.sortLastRead
                Prefs.LIBRARY_LAST_UPDATED -> R.id.sortLastUpdated
                Prefs.LIBRARY_UNREAD -> R.id.sortUnread
                Prefs.LIBRARY_ADDED -> R.id.sortAdded
                Prefs.LIBRARY_SOURCE -> R.id.sortSource
                Prefs.LIBRARY_PROGRESS -> R.id.sortProgress
                else -> R.id.sortRecent
            }
        )
        showGroup.setOnCheckedChangeListener { _, id ->
            App.prefs.libraryFilter = when (id) {
                R.id.showUnread -> Prefs.FILTER_UNREAD
                R.id.showDownloaded -> Prefs.FILTER_DOWNLOADED
                R.id.showBookmarked -> Prefs.FILTER_BOOKMARKED
                R.id.showCompleted -> Prefs.FILTER_COMPLETED
                R.id.showUnavailable -> Prefs.FILTER_UNAVAILABLE
                else -> Prefs.FILTER_ALL
            }
            reloadLibrary()
        }
        shelfGroup.setOnCheckedChangeListener { _, id ->
            App.prefs.libraryCategory = when (id) {
                R.id.shelfReading -> Prefs.CAT_READING
                R.id.shelfCompleted -> Prefs.CAT_COMPLETED
                R.id.shelfOnHold -> Prefs.CAT_ON_HOLD
                R.id.shelfCatchup -> SMART_CATCHUP
                R.id.shelfAlmost -> SMART_ALMOST
                R.id.shelfDormant -> SMART_DORMANT
                else -> ""
            }
            styleShelfChips()
            reloadLibrary()
        }
        sortGroup.setOnCheckedChangeListener { _, id ->
            App.prefs.librarySort = when (id) {
                R.id.sortTitle -> Prefs.LIBRARY_TITLE
                R.id.sortLastRead -> Prefs.LIBRARY_LAST_READ
                R.id.sortLastUpdated -> Prefs.LIBRARY_LAST_UPDATED
                R.id.sortUnread -> Prefs.LIBRARY_UNREAD
                R.id.sortAdded -> Prefs.LIBRARY_ADDED
                R.id.sortSource -> Prefs.LIBRARY_SOURCE
                R.id.sortProgress -> Prefs.LIBRARY_PROGRESS
                else -> Prefs.LIBRARY_RECENT
            }
            reloadLibrary()
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.library_options)
            .setView(view)
            .create()
        view.findViewById<Button>(R.id.btnSheetDuplicates).setOnClickListener {
            dialog.dismiss()
            showDuplicates()
        }
        view.findViewById<Button>(R.id.btnOptionsDone).setOnClickListener { dialog.dismiss() }
        dialog.show()
        dialog.withBlurBehind()
    }

    private fun showDuplicates() {
        App.bg {
            val byTitle = LinkedHashMap<String, MutableList<StoredManga>>()
            val seen = HashSet<Pair<String, String>>()
            for (manga in App.library.favorites()) {
                val key = normalizeSearchText(manga.title)
                if (key.isEmpty() || !seen.add(manga.sourceId to manga.url)) continue
                byTitle.getOrPut(key) { mutableListOf() }.add(manga)
            }
            val groups = byTitle.values.filter { it.size > 1 }
            val copies = groups.flatten()
            val labels = copies.map {
                getString(R.string.duplicate_line, it.title, dupSafeSourceName(it.sourceId))
            }
            App.ui {
                if (copies.isEmpty()) {
                    toast(getString(R.string.duplicates_none))
                } else {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle(getString(R.string.duplicates_title_count, groups.size))
                        .setItems(labels.toTypedArray()) { _, which ->
                            copies.getOrNull(which)?.let { manga ->
                                openDetails(manga, downloadedOnly = false)
                            }
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .show().withBlurBehind()
                }
            }
        }
    }

    private fun dupSafeSourceName(sourceId: String): String =
        if (MihonAdapter.isMihonSource(sourceId)) {
            prettySource(sourceId)
        } else {
            try {
                Engine.sourceName(sourceId)
            } catch (_: Throwable) {
                prettySource(sourceId)
            }
        }

    private fun updateResumeFab() {
        val latest = App.library.history().firstOrNull()
        val show = !isLite() && latest != null && !App.prefs.incognito && tab == Tab.LIBRARY
        resumeFab.animateVisible(show)
        if (latest == null) return
        resumeFab.contentDescription = getString(R.string.resume) + ": " + latest.manga.title +
            if (latest.chapterTitle.isNotBlank()) ", " + latest.chapterTitle else ""
        resumeFab.setOnClickListener {
            openReader(latest.manga, latest.chapterId, latest.chapterUrl, latest.chapterTitle, latest.page)
        }
    }

    private fun toggleIncognito() {
        btnTopIncognito.tickHaptic()
        App.prefs.incognito = !App.prefs.incognito
        updateIncognitoIcon()
        updateContinueReadingShortcut()
        toast(getString(if (App.prefs.incognito) R.string.incognito_on else R.string.incognito_off))
        if (tab == Tab.LIBRARY) reloadLibrary()
    }

    private fun updateIncognitoIcon() {
        val on = App.prefs.incognito
        btnTopIncognito.setColorFilter(if (on) attrColor(R.attr.tertiary) else getColor(R.color.muted))
        btnTopIncognito.setBackgroundResource(
            if (on) R.drawable.bg_icon_button_active else R.drawable.bg_icon_button
        )
        btnTopIncognito.isSelected = on
        val state = getString(if (on) R.string.incognito_on else R.string.incognito_off)
        btnTopIncognito.contentDescription = state
        if (Build.VERSION.SDK_INT >= 30) {
            btnTopIncognito.stateDescription = state
        }
    }

    private fun openStats() {
        val view = layoutInflater.inflate(R.layout.dialog_stats, null)
        view.findViewById<TextView>(R.id.statsNote).visible(App.prefs.incognito)
        val statIds = listOf(
            R.id.statStreak, R.id.statToday, R.id.statLibrary, R.id.statStarted,
            R.id.statPages, R.id.statChaptersDl, R.id.statPagesDl, R.id.statStorage
        )
        for ((i, id) in statIds.withIndex()) {
            (view.findViewById<View>(id).parent as? View)?.popIn(i * 30L)
        }
        view.findViewById<View>(R.id.heatmapCard).popIn(180)
        view.findViewById<View>(R.id.barsCard).popIn(240)
        val heatmap = view.findViewById<ReadingHeatmapView>(R.id.readingHeatmap)
        val heatmapScroll = view.findViewById<HorizontalScrollView>(R.id.heatmapScroll)
        val heatmapDetail = view.findViewById<TextView>(R.id.heatmapDetail)
        val bars = view.findViewById<ReadingBarsView>(R.id.readingBars)
        val barsDetail = view.findViewById<TextView>(R.id.barsDetail)
        heatmap.onDayTap = { label, pages ->
            heatmapDetail.text = if (pages > 0) {
                getString(R.string.heatmap_day, label, pages)
            } else {
                getString(R.string.heatmap_day_empty, label)
            }
        }
        bars.onDayTap = { label, pages ->
            barsDetail.text = if (pages > 0) {
                getString(R.string.heatmap_day, label, pages)
            } else {
                getString(R.string.heatmap_day_empty, label)
            }
        }
        AlertDialog.Builder(this)
            .setView(view)
            .setPositiveButton(R.string.back, null)
            .show().withBlurBehind()
        view.findViewById<View>(R.id.todayCard).setOnClickListener { showGoalDialog(view) }
        App.bg {
            val libraryCount = App.library.favorites().size
            val history = App.library.history()
            val pagesRead = App.library.readingLog().values.sum()
            val streak = App.library.streak()
            val today = App.library.pagesToday()
            val log = App.library.readingLog()
            val cutoff = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                .format(java.util.Date(System.currentTimeMillis() - 365L * 86_400_000))
            val yearPages = log.filterKeys { it >= cutoff }.values.sum()
            val activeDays = log.count { it.value > 0 }
            val downloads = App.downloads.list()
            val pagesOffline = downloads.sumOf { it.count }
            val bytes = downloads.sumOf { entry ->
                App.downloads.files(entry).sumOf { it.length() }
            }
            val storage = formatBytes(bytes)
            App.ui {
                view.findViewById<TextView>(R.id.statStreak).text = streak.toString()
                view.findViewById<TextView>(R.id.statToday).text =
                    "$today / " + App.prefs.dailyGoal
                view.findViewById<TextView>(R.id.statLibrary).text = libraryCount.toString()
                view.findViewById<TextView>(R.id.statStarted).text = history.size.toString()
                view.findViewById<TextView>(R.id.statPages).text = pagesRead.toString()
                view.findViewById<TextView>(R.id.statChaptersDl).text = downloads.size.toString()
                view.findViewById<TextView>(R.id.statPagesDl).text = pagesOffline.toString()
                view.findViewById<TextView>(R.id.statStorage).text = storage
                heatmapDetail.text = getString(R.string.heatmap_summary, yearPages, activeDays)
                heatmap.setData(log)
                bars.setData(log, App.prefs.dailyGoal)
                barsDetail.text = getString(R.string.heatmap_day,
                    java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault())
                        .format(java.util.Date()), today)
                buildHeatmapLegend(view.findViewById(R.id.heatmapLegend), heatmap.levelColors())
                heatmapScroll.post { heatmapScroll.fullScroll(View.FOCUS_RIGHT) }
            }
        }
    }

    private fun buildHeatmapLegend(legend: LinearLayout, colors: IntArray) {
        for (i in colors.indices) {
            val swatch = View(this)
            val shape = GradientDrawable()
            shape.setColor(colors[i])
            shape.cornerRadius = dp(3).toFloat()
            swatch.background = shape
            val lp = LinearLayout.LayoutParams(dp(12), dp(12))
            lp.marginEnd = dp(3)
            legend.addView(swatch, 1 + i, lp)
        }
    }

    private fun showGoalDialog(statsView: View) {
        val goals = listOf(10, 20, 30, 50, 100)
        val current = goals.indexOf(App.prefs.dailyGoal).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.goal_title)
            .setSingleChoiceItems(goals.map { it.toString() }.toTypedArray(), current) { dialog, which ->
                App.prefs.dailyGoal = goals[which]
                dialog.dismiss()
                statsView.findViewById<TextView>(R.id.statToday).text =
                    App.library.pagesToday().toString() + " / " + App.prefs.dailyGoal
                statsView.findViewById<ReadingBarsView>(R.id.readingBars).setGoal(goals[which])
            }
            .show().withBlurBehind()
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format("%.1f GB", bytes / 1073741824.0)
        bytes >= 1L shl 20 -> String.format("%.0f MB", bytes / 1048576.0)
        else -> String.format("%.0f KB", bytes / 1024.0)
    }

    private fun openQueue() {
        startActivity(Intent(this, DownloadQueueActivity::class.java))
    }

    private fun confirmDeleteSeries(row: SeriesRow) {
        val remove = {
            App.downloads.removeSeries(row.manga.sourceId, row.manga.url)
            reloadDownloads()
        }
        if (!App.prefs.confirmDelete) {
            remove()
            return
        }
        val totalPages = row.entries.sumOf { it.count }
        AlertDialog.Builder(this)
            .setTitle(row.manga.title)
            .setMessage(
                getString(R.string.delete_series) + "\n\n" +
                    getString(R.string.download_series_count, row.entries.size) + " · " +
                    getString(R.string.delete_series_counts, row.entries.size, totalPages)
            )
            .setPositiveButton(R.string.delete) { _, _ -> remove() }
            .setNegativeButton(R.string.cancel, null)
            .show().withBlurBehind()
    }

    private fun openDetails(manga: StoredManga, downloadedOnly: Boolean) {
        val cover = CoverResolver.bestCover(manga.sourceId, manga.url, manga.coverUrl)
        startActivity(
            Intent(this, DetailsActivity::class.java).apply {
                putExtra(DetailsActivity.EXTRA_SOURCE_ID, manga.sourceId)
                putExtra(DetailsActivity.EXTRA_MANGA_URL, manga.url)
                putExtra(DetailsActivity.EXTRA_TITLE, manga.title)
                putExtra(DetailsActivity.EXTRA_COVER, cover)
                putExtra(DetailsActivity.EXTRA_DOWNLOADED_ONLY, downloadedOnly)
            }
        )
    }

    private fun openReader(
        manga: StoredManga,
        chapterId: String,
        chapterUrl: String,
        chapterTitle: String,
        startPage: Int = 0
    ) {
        startActivity(
            Intent(this, ReaderActivity::class.java).apply {
                putExtra(ReaderActivity.EXTRA_SOURCE_ID, manga.sourceId)
                putExtra(ReaderActivity.EXTRA_MANGA_URL, manga.url)
                putExtra(ReaderActivity.EXTRA_MANGA_TITLE, manga.title)
                putExtra(
                    ReaderActivity.EXTRA_COVER,
                    CoverResolver.bestCover(manga.sourceId, manga.url, manga.coverUrl)
                )
                putExtra(ReaderActivity.EXTRA_CHAPTER_ID, chapterId)
                putExtra(ReaderActivity.EXTRA_CHAPTER_URL, chapterUrl)
                putExtra(ReaderActivity.EXTRA_CHAPTER_TITLE, chapterTitle)
                putExtra(ReaderActivity.EXTRA_START_PAGE, startPage)
            }
        )
    }

    /** @return true when back was consumed by in-app navigation. */
    private fun handleBackGesture(): Boolean {
        if (tab == Tab.BROWSE && isLite() && query.isNotBlank()) {
            searchInput.setText("")
            query = ""
            hideKeyboard(searchInput)
            applySearchDeck()
            load(1, reset = true, append = false)
            return true
        }
        if (tab == Tab.BROWSE && searchExpanded && App.prefs.searchBarMode == Prefs.SEARCH_BUTTON) {
            if (query.isNotBlank()) {
                searchInput.setText("")
                query = ""
                applySearchDeck()
                load(1, reset = true, append = false)
            } else {
                collapseSearch()
            }
            return true
        }
        if (tab != Tab.LIBRARY) {
            select(Tab.LIBRARY)
            return true
        }
        return false
    }

    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!handleBackGesture()) super.onBackPressed()
    }

    private fun key(sourceId: String, url: String) = "$sourceId|$url"
}
