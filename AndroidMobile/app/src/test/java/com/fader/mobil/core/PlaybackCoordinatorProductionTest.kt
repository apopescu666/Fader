package com.fader.mobil.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.fader.mobil.engine.MixerEngine
import com.fader.mobil.radio.RadioStation
import com.fader.mobil.radio.playback.RadioBackend
import com.fader.mobil.radio.playback.RadioPlaybackState
import com.fader.mobil.radio.playback.testutil.FakeRadioTransport
import com.fader.mobil.radio.playback.testutil.ManualScheduler
import com.fader.mobil.testutil.FinalFields
import com.fader.mobil.testutil.PausableExecutor
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Coordinator tests on the real production music path (EngineBackend) and the
 * real radio backend (RadioBackend + fake transport). No audio device needed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackCoordinatorProductionTest {

    private lateinit var context: Context
    private lateinit var engine: MixerEngine
    private lateinit var worker: PausableExecutor
    private lateinit var originalWorker: Executor
    private var coordinator: PlaybackCoordinator? = null

    private val workerField = EngineBackend::class.java
        .getDeclaredField("worker").apply { isAccessible = true }
    private val engineRefField = EngineBackend::class.java
        .getDeclaredField("engineRef").apply { isAccessible = true }
    private val journalField = EngineBackend::class.java
        .getDeclaredField("journal").apply { isAccessible = true }
    private val cachedField = EngineBackend::class.java
        .getDeclaredField("cached").apply { isAccessible = true }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EngineBackend.init(context)
        FinalFields.set(EngineBackend, engineRefField, null)
        EngineBackend.engine()
        EngineBackend.stop()
        EngineBackend.transferPlaybackOwnership(PlaybackOwner.MUSIC)
        originalWorker = workerField.get(EngineBackend) as Executor
        worker = PausableExecutor()
        FinalFields.set(EngineBackend, workerField, worker)
        engine = EngineBackend.engine()!!
    }

    @After
    fun tearDown() {
        runCatching { coordinator?.release() }
        coordinator = null
        runCatching { FinalFields.set(EngineBackend, workerField, originalWorker) }
        runCatching { EngineBackend.stop() }
        runCatching { EngineBackend.transferPlaybackOwnership(PlaybackOwner.MUSIC) }
        runCatching { FinalFields.set(EngineBackend, engineRefField, null) }
        // Do not leave a full 120-entry journal behind for other test classes.
        runCatching { FinalFields.set(EngineBackend, journalField, java.util.ArrayDeque<String>()) }
    }

    private fun track(url: String, title: String) =
        PlayTrack(url = url, remote = false, title = title, artist = "artist", album = "album")

    private fun titles() = EngineBackend.queueSnapshot().map { it.title }

    private fun station(id: String = "uuid-1", name: String = "Jazz FM") = RadioStation(
        id = id,
        name = name,
        url = "https://stream.example.com/$id",
        faviconUrl = "https://cdn.example.com/$id.png",
    )

    /** Lets EngineBackend's cached snapshot catch up with the engine. */
    private fun syncCache() {
        FinalFields.set(EngineBackend, cachedField, engine.snapshot())
    }

    private class RadioHarness {
        val transport = FakeRadioTransport()
        val scheduler = ManualScheduler()
        val backend = RadioBackend(transport, scheduler, clock = { scheduler.currentTimeMs })
        val port = RadioBackendPort(backend)
    }

    @Test
    fun musicOnlyPathNeverCreatesRadioAndKeepsTheExistingQueue() {
        var factoryCalls = 0
        val coordinator = PlaybackCoordinator(EngineMusicPort) {
            factoryCalls++
            error("radio must not be created for music-only usage")
        }
        this.coordinator = coordinator

        assertTrue(
            coordinator.startMusic {
                EngineBackend.playTracks(
                    listOf(track("/tmp/a.mp3", "TRACK-A"), track("/tmp/b.mp3", "TRACK-B")),
                    0,
                )
            },
        )
        worker.drain()

        assertEquals(0, factoryCalls)
        assertTrue(engine.snapshot().playing)
        assertEquals(listOf("TRACK-A", "TRACK-B"), titles())
        assertEquals(PlaybackSource.LOCAL_MUSIC, coordinator.snapshot().source)
        assertEquals(PlaybackOwner.MUSIC, EngineBackend.owner)
    }

    @Test
    fun musicToRadioPreservesQueueIndexShuffleAndRepeat() {
        val harness = RadioHarness()
        val coordinator = PlaybackCoordinator(EngineMusicPort) { harness.port }
        this.coordinator = coordinator

        EngineBackend.setShuffle(true)
        while (EngineBackend.repeat != 0) EngineBackend.cycleRepeat()
        coordinator.startMusic {
            EngineBackend.playTracks(
                listOf(
                    track("/tmp/a.mp3", "TRACK-A"),
                    track("/tmp/b.mp3", "TRACK-B"),
                    track("/tmp/c.mp3", "TRACK-C"),
                ),
                1,
            )
        }
        worker.drain()
        syncCache()
        assertTrue(engine.snapshot().playing)
        val indexBefore = EngineBackend.queueIndex
        val positionBefore = EngineBackend.positionMs

        assertTrue(coordinator.startRadio(station()))

        assertFalse("music must be silent while radio owns playback", engine.snapshot().playing)
        assertEquals(listOf("TRACK-A", "TRACK-B", "TRACK-C"), titles())
        // The visible index and position are preserved, not rebuilt.
        assertEquals(indexBefore, EngineBackend.queueIndex)
        assertEquals(positionBefore, EngineBackend.positionMs)
        assertTrue(EngineBackend.shuffle)
        assertEquals(0, EngineBackend.repeat)
        assertEquals(PlaybackSource.RADIO, coordinator.snapshot().source)
        assertEquals(PlaybackOwner.RADIO, EngineBackend.owner)

        // Returning to music resumes the preserved queue instead of rebuilding it.
        assertTrue(coordinator.startMusic { EngineBackend.play() })
        assertTrue(engine.snapshot().playing)
        assertEquals(listOf("TRACK-A", "TRACK-B", "TRACK-C"), titles())
        assertEquals(indexBefore, EngineBackend.queueIndex)
    }

    @Test
    fun pendingMusicStartIsSuppressedWhenRadioTakesOwnership() {
        val harness = RadioHarness()
        val coordinator = PlaybackCoordinator(EngineMusicPort) { harness.port }
        this.coordinator = coordinator

        coordinator.startMusic {
            EngineBackend.playTracks(listOf(track("/tmp/a.mp3", "TRACK-A")), 0)
        }
        // The loader has not run yet; radio takes ownership now.
        assertTrue(coordinator.startRadio(station()))
        worker.drain()

        assertFalse(
            "pending music start must stay silent after radio takes ownership",
            engine.snapshot().playing,
        )
        assertEquals(PlaybackSource.RADIO, coordinator.snapshot().source)
    }

    @Test
    fun obsoleteRadioMetadataAfterSwitchToMusicIsIgnored() {
        val harness = RadioHarness()
        val coordinator = PlaybackCoordinator(EngineMusicPort) { harness.port }
        this.coordinator = coordinator

        coordinator.startRadio(station())
        harness.transport.emitReady()
        val radioToken = harness.transport.preparedToken
        assertEquals(PlaybackSource.RADIO, coordinator.snapshot().source)

        coordinator.startMusic {
            EngineBackend.playTracks(listOf(track("/tmp/a.mp3", "TRACK-A")), 0)
        }
        worker.drain()

        harness.transport.emitMetadata("Ghost - Song", radioToken)
        assertEquals(PlaybackSource.LOCAL_MUSIC, coordinator.snapshot().source)
        assertEquals("TRACK-A", coordinator.snapshot().title)
        assertEquals("artist", coordinator.snapshot().artist)
        assertEquals(RadioPlaybackState.RELEASED, harness.backend.snapshot().state)
    }

    @Test
    fun repeatedSwitchingReleasesEveryRadioBackend() {
        val harnesses = mutableListOf<RadioHarness>()
        val coordinator = PlaybackCoordinator(EngineMusicPort) {
            RadioHarness().also { harnesses += it }.port
        }
        this.coordinator = coordinator
        assertTrue(
            coordinator.startMusic {
                EngineBackend.playTracks(listOf(track("/tmp/a.mp3", "TRACK-A")), 0)
            },
        )
        worker.drain()

        repeat(3) { cycle ->
            assertTrue(coordinator.startRadio(station("uuid-$cycle")))
            assertTrue(coordinator.startMusic { })
        }

        assertEquals(3, harnesses.size)
        harnesses.forEach { harness ->
            assertEquals(1, harness.transport.releaseCalls)
            assertEquals(RadioPlaybackState.RELEASED, harness.backend.snapshot().state)
        }
    }

    @Test
    fun radioInitializationFailureLeavesMusicAvailable() {
        val coordinator = PlaybackCoordinator(EngineMusicPort) {
            error("no radio backend")
        }
        this.coordinator = coordinator

        assertFalse(coordinator.startRadio(station()))
        assertEquals(PlaybackSource.NONE, coordinator.snapshot().source)
        assertEquals(ActivePlaybackState.ERROR, coordinator.snapshot().state)

        assertTrue(
            coordinator.startMusic {
                EngineBackend.playTracks(listOf(track("/tmp/a.mp3", "TRACK-A")), 0)
            },
        )
        worker.drain()
        assertTrue(engine.snapshot().playing)
        assertEquals(PlaybackSource.LOCAL_MUSIC, coordinator.snapshot().source)
    }
}
