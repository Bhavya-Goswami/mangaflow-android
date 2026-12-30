package com.mangaflow.app.liquid

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import com.mangaflow.app.App
import com.mangaflow.app.LiquidChrome
import com.mangaflow.app.Prefs
import com.mangaflow.app.R
import com.mangaflow.app.ReaderSettingsState
import dev.liquiddroid.compose.GlassSettings
import dev.liquiddroid.compose.LiquidButton
import dev.liquiddroid.compose.LiquidDock
import dev.liquiddroid.compose.LiquidDockItem
import dev.liquiddroid.compose.LiquidGlassTheme
import dev.liquiddroid.compose.LiquidSegments
import dev.liquiddroid.compose.LiquidSheet
import dev.liquiddroid.compose.LiquidSlider
import dev.liquiddroid.compose.LiquidSwitch
import dev.liquiddroid.liquid.ButtonStyle
import dev.liquiddroid.liquid.GlassAppearance
import io.github.neoruaa.glasmio.icons.SfSymbol
import java.util.WeakHashMap
import kotlin.math.roundToInt

/** Implementation of the shared [LiquidChrome] bridge; only in this build. */
class LiquidChromeImpl : LiquidChrome {

    /**
     * Live glass material shared by every Compose host (dock, switches,
     * segments, sliders, reader sheet). [refreshGlassSettings] replaces it
     * from the shared prefs, recomposing every host in place.
     */
    private val glassState: MutableState<GlassSettings> = mutableStateOf(readGlassSettings())

    private fun readGlassSettings(): GlassSettings {
        val prefs = try {
            App.prefs
        } catch (_: Throwable) {
            return GlassSettings(appearance = GlassAppearance.Dark)
        }
        val appearance = when (prefs.glassAppearance) {
            Prefs.GLASS_SYSTEM -> GlassAppearance.System
            Prefs.GLASS_LIGHT -> GlassAppearance.Light
            else -> GlassAppearance.Dark
        }
        return GlassSettings(
            appearance = appearance,
            reducedTransparency = prefs.glassReducedTransparency,
            refraction = prefs.glassRefraction,
            adaptiveColor = prefs.glassAdaptiveColor,
            diffusion = prefs.glassDiffusion,
            haptics = prefs.glassHaptics
        )
    }

    override fun refreshGlassSettings() {
        val update = {
            glassState.value = runCatching { readGlassSettings() }.getOrElse {
                GlassSettings(appearance = GlassAppearance.Dark)
            }
        }
        // Settings rows call this on the main thread; imports/auto-import may
        // land on a worker, where updating snapshot state is still valid but
        // posting keeps every recomposition on the UI thread.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            update()
        } else {
            Handler(Looper.getMainLooper()).post(update)
        }
    }

    override fun createDock(
        context: Context,
        labels: List<CharSequence>,
        selected: Int,
        onSelect: (Int) -> Unit,
        onSearch: () -> Unit
    ): LiquidChrome.DockHandle {
        // Library, browse (compass), history (clock), downloads — one symbol
        // pair per tab, falling back to a star if a future tab count grows.
        val symbols = listOf(
            SfSymbol.SquareStack to SfSymbol.SquareStackFilled,
            SfSymbol.Safari to SfSymbol.SafariFilled,
            SfSymbol.Clock to SfSymbol.ClockFilled,
            SfSymbol.Download to SfSymbol.DownloadFilled
        )
        val state = mutableStateOf(selected.coerceIn(0, labels.size - 1))
        val view = LiquidComposeHost(context, matchWidth = true) {
            LiquidGlassTheme(glassState.value) {
                LiquidDock(
                    modifier = Modifier.fillMaxWidth(),
                    items = labels.mapIndexed { index, label ->
                        val (symbol, selectedSymbol) =
                            symbols.getOrElse(index) { SfSymbol.Star to SfSymbol.StarFilled }
                        LiquidDockItem(
                            key = index,
                            label = label.toString(),
                            symbol = symbol,
                            selectedSymbol = selectedSymbol
                        )
                    },
                    selectedKey = state.value,
                    onSelected = { key ->
                        state.value = key
                        onSelect(key)
                    },
                    onSearch = onSearch,
                    searchContentDescription = "Search",
                    // The hosting FrameLayout already floats above the
                    // window edge; the dock must not add bar insets again.
                    windowInsets = WindowInsets(0)
                )
            }
        }
        return object : LiquidChrome.DockHandle {
            override val view: View = view
            override fun setSelected(index: Int) {
                state.value = index
            }
        }
    }

    override fun createSwitch(
        context: Context,
        checked: Boolean,
        onChange: (Boolean) -> Unit
    ): LiquidChrome.SwitchHandle {
        val state = mutableStateOf(checked)
        val enabled = mutableStateOf(true)
        val view = LiquidComposeHost(context, enabledState = enabled) {
            LiquidGlassTheme(glassState.value) {
                LiquidSwitch(
                    checked = state.value,
                    enabled = enabled.value,
                    onCheckedChange = { value ->
                        // Gated rows (setRowGated) disable the host view;
                        // ignore any gesture the Compose switch still sees.
                        if (enabled.value) {
                            state.value = value
                            onChange(value)
                        }
                    }
                )
            }
        }
        return object : LiquidChrome.SwitchHandle {
            override val view: View = view
            override fun setChecked(checked: Boolean) {
                state.value = checked
            }
            override fun toggle() {
                if (!view.isEnabled) return
                val next = !state.value
                state.value = next
                onChange(next)
            }
        }
    }

    override fun createSegments(
        context: Context,
        options: List<Pair<String, String>>,
        selected: String,
        onSelect: (String) -> Unit
    ): LiquidChrome.SegmentsHandle {
        val state = mutableStateOf(selected)
        val enabled = mutableStateOf(true)
        val items = options.map { it.first to it.second }
        val view = LiquidComposeHost(context, enabledState = enabled, matchWidth = true) {
            LiquidGlassTheme(glassState.value) {
                LiquidSegments(
                    items = items,
                    selected = state.value,
                    onSelected = { value ->
                        if (enabled.value) {
                            state.value = value
                            onSelect(value)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled.value,
                    height = 36.dp
                )
            }
        }
        return object : LiquidChrome.SegmentsHandle {
            override val view: View = view
            override fun setSelected(value: String) {
                state.value = value
            }
        }
    }

    override fun createSlider(
        context: Context,
        value: Float,
        min: Float,
        max: Float,
        onChange: (Float) -> Unit
    ): LiquidChrome.SliderHandle {
        val state = mutableStateOf(value.coerceIn(min, max))
        val enabled = mutableStateOf(true)
        val range = if (min <= max) min..max else min..min
        val view = LiquidComposeHost(context, enabledState = enabled, matchWidth = true) {
            LiquidGlassTheme(glassState.value) {
                LiquidSlider(
                    value = state.value,
                    onValueChange = { v ->
                        if (enabled.value) {
                            val clamped = v.coerceIn(min, max)
                            state.value = clamped
                            onChange(clamped)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    valueRange = range,
                    enabled = enabled.value
                )
            }
        }
        return object : LiquidChrome.SliderHandle {
            override val view: View = view
            override fun setValue(value: Float) {
                state.value = value.coerceIn(min, max)
            }
        }
    }

    override fun showReaderSettings(
        activity: Activity,
        initial: ReaderSettingsState,
        onApply: (ReaderSettingsState) -> Unit,
        onCancel: () -> Unit,
        onGapPreview: (Int) -> Unit,
        onBrightnessPreview: (Float) -> Unit
    ): Boolean {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return false
        return try {
            val visible = mutableStateOf(true)
            var closed = false
            lateinit var host: View
            val cleanup = {
                if (!closed) {
                    closed = true
                    visible.value = false
                    host.post {
                        (host.parent as? ViewGroup)?.removeView(host)
                    }
                }
            }
            host = LiquidComposeHost(activity, matchWidth = true, matchHeight = true) {
                LiquidGlassTheme(glassState.value) {
                    ReaderSettingsSheet(
                        initial = initial,
                        visible = visible.value,
                        onDismiss = {
                            if (!closed) {
                                onCancel()
                                cleanup()
                            }
                        },
                        onApply = { state ->
                            if (!closed) {
                                closed = true
                                visible.value = false
                                onApply(state)
                                host.post {
                                    (host.parent as? ViewGroup)?.removeView(host)
                                }
                            }
                        },
                        onGapPreview = onGapPreview,
                        onBrightnessPreview = onBrightnessPreview
                    )
                }
            }
            content.addView(
                host,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            true
        } catch (_: Throwable) {
            false
        }
    }
}

@Composable
private fun ReaderSettingsSheet(
    initial: ReaderSettingsState,
    visible: Boolean,
    onDismiss: () -> Unit,
    onApply: (ReaderSettingsState) -> Unit,
    onGapPreview: (Int) -> Unit,
    onBrightnessPreview: (Float) -> Unit
) {
    var mode by remember { mutableStateOf(initial.mode) }
    var fit by remember { mutableStateOf(initial.fit) }
    var background by remember { mutableStateOf(initial.background) }
    var autoNext by remember { mutableStateOf(initial.autoNext) }
    var pinchZoom by remember { mutableStateOf(initial.pinchZoom) }
    var speed by remember { mutableStateOf(initial.autoScrollSpeed.toFloat()) }
    var brightnessSystem by remember { mutableStateOf(initial.brightness < 0f) }
    var brightness by remember {
        mutableStateOf(
            if (initial.brightness < 0f) {
                50f
            } else {
                (initial.brightness * 100f).coerceIn(5f, 100f)
            }
        )
    }
    var keepOn by remember { mutableStateOf(initial.keepScreenOn) }
    var gap by remember { mutableStateOf(initial.pageGap.toFloat()) }

    LiquidSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.reader_settings),
        fitContent = true
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SheetLabel(stringResource(R.string.reading_mode))
            LiquidSegments(
                items = listOf(
                    Prefs.MODE_RTL to stringResource(R.string.reader_mode_rtl_short),
                    Prefs.MODE_LTR to stringResource(R.string.reader_mode_ltr_short),
                    Prefs.MODE_VERTICAL to stringResource(R.string.reader_mode_vertical_short),
                    Prefs.MODE_WEBTOON to stringResource(R.string.reader_mode_webtoon_short)
                ),
                selected = mode,
                onSelected = { mode = it },
                modifier = Modifier.fillMaxWidth(),
                height = 40.dp
            )

            SheetLabel(stringResource(R.string.page_fit))
            LiquidSegments(
                items = listOf(
                    Prefs.FIT_SCREEN to stringResource(R.string.fit_screen),
                    Prefs.FIT_WIDTH to stringResource(R.string.fit_width)
                ),
                selected = fit,
                onSelected = { fit = it },
                modifier = Modifier.fillMaxWidth(),
                height = 40.dp
            )

            SheetLabel(stringResource(R.string.background))
            LiquidSegments(
                items = listOf(
                    Prefs.BG_BLACK to stringResource(R.string.bg_black),
                    Prefs.BG_DARK to stringResource(R.string.bg_dark),
                    Prefs.BG_WHITE to stringResource(R.string.bg_white)
                ),
                selected = background,
                onSelected = { background = it },
                modifier = Modifier.fillMaxWidth(),
                height = 40.dp
            )

            SheetSwitchRow(
                label = stringResource(R.string.continue_next),
                checked = autoNext,
                onCheckedChange = { autoNext = it }
            )
            SheetSwitchRow(
                label = stringResource(R.string.pinch_zoom),
                desc = stringResource(R.string.pinch_zoom_hint),
                checked = pinchZoom,
                onCheckedChange = { pinchZoom = it }
            )

            SheetSliderRow(
                label = stringResource(R.string.auto_scroll_speed),
                valueText = stringResource(
                    R.string.auto_scroll_speed_value,
                    speed.roundToInt()
                ),
                value = speed,
                valueRange = 30f..400f,
                onChange = { speed = it }
            )

            SheetLabel(stringResource(R.string.comfort))
            SheetSwitchRow(
                label = stringResource(R.string.brightness_system),
                checked = brightnessSystem,
                onCheckedChange = { system ->
                    brightnessSystem = system
                    onBrightnessPreview(
                        if (system) {
                            -1f
                        } else {
                            brightness.roundToInt().coerceIn(5, 100) / 100f
                        }
                    )
                }
            )
            SheetSliderRow(
                label = stringResource(R.string.brightness),
                valueText = stringResource(
                    R.string.brightness_value,
                    brightness.roundToInt()
                ),
                value = brightness,
                valueRange = 5f..100f,
                enabled = !brightnessSystem,
                onChange = { v ->
                    brightness = v
                    if (!brightnessSystem) {
                        onBrightnessPreview(v.roundToInt().coerceIn(5, 100) / 100f)
                    }
                }
            )
            SheetSwitchRow(
                label = stringResource(R.string.keep_screen_on),
                checked = keepOn,
                onCheckedChange = { keepOn = it }
            )
            SheetSliderRow(
                label = stringResource(R.string.page_gap),
                valueText = stringResource(
                    R.string.page_gap_value,
                    gap.roundToInt()
                ),
                value = gap,
                valueRange = 0f..48f,
                onChange = { v ->
                    gap = v
                    onGapPreview(v.roundToInt().coerceIn(0, 48))
                }
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                LiquidButton(
                    title = stringResource(R.string.cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    style = ButtonStyle.Regular
                )
                LiquidButton(
                    title = stringResource(R.string.apply),
                    onClick = {
                        onApply(
                            ReaderSettingsState(
                                mode = mode,
                                fit = fit,
                                background = background,
                                autoNext = autoNext,
                                pinchZoom = pinchZoom,
                                autoScrollSpeed = speed.roundToInt().coerceIn(30, 400),
                                brightness = if (brightnessSystem) {
                                    -1f
                                } else {
                                    brightness.roundToInt().coerceIn(5, 100) / 100f
                                },
                                keepScreenOn = keepOn,
                                pageGap = gap.roundToInt().coerceIn(0, 48)
                            )
                        )
                    },
                    modifier = Modifier.weight(1f),
                    style = ButtonStyle.Prominent
                )
            }
        }
    }
}

@Composable
private fun SheetLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun SheetSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    desc: String? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (!desc.isNullOrBlank()) {
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
        LiquidSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SheetSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    enabled: Boolean = true,
    onChange: (Float) -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                }
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        LiquidSlider(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth(),
            valueRange = valueRange,
            enabled = enabled
        )
    }
}

/**
 * Hosts one LiquidDroid Compose surface inside a plain platform [Activity].
 * The Activity's decor view carries the ViewTree owners Compose looks up
 * (installed once per Activity by [LiquidActivityOwners]); the inner
 * [ComposeView] resolves them from the tree exactly like it would inside a
 * ComponentActivity.
 */
private class LiquidComposeHost(
    context: Context,
    private val enabledState: MutableState<Boolean>? = null,
    private val matchWidth: Boolean = false,
    private val matchHeight: Boolean = false,
    content: @Composable () -> Unit
) : FrameLayout(context) {

    init {
        val activity = context.findActivity()
            ?: error("Liquid chrome requires an Activity context")
        LiquidActivityOwners.install(activity)

        isClickable = false
        isFocusable = false

        val compose = ComposeView(context)
        // Unique ids keep each ComposeView's saveable state / retained values
        // separate when a settings page hosts several glass switches.
        compose.id = View.generateViewId()
        compose.layoutParams = LayoutParams(
            if (matchWidth) LayoutParams.MATCH_PARENT else LayoutParams.WRAP_CONTENT,
            if (matchHeight) LayoutParams.MATCH_PARENT else LayoutParams.WRAP_CONTENT
        )
        compose.setContent(content)
        addView(compose)
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        enabledState?.value = enabled
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // ScrollView / weighted LinearLayout passes occasionally measure
        // children with UNSPECIFIED width. Compose's fillMaxWidth inside an
        // unbounded BoxWithConstraints yields infinite constraints (which
        // crashes LiquidSegments), so resolve a finite spec first. Wrap-size
        // hosts are measured unbounded so their Compose content hugs the real
        // control instead of expanding to the parent's AT_MOST bounds.
        val resolvedW = if (matchWidth) {
            resolveSpec(widthMeasureSpec, true, true)
        } else {
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        }
        val resolvedH = if (matchHeight) {
            resolveSpec(heightMeasureSpec, true, false)
        } else {
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        }
        super.onMeasure(resolvedW, resolvedH)
    }

    private fun resolveSpec(spec: Int, match: Boolean, isWidth: Boolean): Int {
        val mode = MeasureSpec.getMode(spec)
        if (mode == MeasureSpec.EXACTLY) return spec
        val dm = resources.displayMetrics
        if (match) {
            // AT_MOST is bounded and safe for fillMaxWidth children.
            if (mode == MeasureSpec.AT_MOST) return spec
            val parentSize = (parent as? View)?.let { if (isWidth) it.width else it.height } ?: 0
            val fallback = if (parentSize > 0) parentSize else if (isWidth) {
                dm.widthPixels
            } else {
                dm.heightPixels
            }
            return MeasureSpec.makeMeasureSpec(fallback, MeasureSpec.EXACTLY)
        }
        if (mode == MeasureSpec.UNSPECIFIED) {
            val cap = if (isWidth) (320f * dm.density).toInt() else dm.heightPixels
            return MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST)
        }
        return spec
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

/**
 * Activity-scoped ViewTree owners for the plain platform Activities in this
 * build. Compose's window recomposer requires a ViewTreeLifecycleOwner on the
 * decor view; the lifecycle mirrors the Activity through
 * [Application.ActivityLifecycleCallbacks], so compositions pause/resume/stop
 * and dispose with their host Activity.
 */
private object LiquidActivityOwners : Application.ActivityLifecycleCallbacks {
    private val owners = WeakHashMap<Activity, LiquidActivityOwner>()
    private var registered = false

    fun install(activity: Activity) {
        if (owners[activity] != null) return
        if (!registered) {
            activity.application.registerActivityLifecycleCallbacks(this)
            registered = true
        }
        val owner = LiquidActivityOwner()
        owners[activity] = owner
        val decor = activity.window.decorView
        // Lifecycle 2.10 / SavedState 1.4 / Activity 1.13 expose these
        // view-tree setters as Java-only entry points that Kotlin hides as
        // internal, so install the tags reflectively.
        ViewTreeTags.set(decor, owner)
        // The Activity was already resumed before chrome was first requested
        // (rare, e.g. a late view rebuild): reflect that immediately.
        if (decor.isAttachedToWindow) owner.onActivityResumed()
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) {
        owners[activity]?.onActivityStarted()
    }

    override fun onActivityResumed(activity: Activity) {
        owners[activity]?.onActivityResumed()
    }

    override fun onActivityPaused(activity: Activity) {
        owners[activity]?.onActivityPaused()
    }

    override fun onActivityStopped(activity: Activity) {
        owners[activity]?.onActivityStopped()
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) {
        owners.remove(activity)?.onActivityDestroyed()
    }
}

private class LiquidActivityOwner :
    LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner, OnBackPressedDispatcherOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateController.savedStateRegistry
    override val viewModelStore: ViewModelStore = ViewModelStore()
    override val onBackPressedDispatcher: OnBackPressedDispatcher = OnBackPressedDispatcher()

    init {
        savedStateController.performAttach()
        // No stateful process recreation: all durable state lives in prefs
        // and the library/download stores, which reload from disk.
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    fun onActivityStarted() {
        if (lifecycleRegistry.currentState != Lifecycle.State.DESTROYED) {
            lifecycleRegistry.currentState = Lifecycle.State.STARTED
        }
    }

    fun onActivityResumed() {
        if (lifecycleRegistry.currentState != Lifecycle.State.DESTROYED) {
            lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        }
    }

    fun onActivityPaused() {
        if (lifecycleRegistry.currentState == Lifecycle.State.RESUMED) {
            lifecycleRegistry.currentState = Lifecycle.State.STARTED
        }
    }

    fun onActivityStopped() {
        if (lifecycleRegistry.currentState != Lifecycle.State.DESTROYED &&
            lifecycleRegistry.currentState != Lifecycle.State.CREATED &&
            lifecycleRegistry.currentState != Lifecycle.State.INITIALIZED
        ) {
            lifecycleRegistry.currentState = Lifecycle.State.CREATED
        }
    }

    fun onActivityDestroyed() {
        if (lifecycleRegistry.currentState != Lifecycle.State.DESTROYED) {
            lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        }
        viewModelStore.clear()
    }
}

private object ViewTreeTags {
    fun set(view: View, owner: LiquidActivityOwner) {
        invoke(
            "androidx.lifecycle.ViewTreeLifecycleOwner",
            view, owner, LifecycleOwner::class.java
        )
        invoke(
            "androidx.savedstate.ViewTreeSavedStateRegistryOwner",
            view, owner, SavedStateRegistryOwner::class.java
        )
        invoke(
            "androidx.lifecycle.ViewTreeViewModelStoreOwner",
            view, owner, ViewModelStoreOwner::class.java
        )
        invoke(
            "androidx.activity.ViewTreeOnBackPressedDispatcherOwner",
            view, owner, OnBackPressedDispatcherOwner::class.java
        )
    }

    private fun invoke(className: String, view: View, owner: Any, ownerType: Class<*>) {
        try {
            Class.forName(className)
                .getMethod("set", View::class.java, ownerType)
                .invoke(null, view, owner)
        } catch (t: Throwable) {
            throw IllegalStateException("Unable to install $className on the view tree", t)
        }
    }
}
