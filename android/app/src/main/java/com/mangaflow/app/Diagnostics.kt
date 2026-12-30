package com.mangaflow.app

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Crash + failure log the user can share from Settings.
 *
 * Records uncaught crashes, background/UI task failures, Engine call
 * failures and final Net.fetch failures. Entries go to a bounded in-memory
 * ring buffer and append to filesDir/logs/mangaflow.log (rotated once at
 * 256 KB). Nothing here records library titles, URLs, or search queries:
 * reports carry counts, source ids, hosts, and error classes/messages only.
 */
object Diagnostics {

    private const val MAX_ENTRIES = 300
    private const val MAX_FILE_BYTES = 256L * 1024L
    private const val MAX_REPORT_CHARS = 7_000

    private val lock = Any()
    private val entries = ArrayDeque<String>()

    @Volatile
    private var appContext: Context? = null

    private fun timestamp(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(System.currentTimeMillis())

    fun e(tag: String, message: String, throwable: Throwable? = null) =
        record("E", tag, message, throwable)

    fun i(tag: String, message: String) = record("I", tag, message, null)

    private fun record(level: String, tag: String, message: String, throwable: Throwable?) {
        val sb = StringBuilder()
        sb.append(timestamp()).append(' ').append(level).append('/')
        sb.append(tag).append(": ").append(message)
        if (throwable != null) {
            sb.append('\n').append(Log.getStackTraceString(throwable).take(3000))
        }
        val line = sb.toString()
        synchronized(lock) {
            entries.addLast(line)
            while (entries.size > MAX_ENTRIES) entries.removeFirst()
        }
        val ctx = appContext ?: return
        try {
            appendToFile(ctx, line + "\n")
        } catch (_: Throwable) {
            // Logging must never crash the caller.
        }
    }

    /** Installs the crash handler and records the startup line. Call first in App.onCreate. */
    fun install(context: Context) {
        appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                record(
                    "FATAL",
                    thread.name,
                    "uncaught: ${error.javaClass.simpleName}: ${error.message?.take(300).orEmpty()}",
                    error
                )
            } catch (_: Throwable) {
                // Best effort: dying is already in progress.
            }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        }
        val version = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
        } catch (_: Throwable) {
            "?"
        }
        i(
            "DIAG",
            "app start v$version | ${Build.MANUFACTURER} ${Build.MODEL} | " +
                "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"
        )
    }

    private fun logFile(context: Context): File =
        File(File(context.filesDir, "logs"), "mangaflow.log")

    private fun appendToFile(context: Context, text: String) {
        val file = logFile(context)
        file.parentFile?.mkdirs()
        if (file.exists() && file.length() > MAX_FILE_BYTES) {
            val rotated = File(file.parentFile, "mangaflow-old.log")
            try {
                rotated.delete()
                file.renameTo(rotated)
            } catch (_: Throwable) {
                // Fall through and append anyway; the report tail-caps the size.
            }
        }
        file.appendText(text)
    }

    private fun readLogText(context: Context): String {
        val dir = File(context.filesDir, "logs")
        val parts = mutableListOf<String>()
        val old = File(dir, "mangaflow-old.log")
        if (old.exists()) {
            try {
                parts.add(old.readText())
            } catch (_: Throwable) {
            }
        }
        val current = File(dir, "mangaflow.log")
        if (current.exists()) {
            try {
                parts.add(current.readText())
            } catch (_: Throwable) {
            }
        }
        return parts.joinToString("")
    }

    /** Builds the shareable diagnostics report. Safe to call on the main thread. */
    fun buildReport(context: Context): String {
        val sb = StringBuilder()
        val version = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
        } catch (_: Throwable) {
            "?"
        }
        sb.append("MangaFlow diagnostics — ").append(timestamp()).append('\n')
        sb.append("App version: ").append(version).append('\n')
        sb.append("Device: ").append(Build.MANUFACTURER).append(' ')
            .append(Build.MODEL)
            .append(" | Android ").append(Build.VERSION.RELEASE)
            .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
        val counts = runCatching {
            val queue = App.queue.snapshot()
            val failed = queue.filter { it.status == DownloadQueue.FAILED }
            listOf(
                "Incognito: " + if (App.prefs.incognito) "on" else "off",
                "Reduce motion: " + if (MOTION_ENABLED) "off" else "on",
                "Current source: " + App.prefs.sourceId,
                "Favorites: ${App.library.favorites().size}",
                "History entries: ${App.library.history().size}",
                "Downloaded chapters: ${App.downloads.list().size}",
                "Queue: ${queue.count { it.status == DownloadQueue.PENDING }} pending, " +
                    "${queue.count { it.status == DownloadQueue.ACTIVE }} active, " +
                    "${failed.size} failed",
                "Last update check: " + (App.prefs.lastUpdateCheckAt.takeIf { it > 0 }?.let {
                    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(it)
                } ?: "never"),
                "Update notifications: " + if (App.prefs.updateNotifications) "on" else "off",
                *failed.take(10).map {
                    "Failed download (${it.sourceId}): ${it.error.take(160)}"
                }.toTypedArray()
            )
        }.getOrElse { listOf("(counts unavailable: ${it.javaClass.simpleName})") }
        for (line in counts) sb.append(line).append('\n')
        sb.append("--- log (newest last) ---\n")
        val logText = readLogText(context)
        val tail = if (logText.length > MAX_REPORT_CHARS) {
            logText.takeLast(MAX_REPORT_CHARS)
        } else {
            logText
        }
        sb.append(tail.ifBlank { "(no log entries yet)" })
        return sb.toString()
    }
}
