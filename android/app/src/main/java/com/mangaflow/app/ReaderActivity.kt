package com.mangaflow.app
import com.mangaflow.app.mihon.MihonAdapter
import com.mangaflow.app.mihon.MihonExtensionLoader

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageButton
import android.widget.CheckBox
import android.widget.ProgressBar
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.nyora.hasan72341.shared.model.MangaPage
import java.io.File
import kotlin.math.abs

class ReaderActivity : Activity() {

    private lateinit var sourceId: String
    private lateinit var mangaUrl: String
    private lateinit var mangaTitle: String
    private lateinit var coverUrl: String

    private var chapterId: String = ""
    private var chapterUrl: String = ""
    private var chapterTitle: String = ""

    private lateinit var root: View
    private lateinit var pagedContainer: View
    private lateinit var strip: StripReaderView
    private lateinit var pageView: PageView
    private lateinit var scroll: ScrollView
    private lateinit var progress: ProgressBar
    private lateinit var chapterTitleView: TextView
    private lateinit var pageCount: TextView
    private lateinit var seek: SeekBar
    private lateinit var topBar: View
    private lateinit var bottomBar: View
    private lateinit var btnPrev: Button
    private lateinit var btnNext: Button
    private lateinit var btnFit: Button
    private lateinit var btnAutoScroll: Button
    private lateinit var btnSettings: Button
    private lateinit var btnBookmark: ImageButton
    private lateinit var btnPageRetry: Button

    private var downloadedOnly = false
    private var chapters: List<ChapterRef> = emptyList()
    private var chapterIndex = -1
    private var pages: List<MangaPage> = emptyList()
    private var localPages: List<File> = emptyList()
    private var total = 0
    private var currentPage = 0
    private var loadingChapter = false

    @Volatile
    private var pageGeneration = 0

    /** Local paged bitmap owned solely by this activity (local decodes are
     *  never cached, so without recycling every page turn leaks a bitmap). */
    private var pagedOwnedLocal: Bitmap? = null

    private var chromeVisible = true
    private var chromeAnimGen = 0

    private var readerMode = Prefs.MODE_RTL
    private var fitMode = Prefs.FIT_SCREEN
    private var resumePage = -1
    private lateinit var gestures: GestureDetector
    private lateinit var scaleDetector: ScaleGestureDetector
    private var pinchActive = false
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var touchDownY = 0f
    private var touchSlop = 0

    private val volumeHandler = Handler(Looper.getMainLooper())
    private var volumeRunnable: Runnable? = null
    private var volumeMoved = false

    private val autoHandler = Handler(Looper.getMainLooper())
    private var autoRunnable: Runnable? = null
    private var autoScrolling = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyAppTheme(reader = true)
        if (App.prefs.readerKeepAwake) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        setContentView(R.layout.activity_reader)
        applySystemInsets()

        sourceId = intent.getStringExtra(EXTRA_SOURCE_ID) ?: App.prefs.sourceId
        mangaUrl = intent.getStringExtra(EXTRA_MANGA_URL).orEmpty()
        mangaTitle = intent.getStringExtra(EXTRA_MANGA_TITLE).orEmpty()
        coverUrl = intent.getStringExtra(EXTRA_COVER).orEmpty()
        chapterId = intent.getStringExtra(EXTRA_CHAPTER_ID).orEmpty()
        chapterUrl = intent.getStringExtra(EXTRA_CHAPTER_URL).orEmpty()
        chapterTitle = intent.getStringExtra(EXTRA_CHAPTER_TITLE).orEmpty()
        downloadedOnly = intent.getBooleanExtra(EXTRA_DOWNLOADED_ONLY, false)
        resumePage = intent.getIntExtra(EXTRA_START_PAGE, -1)
        coverUrl = CoverResolver.bestCover(sourceId, mangaUrl, coverUrl)

        readerMode = App.prefs.readerMode
        fitMode = App.prefs.fitMode

        root = findViewById(R.id.root)
        pagedContainer = findViewById(R.id.pagedContainer)
        strip = findViewById(R.id.strip)
        pageView = findViewById(R.id.page)
        scroll = findViewById(R.id.scroll)
        progress = findViewById(R.id.progress)
        chapterTitleView = findViewById(R.id.chapterTitle)
        pageCount = findViewById(R.id.pageCount)
        seek = findViewById(R.id.seek)
        topBar = findViewById(R.id.topBar)
        bottomBar = findViewById(R.id.bottomBar)
        btnPrev = findViewById(R.id.btnPrev)
        btnNext = findViewById(R.id.btnNext)
        btnFit = findViewById(R.id.btnFit)
        btnAutoScroll = findViewById(R.id.btnAutoScroll)
        btnSettings = findViewById(R.id.btnSettings)
        btnBookmark = findViewById(R.id.btnBookmark)
        btnPageRetry = findViewById(R.id.btnPageRetry)

        chapterTitleView.text = chapterTitle
        applyBackground()
        applyReadingChrome()
        chromeVisible = topBar.visibility == View.VISIBLE

        findViewById<Button>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<Button>(R.id.btnBack).pressScale(0.9f)
        btnPrev.setOnClickListener { switchChapter(-1, startAtEnd = true) }
        btnNext.setOnClickListener { switchChapter(1, startAtEnd = false) }
        btnPrev.pressScale(0.96f)
        btnNext.pressScale(0.96f)
        btnFit.setOnClickListener {
            fitMode = if (fitMode == Prefs.FIT_WIDTH) Prefs.FIT_SCREEN else Prefs.FIT_WIDTH
            App.prefs.fitMode = fitMode
            updatePageFit()
            updateFitButton()
            restartAutoScroll()
            showPage(currentPage)
        }
        btnFit.pressScale(0.96f)
        btnAutoScroll.setOnClickListener { toggleAutoScroll() }
        btnAutoScroll.pressScale(0.96f)
        btnSettings.setOnClickListener { showReaderSettings() }
        btnSettings.pressScale(0.96f)
        btnBookmark.setOnClickListener {
            val added = App.library.toggleBookmark(sourceId, mangaUrl, chapterId)
            it.tickHaptic()
            updateBookmarkButton()
            toast(getString(if (added) R.string.bookmark_added else R.string.bookmark_removed))
        }
        if (isLite()) btnBookmark.visible(false)
        btnBookmark.pressScale(0.9f)
        btnPageRetry.pressScale(0.9f)
        btnPageRetry.setOnClickListener {
            btnPageRetry.visible(false)
            if (total > 0) showPage(currentPage) else loadChapter()
        }
        updateBookmarkButton()

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                updateSeekDescription(value)
                if (fromUser) {
                    pageCount.text = getString(R.string.page_of, value + 1, total)
                }
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) {
                if (loadingChapter) return
                if (readerMode == Prefs.MODE_WEBTOON) {
                    strip.scrollToPage(bar.progress)
                } else if (bar.progress != currentPage) {
                    showPage(bar.progress)
                }
            }
        })

        gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (App.prefs.pinchZoom && isChromeTap(e)) return false
                return handleTap(e)
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!App.prefs.pinchZoom || !isChromeTap(e)) return false
                return handleTap(e)
            }

            private fun isChromeTap(e: MotionEvent): Boolean {
                if (readerMode == Prefs.MODE_WEBTOON || pageView.isZoomed) return true
                return if (readerMode == Prefs.MODE_VERTICAL) {
                    val third = scroll.height / 3f
                    e.y >= third && e.y <= third * 2
                } else {
                    val thirdX = scroll.width / 3f
                    e.x >= thirdX && e.x <= thirdX * 2
                }
            }

            private fun handleTap(e: MotionEvent): Boolean {
                if (readerMode == Prefs.MODE_WEBTOON) {
                    toggleChrome()
                    return true
                }
                // While zoomed in, taps should not flip pages.
                if (pageView.isZoomed) return true
                if (readerMode == Prefs.MODE_VERTICAL) {
                    when {
                        e.y > scroll.height * 2f / 3f -> turnPage(1)
                        e.y < scroll.height / 3f -> turnPage(-1)
                        else -> runTapAction(App.prefs.tapCenter, Prefs.TAP_CHROME)
                    }
                    return true
                }
                val rtl = readerMode == Prefs.MODE_RTL
                val thirdX = scroll.width / 3f
                when {
                    e.x < thirdX -> runTapAction(
                        App.prefs.tapLeft,
                        if (rtl) Prefs.TAP_NEXT else Prefs.TAP_PREV
                    )
                    e.x > thirdX * 2 -> runTapAction(
                        App.prefs.tapRight,
                        if (rtl) Prefs.TAP_PREV else Prefs.TAP_NEXT
                    )
                    else -> runTapAction(App.prefs.tapCenter, Prefs.TAP_CHROME)
                }
                return true
            }

            override fun onFling(
                first: MotionEvent?,
                second: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                if (first == null || readerMode == Prefs.MODE_WEBTOON) return false
                if (pinchActive || pageView.isZoomed) return false
                val dx = second.x - first.x
                val dy = second.y - first.y
                if (readerMode == Prefs.MODE_VERTICAL) {
                    if (abs(dy) > abs(dx) * 1.2f && abs(dy) > 90) {
                        if (dy < 0) turnPage(1) else turnPage(-1)
                        return true
                    }
                    return false
                }
                if (abs(dx) > abs(dy) * 1.4f && abs(dx) > 90) {
                    val next = if (readerMode == Prefs.MODE_RTL) dx > 0 else dx < 0
                    if (next) turnPage(1) else turnPage(-1)
                    return true
                }
                return false
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!App.prefs.pinchZoom) return false
                if (readerMode == Prefs.MODE_WEBTOON) return false // strips handle their own zoom
                if (!isChromeTap(e)) return false
                pageView.toggleZoom(pageX(e.x), pageY(e.y))
                return true
            }
        })

        scaleDetector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                    if (!App.prefs.pinchZoom || readerMode == Prefs.MODE_WEBTOON) {
                        return false
                    }
                    stopAutoScroll()
                    pinchActive = true
                    return true
                }

                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    pageView.pinchBy(
                        detector.scaleFactor,
                        pageX(detector.focusX),
                        pageY(detector.focusY)
                    )
                    return true
                }

                override fun onScaleEnd(detector: ScaleGestureDetector) {
                    pinchActive = false
                }
            }
        )

        scroll.setOnTouchListener { _, event ->
            if (readerMode == Prefs.MODE_WEBTOON) {
                gestures.onTouchEvent(event)
                return@setOnTouchListener false
            }

            scaleDetector.onTouchEvent(event)
            gestures.onTouchEvent(event)

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastTouchX = event.x
                    lastTouchY = event.y
                    touchDownY = event.y
                }
                MotionEvent.ACTION_POINTER_DOWN -> pinchActive = true
                MotionEvent.ACTION_MOVE -> {
                    if (pageView.isZoomed && !pinchActive && event.pointerCount == 1) {
                        pageView.panBy(event.x - lastTouchX, event.y - lastTouchY)
                    }
                    // Only a real drag pauses auto-scroll; taps (chrome,
                    // page turns) must keep it running.
                    if (autoScrolling && !pinchActive && event.pointerCount == 1 &&
                        abs(event.y - touchDownY) > touchSlop
                    ) {
                        stopAutoScroll()
                    }
                    lastTouchX = event.x
                    lastTouchY = event.y
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> pinchActive = false
            }

            // Consume the gesture stream so the ScrollView does not scroll while
            // the user is pinching or panning a zoomed page.
            pageView.isZoomed || pinchActive || event.pointerCount > 1
        }
        strip.setGestureDetector(gestures)
        strip.zoomEnabled = App.prefs.pinchZoom
        strip.onUserScroll = { stopAutoScroll() }
        touchSlop = android.view.ViewConfiguration.get(this).scaledTouchSlop

        loadChapter()
    }

    private fun runTapAction(zone: String, autoAction: String) {
        when (if (zone == Prefs.TAP_AUTO) autoAction else zone) {
            Prefs.TAP_NEXT -> turnPage(1)
            Prefs.TAP_PREV -> turnPage(-1)
            Prefs.TAP_CHROME -> toggleChrome()
        }
    }

    private fun applyBackground() {
        val color = when (App.prefs.readerBackground) {
            Prefs.BG_WHITE -> Color.rgb(250, 250, 250)
            Prefs.BG_DARK -> Color.rgb(20, 20, 20)
            else -> Color.BLACK
        }
        root.setBackgroundColor(color)
        pagedContainer.setBackgroundColor(color)
        strip.setBackgroundForReading(color)
    }

    private fun applyReadingChrome() {
        val webtoon = readerMode == Prefs.MODE_WEBTOON
        btnPageRetry.visible(false)
        pagedContainer.visible(!webtoon)
        strip.visible(webtoon)
        btnFit.visible(!webtoon)
        restartAutoScroll()
        updateAutoScrollButton()
        updatePageFit()
        updateFitButton()
        applyComfort()
    }

    /** Brightness override, screen-on flag and webtoon page gap. */
    private fun applyComfort() {
        val b = App.prefs.readerBrightness
        window.attributes = window.attributes.apply {
            screenBrightness = if (b < 0f) {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            } else {
                b.coerceIn(0.05f, 1f)
            }
        }
        if (App.prefs.readerKeepAwake) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        strip.setGap(dp(App.prefs.webtoonGap))
    }

    private fun restartAutoScroll() {
        if (autoScrolling) {
            stopAutoScroll()
            startAutoScroll()
        }
    }

    private fun updateAutoScrollButton() {
        btnAutoScroll.visible(true)
        btnAutoScroll.setText(
            if (autoScrolling) R.string.auto_scroll_stop else R.string.auto_scroll
        )
        btnAutoScroll.setTextColor(
            if (autoScrolling) attrColor(R.attr.accent) else getColor(R.color.text)
        )
    }

    private fun toggleAutoScroll() {
        if (autoScrolling) stopAutoScroll() else startAutoScroll()
    }

    private fun startAutoScroll() {
        if (total <= 0) return
        autoRunnable?.let { autoHandler.removeCallbacks(it) }
        autoScrolling = true
        updateAutoScrollButton()
        val paged = readerMode != Prefs.MODE_WEBTOON &&
            readerMode != Prefs.MODE_VERTICAL && fitMode != Prefs.FIT_WIDTH
        if (paged) {
            // Fit-screen manga has no strip to scroll: turn pages on a timer
            // derived from the same speed preference (600 / speed seconds).
            val interval = (600_000L / App.prefs.autoScrollSpeed).coerceIn(1_500L, 20_000L)
            val runnable = object : Runnable {
                override fun run() {
                    if (loadingChapter || pageView.isZoomed) {
                        autoHandler.postDelayed(this, 250)
                        return
                    }
                    val hasNextChapter = chapterIndex >= 0 && chapterIndex < chapters.size - 1
                    if (currentPage >= total - 1 &&
                        !(App.prefs.autoNextChapter && hasNextChapter)
                    ) {
                        stopAutoScroll()
                        return
                    }
                    turnPage(1)
                    autoHandler.postDelayed(this, interval)
                }
            }
            autoRunnable = runnable
            autoHandler.postDelayed(runnable, interval)
            return
        }
        val step = (App.prefs.autoScrollSpeed * resources.displayMetrics.density * 0.016f)
            .toInt().coerceAtLeast(1)
        val runnable = object : Runnable {
            override fun run() {
                val before = scrollPosition()
                scrollByPixels(step)
                // No movement means the end of the chapter: continue into the
                // next one when auto-next is on, otherwise stop.
                val atLastPage = if (readerMode == Prefs.MODE_WEBTOON) {
                    strip.currentPage() >= total - 1
                } else {
                    currentPage >= total - 1
                }
                if (!loadingChapter && total > 0 && scrollPosition() == before &&
                    (before > 0 || atLastPage)
                ) {
                    if (App.prefs.autoNextChapter &&
                        chapterIndex >= 0 && chapterIndex < chapters.size - 1
                    ) {
                        switchChapter(1, startAtEnd = false)
                    } else {
                        stopAutoScroll()
                        return
                    }
                }
                autoHandler.postDelayed(this, 16)
            }
        }
        autoRunnable = runnable
        autoHandler.postDelayed(runnable, 16)
    }

    private fun stopAutoScroll() {
        autoRunnable?.let { autoHandler.removeCallbacks(it) }
        autoRunnable = null
        if (autoScrolling) {
            autoScrolling = false
            updateAutoScrollButton()
        }
    }

    private fun scrollPosition(): Int =
        if (readerMode == Prefs.MODE_WEBTOON) strip.scrollPosition() else scroll.scrollY

    private fun updatePageFit() {
        if (readerMode == Prefs.MODE_WEBTOON) return
        pageView.fitWidth = readerMode == Prefs.MODE_VERTICAL || fitMode == Prefs.FIT_WIDTH
        pageView.resetZoom()
    }

    private fun pageX(x: Float): Float = x + scroll.scrollX - pageView.left

    private fun pageY(y: Float): Float = y + scroll.scrollY - pageView.top

    private fun updateBookmarkButton() {
        if (isLite()) {
            btnBookmark.visible(false)
            return
        }
        val on = App.library.isBookmarked(sourceId, mangaUrl, chapterId)
        btnBookmark.setImageResource(
            if (on) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark
        )
        btnBookmark.setColorFilter(if (on) attrColor(R.attr.accent) else getColor(R.color.muted))
        btnBookmark.isSelected = on
        val state = getString(if (on) R.string.bookmark_added else R.string.bookmark_removed)
        btnBookmark.contentDescription = state
        if (Build.VERSION.SDK_INT >= 30) {
            btnBookmark.stateDescription = state
        }
    }

    private fun updateFitButton() {
        btnFit.text = getString(if (fitMode == Prefs.FIT_WIDTH) R.string.fit_screen else R.string.fit_width)
    }

    private fun resetZoom() {
        pageView.resetZoom()
        strip.resetZoom()
    }

    private fun toggleChrome() {
        val hide = chromeVisible
        chromeVisible = !hide
        val gen = ++chromeAnimGen
        if (!MOTION_ENABLED) {
            topBar.animate().cancel()
            bottomBar.animate().cancel()
            topBar.clearBlur()
            bottomBar.clearBlur()
            topBar.visible(!hide)
            bottomBar.visible(!hide)
            topBar.alpha = 1f
            topBar.translationY = 0f
            bottomBar.alpha = 1f
            bottomBar.translationY = 0f
            return
        }
        topBar.animate().cancel()
        bottomBar.animate().cancel()
        if (hide) {
            topBar.animate().alpha(0f).translationY(-topBar.height * 0.3f)
                .setDuration(220).setInterpolator(DECELERATE)
                .withEndAction {
                    if (gen != chromeAnimGen) return@withEndAction
                    topBar.visible(false)
                    topBar.alpha = 1f
                    topBar.translationY = 0f
                    topBar.clearBlur()
                }.start()
            bottomBar.animate().alpha(0f).translationY(bottomBar.height * 0.3f)
                .setDuration(220).setInterpolator(DECELERATE)
                .withEndAction {
                    if (gen != chromeAnimGen) return@withEndAction
                    bottomBar.visible(false)
                    bottomBar.alpha = 1f
                    bottomBar.translationY = 0f
                    bottomBar.clearBlur()
                }.start()
        } else {
            topBar.visible(true)
            bottomBar.visible(true)
            topBar.alpha = 0f
            topBar.translationY = -dp(12).toFloat()
            bottomBar.alpha = 0f
            bottomBar.translationY = dp(12).toFloat()
            topBar.animate().alpha(1f).translationY(0f)
                .setDuration(220).setInterpolator(DECELERATE).start()
            bottomBar.animate().alpha(1f).translationY(0f)
                .setDuration(220).setInterpolator(DECELERATE).start()
        }
    }

    private fun loadChapter(
        startAtEnd: Boolean = false,
        requestedId: String = chapterId,
        requestedUrl: String = chapterUrl,
        requestedTitle: String = chapterTitle,
        onFailure: (() -> Unit)? = null
    ) {
        if (loadingChapter) return
        loadingChapter = true
        btnPageRetry.visible(false)
        progress.visible(true)

        App.bg {
            var files: List<File> = emptyList()
            var pageList: List<MangaPage> = emptyList()
            var refs: List<ChapterRef> = emptyList()
            var index = -1
            var title = requestedTitle
            var resolvedId = requestedId
            var resolvedUrl = requestedUrl
            var error: String? = null

            try {
                val download = App.downloads.find(sourceId, requestedId)
                    ?: App.downloads.forSeries(sourceId, mangaUrl).firstOrNull {
                        (requestedId.isNotBlank() && it.chapterId == requestedId) ||
                            (requestedUrl.isNotBlank() && it.chapterUrl == requestedUrl)
                    }
                if (download != null) files = App.downloads.files(download)

                val cached = App.details.get(sourceId, mangaUrl)
                if (downloadedOnly) {
                    refs = localChapterRefs(cached)
                } else if (cached != null) {
                    refs = cached.chapters
                }
                // Navigation always runs oldest -> newest so "next chapter"
                // means the next one to read, whatever order Details shows.
                refs = orderedChapters(refs, newestFirst = false)

                var matchedIndex = matchChapterIndex(refs, requestedId, requestedUrl)

                if (files.isEmpty()) {
                    if (!downloadedOnly && (refs.isEmpty() || matchedIndex < 0)) {
                        val details = if (MihonAdapter.isMihonSource(sourceId)) {
                            if (MihonExtensionLoader.sourceById(sourceId) == null &&
                                MihonAdapter.enabled(this@ReaderActivity)
                            ) {
                                runCatching { MihonExtensionLoader.loadAll(applicationContext) }
                            }
                            MihonAdapter.details(sourceId, mangaUrl)
                        } else {
                            Engine.details(sourceId, mangaUrl)
                        }
                        App.details.put(details.toCached(sourceId))
                        refs = orderedChapters(details.chapters.map { it.toRef() }, false)
                        matchedIndex = matchChapterIndex(refs, requestedId, requestedUrl)
                    }

                    if (matchedIndex >= 0 && !downloadedOnly) {
                        index = matchedIndex
                        val ref = refs[matchedIndex]
                        title = ref.title
                        resolvedId = ref.id
                        resolvedUrl = ref.url
                        pageList = if (MihonAdapter.isMihonSource(sourceId)) {
                            MihonAdapter.pages(sourceId, ref.toChapter())
                        } else {
                            Engine.pages(sourceId, ref.toChapter())
                        }
                    } else {
                        error = if (downloadedOnly) {
                            getString(R.string.no_pages)
                        } else {
                            "Chapter not found"
                        }
                    }
                } else {
                    index = matchedIndex
                    refs.getOrNull(matchedIndex)?.let {
                        title = it.title
                        resolvedId = it.id
                        resolvedUrl = it.url
                    }
                }

                if (files.isNotEmpty() && (refs.isEmpty() || index < 0)) {
                    val localRefs = orderedChapters(localChapterRefs(cached), false)
                    if (refs.isEmpty()) refs = localRefs
                    val localIndex = matchChapterIndex(localRefs, resolvedId, resolvedUrl)
                    localRefs.getOrNull(localIndex)?.let { ref ->
                        val existing = refs.indexOfFirst {
                            it.id == ref.id && it.url == ref.url
                        }
                        index = if (existing >= 0) existing else {
                            // Offline cache did not know this downloaded
                            // chapter yet: keep it reachable from the nav list.
                            refs = refs + ref
                            refs.size - 1
                        }
                        title = ref.title
                        resolvedId = ref.id
                        resolvedUrl = ref.url
                    }
                }
            } catch (t: Throwable) {
                error = t.message ?: t.toString()
            }

            val finalFiles = files
            val finalPages = pageList
            val finalRefs = refs
            val finalIndex = index
            val finalTitle = title
            val finalId = resolvedId
            val finalUrl = resolvedUrl

            App.ui {
                loadingChapter = false
                progress.visible(false)
                if (isFinishing || isDestroyed) return@ui
                val err = error
                // A switch that yields no pages at all (empty list rather than
                // an exception) is just as failed as a thrown error: restore
                // the previous chapter instead of clobbering it with a blank.
                val failed = finalFiles.isEmpty() && (err != null || finalPages.isEmpty())
                if (failed) {
                    if (onFailure != null) {
                        onFailure()
                        return@ui
                    }
                    // First load failed: adopt the resolved chapter so Retry
                    // re-requests the canonical id/url rather than the raw intent.
                    if (finalRefs.isNotEmpty()) {
                        chapters = finalRefs
                        chapterIndex = finalIndex
                        chapterId = finalId
                        chapterUrl = finalUrl
                        chapterTitle = finalTitle
                        chapterTitleView.text = finalTitle
                        updateChapterButtons()
                        updateBookmarkButton()
                    }
                    toast(err ?: getString(R.string.no_pages))
                    pageCount.text = ""
                    pageView.animate().cancel()
                    pageView.clearBlur()
                    pageView.alpha = 1f
                    btnPageRetry.visible(true)
                    return@ui
                }

                chapters = finalRefs
                chapterIndex = finalIndex
                chapterId = finalId
                chapterUrl = finalUrl
                chapterTitle = finalTitle
                chapterTitleView.text = finalTitle
                loggedPages.clear()
                updateBookmarkButton()
                localPages = finalFiles
                pages = finalPages
                total = if (finalFiles.isNotEmpty()) finalFiles.size else finalPages.size
                if (finalRefs.isNotEmpty()) {
                    if (!App.prefs.incognito) {
                        if (!App.library.hasReadSet(sourceId, mangaUrl)) {
                            App.library.writeReadChapters(
                                sourceId, mangaUrl,
                                finalRefs.take((finalIndex + 1).coerceAtLeast(0)).map { it.id }.toSet()
                            )
                        }
                        App.library.markChaptersRead(sourceId, mangaUrl, listOf(finalId), true)
                        App.library.updateMeta(
                            sourceId,
                            mangaUrl,
                            lastUpdated = finalRefs.maxOfOrNull { it.uploadDate }
                                ?: (App.library.favorites()
                                    .firstOrNull {
                                        it.sourceId == sourceId && it.url == mangaUrl
                                    }?.lastUpdated ?: 0L),
                            chapterCount = finalRefs.size,
                            readCount = App.library.readChapters(sourceId, mangaUrl).size
                        )
                    }
                }
                seek.max = total - 1
                val resume = resumePage
                currentPage = when {
                    startAtEnd -> total - 1
                    resume in 0 until total -> resume
                    else -> 0
                }.coerceIn(0, total - 1)
                resumePage = -1
                seek.progress = currentPage
                updateChapterButtons()
                if (readerMode == Prefs.MODE_WEBTOON) {
                    renderStrip()
                } else {
                    updatePageFit()
                    showPage(currentPage)
                }
            }
        }
    }

    /** Blank id/url never matches: some sources expose chapterless stubs. */
    private fun matchChapterIndex(refs: List<ChapterRef>, id: String, url: String): Int =
        if (id.isBlank() && url.isBlank()) {
            -1
        } else {
            refs.indexOfFirst {
                (id.isNotBlank() && it.id == id) || (url.isNotBlank() && it.url == url)
            }
        }

    private fun localChapterRefs(cached: CachedDetails? = null): List<ChapterRef> {
        val byId = cached?.chapters?.associateBy { it.id }.orEmpty()
        val byUrl = cached?.chapters?.associateBy { it.url }.orEmpty()
        return App.downloads.forSeries(sourceId, mangaUrl)
            .sortedBy { it.createdAt }
            .map { entry ->
                val known = byId[entry.chapterId] ?: byUrl[entry.chapterUrl]
                ChapterRef(
                    id = entry.chapterId,
                    url = entry.chapterUrl,
                    title = entry.chapterTitle,
                    number = known?.number ?: 0f,
                    volume = known?.volume ?: 0,
                    uploadDate = known?.uploadDate ?: entry.createdAt,
                    index = known?.index ?: 0
                )
            }
    }

    private fun renderStrip() {
        if (readerMode != Prefs.MODE_WEBTOON || total == 0) return
        // Invalidate any still-queued paged decode; the strip has its own.
        pageGeneration++
        val start = currentPage.coerceIn(0, total - 1)
        val hasNext = chapterIndex >= 0 && chapterIndex < chapters.size - 1
        val footer = getString(if (hasNext) R.string.next_chapter_label else R.string.end_of_chapter)

        strip.listener = object : StripReaderView.Listener {
            override fun onPageChanged(index: Int) {
                if (loadingChapter) return
                currentPage = index
                seek.progress = index
                pageCount.text = getString(R.string.page_of, index + 1, total)
                recordHistory(index)
            }
        }

        strip.setPages(
            count = total,
            startIndex = start,
            footerText = footer,
            source = { index ->
                localPages.getOrNull(index)?.let { PageSource.Local(it) }
                    ?: pages.getOrNull(index)?.let { PageSource.Remote(it.url, it.headers) }
            },
            onFooterClick = {
                if (hasNext) {
                    switchChapter(1, startAtEnd = false)
                } else {
                    toast(getString(R.string.end_of_chapter))
                }
            }
        )
        recordHistory(start)
        updatePageUi(start)
    }

    private fun updateChapterButtons() {
        btnPrev.isEnabled = chapterIndex > 0
        btnNext.isEnabled = chapterIndex >= 0 && chapterIndex < chapters.size - 1
    }

    private fun turnPage(delta: Int) {
        if (total <= 0 || loadingChapter) return
        if (readerMode == Prefs.MODE_WEBTOON) {
            if (App.prefs.autoNextChapter) {
                if (delta > 0 && currentPage >= total - 1 &&
                    chapterIndex >= 0 && chapterIndex < chapters.size - 1
                ) {
                    switchChapter(1, startAtEnd = false)
                    return
                }
                if (delta < 0 && currentPage <= 0 && chapterIndex > 0) {
                    switchChapter(-1, startAtEnd = true)
                    return
                }
            }
            strip.scrollToPage(currentPage + delta)
            return
        }
        val target = currentPage + delta
        if (target in 0 until total) {
            showPage(target)
            return
        }
        if (App.prefs.autoNextChapter) {
            if (delta > 0 && chapterIndex >= 0 && chapterIndex < chapters.size - 1) {
                switchChapter(1, startAtEnd = false)
            } else if (delta < 0 && chapterIndex > 0) {
                switchChapter(-1, startAtEnd = true)
            }
        }
    }

    private fun switchChapter(delta: Int, startAtEnd: Boolean) {
        if (loadingChapter) return
        val ref = chapters.getOrNull(chapterIndex + delta) ?: return

        val previousId = chapterId
        val previousUrl = chapterUrl
        val previousTitle = chapterTitle
        val previousIndex = chapterIndex
        val previousPages = pages
        val previousLocal = localPages
        val previousTotal = total
        val previousPage = currentPage

        loadChapter(
            startAtEnd = startAtEnd,
            requestedId = ref.id,
            requestedUrl = ref.url,
            requestedTitle = ref.title
        ) {
            // Failed (usually offline and not downloaded): keep the old chapter.
            progress.visible(false)
            chapterId = previousId
            chapterUrl = previousUrl
            chapterTitle = previousTitle
            chapterIndex = previousIndex
            pages = previousPages
            localPages = previousLocal
            total = previousTotal
            currentPage = previousPage
            updateChapterButtons()
            if (total > 0) {
                if (readerMode == Prefs.MODE_WEBTOON) {
                    renderStrip()
                } else {
                    showPage(currentPage)
                }
            }
            toast(getString(R.string.chapter_failed))
        }
    }

    private fun showPage(index: Int) {
        if (total <= 0) return
        val target = index.coerceIn(0, total - 1)
        currentPage = target
        seek.progress = target
        updatePageUi(target)
        btnPageRetry.visible(false)
        progress.visible(true)

        val reqWidth = resources.displayMetrics.widthPixels
        val local = localPages.getOrNull(target)
        val remote = pages.getOrNull(target)
        val fitWidth = readerMode == Prefs.MODE_VERTICAL || fitMode == Prefs.FIT_WIDTH
        val requestedGeneration = ++pageGeneration

        App.bg {
            // Gate before any decode/fetch work starts, not only on return:
            // rapid page turns queue loads nobody will ever show.
            if (requestedGeneration != pageGeneration) return@bg
            var decoded = if (local != null) ImageLoader.decodePage(local, reqWidth) else null
            val fromLocal = decoded != null
            if (decoded == null && remote != null) {
                // Local decode failed (e.g. corrupt download): fall back to
                // the streamed page instead of stranding a blank page.
                decoded = ImageLoader.fetchPage(remote.url, remote.headers, reqWidth)
            }
            val shownBitmap = decoded

            App.ui {
                if (requestedGeneration != pageGeneration || currentPage != target) {
                    // Superseded decode: a local bitmap here was never shown
                    // or cached, so recycling it is safe and necessary.
                    if (fromLocal) recyclePagedOrphan(shownBitmap)
                    return@ui
                }
                progress.visible(false)
                if (shownBitmap != null) {
                    swapPage(
                        bitmap = shownBitmap,
                        ownBitmap = fromLocal,
                        fitWidth = fitWidth,
                        page = target,
                        generation = requestedGeneration
                    )
                } else {
                    toast(getString(R.string.page_failed))
                    pageView.animate().cancel()
                    pageView.clearBlur()
                    pageView.alpha = 1f
                    pageView.setImageDrawable(null)
                    btnPageRetry.visible(true)
                }
            }
        }

        pages.getOrNull(target + 1)?.let {
            ImageLoader.prefetch(it.url, it.headers, reqWidth)
        }
    }

    /**
     * Shows a freshly decoded page with an opacity-only transition: the current
     * page fades out, the bitmap swaps, the new page fades in. Reduce Motion and
     * the very first page swap instantly. No slide, scale or blur — the lite
     * edition's motion is deliberately percussive, the standard build reads the
     * same two fades as a soft dissolve.
     */
    private fun swapPage(
        bitmap: Bitmap,
        ownBitmap: Boolean,
        fitWidth: Boolean,
        page: Int,
        generation: Int
    ) {
        val swap = {
            val previousOwned = pagedOwnedLocal
            pageView.fitWidth = fitWidth
            pageView.apply(bitmap)
            pageView.resetZoom()
            scroll.scrollTo(0, 0)
            pagedOwnedLocal = if (ownBitmap) bitmap else null
            if (previousOwned != null && previousOwned !== bitmap && !previousOwned.isRecycled) {
                val stillShown = (pageView.drawable as? BitmapDrawable)?.bitmap === previousOwned
                if (!stillShown) previousOwned.recycle()
            }
            recordHistory(page)
        }
        if (!MOTION_ENABLED || pageView.drawable == null) {
            pageView.animate().cancel()
            swap()
            pageView.clearBlur()
            pageView.alpha = 1f
            return
        }
        pageView.animate().cancel()
        pageView.animate().alpha(0f)
            .setDuration(MotionTokens.QUICK)
            .setInterpolator(EASE_OUT)
            .start()
        // Delayed swap rather than withEndAction: cancelling an animator drops
        // its end action, which would strand the page at alpha 0.
        pageView.postDelayed({
            if (pageGeneration != generation) {
                // Superseded mid-fade: this decode is now an orphan.
                if (ownBitmap) recyclePagedOrphan(bitmap)
                return@postDelayed
            }
            swap()
            pageView.animate().cancel()
            pageView.animate().alpha(1f)
                .setDuration(MotionTokens.BASE)
                .setInterpolator(EASE_IN)
                .start()
        }, MotionTokens.QUICK)
    }

    /** Recycles a locally decoded paged bitmap that was never displayed. */    private fun recyclePagedOrphan(bitmap: Bitmap?) {
        if (bitmap == null || bitmap.isRecycled) return
        if (bitmap === pagedOwnedLocal) return
        val shown = (pageView.drawable as? BitmapDrawable)?.bitmap === bitmap
        if (!shown) bitmap.recycle()
    }

    private fun updatePageUi(index: Int) {
        pageCount.text = getString(R.string.page_of, index + 1, total)
        updateSeekDescription(index)
    }

    private fun updateSeekDescription(index: Int) {
        seek.contentDescription =
            if (total > 0) getString(R.string.page_of, index + 1, total) else null
    }

    private val loggedPages = HashSet<Int>()

    private fun recordHistory(page: Int) {
        if (loadingChapter || App.prefs.incognito) return
        if (loggedPages.add(page)) App.library.logPagesRead(1)
        val existing = App.library.favorites()
            .firstOrNull { it.sourceId == sourceId && it.url == mangaUrl }
            ?: App.library.history()
                .firstOrNull { it.manga.sourceId == sourceId && it.manga.url == mangaUrl }
                ?.manga
        val snapshot = existing?.copy(
            coverUrl = coverUrl.ifBlank { existing.coverUrl }
        ) ?: StoredManga(mangaTitle, mangaUrl, coverUrl, sourceId)
        App.library.recordHistory(
            HistoryEntry(
                manga = snapshot,
                chapterId = chapterId,
                chapterUrl = chapterUrl,
                chapterTitle = chapterTitle,
                page = page,
                total = total,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    /** Snapshot of the current reader settings for the settings sheet. */
    private fun currentReaderSettings(): ReaderSettingsState = ReaderSettingsState(
        mode = readerMode,
        fit = fitMode,
        background = App.prefs.readerBackground,
        autoNext = App.prefs.autoNextChapter,
        pinchZoom = App.prefs.pinchZoom,
        autoScrollSpeed = App.prefs.autoScrollSpeed,
        brightness = App.prefs.readerBrightness,
        keepScreenOn = App.prefs.readerKeepAwake,
        pageGap = App.prefs.webtoonGap
    )

    private fun showReaderSettings() {
        val initial = currentReaderSettings()
        val chrome = LiquidBridge.chrome
        if (chrome != null && chrome.showReaderSettings(
                this,
                initial,
                onApply = { state -> applyReaderSettings(state) },
                onCancel = { applyComfort() },
                onGapPreview = { gap -> strip.setGap(dp(gap)) },
                onBrightnessPreview = { brightness ->
                    window.attributes = window.attributes.apply {
                        screenBrightness = if (brightness < 0f) {
                            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                        } else {
                            brightness.coerceIn(0.05f, 1f)
                        }
                    }
                }
            )
        ) return
        showPlatformReaderSettings(initial)
    }

    /** Stock platform dialog, used by every build except Liquid. */
    private fun showPlatformReaderSettings(initial: ReaderSettingsState) {
        val view = layoutInflater.inflate(R.layout.dialog_reader_settings, null)
        val modeGroup = view.findViewById<RadioGroup>(R.id.modeGroup)
        val fitGroup = view.findViewById<RadioGroup>(R.id.fitGroup)
        val bgGroup = view.findViewById<RadioGroup>(R.id.bgGroup)
        val autoNext = view.findViewById<CheckBox>(R.id.autoNext)
        val pinchZoom = view.findViewById<CheckBox>(R.id.pinchZoom)
        val speedBar = view.findViewById<SeekBar>(R.id.autoScrollSpeedBar)
        val speedValue = view.findViewById<TextView>(R.id.autoScrollSpeedValue)
        speedBar.max = 370
        speedBar.progress = initial.autoScrollSpeed - 30
        speedValue.text = getString(R.string.auto_scroll_speed_value, initial.autoScrollSpeed)
        speedBar.contentDescription = getString(R.string.auto_scroll_speed) + ": " +
            getString(R.string.auto_scroll_speed_value, initial.autoScrollSpeed)
        speedBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                speedValue.text = getString(R.string.auto_scroll_speed_value, value + 30)
                bar.contentDescription = getString(R.string.auto_scroll_speed) + ": " +
                    getString(R.string.auto_scroll_speed_value, value + 30)
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })

        val brightnessSystem = view.findViewById<CheckBox>(R.id.brightnessSystem)
        val brightnessBar = view.findViewById<SeekBar>(R.id.brightnessBar)
        val brightnessValue = view.findViewById<TextView>(R.id.brightnessValue)
        val keepOn = view.findViewById<CheckBox>(R.id.keepScreenOn)
        val gapBar = view.findViewById<SeekBar>(R.id.pageGapBar)
        val gapValue = view.findViewById<TextView>(R.id.pageGapValue)
        val savedBrightness = initial.brightness
        brightnessSystem.isChecked = savedBrightness < 0f
        brightnessBar.isEnabled = savedBrightness >= 0f
        brightnessBar.progress = if (savedBrightness >= 0f) {
            (savedBrightness * 100).toInt() - 5
        } else {
            45
        }
        brightnessValue.text = getString(R.string.brightness_value, brightnessBar.progress + 5)
        brightnessBar.contentDescription = getString(R.string.brightness) + ": " +
            getString(R.string.brightness_value, brightnessBar.progress + 5)
        keepOn.isChecked = initial.keepScreenOn
        gapBar.progress = initial.pageGap
        gapValue.text = getString(R.string.page_gap_value, gapBar.progress)
        gapBar.contentDescription = getString(R.string.page_gap) + ": " +
            getString(R.string.page_gap_value, gapBar.progress)
        brightnessSystem.setOnCheckedChangeListener { _, checked ->
            brightnessBar.isEnabled = !checked
            window.attributes = window.attributes.apply {
                screenBrightness = if (checked) {
                    WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                } else {
                    (brightnessBar.progress + 5) / 100f
                }
            }
        }
        brightnessBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                brightnessValue.text = getString(R.string.brightness_value, value + 5)
                bar.contentDescription = getString(R.string.brightness) + ": " +
                    getString(R.string.brightness_value, value + 5)
                if (fromUser && !brightnessSystem.isChecked) {
                    window.attributes = window.attributes.apply {
                        screenBrightness = (value + 5) / 100f
                    }
                }
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
        gapBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                gapValue.text = getString(R.string.page_gap_value, value)
                bar.contentDescription = getString(R.string.page_gap) + ": " +
                    getString(R.string.page_gap_value, value)
                if (fromUser) strip.setGap(dp(value))
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })

        modeGroup.check(
            when (initial.mode) {
                Prefs.MODE_LTR -> R.id.modeLtr
                Prefs.MODE_VERTICAL -> R.id.modeVertical
                Prefs.MODE_WEBTOON -> R.id.modeWebtoon
                else -> R.id.modeRtl
            }
        )
        fitGroup.check(if (initial.fit == Prefs.FIT_WIDTH) R.id.fitWidth else R.id.fitScreen)
        bgGroup.check(
            when (initial.background) {
                Prefs.BG_WHITE -> R.id.bgWhite
                Prefs.BG_DARK -> R.id.bgDark
                else -> R.id.bgBlack
            }
        )
        autoNext.isChecked = initial.autoNext
        pinchZoom.isChecked = initial.pinchZoom

        AlertDialog.Builder(this)
            .setTitle(R.string.reader_settings)
            .setView(view)
            .setPositiveButton(R.string.apply) { _, _ ->
                val state = ReaderSettingsState(
                    mode = when (modeGroup.checkedRadioButtonId) {
                        R.id.modeLtr -> Prefs.MODE_LTR
                        R.id.modeVertical -> Prefs.MODE_VERTICAL
                        R.id.modeWebtoon -> Prefs.MODE_WEBTOON
                        else -> Prefs.MODE_RTL
                    },
                    fit = if (fitGroup.checkedRadioButtonId == R.id.fitWidth) {
                        Prefs.FIT_WIDTH
                    } else {
                        Prefs.FIT_SCREEN
                    },
                    background = when (bgGroup.checkedRadioButtonId) {
                        R.id.bgWhite -> Prefs.BG_WHITE
                        R.id.bgDark -> Prefs.BG_DARK
                        else -> Prefs.BG_BLACK
                    },
                    autoNext = autoNext.isChecked,
                    pinchZoom = pinchZoom.isChecked,
                    autoScrollSpeed = speedBar.progress + 30,
                    brightness = if (brightnessSystem.isChecked) {
                        -1f
                    } else {
                        (brightnessBar.progress + 5) / 100f
                    },
                    keepScreenOn = keepOn.isChecked,
                    pageGap = gapBar.progress
                )
                applyReaderSettings(state)
            }
            .setNegativeButton(R.string.cancel) { _, _ -> applyComfort() }
            .setOnCancelListener { applyComfort() }
            .show().withBlurBehind()
    }

    private fun applyReaderSettings(state: ReaderSettingsState) {
        val oldMode = readerMode
        val newMode = state.mode
        val newFit = state.fit
        val newBg = state.background

        readerMode = newMode
        fitMode = newFit
        App.prefs.readerMode = newMode
        App.prefs.fitMode = newFit
        App.prefs.readerBackground = newBg
        App.prefs.autoNextChapter = state.autoNext
        App.prefs.pinchZoom = state.pinchZoom
        App.prefs.autoScrollSpeed = state.autoScrollSpeed
        App.prefs.readerBrightness = if (state.brightness < 0f) {
            -1f
        } else {
            state.brightness.coerceIn(0.05f, 1f)
        }
        App.prefs.readerKeepAwake = state.keepScreenOn
        App.prefs.webtoonGap = state.pageGap
        strip.zoomEnabled = state.pinchZoom
        if (!state.pinchZoom) resetZoom()
        restartAutoScroll()

        val wasWebtoon = oldMode == Prefs.MODE_WEBTOON
        applyBackground()
        applyReadingChrome()

        when {
            newMode == Prefs.MODE_WEBTOON -> {
                if (!wasWebtoon && total > 0) renderStrip()
            }
            wasWebtoon -> {
                if (total > 0) showPage(currentPage)
            }
            total > 0 -> showPage(currentPage)
        }
    }

        override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (event?.isCtrlPressed == true && keyCode == KeyEvent.KEYCODE_COMMA) {
            showReaderSettings()
            return true
        }
        // Home/End jump to the first/last page.
        if (keyCode == KeyEvent.KEYCODE_MOVE_HOME || keyCode == KeyEvent.KEYCODE_MOVE_END) {
            if (total > 0) {
                val target = if (keyCode == KeyEvent.KEYCODE_MOVE_HOME) 0 else total - 1
                if (readerMode == Prefs.MODE_WEBTOON) strip.scrollToPage(target)
                else showPage(target)
            }
            return true
        }
        // Hardware-keyboard paging: space flips forward (shift+space back),
        // arrows and page keys navigate the same way volume keys do.
        val nav = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_PAGE_UP -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> 1
            KeyEvent.KEYCODE_SPACE -> if (event?.isShiftPressed == true) -1 else 1
            else -> 0
        }
        if (nav != 0) {
            if ((event?.repeatCount ?: 0) == 0) keyboardNavigate(nav)
            return true
        }
        if (!App.prefs.volumeKeys) return super.onKeyDown(keyCode, event)
        val raw = when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> -1
            KeyEvent.KEYCODE_VOLUME_DOWN -> 1
            else -> return super.onKeyDown(keyCode, event)
        }
        // Repeats are driven by our own smooth scroller so system key-repeat
        // cannot make the page jump.
        if ((event?.repeatCount ?: 0) > 0) return true
        val direction = if (App.prefs.volumeInvert) -raw else raw
        startVolumeAction(direction)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (!App.prefs.volumeKeys) return super.onKeyUp(keyCode, event)
        if (keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) {
            return super.onKeyUp(keyCode, event)
        }
        stopVolumeLoop()
        return true
    }

    /** AUTO scrolls in vertical/webtoon modes and turns pages otherwise. */
    private fun volumeUsesScroll(): Boolean = when (App.prefs.volumeAction) {
        Prefs.VOLUME_SCROLL -> true
        Prefs.VOLUME_PAGES -> false
        else -> readerMode == Prefs.MODE_WEBTOON || readerMode == Prefs.MODE_VERTICAL ||
            fitMode == Prefs.FIT_WIDTH
    }

    /** Keyboard navigation mirrors the volume-key behavior: page or scroll. */
    private fun keyboardNavigate(direction: Int) {
        stopAutoScroll()
        if (volumeUsesScroll()) {
            val step = (resources.displayMetrics.heightPixels / 5).coerceAtLeast(1)
            scrollByPixels(direction * step)
        } else {
            turnPage(direction)
        }
    }

    private fun startVolumeAction(direction: Int) {
        stopVolumeLoop()
        stopAutoScroll()
        volumeMoved = false
        if (volumeUsesScroll()) {
            val step = volumeScrollStep()
            scrollByPixels(direction * step)
            volumeMoved = true
            if (!App.prefs.volumeHoldScroll) return
            val runnable = object : Runnable {
                override fun run() {
                    scrollByPixels(direction * step)
                    volumeHandler.postDelayed(this, 16)
                }
            }
            volumeRunnable = runnable
            volumeHandler.postDelayed(runnable, 16)
        } else {
            turnPage(direction)
            volumeMoved = true
            if (!App.prefs.volumeHoldScroll) return
            val runnable = object : Runnable {
                override fun run() {
                    turnPage(direction)
                    volumeHandler.postDelayed(this, 340)
                }
            }
            volumeRunnable = runnable
            volumeHandler.postDelayed(runnable, 340)
        }
    }

    private fun volumeScrollStep(): Int {
        val density = resources.displayMetrics.density
        val dpPerFrame = when (App.prefs.volumeSpeed) {
            Prefs.VOLUME_SLOW -> 1.6f
            Prefs.VOLUME_FAST -> 6f
            else -> 3.2f
        }
        return (dpPerFrame * density).toInt().coerceAtLeast(1)
    }

    private fun scrollByPixels(dy: Int) {
        if (readerMode == Prefs.MODE_WEBTOON) {
            strip.scrollByPixels(dy)
        } else {
            scroll.scrollBy(0, dy)
        }
    }

    private fun stopVolumeLoop() {
        volumeRunnable?.let { volumeHandler.removeCallbacks(it) }
        volumeRunnable = null
        volumeMoved = false
    }

    override fun onPause() {
        super.onPause()
        App.library.flushHistory()
        stopVolumeLoop()
        stopAutoScroll()
    }

    override fun onDestroy() {
        super.onDestroy()
        // Drop in-flight page decodes/loads so they cannot touch a dead view
        // or leave a locally decoded bitmap unrecycled after teardown.
        pageGeneration++
        strip.cancelPendingWork()
        strip.listener = null
        stopVolumeLoop()
        stopAutoScroll()
        runCatching {
            pagedOwnedLocal?.let { owned ->
                val shown = (pageView.drawable as? BitmapDrawable)?.bitmap === owned
                if (!shown && !owned.isRecycled) owned.recycle()
            }
            pagedOwnedLocal = null
        }
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    companion object {
        const val EXTRA_SOURCE_ID = "source_id"
        const val EXTRA_MANGA_URL = "manga_url"
        const val EXTRA_MANGA_TITLE = "manga_title"
        const val EXTRA_COVER = "manga_cover"
        const val EXTRA_CHAPTER_ID = "chapter_id"
        const val EXTRA_CHAPTER_URL = "chapter_url"
        const val EXTRA_CHAPTER_TITLE = "chapter_title"
        const val EXTRA_DOWNLOADED_ONLY = "downloaded_only"
        const val EXTRA_START_PAGE = "start_page"
    }
}
