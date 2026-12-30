package com.mangaflow.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.ThreadLocalRandom

private val IPV4_LITERAL_REGEX = Regex("""^\d+\.\d+\.\d+\.\d+$""")

private fun isBlockedHost(url: String): Boolean {
    val parsedHost = try {
        URL(url).host
    } catch (_: Exception) {
        return false
    }
    val host = parsedHost.lowercase(Locale.US).trim().removeSurrounding("[", "]").trimEnd('.')
    if (host.isEmpty()) return false
    if (host == "localhost" || host.endsWith(".localhost")) return true
    if (IPV4_LITERAL_REGEX.matches(host)) {
        val parts = host.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size == 4) {
            val first = parts[0]
            val second = parts[1]
            if (first == 10 || first == 127 || first == 0) return true
            if (first == 172 && second in 16..31) return true
            if (first == 192 && second == 168) return true
            if (first == 169 && second == 254) return true
            if (first == 100 && second in 64..127) return true
        }
        return false
    }
    if (host.contains(':')) {
        if (host == "::1") return true
        if (host.startsWith("fe8") || host.startsWith("fe9") ||
            host.startsWith("fea") || host.startsWith("feb")
        ) {
            return true
        }
        if (host.startsWith("fc") || host.startsWith("fd")) return true
    }
    return false
}

object Net {

    private const val UA =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    /**
     * AVIF is only decodable from Android 12 (API 31). Advertising it on older
     * devices makes some CDNs answer with a format BitmapFactory cannot read,
     * which is one of the reasons covers could go blank while page images from
     * the same source still worked.
     */
    private val ACCEPT: String = buildString {
        append("image/webp,image/apng,image/*,*/*;q=0.8")
        if (Build.VERSION.SDK_INT >= 31) append(",image/avif")
    }

    /** Hard ceiling for any single response body (covers and pages alike). */
    private const val MAX_BODY_BYTES = 32 * 1024 * 1024
    private const val MAX_ATTEMPTS = 3
    private const val MAX_REDIRECTS = 20
    private const val BASE_BACKOFF_MS = 300L
    private const val MAX_RETRY_AFTER_MS = 5_000L

    /** Only these status codes are redirects; 300/304/305/306 surface as HTTP errors. */
    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

    /** Total budget for one [fetch] call across hops, retries and body. */
    private const val DEFAULT_DEADLINE_MS = 180_000L

    /**
     * Covers fail fast: a slow cover must not park a grid bind for minutes.
     * This is the *total* budget across candidates in practice (each cover
     * fetch gets a fresh deadline, but a single candidate is capped here),
     * and the per-hop timeouts in [fetch] are clamped to the remaining
     * budget so a trickling CDN cannot hold a thread past it.
     */
    const val COVER_DEADLINE_MS = 12_000L

    /** Carries the HTTP status so [fetch] can decide retryability and the
     *  401/403 no-Referer fallback; the message keeps the historical
     *  "HTTP <code> for <url>" format expected by diagnostics/fallbacks. */
    private class HttpStatusException(
        val code: Int,
        val retryAfterMs: Long?,
        val redirectChain: String = "",
        message: String
    ) : IOException(message)

    /** Deterministic failure: retrying would just re-download the same
     *  oversized body, so [fetch] never retries this. */
    private class ResponseTooLargeException(message: String) : IOException(message)

    /** Deterministic block: retrying would just re-hit the same wall. */
    private class BlockedHostException(message: String) : IOException(message)

    /** Total deadline spent: retrying cannot help, so [fetch] never retries. */
    private class DeadlineExceededException(message: String) : IOException(message)

    fun fetch(
        url: String,
        headers: Map<String, String> = emptyMap(),
        sendReferer: Boolean = true,
        deadlineMs: Long = DEFAULT_DEADLINE_MS,
        maxAttempts: Int = MAX_ATTEMPTS,
        connectTimeoutMs: Int = 20_000,
        readTimeoutMs: Int = 40_000
    ): ByteArray {
        if (isBlockedHost(url)) throw BlockedHostException("Blocked non-public address")
        val start = URL(url)
        val deadlineAt = System.currentTimeMillis() + deadlineMs
        var attempt = 0
        var useReferer = sendReferer
        var refererFallbackTried = false
        while (true) {
            try {
                return fetchOnce(
                    start, url, headers, useReferer, deadlineAt,
                    connectTimeoutMs, readTimeoutMs
                )
            } catch (e: ResponseTooLargeException) {
                throw e
            } catch (e: BlockedHostException) {
                Diagnostics.e("Net", "blocked host=${hostOrUnknown(url)}")
                throw e
            } catch (e: DeadlineExceededException) {
                Diagnostics.e("Net", "deadline host=${hostOrUnknown(url)}")
                throw e
            } catch (e: MalformedURLException) {
                throw e
            } catch (e: HttpStatusException) {
                if (e.code in 401..403 && useReferer && !refererFallbackTried) {
                    Diagnostics.e(
                        "Net",
                        "fetch HTTP ${e.code} host=${hostOrUnknown(url)} " +
                            "retrying without Referer" +
                            if (e.redirectChain.isNotBlank()) " via ${e.redirectChain}" else ""
                    )
                    useReferer = false
                    refererFallbackTried = true
                    attempt = 0
                    continue
                }
                val retryable = e.code == 429 || e.code in 500..599
                if (!retryable || attempt >= maxAttempts - 1) {
                    Diagnostics.e(
                        "Net",
                        "fetch HTTP ${e.code} host=${hostOrUnknown(url)}" +
                            if (e.redirectChain.isNotBlank()) " via ${e.redirectChain}" else ""
                    )
                    throw e
                }
                sleepBeforeRetry(attempt, e.retryAfterMs, deadlineAt)
                attempt++
            } catch (e: IOException) {
                if (attempt >= maxAttempts - 1) {
                    Diagnostics.e(
                        "Net",
                        "fetch failed host=${hostOrUnknown(url)} " +
                            "${e.javaClass.simpleName}: ${e.message?.take(160).orEmpty()}"
                    )
                    throw e
                }
                sleepBeforeRetry(attempt, null, deadlineAt)
                attempt++
            }
        }
    }

    private fun fetchOnce(
        start: URL,
        originalUrl: String,
        headers: Map<String, String>,
        sendReferer: Boolean,
        deadlineAt: Long,
        connectTimeoutMs: Int = 20_000,
        readTimeoutMs: Int = 40_000
    ): ByteArray {
        var current = start
        var redirects = 0
        var currentHost = start.host.lowercase(Locale.US)
        var currentScheme = start.protocol.lowercase(Locale.US)
        var currentPort = effectivePort(start)
        var currentOrigin = originOf(start)
        var headersToSend: Map<String, String> = if (sendReferer) {
            headers
        } else {
            headers.filterKeys { !it.equals("Referer", ignoreCase = true) }
        }
        val redirectChain = mutableListOf(start.host)
        val startOrigin = originOf(start)
        val explicitReferer = headers.entries
            .firstOrNull { it.key.equals("Referer", ignoreCase = true) }?.value
        while (true) {
            if (System.currentTimeMillis() > deadlineAt) {
                throw DeadlineExceededException("Deadline exceeded for $originalUrl")
            }
            val conn = current.openConnection() as HttpURLConnection
            var statusCode = 0
            var bodyDrained = false
            var completed = false
            try {
                // Clamp socket timeouts to the remaining deadline: without
                // this a single trickling read could park a cover thread for
                // the full 40s read timeout, long past the cover deadline.
                val remainingMs = (deadlineAt - System.currentTimeMillis())
                    .coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
                conn.connectTimeout = minOf(connectTimeoutMs, remainingMs)
                conn.readTimeout = minOf(readTimeoutMs, remainingMs)
                // Platform following is the last known-good redirect behavior:
                // an earlier always-manual loop caused 403s on CDNs that
                // hotlink-check parser headers, and the root cause was never
                // confirmed. The manual loop below stays as a fallback for
                // redirects the platform declines to follow (e.g. protocol
                // changes) and for per-hop safety checks.
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", UA)
                conn.setRequestProperty("Accept", ACCEPT)
                if (sendReferer && headersToSend.keys.none { it.equals("Referer", ignoreCase = true) }) {
                    conn.setRequestProperty("Referer", currentOrigin)
                }
                for ((key, value) in headersToSend) {
                    conn.setRequestProperty(key, value)
                }
                statusCode = conn.responseCode
                if (statusCode in REDIRECT_CODES) {
                    val location = conn.getHeaderField("Location")
                    if (location.isNullOrBlank()) {
                        throw IOException("HTTP $statusCode redirect without Location for $originalUrl")
                    }
                    if (redirects >= MAX_REDIRECTS) {
                        throw IOException("Too many redirects (> $MAX_REDIRECTS) for $originalUrl")
                    }
                    val newUrl = try {
                        URL(current, location.trim())
                    } catch (e: MalformedURLException) {
                        throw IOException(
                            "Invalid redirect Location for $originalUrl: ${e.message}", e
                        )
                    }
                    val newHost = newUrl.host.lowercase(Locale.US)
                    val newScheme = newUrl.protocol.lowercase(Locale.US)
                    if (newScheme != "http" && newScheme != "https") {
                        throw IOException("Unsupported redirect scheme $newScheme for $originalUrl")
                    }
                    if (isBlockedHost(newUrl.toString())) {
                        throw BlockedHostException("Blocked non-public address")
                    }
                    val newPort = effectivePort(newUrl)
                    val sameOrigin = newHost == currentHost && newPort == currentPort &&
                        newScheme == currentScheme
                    if (!sameOrigin) {
                        // Cross-host/port or downgrade hop: keep only the
                        // essential headers and never forward a Referer from
                        // a different origin.
                        val filtered = headers.filterKeys {
                            it.equals("User-Agent", ignoreCase = true) ||
                                it.equals("Accept", ignoreCase = true) ||
                                it.equals("Cookie", ignoreCase = true)
                        }
                        headersToSend = if (sendReferer) {
                            filtered + ("Referer" to (explicitReferer ?: startOrigin))
                        } else {
                            filtered
                        }
                    }
                    drainQuietly(conn)
                    bodyDrained = true
                    currentHost = newHost
                    currentScheme = newScheme
                    currentPort = newPort
                    current = newUrl
                    currentOrigin = originOf(newUrl)
                    redirects++
                    redirectChain.add(newHost.ifBlank { "?" })
                    continue
                }
                if (statusCode !in 200..299) {
                    drainQuietly(conn)
                    bodyDrained = true
                    throw HttpStatusException(
                        statusCode,
                        parseRetryAfterMs(conn.getHeaderField("Retry-After")),
                        redirectChain.drop(1).joinToString(">"),
                        "HTTP $statusCode for $originalUrl"
                    )
                }
                val declared = conn.contentLengthLong
                if (declared > MAX_BODY_BYTES) {
                    throw ResponseTooLargeException(
                        "Response too large ($declared bytes) for $originalUrl (limit $MAX_BODY_BYTES)"
                    )
                }
                val bytes = conn.inputStream.use { readCapped(it, originalUrl, deadlineAt) }
                completed = true
                return bytes
            } finally {
                if (!bodyDrained && statusCode >= 300) {
                    drainQuietly(conn)
                }
                // Fully-read 2xx bodies return their connection to the pool
                // for reuse when the stream closes — disconnecting here
                // forced a fresh TCP+TLS handshake for every single cover.
                // Only torn-down/failed connections are disconnected.
                if (!completed) conn.disconnect()
            }
        }
    }

    /** Best-effort bounded drain of a non-2xx body so closing the connection
     *  never stalls on a huge error page. */
    private fun drainQuietly(conn: HttpURLConnection) {
        try {
            val stream = conn.errorStream ?: try {
                conn.inputStream
            } catch (_: Throwable) {
                null
            }
            stream?.use { input ->
                val buffer = ByteArray(8 * 1024)
                var drained = 0
                while (drained < 64 * 1024) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    drained += read
                }
            }
        } catch (_: Throwable) {
            // Best effort; the caller always disconnects in `finally`.
        }
    }

    /** Chunked read that aborts above [MAX_BODY_BYTES] instead of OOMing on
     *  an unbounded `readBytes()`. */
    private fun readCapped(input: InputStream, originalUrl: String, deadlineAt: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (System.currentTimeMillis() > deadlineAt) {
                throw DeadlineExceededException("Deadline exceeded for $originalUrl")
            }
            total += read
            if (total > MAX_BODY_BYTES) {
                throw ResponseTooLargeException(
                    "Response exceeds $MAX_BODY_BYTES bytes for $originalUrl"
                )
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    /** Retry-After as delay-seconds or HTTP-date, capped at [MAX_RETRY_AFTER_MS]. */
    private fun parseRetryAfterMs(header: String?): Long? {
        val value = header?.trim().orEmpty()
        if (value.isEmpty()) return null
        value.toLongOrNull()?.let { seconds ->
            return when {
                seconds <= 0L -> 0L
                seconds >= MAX_RETRY_AFTER_MS / 1000 -> MAX_RETRY_AFTER_MS
                else -> seconds * 1000
            }
        }
        return try {
            val date = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(value)
            date?.let { (it.time - System.currentTimeMillis()).coerceIn(0L, MAX_RETRY_AFTER_MS) }
        } catch (_: Exception) {
            null
        }
    }

    private fun sleepBeforeRetry(attempt: Int, retryAfterMs: Long?, deadlineAt: Long) {
        val remaining = deadlineAt - System.currentTimeMillis()
        if (remaining <= 0) throw DeadlineExceededException("Deadline exceeded")
        val delay = (retryAfterMs
            ?: (BASE_BACKOFF_MS * (1L shl attempt) + ThreadLocalRandom.current().nextLong(0, 100)))
            .coerceAtMost(remaining)
        if (delay <= 0) return
        try {
            Thread.sleep(delay)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw e
        }
    }

    private fun hostOrUnknown(url: String): String =
        try {
            URL(url).host.ifBlank { "?" }
        } catch (_: Exception) {
            "?"
        }

    private fun effectivePort(url: URL): Int =
        if (url.port > 0) url.port
        else if (url.protocol.equals("https", ignoreCase = true)) 443 else 80

    private fun originOf(url: URL): String {
        val host = if (url.host.contains(':')) "[${url.host}]" else url.host
        return "${url.protocol}://$host${if (url.port > 0) ":${url.port}" else ""}/"
    }
}

/**
 * Loads covers (and page bitmaps) with a few layers of resilience:
 *
 *  - every URL is normalised, so protocol-relative and HTML-escaped cover
 *    links from older library entries still work;
 *  - a cover is only written to the disk cache after it actually decodes, so
 *    a hotlink-protection page or a corrupt download can no longer poison the
 *    cache forever;
 *  - a bad cache file is deleted and the URL is fetched again;
 *  - multiple candidate URLs can be tried in order (cover, large cover, the
 *    URL remembered by another store, ...).
 */
object ImageLoader {

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newFixedThreadPool(4)

    /**
     * Covers get their own wider pool: sharing the 4-thread page/prefetch
     * pool meant a grid of slow covers starved behind page prefetches (and
     * vice versa). 8 short cover fetches in flight is a good mobile default.
     */
    private val coverExecutor = Executors.newFixedThreadPool(8)

    /**
     * Negative cache: URL -> last failure time. A dead cover URL used to be
     * re-fetched from scratch on every rebind, parking cover threads for its
     * full deadline each scroll. Inside the cooldown the candidate is
     * skipped instantly; a disk/memory hit or a later success clears it.
     */
    private val coverFailures = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private const val COVER_FAILURE_COOLDOWN_MS = 120_000L
    private val coverDir: File by lazy {
        File(App.instance.filesDir, "covers").apply { mkdirs() }
    }

    private val cache = object : LruCache<String, Bitmap>(64 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    /**
     * In-flight remote page loads, keyed by URL + width + headers. Only the
     * remote path is deduped: its bitmaps are already shared through [cache]
     * and are never recycled by callers. Local file bitmaps are deliberately
     * NOT deduped — the strip owns (and recycles) the exact instance it
     * decoded, so sharing one would make that ownership ambiguous.
     */
    private val inFlightLock = Any()
    private val inFlight = mutableMapOf<String, CompletableFuture<Bitmap?>>()

    /** Last cover URL actually revealed per view, for no-refade rebinds. */
    private val displayedCoverUrls =
        java.util.Collections.synchronizedMap(java.util.WeakHashMap<ImageView, String>())

    private fun singleFlight(key: String, timeoutMs: Long = 180_000L, work: () -> Bitmap?): Bitmap? {
        var owner = false
        val future: CompletableFuture<Bitmap?> = synchronized(inFlightLock) {
            val existing = inFlight[key]
            if (existing != null) {
                existing
            } else {
                owner = true
                CompletableFuture<Bitmap?>().also { inFlight[key] = it }
            }
        }
        if (!owner) {
            return try {
                future.get(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (_: java.util.concurrent.TimeoutException) {
                null
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                null
            } catch (_: Throwable) {
                null
            }
        }
        try {
            val result = try {
                work()
            } catch (_: Throwable) {
                null
            }
            future.complete(result)
            return result
        } finally {
            if (!future.isDone) future.complete(null)
            synchronized(inFlightLock) {
                if (inFlight[key] === future) inFlight.remove(key)
            }
        }
    }

    fun clearMemoryCache() {
        cache.evictAll()
    }

    fun clearDiskCache() {
        coverDir.listFiles()?.forEach { it.delete() }
        cache.evictAll()
        coverFailures.clear()
    }

    private fun recordCoverFailure(url: String) {
        coverFailures[url] = System.currentTimeMillis()
        if (coverFailures.size > 512) {
            val cutoff = System.currentTimeMillis() - COVER_FAILURE_COOLDOWN_MS
            coverFailures.keys.retainAll { url2 ->
                (coverFailures[url2] ?: 0L) >= cutoff
            }
        }
    }

    private fun coverInCooldown(url: String): Boolean {
        val at = coverFailures[url] ?: return false
        return System.currentTimeMillis() - at < COVER_FAILURE_COOLDOWN_MS
    }

    /**
     * Stable decode widths for covers. Grid cells report width 0 at first
     * bind and their real width on rebind, so keying the memory cache on the
     * raw width missed constantly and re-decoded (or worse, re-fetched).
     * Bucket to 160px steps so adjacent widths share one cache entry.
     */
    private fun coverReqWidth(width: Int): Int =
        if (width <= 0) 480 else ((width + 159) / 160 * 160).coerceIn(320, 960)

    /** Turns a parser-provided cover link into something HttpURLConnection accepts. */
    fun normalizeUrl(raw: String?): String? {
        var value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        value = value.replace("&amp;", "&").replace(" ", "%20")
        if (value.startsWith("//")) value = "https:$value"
        if (!value.startsWith("http://", ignoreCase = true) &&
            !value.startsWith("https://", ignoreCase = true)
        ) return null
        if (isBlockedHost(value)) return null
        return value
    }

    private fun coverKey(url: String, reqWidth: Int): String = "cover|$url|$reqWidth"

    private fun pageKey(url: String, headers: Map<String, String>, reqWidth: Int): String {
        val headersKey = headers.entries.sortedBy { it.key }
            .joinToString("\n") { "${it.key}:${it.value}" }
        return "page|$url|$reqWidth|${qualityFor(true)}|$headersKey"
    }

    fun load(url: String?, headers: Map<String, String>, into: ImageView) {
        loadAny(listOfNotNull(url), headers, into)
    }

    /**
     * Tries [candidates] in order and puts the first decodable bitmap into
     * [into]. [onSuccess] receives the cover that actually worked so callers
     * can persist it; [onFailure] is invoked on the main thread if none did.
     *
     * The returned token is also stored in the view's tag. Callbacks are only
     * delivered while the view still represents this request, so recycled
     * list/grid views cannot receive a stale cover.
     */
    fun loadAny(
        candidates: List<String>,
        headers: Map<String, String>,
        into: ImageView,
        onSuccess: ((String) -> Unit)? = null,
        onFailure: (() -> Unit)? = null,
        onBitmap: ((Bitmap) -> Unit)? = null
    ): Any {
        val token = Any()
        into.tag = token
        val urls = candidates.mapNotNull { normalizeUrl(it) }.distinct()
        if (urls.isEmpty()) {
            into.animate().cancel()
            into.alpha = 1f
            into.setImageDrawable(null)
            into.clearBlur()
            displayedCoverUrls.remove(into)
            handler.post { if (into.tag === token) onFailure?.invoke() }
            return token
        }

        val reqWidth = coverReqWidth(into.width)
        val memoryHit = urls.firstNotNullOfOrNull { url ->
            cache.get(coverKey(url, reqWidth))?.let { url to it }
        }
        if (memoryHit != null && displayedCoverUrls[into] == memoryHit.first &&
            (into.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ===
            memoryHit.second
        ) {
            // Already showing this exact cover: skip clear + fade entirely.
            onSuccess?.invoke(memoryHit.first)
            onBitmap?.invoke(memoryHit.second)
            return token
        }

        into.animate().cancel()
        into.alpha = 1f
        into.setImageDrawable(null)
        into.clearBlur()
        displayedCoverUrls.remove(into)

        if (memoryHit != null) {
            reveal(into, memoryHit.second)
            displayedCoverUrls[into] = memoryHit.first
            onSuccess?.invoke(memoryHit.first)
            onBitmap?.invoke(memoryHit.second)
            return token
        }

        try {
            coverExecutor.execute {
                var bitmap: Bitmap? = null
                var loadedUrl: String? = null
                try {
                    // Cap sequential fallback: candidates beyond the fourth
                    // (hint + cover + large + remembered) are near-duplicates
                    // that only add deadline-length stalls when the CDN is
                    // down. The failure cooldown makes repeats instant.
                    for (url in urls.take(4)) {
                        if (into.tag !== token) return@execute
                        bitmap = singleFlight(
                            "cover|$url|$reqWidth|${headers.hashCode()}", 60_000L
                        ) {
                            loadNow(url, headers, reqWidth)
                        }
                        if (bitmap != null) {
                            loadedUrl = url
                            break
                        }
                    }
                } catch (_: Throwable) {
                    bitmap = null
                    loadedUrl = null
                }
                val finalBitmap = bitmap
                val finalUrl = loadedUrl
                handler.post {
                    if (into.tag !== token) return@post
                    if (finalBitmap != null && finalUrl != null) {
                        reveal(into, finalBitmap)
                        displayedCoverUrls[into] = finalUrl
                        onSuccess?.invoke(finalUrl)
                        onBitmap?.invoke(finalBitmap)
                    } else {
                        into.animate().cancel()
                        into.alpha = 1f
                        onFailure?.invoke()
                    }
                }
            }
        } catch (_: Throwable) {
            // Executor rejected the work (e.g. shutting down): still fail on main.
            handler.post {
                if (into.tag === token) {
                    into.animate().cancel()
                    into.alpha = 1f
                    onFailure?.invoke()
                }
            }
        }
        return token
    }

    private fun reveal(into: ImageView, bitmap: Bitmap) {
        into.setImageBitmap(bitmap)
        into.fadeIn(200)
    }

    private fun loadNow(url: String, headers: Map<String, String>, reqWidth: Int): Bitmap? {
        val file = coverFile(url)
        if (file.exists() && file.length() > 0) {
            val cachedBytes = try {
                if (file.length() < 16L * 1024 * 1024) file.readBytes() else null
            } catch (_: Throwable) {
                null
            }
            if (cachedBytes != null) {
                val bitmap = decode(cachedBytes, reqWidth)
                if (bitmap != null) {
                    cache.put(coverKey(url, reqWidth), bitmap)
                    coverFailures.remove(url)
                    file.setLastModified(System.currentTimeMillis())
                    return bitmap
                }
                // The cache entry is corrupt or is an HTML/error page. Never
                // keep it around, otherwise the cover stays broken forever.
                Diagnostics.e(
                    "ImageLoader",
                    "cached cover invalid host=${hostOf(url)} size=${cachedBytes.size} " +
                        (if (looksLikeMarkup(cachedBytes)) "reason=markup/HTML" else "reason=decode failed")
                )
                file.delete()
            }
        }

        // Negative cache applies only to the network path: a good disk
        // entry above always wins, and a cooled-down URL is retried here.
        if (coverInCooldown(url)) return null

        val data = try {
            fetchBytes(url, headers)
        } catch (_: Throwable) {
            null
        } ?: run {
            recordCoverFailure(url)
            return null
        }
        if (data.size < 8 || data.size > 16 * 1024 * 1024) {
            Diagnostics.e(
                "ImageLoader",
                "cover rejected host=${hostOf(url)} size=${data.size} reason=size guard"
            )
            recordCoverFailure(url)
            return null
        }
        if (looksLikeMarkup(data)) {
            Diagnostics.e(
                "ImageLoader",
                "cover rejected host=${hostOf(url)} size=${data.size} reason=markup/HTML body"
            )
            recordCoverFailure(url)
            return null
        }

        val bitmap = decode(data, reqWidth) ?: run {
            Diagnostics.e(
                "ImageLoader",
                "cover decode failed host=${hostOf(url)} size=${data.size} " +
                    "reason=unsupported or corrupt format"
            )
            recordCoverFailure(url)
            return null
        }
        coverFailures.remove(url)
        cache.put(coverKey(url, reqWidth), bitmap)
        if (!App.prefs.incognito) {
            try {
                file.writeBytes(data)
                pruneCovers()
            } catch (_: Throwable) {
                // Cache is best effort.
            }
        }
        return bitmap
    }

    /**
     * Covers fail fast per candidate: one attempt (the 401/403 no-Referer
     * fallback inside [Net.fetch] still runs) with tight socket timeouts
     * inside the cover deadline. Retrying a dead cover URL three times was
     * the main reason grids sat blank — the next candidate, the repair
     * scrape, or the failure cooldown now move things along instead.
     */
    private fun fetchBytes(url: String, headers: Map<String, String>): ByteArray {
        return Net.fetch(
            url, headers,
            deadlineMs = Net.COVER_DEADLINE_MS,
            maxAttempts = 1,
            connectTimeoutMs = 8_000,
            readTimeoutMs = 10_000
        )
    }

    private fun hostOf(url: String): String =
        try {
            URL(url).host.ifBlank { "?" }
        } catch (_: Throwable) {
            "?"
        }

    /** HTML error pages / hotlink walls usually start with '<' (after BOM or
     *  whitespace). Only inspects a tiny prefix, never logs or copies it. */
    private fun looksLikeMarkup(bytes: ByteArray): Boolean {
        val limit = minOf(bytes.size, 64)
        for (i in 0 until limit) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0xEF || b == 0xBB || b == 0xBF) continue // UTF-8 BOM
            if (b == ' '.code || b == '\n'.code || b == '\r'.code || b == '\t'.code) continue
            return b == '<'.code
        }
        return false
    }

    /** Warm the offline cover cache while downloading a chapter. */
    fun preloadCover(url: String) {
        val normalized = normalizeUrl(url) ?: return
        coverExecutor.execute {
            try {
                loadNow(normalized, emptyMap(), 480)
            } catch (_: Throwable) {
                // Covers are non-critical.
            }
        }
    }

    private fun coverFile(url: String): File {
        val digest = MessageDigest.getInstance("SHA-1").digest(url.toByteArray())
        return File(coverDir, digest.joinToString("") { "%02x".format(it) } + ".img")
    }

    private fun pruneCovers() {
        val files = coverDir.listFiles() ?: return
        if (files.size <= 400) return
        files.sortedBy { it.lastModified() }.take(files.size - 320).forEach { it.delete() }
    }

    fun loadFile(file: File, into: ImageView) {
        into.tag = file.absolutePath
        executor.execute {
            try {
                val bitmap = decodeFile(file, maxOf(into.width, 720), page = false)
                if (bitmap != null) {
                    handler.post {
                        if (into.tag == file.absolutePath) into.setImageBitmap(bitmap)
                    }
                }
            } catch (_: Throwable) {
                // Ignore unreadable page.
            }
        }
    }

    fun decodePage(file: File, reqWidth: Int): Bitmap? = try {
        decodeFile(file, reqWidth, page = true)
    } catch (_: Throwable) {
        null
    }

    fun fetchPage(url: String, headers: Map<String, String>, reqWidth: Int): Bitmap? {
        val key = pageKey(url, headers, reqWidth)
        cache.get(key)?.let { return it }
        return try {
            singleFlight(key) {
                cache.get(key) ?: decode(
                    Net.fetch(url, headers), reqWidth, page = true
                )?.also { cache.put(key, it) }
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun prefetch(url: String, headers: Map<String, String>, reqWidth: Int) {
        if (cache.get(pageKey(url, headers, reqWidth)) != null) return
        try {
            executor.execute {
                try {
                    // Goes through the same cache + single-flight path as a
                    // real page load, so prefetch and load cannot duplicate
                    // the same download.
                    fetchPage(url, headers, reqWidth)
                } catch (_: Throwable) {
                    // Prefetch is best effort.
                }
            }
        } catch (_: Throwable) {
            // Executor shutting down.
        }
    }

    private fun qualityFor(page: Boolean): String =
        if (page) App.prefs.effectiveImageQuality() else Prefs.IMAGE_BALANCED

    private fun targetWidthFor(reqWidth: Int, page: Boolean): Int {
        val quality = qualityFor(page)
        return when (quality) {
            Prefs.IMAGE_HIGH -> reqWidth * 2
            Prefs.IMAGE_SAVER -> minOf(reqWidth, 720)
            else -> reqWidth
        }.coerceAtLeast(1)
    }

    private fun preferredConfigFor(page: Boolean): Bitmap.Config {
        // RGB_565 halves memory but visibly bands gradients and dark tones,
        // which made page art look washed out. Keep full colour unless the
        // user explicitly picks the data-saver quality.
        return if (page && qualityFor(page) == Prefs.IMAGE_SAVER) {
            Bitmap.Config.RGB_565
        } else {
            Bitmap.Config.ARGB_8888
        }
    }

    private fun sampleSizeFor(
        outWidth: Int,
        outHeight: Int,
        reqWidth: Int,
        page: Boolean
    ): Int? {
        if (outWidth <= 0 || outHeight <= 0) return null
        val targetWidth = targetWidthFor(reqWidth, page)
        var sample = 1
        while (outWidth / (sample * 2) >= targetWidth) {
            sample *= 2
        }
        // Very tall webtoon strips can exceed the GPU texture limit, which
        // would render as a blank page. Cap decoded height as well.
        while (outHeight / sample > 8192) {
            sample *= 2
        }
        return sample
    }

    /** Bounds-pass file decode: no whole-file ByteArray is retained. */
    private fun decodeFile(file: File, reqWidth: Int, page: Boolean = false): Bitmap? {
        val kind = if (page) "page" else "image"
        return try {
            if (!file.exists() || file.length() < 8L) {
                Diagnostics.e(
                    "ImageLoader",
                    "$kind decode failed: missing or too small (${file.length()} bytes)"
                )
                return null
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val sample = sampleSizeFor(bounds.outWidth, bounds.outHeight, reqWidth, page)
                ?: run {
                    Diagnostics.e(
                        "ImageLoader",
                        "$kind decode failed: invalid bounds " +
                            "${bounds.outWidth}x${bounds.outHeight} size=${file.length()}"
                    )
                    return null
                }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = preferredConfigFor(page)
            }
            val bitmap = BitmapFactory.decodeFile(file.absolutePath, opts)
            if (bitmap == null) {
                Diagnostics.e(
                    "ImageLoader",
                    "$kind decode failed: unsupported or corrupt format size=${file.length()}"
                )
            }
            bitmap
        } catch (t: Throwable) {
            Diagnostics.e(
                "ImageLoader",
                "$kind decode failed: ${t.javaClass.simpleName} size=${file.length()}"
            )
            null
        }
    }

    private fun decode(bytes: ByteArray, reqWidth: Int, page: Boolean = false): Bitmap? {
        val kind = if (page) "page" else "cover"
        if (bytes.size < 8) {
            Diagnostics.e(
                "ImageLoader",
                "$kind decode failed: body too small (${bytes.size} bytes)"
            )
            return null
        }
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val sample = sampleSizeFor(bounds.outWidth, bounds.outHeight, reqWidth, page)
                ?: run {
                    Diagnostics.e(
                        "ImageLoader",
                        "$kind decode failed: invalid bounds " +
                            "${bounds.outWidth}x${bounds.outHeight} size=${bytes.size}"
                    )
                    return null
                }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = preferredConfigFor(page)
            }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (bitmap == null) {
                Diagnostics.e(
                    "ImageLoader",
                    "$kind decode failed: unsupported or corrupt format size=${bytes.size}" +
                        if (looksLikeMarkup(bytes)) " (markup/HTML)" else ""
                )
            }
            bitmap
        } catch (t: Throwable) {
            Diagnostics.e(
                "ImageLoader",
                "$kind decode failed: ${t.javaClass.simpleName} size=${bytes.size}"
            )
            null
        }
    }
}
