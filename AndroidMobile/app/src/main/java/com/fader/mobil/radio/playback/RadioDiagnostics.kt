package com.fader.mobil.radio.playback

import android.util.Log
import java.net.URI

/**
 * Narrow diagnostics for the radio playback path (tag `FaderRadio`).
 *
 * Endpoints are reduced to scheme://host before logging: paths and query
 * strings may contain tokens, so they are never written to logcat.
 */
object RadioDiagnostics {

    const val TAG = "FaderRadio"

    fun log(message: String) {
        Log.d(TAG, scrub(message))
    }

    fun warn(message: String, error: Throwable? = null) {
        // Never hand the throwable to Log: its message/stack may contain full
        // URLs with signed query parameters. describe() scrubs them.
        val text = if (error == null) message else "$message chain=${describe(error)}"
        Log.w(TAG, scrub(text))
    }

    /** scheme://host only, never path/query. */
    fun endpoint(url: String?): String {
        if (url.isNullOrBlank()) return "<none>"
        return runCatching {
            val uri = URI(url)
            val scheme = uri.scheme ?: "?"
            val host = uri.host ?: "?"
            "$scheme://$host"
        }.getOrDefault("<invalid>")
    }

    /** Removes URLs (and their query strings) from arbitrary text. */
    fun scrub(text: String): String {
        val urlPattern = Regex("https?://[^\\s\"'<>]+")
        return urlPattern.replace(text) { match -> endpoint(match.value) }
    }

    /** Exception chain, class + scrubbed message, bounded depth. */
    fun describe(error: Throwable?): String {
        if (error == null) return "none"
        val parts = mutableListOf<String>()
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 6) {
            val message = scrub(current.message.orEmpty()).take(180)
            parts += current.javaClass.simpleName + if (message.isBlank()) "" else ": $message"
            current = current.cause
            depth++
        }
        return parts.joinToString(" <- ")
    }
}
