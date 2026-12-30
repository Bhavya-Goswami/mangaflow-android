package com.mangaflow.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.widget.ImageView
import kotlin.math.max

/**
 * Page image that can either fit the whole screen or fit the screen width
 * (tall pages then scroll inside the reader's ScrollView).
 */
class PageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ImageView(context, attrs) {

    var fitWidth: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                scaleType = if (value) ScaleType.FIT_XY else ScaleType.FIT_CENTER
                resetZoom()
                requestLayout()
                invalidate()
            }
        }

    /**
     * Strip-mode only: draw a retry affordance while this page has no bitmap
     * because its load failed. The strip makes the view clickable in that
     * state only; paged mode never sets this.
     */
    var showFailureRetry: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val retryTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val retryBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val retryRect = RectF()

    /** Current pinch scale; 1 means unzoomed. */
    var zoom: Float = 1f
        private set

    val isZoomed: Boolean get() = zoom > 1.01f

    var maxZoom: Float = 3f

    fun resetZoom() {
        zoom = 1f
        scaleX = 1f
        scaleY = 1f
        translationX = 0f
        translationY = 0f
    }

    /**
     * Scales around a focal point in view coordinates, keeping the content
     * under the fingers in place.
     */
    fun pinchBy(factor: Float, focusX: Float, focusY: Float) {
        val old = zoom
        val next = (old * factor).coerceIn(1f, maxZoom)
        if (next == old) return
        if (next <= 1.001f) {
            resetZoom()
            return
        }
        val cx = width / 2f
        val cy = height / 2f
        val fx = focusX - cx
        val fy = focusY - cy
        val ratio = next / old
        translationX = fx - (fx - translationX) * ratio
        translationY = fy - (fy - translationY) * ratio
        zoom = next
        scaleX = next
        scaleY = next
        clampTranslation()
    }

    fun toggleZoom(focusX: Float, focusY: Float) {
        if (isZoomed) {
            resetZoom()
        } else {
            pinchBy(2f, focusX, focusY)
        }
    }

    fun panBy(dx: Float, dy: Float) {
        if (!isZoomed) return
        translationX += dx
        translationY += dy
        clampTranslation()
    }

    private fun clampTranslation() {
        val maxX = (width * (zoom - 1f)) / 2f
        val maxY = (height * (zoom - 1f)) / 2f
        translationX = translationX.coerceIn(-maxX, maxX)
        translationY = translationY.coerceIn(-maxY, maxY)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val drawable = drawable
        if (drawable == null || drawable.intrinsicWidth <= 0 || drawable.intrinsicHeight <= 0) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }

        if (fitWidth) {
            val height = (width.toFloat() * drawable.intrinsicHeight / drawable.intrinsicWidth).toInt()
            setMeasuredDimension(width, max(height, 1))
            return
        }

        var availHeight = MeasureSpec.getSize(heightMeasureSpec)
        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED || availHeight == 0) {
            availHeight = resources.displayMetrics.heightPixels
        }
        // Fit-screen mode: take the full viewport; ImageView's FIT_CENTER keeps
        // the aspect ratio and letterboxes as needed.
        setMeasuredDimension(width, max(availHeight, 1))
    }

    fun apply(bitmap: Bitmap) {
        showFailureRetry = false
        scaleType = if (fitWidth) ScaleType.FIT_XY else ScaleType.FIT_CENTER
        setImageBitmap(bitmap)
        requestLayout()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!showFailureRetry || drawable != null || width <= 0 || height <= 0) return
        // Dark pill behind the label so it stays readable on black and white
        // reader backgrounds alike.
        val label = context.getString(R.string.retry)
        val density = resources.displayMetrics.density
        val textPaint = retryTextPaint.apply {
            textSize = 15f * resources.displayMetrics.scaledDensity
            color = context.getColor(R.color.text)
        }
        val textWidth = textPaint.measureText(label)
        val fontMetrics = textPaint.fontMetrics
        val textHeight = fontMetrics.descent - fontMetrics.ascent
        val padX = 20f * density
        val padY = 10f * density
        val cx = width / 2f
        val cy = height / 2f
        val halfW = textWidth / 2f + padX
        val halfH = textHeight / 2f + padY
        retryRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
        retryBgPaint.color = context.getColor(R.color.surface)
        retryBgPaint.alpha = 210
        val radius = halfH
        canvas.drawRoundRect(retryRect, radius, radius, retryBgPaint)
        val baseline = cy - (fontMetrics.ascent + fontMetrics.descent) / 2f
        canvas.drawText(label, cx, baseline, textPaint)
    }

    override fun onDetachedFromWindow() {
        // The fade-in ViewPropertyAnimator must not outlive the view.
        animate().cancel()
        clearBlur()
        alpha = 1f
        super.onDetachedFromWindow()
    }
}
