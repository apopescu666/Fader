package com.fader.mobil.radio

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Raw response of a radio HTTP GET. The body is kept as bytes (JSON or image). */
class RadioHttpResponse(
    val code: Int,
    val body: ByteArray,
    val contentType: String?,
    val finalUrl: String,
)

/** Minimal seam over HTTP so tests can drive a real loopback server. */
interface RadioHttp {
    suspend fun get(url: String, headers: Map<String, String> = emptyMap()): RadioHttpResponse
}

class RadioHttpException(
    val reason: RadioFailure,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * Radio's own HTTP client.
 *
 * No interceptors, no authenticator, no cookie jar and no shared NAS client:
 * every request leaves with nothing but the descriptive User-Agent and whatever
 * headers the caller passes explicitly. Redirects are followed by OkHttp, but
 * SSL downgrades are disabled and the final URL is re-checked by the caller.
 */
class OkHttpRadioHttp(
    private val client: OkHttpClient = defaultClient(),
) : RadioHttp {

    override suspend fun get(url: String, headers: Map<String, String>): RadioHttpResponse =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(url)
                .get()
                .apply { headers.forEach { (name, value) -> header(name, value) } }
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    RadioHttpResponse(
                        code = response.code,
                        body = response.body?.bytes() ?: ByteArray(0),
                        contentType = response.header("Content-Type"),
                        finalUrl = response.request.url.toString(),
                    )
                }
            } catch (timeout: SocketTimeoutException) {
                throw RadioHttpException(RadioFailure.TIMEOUT, "timeout", timeout)
            } catch (io: IOException) {
                throw RadioHttpException(
                    RadioFailure.NETWORK,
                    "network: ${io.javaClass.simpleName}",
                    io,
                )
            }
        }

    companion object {
        /** Identifies the app to the directory, as the API asks. */
        const val USER_AGENT = "Fader/2.0.5 (Android; com.fader.mobil)"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            // A secure stream/endpoint must never be redirected to cleartext.
            .followSslRedirects(false)
            .build()
    }
}
