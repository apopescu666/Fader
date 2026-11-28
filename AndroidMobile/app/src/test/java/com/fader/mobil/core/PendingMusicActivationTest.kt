package com.fader.mobil.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.fader.mobil.engine.MixerEngine
import com.fader.mobil.testutil.FinalFields
import com.fader.mobil.testutil.PausableExecutor
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The approved EngineBackend regression test: a music start that is still
 * pending on the loader must not activate audio once Radio owns playback.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PendingMusicActivationTest {

    private lateinit var context: Context
    private lateinit var originalWorker: Executor
    private lateinit var engine: MixerEngine

    private val workerField = EngineBackend::class.java
        .getDeclaredField("worker").apply { isAccessible = true }
    private val engineRefField = EngineBackend::class.java
        .getDeclaredField("engineRef").apply { isAccessible = true }
    private val journalField = EngineBackend::class.java
        .getDeclaredField("journal").apply { isAccessible = true }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EngineBackend.init(context)
        FinalFields.set(EngineBackend, engineRefField, null)
        EngineBackend.engine()
        EngineBackend.stop()
        EngineBackend.transferPlaybackOwnership(PlaybackOwner.MUSIC)
        originalWorker = workerField.get(EngineBackend) as Executor
        engine = EngineBackend.engine()!!
    }

    @After
    fun tearDown() {
        runCatching { FinalFields.set(EngineBackend, workerField, originalWorker) }
        runCatching { EngineBackend.stop() }
        runCatching { EngineBackend.transferPlaybackOwnership(PlaybackOwner.MUSIC) }
        runCatching { FinalFields.set(EngineBackend, engineRefField, null) }
        // Do not leave a full 120-entry journal behind for other test classes.
        runCatching { FinalFields.set(EngineBackend, journalField, java.util.ArrayDeque<String>()) }
    }

    private fun track(url: String, title: String) =
        PlayTrack(url = url, remote = false, title = title, artist = "artist", album = "album")

    @Test
    fun pendingMusicStartMustNotActivateWhenRadioOwnsPlayback() {
        val worker = PausableExecutor()
        FinalFields.set(EngineBackend, workerField, worker)

        // The user asked for music; opening the queue is still pending.
        EngineBackend.playTracks(listOf(track("/tmp/a.mp3", "TRACK-A")), 0)

        // Radio acquires playback ownership while the loader is busy.
        EngineBackend.transferPlaybackOwnership(PlaybackOwner.RADIO)
        EngineBackend.pause()
        assertFalse(engine.snapshot().playing)

        // Let the pending music loader finish.
        worker.drain()

        assertFalse(
            "a pending music start activated audio after Radio took ownership",
            engine.snapshot().playing,
        )
    }

    @Test
    fun explicitMusicPlayIsIgnoredWhileRadioOwnsPlayback() {
        EngineBackend.transferPlaybackOwnership(PlaybackOwner.RADIO)

        EngineBackend.play()

        assertFalse(
            "music.play() must not start audio while Radio owns playback",
            engine.snapshot().playing,
        )
    }

    @Test
    fun transferringOwnershipBackToMusicRestoresActivation() {
        EngineBackend.transferPlaybackOwnership(PlaybackOwner.RADIO)
        EngineBackend.transferPlaybackOwnership(PlaybackOwner.MUSIC)

        EngineBackend.play()

        assertTrue(engine.snapshot().playing)
    }

    @Test
    fun pendingMusicStartStillActivatesWhenMusicOwnsPlayback() {
        val worker = PausableExecutor()
        FinalFields.set(EngineBackend, workerField, worker)

        EngineBackend.playTracks(listOf(track("/tmp/a.mp3", "TRACK-A")), 0)
        worker.drain()

        assertTrue(engine.snapshot().playing)
    }
}
