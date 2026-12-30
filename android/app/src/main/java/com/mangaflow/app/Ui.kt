package com.mangaflow.app

import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import android.widget.Toast
import com.nyora.hasan72341.shared.model.MangaState

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

/** Blur the content behind this dialog (API 31+); never breaks showing the dialog. */
fun AlertDialog.withBlurBehind(radiusDp: Int = 28): AlertDialog {
    try {
        if (!MOTION_ENABLED) {
            window?.setWindowAnimations(0)
            return this
        }
        if (Build.VERSION.SDK_INT >= 31) {
            val win = window ?: return this
            val attrs = win.attributes
            attrs.flags = attrs.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            attrs.blurBehindRadius = context.dp(radiusDp)
            win.attributes = attrs
        }
    } catch (t: Throwable) {
        // Window blur-behind is best-effort only; showing the dialog comes first.
    }
    return this
}

fun Context.attrColor(attr: Int): Int {
    val tv = android.util.TypedValue()
    theme.resolveAttribute(attr, tv, true)
    return tv.data
}

fun Context.isLite(): Boolean = resources.getBoolean(R.bool.lite_enabled)

/** The separate LiquidDroid-glass build: Lite feature set, Compose chrome. */
fun Context.isLiquid(): Boolean = resources.getBoolean(R.bool.liquid_enabled)

private val appTypefaceCache = java.util.concurrent.ConcurrentHashMap<String, Typeface>()

/**
 * Typeface for programmatic TextViews. In the Lite flavor every generic
 * sans-serif family is remapped to the bundled Space Grotesk / Space Mono
 * faces (resolved by name because the lite source set is not compiled into
 * the standard flavor); standard/mihon keep the system families unchanged.
 */
fun Context.appTypeface(name: String = "sans-serif-medium", style: Int = Typeface.NORMAL): Typeface {
    if (!isLite()) return Typeface.create(name, style)
    val mono = name.contains("mono", ignoreCase = true)
    val key = (if (mono) "mono" else "grotesk") + "|" + style
    appTypefaceCache[key]?.let { return it }
    val resName = when {
        mono && style == Typeface.BOLD -> "space_mono_bold"
        mono -> "space_mono_regular"
        else -> "space_grotesk"
    }
    // The lite flavor is installed under ".lite" while the resource namespace
    // stays com.mangaflow.app; accept either table name and fall back safely.
    var resId = 0
    for (pkg in arrayOf(packageName, "com.mangaflow.app")) {
        resId = resources.getIdentifier(resName, "font", pkg)
        if (resId != 0) break
    }
    val base = if (resId != 0) {
        try {
            resources.getFont(resId)
        } catch (_: Throwable) {
            null
        }
    } else {
        null
    } ?: Typeface.create("sans-serif", style)
    val result = if (style == Typeface.NORMAL || (mono && style == Typeface.BOLD)) {
        base
    } else {
        Typeface.create(base, style)
    }
    appTypefaceCache[key] = result
    return result
}

fun android.app.Activity.applyAppTheme(reader: Boolean = false) {
    if (resources.getBoolean(R.bool.lite_enabled)) {
        setTheme(if (reader) R.style.Theme_MangaFlow_Reader else R.style.Theme_MangaFlow_Lite)
        if (!MOTION_ENABLED) {
            try { window?.setWindowAnimations(0) } catch (_: Throwable) {}
        }
        return
    }
    val mono = App.prefs.themeMode == Prefs.THEME_MONO
    val accentTheme = when (App.prefs.accentPalette) {
        Prefs.ACCENT_MINT -> R.style.Theme_MangaFlow_Mint
        Prefs.ACCENT_SKY -> R.style.Theme_MangaFlow_Sky
        Prefs.ACCENT_ROSE -> R.style.Theme_MangaFlow_Rose
        Prefs.ACCENT_AMBER -> R.style.Theme_MangaFlow_Amber
        else -> R.style.Theme_MangaFlow
    }
    setTheme(
        when {
            reader && mono -> R.style.Theme_MangaFlow_Reader_Mono
            reader -> R.style.Theme_MangaFlow_Reader
            mono -> R.style.Theme_MangaFlow_Mono
            else -> accentTheme
        }
    )
    if (!MOTION_ENABLED) {
        try { window?.setWindowAnimations(0) } catch (_: Throwable) {}
    }
}

fun Long.asDate(): String {
    if (this <= 0L) return ""
    val millis = if (this < 1_000_000_000_000L) this * 1000 else this
    return java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.getDefault())
        .format(java.util.Date(millis))
}

fun Context.toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

fun View.show() {
    visibility = View.VISIBLE
}

fun View.hide() {
    visibility = View.GONE
}

fun View.visible(show: Boolean) {
    visibility = if (show) View.VISIBLE else View.GONE
}

/** Light confirmation tick for completed toggles/marks/enqueues. */
fun View.tickHaptic() {
    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
}

/**
 * Android 15+ enforces edge-to-edge for apps targeting SDK 35+. Pad the
 * content view by the system bar insets so buttons are not hidden under the
 * status/navigation bars. Older versions already fit system windows.
 */
fun android.app.Activity.applySystemInsets() {
    if (Build.VERSION.SDK_INT < 35) return
    val content = findViewById<View>(android.R.id.content) ?: return
    window.decorView.setOnApplyWindowInsetsListener { _, insets ->
        val bars = insets.getInsets(WindowInsets.Type.systemBars())
        content.setPadding(0, bars.top, 0, bars.bottom)
        insets
    }
}

fun TextView.textOr(value: String, fallback: String) {
    text = value.ifBlank { fallback }
}

fun Context.showKeyboard(view: View) {
    (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
        ?.showSoftInput(view, 0)
}

fun Context.hideKeyboard(view: View) {
    (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
        ?.hideSoftInputFromWindow(view.windowToken, 0)
}

fun Long.asRelativeTime(): String {
    if (this <= 0L) return ""
    val millis = if (this < 1_000_000_000_000L) this * 1000 else this
    return DateUtils.getRelativeTimeSpanString(
        millis,
        System.currentTimeMillis(),
        DateUtils.MINUTE_IN_MILLIS,
        DateUtils.FORMAT_ABBREV_RELATIVE
    ).toString()
}

fun MangaState?.label(): String = when (this) {
    MangaState.ONGOING -> "Ongoing"
    MangaState.FINISHED -> "Finished"
    MangaState.ABANDONED -> "Abandoned"
    MangaState.PAUSED -> "Paused"
    MangaState.UPCOMING -> "Upcoming"
    MangaState.RESTRICTED -> "Restricted"
    null -> ""
}

private const val ROW_ACTION_ID = 0x01020001

/** Exposes a long-press feature as a TalkBack custom action on a list row. */
fun View.rowAction(label: String, action: () -> Unit) {
    rowActions(label to action)
}

/** Exposes several row features as TalkBack custom actions on a list row. */
fun View.rowActions(vararg actions: Pair<String, () -> Unit>) {
    val acts = actions.toList()
    accessibilityDelegate = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(v: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(v, info)
            acts.forEachIndexed { index, (label, _) ->
                info.addAction(
                    AccessibilityNodeInfo.AccessibilityAction(ROW_ACTION_ID + index, label)
                )
            }
        }

        override fun performAccessibilityAction(v: View, actionId: Int, args: Bundle?): Boolean {
            val index = actionId - ROW_ACTION_ID
            if (index in acts.indices) {
                acts[index].second()
                return true
            }
            return super.performAccessibilityAction(v, actionId, args)
        }
    }
}
