package com.mangaflow.app
import com.mangaflow.app.mihon.MihonAdapter
import com.mangaflow.app.mihon.MihonExtensionLoader

import android.animation.ValueAnimator
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        Diagnostics.install(this)
        prefs = Prefs(this)
        // Lite is deliberately quiet: no update-alarm machinery or channels.
        if (!resources.getBoolean(R.bool.lite_enabled)) {
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(
                    UpdateCheckReceiver.CHANNEL_ID,
                    getString(R.string.notif_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
            if (prefs.updateNotifications) UpdateCheckReceiver.schedule(this)
        }
        // Honor both the in-app switch and the system "remove animations" setting.
        MOTION_ENABLED = !prefs.reduceMotion && ValueAnimator.areAnimatorsEnabled()
        // Lite/glass follow the Nothing motion dialect (fade only, no spring).
        LITE_MOTION = resources.getBoolean(R.bool.lite_enabled)
        library = LibraryStore(this)
        downloads = DownloadStore(this)
        details = DetailsCache(this)
        queue = DownloadQueue(this)
        // Lite only, first-run only: pull source/reader preferences from the
        // full MangaFlow app when it is installed, so the two installs start
        // in sync. The library is deliberately NOT imported: a fresh install
        // must start empty, and the user can still import a library by hand
        // from Lite settings. Runs synchronously before any activity reads the
        // stores; it retries on later launches until it succeeds (full app
        // installed afterwards, or updated to a build that has the provider),
        // then never again.
        if (resources.getBoolean(R.bool.lite_enabled) &&
            !SettingsTransfer.hasAutoImported(this)
        ) {
            val imported = runCatching {
                SettingsTransfer.importFromStandard(this, includeLibrary = false)
            }.getOrDefault(-1)
            if (imported >= 0) {
                SettingsTransfer.markAutoImported(this)
                MOTION_ENABLED = !prefs.reduceMotion && ValueAnimator.areAnimatorsEnabled()
            } else if (!SettingsTransfer.hasSeededBundledDefaults(this)) {
                // Provider unreachable (full app not installed yet, or signed
                // differently): seed Lite's own bundled defaults once. The
                // flag above stays unset, so the live import still retries
                // and supersedes the seed as soon as it can.
                val seeded = runCatching { SettingsTransfer.importBundledDefaults(this) }
                    .getOrDefault(-1)
                if (seeded >= 0) {
                    SettingsTransfer.markSeededBundledDefaults(this)
                    MOTION_ENABLED = !prefs.reduceMotion && ValueAnimator.areAnimatorsEnabled()
                }
            }
        }
        // Warm the reflective source catalog off the main thread so the
        // first source lookup never janks the UI.
        bg { runCatching { Engine.catalog.size } }
        if (resources.getBoolean(R.bool.mihon_enabled)) {
            bg { runCatching { MihonExtensionLoader.loadAll(this) } }
        }
    }

    companion object {
        private const val TAG = "MangaFlow"

        lateinit var instance: App
            private set

        lateinit var prefs: Prefs
            private set

        lateinit var library: LibraryStore
            private set

        lateinit var downloads: DownloadStore
            private set

        lateinit var details: DetailsCache
            private set

        lateinit var queue: DownloadQueue
            private set

        val main = Handler(Looper.getMainLooper())

        /** General background work: network, parsing, image prefetch. */
        val io: ExecutorService = Executors.newFixedThreadPool(4)

        /** Downloads run one at a time so they do not fight over bandwidth. */
        val downloader: ExecutorService = Executors.newSingleThreadExecutor()

        fun bg(task: () -> Unit) {
            io.execute {
                try {
                    task()
                } catch (t: Throwable) {
                    Log.e(TAG, "Background task failed", t)
                    Diagnostics.e(TAG, "bg task failed", t)
                }
            }
        }

        fun dl(task: () -> Unit) {
            downloader.execute {
                try {
                    task()
                } catch (t: Throwable) {
                    Log.e(TAG, "Download task failed", t)
                    Diagnostics.e(TAG, "download task failed", t)
                }
            }
        }

        fun ui(task: () -> Unit) {
            main.post {
                try {
                    task()
                } catch (t: Throwable) {
                    Log.e(TAG, "UI task failed", t)
                    Diagnostics.e(TAG, "ui task failed", t)
                }
            }
        }
    }
}
