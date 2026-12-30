package com.mangaflow.app

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.ImageButton
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class StorageActivity : Activity() {

    private lateinit var scroll: ScrollView
    private lateinit var sizeCovers: TextView
    private lateinit var sizePages: TextView
    private lateinit var sizeDetails: TextView
    private lateinit var sizeDownloads: TextView
    private lateinit var sizeTotal: TextView
    private lateinit var btnClearCaches: Button
    private lateinit var btnClearDetails: Button
    private var widthCapBaseStart = -1
    private var widthCapBaseEnd = -1
    private val busyFlush = AtomicBoolean(false)
    private var refreshGen = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyAppTheme()
        setContentView(R.layout.activity_storage)
        applySystemInsets()

        scroll = findViewById(R.id.storageScroll)
        applyTabletWidthCap()
        sizeCovers = findViewById(R.id.sizeCovers)
        sizePages = findViewById(R.id.sizePages)
        sizeDetails = findViewById(R.id.sizeDetails)
        sizeDownloads = findViewById(R.id.sizeDownloads)
        sizeTotal = findViewById(R.id.sizeTotal)
        btnClearCaches = findViewById(R.id.btnClearCaches)
        btnClearDetails = findViewById(R.id.btnClearDetails)

        val back = findViewById<ImageButton>(R.id.btnBack)
        back.setOnClickListener { finish() }
        back.pressScale(0.9f)

        btnClearCaches.pressScale()
        btnClearCaches.setOnClickListener {
            if (!busyFlush.compareAndSet(false, true)) return@setOnClickListener
            btnClearCaches.isEnabled = false
            btnClearDetails.isEnabled = false
            it.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            App.bg {
                ImageLoader.clearDiskCache()
                App.ui {
                    toast(getString(R.string.image_cache_cleared))
                    busyFlush.set(false)
                    btnClearCaches.isEnabled = true
                    btnClearDetails.isEnabled = true
                    refresh()
                }
            }
        }
        btnClearDetails.pressScale()
        btnClearDetails.setOnClickListener {
            if (!busyFlush.compareAndSet(false, true)) return@setOnClickListener
            btnClearCaches.isEnabled = false
            btnClearDetails.isEnabled = false
            it.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            App.bg {
                App.details.clear()
                App.ui {
                    toast(getString(R.string.details_cache_cleared))
                    busyFlush.set(false)
                    btnClearCaches.isEnabled = true
                    btnClearDetails.isEnabled = true
                    refresh()
                }
            }
        }
        refresh()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        applyTabletWidthCap()
    }

    /**
     * Tablet: cap the scroll content at ~680dp wide by padding it symmetrically.
     * No-op at <=680dp; original padding is restored when the width drops
     * back (activities handle configChanges without recreation).
     */
    private fun applyTabletWidthCap() {
        if (!::scroll.isInitialized) return
        val widthDp = resources.configuration.screenWidthDp
        if (widthCapBaseStart < 0) {
            widthCapBaseStart = scroll.paddingStart
            widthCapBaseEnd = scroll.paddingEnd
            if (widthDp <= 680) return
        }
        val cap = if (widthDp > 680) dp((widthDp - 680) / 2) else 0
        scroll.setPaddingRelative(
            maxOf(widthCapBaseStart, cap),
            scroll.paddingTop,
            maxOf(widthCapBaseEnd, cap),
            scroll.paddingBottom
        )
    }

    private fun refresh() {
        val gen = ++refreshGen
        sizeCovers.text = "…"
        sizePages.text = "…"
        sizeDetails.text = "…"
        sizeDownloads.text = "…"
        sizeTotal.text = "…"
        val filesDir = App.instance.filesDir
        App.bg {
            val covers = dirSize(File(filesDir, "covers"))
            // ImageLoader.fetchPage keeps remote pages in memory only; there
            // is no on-disk page cache directory in Net.kt to walk.
            val pages = 0L
            val details = dirSize(File(filesDir, "details"))
            val downloads = dirSize(File(filesDir, "downloads"))
            App.ui {
                if (gen == refreshGen) {
                    sizeCovers.text = formatSize(covers)
                    sizePages.text = formatSize(pages)
                    sizeDetails.text = formatSize(details)
                    sizeDownloads.text = formatSize(downloads)
                    sizeTotal.text = formatSize(covers + pages + details + downloads)
                }
            }
        }
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        val children = dir.listFiles() ?: return 0L
        return children.sumOf { dirSize(it) }
    }

    private fun formatSize(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
        else -> String.format(Locale.US, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
    }
}
