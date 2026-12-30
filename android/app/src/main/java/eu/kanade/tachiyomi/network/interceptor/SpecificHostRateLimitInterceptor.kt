package eu.kanade.tachiyomi.network.interceptor

import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toDuration
import kotlin.time.toDurationUnit

/**
 * Rate-limit only requests to a specific host. Legacy java.time overload.
 * @since extension-lib 1.3
 * @param httpUrl Only its host is used.
 */
@Deprecated("Use the version with kotlin.time APIs instead.")
fun OkHttpClient.Builder.rateLimitHost(
    httpUrl: HttpUrl,
    permits: Int,
    period: Long = 1,
    unit: TimeUnit = TimeUnit.SECONDS,
) = addInterceptor(
    RateLimitInterceptor(httpUrl.host, permits, period.toDuration(unit.toDurationUnit())),
)

/**
 * Rate-limit only requests to a specific host.
 * @since extension-lib 1.5
 * @param httpUrl Only its host is used.
 */
@Suppress("UNUSED")
fun OkHttpClient.Builder.rateLimitHost(
    httpUrl: HttpUrl,
    permits: Int,
    period: Duration = 1.seconds,
) = addInterceptor(RateLimitInterceptor(httpUrl.host, permits, period))
