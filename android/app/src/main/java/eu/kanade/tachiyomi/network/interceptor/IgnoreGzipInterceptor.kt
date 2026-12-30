package eu.kanade.tachiyomi.network.interceptor

import okhttp3.Interceptor
import okhttp3.Response

/**
 * Forces uncompressed responses (presence-verified by Keiyoushi-generated
 * sources by simple class name, like [UncaughtExceptionInterceptor]).
 * Mirrors upstream behavior: replace any Accept-Encoding with "identity"
 * so OkHttp's transparent gzip does not alter content length/body.
 */
class IgnoreGzipInterceptor : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request().newBuilder()
            .header("Accept-Encoding", "identity")
            .build()
        return chain.proceed(request)
    }
}
