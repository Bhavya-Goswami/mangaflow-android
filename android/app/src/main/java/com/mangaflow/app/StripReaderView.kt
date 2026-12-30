package com.mangaflow.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs

/**
 * Continuous vertical "webtoon" reader: every page is a fit-width ImageView
 * stacked in a scroll container, loaded lazily around the viewport and
 * recycled when far away. This is the long-strip mode manhwa needs.
 *
 * Pinch-to-zoom scales the whole strip. The strip is wrapped in a box whose
 * height grows with the scale so vertical scrolling still reaches the end.
 */
class StripReaderView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    interface Listener {
        fun onPageChanged(index: Int)
    }

    private companion object {
        // Cumulative estimated decoded bytes allowed for the whole strip
        // window. The first neighbour on each side gets a larger allowance
        // so normal pages still preload smoothly, while very tall pages
        // (tens of MB each) quickly stop admitting more neighbours.
        const val WINDOW_BUDGET_BYTES = 64L * 1024 * 1024
        const val WINDOW_FIRST_NEIGHBOR_BUDGET_BYTES = 96L * 1024 * 1024
    }

    private val scroll = ScrollView(context)
    private val zoomBox = FrameLayout(context)
    private val column = LinearLayout(context)
    private val views = ArrayList<PageView>()
    private val loaded = HashSet<Int>()
    private val loading = HashSet<Int>()

    /** Caps concurrent strip decodes so several tall pages cannot allocate
     *  at once before the UI thread re-budgets the window. */
    private val decodeGate = java.util.concurrent.Semaphore(2)

    /** Source pixel dims per unloaded local page (bounds-pass cache). */
    private val boundsDims = HashMap<Int, IntArray>()
    private val failed = HashSet<Int>()
    private val footer = TextView(context)

    /**
     * Bitmaps this strip decoded itself from local files, by page index.
     * Ownership is explicit: [ImageLoader.decodePage] never puts local
     * bitmaps in the shared cache, so only these instances may be recycled
     * here. Remote bitmaps come from that shared cache and are never tracked
     * (and never recycled) by the strip.
     */
    private val ownedLocalBitmaps = HashMap<Int, Bitmap>()

    /** Last decoded pixel height per page (0 = unknown), for window sizing. */
    private var decodedHeights = IntArray(0)
    private var decodedWidths = IntArray(0)

    private var total = 0
    private var current = 0
    private var lastNotified = -1
    private var pageSource: ((Int) -> PageSource?)? = null

    @Volatile
    private var generation = 0
    private var windowStart = 0
    private var windowEnd = -1

    private var scrollPassScheduled = false
    private val scrollPassRunnable = Runnable {
        scrollPassScheduled = false
        handleScroll()
    }

    var listener: Listener? = null

    /** Called when the user drags to scroll, so the reader can pause auto-scroll. */
    var onUserScroll: (() -> Unit)? = null

    private var downY = 0f
    private var userScrolled = false
    private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop

    var zoomEnabled = true

    private var pageGap = 0

    /** Live spacing between strip pages, in pixels. */
    fun setGap(px: Int) {
        if (pageGap == px) return
        pageGap = px
        // Mutate the existing LayoutParams in place: reassigning them per
        // child would schedule a layout pass per page. One at the end serves
        // the whole column.
        for (v in views) {
            val lp = v.layoutParams as? LinearLayout.LayoutParams ?: continue
            lp.bottomMargin = px
        }
        column.requestLayout()
    }

    private var zoom = 1f
    private var panX = 0f
    private var pinchActive = false
    private var anchorContentY = 0f
    private var anchorViewportY = 0f
    private var lastPanX = 0f
    private var lastPanY = 0f

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                if (!zoomEnabled) return false
                pinchActive = true
                onUserScroll?.invoke()
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                applyScale(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                pinchActive = false
                // Layout was deferred for the whole gesture (see
                // updateZoomBoxHeight); apply the final box height now,
                // before the anchored scroll below is clamped to the range.
                updateZoomBoxHeight()
                scroll.post {
                    scroll.scrollTo(
                        0,
                        (anchorContentY * zoom - anchorViewportY).toInt().coerceAtLeast(0)
                    )
                }
            }
        }
    )

    private val tapDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!zoomEnabled) return false
                if (isZoomed) {
                    resetZoom()
                } else {
                    applyScale(2f, e.x, e.y)
                }
                return true
            }
        }
    )

    init {
        scroll.isFillViewport = false
        scroll.overScrollMode = OVER_SCROLL_NEVER
        scroll.setBackgroundColor(Color.TRANSPARENT)
        column.orientation = LinearLayout.VERTICAL
        column.setBackgroundColor(Color.TRANSPARENT)
        column.pivotX = 0f
        column.pivotY = 0f
        zoomBox.clipChildren = false
        zoomBox.addView(
            column,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        scroll.addView(
            zoomBox,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        column.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (zoom > 1.01f) updateZoomBoxHeight()
        }
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> scheduleHandleScroll() }
    }

    fun setPages(
        count: Int,
        startIndex: Int,
        footerText: String,
        source: (Int) -> PageSource?,
        onFooterClick: (() -> Unit)?
    ) {
        generation++
        resetZoom()
        // Detach every old page first, then recycle only the bitmaps this
        // strip itself decoded from local files. Remote bitmaps belong to
        // ImageLoader's shared cache and are left alone.
        for (page in views) {
            page.animate().cancel()
            page.alpha = 1f
            page.showFailureRetry = false
            page.isClickable = false
            page.setImageDrawable(null)
        }
        val previousOwned = HashSet<Bitmap>(ownedLocalBitmaps.values)
        ownedLocalBitmaps.clear()
        for (bitmap in previousOwned) {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
        column.removeAllViews()
        views.clear()
        loaded.clear()
        loading.clear()
        failed.clear()
        windowStart = 0
        windowEnd = -1

        total = count
        decodedHeights = IntArray(count)
        decodedWidths = IntArray(count)
        boundsDims.clear()
        lastNotified = -1
        pageSource = source
        current = startIndex.coerceIn(0, maxOf(count - 1, 0))

        val width = resources.displayMetrics.widthPixels
        val estimate = (width * 1.5f).toInt().coerceAtLeast(1)

        for (i in 0 until count) {
            val page = PageView(context).apply {
                fitWidth = true
                scaleType = ImageView.ScaleType.FIT_XY
                setBackgroundColor(Color.TRANSPARENT)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    estimate
                ).apply { bottomMargin = pageGap }
            }
            // Only acts while the page is marked failed (see loadPage);
            // the view is made clickable in that state only, so taps on
            // normal pages still reach the strip gesture handling.
            page.setOnClickListener { retryPage(i) }
            // setOnClickListener flips clickable on; turn it back off until
            // this page actually fails (loadPage re-enables it then).
            page.isClickable = false
            views.add(page)
            column.addView(page)
        }

        footer.apply {
            text = footerText
            gravity = Gravity.CENTER
            setTextColor(context.getColor(R.color.text))
            textSize = 15f
            setBackgroundColor(context.getColor(R.color.surface))
            setPadding(0, context.dp(28), 0, context.dp(28))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                context.dp(120)
            )
            isClickable = true
            setOnClickListener { onFooterClick?.invoke() }
        }
        column.addView(footer)

        post {
            scroll.scrollTo(0, 0)
            scrollToPage(current)
        }
    }

    fun scrollToPage(index: Int) {
        if (total <= 0) return
        val target = index.coerceIn(0, total - 1)
        current = target
        val view = views.getOrNull(target) ?: return
        post {
            scroll.scrollTo(0, (view.top * zoom).toInt())
            scheduleHandleScroll()
        }
    }

    fun currentPage(): Int = current

    /** Scrolls the strip by a pixel amount; used by volume-button scrolling. */
    fun scrollByPixels(dy: Int) {
        scroll.scrollBy(0, dy)
    }

    fun scrollPosition(): Int = scroll.scrollY

    fun viewportHeight(): Int = scroll.height.coerceAtLeast(1)

    val isZoomed: Boolean get() = zoom > 1.01f

    fun resetZoom() {
        val oldZoom = zoom
        // Anchor at the viewport centre so unzooming does not jump deep
        // into (or past the end of) the chapter.
        val anchorY = if (oldZoom > 1.01f) {
            (scroll.scrollY + scroll.height / 2f) / oldZoom
        } else {
            0f
        }
        val viewportAnchor = scroll.height / 2f
        zoom = 1f
        panX = 0f
        column.scaleX = 1f
        column.scaleY = 1f
        column.translationX = 0f
        val lp = zoomBox.layoutParams
        if (lp != null && lp.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            zoomBox.layoutParams = lp
        }
        if (oldZoom > 1.01f) {
            post {
                scroll.scrollTo(0, (anchorY - viewportAnchor).toInt().coerceAtLeast(0))
            }
        }
    }

    fun toggleZoom(x: Float, y: Float): Boolean {
        if (!zoomEnabled) return false
        if (isZoomed) resetZoom() else applyScale(2f, x, y)
        return true
    }

    /** Route taps/flings and pinch gestures on the strip to the reader. */
    fun setGestureDetector(detector: GestureDetector) {
        scroll.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            tapDetector.onTouchEvent(event)
            detector.onTouchEvent(event)

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastPanX = event.x
                    lastPanY = event.y
                    downY = event.y
                    userScrolled = false
                }
                MotionEvent.ACTION_POINTER_DOWN -> pinchActive = true
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - lastPanX
                    val dy = event.y - lastPanY
                    if (isZoomed && !pinchActive && event.pointerCount == 1 && abs(dx) > abs(dy)) {
                        panBy(dx)
                    }
                    if (!userScrolled && !pinchActive && event.pointerCount == 1 &&
                        abs(event.y - downY) > touchSlop
                    ) {
                        userScrolled = true
                        onUserScroll?.invoke()
                    }
                    lastPanX = event.x
                    lastPanY = event.y
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pinchActive = false
                    // Covers a cancel path where onScaleEnd never fired.
                    updateZoomBoxHeight()
                }
            }

            // Let the ScrollView scroll normally with one finger, but consume
            // pinch gestures so it does not jump while scaling.
            pinchActive || event.pointerCount > 1
        }
    }

    private fun applyScale(target: Float, focusX: Float, focusY: Float) {
        val old = zoom
        val next = target.coerceIn(1f, 3f)
        if (abs(next - old) < 0.001f) return
        if (next <= 1.001f) {
            resetZoom()
            return
        }

        val contentY = (scroll.scrollY + focusY) / old
        val contentX = (focusX - panX) / old

        zoom = next
        column.scaleX = next
        column.scaleY = next
        updateZoomBoxHeight()

        panX = focusX - contentX * next
        clampPan()

        scroll.scrollTo(0, (contentY * next - focusY).toInt().coerceAtLeast(0))

        anchorContentY = contentY
        anchorViewportY = focusY
    }

    private fun panBy(dx: Float) {
        panX += dx
        clampPan()
    }

    private fun clampPan() {
        val available = (column.width * zoom - scroll.width).coerceAtLeast(0f)
        panX = panX.coerceIn(-available, 0f)
        column.translationX = panX
    }

    private fun updateZoomBoxHeight() {
        // During a pinch gesture only transforms move; assigning layout
        // params mid-gesture forces a full layout pass per scale event.
        // onScaleEnd re-runs this once the fingers lift.
        if (pinchActive) return
        val lp = zoomBox.layoutParams ?: return
        val target = when {
            zoom <= 1.01f -> ViewGroup.LayoutParams.WRAP_CONTENT
            else -> (column.height * zoom).toInt().coerceAtLeast(1)
        }
        if (lp.height != target) {
            lp.height = target
            zoomBox.layoutParams = lp
        }
    }

    /** Coalesces bursts of scroll events to at most one pass per frame. */
    private fun scheduleHandleScroll() {
        if (scrollPassScheduled) return
        scrollPassScheduled = true
        if (isAttachedToWindow) {
            postOnAnimation(scrollPassRunnable)
        } else {
            post(scrollPassRunnable)
        }
    }

    private fun handleScroll() {
        if (total <= 0 || views.isEmpty()) return
        val scale = if (zoom > 0f) zoom else 1f
        val top = (scroll.scrollY / scale).toInt()
        val bottom = ((scroll.scrollY + scroll.height) / scale).toInt()

        // Single pass over all pages finds the visible range.
        var first = -1
        var last = 0
        for (i in 0 until total) {
            val view = views[i]
            if (first < 0 && view.bottom >= top) first = i
            if (view.top <= bottom) last = i
        }
        if (first < 0) first = 0
        if (last < first) last = first

        // Window: visible pages always load. Neighbours (at most two per
        // side, as before) are admitted stepwise while the cumulative
        // estimated decoded bytes stay within budget, so a run of very tall
        // pages keeps far less bitmap memory than a flat +-2 window.
        val decodedWidth = targetDecodedWidth()
        val displayWidth = displayWidthPx()
        val bytesPerPixel = if (App.prefs.effectiveImageQuality() == Prefs.IMAGE_SAVER) 2 else 4
        var windowBytes = 0L
        for (i in first..last) {
            windowBytes += estimatedDecodedBytes(i, decodedWidth, displayWidth, bytesPerPixel)
        }
        var loadFirst = first
        var loadLast = last
        for (step in 1..2) {
            val limit = if (step == 1) {
                WINDOW_FIRST_NEIGHBOR_BUDGET_BYTES
            } else {
                WINDOW_BUDGET_BYTES
            }
            if (loadLast < minOf(last + 2, total - 1)) {
                val cost = estimatedDecodedBytes(
                    loadLast + 1, decodedWidth, displayWidth, bytesPerPixel
                )
                if (windowBytes + cost <= limit) {
                    windowBytes += cost
                    loadLast++
                }
            }
            if (loadFirst > maxOf(first - 2, 0)) {
                val cost = estimatedDecodedBytes(
                    loadFirst - 1, decodedWidth, displayWidth, bytesPerPixel
                )
                if (windowBytes + cost <= limit) {
                    windowBytes += cost
                    loadFirst--
                }
            }
        }
        val previousStart = windowStart
        val previousEnd = windowEnd
        windowStart = loadFirst
        windowEnd = loadLast
        for (i in loadFirst..loadLast) {
            // A page that failed earlier gets one fresh attempt when it
            // re-enters the window from outside, so transient network errors
            // recover by scrolling away and back. Failures inside the window
            // keep the explicit tap-to-retry affordance.
            if (i in failed && (i < previousStart || i > previousEnd)) {
                failed.remove(i)
                views.getOrNull(i)?.let { view ->
                    view.showFailureRetry = false
                    view.isClickable = false
                    view.contentDescription = null
                }
            }
            loadPage(i)
        }
        // Only a handful of pages are ever loaded, so sweep that small set
        // instead of scanning every page a second time. As before, failed
        // pages outside the window keep their failed state (and retry hint).
        for (i in loaded.toList()) {
            if (i < loadFirst || i > loadLast) {
                unload(i)
            }
        }

        current = first
        if (first != lastNotified) {
            lastNotified = first
            listener?.onPageChanged(first)
        }
    }

    private fun displayWidthPx(): Int {
        val width = if (column.width > 0) column.width else resources.displayMetrics.widthPixels
        return width.coerceAtLeast(1)
    }

    /** Mirrors ImageLoader's page target width; used only for estimating. */
    private fun targetDecodedWidth(): Int {
        val req = reqWidth()
        return when (App.prefs.effectiveImageQuality()) {
            Prefs.IMAGE_HIGH -> req * 2
            Prefs.IMAGE_SAVER -> minOf(req, 720)
            else -> req
        }.coerceAtLeast(1)
    }

    /** Header-only bounds for an unloaded local page, cached per chapter. */
    private fun sourceBounds(index: Int): IntArray? {
        boundsDims[index]?.let { return it }
        val local = pageSource?.invoke(index) as? PageSource.Local ?: return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(local.file.path, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        val dims = intArrayOf(opts.outWidth, opts.outHeight)
        boundsDims[index] = dims
        return dims
    }

    private fun estimatedDecodedBytes(
        index: Int,
        decodedWidth: Int,
        displayWidth: Int,
        bytesPerPixel: Int
    ): Long {
        val known = if (index in decodedHeights.indices) decodedHeights[index] else 0
        val decodedHeight = if (known > 0) {
            known.toLong()
        } else {
            val dims = sourceBounds(index)
            if (dims != null && dims[0] > 0) {
                (dims[1].toLong() * decodedWidth / dims[0]).coerceAtLeast(1L)
            } else {
                // Unknown remote page: the placeholder assumes a 1.5x-tall
                // page, so budget double to stay on the safe side.
                val layoutHeight = views.getOrNull(index)?.layoutParams?.height
                    ?.takeIf { it > 0 }
                    ?: resources.displayMetrics.heightPixels
                (layoutHeight.toLong() * decodedWidth / displayWidth)
                    .coerceAtLeast(1L) * 2L
            }
        }
        return decodedWidth.toLong() * decodedHeight * bytesPerPixel
    }

    /** Tap-to-retry for a strip page whose load failed. */
    private fun retryPage(index: Int) {
        if (!failed.remove(index)) return
        val view = views.getOrNull(index) ?: return
        view.showFailureRetry = false
        view.isClickable = false
        view.contentDescription = null
        loadPage(index)
    }

    private fun loadPage(index: Int) {
        if (loaded.contains(index) || loading.contains(index) || failed.contains(index)) return
        val source = pageSource?.invoke(index) ?: return
        loading.add(index)
        val requestedGeneration = generation
        val local = source is PageSource.Local

        App.bg {
            // Cheap gate first: a chapter switch queues loads that must
            // never start decoding at all.
            if (requestedGeneration != generation) return@bg
            // Uninterruptible: bailing out here would leave `index` stuck in
            // `loading` forever (a permanently blank page).
            decodeGate.acquireUninterruptibly()
            val bitmap: Bitmap?
            try {
                if (requestedGeneration != generation) return@bg
                bitmap = when (source) {
                    is PageSource.Local -> ImageLoader.decodePage(source.file, reqWidth())
                    is PageSource.Remote -> ImageLoader.fetchPage(source.url, source.headers, reqWidth())
                }
            } finally {
                decodeGate.release()
            }

            App.ui {
                if (requestedGeneration != generation) {
                    // Orphan from a previous chapter: it was never shown and
                    // (local path) never entered the shared cache, so a
                    // local orphan can be recycled safely. Remote orphans
                    // stay in the cache untouched.
                    if (local) recycleOrphan(bitmap)
                    return@ui
                }
                if (index < windowStart || index > windowEnd) {
                    loading.remove(index)
                    if (local) recycleOrphan(bitmap)
                    return@ui
                }
                loading.remove(index)
                if (bitmap == null) {
                    failed.add(index)
                    views.getOrNull(index)?.let { view ->
                        view.showFailureRetry = true
                        view.isClickable = true
                        view.contentDescription = context.getString(R.string.retry)
                    }
                    return@ui
                }
                val view = views.getOrNull(index)
                if (view == null) {
                    if (local) recycleOrphan(bitmap)
                    return@ui
                }
                val targetWidth = if (column.width > 0) column.width else resources.displayMetrics.widthPixels
                val height = (targetWidth.toFloat() * bitmap.height / bitmap.width)
                    .toInt()
                    .coerceAtLeast(1)
                val oldHeight = view.layoutParams.height

                // Keep the reading anchor stable when pages above finish loading.
                if (index < current && oldHeight != height) {
                    scroll.scrollBy(0, ((height - oldHeight) * zoom).toInt())
                }
                view.layoutParams.height = height
                view.fitWidth = true
                view.setImageBitmap(bitmap)
                if (!MOTION_ENABLED || bitmap.height > 4096) {
                    view.animate().cancel()
                    view.clearBlur()
                    view.alpha = 1f
                } else {
                    view.fadeIn(180)
                }
                view.requestLayout()
                if (index in decodedHeights.indices) {
                    decodedHeights[index] = bitmap.height
                    decodedWidths[index] = bitmap.width
                }
                view.showFailureRetry = false
                view.isClickable = false
                view.contentDescription = null
                if (local) {
                    // Replace any previous strip-owned bitmap for this page
                    // (not expected while loaded, but keep ownership exact).
                    val previousOwned = ownedLocalBitmaps.put(index, bitmap)
                    if (previousOwned != null && previousOwned !== bitmap) {
                        // The new bitmap is already on the view; this only
                        // recycles the old one if nothing still shows it.
                        recycleOrphan(previousOwned)
                    }
                }
                loaded.add(index)
                updateZoomBoxHeight()
            }
        }
    }

    /** Recycles a locally decoded bitmap that was never displayed. */
    private fun recycleOrphan(bitmap: Bitmap?) {
        if (bitmap == null || bitmap.isRecycled) return
        // When unsure, do not recycle: if this exact instance is somehow
        // still tracked as owned, or shown by another page, leave it alone.
        if (ownedLocalBitmaps.values.any { it === bitmap }) return
        val shownElsewhere = views.any { view ->
            (view.drawable as? BitmapDrawable)?.bitmap === bitmap
        }
        if (!shownElsewhere) bitmap.recycle()
    }

    private fun unload(index: Int) {
        val view = views.getOrNull(index) ?: return
        // Cancel a running fade-in so its animator cannot outlive the page
        // (fadeIn lives in Motion.kt; this only stops the animation here).
        view.animate().cancel()
        view.alpha = 1f
        view.showFailureRetry = false
        view.isClickable = false
        view.contentDescription = null
        val owned = ownedLocalBitmaps.remove(index)
        view.setImageDrawable(null)
        loaded.remove(index)
        failed.remove(index)
        if (owned != null && !owned.isRecycled) {
            // Conservative: never recycle an instance another page still
            // displays, or one still tracked under a different index.
            val shownElsewhere = views.any { other ->
                other !== view &&
                    (other.drawable as? BitmapDrawable)?.bitmap === owned
            }
            val trackedElsewhere = ownedLocalBitmaps.values.any { it === owned }
            if (!shownElsewhere && !trackedElsewhere) owned.recycle()
        }
    }

    private fun reqWidth(): Int {
        val width = if (column.width > 0) column.width else resources.displayMetrics.widthPixels
        return maxOf(width, 720)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (oldw <= 0 || w == oldw || views.isEmpty()) return
        // Rotation/resize: loaded page heights are frozen px from decode
        // time. Rescale them from the stored pixel dims so pages keep
        // their aspect at the new width, and reset placeholders.
        for (i in views.indices) {
            val view = views[i]
            val lp = view.layoutParams as? LinearLayout.LayoutParams ?: continue
            val newHeight = if (i in loaded && i in decodedWidths.indices &&
                decodedWidths[i] > 0
            ) {
                (w.toLong() * decodedHeights[i] / decodedWidths[i]).toInt().coerceAtLeast(1)
            } else if (i !in loaded) {
                (w * 1.5f).toInt().coerceAtLeast(1)
            } else {
                lp.height
            }
            if (newHeight > 0 && newHeight != lp.height) {
                lp.height = newHeight
                view.layoutParams = lp
            }
        }
        updateZoomBoxHeight()
        post { scrollToPage(current) }
    }

    /** Drops in-flight page decodes after the reader is torn down. */
    fun cancelPendingWork() {
        generation++
        loading.clear()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(scrollPassRunnable)
        scrollPassScheduled = false
        // In-flight loads from this window must not touch detached views or
        // keep locally decoded bitmaps alive after the activity is gone.
        cancelPendingWork()
        for (page in views) {
            page.animate().cancel()
            page.alpha = 1f
        }
        super.onDetachedFromWindow()
    }

    fun setBackgroundForReading(color: Int) {
        setBackgroundColor(color)
        scroll.setBackgroundColor(color)
        column.setBackgroundColor(color)
    }
}
