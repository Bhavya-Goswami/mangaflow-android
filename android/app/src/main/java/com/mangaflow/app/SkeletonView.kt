package com.mangaflow.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator

/**
 * Soft placeholder that matches the list/grid the user is waiting for, so
 * loading never blocks the screen with a spinner. Pulse animation is skipped
 * when motion is reduced.
 */
class SkeletonView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /** Draw three-column cover cards instead of list rows. */
    var cardMode = false
        set(value) {
            field = value
            invalidate()
        }

    /** Draw a Details-page placeholder (hero, actions, About, chapter rows). */
    var detailsMode = false
        set(value) {
            field = value
            invalidate()
        }

    /** Draw the Details placeholder split across tablet panes (header left, chapters right). */
    var twoPaneMode = false
        set(value) {
            field = value
            invalidate()
        }

    /** Grid columns for card mode; mirrors the real browse column count. */
    var columns = 3
        set(value) {
            field = value
            invalidate()
        }

    /** Minimum on-screen time before [stop] hides, to avoid skeleton flash. */
    var minDisplayMs = 0L

    private var shownAt = 0L
    private val stopRunnable = Runnable { stopNow() }

    private val block = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.surface_high)
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.surface_raised)
    }
    private val rect = RectF()
    private var pulse = 0.55f
    private var animator: ValueAnimator? = null

    fun play() {
        animator?.cancel()
        animator = null
        removeCallbacks(stopRunnable)
        shownAt = SystemClock.uptimeMillis()
        visibility = VISIBLE
        if (!MOTION_ENABLED) {
            clearBlur()
            pulse = 0.55f
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(0.45f, 0.75f).apply {
            duration = 1150
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                pulse = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stop() {
        val waitMs = minDisplayMs - (SystemClock.uptimeMillis() - shownAt)
        if (minDisplayMs > 0 && shownAt > 0 && waitMs > 0) {
            removeCallbacks(stopRunnable)
            postDelayed(stopRunnable, waitMs)
            return
        }
        stopNow()
    }

    private fun stopNow() {
        animator?.cancel()
        animator = null
        clearBlur()
        visibility = GONE
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == GONE) {
            animator?.cancel()
            animator = null
            clearBlur()
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(stopRunnable)
        animator?.cancel()
        animator = null
        clearBlur()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width - paddingLeft - paddingRight
        if (w <= 0 || height <= 0) return
        val alpha = (pulse * 255).toInt()
        block.alpha = alpha
        line.alpha = (alpha * 0.85f).toInt()
        when {
            cardMode -> drawCards(canvas, w.toFloat())
            twoPaneMode -> drawDetailsTwoPane(canvas, w.toFloat())
            detailsMode -> drawDetails(canvas, w.toFloat())
            else -> drawRows(canvas, w.toFloat())
        }
    }

    private fun drawCards(canvas: Canvas, width: Float) {
        val d = resources.displayMetrics.density
        val gap = 12f * d
        val cols = columns.coerceIn(1, 6)
        val cardWidth = (width - gap * (cols - 1)) / cols
        val cardHeight = cardWidth * 1.45f
        val left = paddingLeft.toFloat()
        var top = paddingTop.toFloat()
        while (top < height - paddingBottom) {
            for (column in 0 until cols) {
                val x = left + column * (cardWidth + gap)
                if (x + cardWidth > left + width) break
                rect.set(x, top, x + cardWidth, top + cardHeight)
                canvas.drawRoundRect(rect, 16f * d, 16f * d, block)
            }
            top += cardHeight + gap
        }
    }

    private fun drawRows(canvas: Canvas, width: Float) {
        val d = resources.displayMetrics.density
        val left = paddingLeft.toFloat()
        val cover = 52f * d
        val coverHeight = 72f * d
        val gap = 14f * d
        var top = paddingTop.toFloat()
        while (top + coverHeight < height - paddingBottom) {
            rect.set(left, top, left + cover, top + coverHeight)
            canvas.drawRoundRect(rect, 12f * d, 12f * d, block)

            val textLeft = left + cover + 14f * d
            val textWidth = (left + width - textLeft).coerceAtLeast(0f)
            roundedBar(canvas, textLeft, top + 6f * d, textLeft + textWidth * 0.62f, 14f * d, 6f * d)
            roundedBar(canvas, textLeft, top + 28f * d, textLeft + textWidth * 0.42f, 11f * d, 5f * d)
            roundedBar(canvas, textLeft, top + 48f * d, textLeft + textWidth * 0.30f, 9f * d, 4.5f * d)
            top += coverHeight + gap
        }
    }

    /** Mirrors view_details_header: cover + meta, action pills, About card, chapters. */
    private fun drawDetails(canvas: Canvas, width: Float) {
        val d = resources.displayMetrics.density
        val left = paddingLeft.toFloat()
        val right = left + width
        val headingTop = drawDetailsHeader(canvas, left, width, right, 70f * d)
        drawTextRows(canvas, width, headingTop + 48f * d, left)
    }

    /**
     * Tablet two-pane: header confined to the 400dp left pane, chapter text
     * rows in the right pane from its 16dp inset (x = 400dp + 16dp).
     */
    private fun drawDetailsTwoPane(canvas: Canvas, width: Float) {
        val d = resources.displayMetrics.density
        val left = paddingLeft.toFloat()
        val right = left + width
        val divider = 400f * d
        val paneRight = divider - 16f * d
        drawDetailsHeader(canvas, left, paneRight - left, paneRight, 70f * d)
        drawTextRows(canvas, (right - divider).coerceAtLeast(0f), 70f * d, divider)
    }

    /** Cover/meta, action pills, About card and chapter heading; returns the heading top. */
    private fun drawDetailsHeader(
        canvas: Canvas,
        left: Float,
        width: Float,
        right: Float,
        startTop: Float
    ): Float {
        val d = resources.displayMetrics.density
        var top = startTop

        val coverW = 124f * d
        val coverH = 184f * d
        rect.set(left, top, left + coverW, top + coverH)
        canvas.drawRoundRect(rect, 14f * d, 14f * d, block)

        val metaLeft = left + coverW + 16f * d
        val metaWidth = (right - metaLeft).coerceAtLeast(0f)
        roundedBar(canvas, metaLeft, top + 36f * d, metaLeft + metaWidth * 0.88f, 16f * d, 8f * d)
        roundedBar(canvas, metaLeft, top + 60f * d, metaLeft + metaWidth * 0.62f, 16f * d, 8f * d)
        roundedBar(canvas, metaLeft, top + 92f * d, metaLeft + metaWidth * 0.50f, 11f * d, 5f * d)
        roundedBar(canvas, metaLeft, top + 118f * d, metaLeft + metaWidth * 0.34f, 11f * d, 5f * d)
        rect.set(right - 38f * d, top + 112f * d, right, top + 136f * d)
        canvas.drawRoundRect(rect, 12f * d, 12f * d, line)

        top += coverH + 16f * d
        val pillH = 46f * d
        val pillGap = 8f * d
        val pillW = (width - pillGap * 2) / 3f
        for (i in 0 until 3) {
            val x = left + i * (pillW + pillGap)
            rect.set(x, top, x + pillW, top + pillH)
            canvas.drawRoundRect(rect, 23f * d, 23f * d, block)
        }

        top += pillH + 16f * d
        val cardH = 118f * d
        rect.set(left, top, right, top + cardH)
        canvas.drawRoundRect(rect, 18f * d, 18f * d, line)
        val innerLeft = left + 16f * d
        val innerWidth = (width - 32f * d).coerceAtLeast(0f)
        roundedBar(canvas, innerLeft, top + 18f * d, innerLeft + innerWidth * 0.30f, 10f * d, 5f * d, block)
        roundedBar(canvas, innerLeft, top + 48f * d, innerLeft + innerWidth * 0.86f, 9f * d, 4.5f * d, block)
        roundedBar(canvas, innerLeft, top + 66f * d, innerLeft + innerWidth * 0.72f, 9f * d, 4.5f * d, block)
        roundedBar(canvas, innerLeft, top + 84f * d, innerLeft + innerWidth * 0.54f, 9f * d, 4.5f * d, block)

        top += cardH + 24f * d
        roundedBar(canvas, left, top, left + width * 0.36f, 16f * d, 8f * d)
        rect.set(right - 40f * d, top - 11f * d, right, top + 29f * d)
        canvas.drawRoundRect(rect, 12f * d, 12f * d, block)

        return top
    }

    /** Chapter rows are text-only (dot + title + meta), matching item_chapter. */
    private fun drawTextRows(canvas: Canvas, width: Float, startTop: Float, left: Float) {
        val d = resources.displayMetrics.density
        val textLeft = left + 16f * d
        val textWidth = (left + width - textLeft).coerceAtLeast(0f)
        var top = startTop
        while (top + 64f * d < height - paddingBottom) {
            rect.set(left + 2f * d, top + 24f * d, left + 8f * d, top + 30f * d)
            canvas.drawOval(rect, line)
            roundedBar(canvas, textLeft, top + 20f * d, textLeft + textWidth * 0.66f, 14f * d, 6f * d)
            roundedBar(canvas, textLeft, top + 42f * d, textLeft + textWidth * 0.38f, 9f * d, 4.5f * d)
            top += 66f * d
        }
    }

    private fun roundedBar(canvas: Canvas, l: Float, t: Float, r: Float, h: Float, radius: Float, paint: Paint = line) {
        if (r <= l) return
        rect.set(l, t, r, t + h)
        canvas.drawRoundRect(rect, radius, radius, paint)
    }
}
