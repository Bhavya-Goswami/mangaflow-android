package com.mangaflow.app
import com.mangaflow.app.mihon.MihonAdapter
import com.mangaflow.app.mihon.MihonExtensionLoader

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import com.nyora.hasan72341.shared.model.MangaSource

class SourceActivity : Activity() {

    private lateinit var list: ListView
    private lateinit var progress: ProgressBar
    private lateinit var count: TextView
    private lateinit var empty: TextView
    private lateinit var btnNsfw: Button
    private lateinit var adapter: SourceAdapter

    private data class PickerSource(
        val id: String, val name: String, val lang: String,
        val isNsfw: Boolean, val engineLabel: String, val mihon: Boolean
    )

    private var all: List<PickerSource> = emptyList()
    private val shown = mutableListOf<PickerSource>()
    private var filter = ""
    private var widthCapBaseStart = -1
    private var widthCapBaseEnd = -1
    private var pickMode = false
    private var lite = false
    private val entrance = ItemEntrance()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyAppTheme()
        setContentView(R.layout.activity_source)
        applySystemInsets()

        lite = resources.getBoolean(R.bool.lite_enabled)
        list = findViewById(R.id.list)
        applyTabletWidthCap()
        progress = findViewById(R.id.progress)
        count = findViewById(R.id.count)
        empty = findViewById(R.id.empty)
        btnNsfw = findViewById(R.id.btnNsfw)
        val input = findViewById<EditText>(R.id.filter)

        // Source picking only serves migration/transfer, which is out of Lite scope.
        pickMode = !lite && intent.getBooleanExtra(EXTRA_PICK_MODE, false)
        if (pickMode) {
            findViewById<TextView>(R.id.title).text = getString(R.string.migrate_pick_target)
        }

        adapter = SourceAdapter()
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ ->
            val source = shown.getOrNull(position) ?: return@setOnItemClickListener
            if (pickMode) {
                setResult(RESULT_OK, Intent().putExtra(EXTRA_PICKED_SOURCE, source.id))
                finish()
                return@setOnItemClickListener
            }
            App.prefs.sourceId = source.id
            window.decorView.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            setResult(RESULT_OK)
            finish()
        }

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.btnBack).pressScale(0.9f)
        btnNsfw.pressScale()
        updateNsfwButton()
        btnNsfw.setOnClickListener {
            App.prefs.nsfw = !App.prefs.nsfw
            updateNsfwButton()
            applyFilter()
        }

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filter = s?.toString()?.trim().orEmpty()
                applyFilter()
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })

        load()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        applyTabletWidthCap()
    }

    /**
     * Tablet: cap the list at ~680dp wide by padding it symmetrically.
     * No-op at <=680dp; original padding is restored when the width drops
     * back (activities handle configChanges without recreation).
     */
    private fun applyTabletWidthCap() {
        if (!::list.isInitialized) return
        val widthDp = resources.configuration.screenWidthDp
        if (widthCapBaseStart < 0) {
            widthCapBaseStart = list.paddingStart
            widthCapBaseEnd = list.paddingEnd
            if (widthDp <= 680) return
        }
        val cap = if (widthDp > 680) dp((widthDp - 680) / 2) else 0
        list.setPaddingRelative(
            maxOf(widthCapBaseStart, cap),
            list.paddingTop,
            maxOf(widthCapBaseEnd, cap),
            list.paddingBottom
        )
    }

    private fun updateNsfwButton() {
        val on = App.prefs.nsfw
        btnNsfw.setText(if (on) R.string.nsfw_on else R.string.nsfw_off)
        btnNsfw.setBackgroundResource(
            if (on) R.drawable.bg_chip_active else R.drawable.bg_chip
        )
        btnNsfw.setTextColor(
            if (on) attrColor(R.attr.on_primary_container) else getColor(R.color.muted)
        )
    }

    private fun load() {
        progress.visible(true)
        App.bg {
            val outcome = try {
                val parserSources = Engine.catalog.map {
                    PickerSource(it.id, it.name, it.lang, it.isNsfw, it.engine.name, false)
                }
                val mihonSources = if (resources.getBoolean(R.bool.mihon_enabled)) {
                    runCatching { MihonExtensionLoader.loadAll(this@SourceActivity) }
                        .getOrDefault(emptyList())
                        .filter { !pickMode }
                        .map {
                            PickerSource(it.id, it.name, it.lang, false, "Mihon", true)
                        }
                } else {
                    emptyList()
                }
                Result.success(parserSources + mihonSources)
            } catch (t: Throwable) {
                Result.failure(t)
            }
            App.ui {
                progress.visible(false)
                outcome.onSuccess {
                    all = it.sortedWith(compareBy({ src -> src.lang }, { src -> src.name.lowercase() }))
                    applyFilter()
                }.onFailure {
                    toast(getString(R.string.error) + ": " + (it.message ?: ""))
                }
            }
        }
    }

    private fun applyFilter() {
        shown.clear()
        val needle = filter.lowercase()
        val nsfw = App.prefs.nsfw
        for (source in all) {
            if (!nsfw && source.isNsfw) continue
            if (needle.isNotEmpty()) {
                val haystack = source.name.lowercase() + " " + source.lang.lowercase() + " " + source.id.lowercase()
                if (!haystack.contains(needle)) continue
            }
            shown.add(source)
        }
        if (lite) {
            shown.sortWith(
                compareBy<PickerSource> { it.lang }
                    .thenBy { it.name.lowercase() }
            )
        } else {
            val pins = App.prefs.pinnedSources.toSet()
            shown.sortWith(
                compareByDescending<PickerSource> { it.id in pins }
                    .thenBy { it.lang }
                    .thenBy { it.name.lowercase() }
            )
        }
        entrance.reset()
        adapter.notifyDataSetChanged()
        count.text = getString(R.string.source_count, shown.size)
        empty.animateVisible(shown.isEmpty() && all.isNotEmpty())
    }

    private fun relativeAgo(atMs: Long): String {
        val diff = System.currentTimeMillis() - atMs
        if (diff < 60_000L) return getString(R.string.time_just_now)
        val minutes = diff / 60_000L
        if (minutes < 60L) return getString(R.string.time_minutes_ago, minutes)
        val hours = minutes / 60L
        if (hours < 24L) return getString(R.string.time_hours_ago, hours)
        return getString(R.string.time_days_ago, hours / 24L)
    }

    private inner class SourceAdapter : BaseAdapter() {
        override fun getCount(): Int = shown.size
        override fun getItem(position: Int): PickerSource = shown[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView
                ?: LayoutInflater.from(this@SourceActivity).inflate(R.layout.item_source, parent, false)
            val source = shown[position]
            entrance.apply(view, position)
            view.pressScale(0.98f)
            val name = view.findViewById<TextView>(R.id.name)
            val meta = view.findViewById<TextView>(R.id.meta)

            val current = source.id == App.prefs.sourceId
            name.text = source.name + if (current) "  ✓" else ""
            name.setTextColor(if (current) attrColor(R.attr.accent) else getColor(R.color.text))

            val parts = mutableListOf<String>()
            if (source.lang.orEmpty().isNotBlank()) parts.add(source.lang.uppercase())
            // Lite keeps the row barebones: no engine labels, health badges or pins.
            if (!lite) parts.add(source.engineLabel)
            if (source.isNsfw) parts.add("NSFW")
            if (current) parts.add(getString(R.string.source_current))
            if (!lite) {
                val health = App.prefs.sourceHealth(source.id)
                if (health.failing) {
                    parts.add(
                        if (health.lastSuccessAt > 0L) {
                            getString(R.string.health_failing_last_ok, relativeAgo(health.lastSuccessAt))
                        } else {
                            getString(R.string.health_failing)
                        }
                    )
                } else if (health.lastSuccessAt > 0L) {
                    parts.add(getString(R.string.health_ok, relativeAgo(health.lastSuccessAt)))
                }
            }
            val pinned = !lite && source.id in App.prefs.pinnedSources
            if (pinned) parts.add(getString(R.string.source_pinned))
            meta.text = parts.joinToString(" · ")
            meta.visible(!lite || parts.isNotEmpty())

            val pin = view.findViewById<ImageButton>(R.id.pin)
            if (lite) {
                pin.visible(false)
            } else {
                pin.visible(true)
                pin.setColorFilter(if (pinned) attrColor(R.attr.accent) else getColor(R.color.faint))
                pin.setBackgroundResource(
                    if (pinned) R.drawable.bg_icon_button_active else R.drawable.bg_icon_button
                )
                pin.contentDescription =
                    getString(if (pinned) R.string.source_pinned else R.string.pin_source_action)
                pin.pressScale(0.9f)
                fun togglePin() {
                    val added = App.prefs.togglePinned(source.id)
                    pin.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    toast(getString(if (added) R.string.pin_added else R.string.pin_removed))
                    applyFilter()
                }
                pin.setOnClickListener { togglePin() }
                view.rowAction(getString(R.string.pin_source_action)) { togglePin() }
            }
            return view
        }
    }

    companion object {
        const val EXTRA_PICK_MODE = "pick_mode"
        const val EXTRA_PICKED_SOURCE = "picked_source_id"
    }
}
