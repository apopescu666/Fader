package com.fader.mobil.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EngineBackendStateTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EngineBackend.init(context)
        EngineBackend.engine()
        EngineBackend.stop()
    }

    private fun track(url: String, title: String) =
        PlayTrack(url = url, remote = false, title = title, artist = "artist", album = "album")

    @Test
    fun everyQueueReplacementBumpsTheToken() {
        val before = EngineBackend.queueToken
        EngineBackend.playTracks(listOf(track("/tmp/a.mp3", "A")), 0)
        assertEquals(before + 1, EngineBackend.queueToken)
        EngineBackend.playTracks(listOf(track("/tmp/b.mp3", "B")), 0)
        assertEquals(before + 2, EngineBackend.queueToken)
        EngineBackend.playCarTracks(listOf(track("/tmp/c.mp3", "C")), 0, 0, null)
        assertEquals(before + 3, EngineBackend.queueToken)
    }

    @Test
    fun queueSnapshotReflectsTheActiveQueue() {
        EngineBackend.playCarTracks(
            listOf(track("/tmp/a.mp3", "A"), track("/tmp/b.mp3", "B")),
            0,
            0,
            "folder|0|/tmp/|tmp",
        )
        val snapshot = EngineBackend.queueSnapshot()
        assertEquals(2, snapshot.size)
        assertEquals("A", snapshot[0].title)
        assertEquals("B", snapshot[1].title)
        assertTrue(EngineBackend.isPlayingExternal)
        assertEquals("folder|0|/tmp/|tmp", EngineBackend.externalContainerUrl)
    }

    @Test
    fun repeatCyclesThroughOffAllOne() {
        val start = EngineBackend.repeat
        assertEquals((start + 1) % 3, cycleAndRead())
        assertEquals((start + 2) % 3, cycleAndRead())
        assertEquals(start, cycleAndRead())
    }

    private fun cycleAndRead(): Int {
        EngineBackend.cycleRepeat()
        return EngineBackend.repeat
    }

    @Test
    fun shuffleFlagRoundTripsAndPersistsInMemory() {
        EngineBackend.setShuffle(true)
        assertTrue(EngineBackend.shuffle)
        EngineBackend.setShuffle(false)
        assertEquals(false, EngineBackend.shuffle)
    }
}
