package com.mangaflow.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import java.text.DateFormatSymbols
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private fun lerpColor(a: Int, b: Int, t: Float): Int {
    val inv = 1f - t
    return (0xFF shl 24) or
        (((a shr 16 and 0xFF) * inv + (b shr 16 and 0xFF) * t).toInt() shl 16) or
        (((a shr 8 and 0xFF) * inv + (b shr 8 and 0xFF) * t).toInt() shl 8) or
        ((a and 0xFF) * inv + (b and 0xFF) * t).toInt()
}

/** GitHub-style yearly reading heatmap, cool→hot intensity in the app palette. */
class ReadingHeatmapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onDayTap: ((label: String, pages: Int) -> Unit)? = null

    private val weeks = 53
    private val cell = context.dp(13).toFloat()
    private val gap = context.dp(3).toFloat()
    private val pitch = cell + gap
    private val gutter = context.dp(26).toFloat()
    private val labelH = context.dp(16).toFloat()
    private val radius = context.dp(3).toFloat()

    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(1).toFloat() * 1.5f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.faint)
        textSize = context.dp(9).toFloat()
    }
    private val box = RectF()

    private class Day(val millis: Long, val key: String, val pages: Int, val future: Boolean)

    private val days = ArrayList<Day>(weeks * 7)
    private var levels = IntArray(5)
    private var thresholds = IntArray(3)
    private var selected = -1
    private var todayIndex = -1
    private var sweep = 1f
    private var animator: ValueAnimator? = null

    init {
        computeLevels()
    }

    private fun computeLevels() {
        val base = context.getColor(R.color.surface_high)
        val cool = context.attrColor(R.attr.secondary)
        val mid = context.attrColor(R.attr.primary)
        val hot = context.attrColor(R.attr.tertiary)
        levels = intArrayOf(base, lerpColor(base, cool, 0.45f), cool, mid, hot)
    }

    fun levelColors(): IntArray = levels.copyOf()

    fun setData(log: Map<String, Int>) {
        days.clear()
        selected = -1
        todayIndex = -1
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val todayKey = fmt.format(cal.time)
        cal.add(Calendar.DAY_OF_YEAR, -(cal.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY))
        cal.add(Calendar.WEEK_OF_YEAR, -(weeks - 1))
        for (i in 0 until weeks * 7) {
            val key = fmt.format(cal.time)
            val future = key > todayKey
            days.add(Day(cal.timeInMillis, key, log[key] ?: 0, future))
            if (key == todayKey) todayIndex = i
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        val nonzero = days.map { it.pages }.filter { it > 0 }.sorted()
        thresholds = if (nonzero.isEmpty()) {
            IntArray(3)
        } else {
            intArrayOf(
                nonzero[(nonzero.size - 1) / 4],
                nonzero[(nonzero.size - 1) / 2],
                nonzero[(nonzero.size * 3 - 1) / 4]
            )
        }
        startSweep()
        requestLayout()
        invalidate()
    }

    private fun startSweep() {
        animator?.cancel()
        if (!MOTION_ENABLED) {
            sweep = 1f
            return
        }
        sweep = 0f
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 700
            interpolator = DECELERATE
            addUpdateListener {
                sweep = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun levelFor(pages: Int): Int = when {
        pages <= 0 -> 0
        pages <= thresholds[0] -> 1
        pages <= thresholds[1] -> 2
        pages <= thresholds[2] -> 3
        else -> 4
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            (gutter + weeks * pitch).toInt(),
            (labelH + 7 * pitch + context.dp(2)).toInt()
        )
    }

    override fun onDraw(canvas: Canvas) {
        if (days.isEmpty()) return
        val cal = Calendar.getInstance()
        val months = DateFormatSymbols.getInstance().shortMonths
        var lastMonth = -1
        var lastLabelX = -1000f
        for (w in 0 until weeks) {
            cal.timeInMillis = days[w * 7].millis
            val month = cal.get(Calendar.MONTH)
            val x = gutter + w * pitch
            if (month != lastMonth && x - lastLabelX >= context.dp(24)) {
                canvas.drawText(months[month], x, labelH - context.dp(5), textPaint)
                lastMonth = month
                lastLabelX = x
            }
        }
        val weekdays = DateFormatSymbols.getInstance().shortWeekdays
        for (row in intArrayOf(1, 3, 5)) {
            val names = intArrayOf(Calendar.SUNDAY, Calendar.MONDAY, Calendar.TUESDAY,
                Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY)
            canvas.drawText(
                weekdays[names[row]],
                0f,
                labelH + row * pitch + cell - context.dp(3),
                textPaint
            )
        }
        for (i in days.indices) {
            val day = days[i]
            if (day.future) continue
            val w = i / 7
            val d = i % 7
            val colAlpha = (sweep * weeks - w).coerceIn(0f, 1f)
            if (colAlpha <= 0f) continue
            cellPaint.color = levels[levelFor(day.pages)]
            cellPaint.alpha = (255 * colAlpha).toInt()
            box.set(
                gutter + w * pitch,
                labelH + d * pitch,
                gutter + w * pitch + cell,
                labelH + d * pitch + cell
            )
            canvas.drawRoundRect(box, radius, radius, cellPaint)
            if (i == todayIndex || i == selected) {
                ringPaint.color = if (i == selected) {
                    context.getColor(R.color.text)
                } else {
                    context.attrColor(R.attr.accent)
                }
                box.inset(-context.dp(1).toFloat(), -context.dp(1).toFloat())
                canvas.drawRoundRect(box, radius, radius, ringPaint)
                box.inset(context.dp(1).toFloat(), context.dp(1).toFloat())
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_UP || days.isEmpty()) return true
        val w = ((event.x - gutter) / pitch).toInt()
        val d = ((event.y - labelH) / pitch).toInt()
        if (w !in 0 until weeks || d !in 0..6) return true
        val index = w * 7 + d
        val day = days[index]
        if (day.future) return true
        selected = index
        invalidate()
        val label = SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(day.millis))
        onDayTap?.invoke(label, day.pages)
        performClick()
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }
}

/** Pages-per-day bars for the last two weeks, gradient fills and a goal line. */
class ReadingBarsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onDayTap: ((label: String, pages: Int) -> Unit)? = null

    private val count = 14
    private val values = IntArray(count)
    private val millis = LongArray(count)
    private var goal = 20
    private var selected = count - 1
    private var growth = 1f
    private var animator: ValueAnimator? = null

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.surface_highest)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.faint)
        style = Paint.Style.STROKE
        strokeWidth = context.dp(1).toFloat()
        pathEffect = DashPathEffect(
            floatArrayOf(context.dp(4).toFloat(), context.dp(4).toFloat()), 0f
        )
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.faint)
        textSize = context.dp(9).toFloat()
    }
    private val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.faint)
        textSize = context.dp(9).toFloat()
        textAlign = Paint.Align.CENTER
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.text)
        textSize = context.dp(10).toFloat()
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    private val box = RectF()
    private val linePath = Path()

    fun setData(log: Map<String, Int>, dailyGoal: Int) {
        goal = dailyGoal.coerceAtLeast(1)
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        cal.add(Calendar.DAY_OF_YEAR, -(count - 1))
        for (i in 0 until count) {
            millis[i] = cal.timeInMillis
            values[i] = log[fmt.format(cal.time)] ?: 0
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        selected = count - 1
        startGrowth()
        invalidate()
    }

    fun setGoal(dailyGoal: Int) {
        goal = dailyGoal.coerceAtLeast(1)
        invalidate()
    }

    private fun startGrowth() {
        animator?.cancel()
        if (!MOTION_ENABLED) {
            growth = 1f
            return
        }
        growth = 0f
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 550
            interpolator = DECELERATE
            addUpdateListener {
                growth = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, context.dp(120))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        if (w <= 0f) return
        val top = context.dp(16).toFloat()
        val baseY = height - context.dp(16).toFloat()
        val chartH = baseY - top
        val maxVal = maxOf(values.maxOrNull() ?: 0, goal, 1)
        val slot = w / count
        val barW = slot * 0.6f
        val cool = context.attrColor(R.attr.secondary)
        val hot = context.attrColor(R.attr.tertiary)
        barPaint.shader = LinearGradient(0f, baseY, 0f, top, cool, hot, Shader.TileMode.CLAMP)

        val goalY = baseY - chartH * goal / maxVal
        linePath.reset()
        linePath.moveTo(0f, goalY)
        linePath.lineTo(w, goalY)
        canvas.drawPath(linePath, linePaint)
        canvas.drawText(
            context.getString(R.string.goal_line, goal),
            0f,
            (goalY - context.dp(4)).coerceAtLeast(context.dp(10).toFloat()),
            textPaint
        )

        val letterFmt = SimpleDateFormat("EEEEE", Locale.getDefault())
        for (i in 0 until count) {
            val x = i * slot + (slot - barW) / 2f
            val h = chartH * values[i] / maxVal * growth
            if (values[i] > 0 && h > 0f) {
                box.set(x, baseY - h, x + barW, baseY)
                canvas.drawRoundRect(box, barW / 2f, barW / 2f, barPaint)
            } else {
                box.set(x, baseY - context.dp(2), x + barW, baseY)
                canvas.drawRoundRect(box, barW / 2f, barW / 2f, stubPaint)
            }
            canvas.drawText(
                letterFmt.format(Date(millis[i])),
                x + barW / 2f,
                height - context.dp(4).toFloat(),
                letterPaint
            )
            if (i == selected && values[i] > 0) {
                canvas.drawText(
                    values[i].toString(),
                    x + barW / 2f,
                    (baseY - h - context.dp(4)).coerceAtLeast(context.dp(10).toFloat()),
                    valuePaint
                )
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_UP || width == 0) return true
        val index = (event.x / (width.toFloat() / count)).toInt().coerceIn(0, count - 1)
        selected = index
        invalidate()
        val label = SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(millis[index]))
        onDayTap?.invoke(label, values[index])
        performClick()
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }
}