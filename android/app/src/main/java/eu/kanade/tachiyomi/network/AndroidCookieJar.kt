package eu.kanade.tachiyomi.network

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory [CookieJar] with the same method surface as upstream
 * Mihon's AndroidCookieJar.
 *
 * DEVIATION: upstream delegates to `android.webkit.CookieManager`
 * (WebView-backed, which MangaFlow forbids). Cookies here live only for
 * the process lifetime, keyed by host, and are matched with
 * [Cookie.matches]. Extensions only ever see this indirectly through
 * `NetworkHelper.client` / `NetworkHelper.cookieJar`.
 */
class AndroidCookieJar : CookieJar {

    private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val hostCookies = store.computeIfAbsent(url.host) { mutableListOf() }
        synchronized(hostCookies) {
            cookies.forEach { cookie ->
                hostCookies.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
                hostCookies.add(cookie)
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> = get(url)

    fun get(url: HttpUrl): List<Cookie> {
        val hostCookies = store[url.host] ?: return emptyList()
        synchronized(hostCookies) {
            return hostCookies.filter { it.matches(url) }
        }
    }

    fun remove(url: HttpUrl, cookieNames: List<String>? = null, maxAge: Int = -1): Int {
        val hostCookies = store[url.host] ?: return 0
        synchronized(hostCookies) {
            val before = hostCookies.size
            hostCookies.removeAll { cookie ->
                cookieNames == null || cookie.name in cookieNames
            }
            return before - hostCookies.size
        }
    }

    fun removeAll() {
        store.clear()
    }
}
