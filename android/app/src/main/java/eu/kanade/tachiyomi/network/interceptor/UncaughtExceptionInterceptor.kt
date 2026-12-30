package eu.kanade.tachiyomi.network.interceptor

import okhttp3.Interceptor
import okhttp3.Response

/**
 * Presence marker that Keiyoushi-generated sources verify in the default
 * client ("UncaughtExceptionInterceptor must be present in default
 * client"), matched by simple class name. Behaviorally a pass-through:
 * upstream reports uncaught failures and rethrows; MangaFlow logs IO
 * failures via its own Diagnostics layer instead.
 */
class UncaughtExceptionInterceptor : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        return chain.proceed(chain.request())
    }
}
