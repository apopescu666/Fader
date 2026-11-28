package com.fader.mobil.core

import com.fader.mobil.radio.RadioStation
import com.fader.mobil.radio.playback.RadioBackend
import com.fader.mobil.radio.playback.RadioPlaybackSnapshot
import java.util.concurrent.ConcurrentHashMap

/** Music state the coordinator needs; owned by EngineBackend. */
data class MusicPlaybackState(
    val playing: Boolean,
    val hasQueue: Boolean,
    val remote: Boolean,
    val title: String?,
    val artist: String?,
    val album: String?,
    val positionMs: Long,
    val durationMs: Long,
)

/**
 * Narrow seam over the existing music backend.
 *
 * The coordinator never owns the queue, the index, shuffle/repeat or the
 * position: it only asks, pauses, resumes and transfers playback ownership.
 */
interface MusicPort {
    fun state(): MusicPlaybackState

    /** Pauses music and confirms the engine is really silent. */
    fun pauseAndConfirm(): Boolean
    fun play()
    fun stop()

    /** Invalidates pending music activations and gives ownership to Radio. */
    fun claimForRadio(): Long

    /** Gives ownership back to music (does not start playback). */
    fun claimForMusic(): Long

    fun addListener(listener: () -> Unit)
    fun removeListener(listener: () -> Unit)
}

/** Narrow seam over the isolated radio backend. */
interface RadioPort {
    fun start(station: RadioStation): Boolean
    fun play()
    fun pause()
    fun stop()
    fun release()
    fun state(): RadioPlaybackSnapshot
    fun addListener(listener: () -> Unit)
    fun removeListener(listener: () -> Unit)
}

/** Production music port over the untouched EngineBackend. */
object EngineMusicPort : MusicPort {

    private val bridges = ConcurrentHashMap<() -> Unit, EngineBackend.Listener>()

    override fun state(): MusicPlaybackState {
        val engine = EngineBackend.engine()
        val track = EngineBackend.currentTrack()
        return MusicPlaybackState(
            playing = engine?.snapshot()?.playing ?: false,
            hasQueue = track != null,
            remote = track?.remote == true,
            title = EngineBackend.title,
            artist = EngineBackend.artist,
            album = EngineBackend.album,
            positionMs = EngineBackend.positionMs.toLong(),
            durationMs = EngineBackend.durationMs.toLong(),
        )
    }

    override fun pauseAndConfirm(): Boolean {
        EngineBackend.pause()
        val engine = EngineBackend.engine()
        return engine == null || !engine.snapshot().playing
    }

    override fun play() = EngineBackend.play()

    override fun stop() = EngineBackend.stop()

    override fun claimForRadio(): Long =
        EngineBackend.transferPlaybackOwnership(PlaybackOwner.RADIO)

    override fun claimForMusic(): Long =
        EngineBackend.transferPlaybackOwnership(PlaybackOwner.MUSIC)

    override fun addListener(listener: () -> Unit) {
        val bridge = EngineBackend.Listener { listener() }
        bridges[listener] = bridge
        EngineBackend.addListener(bridge)
    }

    override fun removeListener(listener: () -> Unit) {
        bridges.remove(listener)?.let(EngineBackend::removeListener)
    }
}

/** Production radio port over the isolated P2 backend. */
class RadioBackendPort(
    private val backend: RadioBackend,
) : RadioPort {

    private val bridges = ConcurrentHashMap<() -> Unit, RadioBackend.Listener>()

    override fun start(station: RadioStation): Boolean = backend.select(station)

    override fun play() = backend.play()

    override fun pause() = backend.pause()

    override fun stop() = backend.stop()

    override fun release() = backend.release()

    override fun state(): RadioPlaybackSnapshot = backend.snapshot()

    override fun addListener(listener: () -> Unit) {
        val bridge = RadioBackend.Listener { listener() }
        bridges[listener] = bridge
        backend.addListener(bridge)
    }

    override fun removeListener(listener: () -> Unit) {
        bridges.remove(listener)?.let(backend::removeListener)
    }
}
