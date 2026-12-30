package com.mangaflow.app
import com.mangaflow.app.mihon.MihonAdapter
import com.mangaflow.app.mihon.MihonExtensionLoader

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import com.nyora.hasan72341.shared.model.Manga

/**
 * Interactive single-title transfer: pick a target source, search it for
 * the title, then open a result's Details page to inspect it. The preview
 * page carries a "transfer here" confirmation (see DetailsActivity); backing
 * out of a preview returns here with the results list still open so another
 * result can be inspected. Host activities must forward onActivityResult
 * to [onResult] and call [start] from their menu action.
 */
class TransferFlow(
    private val activity: Activity,
    private val onTransferred: () -> Unit
) {

    private var oldSourceId = ""
    private var oldUrl = ""
    private var oldTitle = ""
    private var resultsDialog: AlertDialog? = null
    private var searchDialog: AlertDialog? = null

    fun start(sourceId: String, url: String, title: String) {
        oldSourceId = sourceId
        oldUrl = url
        oldTitle = title
        activity.startActivityForResult(
            Intent(activity, SourceActivity::class.java)
                .putExtra(SourceActivity.EXTRA_PICK_MODE, true),
            REQ_PICK
        )
    }

    /** Returns true when the result belonged to this flow. */
    fun onResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        when (requestCode) {
            REQ_PICK -> {
                if (resultCode != Activity.RESULT_OK) return true
                val target = data?.getStringExtra(SourceActivity.EXTRA_PICKED_SOURCE).orEmpty()
                if (target.isNotBlank()) search(target)
                return true
            }
            REQ_CANDIDATE -> {
                if (resultCode == Activity.RESULT_OK) {
                    resultsDialog?.dismiss()
                    resultsDialog = null
                    onTransferred()
                }
                return true
            }
        }
        return false
    }

    private fun search(targetSourceId: String) {
        if (targetSourceId == oldSourceId) {
            activity.toast(activity.getString(R.string.migrate_same_source))
            return
        }
        searchDialog = AlertDialog.Builder(activity)
            .setMessage(R.string.transfer_searching)
            .setCancelable(false)
            .show().withBlurBehind()
        App.bg {
            var known = false
            val outcome = try {
                known = Engine.isKnown(targetSourceId)
                if (!known) {
                    Result.failure(IllegalArgumentException("unknown source"))
                } else {
                    Result.success(Engine.search(targetSourceId, oldTitle, 1).entries)
                }
            } catch (t: Throwable) {
                Result.failure(t)
            }
            val targetName = if (MihonAdapter.isMihonSource(targetSourceId)) {
                MihonExtensionLoader.sourceById(targetSourceId)?.name ?: targetSourceId
            } else {
                runCatching { Engine.sourceName(targetSourceId) }
                    .getOrElse { targetSourceId.substringAfter(':') }
            }
            App.ui {
                searchDialog?.dismiss()
                searchDialog = null
                outcome.onSuccess { entries ->
                    if (entries.isEmpty()) {
                        activity.toast(
                            activity.getString(R.string.transfer_no_results, targetName, oldTitle)
                        )
                    } else {
                        showResults(targetSourceId, entries)
                    }
                }.onFailure { error ->
                    activity.toast(
                        if (!known) activity.getString(R.string.migrate_target_failed)
                        else activity.getString(R.string.error) + ": " + (error.message ?: "")
                    )
                }
            }
        }
    }

    private fun showResults(targetSourceId: String, entries: List<Manga>) {
        val labels = entries.map { manga ->
            val authors = manga.authors.joinToString(", ").trim()
            if (authors.isBlank()) manga.title else "${manga.title} — $authors"
        }.toTypedArray()
        resultsDialog = AlertDialog.Builder(activity)
            .setTitle(R.string.transfer_results)
            .setItems(labels) { _, which ->
                openCandidate(targetSourceId, entries[which])
            }
            .setNegativeButton(R.string.cancel, null)
            .show().withBlurBehind()
    }

    private fun openCandidate(targetSourceId: String, manga: Manga) {
        activity.startActivityForResult(
            Intent(activity, DetailsActivity::class.java).apply {
                putExtra(DetailsActivity.EXTRA_SOURCE_ID, targetSourceId)
                putExtra(DetailsActivity.EXTRA_MANGA_URL, manga.url)
                putExtra(DetailsActivity.EXTRA_TITLE, manga.title)
                putExtra(DetailsActivity.EXTRA_COVER, manga.coverUrl.ifBlank { manga.largeCoverUrl.orEmpty() })
                putExtra(DetailsActivity.EXTRA_TRANSFER_OLD_SOURCE, oldSourceId)
                putExtra(DetailsActivity.EXTRA_TRANSFER_OLD_URL, oldUrl)
            },
            REQ_CANDIDATE
        )
    }

    private companion object {
        const val REQ_PICK = 4471
        const val REQ_CANDIDATE = 4472
    }
}
