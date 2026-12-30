package com.mangaflow.app
import com.mangaflow.app.mihon.MihonAdapter
import com.mangaflow.app.mihon.MihonExtensionLoader

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * One chapter waiting to be downloaded. Tasks are persisted so the queue
 * survives app restarts, and [status]/[done]/[total] update live while the
 * single worker thread downloads them one at a time.
 */
data class QueueTask(
    val sourceId: String,
    val mangaUrl: String,
    val mangaTitle: String,
    @Volatile var coverUrl: String,
    val chapterId: String,
    val chapterUrl: String,
    val chapterTitle: String,
    val number: Float = 0f,
    val volume: Int = 0,
    val chapterIndex: Int = 0,
    val addedAt: Long = System.currentTimeMillis(),
    @Volatile var status: String = DownloadQueue.PENDING,
    @Volatile var done: Int = 0,
    @Volatile var total: Int = 0,
    @Volatile var error: String = "",
    /**
     * Directory name (under the downloads root) holding this task's page
     * files. Persisted so a FAILED task retries into the same directory and
     * resumes instead of starting over; empty until the first attempt.
     */
    @Volatile var dirName: String = ""
) {
    val key: String get() = "$sourceId|$chapterId"

    fun toRef(): ChapterRef = ChapterRef(
        id = chapterId,
        url = chapterUrl,
        title = chapterTitle,
        number = number,
        volume = volume,
        index = chapterIndex
    )
}

/**
 * Global, persistent download queue. A single worker fetches page lists and
 * images in FIFO order; the user can reorder pending tasks, cancel them, or
 * retry failures from the Downloads tab.
 */
class DownloadQueue(context: Context) {

    private val file = File(context.filesDir, "download_queue.json")
    private val pausePrefs =
        context.getSharedPreferences("download_queue_state", Context.MODE_PRIVATE)
    private val lock = Any()
    private val tasks = mutableListOf<QueueTask>()

    /** Chapter dirs claimed by a series transfer; the worker must not
     *  delete them as cancel cleanup. Guarded by [lock]. */
    private val keepDirs = mutableSetOf<String>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile
    private var running = false

    /** Global pause: the active chapter finishes, then the worker stops
     *  picking new tasks until resumed. Persisted across restarts. */
    @Volatile
    var paused: Boolean = pausePrefs.getBoolean("paused", false)
        private set

    // notifyChanged throttle state; guarded by lock. Initialised 250ms in
    // the past so the first notification is never throttled.
    private var lastNotifyElapsed: Long = -250L
    private var notifyTrailingPending = false
    private val notifyTrailingRunnable = Runnable {
        synchronized(lock) {
            notifyTrailingPending = false
            lastNotifyElapsed = SystemClock.uptimeMillis()
        }
        dispatchNotify()
    }

    init {
        load()
        synchronized(lock) {
            // An ACTIVE task was interrupted by a crash/kill; run it again.
            tasks.forEach { if (it.status == ACTIVE) it.status = PENDING }
            persistLocked()
        }
        if (synchronized(lock) { tasks.any { it.status == PENDING } }) startWorker()
        App.bg { sweepOrphanDirs() }
    }

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    /** Copies for UI code; safe to read from any thread. */
    fun snapshot(): List<QueueTask> = synchronized(lock) { tasks.map { it.copy() } }

    fun pendingCount(): Int = synchronized(lock) { tasks.count { it.status == PENDING } }

    fun activeTask(): QueueTask? = synchronized(lock) {
        tasks.firstOrNull { it.status == ACTIVE }?.copy()
    }

    fun isQueued(sourceId: String, chapterId: String): Boolean = synchronized(lock) {
        tasks.any {
            it.sourceId == sourceId && it.chapterId == chapterId &&
                (it.status == PENDING || it.status == ACTIVE || it.status == FAILED)
        }
    }

    fun isFailed(sourceId: String, chapterId: String): Boolean = synchronized(lock) {
        tasks.any {
            it.sourceId == sourceId && it.chapterId == chapterId && it.status == FAILED
        }
    }

    /** First non-blank cover remembered by any queued chapter of a series. */
    fun coverHint(sourceId: String, mangaUrl: String): String? = synchronized(lock) {
        tasks.firstOrNull {
            it.sourceId == sourceId && it.mangaUrl == mangaUrl && it.coverUrl.isNotBlank()
        }?.coverUrl
    }

    /** Repairs covers on queued tasks after [CoverResolver] finds a good URL. */
    fun updateCover(sourceId: String, mangaUrl: String, coverUrl: String) {
        val cover = coverUrl.trim()
        if (cover.isEmpty()) return
        var changed = false
        synchronized(lock) {
            for (task in tasks) {
                if (task.sourceId == sourceId &&
                    task.mangaUrl == mangaUrl &&
                    task.coverUrl != cover
                ) {
                    // Mutate in place: the worker may hold this exact
                    // instance, so replacing it with a copy would detach it.
                    task.coverUrl = cover
                    changed = true
                }
            }
            if (changed) persistLocked()
        }
        if (changed) notifyChanged()
    }

    fun setPaused(value: Boolean) {
        if (paused == value) return
        paused = value
        pausePrefs.edit().putBoolean("paused", value).apply()
        if (!value) startWorker()
        notifyChanged(force = true)
    }

    fun hasUnfinished(): Boolean = synchronized(lock) {
        tasks.any { it.status == PENDING || it.status == ACTIVE }
    }

    /** Adds tasks, skipping ones already downloaded or already in the queue. */
    fun enqueue(incoming: List<QueueTask>): Int {
        if (incoming.isEmpty()) return 0
        var added = 0
        synchronized(lock) {
            for (task in incoming) {
                if (App.downloads.isDownloaded(task.sourceId, task.chapterId)) continue
                val existing = tasks.indexOfFirst { it.key == task.key }
                if (existing >= 0) {
                    val status = tasks[existing].status
                    if (status == PENDING || status == ACTIVE) continue
                    tasks.removeAt(existing)
                }
                tasks.add(task)
                added++
            }
            while (tasks.size > 500) {
                val removable = tasks.indexOfFirst { it.status == DONE || it.status == CANCELED }
                if (removable < 0) break
                tasks.removeAt(removable)
            }
            persistLocked()
        }
        if (added > 0) {
            startWorker()
            notifyChanged()
        }
        return added
    }

    fun move(key: String, delta: Int) {
        synchronized(lock) {
            val index = tasks.indexOfFirst { it.key == key && it.status == PENDING }
            if (index < 0) return
            // Only swap with another pending task, so queued items keep their
            // relative positions around the active download.
            var target = index + delta
            while (target in tasks.indices && tasks[target].status != PENDING) {
                target += delta
            }
            if (target !in tasks.indices || tasks[target].status != PENDING) return
            val task = tasks.removeAt(index)
            tasks.add(target, task)
            persistLocked()
        }
        notifyChanged()
    }

    fun cancel(key: String) {
        synchronized(lock) {
            val task = tasks.firstOrNull { it.key == key } ?: return
            when (task.status) {
                PENDING -> tasks.remove(task)
                ACTIVE -> task.status = CANCELED // worker cleans up and removes it
                else -> tasks.remove(task)
            }
            persistLocked()
        }
        notifyChanged()
    }

    fun retry(key: String) {
        synchronized(lock) {
            val task = tasks.firstOrNull { it.key == key } ?: return
            if (task.status != FAILED && task.status != CANCELED) return
            if (App.downloads.isDownloaded(task.sourceId, task.chapterId)) {
                tasks.remove(task)
            } else {
                task.status = PENDING
                task.done = 0
                task.total = 0
                task.error = ""
            }
            persistLocked()
        }
        startWorker()
        notifyChanged()
    }

    fun clearFinished() {
        synchronized(lock) {
            tasks.removeAll { it.status == DONE || it.status == FAILED || it.status == CANCELED }
            persistLocked()
        }
        notifyChanged()
    }

    /**
     * Re-keys queued work for a transferred series. PENDING/FAILED tasks are
     * replaced with remapped copies (unmapped ones are dropped, partial dirs
     * discarded); an ACTIVE task is canceled but its directory is claimed so
     * worker cleanup cannot delete pages the transfer just re-keyed.
     * Call off the main thread (it deletes stale partial dirs).
     */
    fun migrateSeries(
        oldSourceId: String,
        oldMangaUrl: String,
        newSourceId: String,
        newMangaUrl: String,
        newTitle: String,
        chapterMap: Map<String, ChapterRef>
    ) {
        val staleDirs = mutableListOf<String>()
        synchronized(lock) {
            var changed = false
            val iterator = tasks.listIterator()
            while (iterator.hasNext()) {
                val task = iterator.next()
                if (task.sourceId != oldSourceId || task.mangaUrl != oldMangaUrl) continue
                when (task.status) {
                    ACTIVE -> {
                        if (task.dirName.isNotBlank()) keepDirs.add(task.dirName)
                        task.status = CANCELED
                        changed = true
                    }
                    PENDING, FAILED -> {
                        val ref = chapterMap[task.chapterId]
                        if (task.dirName.isNotBlank()) staleDirs.add(task.dirName)
                        if (ref == null) {
                            iterator.remove()
                        } else {
                            iterator.set(
                                task.copy(
                                    sourceId = newSourceId,
                                    mangaUrl = newMangaUrl,
                                    mangaTitle = newTitle,
                                    chapterId = ref.id,
                                    chapterUrl = ref.url,
                                    chapterTitle = ref.title,
                                    number = ref.number,
                                    volume = ref.volume,
                                    chapterIndex = ref.index,
                                    status = PENDING,
                                    done = 0,
                                    total = 0,
                                    error = "",
                                    dirName = ""
                                )
                            )
                        }
                        changed = true
                    }
                    else -> {
                        iterator.remove()
                        changed = true
                    }
                }
            }
            if (changed) persistLocked()
        }
        for (name in staleDirs) {
            try {
                App.downloads.dir(name).deleteRecursively()
            } catch (_: Exception) {
                // Best effort; leftovers are harmless unindexed dirs.
            }
        }
        notifyChanged(force = true)
    }

    private fun startWorker() {
        synchronized(lock) {
            if (running || paused) return
            if (tasks.none { it.status == PENDING }) return
            running = true
        }
        try {
            // App.dl logs instead of letting the worker thread die silently.
            App.dl { workerLoop() }
        } catch (t: Throwable) {
            // Submission itself failed (executor shutting down): do not
            // leave running=true stuck forever.
            synchronized(lock) { running = false }
        }
    }

    private fun workerLoop() {
        try {
            while (true) {
                val task = synchronized(lock) {
                    val next = (if (paused) null
                        else tasks.firstOrNull { it.status == PENDING })
                        ?: return@synchronized null
                    next.status = ACTIVE
                    next.done = 0
                    next.error = ""
                    persistLocked()
                    next
                } ?: break

                notifyChanged(force = true)
                val ok = download(task)

                synchronized(lock) {
                    when {
                        task.status == CANCELED -> {
                            tasks.remove(task)
                            keepDirs.remove(task.dirName)
                        }
                        ok -> task.status = DONE
                        else -> task.status = FAILED
                    }
                    persistLocked()
                }
                notifyChanged(force = true)
            }
        } catch (t: Throwable) {
            // The single worker must never die with running=true or a task
            // stuck ACTIVE: unstick the interrupted task as FAILED (manual
            // retry stays available) and let App.dl log the failure.
            synchronized(lock) {
                tasks.firstOrNull { it.status == ACTIVE }?.let { active ->
                    if (active.status != CANCELED) {
                        active.status = FAILED
                        if (active.error.isBlank()) active.error = t.message ?: t.toString()
                    }
                }
                persistLocked()
            }
            throw t
        } finally {
            synchronized(lock) { running = false }
            // A task may have been queued between the last check and the flag flip.
            if (synchronized(lock) { tasks.any { it.status == PENDING } }) startWorker()
            notifyChanged(force = true)
        }
    }

    /**
     * Deletes chapter directories no index entry or live task references
     * (partials from canceled/failed/replaced tasks). Re-checks under the
     * lock per directory; task dirNames are assigned before mkdirs, so a
     * just-minted directory is never swept.
     */
    private fun sweepOrphanDirs() {
        try {
            val root = App.downloads.dir("")
            val candidates = root.listFiles()?.filter { it.isDirectory } ?: return
            for (candidate in candidates) {
                val referenced = synchronized(lock) {
                    tasks.any { it.dirName == candidate.name }
                } || App.downloads.list().any { it.dir == candidate.name }
                if (!referenced) {
                    try {
                        candidate.deleteRecursively()
                    } catch (_: Exception) {
                        // Best effort.
                    }
                }
            }
        } catch (_: Throwable) {
            // Best effort.
        }
    }

    private fun deleteDirUnlessKept(dir: File) {
        synchronized(lock) {
            if (dir.name in keepDirs) return
        }
        try {
            dir.deleteRecursively()
        } catch (_: Exception) {
            // Best effort.
        }
    }

    private fun download(task: QueueTask): Boolean {
        var dir: File? = null
        try {
            val pages = if (MihonAdapter.isMihonSource(task.sourceId)) {
                if (MihonExtensionLoader.sourceById(task.sourceId) == null &&
                    MihonAdapter.enabled(App.instance)
                ) {
                    runCatching { MihonExtensionLoader.loadAll(App.instance) }
                }
                MihonAdapter.pages(task.sourceId, task.toRef().toChapter())
            } else {
                Engine.pages(task.sourceId, task.toRef().toChapter())
            }
            if (pages.isEmpty()) throw IllegalStateException("No pages")
            synchronized(lock) {
                task.total = pages.size
                task.done = 0
                persistLocked()
            }
            notifyChanged()

            // Reuse the partial directory across retries (persisted on the
            // task) instead of minting a new timestamped dir per attempt.
            var minted = false
            val name = synchronized(lock) {
                task.dirName.takeIf { it.isNotBlank() }
                    ?: App.downloads.newDirName(task.sourceId, task.chapterId)
                        .also { task.dirName = it; minted = true }
            }
            if (minted) synchronized(lock) { persistLocked() }
            val target = App.downloads.dir(name)
            if (!target.exists() && !target.mkdirs()) {
                throw IllegalStateException("Cannot create download folder")
            }
            dir = target

            pages.forEachIndexed { index, page ->
                if (task.status == CANCELED) {
                    deleteDirUnlessKept(target)
                    return false
                }
                val pageFile = File(target, String.format("%04d.img", index + 1))
                // Pages are written via temp+rename (writePageFile), so a
                // non-empty .img here is a complete page from an earlier
                // attempt of this same task and can be skipped on resume.
                // Caveat: this trusts the page list to be stable between
                // attempts; a source that reorders pages would mix them.
                if (!(pageFile.isFile && pageFile.length() > 0)) {
                    val bytes = Net.fetch(page.url, page.headers)
                    val bounds = android.graphics.BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                    }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                        throw IllegalStateException("Invalid image data")
                    }
                    writePageFile(pageFile, bytes)
                }
                // Progress only: dirName/total/status transitions persist, so
                // a crash here loses at most the in-memory done count, which
                // load() reconstructs from the .img files already on disk.
                synchronized(lock) {
                    task.done = index + 1
                }
                notifyChanged()
            }

            if (task.status == CANCELED) {
                deleteDirUnlessKept(target)
                return false
            }

            // Drop leftovers from an earlier attempt whose page list was
            // longer (those files would otherwise be listed as pages), plus
            // any temp files from interrupted writes.
            val expected = (1..pages.size).map { String.format("%04d.img", it) }.toSet()
            target.listFiles()?.forEach { file ->
                if (file.isFile &&
                    (file.name.endsWith(".tmp") ||
                        (file.name.endsWith(".img") && file.name !in expected))
                ) {
                    file.delete()
                }
            }

            val entry = DownloadEntry(
                mangaTitle = task.mangaTitle,
                mangaUrl = task.mangaUrl,
                coverUrl = CoverResolver.bestCover(task.sourceId, task.mangaUrl, task.coverUrl),
                sourceId = task.sourceId,
                chapterId = task.chapterId,
                chapterUrl = task.chapterUrl,
                chapterTitle = task.chapterTitle,
                dir = name,
                count = pages.size,
                createdAt = System.currentTimeMillis()
            )
            // Re-check cancellation atomically with the commit: cancel()
            // needs this lock to set CANCELED, so a cancel landing before
            // this block is seen here and never reaches the downloads index.
            // A cancel landing after the add has simply lost the race to a
            // completed download (workerLoop still removes the task record).
            val committed = synchronized(lock) {
                if (task.status == CANCELED) {
                    false
                } else {
                    App.downloads.add(entry)
                    true
                }
            }
            if (!committed) {
                deleteDirUnlessKept(target)
                return false
            }
            cacheDetails(task)
            ImageLoader.preloadCover(
                CoverResolver.bestCover(task.sourceId, task.mangaUrl, task.coverUrl)
            )
            return true
        } catch (t: Throwable) {
            val canceled = synchronized(lock) {
                task.error = t.message ?: t.toString()
                task.status == CANCELED
            }
            if (canceled) {
                dir?.let { deleteDirUnlessKept(it) }
            }
            // Otherwise keep the partial page files (and task.dirName, already
            // persisted above) so retry() resumes into the same directory;
            // the worker marks the task FAILED with the error set here.
            return false
        }
    }

    /**
     * Writes via a temp file + rename in the same directory, so a crash or
     * failure mid-write never leaves a truncated `.img` that resume would
     * mistake for a complete page.
     */
    private fun writePageFile(pageFile: File, bytes: ByteArray) {
        val tmp = File(pageFile.parentFile, pageFile.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(pageFile)) {
            pageFile.writeBytes(bytes)
            tmp.delete()
        }
    }

    /** Makes sure an offline details page exists for the downloaded chapter. */
    private fun cacheDetails(task: QueueTask) {
        try {
            val ref = task.toRef()
            val cached = App.details.get(task.sourceId, task.mangaUrl)
            if (cached == null) {
                val info = MangaInfo(
                    title = task.mangaTitle,
                    url = task.mangaUrl,
                    coverUrl = CoverResolver.bestCover(task.sourceId, task.mangaUrl, task.coverUrl),
                    sourceId = task.sourceId
                )
                App.details.put(CachedDetails(info, listOf(ref)))
            } else if (cached.chapters.none { it.id == task.chapterId }) {
                App.details.put(cached.copy(chapters = cached.chapters + ref))
            }
        } catch (_: Exception) {
            // The download itself succeeded; metadata caching is best effort.
        }
    }

    /**
     * Posts listener notifications to the UI thread, throttled to at most one
     * per 250ms unless [force] is set. Throttled calls still deliver one
     * trailing notification so the final progress state is shown.
     */
    private fun notifyChanged(force: Boolean = false) {
        val now = SystemClock.uptimeMillis()
        var dispatch = false
        var scheduleTrailing = false
        synchronized(lock) {
            if (force || now - lastNotifyElapsed >= 250L) {
                lastNotifyElapsed = now
                if (notifyTrailingPending) {
                    notifyTrailingPending = false
                    App.main.removeCallbacks(notifyTrailingRunnable)
                }
                dispatch = true
            } else if (!notifyTrailingPending) {
                notifyTrailingPending = true
                scheduleTrailing = true
            }
        }
        if (dispatch) {
            dispatchNotify()
        } else if (scheduleTrailing) {
            App.main.postDelayed(notifyTrailingRunnable, 250L)
        }
    }

    private fun dispatchNotify() {
        App.ui {
            for (listener in listeners) {
                try {
                    listener()
                } catch (_: Throwable) {
                    // Ignore UI listener failures.
                }
            }
        }
    }

    private fun load() {
        if (!file.exists()) return
        try {
            val array = JSONArray(file.readText())
            val loaded = (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val chapterId = o.optString("ci")
                if (chapterId.isBlank()) return@mapNotNull null
                QueueTask(
                    sourceId = o.optString("s"),
                    mangaUrl = o.optString("mu"),
                    mangaTitle = o.optString("mt"),
                    coverUrl = o.optString("cv"),
                    chapterId = chapterId,
                    chapterUrl = o.optString("cu"),
                    chapterTitle = o.optString("ct"),
                    number = o.optDouble("num", 0.0).toFloat(),
                    volume = o.optInt("vol", 0),
                    chapterIndex = o.optInt("idx", 0),
                    addedAt = o.optLong("t", 0L),
                    status = o.optString("st", PENDING),
                    done = o.optInt("d", 0),
                    total = o.optInt("n", 0),
                    error = o.optString("e", ""),
                    dirName = o.optString("dir", "")
                )
            }
            tasks.addAll(loaded)
            // Per-page progress is no longer persisted, so rebuild done from
            // disk for unfinished tasks that already have a directory.
            // Resume skips non-empty .img files, so count those (not .tmp).
            for (task in loaded) {
                if (task.status != ACTIVE && task.status != FAILED &&
                    task.status != PENDING
                ) continue
                if (task.total <= 0 || task.dirName.isBlank()) continue
                try {
                    val count = App.downloads.dir(task.dirName).listFiles()
                        ?.count { it.isFile && it.name.endsWith(".img") && it.length() > 0 }
                        ?: 0
                    task.done = minOf(count, task.total)
                } catch (_: Exception) {
                    // Best effort: keep the persisted done value.
                }
            }
        } catch (_: Exception) {
            tasks.clear()
            // Quarantine instead of overwriting: init persistLocked()s right
            // after load(), which would destroy the corrupt-but-recoverable
            // queue (mirrors DownloadStore's index quarantine).
            try {
                val corrupt = File(
                    file.parentFile,
                    "download_queue.corrupt-${System.currentTimeMillis()}.json"
                )
                file.renameTo(corrupt)
            } catch (_: Exception) {
                // Best effort; fall through to an empty queue.
            }
        }
    }

    private fun persistLocked() {
        try {
            val array = JSONArray()
            for (t in tasks) {
                array.put(
                    JSONObject().apply {
                        put("s", t.sourceId)
                        put("mu", t.mangaUrl)
                        put("mt", t.mangaTitle)
                        put("cv", t.coverUrl)
                        put("ci", t.chapterId)
                        put("cu", t.chapterUrl)
                        put("ct", t.chapterTitle)
                        put("num", t.number.toDouble())
                        put("vol", t.volume)
                        put("idx", t.chapterIndex)
                        put("t", t.addedAt)
                        put("st", t.status)
                        put("d", t.done)
                        put("n", t.total)
                        put("e", t.error)
                        put("dir", t.dirName)
                    }
                )
            }
            AtomicFile.writeText(file, array.toString())
        } catch (_: Exception) {
            // Queue persistence is best effort.
        }
    }

    companion object {
        const val PENDING = "PENDING"
        const val ACTIVE = "ACTIVE"
        const val DONE = "DONE"
        const val FAILED = "FAILED"
        const val CANCELED = "CANCELED"
    }
}
