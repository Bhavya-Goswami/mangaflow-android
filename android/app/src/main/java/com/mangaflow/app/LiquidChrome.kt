package com.mangaflow.app

import android.app.Activity
import android.content.Context
import android.view.View

/**
 * Snapshot of every reader setting shown in the reader settings sheet.
 * [brightness] follows the app convention: negative means "match system".
 */
data class ReaderSettingsState(
    val mode: String,
    val fit: String,
    val background: String,
    val autoNext: Boolean,
    val pinchZoom: Boolean,
    val autoScrollSpeed: Int,
    val brightness: Float,
    val keepScreenOn: Boolean,
    val pageGap: Int
)

/**
 * Bridge between the shared View-based app code and the LiquidDroid Compose
 * chrome used by the separate "liquid" build (MangaFlow Liquid, based on the
 * Lite feature set with a glass dock, liquid switches, sliders and a reader
 * settings sheet).
 *
 * The implementation class only exists in the liquid build, so [chrome]
 * resolves to null in standard/mihon/lite and every call site falls back to
 * the built-in View chrome. No Compose type appears in this interface: it
 * compiles in the main project, which has no Compose dependency.
 */
interface LiquidChrome {

    /**
     * A floating glass dock with one tab per [label]. The returned handle
     * wraps the dock's Compose view; [setSelected] mirrors external tab
     * changes (e.g. shortcuts or empty-state buttons) into the dock.
     */
    fun createDock(
        context: Context,
        labels: List<CharSequence>,
        selected: Int,
        onSelect: (Int) -> Unit,
        onSearch: () -> Unit
    ): DockHandle

    interface DockHandle {
        val view: View
        fun setSelected(index: Int)
    }

    /** A single liquid glass switch bound to caller-owned state. */
    fun createSwitch(context: Context, checked: Boolean, onChange: (Boolean) -> Unit): SwitchHandle

    interface SwitchHandle {
        val view: View
        fun setChecked(checked: Boolean)
        fun toggle()
    }

    /**
     * A liquid glass segmented control. [options] pairs a stable value with
     * its display label; [selected] is the initial value.
     */
    fun createSegments(
        context: Context,
        options: List<Pair<String, String>>,
        selected: String,
        onSelect: (String) -> Unit
    ): SegmentsHandle

    interface SegmentsHandle {
        val view: View
        fun setSelected(value: String)
    }

    /** A single liquid glass slider bound to caller-owned state. */
    fun createSlider(
        context: Context,
        value: Float,
        min: Float,
        max: Float,
        onChange: (Float) -> Unit
    ): SliderHandle

    interface SliderHandle {
        val view: View
        fun setValue(value: Float)
    }

    /**
     * Presents the reader settings as a LiquidDroid sheet. Returns false if
     * the sheet could not be hosted so the caller can fall back to the
     * platform dialog.
     */
    fun showReaderSettings(
        activity: Activity,
        initial: ReaderSettingsState,
        onApply: (ReaderSettingsState) -> Unit,
        onCancel: () -> Unit,
        onGapPreview: (Int) -> Unit,
        onBrightnessPreview: (Float) -> Unit
    ): Boolean

    /** Re-reads the Liquid glass preferences into the live glass theme. */
    fun refreshGlassSettings()

}

object LiquidBridge {
    val chrome: LiquidChrome? by lazy {
        try {
            @Suppress("UNCHECKED_CAST")
            Class.forName("com.mangaflow.app.liquid.LiquidChromeImpl")
                .getDeclaredConstructor().newInstance() as? LiquidChrome
        } catch (_: Throwable) {
            // Not the liquid build (or the chrome failed to initialize):
            // every hook falls back to the View-based UI.
            null
        }
    }
}
