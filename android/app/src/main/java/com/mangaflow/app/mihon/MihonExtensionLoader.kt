package com.mangaflow.app.mihon

import com.mangaflow.app.Diagnostics
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.util.Log
import dalvik.system.DexClassLoader
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import kotlinx.serialization.json.Json
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import uy.kohesive.injekt.api.InjektRegistry
import java.io.File
import java.security.MessageDigest
import java.util.Collections

/**
 * Mihon/Tachiyomi extension loader for extension-lib 1.6 (SAF import only;
 * installed-package scanning is out of scope for v1).
 *
 * [importFromUri] and [loadAll] do disk I/O, APK parsing, dex loading and
 * extension class initialization, so they MUST run off the main thread.
 * [sourceById], [isTrusted] and [trust] are safe from any thread.
 * Fingerprint: lowercase SHA-256 hex of each signer certificate, sorted and
 * joined with '|'; one signer is just its 64-char hex digest. All signers are
 * covered, so adding or removing a signer invalidates trust.
 */
object MihonExtensionLoader {

    private const val TAG = "MihonExtensionLoader"
    private const val FEATURE_EXTENSION = "tachiyomi.extension"
    private const val META_CLASSES = "tachiyomi.extension.class"
    private const val META_LIB_VERSION = "tachiyomix.extensionLib"
    private const val LIB_VERSION = "1.6"
    private const val TRUST_PREFS = "mihon_trust"
    private const val EXTS_DIR = "exts"
    private const val DEX_DIR = "mihon-dex"
    private const val FINGERPRINT_SEPARATOR = "|"
    private val UNSAFE_FILE_CHARS = Regex("[^A-Za-z0-9._-]")

    data class LoadedSource(
        val id: String,
        val name: String,
        val lang: String,
        val pkg: String,
        val className: String,
        val versionName: String,
        val fingerprintSha256: String
    )

    sealed interface ImportResult {
        data class Success(val sources: List<LoadedSource>) : ImportResult
        data class NeedsTrust(val fingerprintSha256: String, val packageName: String, val label: String) : ImportResult
        data class Rejected(val reason: String) : ImportResult
        data class Failed(val message: String) : ImportResult
    }

    /** id -> live Source; the synchronized wrapper keeps reads thread-safe. */
    private val registry: MutableMap<String, Source> =
        Collections.synchronizedMap(LinkedHashMap<String, Source>())
    private val injektLock = Any()

    /**
     * Imports an extension APK from a SAF/content [uri]. MUST run off main.
     *
     * Copies the stream to a cache temp file, validates/fingerprints it and
     * checks [isTrusted]. A valid untrusted APK leaves no file behind and
     * returns [ImportResult.NeedsTrust]: call [trust] with the returned
     * fingerprint and import again. A trusted APK is moved to
     * `filesDir/exts/<sanitizedPkg>-<versionCode>.apk`, marked read-only and
     * loaded into the registry.
     */
    fun importFromUri(context: Context, uri: Uri): ImportResult {
        val temp = try {
            context.cacheDir.mkdirs()
            File.createTempFile("mihon-import-", ".apk", context.cacheDir)
        } catch (t: Throwable) {
            return ImportResult.Failed("Cannot create temporary file: ${t.describe()}")
        }
        try {
            val input = try {
                context.contentResolver.openInputStream(uri)
            } catch (t: Throwable) {
                return ImportResult.Failed("Cannot open import stream: ${t.describe()}")
            } ?: return ImportResult.Failed("Cannot open import stream")
            try {
                input.use { src -> temp.outputStream().use { dst -> src.copyTo(dst) } }
            } catch (t: Throwable) {
                return ImportResult.Failed("Cannot copy APK: ${t.describe()}")
            }

            return installTemp(context, temp)
        } catch (t: Throwable) {
            return ImportResult.Failed("Import failed: ${t.describe()}")
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    /**
     * Installs an already-downloaded APK file (extension store). MUST run
     * off the main thread. The source file is copied, never mutated.
     */
    fun importFromFile(context: Context, source: File): ImportResult {
        val temp = try {
            File.createTempFile("mihon-import-", ".apk", context.cacheDir)
        } catch (t: Throwable) {
            return ImportResult.Failed("Cannot create temporary file: ${t.describe()}")
        }
        try {
            source.copyTo(temp, overwrite = true)
        } catch (t: Throwable) {
            temp.delete()
            return ImportResult.Failed("Cannot copy APK: ${t.describe()}")
        }
        return installTemp(context, temp)
    }

    private fun installTemp(context: Context, temp: File): ImportResult {
        try {
            val info = when (val parsed = parseArchive(context, temp.absolutePath)) {
                is ArchiveParse.Invalid -> return ImportResult.Rejected(parsed.reason)
                is ArchiveParse.Valid -> parsed.info
            }
            if (!isTrusted(context, info.fingerprintSha256)) {
                return ImportResult.NeedsTrust(
                    fingerprintSha256 = info.fingerprintSha256,
                    packageName = info.packageName,
                    label = info.label
                )
            }

            val dir = extsDir(context)
            if (!dir.exists() && !dir.mkdirs()) {
                return ImportResult.Failed("Cannot create extensions directory")
            }
            val dest = File(dir, "${safeFilePart(info.packageName)}-${info.versionCode}.apk")
            if (dest.exists()) {
                dest.setWritable(true)
                if (!dest.delete()) {
                    return ImportResult.Failed("Cannot replace existing extension ${dest.name}")
                }
            }
            if (!temp.renameTo(dest)) {
                try {
                    temp.copyTo(dest, overwrite = true)
                } catch (t: Throwable) {
                    dest.delete()
                    return ImportResult.Failed("Cannot install APK: ${t.describe()}")
                }
            }
            dest.setReadOnly()

            val loaded = try {
                loadApk(context, dest)
            } catch (t: Throwable) {
                return ImportResult.Failed("Cannot load extension: ${t.describe()}")
            }
            return if (loaded.isEmpty()) {
                ImportResult.Failed("No loadable sources in ${info.packageName}")
            } else {
                ImportResult.Success(loaded)
            }
        } catch (t: Throwable) {
            return ImportResult.Failed("Import failed: ${t.describe()}")
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    /** Trusts [fingerprintSha256] in the `mihon_trust` prefs. Any thread. */
    fun trust(context: Context, fingerprintSha256: String) {
        if (fingerprintSha256.isBlank()) return
        trustPrefs(context).edit().putBoolean(fingerprintSha256, true).apply()
    }

    /** Whether [fingerprintSha256] was trusted via [trust]. Any thread. */
    fun isTrusted(context: Context, fingerprintSha256: String): Boolean =
        fingerprintSha256.isNotBlank() &&
            trustPrefs(context).getBoolean(fingerprintSha256, false)

    /**
     * Scans APK files in `filesDir/exts` in filename order, skipping untrusted or
     * invalid APKs, and registers every loadable source. MUST run off main.
     * Synchronized so concurrent calls never double-instantiate extensions;
     * failures are isolated per APK and per source class.
     */
    @Synchronized
    fun loadAll(context: Context): List<LoadedSource> {
        registerInjekt(context)
        val apks = extsDir(context)
            .listFiles { file -> file.isFile && file.name.endsWith(".apk") }
            ?.sortedBy { it.name }
            .orEmpty()
        val loaded = ArrayList<LoadedSource>()
        for (apk in apks) {
            runCatching { loadApk(context, apk) }
                .onSuccess { loaded += it }
                .onFailure {
                    Log.w(TAG, "Failed to load ${apk.name}", it)
                    Diagnostics.e(TAG, "load failed ${apk.name}", it)
                }
        }
        return loaded
    }

    /** Finds a loaded source by `mihon:<pkg>#<class>#<source.id>`. Any thread. */
    fun sourceById(id: String): Source? = registry[id]

    /** Parses, trust-checks and loads one APK. Synchronized with [loadAll]. */
    @Synchronized
    private fun loadApk(context: Context, file: File): List<LoadedSource> {
        // Extensions resolve these lazily through Injekt during class init.
        registerInjekt(context)
        val info = when (val parsed = parseArchive(context, file.absolutePath)) {
            is ArchiveParse.Invalid -> {
                Log.w(TAG, "Skipping ${file.name}: ${parsed.reason}")
                Diagnostics.e(TAG, "skip ${file.name}: ${parsed.reason}")
                return emptyList()
            }
            is ArchiveParse.Valid -> parsed.info
        }
        if (!isTrusted(context, info.fingerprintSha256)) {
            Log.i(TAG, "Skipping untrusted APK ${file.name}")
            return emptyList()
        }

        val loader = runCatching {
            val optDir = File(context.cacheDir, DEX_DIR).apply { mkdirs() }
            ChildFirstClassLoader(file.absolutePath, optDir, extensionParent())
        }.getOrElse { t ->
            Log.w(TAG, "Cannot create class loader for ${file.name}", t)
            Diagnostics.e(TAG, "classloader failed ${file.name}", t)
            return emptyList()
        }

        val loaded = ArrayList<LoadedSource>()
        for (className in info.classNames) {
            runCatching {
                val clazz = Class.forName(className, true, loader)
                val instance = clazz.getDeclaredConstructor().newInstance()
                val sources: List<Source> = when (instance) {
                    is Source -> listOf(instance)
                    is SourceFactory -> instance.createSources()
                    else -> {
                        Log.w(TAG, "$className is not a Source or SourceFactory")
                        Diagnostics.e(TAG, "$className is not a Source or SourceFactory")
                        emptyList()
                    }
                }
                for (source in sources) {
                    val id = "mihon:${info.packageName}#$className#${source.id}"
                    val entry = LoadedSource(
                        id = id,
                        name = source.name,
                        lang = (source as? CatalogueSource)?.lang.orEmpty(),
                        pkg = info.packageName,
                        className = className,
                        versionName = info.versionName,
                        fingerprintSha256 = info.fingerprintSha256
                    )
                    registry[id] = source
                    loaded += entry
                }
            }.onFailure { t ->
                Log.w(TAG, "Failed to load $className from ${info.packageName}", t)
                Diagnostics.e(TAG, "load failed $className", t)
            }
        }
        return loaded
    }

    private fun extensionParent(): ClassLoader =
        MihonExtensionLoader::class.java.classLoader ?: ClassLoader.getSystemClassLoader()

    /**
     * Idempotent, synchronized host registrations. Existence checks (instead
     * of a one-shot flag) also recover if the registry is cleared in tests.
     */
    private fun registerInjekt(context: Context) {
        synchronized(injektLock) {
            val appContext = context.applicationContext ?: context
            if (InjektRegistry.getInstance(Application::class.java) == null) {
                InjektRegistry.register(Application::class.java, appContext)
            }
            if (InjektRegistry.getInstance(Context::class.java) == null) {
                InjektRegistry.register(Context::class.java, appContext)
            }
            val existing = InjektRegistry.getInstance(OkHttpClient::class.java)
            val client = existing ?: OkHttpClient()
            if (existing == null) {
                InjektRegistry.register(OkHttpClient::class.java, client)
            }
            if (InjektRegistry.getInstance(CookieJar::class.java) == null) {
                InjektRegistry.register(CookieJar::class.java, client.cookieJar)
            }
            if (InjektRegistry.getInstance(Json::class.java) == null) {
                InjektRegistry.register(Json::class.java, Json.Default)
            }
            if (InjektRegistry.getInstance(NetworkHelper::class.java) == null) {
                InjektRegistry.register(NetworkHelper::class.java, NetworkHelper(appContext))
            }
        }
    }

    // -- archive validation / fingerprinting ---------------------------------

    private data class ArchiveInfo(
        val packageName: String, val versionCode: Long, val versionName: String,
        val label: String, val fingerprintSha256: String, val classNames: List<String>
    )

    private sealed interface ArchiveParse {
        data class Valid(val info: ArchiveInfo) : ArchiveParse
        data class Invalid(val reason: String) : ArchiveParse
    }

    @Suppress("DEPRECATION")
    private fun parseArchive(context: Context, path: String): ArchiveParse {
        val pm = context.packageManager
        val flags = PackageManager.GET_META_DATA or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val pkg = runCatching { pm.getPackageArchiveInfo(path, flags) }.getOrNull()
            ?: return ArchiveParse.Invalid("Not a valid APK")
        val packageName = pkg.packageName?.takeIf { it.isNotBlank() }
            ?: return ArchiveParse.Invalid("APK has no package name")
        val appInfo = pkg.applicationInfo
            ?: return ArchiveParse.Invalid("APK has no application info")
        // Standard archive trick: lets PackageManager resolve labels/resources.
        appInfo.sourceDir = path
        appInfo.publicSourceDir = path

        val features = pkg.reqFeatures
        if (features != null && features.none { it?.name == FEATURE_EXTENSION }) {
            return ArchiveParse.Invalid("Missing required feature $FEATURE_EXTENSION")
        }
        val metaData = appInfo.metaData
        val classNames = runCatching { metaData?.getString(META_CLASSES) }.getOrNull()
            ?.split(';')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        if (classNames.isEmpty()) {
            return ArchiveParse.Invalid("Missing $META_CLASSES metadata")
        }
        // Keiyoushi emits the lib version as a typed float (1.6), so
        // getString() returns null; read the raw bundle value instead.
        val libVersion = runCatching {
            metaData?.get(META_LIB_VERSION)?.toString()?.trim()
        }.getOrNull()
        if (libVersion != LIB_VERSION) {
            return ArchiveParse.Invalid(
                "Unsupported extension library version ${libVersion ?: "missing"}; expected $LIB_VERSION"
            )
        }
        val fingerprint = signerFingerprint(pkg)
            ?: return ArchiveParse.Invalid("APK has no signing certificate")
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkg.longVersionCode
        } else {
            pkg.versionCode.toLong()
        }
        val label = runCatching { pm.getApplicationLabel(appInfo).toString() }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: packageName
        return ArchiveParse.Valid(
            ArchiveInfo(
                packageName = packageName,
                versionCode = versionCode,
                versionName = pkg.versionName.orEmpty(),
                label = label,
                fingerprintSha256 = fingerprint,
                classNames = classNames
            )
        )
    }

    /**
     * API 28+ hashes `signingInfo.apkContentsSigners` (falling back to
     * `signingCertificateHistory` only if current signers are unavailable);
     * older releases use the legacy `signatures` array.
     */
    private fun signerFingerprint(pkg: PackageInfo): String? {
        val signatures = signerCertificates(pkg)
        if (signatures.isEmpty()) return null
        val digests = runCatching {
            signatures.map { sha256Hex(it.toByteArray()) }.sorted()
        }.getOrNull().orEmpty()
        if (digests.isEmpty()) return null
        return digests.joinToString(FINGERPRINT_SEPARATOR)
    }

    @Suppress("DEPRECATION")
    private fun signerCertificates(pkg: PackageInfo): List<Signature> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val current = runCatching {
                val info = pkg.signingInfo
                info?.apkContentsSigners?.toList().orEmpty().ifEmpty {
                    info?.signingCertificateHistory?.toList().orEmpty()
                }
            }.getOrDefault(emptyList())
            if (current.isNotEmpty()) return current
        }
        return runCatching { pkg.signatures?.toList().orEmpty() }.getOrDefault(emptyList())
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    // -- storage helpers -----------------------------------------------------

    private fun extsDir(context: Context): File = File(context.filesDir, EXTS_DIR)

    private fun safeFilePart(value: String): String =
        value.replace(UNSAFE_FILE_CHARS, "_").ifBlank { "extension" }

    private fun trustPrefs(context: Context): SharedPreferences =
        (context.applicationContext ?: context)
            .getSharedPreferences(TRUST_PREFS, Context.MODE_PRIVATE)

    private fun Throwable.describe(): String = message ?: javaClass.simpleName

    // -- class loading -------------------------------------------------------

    /**
     * Parent-first for framework/host/shared-library prefixes; child-first
     * (APK dex before parent) for everything else, falling back to parent if
     * the dex does not contain the class.
     */
    private class ChildFirstClassLoader(
        dexPath: String,
        optimizedDirectory: File,
        parent: ClassLoader
    ) : DexClassLoader(dexPath, optimizedDirectory.absolutePath, null, parent) {

        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            if (PARENT_FIRST_PREFIXES.any { name.startsWith(it) }) {
                return super.loadClass(name, resolve)
            }
            synchronized(this) {
                findLoadedClass(name)?.let { loaded ->
                    if (resolve) resolveClass(loaded)
                    return loaded
                }
                return try {
                    val loaded = findClass(name)
                    if (resolve) resolveClass(loaded)
                    loaded
                } catch (_: ClassNotFoundException) {
                    super.loadClass(name, resolve)
                }
            }
        }

        private companion object {
            val PARENT_FIRST_PREFIXES = arrayOf(
                "java.",
                "android.",
                "kotlin.",
                "kotlinx.",
                "okhttp3.",
                "okio.",
                "org.jsoup.",
                "com.google.gson.",
                "eu.kanade.tachiyomi.",
                "uy.kohesive.injekt.",
                "com.nyora.",
                "org.json"
            )
        }
    }
}

// Re-exported at package level too, so both ImportResult.Success and
// MihonExtensionLoader.ImportResult.Success resolve for callers.
typealias LoadedSource = MihonExtensionLoader.LoadedSource
typealias ImportResult = MihonExtensionLoader.ImportResult
