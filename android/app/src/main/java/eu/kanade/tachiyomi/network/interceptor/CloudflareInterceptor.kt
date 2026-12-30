package eu.kanade.tachiyomi.network.interceptor

import android.content.Context
import eu.kanade.tachiyomi.network.AndroidCookieJar
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Pass-through stand-in for Mihon's Cloudflare bypass interceptor.
 *
 * DEVIATION: upstream (`CloudflareInterceptor(context, cookieJar,
 * defaultUserAgentProvider) : WebViewInterceptor`) solves challenges with
 * a WebView; MangaFlow has no WebView, so this simply proceeds. Challenge
 * pages will surface to the caller as ordinary (failed) responses.
 * The primary constructor mirrors upstream's parameter types so compiled
 * call sites still link; all parameters have defaults so a no-arg
 * `CloudflareInterceptor()` also compiles.
 */
class CloudflareInterceptor(
    private val context: Context? = null,
    private val cookieManager: AndroidCookieJar = AndroidCookieJar(),
    private val defaultUserAgentProvider: () -> String = { "" },
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response = chain.proceed(chain.request())
}
