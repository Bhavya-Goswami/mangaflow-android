package eu.kanade.tachiyomi.network.interceptor

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toDuration
import kotlin.time.toDurationUnit

/**
 * An OkHttp interceptor that handles rate limiting.
 * Legacy java.time overload kept for compatibility with older extensions.
 * @since extension-lib 1.3
 */
@Deprecated("Use the version with kotlin.time APIs instead.")
fun OkHttpClient.Builder.rateLimit(
    permits: Int,
    period: Long = 1,
    unit: TimeUnit = TimeUnit.SECONDS,
) = addInterceptor(RateLimitInterceptor(null, permits, period.toDuration(unit.toDurationUnit())))

/**
 * An OkHttp interceptor that handles rate limiting.
 * @since extension-lib 1.5
 * @param permits Number of requests allowed within [period].
 * @param period The limiting duration. Defaults to 1.seconds.
 */
fun OkHttpClient.Builder.rateLimit(permits: Int, period: Duration = 1.seconds) =
    addInterceptor(RateLimitInterceptor(null, permits, period))

/**
 * Simple fixed-window throttle: at most [permits] requests per [period]
 * milliseconds; excess calls sleep until the window rolls over.
 * Upstream's interceptor is `internal` for the same reason — extensions
 * are meant to use the `rateLimit(...)` builder extensions above, not
 * construct this directly.
 */
@Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
internal class RateLimitInterceptor(
    private val host: String?,
    private val permits: Int,
    period: Duration,
) : Interceptor {

    private val rateLimitMillis: Long = period.inWholeMilliseconds
    private val lock = Any()
    private var windowStartMs: Long = 0L
    private var countInWindow: Int = 0

    override fun intercept(chain: Interceptor.Chain): Response {
        if (chain.call().isCanceled()) throw IOException("Canceled")

        val request = chain.request()
        if (host != null && host != request.url.host) {
            return chain.proceed(request)
        }
        if (permits <= 0 || rateLimitMillis <= 0L) {
            return chain.proceed(request)
        }

        synchronized(lock) {
            var now = System.currentTimeMillis()
            if (now - windowStartMs >= rateLimitMillis) {
                windowStartMs = now
                countInWindow = 0
            }
            countInWindow++
            if (countInWindow > permits) {
                val waitMs = rateLimitMillis - (now - windowStartMs)
                if (waitMs > 0) {
                    try {
                        Thread.sleep(waitMs)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                }
                now = System.currentTimeMillis()
                windowStartMs = now
                countInWindow = 1
            }
        }

        return chain.proceed(request)
    }
}
