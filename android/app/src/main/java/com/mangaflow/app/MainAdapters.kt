package com.mangaflow.app

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.nyora.hasan72341.shared.model.Manga

data class HistoryRow(
    val manga: StoredManga,
    val subtitle: String,
    val chapterId: String,
    val chapterUrl: String,
    val chapterTitle: String,
    val page: Int,
    val total: Int = 0,
    val updatedAt: Long = 0L
)

data class SeriesRow(
    val manga: StoredManga,
    val entries: List<DownloadEntry>
)

data class BrowseRow(
    val manga: Manga,
    val sourceId: String
)

/** Library/grid + list progress: stored chapter progress wins, else page progress. */
fun progressPercent(manga: StoredManga, page: Int = -1, total: Int = 0): Int? {
    if (manga.chapterCount > 0 && manga.readCount > 0) {
        val pct = manga.readCount * 100 / manga.chapterCount
        if (pct > 0) return pct.coerceIn(0, 100)
    }
    if (total > 0 && page >= 0) {
        return ((page + 1) * 100 / total).coerceIn(0, 100)
    }
    return null
}

/** Relative time for history rows, using the shared time_* strings. */
private fun relativeTime(context: Context, updatedAt: Long): String {
    if (updatedAt <= 0L) return ""
    val diff = System.currentTimeMillis() - updatedAt
    if (diff < 60_000L) return context.getString(R.string.time_just_now)
    val minutes = diff / 60_000L
    if (minutes < 60L) return context.getString(R.string.time_minutes_ago, minutes)
    val hours = minutes / 60L
    if (hours < 24L) return context.getString(R.string.time_hours_ago, hours)
    return context.getString(R.string.time_days_ago, hours / 24L)
}

private fun itemKey(sourceId: String, url: String) = "$sourceId|$url"

/** Tablet column floor mirroring MainActivity.effectiveColumns (must match its chunking). */
private fun effectiveBrowseColumns(context: Context): Int {
    val widthDp = context.resources.configuration.screenWidthDp
    val basisDp = if (widthDp >= 840) {
        widthDp - (if (widthDp >= 600) 124 else 0) - 400
    } else {
        widthDp
    }
    val floor = when {
        basisDp >= 1000 -> 5
        basisDp >= 600 -> 4
        else -> 2
    }
    val result = maxOf(App.prefs.browseColumns, floor).coerceAtMost(5)
    return if (basisDp < 600) result.coerceAtMost(3) else result
}

class LibraryAdapter(
    private val context: Context,
    private val items: List<StoredManga>,
    private val historyMap: Map<String, HistoryEntry>,
    private val entrance: ItemEntrance,
    private val applyCoverHeight: (cell: View, columns: Int, spacingDp: Int) -> Unit,
    private val onOptions: (StoredManga) -> Unit
) : BaseAdapter() {
    override fun getCount(): Int = items.size
    override fun getItem(position: Int): StoredManga = items[position]
    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView
            ?: LayoutInflater.from(context).inflate(R.layout.item_library_grid, parent, false)
        val manga = items[position]
        entrance.apply(view, position)
        view.pressScale(0.97f)
        applyCoverHeight(view, App.prefs.libraryColumns, 14)
        view.findViewById<TextView>(R.id.title).text = manga.title
        val author = view.findViewById<TextView>(R.id.subtitle)
        // Rescue hint for dead sources; the base text stays author-gated as before.
        val failing = App.prefs.isSourceFailing(manga.sourceId)
        val baseAuthor = if (App.prefs.showAuthors) manga.author else ""
        author.text = when {
            failing && baseAuthor.isNotBlank() ->
                baseAuthor + " · " + context.getString(R.string.source_unavailable)
            failing -> context.getString(R.string.source_unavailable)
            else -> baseAuthor
        }
        author.setTextColor(
            if (failing) context.attrColor(R.attr.warn) else context.getColor(R.color.faint)
        )
        author.visible(author.text.isNotBlank())
        CoverResolver.load(
            manga.sourceId,
            manga.url,
            manga.title,
            manga.coverUrl,
            view.findViewById(R.id.cover)
        )

        val badge = view.findViewById<TextView>(R.id.badge)
        val history = historyMap[itemKey(manga.sourceId, manga.url)]
        val pct = progressPercent(manga, history?.page ?: -1, history?.total ?: 0)
        if (App.prefs.showProgressBadges && pct != null && pct > 0) {
            badge.text = "$pct%"
            badge.visible(true)
        } else {
            badge.visible(false)
        }
        view.rowAction(context.getString(R.string.more)) { onOptions(manga) }
        return view
    }
}

class LibraryListAdapter(
    private val context: Context,
    private val items: List<StoredManga>,
    private val historyMap: Map<String, HistoryEntry>,
    private val entrance: ItemEntrance,
    private val onOptions: (StoredManga) -> Unit,
    private val onResume: (HistoryEntry) -> Unit,
    private val onMoveToShelf: (StoredManga) -> Unit,
    private val onTransfer: (StoredManga) -> Unit,
    private val onUnfavorite: (StoredManga) -> Unit
) : BaseAdapter() {
    override fun getCount(): Int = items.size
    override fun getItem(position: Int): StoredManga = items[position]
    override fun getItemId(position: Int): Long = position.toLong()

    /** Source display names, resolved once per list build (catalog lookup). */
    private val sourceNames: Map<String, String> = items.map { it.sourceId }
        .distinct()
        .associateWith { id -> runCatching { Engine.sourceName(id) }.getOrDefault("").uppercase() }

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView
            ?: LayoutInflater.from(context).inflate(R.layout.item_library_list, parent, false)
        val manga = items[position]
        entrance.apply(view, position)
        view.pressScale(0.97f)
        // Card top slot: the source name as a micro caps label (reference set:
        // the tiny owner/category label above a card's title). Resolved once
        // per adapter, and only displayed by the lite row.
        view.findViewById<TextView>(R.id.sourceLabel)?.let { label ->
            val name = sourceNames[manga.sourceId].orEmpty()
            label.text = name
            label.visible(name.isNotBlank())
        }
        view.findViewById<TextView>(R.id.title).text = manga.title
        val history = historyMap[itemKey(manga.sourceId, manga.url)]
        val subtitle = view.findViewById<TextView>(R.id.subtitle)
        val authorBase = if (App.prefs.showAuthors) manga.author else ""
        val baseSubtitle = if (history != null) {
            history.chapterTitle.ifBlank { authorBase }
        } else {
            authorBase
        }
        val failing = App.prefs.isSourceFailing(manga.sourceId)
        subtitle.text = when {
            failing && baseSubtitle.isNotBlank() ->
                baseSubtitle + " · " + context.getString(R.string.source_unavailable)
            failing -> context.getString(R.string.source_unavailable)
            else -> baseSubtitle
        }
        subtitle.setTextColor(
            if (failing) context.attrColor(R.attr.warn) else context.getColor(R.color.faint)
        )
        subtitle.visible(subtitle.text.isNotBlank())
        val bar = view.findViewById<ProgressBar>(R.id.bar)
        val pct = progressPercent(
            manga,
            historyMap[itemKey(manga.sourceId, manga.url)]?.page ?: -1,
            historyMap[itemKey(manga.sourceId, manga.url)]?.total ?: 0
        )
        if (App.prefs.showProgressBadges && pct != null && pct > 0) {
            bar.progress = pct
            bar.visible(true)
        } else {
            bar.progress = 0
            bar.visible(false)
        }
        val time = view.findViewById<TextView>(R.id.time)
        time.text = history?.updatedAt?.asRelativeTime().orEmpty()
        time.visible(time.text.isNotBlank())
        // Dot-matrix percent in the tabular right column (lite row grammar).
        // Null-safe: the standard layout keeps its own arrangement.
        view.findViewById<TextView>(R.id.pctText)?.let { pctView ->
            val show = App.prefs.showProgressBadges && pct != null && pct > 0
            pctView.text = if (show) "$pct" else ""
            pctView.visible(show)
        }
        CoverResolver.load(
            manga.sourceId,
            manga.url,
            manga.title,
            manga.coverUrl,
            view.findViewById(R.id.cover)
        )
        view.findViewById<ImageButton>(R.id.btnOverflow).setOnClickListener { onOptions(manga) }
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (failing) {
            actions.add(context.getString(R.string.transfer_action) to { onTransfer(manga) })
        }
        history?.let { entry ->
            actions.add(context.getString(R.string.resume) to { onResume(entry) })
        }
        actions.add(context.getString(R.string.move_to_shelf) to { onMoveToShelf(manga) })
        actions.add(context.getString(R.string.unfavorite) to { onUnfavorite(manga) })
        view.rowActions(*actions.toTypedArray())
        return view
    }
}

class BrowseRowAdapter(
    private val context: Context,
    private val rows: List<List<BrowseRow>>,
    private val entrance: ItemEntrance,
    private val isMultiSearch: () -> Boolean,
    private val prettySource: (String) -> String,
    private val applyCoverHeight: (cell: View, columns: Int, spacingDp: Int) -> Unit,
    private val onOpen: (BrowseRow) -> Unit,
    private val onOptions: (BrowseRow) -> Unit
) : BaseAdapter() {
    override fun getCount(): Int = rows.size
    override fun getItem(position: Int): List<BrowseRow> = rows[position]
    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView
            ?: LayoutInflater.from(context).inflate(R.layout.item_browse_row, parent, false)
        val container = view as ViewGroup
        val columns = effectiveBrowseColumns(context)
        if (container.childCount != columns) {
            container.removeAllViews()
            for (i in 0 until columns) {
                val cell = LayoutInflater.from(context)
                    .inflate(R.layout.item_manga, container, false)
                val lp = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f
                )
                if (i > 0) lp.marginStart = context.dp(12)
                container.addView(cell, lp)
            }
        }
        val row = rows.getOrNull(position) ?: emptyList()
        for (i in 0 until columns) {
            val cell = container.getChildAt(i)
            val item = row.getOrNull(i)
            if (item == null) {
                cell.visibility = View.INVISIBLE
                cell.isClickable = false
                cell.setOnClickListener(null)
                cell.setOnLongClickListener(null)
                cell.findViewById<ImageView>(R.id.cover).setImageDrawable(null)
                continue
            }
            cell.visibility = View.VISIBLE
            cell.isClickable = true
            applyCoverHeight(cell, columns, 12)
            entrance.apply(cell, position * columns + i)
            cell.pressScale(0.97f)
            val manga = item.manga
            cell.findViewById<TextView>(R.id.title).text = manga.title
            val subtitle = cell.findViewById<TextView>(R.id.subtitle)
            val author = manga.authors.firstOrNull().orEmpty()
            subtitle.text = author
            subtitle.visible(author.isNotBlank() && App.prefs.showAuthors)
            val badge = cell.findViewById<TextView>(R.id.sourceBadge)
            val showBadge = isMultiSearch() && App.prefs.showSourceBadges
            badge.visible(showBadge)
            if (showBadge) badge.text = prettySource(item.sourceId)
            CoverResolver.loadManga(item.sourceId, manga, cell.findViewById(R.id.cover))
            cell.setOnClickListener { onOpen(item) }
            cell.setOnLongClickListener {
                onOptions(item)
                true
            }
            cell.rowAction(context.getString(R.string.more)) { onOptions(item) }
        }
        return view
    }
}

class HistoryAdapter(
    private val context: Context,
    private val rows: List<HistoryRow>,
    private val entrance: ItemEntrance,
    private val onRemove: (HistoryRow) -> Unit
) : BaseAdapter() {
    override fun getCount(): Int = rows.size
    override fun getItem(position: Int): HistoryRow = rows[position]
    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView
            ?: LayoutInflater.from(context).inflate(R.layout.item_library, parent, false)
        val row = rows[position]
        entrance.apply(view, position)
        view.pressScale(0.97f)
        view.findViewById<TextView>(R.id.title).text = row.manga.title
        view.findViewById<TextView>(R.id.subtitle).text = row.subtitle
        CoverResolver.load(
            row.manga.sourceId,
            row.manga.url,
            row.manga.title,
            row.manga.coverUrl,
            view.findViewById(R.id.cover)
        )
        val bar = view.findViewById<ProgressBar>(R.id.bar)
        bar.progress = if (row.total > 0) {
            ((row.page + 1) * 100 / row.total).coerceIn(0, 100)
        } else {
            0
        }
        bar.visibility = if (row.total > 0) View.VISIBLE else View.INVISIBLE
        val time = view.findViewById<TextView>(R.id.time)
        time.text = relativeTime(context, row.updatedAt)
        time.visibility = if (row.updatedAt > 0L) View.VISIBLE else View.INVISIBLE
        val action = view.findViewById<Button>(R.id.action)
        action.text = context.getString(R.string.delete)
        action.visible(true)
        action.setOnClickListener { onRemove(row) }
        view.rowAction(context.getString(R.string.remove_from_history)) { onRemove(row) }
        return view
    }
}

class DownloadsAdapter(
    private val context: Context,
    private val rows: List<SeriesRow>,
    private val entrance: ItemEntrance,
    private val onDelete: (SeriesRow) -> Unit
) : BaseAdapter() {
    override fun getCount(): Int = rows.size
    override fun getItem(position: Int): SeriesRow = rows[position]
    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView
            ?: LayoutInflater.from(context).inflate(R.layout.item_download_series, parent, false)
        val row = rows[position]
        entrance.apply(view, position)
        view.pressScale(0.97f)
        view.findViewById<TextView>(R.id.title).text = row.manga.title
        val latest = row.entries.maxOfOrNull { it.createdAt } ?: 0L
        val whenText = latest.asRelativeTime()
        view.findViewById<TextView>(R.id.subtitle).text = buildString {
            append(context.getString(R.string.download_series_count, row.entries.size))
            if (whenText.isNotBlank()) append(" · ").append(whenText)
            val pages = row.entries.sumOf { it.count }
            if (pages > 0) {
                append(" · ").append(context.getString(R.string.downloads_pages, pages))
            }
        }
        CoverResolver.load(
            row.manga.sourceId,
            row.manga.url,
            row.manga.title,
            row.manga.coverUrl,
            view.findViewById(R.id.cover)
        )

        val action = view.findViewById<ImageButton>(R.id.action)
        action.setOnClickListener { onDelete(row) }
        action.pressScale(0.9f)
        view.rowAction(context.getString(R.string.delete)) { onDelete(row) }
        return view
    }
}
