package com.fader.mobil.engine

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.fader.mobil.core.EngineBackend
import com.fader.mobil.core.PlayTrack
import com.fader.mobil.testutil.FinalFields
import com.fader.mobil.testutil.PausableExecutor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.Executor

/**
 * Deliberately reproduces the poller lag: the cached snapshot still has the
 * previous queue size while a command arrives for the new queue. The command
 * must not restart the new queue (hard cut / token change / metadata churn).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StaleSnapshotTest {

    private lateinit var context: Context
    private lateinit var engine: MixerEngine
    private lateinit var originalWorker: Executor
    private lateinit var originalCommands: Executor

    private val workerField = EngineBackend::class.java
        .getDeclaredField("worker").apply { isAccessible = true }
    private val engineRefField = EngineBackend::class.java
        .getDeclaredField("engineRef").apply { isAccessible = true }
    private val cachedField = EngineBackend::class.java
        .getDeclaredField("cached").apply { isAccessible = true }
    private val lockField = MixerEngine::class.java
        .getDeclaredField("lock").apply { isAccessible = true }
    private val commandsField = MixerEngine::class.java
        .getDeclaredField("commands").apply { isAccessible = true }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EngineBackend.init(context)
        FinalFields.set(EngineBackend, engineRefField, null)
        EngineBackend.engine()
        EngineBackend.stop()
        engine = EngineBackend.engine()!!
        originalWorker = workerField.get(EngineBackend) as Executor
        originalCommands = commandsField.get(engine) as Executor
    }

    @After
    fun tearDown() {
        runCatching { FinalFields.set(engine, commandsField, originalCommands) }
        runCatching { FinalFields.set(EngineBackend, workerField, originalWorker) }
        runCatching { EngineBackend.stop() }
        runCatching { FinalFields.set(EngineBackend, engineRefField, null) }
    }

    private fun track(url: String, title: String) =
        PlayTrack(url = url, remote = false, title = title, artist = "artist", album = "album")

    /** Forces exactly the value the poller still holds for up to 400 ms. */
    private fun withStaleSnapshot(block: () -> Unit) {
        val lock = lockField.get(engine) as Any
        synchronized(lock) {
            FinalFields.set(EngineBackend, cachedField, EngineSnapshot())
            block()
        }
    }

    @Test
    fun staleCachedSnapshotDoesNotRestartTheQueueOnJump() {
        val worker = PausableExecutor()
        FinalFields.set(EngineBackend, workerField, worker)
        EngineBackend.playTracks(
            listOf(track("/tmp/a.mp3", "TRACK-A"), track("/tmp/b.mp3", "TRACK-B")),
            0,
        )
        worker.drain()
        val token = EngineBackend.queueToken
        val journal = EngineBackend.journalSnapshot.size

        withStaleSnapshot { EngineBackend.jumpTo(1, 0) }
        worker.drain()

        assertEquals("jump must not replace the queue", token, EngineBackend.queueToken)
        val added = EngineBackend.journalSnapshot.drop(journal)
        assertTrue(
            "no queue restart expected, got: $added",
            added.none { it.contains("queue ") },
        )
    }

    @Test
    fun staleCachedSnapshotDoesNotRestartTheQueueOnNext() {
        val worker = PausableExecutor()
        FinalFields.set(EngineBackend, workerField, worker)
        val commands = PausableExecutor()
        FinalFields.set(engine, commandsField, commands)
        EngineBackend.playTracks(
            listOf(track("/tmp/a.mp3", "TRACK-A"), track("/tmp/b.mp3", "TRACK-B")),
            0,
        )
        worker.drain()
        val token = EngineBackend.queueToken
        val journal = EngineBackend.journalSnapshot.size

        withStaleSnapshot { EngineBackend.next() }
        worker.drain()
        commands.drain()

        assertEquals(token, EngineBackend.queueToken)
        val added = EngineBackend.journalSnapshot.drop(journal)
        assertTrue(added.none { it.contains("queue ") })
    }
}
