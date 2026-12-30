package eu.kanade.tachiyomi.network

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resumeWithException

val jsonMime = "application/json; charset=utf-8".toMediaType()

/**
 * Suspends until this call completes. (Adapted from upstream
 * OkHttpExtensions; the RxJava `asObservable*` helpers and the
 * Json-context `parseAs` helpers are deliberately omitted — see the
 * host stub notes. Extensions that call `awaitSuccess()` are unaffected.)
 */
suspend fun Call.await(): Response {
    return suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation {
            try {
                this.cancel()
            } catch (_: Throwable) {
                // ignore
            }
        }

        this.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isCancelled) return
                continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (continuation.isCancelled) {
                    response.close()
                } else {
                    continuation.resumeWith(Result.success(response))
                }
            }
        })
    }
}

/**
 * Like [await] but throws [HttpException] if the response is not successful.
 */
suspend fun Call.awaitSuccess(): Response {
    val response = await()
    if (!response.isSuccessful) {
        response.close()
        throw HttpException(response.code)
    }
    return response
}

/**
 * DEVIATION: upstream adds a Range header for resumable downloads and wraps
 * the body to report progress to [listener]. This host version only strips
 * the cache; [existingSize] and progress reporting are ignored.
 */
@Suppress("UNUSED_PARAMETER")
fun OkHttpClient.newCachelessCallWithProgress(
    request: Request,
    listener: ProgressListener,
    existingSize: Long = 0L,
): Call {
    return newBuilder()
        .cache(null)
        .build()
        .newCall(request)
}
