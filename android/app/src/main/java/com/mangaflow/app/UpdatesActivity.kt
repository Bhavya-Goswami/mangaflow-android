package com.mangaflow.app
import com.mangaflow.app.mihon.MihonAdapter
import com.mangaflow.app.mihon.MihonExtensionLoader

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.ImageButton
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView

class UpdatesActivity : Activity() {

    private data class UpdateRow(
        val manga: StoredManga,
        val newCount: Int,
        val total: Int,
        val failed: Boolean = false
    )

    private lateinit var list: ListView
    private lateinit var progress: ProgressBar
    private lateinit var empty: TextView
    private lateinit var status: TextView
    private lateinit var btnEmptyAction: Button
    private lateinit var adapter: UpdateAdapter

    private val rows = mutableListOf<UpdateRow>()
    private var widthCapBaseStart = -1
    private var widthCapBaseEnd = -1
    private var checking = false
    private val entrance = ItemEntrance()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyAppTheme()
        setContentView(R.layout.activity_updates)
        applySystemInsets()

        list = findViewById(R.id.list)
        applyTabletWidthCap()
        progress = findViewById(R.id.progress)
        empty = findViewById(R.id.empty)
        status = findViewById(R.id.status)
        btnEmptyAction = findViewById(R.id.btnEmptyAction)
        btnEmptyAction.text = getString(R.string.back_to_library)
        btnEmptyAction.pressScale()
        btnEmptyAction.setOnClickListener { finish() }

        adapter = UpdateAdapter()
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ ->
            val row = rows.getOrNull(position) ?: return@setOnItemClickListener
            startActivity(
                Intent(this, DetailsActivity::class.java).apply {
                    putExtra(DetailsActivity.EXTRA_SOURCE_ID, row.manga.sourceId)
                    putExtra(DetailsActivity.EXTRA_MANGA_URL, row.manga.url)
                    putExtra(DetailsActivity.EXTRA_TITLE, row.manga.title)
                    putExtra(DetailsActivity.EXTRA_COVER, row.manga.coverUrl)
                }
            )
        }
        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.btnRefresh).setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            check()
        }
        findViewById<ImageButton>(R.id.btnBack).pressScale(0.9f)
        findViewById<ImageButton>(R.id.btnRefresh).pressScale(0.9f)
        check()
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

    private fun check() {
        if (checking) return
        val allFavorites = App.library.favorites()
        val favorites = allFavorites.filter { !MihonAdapter.isMihonSource(it.sourceId) }
        rows.clear()
        entrance.reset()
        adapter.notifyDataSetChanged()
        if (favorites.isEmpty()) {
            if (allFavorites.isNotEmpty()) {
                empty.text = getString(R.string.mihon_updates_skipped)
            }
            empty.animateVisible(true)
            btnEmptyAction.visible(true)
            list.visible(false)
            status.visible(false)
            progress.visible(false)
            return
        }
        empty.animateVisible(false)
        btnEmptyAction.visible(false)
        list.visible(true)
        checking = true
        progress.visible(true)
        status.visible(true)
        status.text = getString(R.string.updates_checking, 0, favorites.size)
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        for (manga in favorites) {
            App.bg {
                val row = try {
                    val cached = Engine.details(manga.sourceId, manga.url).toCached(manga.sourceId)
                    App.prefs.recordSourceSuccess(manga.sourceId)
                    val total = cached.chapters.size
                    val newCount = if (manga.chapterCount > 0) {
                        (total - manga.chapterCount).coerceAtLeast(0)
                    } else {
                        0
                    }
                    if (!App.prefs.incognito) {
                        App.library.updateMeta(
                            manga.sourceId,
                            manga.url,
                            lastUpdated = cached.chapters.maxOfOrNull { it.uploadDate } ?: manga.lastUpdated,
                            chapterCount = total,
                            state = cached.info.state
                        )
                    }
                    UpdateRow(manga.copy(chapterCount = total), newCount, total)
                } catch (_: Throwable) {
                    App.prefs.recordSourceFailure(manga.sourceId)
                    UpdateRow(manga, 0, manga.chapterCount, failed = true)
                }
                val checked = done.incrementAndGet()
                App.ui {
                    rows.add(row)
                    rows.sortWith(
                        compareByDescending<UpdateRow> { it.newCount }
                            .thenBy { it.failed }
                            .thenByDescending { it.manga.lastUpdated }
                    )
                    adapter.notifyDataSetChanged()
                    if (checked == favorites.size) {
                        checking = false
                        progress.visible(false)
                        // Keep a final summary instead of hiding the status:
                        // how many titles were checked, what is new, and
                        // which sources could not be checked at all.
                        val newTitles = rows.count { it.newCount > 0 }
                        val newChapters = rows.sumOf { it.newCount }
                        val failedRows = rows.filter { it.failed }
                        val failedSources = failedRows
                            .map { prettySource(it.manga.sourceId) }
                            .distinct()
                        val summary = StringBuilder(getString(R.string.updates_checked_prefix, favorites.size))
                        summary.append(
                            when {
                                newChapters == 0 -> getString(R.string.updates_no_new)
                                newChapters == 1 -> getString(R.string.updates_one_new)
                                else -> getString(R.string.updates_new_summary, newChapters, newTitles)
                            }
                        )
                        if (failedRows.isNotEmpty()) {
                            if (failedSources.size <= 3) {
                                summary.append(getString(R.string.updates_couldnt_check_sources, failedSources.joinToString(", ")))
                            } else {
                                summary.append(
                                    getString(R.string.updates_couldnt_check_counts, failedRows.size, failedSources.size)
                                )
                            }
                        }
                        status.text = summary.toString()
                        status.visible(true)
                    } else {
                        status.text = getString(R.string.updates_checking, checked, favorites.size)
                    }
                }
            }
        }
    }

    private fun prettySource(id: String): String =
        MihonExtensionLoader.sourceById(id)?.name
            ?: id.substringAfter(':').lowercase()
                .replace('_', ' ')
                .replaceFirstChar { it.uppercase() }

    private inner class UpdateAdapter : BaseAdapter() {
        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): UpdateRow = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView
                ?: LayoutInflater.from(this@UpdatesActivity)
                    .inflate(R.layout.item_update, parent, false)
            val row = rows[position]
            entrance.apply(view, position)
            view.pressScale(0.98f)
            val title = view.findViewById<TextView>(R.id.title)
            title.text = row.manga.title
            title.setTextColor(
                if (row.newCount > 0) attrColor(R.attr.accent) else getColor(R.color.text)
            )
            val source = prettySource(row.manga.sourceId)
            val subtitle = view.findViewById<TextView>(R.id.subtitle)
            subtitle.text = when {
                row.failed -> getString(R.string.updates_couldnt_check_source, source)
                row.newCount > 0 -> getString(R.string.updates_new, row.newCount) + " · " + source
                else -> getString(R.string.updates_uptodate) + " · " + source
            }
            subtitle.setTextColor(
                if (row.failed) attrColor(R.attr.warn) else getColor(R.color.faint)
            )
            val badge = view.findViewById<TextView>(R.id.badge)
            badge.visible(row.newCount > 0)
            badge.text = "+${row.newCount}"
            CoverResolver.load(
                row.manga.sourceId,
                row.manga.url,
                row.manga.title,
                row.manga.coverUrl,
                view.findViewById(R.id.cover)
            )
            return view
        }
    }
}
