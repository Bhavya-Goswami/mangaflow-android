package com.mangaflow.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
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

class DownloadQueueActivity : Activity() {

    private lateinit var list: ListView
    private lateinit var empty: TextView
    private lateinit var summary: TextView
    private lateinit var overallBar: ProgressBar
    private lateinit var btnRetryAll: Button
    private lateinit var btnPauseAll: Button
    private lateinit var btnClear: ImageButton
    private lateinit var btnEmptyAction: Button
    private lateinit var adapter: QueueAdapter
    private var widthCapBaseStart = -1
    private var widthCapBaseEnd = -1
    private val tasks = mutableListOf<QueueTask>()

    private val queueListener: () -> Unit = { reload() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyAppTheme()
        setContentView(R.layout.activity_download_queue)
        applySystemInsets()

        list = findViewById(R.id.list)
        applyTabletWidthCap()
        empty = findViewById(R.id.empty)
        summary = findViewById(R.id.summary)
        overallBar = findViewById(R.id.overallBar)
        btnRetryAll = findViewById(R.id.btnRetryAll)
        btnPauseAll = findViewById(R.id.btnPauseAll)
        btnPauseAll.pressScale()
        btnPauseAll.setOnClickListener {
            it.tickHaptic()
            App.queue.setPaused(!App.queue.paused)
            reload()
        }
        btnClear = findViewById(R.id.btnClear)
        btnEmptyAction = findViewById(R.id.btnEmptyAction)
        btnEmptyAction.text = getString(R.string.back_to_library)
        btnEmptyAction.pressScale()
        btnEmptyAction.setOnClickListener { finish() }

        adapter = QueueAdapter()
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ ->
            val task = tasks.getOrNull(position) ?: return@setOnItemClickListener
            startActivity(
                Intent(this, DetailsActivity::class.java).apply {
                    putExtra(DetailsActivity.EXTRA_SOURCE_ID, task.sourceId)
                    putExtra(DetailsActivity.EXTRA_MANGA_URL, task.mangaUrl)
                    putExtra(DetailsActivity.EXTRA_TITLE, task.mangaTitle)
                    putExtra(DetailsActivity.EXTRA_COVER, task.coverUrl)
                }
            )
        }

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.btnBack).pressScale(0.9f)
        btnClear.setOnClickListener { confirmClearFinished() }
        btnClear.pressScale(0.9f)
        btnRetryAll.pressScale()
        btnRetryAll.setOnClickListener {
            it.tickHaptic()
            for (task in tasks.filter { it.status == DownloadQueue.FAILED }) {
                App.queue.retry(task.key)
            }
            reload()
        }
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

    override fun onResume() {
        super.onResume()
        App.queue.addListener(queueListener)
        applyTabletWidthCap()
        reload()
    }

    override fun onPause() {
        super.onPause()
        App.queue.removeListener(queueListener)
    }

    private fun confirmClearFinished() {
        val failed = tasks.count { it.status == DownloadQueue.FAILED }
        if (tasks.none {
                it.status == DownloadQueue.DONE ||
                    it.status == DownloadQueue.FAILED ||
                    it.status == DownloadQueue.CANCELED
            }
        ) return
        val run = {
            App.queue.clearFinished()
            toast(getString(R.string.queue_finished_cleared))
            reload()
        }
        // clearFinished() also drops FAILED rows, which removes their retry
        // entry — confirm that case when the user asked for confirmations.
        if (failed == 0 || !App.prefs.confirmDelete) {
            run()
            return
        }
        val failedLabel = if (failed == 1) getString(R.string.queue_failed_one) else getString(R.string.queue_failed_many, failed)
        AlertDialog.Builder(this)
            .setTitle(R.string.clear_finished)
            .setMessage(
                getString(R.string.queue_clear_failed_confirm, failedLabel)
            )
            .setPositiveButton(R.string.clear_finished) { _, _ -> run() }
            .setNegativeButton(R.string.cancel, null)
            .show().withBlurBehind()
    }

    private fun cancelTask(task: QueueTask, tickView: View) {
        if (task.status == DownloadQueue.ACTIVE && App.prefs.confirmDelete) {
            AlertDialog.Builder(this)
                .setTitle(R.string.queue_remove)
                .setMessage(R.string.queue_stop_active_confirm)
                .setPositiveButton(R.string.queue_remove) { _, _ ->
                    App.queue.cancel(task.key)
                    tickView.tickHaptic()
                    reload()
                }
                .setNegativeButton(R.string.cancel, null)
                .show().withBlurBehind()
            return
        }
        App.queue.cancel(task.key)
        tickView.tickHaptic()
        reload()
    }

    private var lastEntranceSignature: String? = null

    private fun reload() {
        val snapshot = App.queue.snapshot()
        val signature = snapshot.joinToString("\n") { "${it.key}:${it.status}" }
        if (signature != lastEntranceSignature) {
            lastEntranceSignature = signature
            entrance.reset()
        }
        tasks.clear()
        tasks.addAll(snapshot)
        adapter.notifyDataSetChanged()

        empty.animateVisible(tasks.isEmpty())
        btnEmptyAction.visible(tasks.isEmpty())
        list.visible(tasks.isNotEmpty())
        btnRetryAll.visible(tasks.any { it.status == DownloadQueue.FAILED })
        btnPauseAll.visible(tasks.isNotEmpty())
        btnPauseAll.text = getString(
            if (App.queue.paused) R.string.queue_resume_all else R.string.queue_pause_all
        )
        btnClear.visible(tasks.any {
            it.status == DownloadQueue.DONE ||
                it.status == DownloadQueue.FAILED ||
                it.status == DownloadQueue.CANCELED
        })

        val pending = tasks.count { it.status == DownloadQueue.PENDING }
        val active = tasks.firstOrNull { it.status == DownloadQueue.ACTIVE }
        val failed = tasks.count { it.status == DownloadQueue.FAILED }
        val done = tasks.count { it.status == DownloadQueue.DONE }
        val canceled = tasks.count { it.status == DownloadQueue.CANCELED }
        val parts = mutableListOf<String>()
        if (pending + (if (active != null) 1 else 0) > 0) {
            parts.add(getString(R.string.queue_summary, pending, if (active != null) 1 else 0))
        }
        if (failed > 0) parts.add(getString(R.string.queue_failed_count, failed))
        if (done > 0) parts.add(getString(R.string.queue_done_count, done))
        if (canceled > 0) parts.add(getString(R.string.queue_canceled_count, canceled))
        summary.text = when {
            parts.isNotEmpty() -> parts.joinToString(" · ")
            tasks.isNotEmpty() -> getString(R.string.queue_all_finished)
            else -> ""
        }
        overallBar.visible(active != null)
        overallBar.progress = if (active != null && active.total > 0) {
            (active.done * 100 / active.total).coerceIn(0, 100)
        } else {
            0
        }
    }

    private val entrance = ItemEntrance()

    private inner class QueueAdapter : BaseAdapter() {
        override fun getCount(): Int = tasks.size
        override fun getItem(position: Int): QueueTask = tasks[position]
        override fun getItemId(position: Int): Long = tasks[position].key.hashCode().toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView
                ?: LayoutInflater.from(this@DownloadQueueActivity)
                    .inflate(R.layout.item_queue, parent, false)
            val task = tasks[position]
            entrance.apply(view, position)

            view.findViewById<TextView>(R.id.title).text = task.mangaTitle
            view.findViewById<TextView>(R.id.chapter).text = task.chapterTitle
            CoverResolver.load(
                task.sourceId,
                task.mangaUrl,
                task.mangaTitle,
                task.coverUrl,
                view.findViewById(R.id.cover)
            )

            val percent = when {
                task.status == DownloadQueue.DONE -> 100
                task.total > 0 -> (task.done * 100 / task.total).coerceIn(0, 100)
                else -> 0
            }
            view.findViewById<ProgressBar>(R.id.bar).progress = percent

            val statusColor = when (task.status) {
                DownloadQueue.FAILED -> attrColor(R.attr.warn)
                DownloadQueue.DONE -> getColor(R.color.muted)
                DownloadQueue.PENDING -> getColor(R.color.faint)
                else -> attrColor(R.attr.accent)
            }
            val status = view.findViewById<TextView>(R.id.status)
            status.text = when (task.status) {
                DownloadQueue.ACTIVE -> if (task.total > 0) {
                    getString(R.string.queue_progress, task.done, task.total)
                } else {
                    getString(R.string.loading)
                }
                DownloadQueue.PENDING -> getString(R.string.queue_waiting)
                DownloadQueue.DONE -> getString(R.string.queue_done)
                DownloadQueue.FAILED -> if (task.error.isBlank()) {
                    getString(R.string.queue_failed_label)
                } else {
                    getString(R.string.queue_failed, task.error)
                }
                else -> getString(R.string.queue_canceled)
            }
            status.setTextColor(statusColor)
            view.findViewById<View>(R.id.dot).backgroundTintList =
                ColorStateList.valueOf(statusColor)

            val percentText = view.findViewById<TextView>(R.id.percent)
            percentText.visible(task.status == DownloadQueue.ACTIVE && task.total > 0)
            percentText.text = "$percent%"

            val up = view.findViewById<ImageButton>(R.id.btnUp)
            val down = view.findViewById<ImageButton>(R.id.btnDown)
            val action = view.findViewById<ImageButton>(R.id.btnAction)

            val pending = task.status == DownloadQueue.PENDING
            up.visible(pending)
            down.visible(pending)
            up.setOnClickListener { App.queue.move(task.key, -1) }
            down.setOnClickListener { App.queue.move(task.key, 1) }
            up.pressScale(0.9f)
            down.pressScale(0.9f)
            action.pressScale(0.9f)

            val retry = task.status == DownloadQueue.FAILED
            action.setImageResource(if (retry) R.drawable.ic_refresh else R.drawable.ic_clear)
            action.setColorFilter(
                if (retry) attrColor(R.attr.accent) else getColor(R.color.muted)
            )
            action.contentDescription = getString(
                if (retry) R.string.queue_retry else R.string.queue_remove
            )
            action.setOnClickListener {
                if (retry) {
                    App.queue.retry(task.key)
                    it.tickHaptic()
                    reload()
                } else {
                    cancelTask(task, it)
                }
            }
            return view
        }
    }
}