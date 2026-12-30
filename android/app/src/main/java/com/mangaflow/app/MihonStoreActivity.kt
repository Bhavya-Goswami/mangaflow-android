package com.mangaflow.app

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import com.mangaflow.app.mihon.MihonExtensionLoader
import org.json.JSONObject
import java.io.File

/**
 * Keiyoushi extension store (mihon flavor only): browse the live repo
 * index, download an extension APK, and hand it to [MihonExtensionLoader].
 * APKs signed with the repo's published signingKey are pre-trusted; any
 * other fingerprint goes through the manual trust dialog.
 */
class MihonStoreActivity : Activity() {

    private data class Entry(
        val name: String,
        val pkg: String,
        val apkUrl: String,
        val versionName: String,
        val lib: String,
        val langs: String,
        val contentWarning: String
    )

    private lateinit var list: ListView
    private lateinit var progress: ProgressBar
    private lateinit var empty: TextView
    private lateinit var adapter: StoreAdapter

    private val all = mutableListOf<Entry>()
    private val shown = mutableListOf<Entry>()
    private val installed = HashMap<String, MihonExtensionLoader.LoadedSource>()
    private var signingKey = ""
    private var filter = ""
    private var busy: AlertDialog? = null
    private var loaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyAppTheme()
        setContentView(R.layout.activity_mihon_store)
        applySystemInsets()

        list = findViewById(R.id.list)
        progress = findViewById(R.id.progress)
        empty = findViewById(R.id.empty)
        adapter = StoreAdapter()
        list.adapter = adapter

        findViewById<ImageButton>(R.id.btnBack).apply {
            pressScale(0.9f)
            setOnClickListener { finish() }
        }
        val input = findViewById<EditText>(R.id.filter)
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filter = s?.toString()?.trim().orEmpty()
                applyFilter()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        loadStore()
    }

    private fun loadStore() {
        progress.visible(true)
        empty.visible(false)
        App.bg {
            try {
                val raw = Net.fetch(INDEX_URL)
                val root = JSONObject(String(raw, Charsets.UTF_8))
                signingKey = root.optString("signingKey")
                val extensions = root.optJSONObject("extensionList")
                    ?.optJSONArray("extensions") ?: org.json.JSONArray()
                val parsed = mutableListOf<Entry>()
                for (i in 0 until extensions.length()) {
                    val item = extensions.optJSONObject(i) ?: continue
                    val resources = item.optJSONObject("resources") ?: continue
                    val apkUrl = resources.optString("apkUrl")
                    val pkg = item.optString("packageName")
                    if (apkUrl.isBlank() || pkg.isBlank()) continue
                    val sources = item.optJSONArray("sources")
                    val langs = mutableListOf<String>()
                    if (sources != null) {
                        for (j in 0 until sources.length()) {
                            val lang = sources.optJSONObject(j)?.optString("language").orEmpty()
                            if (lang.isNotBlank() && lang !in langs) langs.add(lang)
                        }
                    }
                    parsed.add(
                        Entry(
                            name = item.optString("name").ifBlank { pkg },
                            pkg = pkg,
                            apkUrl = apkUrl,
                            versionName = item.optString("versionName"),
                            lib = item.optString("extensionLib"),
                            langs = langs.joinToString(", "),
                            contentWarning = item.optString("contentWarning")
                        )
                    )
                }
                val installedNow = runCatching {
                    MihonExtensionLoader.loadAll(this@MihonStoreActivity)
                }.getOrDefault(emptyList())
                App.ui {
                    progress.visible(false)
                    loaded = true
                    all.clear()
                    all.addAll(parsed)
                    installed.clear()
                    for (source in installedNow) installed[source.pkg] = source
                    applyFilter()
                }
            } catch (t: Throwable) {
                Diagnostics.e("MihonStore", "index load failed: ${t.javaClass.simpleName}", t)
                App.ui {
                    progress.visible(false)
                    empty.text = getString(R.string.mihon_store_failed)
                    empty.animateVisible(true)
                }
            }
        }
    }

    private fun applyFilter() {
        shown.clear()
        val needle = filter.lowercase()
        for (entry in all) {
            if (needle.isEmpty() ||
                entry.name.lowercase().contains(needle) ||
                entry.pkg.lowercase().contains(needle) ||
                entry.langs.lowercase().contains(needle)
            ) {
                shown.add(entry)
            }
        }
        adapter.notifyDataSetChanged()
        empty.animateVisible(loaded && shown.isEmpty())
        if (shown.isEmpty() && loaded) {
            empty.text = getString(R.string.mihon_store_failed)
        }
    }

    private fun install(entry: Entry) {
        if (busy?.isShowing == true) return
        val dialog = showBusyDialog()
        busy = dialog
        App.bg {
            val file = File(cacheDir, "store-" + entry.pkg.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".apk")
            try {
                val bytes = Net.fetch(entry.apkUrl, deadlineMs = 120_000L)
                file.outputStream().use { it.write(bytes) }
                var result = MihonExtensionLoader.importFromFile(this@MihonStoreActivity, file)
                if (result is MihonExtensionLoader.ImportResult.NeedsTrust &&
                    signingKey.isNotBlank() &&
                    result.fingerprintSha256 == signingKey
                ) {
                    MihonExtensionLoader.trust(this@MihonStoreActivity, result.fingerprintSha256)
                    result = MihonExtensionLoader.importFromFile(this@MihonStoreActivity, file)
                }
                when (result) {
                    is MihonExtensionLoader.ImportResult.Success -> App.ui {
                        dismissBusy(dialog)
                        refreshInstalled()
                        toast(getString(R.string.import_mihon_ok) + ": " + entry.name)
                    }
                    is MihonExtensionLoader.ImportResult.NeedsTrust -> App.ui {
                        dismissBusy(dialog)
                        showTrustDialog(result, file)
                    }
                    is MihonExtensionLoader.ImportResult.Rejected -> {
                        Diagnostics.e("MihonStore", "install rejected ${entry.pkg}: ${result.reason}")
                        App.ui {
                            dismissBusy(dialog)
                            toast(getString(R.string.import_mihon_rejected))
                        }
                    }
                    is MihonExtensionLoader.ImportResult.Failed -> {
                        Diagnostics.e("MihonStore", "install failed ${entry.pkg}: ${result.message}")
                        App.ui {
                            dismissBusy(dialog)
                            toast(getString(R.string.import_mihon_failed))
                        }
                    }
                }
            } catch (t: Throwable) {
                Diagnostics.e("MihonStore", "download failed ${entry.pkg}: ${t.javaClass.simpleName}", t)
                App.ui {
                    dismissBusy(dialog)
                    toast(getString(R.string.import_mihon_failed))
                }
            }
        }
    }

    private fun showTrustDialog(result: MihonExtensionLoader.ImportResult.NeedsTrust, file: File) {
        AlertDialog.Builder(this)
            .setTitle(R.string.import_mihon_trust_title)
            .setMessage(
                getString(
                    R.string.import_mihon_trust_msg,
                    result.label,
                    result.packageName,
                    result.fingerprintSha256
                )
            )
            .setPositiveButton(R.string.trust) { _, _ ->
                val dialog = showBusyDialog()
                busy = dialog
                App.bg {
                    MihonExtensionLoader.trust(this@MihonStoreActivity, result.fingerprintSha256)
                    val retried = runCatching {
                        MihonExtensionLoader.importFromFile(this@MihonStoreActivity, file)
                    }.getOrElse {
                        MihonExtensionLoader.ImportResult.Failed(it.message ?: "Import failed")
                    }
                    val ok = retried is MihonExtensionLoader.ImportResult.Success
                    App.ui {
                        dismissBusy(dialog)
                        if (ok) refreshInstalled()
                        toast(
                            getString(
                                if (ok) R.string.import_mihon_ok else R.string.import_mihon_failed
                            )
                        )
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show().withBlurBehind()
    }

    private fun refreshInstalled() {
        App.bg {
            val now = runCatching { MihonExtensionLoader.loadAll(this@MihonStoreActivity) }
                .getOrDefault(emptyList())
            App.ui {
                installed.clear()
                for (source in now) installed[source.pkg] = source
                adapter.notifyDataSetChanged()
            }
        }
    }

    private fun showBusyDialog(): AlertDialog {
        val bar = ProgressBar(this).apply {
            setPadding(dp(24), dp(28), dp(24), dp(28))
        }
        return AlertDialog.Builder(this)
            .setTitle(R.string.loading)
            .setView(bar)
            .setCancelable(false)
            .show().withBlurBehind()
    }

    private fun dismissBusy(dialog: AlertDialog?) {
        if (dialog?.isShowing == true) dialog.dismiss()
        if (busy === dialog) busy = null
    }

    private inner class StoreAdapter : BaseAdapter() {
        override fun getCount(): Int = shown.size
        override fun getItem(position: Int): Entry = shown[position]
        override fun getItemId(position: Int): Long = shown[position].pkg.hashCode().toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView
                ?: LayoutInflater.from(this@MihonStoreActivity)
                    .inflate(R.layout.item_mihon_store, parent, false)
            val entry = shown[position]
            view.findViewById<TextView>(R.id.name).text = entry.name
            val metaParts = mutableListOf<String>()
            if (entry.langs.isNotBlank()) metaParts.add(entry.langs.uppercase())
            if (entry.versionName.isNotBlank()) metaParts.add("v" + entry.versionName)
            if (entry.lib != "1.6") metaParts.add("lib " + entry.lib.ifBlank { "?" })
            if (entry.contentWarning == "CONTENT_WARNING_NSFW") metaParts.add("NSFW")
            view.findViewById<TextView>(R.id.meta).text = metaParts.joinToString(" · ")

            val button = view.findViewById<Button>(R.id.btnInstall)
            button.pressScale()
            val current = installed[entry.pkg]
            val supported = entry.lib == "1.6"
            when {
                !supported -> {
                    button.text = getString(R.string.mihon_unsupported)
                    button.isEnabled = false
                    button.setOnClickListener(null)
                }
                current != null && current.versionName == entry.versionName -> {
                    button.text = getString(R.string.mihon_installed)
                    button.isEnabled = false
                    button.setOnClickListener(null)
                }
                current != null -> {
                    button.text = getString(R.string.mihon_update)
                    button.isEnabled = true
                    button.setOnClickListener { install(entry) }
                }
                else -> {
                    button.text = getString(R.string.mihon_install)
                    button.isEnabled = true
                    button.setOnClickListener { install(entry) }
                }
            }
            return view
        }
    }

    private companion object {
        const val INDEX_URL =
            "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.json"
    }
}
