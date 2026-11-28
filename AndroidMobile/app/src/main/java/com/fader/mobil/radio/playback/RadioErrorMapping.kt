package com.fader.mobil.radio.playback

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlaybackException
import com.fader.mobil.radio.RadioFailure
import java.net.SocketTimeoutException

/**
 * Maps a Media3 playback error to the radio failure model and decides whether a
 * reconnection attempt is worth making.
 *
 * Split from the transport so the policy is unit-testable without ExoPlayer.
 */
object RadioErrorMapping {

    data class Mapped(
        val reason: RadioFailure,
        val fatal: Boolean,
        val detail: String?,
    )

    private val PARSING_CODES = setOf(
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
    )

    private val DECODING_CODES = setOf(
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    )

    fun map(error: PlaybackException): Mapped {
        val type = (error as? ExoPlaybackException)?.type ?: 0
        return map(type, error.errorCode, error.cause)
    }

    fun map(type: Int, errorCode: Int, cause: Throwable?): Mapped {
        val http = httpStatusCode(cause)
        if (http != null) {
            val fatal = http in 400..499 && http != 408 && http != 429
            val reason = when {
                http == 408 -> RadioFailure.TIMEOUT
                http in 500..599 || http == 429 -> RadioFailure.SERVER
                else -> RadioFailure.CLIENT
            }
            return Mapped(reason, fatal, "HTTP $http")
        }
        if (hasCause<SocketTimeoutException>(cause)) {
            return Mapped(RadioFailure.TIMEOUT, fatal = false, detail = "timeout")
        }
        if (errorCode == PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED) {
            return Mapped(RadioFailure.INSECURE, fatal = true, detail = "cleartext blocked")
        }
        if (errorCode in PARSING_CODES) {
            return Mapped(RadioFailure.PARSE, fatal = true, detail = "unsupported stream")
        }
        if (errorCode in DECODING_CODES) {
            return Mapped(RadioFailure.UNSUPPORTED, fatal = true, detail = "codec unsupported")
        }
        if (type == ExoPlaybackException.TYPE_RENDERER) {
            return Mapped(RadioFailure.UNSUPPORTED, fatal = true, detail = "audio renderer")
        }
        return Mapped(RadioFailure.NETWORK, fatal = false, detail = "network")
    }

    internal fun httpStatusCode(cause: Throwable?): Int? {
        var current: Throwable? = cause
        var guard = 0
        while (current != null && guard < 8) {
            if (current is HttpDataSource.InvalidResponseCodeException) {
                return current.responseCode
            }
            current = current.cause
            guard++
        }
        return null
    }

    private inline fun <reified T : Throwable> hasCause(cause: Throwable?): Boolean {
        var current: Throwable? = cause
        var guard = 0
        while (current != null && guard < 8) {
            if (current is T) return true
            current = current.cause
            guard++
        }
        return false
    }
}
