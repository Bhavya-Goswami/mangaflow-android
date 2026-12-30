package com.mangaflow.app

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import org.json.JSONObject

/**
 * Cross-flavor settings transfer between the full MangaFlow app
 * (`com.mangaflow.app`) and Lite (`com.mangaflow.app.lite`), which are
 * separate installs with separate private storage.
 *
 * Standard exposes a read-only snapshot of its preferences + library backup
 * through [SettingsProvider] (signature-permissioned, so only builds signed
 * with the same key can read it). Lite pulls that snapshot automatically on
 * first launch — and on demand from its settings page — via [importFromStandard].
 * The same JSON is also what the full app's backup export writes, so a file
 * round-trip carries settings too, not just the library.
 */
object SettingsTransfer {

    const val STANDARD_PACKAGE = "com.mangaflow.app"

    /** Authority of the full app's provider. Lite's own provider (if ever
     *  queried) lives under `${applicationId}.settings` instead, so the two
     *  installs never collide on authority. */
    const val STANDARD_AUTHORITY = "com.mangaflow.app.settings"
    const val METHOD_SNAPSHOT = "snapshot"
    /** Provider arg: caller wants preferences only, not the library section. */
    const val ARG_PREFS_ONLY = "prefs"
    const val PERMISSION = "com.mangaflow.app.permission.READ_SETTINGS"

    private const val SYNC_PREFS = "settings_sync"
    private const val KEY_AUTO_IMPORTED = "auto_imported_from_standard"
    private const val KEY_SEEDED_DEFAULTS = "seeded_bundled_defaults"

    /** Bundled Lite-only first-launch defaults (src/lite/assets). Applied
     *  once, only when the live provider import is unavailable (full app
     *  missing/later, or signed differently), so Lite still starts from the
     *  owner's Standard settings. The provider import keeps retrying on
     *  later launches and supersedes this seed when it succeeds. */
    fun importBundledDefaults(context: Context): Int {
        if (!context.resources.getBoolean(R.bool.lite_enabled)) return -2
        return try {
            val json = context.assets.open("lite-defaults.json").bufferedReader().use {
                it.readText()
            }
            applySnapshotJson(context, json)
        } catch (_: Throwable) {
            -1
        }
    }

    fun hasSeededBundledDefaults(context: Context): Boolean =
        context.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SEEDED_DEFAULTS, false)

    fun markSeededBundledDefaults(context: Context) {
        context.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SEEDED_DEFAULTS, true).apply()
    }

    /** Full transfer document: settings snapshot + the v1 library backup.
     *  Set [includeLibrary] false for automatic first-launch sync, which must
     *  only borrow preferences — a fresh install starts with an empty library
     *  unless the user imports one on purpose. */
    fun snapshotJson(context: Context, includeLibrary: Boolean = true): String {
        val prefs = runCatching { App.prefs }.getOrElse { Prefs(context.applicationContext) }
        val root = JSONObject()
        root.put("format", "mangaflow-transfer")
        root.put("version", 2)
        root.put("prefs", prefs.exportTransferJson())
        if (includeLibrary) {
            val library = runCatching { App.library.exportJson() }.getOrElse {
                LibraryStore(context.applicationContext).exportJson()
            }
            root.put("library", JSONObject(library))
        }
        return root.toString()
    }

    /**
     * Applies a transfer document (or a legacy v1 library-only backup).
     * Returns the imported favorite count, or -1 on failure. When the
     * document carries only settings, returns the number of settings applied
     * so callers can still report success.
     */
    fun applySnapshotJson(context: Context, json: String): Int {
        return try {
            if (json.length > 10 * 1024 * 1024) return -1
            val root = JSONObject(json)
            val isTransfer = root.optString("format") == "mangaflow-transfer" &&
                root.optInt("version", -1) == 2
            if (!isTransfer) {
                // Legacy backup file: library sections only.
                return App.library.importJson(json)
            }
            val liteTarget = context.resources.getBoolean(R.bool.lite_enabled)
            val prefs = runCatching { App.prefs }.getOrElse { Prefs(context.applicationContext) }
            val appliedPrefs = root.optJSONObject("prefs")?.let {
                prefs.importTransferJson(it, liteTarget)
            } ?: 0
            val libraryObj = root.optJSONObject("library")
            val favorites = if (libraryObj != null) {
                App.library.importJson(libraryObj.toString())
            } else {
                -1
            }
            runCatching { LiquidBridge.chrome?.refreshGlassSettings() }
            if (favorites >= 0) favorites else if (appliedPrefs > 0) appliedPrefs else -1
        } catch (_: Throwable) {
            -1
        }
    }

    /**
     * Pulls the full app's snapshot over its manifest provider and applies
     * it here. Returns -2 when the full app is not installed (or this build
     * *is* the full app), -1 on any provider/parse failure, otherwise the
     * imported favorite count. Safe to call repeatedly: Lite-only filtering
     * happens in [applySnapshotJson].
     *
     * [includeLibrary] is false for the automatic first-launch sync (settings
     * only) and true for the user-initiated "import from MangaFlow" action.
     */
    fun importFromStandard(context: Context, includeLibrary: Boolean = true): Int {
        if (context.packageName == STANDARD_PACKAGE) return -2
        try {
            context.packageManager.getPackageInfo(STANDARD_PACKAGE, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return -2
        } catch (_: Throwable) {
            return -2
        }
        return try {
            val result: Bundle? = context.contentResolver.call(
                Uri.parse("content://$STANDARD_AUTHORITY"),
                METHOD_SNAPSHOT,
                if (includeLibrary) null else ARG_PREFS_ONLY,
                null
            )
            val json = result?.getString("json") ?: return -1
            applySnapshotJson(context, json)
        } catch (_: Throwable) {
            // Older full-app build without the provider, permission denied,
            // provider crashed: all look the same to the caller — retry later.
            -1
        }
    }

    fun hasAutoImported(context: Context): Boolean =
        context.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_IMPORTED, false)

    fun markAutoImported(context: Context) {
        context.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_IMPORTED, true).apply()
    }
}
