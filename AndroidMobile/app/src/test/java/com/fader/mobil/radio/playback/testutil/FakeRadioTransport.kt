package com.fader.mobil.radio.playback.testutil

import com.fader.mobil.radio.RadioFailure
import com.fader.mobil.radio.playback.RadioRequest
import com.fader.mobil.radio.playback.RadioTransport

/**
 * Scriptable transport: records calls and lets a test emit any callback with any
 * token, including stale ones from a previous station.
 */
class FakeRadioTransport : RadioTransport {

    private var listener: RadioTransport.Listener? = null

    val prepared = mutableListOf<Pair<RadioRequest, Long>>()
    var pauseCalls = 0
        private set
    var playCalls = 0
        private set
    var stopCalls = 0
        private set
    var releaseCalls = 0
        private set
    var seekLiveCalls = 0
        private set

    var preparedToken: Long = -1L
        private set
    var ready = false
    var playing = false
    var live = true
    var buffered = 0L
    var throwOnPrepare = false

    override fun setListener(listener: RadioTransport.Listener) {
        this.listener = listener
    }

    override fun prepare(request: RadioRequest, token: Long) {
        prepared += request to token
        preparedToken = token
        if (throwOnPrepare) throw IllegalStateException("prepare failed")
    }

    override fun play() {
        playCalls++
        playing = true
    }

    override fun pause() {
        pauseCalls++
        playing = false
    }

    override fun stop() {
        stopCalls++
        playing = false
        ready = false
        buffered = 0
    }

    override fun seekToLive() {
        seekLiveCalls++
    }

    override fun release() {
        releaseCalls++
        playing = false
        ready = false
        buffered = 0
    }

    override val isReady: Boolean get() = ready
    override val isPlaying: Boolean get() = playing
    override val isLive: Boolean get() = live
    override val bufferedMs: Long get() = buffered

    fun emitReady(token: Long = preparedToken) {
        ready = true
        playing = true
        listener?.onReady(token)
    }

    fun emitBuffering(buffering: Boolean, token: Long = preparedToken) {
        listener?.onBuffering(token, buffering)
    }

    fun emitError(
        token: Long = preparedToken,
        fatal: Boolean = false,
        reason: RadioFailure = RadioFailure.NETWORK,
    ) {
        listener?.onError(token, fatal, reason, "test error")
    }

    fun emitEnded(token: Long = preparedToken) {
        listener?.onEnded(token)
    }

    fun emitMetadata(streamTitle: String?, token: Long = preparedToken) {
        listener?.onMetadata(token, streamTitle)
    }
}
