package com.mangaflow.app

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/**
 * Dot-grid "paper" behind the lite empty states (reference: telemetry panels
 * printed on graph paper). Drawn instead of shipped as a tiling PNG so it stays
 * crisp at every density and costs one small Paint.
 *
 * [stepPx] is a pixel pitch — build it through [gridPaper] so the grid stays
 * 8dp on any screen.
 */
class GridPaperDrawable(
    private val dotColor: Int = 0xFF1F1F1F.toInt(),
    private val stepPx: Float = 24f
) : Drawable() {

    private val paint = Paint().apply {
        color = dotColor
        isAntiAlias = true
        style = Paint.Style.FILL
    }

    override fun draw(canvas: Canvas) {
        val step = stepPx.coerceAtLeast(4f)
        val radius = step * 0.05f
        var y = bounds.top + step
        while (y < bounds.bottom) {
            var x = bounds.left + step
            while (x < bounds.right) {
                canvas.drawCircle(x, y, radius, paint)
                x += step
            }
            y += step
        }
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Suppress("DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** Dot grid at an 8dp pitch in the lite hairline colour. */
fun gridPaper(context: android.content.Context): GridPaperDrawable {
    val density = context.resources.displayMetrics.density
    return GridPaperDrawable(dotColor = Color.parseColor("#1F1F1F"), stepPx = 8f * density)
}
