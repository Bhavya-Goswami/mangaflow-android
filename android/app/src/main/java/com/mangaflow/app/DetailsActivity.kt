package com.mangaflow.app
import com.mangaflow.app.mihon.MihonAdapter
import com.mangaflow.app.mihon.MihonExtensionLoader

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.text.Editable
import android.text.TextWatcher
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedDispatcher

class DetailsActivity : Activity() {

    private lateinit var sourceId: String
    private lateinit var mangaUrl: String
    private var initialTitle: String = ""
    private var initialCover: String = ""
    private var downloadedOnly = false
    private var headerInList = true

    private lateinit var adapter: ChapterAdapter
    private lateinit var skeleton: SkeletonView
    private lateinit var empty: TextView
    private lateinit var barTitle: TextView
    private lateinit var status: TextView
    private lateinit var headerBg: ImageView
    private lateinit var actionFavorite: View
    private lateinit var actionFavoriteIcon: ImageView
    private lateinit var actionFavoriteLabel: TextView
    private lateinit var actionReadLabel: TextView
    private lateinit var summaryToggle: ImageView
    private lateinit var selectionBar: View
    private lateinit var selectionCount: TextView
    private lateinit var btnSelDownload: Button
    private lateinit var btnSelDelete: Button
    private lateinit var btnSelRead: Button
    private lateinit var btnSelUnread: Button
    private lateinit var btnSortChapters: ImageButton
    private lateinit var btnConfirmTransfer: Button
    private var transferOldSource = ""
    private var transferOldUrl = ""
    private val transferMode: Boolean
        get() = !isLite() && transferOldSource.isNotBlank() && transferOldUrl.isNotBlank()
    private val transferFlow = TransferFlow(this) {
        setResult(RESULT_OK)
        finish()
    }

    private var header: View? = null
    private var details: CachedDetails? = null
    private var baseChapters: List<ChapterRef> = emptyList()
    private var chapters: List<ChapterRef> = emptyList()
    private var shownChapters: List<ChapterRef> = emptyList()
    private var chapterQuery = ""
    private var filterRow: View? = null
    private var filterInput: EditText? = null
    private lateinit var chapterList: ListView
    private var favorite = false
    private var downloadedIds: Set<String> = emptySet()

    private var selectionMode = false
    private val selected = LinkedHashSet<String>()
    private var accent = 0
    private var summaryExpanded = false
    /** Running synopsis height animator, kept so a spam-toggle retargets. */
    private var summaryAnimator: ValueAnimator? = null
    /** Running progress animator + its target, so binds never stack tweens. */
    private var progressAnimator: ValueAnimator? = null
    private var progressTarget = -1
    private val readIds = mutableSetOf<String>()
    private var headerAnimated = false
    private var detailsFresh = false
    private var scrollBlurScheduled = false
    private var latestBlurRadius = 0f
    private val chapterEntrance = ItemEntrance()

    private val queueListener: () -> Unit = {
        refreshDownloads()
        updateSelectionUi()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyAppTheme()
        setContentView(R.layout.activity_details)
        applySystemInsets()
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) {
                if (!handleBackGesture()) finishAfterTransition()
            }
        }

        sourceId = intent.getStringExtra(EXTRA_SOURCE_ID) ?: App.prefs.sourceId
        mangaUrl = intent.getStringExtra(EXTRA_MANGA_URL).orEmpty()
        initialTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        initialCover = intent.getStringExtra(EXTRA_COVER).orEmpty()
        downloadedOnly = intent.getBooleanExtra(EXTRA_DOWNLOADED_ONLY, false)
        transferOldSource = intent.getStringExtra(EXTRA_TRANSFER_OLD_SOURCE).orEmpty()
        transferOldUrl = intent.getStringExtra(EXTRA_TRANSFER_OLD_URL).orEmpty()
        btnConfirmTransfer = findViewById(R.id.btnConfirmTransfer)
        btnConfirmTransfer.setOnClickListener { confirmTransfer() }

        barTitle = findViewById(R.id.barTitle)
        skeleton = findViewById(R.id.skeleton)
        empty = findViewById(R.id.empty)
        status = findViewById(R.id.status)
        accent = attrColor(R.attr.accent)
        selectionBar = findViewById(R.id.selectionBar)
        selectionCount = findViewById(R.id.selectionCount)
        btnSelDownload = findViewById(R.id.btnSelDownload)
        btnSelDelete = findViewById(R.id.btnSelDelete)

        barTitle.text = initialTitle

        val list = findViewById<ListView>(R.id.chapters)
        chapterList = list
        val pane = findViewById<ScrollView>(R.id.detailsPane)
        headerInList = pane == null
        val headerView = LayoutInflater.from(this)
            .inflate(R.layout.view_details_header, pane ?: list, false)
        header = headerView
        if (pane != null) pane.addView(headerView) else list.addHeaderView(headerView, null, false)
        if (pane != null) barTitle.alpha = 1f

        headerBg = headerView.findViewById(R.id.headerBg)
        headerBg.visible(!isLite() && App.prefs.detailsBackdrop)
        actionFavorite = headerView.findViewById(R.id.actionFavorite)
        actionFavoriteIcon = headerView.findViewById(R.id.actionFavoriteIcon)
        actionFavoriteLabel = headerView.findViewById(R.id.actionFavoriteLabel)
        actionReadLabel = headerView.findViewById(R.id.actionReadLabel)
        summaryToggle = headerView.findViewById(R.id.summaryToggle)
        headerView.findViewById<View>(R.id.actionRead).setOnClickListener { readFromStartOrHistory() }
        headerView.findViewById<View>(R.id.actionDownload).setOnClickListener { confirmDownloadAll() }
        headerView.findViewById<TextView>(R.id.summary).setOnClickListener { toggleSummary() }
        summaryToggle.setOnClickListener { toggleSummary() }
        headerView.findViewById<View>(R.id.summaryCard).setOnClickListener { toggleSummary() }
        actionFavorite.setOnClickListener { toggleFavorite() }
        actionFavorite.pressScale()
        headerView.findViewById<View>(R.id.actionRead).pressScale()
        headerView.findViewById<View>(R.id.actionDownload).pressScale()
        setupChapterFilter(headerView)

        list.setOnScrollListener(object : android.widget.AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: android.widget.AbsListView?, state: Int) = Unit
            override fun onScroll(
                view: android.widget.AbsListView?,
                firstVisibleItem: Int,
                visibleItemCount: Int,
                totalItemCount: Int
            ) {
                if (firstVisibleItem == 0 && headerInList) {
                    val top = view?.getChildAt(0)?.top ?: 0
                    val parallax = App.prefs.detailsParallax && !isLite()
                    headerBg.translationY = if (parallax) {
                        (top * 0.45f).coerceAtMost(0f)
                    } else {
                        0f
                    }
                    latestBlurRadius = if (parallax && top != 0) {
                        (-top / dp(170).toFloat() * 8f).coerceIn(0f, 8f)
                    } else {
                        0f
                    }
                    barTitle.alpha = (-top / dp(170).toFloat()).coerceIn(0f, 1f)
                } else {
                    headerBg.translationY = 0f
                    latestBlurRadius = 0f
                    barTitle.alpha = 1f
                }
                if (!scrollBlurScheduled) {
                    scrollBlurScheduled = true
                    headerBg.postOnAnimation {
                        scrollBlurScheduled = false
                        headerBg.blurTo(latestBlurRadius, 120)
                    }
                }
            }
        })

        btnSortChapters = findViewById(R.id.btnSortChapters)
        btnSortChapters.setOnClickListener {
            btnSortChapters.tickHaptic()
            App.prefs.chapterNewestFirst = !App.prefs.chapterNewestFirst
            applyChapterOrder()
            toast(getString(if (App.prefs.chapterNewestFirst) R.string.sort_latest else R.string.sort_oldest))
        }
        findViewById<ImageButton>(R.id.btnMore).setOnClickListener { showMoreMenu() }
        btnSortChapters.pressScale(0.9f)
        findViewById<ImageButton>(R.id.btnMore).pressScale(0.9f)
        findViewById<ImageButton>(R.id.btnBack).pressScale(0.9f)

        adapter = ChapterAdapter()
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ ->
            val chapter = chapterAt(position) ?: return@setOnItemClickListener
            if (selectionMode) {
                toggleSelection(chapter)
            } else {
                val histPage = App.library.history()
                    .firstOrNull {
                        it.manga.sourceId == sourceId && it.manga.url == mangaUrl &&
                            it.chapterId == chapter.id
                    }?.page ?: 0
                openReader(chapter, histPage)
            }
        }
        list.setOnItemLongClickListener { _, _, position, _ ->
            val chapter = chapterAt(position) ?: return@setOnItemLongClickListener false
            chapterList.performHapticFeedback(
                android.view.HapticFeedbackConstants.LONG_PRESS
            )
            showChapterMenu(chapter)
            true
        }

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }

        btnSelRead = findViewById(R.id.btnSelRead)
        btnSelUnread = findViewById(R.id.btnSelUnread)
        btnSelDownload.setOnClickListener { downloadSelected() }
        btnSelDelete.setOnClickListener { confirmDeleteSelected() }
        btnSelRead.setOnClickListener { it.tickHaptic(); markSelected(true) }
        btnSelUnread.setOnClickListener { it.tickHaptic(); markSelected(false) }
        findViewById<Button>(R.id.btnSelCancel).setOnClickListener { clearSelection() }
        findViewById<Button>(R.id.btnQuickNext10).setOnClickListener {
            selectSet(unreadChapters().take(10))
        }
        findViewById<Button>(R.id.btnQuickAllUnread).setOnClickListener {
            selectSet(unreadChapters())
        }
        findViewById<Button>(R.id.btnQuickRange).setOnClickListener {
            showRangeDialog(::selectSet)
        }
        for (b in listOf(btnSelRead, btnSelUnread, btnSelDownload, btnSelDelete)) b.pressScale()

        updateSortButton()
        refreshDownloads()
        if (downloadedOnly) {
            val local = buildLocalDetails()
            if (local != null) {
                bind(local, provisional = true)
            } else {
                empty.text = getString(R.string.empty_downloads)
                empty.animateVisible(true)
                skeleton.stop()
            }
        } else {
            searchDetails()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if ((newConfig.screenWidthDp >= 840) == headerInList) recreate()
    }

    override fun onResume() {
        super.onResume()
        App.queue.addListener(queueListener)
        refreshDownloads()
        refreshReadState()
        applyChapterOrder()
    }

    /** Reloads read marks + the Resume label after returning from Reader,
     *  without re-running bind's inference or persistence. */
    private fun refreshReadState() {
        val bound = details ?: return
        val infoUrl = bound.info.url
        if (App.library.hasReadSet(sourceId, infoUrl)) {
            readIds.clear()
            readIds.addAll(App.library.readChapters(sourceId, infoUrl))
        }
        val hist = App.library.history()
            .firstOrNull { it.manga.sourceId == sourceId && it.manga.url == infoUrl }
        actionReadLabel.setText(if (hist != null) R.string.resume else R.string.read)
    }

    override fun onPause() {
        super.onPause()
        App.queue.removeListener(queueListener)
    }

    private fun chapterAt(position: Int): ChapterRef? {
        val index = position - if (headerInList) 1 else 0
        return shownChapters.getOrNull(index)
    }

    private fun refreshDownloads() {
        downloadedIds = App.downloads.list()
            .filter { it.sourceId == sourceId && it.mangaUrl == mangaUrl }
            .map { it.chapterId }
            .toSet()
    }

    private fun isDownloaded(chapter: ChapterRef): Boolean = chapter.id in downloadedIds

    private fun isQueued(chapter: ChapterRef): Boolean =
        !isDownloaded(chapter) && App.queue.isQueued(sourceId, chapter.id)

    private fun isQueueFailed(chapter: ChapterRef): Boolean =
        !isDownloaded(chapter) && App.queue.isFailed(sourceId, chapter.id)

    private fun searchDetails() {
        val cached = App.details.get(sourceId, mangaUrl)
        if (cached != null) {
            bind(cached, provisional = true)
            refresh(showProgress = false)
            return
        }
        val local = buildLocalDetails()
        if (local != null) {
            bind(local, provisional = true)
        }
        refresh(showProgress = local == null)
    }

    private fun refresh(showProgress: Boolean) {
        if (showProgress) {
            skeleton.detailsMode = true
            skeleton.twoPaneMode = !headerInList
            skeleton.play()
            chapterList.visible(false)
            header?.visible(false)
        }
        empty.animateVisible(false)
        App.bg {
            val outcome = try {
                val fetched = if (MihonAdapter.isMihonSource(sourceId)) {
                    if (MihonExtensionLoader.sourceById(sourceId) == null &&
                        MihonAdapter.enabled(this@DetailsActivity)
                    ) {
                        runCatching { MihonExtensionLoader.loadAll(applicationContext) }
                    }
                    MihonAdapter.details(sourceId, mangaUrl)
                } else {
                    Engine.details(sourceId, mangaUrl)
                }
                Result.success(fetched.toCached(sourceId))
            } catch (t: Throwable) {
                Result.failure(t)
            }
            App.ui {
                skeleton.stop()
                chapterList.visible(true)
                header?.visible(true)
                outcome.onSuccess {
                    if (!MihonAdapter.isMihonSource(sourceId)) App.prefs.recordSourceSuccess(sourceId)
                    App.details.put(it)
                    detailsFresh = true
                    bind(it)
                    status.visible(false)
                }.onFailure {
                    if (!MihonAdapter.isMihonSource(sourceId)) App.prefs.recordSourceFailure(sourceId)
                    if (details == null) {
                        empty.text = getString(R.string.error)
                        empty.animateVisible(true)
                    } else {
                        status.text = getString(R.string.offline_cached)
                        status.visible(true)
                    }
                }
            }
        }
    }

    /** Builds a usable title page from local favorites/downloads with no network. */
    private fun buildLocalDetails(): CachedDetails? {
        val entries = App.downloads.forSeries(sourceId, mangaUrl).sortedBy { it.createdAt }
        val stored = App.library.favorites()
            .firstOrNull { it.sourceId == sourceId && it.url == mangaUrl }
        if (entries.isEmpty() && stored == null) return null

        val cached = App.details.get(sourceId, mangaUrl)
        val cachedById = cached?.chapters?.associateBy { it.id } ?: emptyMap()
        val first = entries.firstOrNull()
        val info = MangaInfo(
            title = first?.mangaTitle ?: stored?.title ?: cached?.info?.title ?: initialTitle,
            url = mangaUrl,
            coverUrl = first?.coverUrl ?: stored?.coverUrl ?: cached?.info?.coverUrl ?: initialCover,
            sourceId = sourceId,
            author = stored?.author.orEmpty().ifBlank { cached?.info?.author.orEmpty() },
            description = stored?.description.orEmpty()
                .ifBlank { cached?.info?.description.orEmpty() }
        )
        val refs = entries.map {
            val known = cachedById[it.chapterId]
            ChapterRef(
                id = it.chapterId,
                url = it.chapterUrl,
                title = known?.title?.ifBlank { it.chapterTitle } ?: it.chapterTitle,
                uploadDate = known?.uploadDate?.takeIf { date -> date > 0 } ?: it.createdAt,
                number = known?.number ?: 0f
            )
        }
        return CachedDetails(info, refs)
    }

    private fun bind(cached: CachedDetails, provisional: Boolean = false) {
        details = cached
        val info = cached.info
        btnConfirmTransfer.visible(transferMode && detailsFresh)

        barTitle.text = info.title
        initialTitle = info.title
        val effectiveCover = CoverResolver.bestCover(
            sourceId,
            info.url,
            info.coverUrl.ifBlank { initialCover }
        )
        initialCover = effectiveCover

        val head = header ?: return
        head.findViewById<TextView>(R.id.title).text = info.title
        head.findViewById<TextView>(R.id.author).text =
            info.author.ifBlank { getString(R.string.unknown_author) }

        val metaView = head.findViewById<TextView>(R.id.meta)
        val prettySource = MihonExtensionLoader.sourceById(sourceId)?.name
            ?: sourceId.substringAfter(':').lowercase()
                .replace('_', ' ')
                .replaceFirstChar { it.uppercase() }
        metaView.text = listOf(info.state, prettySource)
            .filter { it.isNotBlank() }
            .joinToString(" • ")

        val tagRow = head.findViewById<LinearLayout>(R.id.tagRow)
        tagRow.removeAllViews()
        val tags = info.tags.split(" · ").map { it.trim() }.filter { it.isNotEmpty() }
        for (tag in tags) {
            val chip = TextView(this)
            chip.text = tag
            chip.textSize = 11f
            chip.typeface = appTypeface("sans-serif-medium")
            chip.maxLines = 1
            chip.ellipsize = android.text.TextUtils.TruncateAt.END
            chip.setTextColor(getColor(R.color.muted))
            chip.setBackgroundResource(R.drawable.bg_chip)
            chip.setPadding(dp(12), dp(6), dp(12), dp(6))
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.marginEnd = dp(8)
            tagRow.addView(chip, lp)
        }
        head.findViewById<View>(R.id.tagScroll)
            .visible(!isLite() && tags.isNotEmpty() && App.prefs.detailsTags)

        val rating = head.findViewById<TextView>(R.id.rating)
        if (!isLite() && info.rating > 0f && App.prefs.detailsRating) {
            rating.text = "★ " + String.format("%.2f", info.rating)
            rating.visible(true)
        } else {
            rating.visible(false)
        }

        val summary = head.findViewById<TextView>(R.id.summary)
        summary.text = info.description.trim()
        val summaryCard = head.findViewById<View>(R.id.summaryCard)
        summaryCard.visible(summary.text.isNotBlank())
        summary.visible(summary.text.isNotBlank())
        summaryExpanded = false
        summary.maxLines = 3
        summaryToggle.visible(summary.text.isNotBlank())
        summaryToggle.rotation = 0f
        summaryToggle.contentDescription = getString(R.string.expand_synopsis)

        CoverResolver.load(
            sourceId,
            info.url,
            info.title,
            effectiveCover,
            head.findViewById(R.id.cover)
        )

        headerBg.clearBlur()
        if (!isLite()) {
            ImageLoader.loadAny(
                candidates = CoverResolver.candidates(sourceId, info.url, effectiveCover),
                headers = CoverResolver.refererHeaders(info.url),
                into = headerBg,
                onBitmap = { bmp -> onCoverBitmap(bmp) }
            )
        }

        baseChapters = cached.chapters
        val hist = App.library.history()
            .firstOrNull { it.manga.sourceId == sourceId && it.manga.url == info.url }
        readIds.clear()
        if (App.library.hasReadSet(sourceId, info.url)) {
            readIds.addAll(App.library.readChapters(sourceId, info.url))
        } else {
            val oldest = orderedChapters(cached.chapters, newestFirst = false)
            val idx = if (hist != null) oldest.indexOfFirst { it.id == hist.chapterId } else -1
            if (idx >= 0) readIds.addAll(oldest.take(idx + 1).map { it.id })
            // Inferred marks are display-only: provisional binds (cached/local
            // subsets) and incognito never persist reconstructed read sets.
            if (readIds.isNotEmpty() && !provisional && !App.prefs.incognito) {
                App.library.writeReadChapters(sourceId, info.url, readIds)
            }
        }
        // Metadata writes are automatic derivations: full network binds only,
        // and never under incognito.
        if (!provisional && !App.prefs.incognito) {
            App.library.updateMeta(
                sourceId,
                info.url,
                lastUpdated = cached.chapters.maxOfOrNull { it.uploadDate }
                    ?: (App.library.favorites()
                        .firstOrNull { it.sourceId == sourceId && it.url == info.url }
                        ?.lastUpdated ?: 0L),
                chapterCount = cached.chapters.size,
                readCount = readIds.size,
                state = info.state
            )
        }
        actionReadLabel.setText(if (hist != null) R.string.resume else R.string.read)
        applyChapterOrder()

        favorite = App.library.isFavorite(sourceId, info.url)
        updateFavoriteButton()
        if (!headerAnimated) {
            headerAnimated = true
            animateHeaderEntrance(head)
        }
    }

    /**
     * One-shot staged entrance for the details header. Lite fades each block in
     * place (fade-only dialect); standard additionally rises the blocks on Y.
     * Fires on the first data bind only, so cached rebinds/refinements never
     * replay it, and stays fully gated by MOTION_ENABLED inside the primitives.
     */
    private fun animateHeaderEntrance(head: View) {
        head.findViewById<View>(R.id.coverRow).enterUp(delay = 0L, distance = 12)
        head.findViewById<View>(R.id.actionFavorite).popIn(40L)
        head.findViewById<View>(R.id.actionRead).popIn(100L)
        head.findViewById<View>(R.id.actionDownload).popIn(160L)
        head.findViewById<View>(R.id.summaryCard).enterUp(delay = 220L, distance = 12)
        head.findViewById<View>(R.id.chapterHeadingRow).enterUp(delay = 280L, distance = 12)
    }

    private fun applyChapterOrder() {
        if (details == null) return
        chapters = orderedChapters(baseChapters, App.prefs.chapterNewestFirst)
        // Drop selections for chapters that disappeared (e.g. deleted offline).
        val known = chapters.map { it.id }.toSet()
        selected.retainAll(known)

        chapterEntrance.reset()
        applyChapterFilter()
        val head = header ?: return
        head.findViewById<TextView>(R.id.chapterHeading)
            .setTextColor(if (isLite()) getColor(R.color.text) else accent)
        updateReadProgress()
        updateSortButton()
        updateSelectionUi()
    }

    /**
     * Lite only: rewrites the chapter heading as a mono caps label above a
     * dot-matrix count (reference set: `LABEL / 123`). Called at the end of
     * [applyChapterFilter], and again after a favourites recolour, because the
     * shared code writes a full sentence into the same view.
     */
    private fun applyLiteChapterHeading(head: View) {
        val label = head.findViewById<TextView>(R.id.chapterHeading)
        val count = head.findViewById<TextView>(R.id.chapterCount) ?: return
        label.text = getString(
            when {
                chapterQuery.isNotBlank() -> R.string.label_matches
                downloadedOnly -> R.string.label_downloaded
                else -> R.string.label_chapters
            }
        )
        label.setTextColor(getColor(R.color.faint))
        count.text = if (chapterQuery.isNotBlank()) {
            "${shownChapters.size}/${chapters.size}"
        } else {
            chapters.size.toString()
        }
    }

    private fun applyChapterFilter() {
        shownChapters = if (chapterQuery.isBlank()) {
            chapters
        } else {
            chapters.filter { it.title.contains(chapterQuery, ignoreCase = true) }
        }
        val head = header ?: return
        head.findViewById<TextView>(R.id.chapterHeading).text =
            if (chapterQuery.isBlank() && downloadedOnly) {
                getString(R.string.downloaded_chapters_count, chapters.size)
            } else if (chapterQuery.isBlank()) {
                getString(R.string.chapters_heading, chapters.size)
            } else {
                getString(R.string.chapters_filtered, shownChapters.size, chapters.size)
            }
        if (isLite()) applyLiteChapterHeading(head)
        empty.text = when {
            chapters.isEmpty() ->
                getString(if (downloadedOnly) R.string.empty_downloads else R.string.empty_chapters)
            else -> getString(R.string.no_chapter_match, chapterQuery)
        }
        empty.animateVisible(chapters.isEmpty() || shownChapters.isEmpty())
        adapter.notifyDataSetChanged()
    }

    private fun setupChapterFilter(head: View) {
        val row = head.findViewById<View>(R.id.chapterFilterRow)
        val input = head.findViewById<EditText>(R.id.chapterFilter)
        filterRow = row
        filterInput = input
        head.findViewById<View>(R.id.btnFindChapter).apply {
            pressScale(0.9f)
            setOnClickListener { if (row.isShown) closeChapterFilter() else openChapterFilter() }
        }
        head.findViewById<View>(R.id.btnChapterFilterClear).apply {
            pressScale(0.9f)
            setOnClickListener { input.setText("") }
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                chapterQuery = s?.toString()?.trim().orEmpty()
                if (details != null) {
                    applyChapterFilter()
                    // Two-pane keeps the filter field pinned in the side pane,
                    // so jump the chapter column back to the first match.
                    if (!headerInList) chapterList.setSelection(0)
                }
            }
        })
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard(input)
                true
            } else {
                false
            }
        }
    }

    private fun openChapterFilter() {
        filterRow?.visible(true)
        filterRow?.enterUp()
        filterInput?.let {
            it.requestFocus()
            it.post {
                (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                    ?.showSoftInput(it, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun closeChapterFilter() {
        filterInput?.let {
            it.setText("")
            hideKeyboard(it)
        }
        filterRow?.hide()
    }

    /** Keeps the hero progress line in sync with the read set. */
    private fun updateReadProgress() {
        val head = header ?: return
        val total = chapters.size
        val read = chapters.count { it.id in readIds }
        head.findViewById<View>(R.id.readProgressBlock)
            .visible(total > 0 && App.prefs.detailsProgress)
        val bar = head.findViewById<ProgressBar>(R.id.readProgress)
        // Animate to the new value (sweep-in on first bind, slide on mark
        // read/unread). Retarget-safe; see animateProgressTo.
        val target = if (total > 0) read * 100 / total else 0
        if (MOTION_ENABLED) animateProgressTo(bar, target) else bar.progress = target
        head.findViewById<TextView>(R.id.readProgressLabel).text =
            getString(R.string.read_progress, read, total)
    }

    /** Tweens the progress value; safe to spam, retargets from current value. */
    private fun animateProgressTo(bar: ProgressBar, target: Int) {
        val clamped = target.coerceIn(0, 100)
        if (clamped == progressTarget && progressAnimator?.isRunning == true) return
        progressTarget = clamped
        progressAnimator?.cancel()
        val animator = ValueAnimator.ofInt(bar.progress, clamped)
        progressAnimator = animator
        animator.duration = MotionTokens.BASE
        animator.interpolator = EASE_IN
        animator.addUpdateListener { update -> bar.progress = update.animatedValue as Int }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (progressAnimator === animation) progressAnimator = null
            }
        })
        animator.start()
    }

    private fun updateSortButton() {
        if (!::btnSortChapters.isInitialized) return
        btnSortChapters.contentDescription = getString(
            if (App.prefs.chapterNewestFirst) R.string.sort_latest else R.string.sort_oldest
        )
    }

    private fun showMoreMenu() {
        val labels = mutableListOf(
            getString(R.string.jump_first_unread),
            getString(R.string.select_chapters),
            getString(R.string.bulk_download),
            getString(R.string.share)
        )
        var shelfIndex = -1
        if (!isLite() && App.library.isFavorite(sourceId, mangaUrl)) {
            shelfIndex = labels.size
            labels.add(getString(R.string.move_to_shelf))
        }
        var transferIndex = -1
        if (!isLite() && !transferMode && !MihonAdapter.isMihonSource(sourceId)) {
            transferIndex = labels.size
            labels.add(getString(R.string.transfer_action))
        }
        val settingsIndex = labels.size
        labels.add(getString(R.string.settings))
        AlertDialog.Builder(this)
            .setItems(labels.toTypedArray()) { _, which ->
                when (which) {
                    0 -> jumpToFirstUnread()
                    1 -> {
                        if (selectionMode) {
                            clearSelection()
                        } else {
                            selectionMode = true
                            updateSelectionUi()
                        }
                    }
                    2 -> showBulkDownload()
                    3 -> shareManga()
                    shelfIndex -> showDetailsShelfDialog()
                    transferIndex -> startTransferFlow()
                    settingsIndex -> startActivity(Intent(this, SettingsActivity::class.java))
                }
            }
            .show().withBlurBehind()
    }

    private fun showDetailsShelfDialog() {
        val values = listOf(Prefs.CAT_READING, Prefs.CAT_COMPLETED, Prefs.CAT_ON_HOLD, "")
        val labels = arrayOf(
            getString(R.string.shelf_reading),
            getString(R.string.shelf_completed),
            getString(R.string.shelf_on_hold),
            getString(R.string.shelf_none)
        )
        val current = App.library.favorites()
            .firstOrNull { it.sourceId == sourceId && it.url == mangaUrl }?.category.orEmpty()
        val checked = values.indexOf(current).takeIf { it >= 0 } ?: 3
        var dialog: AlertDialog? = null
        val builder = AlertDialog.Builder(this)
            .setTitle(R.string.move_to_shelf)
            .setSingleChoiceItems(labels, checked) { _, which ->
                App.library.setCategory(sourceId, mangaUrl, values[which])
                toast(getString(R.string.category_assigned, labels[which]))
                dialog?.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
        dialog = builder.create()
        dialog?.show()
        dialog?.withBlurBehind()
    }

    private fun startTransferFlow() {
        val title = details?.info?.title.orEmpty()
            .ifBlank { initialTitle }
            .ifBlank { barTitle.text.toString() }
        transferFlow.start(sourceId, mangaUrl, title)
    }

    /**
     * Candidate-preview confirmation: this page was opened as a transfer
     * candidate for [transferOldSource]/[transferOldUrl]; the user inspected
     * it and confirmed it is the same title.
     */
    private fun confirmTransfer() {
        if (!transferMode || MihonAdapter.isMihonSource(sourceId) ||
            MihonAdapter.isMihonSource(transferOldSource)
        ) return
        val loaded = details
        // Confirming from a cached/local subset would map progress against
        // the wrong chapter list; wait for the fresh network details.
        if (loaded == null || !detailsFresh || loaded.chapters.isEmpty()) {
            toast(getString(R.string.transfer_loading))
            return
        }
        btnConfirmTransfer.isEnabled = false
        val replacement = StoredManga(
            title = loaded.info.title.ifBlank { initialTitle },
            url = loaded.info.url,
            coverUrl = loaded.info.coverUrl.ifBlank { initialCover },
            sourceId = sourceId,
            author = loaded.info.author,
            description = loaded.info.description,
            chapterCount = loaded.chapters.size,
            state = loaded.info.state
        )
        App.bg {
            try {
                SourceMigrator.transferSeries(
                    transferOldSource, transferOldUrl, replacement, loaded.chapters, loaded
                )
            } catch (_: Throwable) {
                App.ui {
                    btnConfirmTransfer.isEnabled = true
                    toast(getString(R.string.error))
                }
                return@bg
            }
            App.ui {
                App.prefs.setSourceRemap(transferOldSource, sourceId)
                toast(getString(R.string.transfer_done))
                setResult(RESULT_OK)
                finish()
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        transferFlow.onResult(requestCode, resultCode, data)
    }

    /** Scrolls to the earliest chapter that is still unread. */
    private fun jumpToFirstUnread() {
        val target = orderedChapters(baseChapters, newestFirst = false)
            .firstOrNull { it.id !in readIds }
        if (target == null) {
            toast(getString(R.string.all_read))
            return
        }
        if (chapterQuery.isNotBlank()) {
            filterInput?.setText("")
            if (filterRow?.isShown != true) applyChapterFilter()
        }
        val index = shownChapters.indexOfFirst { it.id == target.id }
        if (index < 0) return
        chapterList.setSelectionFromTop(index + if (headerInList) 1 else 0, 0)
    }

    private fun shareManga() {
        val url = mangaUrl.ifBlank { details?.info?.url.orEmpty() }
        if (url.isBlank()) return
        val title = details?.info?.title ?: initialTitle
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, if (title.isBlank()) url else "$title\n$url")
        }
        startActivity(Intent.createChooser(send, getString(R.string.share_with)))
    }

    private fun unreadChapters(): List<ChapterRef> =
        orderedChapters(baseChapters, newestFirst = false).filter { it.id !in readIds }

    private fun selectSet(picks: List<ChapterRef>) {
        selected.clear()
        selected.addAll(picks.map { it.id })
        updateSelectionUi()
    }

    private fun enqueueAndReport(picks: List<ChapterRef>) {
        if (picks.isEmpty()) {
            toast(getString(R.string.nothing_unread))
            return
        }
        val added = enqueue(picks)
        toast(
            if (added > 0) getString(R.string.queued_count, added)
            else getString(R.string.downloaded)
        )
    }

    private fun showBulkDownload() {
        AlertDialog.Builder(this)
            .setTitle(R.string.bulk_download)
            .setItems(
                arrayOf(
                    getString(R.string.next_10_unread),
                    getString(R.string.all_unread),
                    getString(R.string.custom_range),
                    getString(R.string.select_chapters)
                )
            ) { _, which ->
                when (which) {
                    0 -> enqueueAndReport(unreadChapters().take(10))
                    1 -> enqueueAndReport(unreadChapters())
                    2 -> showRangeDialog(::enqueueAndReport)
                    3 -> {
                        selectionMode = true
                        updateSelectionUi()
                    }
                }
            }
            .show().withBlurBehind()
    }

    private fun showRangeDialog(onPicks: (List<ChapterRef>) -> Unit) {
        val pad = dp(24)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(pad, dp(12), pad, 0)
        }
        val from = EditText(this).apply {
            hint = getString(R.string.range_from)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setBackgroundResource(R.drawable.bg_action_pill)
            setPadding(dp(14), 0, dp(14), 0)
            minHeight = dp(48)
            gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val to = EditText(this).apply {
            hint = getString(R.string.range_to)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setBackgroundResource(R.drawable.bg_action_pill)
            setPadding(dp(14), 0, dp(14), 0)
            minHeight = dp(48)
            gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            }
        }
        row.addView(from)
        row.addView(to)
        AlertDialog.Builder(this)
            .setTitle(R.string.custom_range)
            .setView(row)
            .setPositiveButton(R.string.download) { _, _ ->
                val a = from.text.toString().toFloatOrNull()
                val b = to.text.toString().toFloatOrNull()
                if (a == null || b == null) {
                    toast(getString(R.string.range_invalid))
                    return@setPositiveButton
                }
                val lo = minOf(a, b)
                val hi = maxOf(a, b)
                onPicks(
                    orderedChapters(baseChapters, newestFirst = false)
                        .filter { it.number > 0f && it.number in lo..hi }
                )
            }
            .setNegativeButton(R.string.cancel, null)
            .show().withBlurBehind()
    }

    private fun toggleSummary() {
        val head = header ?: return
        summaryExpanded = !summaryExpanded
        val summary = head.findViewById<TextView>(R.id.summary)
        // Measure before the swap so the height animation has real endpoints.
        // No invalidation anywhere: the ListView header re-measures on its own
        // next layout pass, which is what the animator drives.
        val currentParams = summary.layoutParams
        val fromHeight = if (summaryAnimator?.isRunning == true &&
            currentParams.height > 0
        ) {
            currentParams.height
        } else {
            summary.height
        }
        summary.maxLines = if (summaryExpanded) Int.MAX_VALUE else 3
        summaryToggle.tickHaptic()
        if (MOTION_ENABLED && fromHeight > 0) {
            val toHeight = measureHeight(summary)
            if (toHeight != fromHeight) {
                animateSummaryHeight(summary, fromHeight, toHeight)
            }
        }
        if (MOTION_ENABLED) {
            summaryToggle.animate().rotation(if (summaryExpanded) 180f else 0f)
                .setDuration(MotionTokens.BASE).setInterpolator(EASE_IN).start()
        } else {
            summaryToggle.rotation = if (summaryExpanded) 180f else 0f
        }
        summaryToggle.contentDescription =
            getString(if (summaryExpanded) R.string.collapse_synopsis else R.string.expand_synopsis)
    }

    /** Height the view will take once laid out (spec re-run, no attach needed). */
    private fun measureHeight(view: View): Int {
        val widthSpec = View.MeasureSpec.makeMeasureSpec(
            view.measuredWidth.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels,
            View.MeasureSpec.EXACTLY
        )
        view.measure(
            widthSpec,
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        return view.measuredHeight
    }

    /** Animates the synopsis height between two measured values. */
    private fun animateSummaryHeight(view: View, from: Int, to: Int) {
        summaryAnimator?.cancel()
        val params = view.layoutParams
        val animator = ValueAnimator.ofInt(from, to)
        summaryAnimator = animator
        animator.duration = if (to > from) MotionTokens.BASE else MotionTokens.QUICK
        animator.interpolator = EASE_IN
        animator.addUpdateListener { update ->
            params.height = update.animatedValue as Int
            view.layoutParams = params
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (summaryAnimator === animation) summaryAnimator = null
                params.height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                view.layoutParams = params
            }

            override fun onAnimationCancel(animation: Animator) {
                if (summaryAnimator === animation) summaryAnimator = null
                params.height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                view.layoutParams = params
            }
        })
        animator.start()
    }

    private fun onCoverBitmap(bmp: Bitmap) {
        val small = Bitmap.createScaledBitmap(bmp, 24, 36, true)
        val width = resources.displayMetrics.widthPixels
        headerBg.animate().cancel()
        headerBg.setImageBitmap(Bitmap.createScaledBitmap(small, width, 380, true))
        if (MOTION_ENABLED) {
            headerBg.alpha = 0f
            headerBg.animate().alpha(0.45f).setDuration(300).setInterpolator(DECELERATE).start()
        } else {
            headerBg.alpha = 0.45f
        }
        if (App.prefs.themeMode != Prefs.THEME_ADAPTIVE) return
        accent = dominantColor(small)
        applyAccent()
    }

    private fun dominantColor(bmp: Bitmap): Int {
        var best = 0f
        var bestColor = 0
        val hsv = FloatArray(3)
        for (x in 0 until bmp.width) {
            for (y in 0 until bmp.height) {
                val c = bmp.getPixel(x, y)
                Color.colorToHSV(c, hsv)
                val score = hsv[1] * hsv[2]
                if (hsv[1] > 0.25f && hsv[2] > 0.25f && score > best) {
                    best = score
                    bestColor = c
                }
            }
        }
        if (bestColor == 0) return attrColor(R.attr.accent)
        Color.colorToHSV(bestColor, hsv)
        hsv[1] = (hsv[1] * 1.1f).coerceAtMost(1f)
        hsv[2] = hsv[2].coerceAtLeast(0.75f)
        return Color.HSVToColor(hsv)
    }

    private fun applyAccent() {
        updateFavoriteButton()
        val head = header ?: return
        // Lite keeps the heading as a faint telemetry label; red is reserved
        // for state there, so a recolour must not bleed into it.
        if (!isLite()) head.findViewById<TextView>(R.id.chapterHeading).setTextColor(accent)
        head.findViewById<ImageView>(R.id.actionReadIcon).setColorFilter(
            attrColor(R.attr.accent_ink)
        )
        adapter.notifyDataSetChanged()
    }

    private fun updateSelectionUi() {
        if (!::selectionBar.isInitialized) return
        selectionBar.animateVisible(selectionMode)
        selectionCount.text = getString(R.string.selected_count, selected.size)
        btnSelDownload.isEnabled = selected.isNotEmpty()
        btnSelDelete.isEnabled = selected.isNotEmpty()
        btnSelRead.isEnabled = selected.isNotEmpty()
        btnSelUnread.isEnabled = selected.isNotEmpty()
        adapter.notifyDataSetChanged()
    }

    private fun clearSelection() {
        selectionMode = false
        selected.clear()
        updateSelectionUi()
    }

    private fun toggleSelection(chapter: ChapterRef) {
        if (!selected.add(chapter.id)) selected.remove(chapter.id)
        updateSelectionUi()
    }

    private fun selectedChapters(): List<ChapterRef> =
        chapters.filter { it.id in selected }

    private fun markSelected(read: Boolean) {
        val picks = selectedChapters()
        if (picks.isEmpty()) {
            toast(getString(R.string.nothing_selected))
            return
        }
        applyMark(picks.map { it.id }, read)
        clearSelection()
    }

    private fun applyMark(ids: List<String>, read: Boolean) {
        if (ids.isEmpty()) return
        App.library.markChaptersRead(sourceId, mangaUrl, ids, read)
        if (read) readIds.addAll(ids) else readIds.removeAll(ids.toSet())
        App.library.updateMeta(sourceId, mangaUrl, readCount = readIds.size)
        adapter.notifyDataSetChanged()
        updateReadProgress()
        toast(getString(if (read) R.string.marked_read else R.string.marked_unread, ids.size))
    }

    /** Marks the anchor chapter and every older chapter as read. */
    private fun markBelowRead(anchor: ChapterRef) {
        val oldest = orderedChapters(baseChapters, newestFirst = false)
        val idx = oldest.indexOfFirst { it.id == anchor.id }
        if (idx < 0) return
        applyMark(oldest.take(idx + 1).map { it.id }, true)
    }

    private fun showChapterMenu(chapter: ChapterRef) {
        val belowLabel = getString(
            if (App.prefs.chapterNewestFirst) R.string.mark_below_read else R.string.mark_above_read
        )
        AlertDialog.Builder(this)
            .setTitle(chapter.title)
            .setItems(
                arrayOf(
                    getString(R.string.select_chapters),
                    getString(R.string.mark_read),
                    getString(R.string.mark_unread),
                    belowLabel
                )
            ) { _, which ->
                when (which) {
                    0 -> {
                        selectionMode = true
                        selected.add(chapter.id)
                        updateSelectionUi()
                    }
                    1 -> applyMark(listOf(chapter.id), true)
                    2 -> applyMark(listOf(chapter.id), false)
                    3 -> markBelowRead(chapter)
                }
            }
            .show().withBlurBehind()
    }

    private fun updateFavoriteButton() {
        val tint = if (favorite) accent else getColor(R.color.muted)
        actionFavoriteIcon.setImageResource(
            if (favorite) R.drawable.ic_heart else R.drawable.ic_heart_outline
        )
        actionFavoriteIcon.setColorFilter(tint)
        actionFavoriteLabel.text =
            getString(if (favorite) R.string.in_library else R.string.favorite)
        actionFavoriteLabel.setTextColor(tint)
    }

    private fun toggleFavorite() {
        val info = details?.info ?: return
        val cover = CoverResolver.bestCover(
            sourceId,
            info.url,
            info.coverUrl.ifBlank { initialCover }
        )
        favorite = App.library.toggleFavorite(
            StoredManga(
                title = info.title,
                url = info.url,
                coverUrl = cover,
                sourceId = sourceId,
                author = info.author,
                description = info.description
            )
        )
        if (favorite && cover.isBlank()) {
            CoverResolver.requestRepair(sourceId, info.url)
        }
        actionFavorite.tickHaptic()
        actionFavoriteIcon.animate().cancel()
        if (MOTION_ENABLED) {
            if (LITE_MOTION) {
                // Nothing dialect: a brief dip to 60% alpha and back. No scale,
                // no overshoot — the state change itself is the feedback.
                actionFavoriteIcon.animate()
                    .alpha(0.35f)
                    .setDuration(MotionTokens.MICRO).setInterpolator(EASE_LITE)
                    .withEndAction {
                        actionFavoriteIcon.animate()
                            .alpha(1f)
                            .setDuration(MotionTokens.QUICK).setInterpolator(EASE_LITE).start()
                    }.start()
            } else {
                actionFavoriteIcon.animate()
                    .scaleX(1.25f).scaleY(1.25f)
                    .setDuration(120).setInterpolator(DECELERATE)
                    .withEndAction {
                        actionFavoriteIcon.animate()
                            .scaleX(1f).scaleY(1f)
                            .setDuration(MotionTokens.SETTLE).setInterpolator(SPRING).start()
                    }.start()
            }
        }
        updateFavoriteButton()
        toast(getString(if (favorite) R.string.favorite_added else R.string.favorite_removed))
    }

    private fun readFromStartOrHistory() {
        val history = App.library.history()
            .firstOrNull { it.manga.sourceId == sourceId && it.manga.url == mangaUrl }
        if (history != null) {
            val known = chapters.any { it.id == history.chapterId } || chapters.isEmpty()
            if (known) {
                openReader(
                    ChapterRef(
                        id = history.chapterId,
                        url = history.chapterUrl,
                        title = history.chapterTitle
                    ),
                    history.page
                )
                return
            }
        }
        val target = orderedChapters(chapters, newestFirst = false)
            .firstOrNull { it.id in downloadedIds }
            ?: orderedChapters(chapters, newestFirst = false).firstOrNull()
        if (target == null) {
            toast(getString(R.string.empty_chapters))
            return
        }
        openReader(target)
    }

    private fun openReader(chapter: ChapterRef, startPage: Int = 0) {
        val info = details?.info
        val cover = CoverResolver.bestCover(
            sourceId,
            info?.url ?: mangaUrl,
            info?.coverUrl?.ifBlank { initialCover } ?: initialCover
        )
        startActivity(
            Intent(this, ReaderActivity::class.java).apply {
                putExtra(ReaderActivity.EXTRA_SOURCE_ID, sourceId)
                putExtra(ReaderActivity.EXTRA_MANGA_URL, info?.url ?: mangaUrl)
                putExtra(ReaderActivity.EXTRA_MANGA_TITLE, info?.title ?: initialTitle)
                putExtra(ReaderActivity.EXTRA_COVER, cover)
                putExtra(ReaderActivity.EXTRA_CHAPTER_ID, chapter.id)
                putExtra(ReaderActivity.EXTRA_CHAPTER_URL, chapter.url)
                putExtra(ReaderActivity.EXTRA_CHAPTER_TITLE, chapter.title)
                putExtra(ReaderActivity.EXTRA_START_PAGE, startPage)
                putExtra(ReaderActivity.EXTRA_DOWNLOADED_ONLY, downloadedOnly)
            }
        )
    }

    private fun enqueue(chapterList: List<ChapterRef>): Int {
        val info = details?.info ?: return 0
        val cover = CoverResolver.bestCover(
            sourceId,
            info.url,
            info.coverUrl.ifBlank { initialCover }
        )
        val tasks = chapterList
            .filter { !isDownloaded(it) }
            .map {
                QueueTask(
                    sourceId = sourceId,
                    mangaUrl = info.url,
                    mangaTitle = info.title,
                    coverUrl = cover,
                    chapterId = it.id,
                    chapterUrl = it.url,
                    chapterTitle = it.title,
                    number = it.number,
                    volume = it.volume,
                    chapterIndex = it.index
                )
            }
        val added = App.queue.enqueue(tasks)
        if (added > 0 && cover.isBlank()) {
            CoverResolver.requestRepair(sourceId, info.url)
        }
        adapter.notifyDataSetChanged()
        return added
    }

    private fun downloadSelected() {
        val picks = selectedChapters()
        if (picks.isEmpty()) {
            toast(getString(R.string.nothing_selected))
            return
        }
        val added = enqueue(picks)
        toast(
            if (added > 0) {
                getString(R.string.queued_count, added)
            } else {
                getString(R.string.downloaded)
            }
        )
        clearSelection()
    }

    private fun confirmDeleteSelected() {
        val picks = selectedChapters().filter { isDownloaded(it) }
        if (picks.isEmpty()) {
            toast(getString(R.string.nothing_selected))
            return
        }
        if (!App.prefs.confirmDelete) {
            deleteDownloads(picks)
            return
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.selected_count, picks.size))
            .setMessage(R.string.delete_selected_confirm)
            .setPositiveButton(R.string.delete) { _, _ ->
                deleteDownloads(picks)
            }
            .setNegativeButton(R.string.cancel, null)
            .show().withBlurBehind()
    }

    private fun deleteDownloads(picks: List<ChapterRef>) {
        val entries = picks.mapNotNull { App.downloads.find(sourceId, it.id) }
        if (entries.isEmpty()) {
            clearSelection()
            return
        }
        App.bg {
            App.downloads.removeMany(entries)
            App.ui {
                refreshDownloads()
                if (downloadedOnly) {
                    val removed = picks.map { it.id }.toSet()
                    baseChapters = baseChapters.filter { it.id !in removed }
                }
                clearSelection()
                applyChapterOrder()
                toast(getString(R.string.deleted_selected, entries.size))
            }
        }
    }

    private fun confirmDownloadAll() {
        val pending = chapters.filter { !isDownloaded(it) && (!isQueued(it) || isQueueFailed(it)) }
        if (pending.isEmpty()) {
            toast(
                getString(
                    if (chapters.any { isQueued(it) }) R.string.queued else R.string.downloaded
                )
            )
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.download_all)
            .setMessage(getString(R.string.download_all_confirm) + "\n\n" + pending.size)
            .setPositiveButton(R.string.download) { _, _ ->
                val added = enqueue(pending)
                toast(getString(R.string.queued_count, added))
            }
            .setNegativeButton(R.string.cancel, null)
            .show().withBlurBehind()
    }

    /** @return true when back was consumed by in-app navigation. */
    private fun handleBackGesture(): Boolean {
        if (selectionMode) {
            clearSelection()
            return true
        }
        if (filterRow?.isShown == true) {
            closeChapterFilter()
            return true
        }
        return false
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!handleBackGesture()) super.onBackPressed()
    }

    private inner class ChapterAdapter : BaseAdapter() {
        override fun getCount(): Int = shownChapters.size
        override fun getItem(position: Int): ChapterRef = shownChapters[position]
        override fun getItemId(position: Int): Long = shownChapters[position].id.hashCode().toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView
                ?: LayoutInflater.from(this@DetailsActivity)
                    .inflate(R.layout.item_chapter, parent, false)
            val chapter = shownChapters[position]
            chapterEntrance.apply(view, position)
            view.pressScale(0.98f)
            val titleView = view.findViewById<TextView>(R.id.title)
            titleView.text = chapter.title
            val read = chapter.id in readIds
            titleView.setTextColor(getColor(if (read) R.color.faint else R.color.text))
            view.findViewById<View>(R.id.unreadDot)
                .visible(!read && App.prefs.detailsUnreadDots)
            val date = chapter.uploadDate.asDate()
            val scanlator = chapter.scanlator.ifBlank { getString(R.string.unknown_scanlator) }
            val meta = view.findViewById<TextView>(R.id.meta)
            meta.text = if (date.isNotBlank()) "$date • $scanlator" else scanlator
            // Right-aligned dot-matrix state token (lite row grammar):
            // NEW in red, READ in faint. Null-safe because the standard row has
            // no such view; the labels are symbolic markers, not prose, so they
            // stay untranslated on purpose.
            view.findViewById<TextView>(R.id.state)?.let { stateView ->
                if (!App.prefs.detailsUnreadDots) {
                    stateView.visible(false)
                    return@let
                }
                // Red text, no fill: the reference renders status as red dot
                // glyphs on black, and a fill would swallow the dots.
                val unread = !read
                stateView.text = getString(
                    if (unread) R.string.state_new else R.string.state_read
                )
                stateView.setTextColor(
                    if (unread) attrColor(R.attr.accent) else getColor(R.color.faint)
                )
                stateView.visible(true)
            }
            val dl = view.findViewById<ImageButton>(R.id.dlIcon)
            when {
                isDownloaded(chapter) -> {
                    dl.setImageResource(R.drawable.ic_check)
                    dl.setColorFilter(attrColor(R.attr.secondary))
                    dl.contentDescription = getString(R.string.downloaded)
                }
                isQueueFailed(chapter) -> {
                    dl.setImageResource(R.drawable.ic_download_circle)
                    dl.setColorFilter(attrColor(R.attr.warn))
                    dl.contentDescription = getString(R.string.retry)
                }
                isQueued(chapter) -> {
                    dl.setImageResource(R.drawable.ic_clock)
                    dl.setColorFilter(attrColor(R.attr.warn))
                    dl.contentDescription = getString(R.string.queued)
                }
                else -> {
                    dl.setImageResource(R.drawable.ic_download_circle)
                    dl.setColorFilter(getColor(R.color.muted))
                    dl.contentDescription = getString(R.string.download)
                }
            }
            dl.pressScale(0.9f)
            fun downloadChapter() {
                when {
                    isDownloaded(chapter) -> toast(getString(R.string.downloaded))
                    isQueueFailed(chapter) -> {
                        val added = enqueue(listOf(chapter))
                        if (added > 0) dl.tickHaptic()
                        toast(
                            if (added > 0) getString(R.string.queued_count, added)
                            else getString(R.string.error)
                        )
                    }
                    isQueued(chapter) -> toast(getString(R.string.queued))
                    else -> {
                        val added = enqueue(listOf(chapter))
                        if (added > 0) dl.tickHaptic()
                        toast(
                            if (added > 0) getString(R.string.queued_count, added)
                            else getString(R.string.downloaded)
                        )
                    }
                }
            }
            dl.setOnClickListener { downloadChapter() }

            val check = view.findViewById<CheckBox>(R.id.check)
            check.visible(selectionMode)
            check.isChecked = chapter.id in selected
            view.rowActions(
                getString(R.string.more) to { showChapterMenu(chapter) },
                getString(R.string.download) to { downloadChapter() }
            )
            return view
        }
    }

    companion object {
        const val EXTRA_SOURCE_ID = "source_id"
        const val EXTRA_MANGA_URL = "manga_url"
        const val EXTRA_TITLE = "manga_title"
        const val EXTRA_COVER = "manga_cover"
        const val EXTRA_DOWNLOADED_ONLY = "downloaded_only"
        const val EXTRA_TRANSFER_OLD_SOURCE = "transfer_old_source"
        const val EXTRA_TRANSFER_OLD_URL = "transfer_old_url"
    }
}
