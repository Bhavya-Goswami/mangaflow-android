package com.mangaflow.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle

/**
 * Read-only settings snapshot for the sibling flavor builds.
 *
 * Exported, but guarded by the signature-level [SettingsTransfer.PERMISSION]
 * declared in the manifest, so only apps signed with the same key (Standard,
 * Lite, Mihon) can read it — a random app cannot enumerate the user's
 * library or preferences. Lite pulls this on first launch so its source,
 * reader settings and library match the full app automatically.
 */
class SettingsProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != SettingsTransfer.METHOD_SNAPSHOT) return null
        try {
            context?.enforceCallingPermission(
                SettingsTransfer.PERMISSION,
                "Only MangaFlow builds signed with the same key may read settings"
            )
        } catch (_: SecurityException) {
            throw SecurityException("Settings provider permission denied")
        }
        val ctx: Context = context ?: return null
        val json = SettingsTransfer.snapshotJson(
            ctx,
            includeLibrary = arg != SettingsTransfer.ARG_PREFS_ONLY
        )
        return Bundle().apply { putString("json", json) }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
