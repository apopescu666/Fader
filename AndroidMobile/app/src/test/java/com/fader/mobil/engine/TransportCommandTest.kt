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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.Executor

/**
 * Pending transport commands: a Next pressed on the old queue must not advance
 * a queue the user started afterwards, and commands after release must be safe.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TransportCommandTest {

    private lateinit var context: Context
    private lateinit var engine: MixerEngine
    private lateinit var originalCommands: Executor

    private val commandsField = MixerEngine::class.java
        .getDeclaredField("commands").apply { isAccessible = true }
    private val engineRefField = EngineBackend::class.java
        .getDeclaredField("engineRef").apply { isAccessible = true }
    private val workerField = EngineBackend::class.java
        .getDeclaredField("worker").apply { isAccessible = true }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EngineBackend.init(context)
        FinalFields.set(EngineBackend, engineRefField, null)
        EngineBackend.engine()
        EngineBackend.stop()
        engine = EngineBackend.engine()!!
        originalCommands = commandsField.get(engine) as Executor
        originalWorker = workerField.get(EngineBackend) as Executor
    }

    private lateinit var originalWorker: Executor

    @After
    fun tearDown() {
        runCatching { FinalFields.set(engine, commandsField, originalCommands) }
        runCatching { FinalFields.set(EngineBackend, workerField, originalWorker) }
        runCatching { EngineBackend.stop() }
        runCatching { FinalFields.set(EngineBackend, engineRefField, null) }
    }

    private fun track(url: String, title: String) =
        PlayTrack(url = url, remote = false, title = title, artist = "artist", album = "album")

    @Test
    fun pendingNextDoesNotAdvanceAReplacedQueue() {
        val worker = PausableExecutor()
        FinalFields.set(EngineBackend, workerField, worker)
        val commands = PausableExecutor()
        FinalFields.set(engine, commandsField, commands)

        EngineBackend.playTracks(listOf(track("/tmp/a.mp3", "TRACK-A"), track("/tmp/b.mp3", "TRACK-B")), 0)
        worker.drain()

        EngineBackend.next()
        EngineBackend.playTracks(listOf(track("/tmp/c.mp3", "TRACK-C"), track("/tmp/d.mp3", "TRACK-D")), 0)
        worker.drain()
        commands.drain()

        assertEquals(listOf("TRACK-C", "TRACK-D"), EngineBackend.queueSnapshot().map { it.title })
        assertFalse(EngineTrace.snapshot().any { it.contains("open failed: TRACK-D") })
        assertTrue(EngineTrace.snapshot().any { it.contains("next dropped") })
    }

    @Test
    fun transportCommandsAfterReleaseDoNotCrash() {
        FinalFields.set(engine, engineRefField, null)
        engine.release()
        engine.next()
        engine.previous()
    }
}
