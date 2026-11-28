package com.fader.mobil.engine

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.fader.mobil.core.EngineBackend
import com.fader.mobil.core.PlayTrack
import com.fader.mobil.testutil.FinalFields
import com.fader.mobil.testutil.PausableExecutor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.Executor

/**
 * Queue-replacement guards that do not need the transport executor, so the
 * same tests can run on the baseline, Phase 1 and the current build.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JumpGuardTest {

    private lateinit var context: Context
    private lateinit var originalWorker: Executor
    private lateinit var engine: MixerEngine

    private val workerField = EngineBackend::class.java
        .getDeclaredField("worker").apply { isAccessible = true }
    private val engineRefField = EngineBackend::class.java
        .getDeclaredField("engineRef").apply { isAccessible = true }
    private val cachedField = EngineBackend::class.java
        .getDeclaredField("cached").apply { isAccessible = true }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EngineBackend.init(context)
        FinalFields.set(EngineBackend, engineRefField, null)
        EngineBackend.engine()
        EngineBackend.stop()
        originalWorker = workerField.get(EngineBackend) as Executor
        engine = EngineBackend.engine()!!
    }

    @After
    fun tearDown() {
        runCatching { FinalFields.set(EngineBackend, workerField, originalWorker) }
        runCatching { EngineBackend.stop() }
        runCatching { FinalFields.set(EngineBackend, engineRefField, null) }
    }

    private fun track(url: String, title: String) =
        PlayTrack(url = url, remote = false, title = title, artist = "artist", album = "album")

    private fun titles() = EngineBackend.queueSnapshot().map { it.title }

    @Test
    fun pendingJumpDoesNotTouchAReplacedQueue() {
        val worker = PausableExecutor()
        FinalFields.set(EngineBackend, workerField, worker)

        EngineBackend.playTracks(listOf(track("/tmp/a.mp3", "TRACK-A"), track("/tmp/b.mp3", "TRACK-B")), 0)
        worker.drain()
        // The state poller may not have refreshed its cached snapshot yet.
        FinalFields.set(EngineBackend, cachedField, engine.snapshot())

        EngineBackend.jumpTo(1, 0)
        EngineBackend.playTracks(listOf(track("/tmp/c.mp3", "TRACK-C"), track("/tmp/d.mp3", "TRACK-D")), 0)
        worker.drain()

        assertEquals(listOf("TRACK-C", "TRACK-D"), titles())
        assertFalse(EngineTrace.snapshot().any { it.contains("open failed: TRACK-B") })
        assertEquals(0, EngineBackend.queueIndex)
    }

    @Test
    fun rapidPlaylistSwitchesKeepOnlyTheLastQueue() {
        val worker = PausableExecutor()
        FinalFields.set(EngineBackend, workerField, worker)
        val before = EngineBackend.queueToken

        EngineBackend.playTracks(listOf(track("/tmp/a.mp3", "TRACK-A")), 0)
        EngineBackend.playTracks(listOf(track("/tmp/b.mp3", "TRACK-B")), 0)
        EngineBackend.playTracks(listOf(track("/tmp/c.mp3", "TRACK-C")), 0)
        worker.drain()

        assertEquals(before + 3, EngineBackend.queueToken)
        assertEquals(listOf("TRACK-C"), titles())
        assertEquals(0, EngineBackend.queueIndex)
    }

    @Test
    fun jumpAfterEngineReleaseIsIgnored() {
        engine.release()
        EngineBackend.playTracks(listOf(track("/tmp/a.mp3", "TRACK-A")), 0)
        EngineBackend.jumpTo(0, 0)
        assertEquals(listOf("TRACK-A"), titles())
    }
}
