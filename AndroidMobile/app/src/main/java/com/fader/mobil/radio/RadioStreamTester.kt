package com.fader.mobil.radio

import kotlinx.coroutines.CancellationException

/** Bounded, non-audible reachability check for a custom station URL. */
data class RadioStreamTestResult(val ok: Boolean, val detail: String)

/**
 * Tests a stream URL with one short, ranged, HTTPS-only request.
 *
 * It never plays audio, never caches and never uses NAS credentials. The user
 * has to trigger it explicitly; failures are reported as text.
 */
class RadioStreamTester(
    private val http: RadioHttp = OkHttpRadioHttp(),
    /** Production policy is HTTPS-only; tests inject an identity policy for loopback. */
    private val secureUrl: (String?) -> String? = RadioUrlPolicy::secure,
) {

    suspend fun test(rawUrl: String): RadioStreamTestResult {
        val url = secureUrl(rawUrl)
            ?: return RadioStreamTestResult(false, "Only HTTPS stream URLs are allowed")
        val response = try {
            http.get(
                url,
                mapOf(
                    "User-Agent" to OkHttpRadioHttp.USER_AGENT,
                    "Accept" to "*/*",
                    "Icy-MetaData" to "1",
                    "Range" to "bytes=0-1023",
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: RadioHttpException) {
            return RadioStreamTestResult(
                false,
                when (error.reason) {
                    RadioFailure.TIMEOUT -> "Connection timed out"
                    else -> "Station could not be reached"
                },
            )
        }
        if (response.code !in 200..399) {
            return RadioStreamTestResult(false, "Station returned HTTP ${response.code}")
        }
        if (RadioUrlPolicy.isDowngrade(url, response.finalUrl)) {
            return RadioStreamTestResult(false, "Stream redirected to an insecure address")
        }
        val type = response.contentType?.lowercase()?.substringBefore(';')?.trim().orEmpty()
        val audio = type.isEmpty() ||
            type.startsWith("audio/") ||
            type.contains("ogg") ||
            type.contains("mpegurl") ||
            type.contains("mpeg")
        return if (audio) {
            RadioStreamTestResult(true, "Stream reachable" + if (type.isNotEmpty()) " ($type)" else "")
        } else {
            RadioStreamTestResult(false, "Not an audio stream ($type)")
        }
    }
}
