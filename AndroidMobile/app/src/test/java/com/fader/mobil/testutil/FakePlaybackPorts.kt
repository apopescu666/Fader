package com.fader.mobil.testutil

import com.fader.mobil.core.MusicPlaybackState
import com.fader.mobil.core.MusicPort
import com.fader.mobil.core.RadioPort
import com.fader.mobil.radio.RadioStation
import com.fader.mobil.radio.playback.RadioPlaybackSnapshot
import com.fader.mobil.radio.playback.RadioPlaybackState
import java.util.concurrent.CopyOnWriteArrayList

/** Scriptable music backend for coordinator tests. */
class FakeMusicPort : MusicPort {

    var state = MusicPlaybackState(
        playing = false,
        hasQueue = false,
        remote = false,
        title = null,
        artist = null,
        album = null,
        positionMs = 0,
        durationMs = 0,
    )

    var pauseResult = true
    var pauseCalls = 0
        private set
    var playCalls = 0
        private set
    var stopCalls = 0
        private set
    var claimRadioCalls = 0
        private set
    var claimMusicCalls = 0
        private set

    private var claimCounter = 0L

    var onPlay: (() -> Unit)? = null
    var onPause: (() -> Unit)? = null

    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun playing(title: String = "Song") {
        state = state.copy(
            playing = true,
            hasQueue = true,
            title = title,
            durationMs = 180_000,
        )
    }

    override fun state(): MusicPlaybackState = state

    override fun pauseAndConfirm(): Boolean {
        pauseCalls++
        onPause?.invoke()
        if (pauseResult) state = state.copy(playing = false)
        return pauseResult
    }

    override fun play() {
        playCalls++
        onPlay?.invoke()
        state = state.copy(playing = true)
    }

    override fun stop() {
        stopCalls++
        state = state.copy(playing = false, hasQueue = false)
    }

    override fun claimForRadio(): Long {
        claimRadioCalls++
        return ++claimCounter
    }

    override fun claimForMusic(): Long {
        claimMusicCalls++
        return ++claimCounter
    }

    override fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    override fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    fun notifyChanged() {
        listeners.toList().forEach { it() }
    }

    fun listenerCount(): Int = listeners.size
}

/** Scriptable radio backend for coordinator tests. */
class FakeRadioPort : RadioPort {

    var state = RadioPlaybackSnapshot()
    var startResult = true
    var markPlayingOnStart = true
    var startCalls = 0
        private set
    var playCalls = 0
        private set
    var pauseCalls = 0
        private set
    var stopCalls = 0
        private set
    var releaseCalls = 0
        private set

    val stations = mutableListOf<RadioStation>()
    var onStart: (() -> Unit)? = null
    var onStop: (() -> Unit)? = null
    var onRelease: (() -> Unit)? = null

    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun ready() {
        state = state.copy(
            state = RadioPlaybackState.PLAYING,
            isPlaying = true,
            isLive = true,
            trackTitle = "Track",
            artist = "Artist",
        )
        notifyChanged()
    }

    override fun start(station: RadioStation): Boolean {
        startCalls++
        stations += station
        if (startResult) {
            state = state.copy(
                state = if (markPlayingOnStart) RadioPlaybackState.PLAYING else RadioPlaybackState.CONNECTING,
                stationId = station.id,
                stationName = station.name,
                isPlaying = markPlayingOnStart,
                isLive = true,
            )
        }
        onStart?.invoke()
        return startResult
    }

    override fun play() {
        playCalls++
        state = state.copy(isPlaying = true)
    }

    override fun pause() {
        pauseCalls++
        state = state.copy(isPlaying = false,
            state = RadioPlaybackState.PAUSED)
    }

    override fun stop() {
        stopCalls++
        onStop?.invoke()
        state = state.copy(isPlaying = false, state = RadioPlaybackState.STOPPED)
    }

    override fun release() {
        releaseCalls++
        onRelease?.invoke()
        state = state.copy(state = RadioPlaybackState.RELEASED, isPlaying = false)
    }

    override fun state(): RadioPlaybackSnapshot = state

    override fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    override fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    fun notifyChanged() {
        listeners.toList().forEach { it() }
    }

    fun listenerCount(): Int = listeners.size
}
