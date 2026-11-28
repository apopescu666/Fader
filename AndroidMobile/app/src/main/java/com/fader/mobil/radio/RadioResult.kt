package com.fader.mobil.radio

/**
 * Outcome of a radio directory or artwork operation.
 *
 * Network failures are values, never exceptions, so the UI can map them to
 * messages without try/catch. Coroutine cancellation is the only exception that
 * propagates.
 */
sealed class RadioResult<out T> {

    data class Success<T>(val value: T) : RadioResult<T>()

    data class Failure(
        val reason: RadioFailure,
        val detail: String? = null,
    ) : RadioResult<Nothing>()

    val isSuccess: Boolean get() = this is Success

    fun valueOrNull(): T? = (this as? Success)?.value
}

enum class RadioFailure {
    /** Host unreachable, connection reset, DNS failure. */
    NETWORK,

    /** Connect/read/call timeout. */
    TIMEOUT,

    /** 5xx or 429 from the directory. */
    SERVER,

    /** 4xx from the directory (bad request, not found). */
    CLIENT,

    /** The response body could not be parsed. */
    PARSE,

    /** The URL is not HTTPS or is otherwise unsafe. */
    INSECURE,

    /** Payload larger than the accepted bound (artwork). */
    TOO_LARGE,

    /** Unexpected state (e.g. empty host list). */
    UNAVAILABLE,

    /** The stream codec/container cannot be played by this device. */
    UNSUPPORTED,
}
