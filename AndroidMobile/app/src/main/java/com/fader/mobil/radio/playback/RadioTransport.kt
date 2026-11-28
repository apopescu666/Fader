package com.fader.mobil.radio.playback

import com.fader.mobil.radio.RadioFailure

/** One station attempt. [stationId] keeps metadata and media ids scoped. */
data class RadioRequest(
    val stationId: String,
    val stationName: String,
    val url: String,
    val hls: Boolean,
)

/**
 * The audio transport the state machine drives.
 *
 * The production implementation is a dedicated ExoPlayer; tests use fakes.
 * Every callback carries the [token] the transport was prepared with, so a
 * backend can reject events belonging to a superseded station.
 */
interface RadioTransport {

    interface Listener {
        fun onReady(token: Long)
        fun onBuffering(token: Long, buffering: Boolean)
        fun onError(token: Long, fatal: Boolean, reason: RadioFailure, detail: String?)
        fun onEnded(token: Long)
        fun onMetadata(token: Long, streamTitle: String?)
    }

    fun setListener(listener: Listener)

    fun prepare(request: RadioRequest, token: Long)
    fun play()
    fun pause()
    fun stop()

    /** Seeks to the live edge; used on resume so pause never builds a delay. */
    fun seekToLive()

    fun release()

    val isReady: Boolean
    val isPlaying: Boolean
    val isLive: Boolean
    val bufferedMs: Long
}
