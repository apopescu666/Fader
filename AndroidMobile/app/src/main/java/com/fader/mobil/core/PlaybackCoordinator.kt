package com.fader.mobil.core

import com.fader.mobil.radio.RadioStation
import com.fader.mobil.radio.playback.RadioPlaybackSnapshot
import com.fader.mobil.radio.playback.RadioPlaybackState

/**
 * Owns the global playback source and exclusive playback authorization.
 *
 * It does not own music queues, indices, shuffle/repeat or positions: those
 * stay in EngineBackend exactly as before. It does not own radio state either:
 * RadioBackend keeps it. The coordinator only decides *which* backend may
 * produce audio, transfers the ownership generation and publishes one
 * normalised snapshot.
 *
 * Threading: commands and callbacks are expected on the main thread, like the
 * rest of the playback layer. Re-entrant commands (a backend callback that
 * triggers another command) are handled with the [epoch] token: the newest
 * command owns the published state.
 */
class PlaybackCoordinator(
    private val music: MusicPort,
    private val radioFactory: () -> RadioPort,
) {

    private var source: PlaybackSource = PlaybackSource.NONE
    private var epoch = 0L
    private var released = false
    private var stopped = false
    private var lastError: String? = null
    private var radio: RadioPort? = null

    private val listeners = mutableListOf<() -> Unit>()

    private val musicWatcher: () -> Unit = {
        if (source != PlaybackSource.RADIO) notifyChanged()
    }

    private val radioWatcher: () -> Unit = {
        if (source == PlaybackSource.RADIO) notifyChanged()
    }

    init {
        music.addListener(musicWatcher)
    }

    // ---- source activation ---------------------------------------------

    /**
     * Stops Radio, transfers ownership to music and runs [activate] (the
     * existing EngineBackend entry point chosen by the caller).
     */
    fun startMusic(activate: () -> Unit): Boolean {
        if (released) return false
        epoch++
        val token = epoch
        lastError = null
        stopped = false

        suspendRadio()
        source = PlaybackSource.NONE
        music.claimForMusic()
        if (token != epoch) return false

        activate()
        if (token != epoch) return false

        val state = music.state()
        if (!state.hasQueue) {
            source = PlaybackSource.NONE
            lastError = "Music could not start"
            notifyChanged()
            return false
        }
        source = if (state.remote) PlaybackSource.NAS_MUSIC else PlaybackSource.LOCAL_MUSIC
        notifyChanged()
        return true
    }

    /**
     * Pauses and silences music, invalidates pending music activations and
     * starts the station only after music is confirmed silent.
     */
    fun startRadio(station: RadioStation): Boolean {
        if (released) return false
        epoch++
        val token = epoch
        lastError = null
        stopped = false

        music.claimForRadio()
        val paused = music.pauseAndConfirm()
        if (token != epoch) return false
        if (!paused) {
            com.fader.mobil.radio.playback.RadioDiagnostics.warn(
                "radio start aborted: music could not be silenced",
            )
            // Music could not be silenced: never start Radio over it.
            music.claimForMusic()
            source = sourceOf(music.state())
            lastError = "Music could not be stopped"
            notifyChanged()
            return false
        }

        val port = ensureRadio(token)
        if (token != epoch) return false
        if (port == null) {
            music.claimForMusic()
            source = PlaybackSource.NONE
            lastError = "Radio backend unavailable"
            notifyChanged()
            return false
        }

        source = PlaybackSource.RADIO
        val started = port.start(station)
        if (token != epoch) return started
        if (!started) lastError = port.state().error?.name ?: "Station unavailable"
        notifyChanged()
        return started
    }

    // ---- transport -----------------------------------------------------

    fun play() {
        if (released) return
        when (source) {
            PlaybackSource.RADIO -> radio?.play()
            PlaybackSource.LOCAL_MUSIC, PlaybackSource.NAS_MUSIC -> {
                // Ownership is already music; claiming again would invalidate a
                // startQueue that is still opening the track.
                music.play()
            }

            PlaybackSource.NONE -> Unit
        }
        notifyChanged()
    }

    fun pause() {
        if (released) return
        when (source) {
            PlaybackSource.RADIO -> radio?.pause()
            PlaybackSource.LOCAL_MUSIC, PlaybackSource.NAS_MUSIC -> music.pauseAndConfirm()
            PlaybackSource.NONE -> Unit
        }
        notifyChanged()
    }

    fun stop() {
        if (released) return
        epoch++
        when (source) {
            PlaybackSource.RADIO -> {
                suspendRadio()
                music.claimForMusic()
            }

            PlaybackSource.LOCAL_MUSIC, PlaybackSource.NAS_MUSIC -> music.stop()
            PlaybackSource.NONE -> Unit
        }
        source = PlaybackSource.NONE
        stopped = true
        lastError = null
        notifyChanged()
    }

    /** Terminal: releases Radio and detaches from music. */
    fun release() {
        if (released) return
        released = true
        epoch++
        suspendRadio()
        music.removeListener(musicWatcher)
        music.claimForMusic()
        source = PlaybackSource.NONE
        notifyChanged()
    }

    // ---- state ---------------------------------------------------------

    fun snapshot(): ActivePlaybackSnapshot {
        if (released) {
            return ActivePlaybackSnapshot(
                source = PlaybackSource.NONE,
                state = ActivePlaybackState.STOPPED,
                error = lastError,
            )
        }
        return when (source) {
            PlaybackSource.RADIO -> {
                val port = radio
                if (port == null) {
                    ActivePlaybackSnapshot(
                        source = PlaybackSource.NONE,
                        state = ActivePlaybackState.ERROR,
                        error = lastError ?: "Radio unavailable",
                    )
                } else {
                    radioSnapshot(port.state(), lastError)
                }
            }

            PlaybackSource.LOCAL_MUSIC, PlaybackSource.NAS_MUSIC -> musicSnapshot(lastError)
            PlaybackSource.NONE -> ActivePlaybackSnapshot(
                source = PlaybackSource.NONE,
                state = when {
                    stopped -> ActivePlaybackState.STOPPED
                    lastError != null -> ActivePlaybackState.ERROR
                    else -> ActivePlaybackState.IDLE
                },
                error = lastError,
            )
        }
    }

    /**
     * Adopts music that was started directly by the car adapter (EngineBackend
     * playCarTracks). Never overrides Radio ownership.
     */
    fun adoptMusicPlayback() {
        if (released || source == PlaybackSource.RADIO) return
        val state = music.state()
        if (!state.hasQueue) return
        val next = if (state.remote) PlaybackSource.NAS_MUSIC else PlaybackSource.LOCAL_MUSIC
        if (source != next) {
            source = next
            notifyChanged()
        }
    }

    fun addListener(listener: () -> Unit) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    // ---- internals -----------------------------------------------------

    private fun ensureRadio(token: Long): RadioPort? {
        radio?.let { return it }
        val created = runCatching { radioFactory() }
            .onFailure { error ->
                com.fader.mobil.radio.playback.RadioDiagnostics.warn(
                    "radio backend creation failed: " +
                        com.fader.mobil.radio.playback.RadioDiagnostics.describe(error),
                    error,
                )
            }
            .getOrNull() ?: return null
        if (token != epoch || released) {
            // A newer command already won; do not leak the fresh instance.
            runCatching { created.release() }
            return null
        }
        created.addListener(radioWatcher)
        radio = created
        return created
    }

    private fun suspendRadio() {
        val port = radio
        radio = null
        if (port == null) {
            if (source == PlaybackSource.RADIO) source = PlaybackSource.NONE
            return
        }
        port.removeListener(radioWatcher)
        runCatching { port.stop() }
        runCatching { port.release() }
        if (source == PlaybackSource.RADIO) source = PlaybackSource.NONE
    }

    private fun sourceOf(state: MusicPlaybackState): PlaybackSource = when {
        !state.hasQueue -> PlaybackSource.NONE
        state.remote -> PlaybackSource.NAS_MUSIC
        else -> PlaybackSource.LOCAL_MUSIC
    }

    private fun musicSnapshot(error: String?): ActivePlaybackSnapshot {
        val state = music.state()
        return ActivePlaybackSnapshot(
            source = sourceOf(state),
            state = when {
                state.playing -> ActivePlaybackState.PLAYING
                state.hasQueue -> ActivePlaybackState.PAUSED
                else -> ActivePlaybackState.IDLE
            },
            title = state.title,
            artist = state.artist,
            album = state.album,
            positionMs = state.positionMs,
            durationMs = state.durationMs,
            isLive = false,
            isPlaying = state.playing,
            isBuffering = false,
            canSeek = state.durationMs > 0,
            canSkip = state.hasQueue,
            canShuffle = state.hasQueue,
            canRepeat = state.hasQueue,
            canFavorite = state.hasQueue,
            error = error,
        )
    }

    private fun radioSnapshot(
        state: RadioPlaybackSnapshot,
        error: String?,
    ): ActivePlaybackSnapshot = ActivePlaybackSnapshot(
        source = PlaybackSource.RADIO,
        state = when (state.state) {
            RadioPlaybackState.CONNECTING -> ActivePlaybackState.CONNECTING
            RadioPlaybackState.BUFFERING -> ActivePlaybackState.BUFFERING
            RadioPlaybackState.PLAYING -> ActivePlaybackState.PLAYING
            RadioPlaybackState.PAUSED -> ActivePlaybackState.PAUSED
            RadioPlaybackState.RECONNECTING -> ActivePlaybackState.RECONNECTING
            RadioPlaybackState.STOPPED -> ActivePlaybackState.STOPPED
            RadioPlaybackState.ERROR -> ActivePlaybackState.ERROR
            RadioPlaybackState.RELEASED -> ActivePlaybackState.STOPPED
            RadioPlaybackState.IDLE -> ActivePlaybackState.IDLE
        },
        title = state.trackTitle ?: state.stationName,
        artist = state.artist,
        album = state.stationName,
        artworkRef = state.stationLogoUrl,
        stationId = state.stationId,
        positionMs = 0,
        durationMs = 0,
        isLive = state.isLive,
        isPlaying = state.isPlaying,
        isBuffering = state.isBuffering,
        canSeek = false,
        canSkip = true,
        canShuffle = false,
        canRepeat = false,
        canFavorite = true,
        error = error ?: state.error?.name,
    )

    private fun notifyChanged() {
        listeners.toList().forEach { listener ->
            runCatching { listener() }
        }
    }
}
