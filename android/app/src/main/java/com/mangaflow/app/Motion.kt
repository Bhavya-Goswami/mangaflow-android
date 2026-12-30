package com.mangaflow.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.LayoutTransition
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import java.util.Collections
import java.util.WeakHashMap

val DECELERATE = DecelerateInterpolator(1.6f)
val SPRING = OvershootInterpolator(1.15f)

/**
 * Shared motion timing scale. Every animated surface should take its duration
 * from here instead of a literal, so the whole app keeps one rhythm:
 * exits are faster than entrances, and nothing but a deliberate hero moment
 * exceeds [ENTER].
 */
object MotionTokens {
    /** Press feedback. */
    const val MICRO = 110L

    /** Exits, fades, chrome hide. */
    const val QUICK = 160L

    /** Selections, tab crossfade, chrome show. */
    const val BASE = 220L

    /** Block / card / header entrances. */
    const val ENTER = 280L

    /** Spring return to rest. */
    const val SETTLE = 200L

    /** Per-row stagger step, capped so long lists never crawl. */
    const val STAGGER = 12L
    const val STAGGER_CAP = 96L
}

/** Easing for anything leaving the screen: exits accelerate away. */
val ACCELERATE = AccelerateInterpolator(1.4f)

/**
 * Nothing-style curve (cubic-bezier(0.25, 0.1, 0.25, 1)): a calm, mechanical
 * ease-out with no overshoot. Used for every direction in the lite/glass
 * builds, which are fade-only.
 */
val EASE_LITE: TimeInterpolator = PathInterpolator(0.25f, 0.1f, 0.25f, 1f)

/** Easing for anything appearing; dialect-aware. */
val EASE_IN: TimeInterpolator get() = if (LITE_MOTION) EASE_LITE else DECELERATE

/** Easing for anything leaving; dialect-aware. */
val EASE_OUT: TimeInterpolator get() = if (LITE_MOTION) EASE_LITE else ACCELERATE

/** Mirrors the "Reduce motion" setting; App keeps this in sync on startup. */
var MOTION_ENABLED = true

/**
 * Mirrors `lite_enabled`: the lite/glass editions follow the Nothing motion
 * spec — opacity only, no travel, no scale-in, no overshoot, no blur.
 * Standard/mihon keep the Apple-style spring idiom.
 */
var LITE_MOTION = false

/** RenderEffect blur requires API 31+; every blur application guards on this once. */
private val blurSupported: Boolean
    get() = Build.VERSION.SDK_INT >= 31

/** Per-view running blur animator, so a view can be re-targeted mid-flight. */
private val blurAnimators: MutableMap<View, ValueAnimator> =
    Collections.synchronizedMap(WeakHashMap<View, ValueAnimator>())

/** Per-view current blur radius in dp (last value applied by a blur animator or [blurTo]). */
private val blurRadiiDp: MutableMap<View, Float> =
    Collections.synchronizedMap(WeakHashMap<View, Float>())

/** Per-view last quantized blur radius in px actually handed to RenderEffect. */
private val lastAppliedBlurPx: MutableMap<View, Int> =
    Collections.synchronizedMap(WeakHashMap<View, Int>())

/** Per-view generation token invalidating stale [animateVisible] hide end-actions. */
private val visibleTokens = Collections.synchronizedMap(WeakHashMap<View, Int>())

private fun cancelBlurAnimator(view: View) {
    val previous = synchronized(blurAnimators) { blurAnimators.remove(view) }
    previous?.cancel()
}

/** Cancel any running blur animator for this view and remove its render effect (API 31+). */
fun View.clearBlur() {
    cancelBlurAnimator(this)
    blurRadiiDp.remove(this)
    lastAppliedBlurPx.remove(this)
    if (blurSupported) setRenderEffect(null)
}

/** Apply [radiusDp] (clamped 0..24dp) as a RenderEffect right now; 0 clears the effect. */
private fun View.applyBlurRadiusDp(radiusDp: Float) {
    if (!blurSupported) return
    val clamped = radiusDp.coerceIn(0f, 24f)
    // Quantize to the nearest 0.5dp: animators emit a fresh value per frame,
    // and allocating a new RenderEffect for a sub-step change is wasted work.
    val quantized = Math.round(clamped * 2f) / 2f
    blurRadiiDp[this] = quantized
    if (quantized <= 0f) {
        if (lastAppliedBlurPx[this] == 0) return
        lastAppliedBlurPx[this] = 0
        setRenderEffect(null)
        return
    }
    val px = Math.round(quantized * resources.displayMetrics.density)
    if (px <= 0) {
        if (lastAppliedBlurPx[this] == 0) return
        lastAppliedBlurPx[this] = 0
        setRenderEffect(null)
        return
    }
    if (lastAppliedBlurPx[this] == px) return
    lastAppliedBlurPx[this] = px
    setRenderEffect(RenderEffect.createBlurEffect(px.toFloat(), px.toFloat(), Shader.TileMode.CLAMP))
}

/**
 * Animate this view's blur radius from [fromDp] to [toDp]. Cancels the previous
 * per-view blur animator first. On end with a 0 target the effect is cleared.
 * No-op (but cleared) when motion is reduced or the platform lacks RenderEffect.
 * Call from the main thread, like the other Motion helpers.
 */
internal fun View.animateBlur(
    fromDp: Float,
    toDp: Float,
    duration: Long,
    interpolator: TimeInterpolator,
    delay: Long = 0L
) {
    if (!blurSupported || !MOTION_ENABLED) {
        clearBlur()
        return
    }
    val view = this
    val from = fromDp.coerceIn(0f, 24f)
    val to = toDp.coerceIn(0f, 24f)
    cancelBlurAnimator(view)
    if (duration <= 0L) {
        view.applyBlurRadiusDp(to)
        if (to == 0f) blurRadiiDp.remove(view)
        return
    }
    val animator = ValueAnimator.ofFloat(from, to)
    animator.duration = duration
    animator.startDelay = delay
    animator.interpolator = interpolator
    synchronized(blurAnimators) { blurAnimators[view] = animator }
    blurRadiiDp[view] = from
    if (delay <= 0L) view.applyBlurRadiusDp(from)
    animator.addUpdateListener { update ->
        val isCurrent = synchronized(blurAnimators) { blurAnimators[view] === animator }
        if (isCurrent) view.applyBlurRadiusDp(update.animatedValue as Float)
    }
    animator.addListener(object : AnimatorListenerAdapter() {
        override fun onAnimationEnd(animation: Animator) {
            val isCurrent = synchronized(blurAnimators) {
                if (blurAnimators[view] === animator) {
                    blurAnimators.remove(view)
                    true
                } else {
                    false
                }
            }
            if (isCurrent && to == 0f) {
                blurRadiiDp.remove(view)
                lastAppliedBlurPx.remove(view)
                if (blurSupported) view.setRenderEffect(null)
            }
        }
    })
    animator.start()
}

/**
 * Animate the blur radius from its current value to [radiusDp] (clamped 0..24dp)
 * over [duration] with DECELERATE. Re-targetable mid-flight. No-op (but cleared)
 * when motion is reduced or on API < 31.
 */
fun View.blurTo(radiusDp: Float, duration: Long = 140L) {
    if (!blurSupported || !MOTION_ENABLED) {
        clearBlur()
        return
    }
    val current = blurRadiiDp[this] ?: 0f
    animateBlur(
        fromDp = current,
        toDp = radiusDp.coerceIn(0f, 24f),
        duration = duration,
        interpolator = DECELERATE
    )
}

/** Staggered entrance for adapter rows; call [reset] when the dataset is replaced. */
class ItemEntrance {
    private var last = -1

    fun reset() {
        last = -1
    }

    fun apply(view: View, position: Int) {
        view.animate().cancel()
        // Recycled rows must never retain blur from the previous binding.
        view.clearBlur()
        if (!MOTION_ENABLED) {
            view.alpha = 1f
            view.translationY = 0f
            view.scaleX = 1f
            view.scaleY = 1f
            return
        }
        if (position > last) {
            last = position
            val travel = if (LITE_MOTION) 0f else view.context.dp(10).toFloat()
            val fromScale = if (LITE_MOTION) 1f else 0.97f
            view.alpha = 0f
            view.translationY = travel
            view.scaleX = fromScale
            view.scaleY = fromScale
            val startDelay = (position * MotionTokens.STAGGER)
                .coerceAtMost(MotionTokens.STAGGER_CAP)
            view.animate()
                .alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setDuration(MotionTokens.ENTER)
                .setStartDelay(startDelay)
                .setInterpolator(EASE_IN)
                .start()
        } else {
            view.alpha = 1f
            view.translationY = 0f
            view.scaleX = 1f
            view.scaleY = 1f
        }
    }
}

/** Quick alpha fade for freshly loaded imagery (covers, pages). */
fun View.fadeIn(duration: Long = 200L, blur: Boolean = true) {
    animate().cancel()
    if (!MOTION_ENABLED) {
        clearBlur()
        alpha = 1f
        return
    }
    alpha = 0f
    animate().alpha(1f).setDuration(duration).setInterpolator(EASE_IN).start()
    if (blur && !LITE_MOTION) {
        animateBlur(fromDp = 8f, toDp = 0f, duration = duration, interpolator = EASE_IN)
    }
}

/** Fade + rise entrance for a freshly shown block (hero, banners, panels). */
fun View.enterUp(delay: Long = 0L, distance: Int = 18, duration: Long = MotionTokens.ENTER) {
    animate().cancel()
    alpha = 0f
    // Lite fades in place (Nothing: "elements fade, don't slide").
    translationY = if (LITE_MOTION) 0f else context.dp(distance).toFloat()
    if (!MOTION_ENABLED) {
        clearBlur()
        alpha = 1f
        translationY = 0f
        return
    }
    animate().alpha(1f).translationY(0f)
        .setDuration(duration).setStartDelay(delay)
        .setInterpolator(EASE_IN).start()
}

/** Scale + fade pop with a soft overshoot, for cards and tiles. */
fun View.popIn(delay: Long = 0L) {
    animate().cancel()
    alpha = 0f
    val fromScale = if (LITE_MOTION) 1f else 0.94f
    scaleX = fromScale
    scaleY = fromScale
    if (!MOTION_ENABLED) {
        clearBlur()
        alpha = 1f
        scaleX = 1f
        scaleY = 1f
        return
    }
    animate().alpha(1f).scaleX(1f).scaleY(1f)
        .setDuration(MotionTokens.ENTER).setStartDelay(delay)
        .setInterpolator(EASE_IN).start()
}

/** Spring the nav pill (or any view) horizontally to [x]. */
fun View.slideXTo(x: Float) {
    if (!MOTION_ENABLED) {
        animate().cancel()
        clearBlur()
        translationX = x
        return
    }
    animate().translationX(x)
        .setDuration(MotionTokens.BASE)
        .setInterpolator(if (LITE_MOTION) EASE_LITE else OvershootInterpolator(1.05f))
        .start()
}

/** Vertical twin of [slideXTo], used by the navigation rail. */
fun View.slideYTo(y: Float) {
    if (!MOTION_ENABLED) {
        animate().cancel()
        clearBlur()
        translationY = y
        return
    }
    animate().translationY(y)
        .setDuration(MotionTokens.BASE)
        .setInterpolator(if (LITE_MOTION) EASE_LITE else OvershootInterpolator(1.05f))
        .start()
}

/** Press feedback: shrink slightly while held, spring back on release.
 *  The shrink is deferred ~50ms and cancelled once the touch moves past
 *  touch slop, so starting a scroll never flashes the row. The handler
 *  re-checks [MOTION_ENABLED] per event: toggling Reduce Motion off stops
 *  feedback on already-created views instead of leaving stale listeners. */
fun View.pressScale(target: Float = 0.96f) {
    val view = this
    if (!MOTION_ENABLED) {
        setOnTouchListener(null)
        animate().cancel()
        scaleX = 1f
        scaleY = 1f
        return
    }
    val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    var downX = 0f
    var downY = 0f
    var shrunk = false
    val shrinkRunnable = Runnable {
        if (!MOTION_ENABLED) return@Runnable
        shrunk = true
        view.animate().scaleX(target).scaleY(target)
            .setDuration(MotionTokens.MICRO).setInterpolator(EASE_IN).start()
    }
    setOnTouchListener { v, event ->
        if (!MOTION_ENABLED) {
            v.setOnTouchListener(null)
            v.animate().cancel()
            v.scaleX = 1f
            v.scaleY = 1f
            return@setOnTouchListener false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                v.animate().cancel()
                v.clearBlur()
                // A press may interrupt a row entrance; snap it to its
                // settled state so alpha/offset never freeze mid-animation.
                v.alpha = 1f
                v.translationY = 0f
                downX = event.x
                downY = event.y
                shrunk = false
                v.removeCallbacks(shrinkRunnable)
                v.postDelayed(shrinkRunnable, 50L)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (dx * dx + dy * dy > slop * slop) {
                    // Scroll intent: never shrink; restore if already shrunk.
                    v.removeCallbacks(shrinkRunnable)
                    if (shrunk) {
                        shrunk = false
                        v.animate().cancel()
                        v.clearBlur()
                        v.animate().scaleX(1f).scaleY(1f)
                            .setDuration(MotionTokens.MICRO).setInterpolator(EASE_OUT).start()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                v.removeCallbacks(shrinkRunnable)
                if (shrunk) {
                    shrunk = false
                    v.animate().cancel()
                    v.clearBlur()
                    v.animate().scaleX(1f).scaleY(1f)
                        .setDuration(MotionTokens.SETTLE)
                        .setInterpolator(if (LITE_MOTION) EASE_LITE else SPRING).start()
                }
            }
        }
        false
    }
}

/** Animated show/hide for banners: rise in, fade out. */
fun View.animateVisible(show: Boolean) {
    if (!MOTION_ENABLED) {
        visibleTokens[this] = (visibleTokens[this] ?: 0) + 1
        clearBlur()
        visibility = if (show) View.VISIBLE else View.GONE
        alpha = 1f
        return
    }
    if (show) {
        // Bump first: invalidates any pending hide end-action before enterUp's cancel.
        visibleTokens[this] = (visibleTokens[this] ?: 0) + 1
        // Re-show even mid-fade-out (alpha < 1), but never replay on settled views.
        if (visibility != View.VISIBLE || alpha < 0.99f) {
            visibility = View.VISIBLE
            enterUp(distance = 12)
        }
    } else if (!show && visibility == View.VISIBLE) {
        val token = (visibleTokens[this] ?: 0) + 1
        visibleTokens[this] = token
        animate().cancel()
        animate().alpha(0f).setDuration(MotionTokens.QUICK).setInterpolator(ACCELERATE)
            .withEndAction {
                if (visibleTokens[this@animateVisible] == token) {
                    visibility = View.GONE
                    alpha = 1f
                    this@animateVisible.clearBlur()
                }
            }.start()
    }
}

/**
 * Install the container transition that `android:animateLayoutChanges="true"`
 * used to provide, but only while motion is enabled — the XML flag animates
 * even with Reduce Motion on, so it is replaced by this call after inflate.
 */
fun ViewGroup.applyMotionLayoutTransition() {
    layoutTransition = if (!MOTION_ENABLED) {
        null
    } else {
        LayoutTransition().apply {
            setDuration(LayoutTransition.APPEARING, MotionTokens.BASE)
            setDuration(LayoutTransition.CHANGE_APPEARING, MotionTokens.BASE)
            setDuration(LayoutTransition.CHANGING, MotionTokens.QUICK)
            setDuration(LayoutTransition.DISAPPEARING, MotionTokens.QUICK)
            setDuration(LayoutTransition.CHANGE_DISAPPEARING, MotionTokens.QUICK)
            for (type in intArrayOf(
                LayoutTransition.APPEARING,
                LayoutTransition.CHANGE_APPEARING,
                LayoutTransition.CHANGING,
                LayoutTransition.DISAPPEARING,
                LayoutTransition.CHANGE_DISAPPEARING
            )) {
                setInterpolator(type, DECELERATE)
            }
        }
    }
}
