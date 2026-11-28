package com.fader.mobil.engine

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.fader.mobil.core.EngineBackend
import com.fader.mobil.core.PlayTrack
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import org.robolectric.annotation.Config

/**
 * The car adapter must mirror the phone queue (the single source of truth),
 * including a queue replaced while Android Auto stays connected.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EngineAdapterSyncTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EngineBackend.init(context)
        EngineBackend.engine()
        EngineBackend.stop()
    }

    @After
    fun tearDown() {
        EngineBackend.stop()
    }

    /** Runs the adapter's 500 ms invalidation tick, like a real device. */
    private fun tick() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600))

    private fun track(url: String, title: String) =
        PlayTrack(url = url, remote = false, title = title, artist = "artist", album = "album")

    @Test
    fun carPlaylistFollowsAPhoneQueueChange() {
        EngineBackend.playTracks(
            listOf(track("/tmp/a.mp3", "A"), track("/tmp/b.mp3", "B")),
            0,
        )
        val adapter = EngineAdapter()
        tick()
        assertEquals(2, adapter.mediaItemCount)
        assertEquals("A", adapter.getMediaItemAt(0).mediaMetadata.title.toString())
        assertEquals("B", adapter.getMediaItemAt(1).mediaMetadata.title.toString())

        EngineBackend.playTracks(listOf(track("/tmp/c.mp3", "C")), 0)
        tick()

        assertEquals(1, adapter.mediaItemCount)
        assertEquals("C", adapter.getMediaItemAt(0).mediaMetadata.title.toString())
        assertEquals("C", adapter.currentMediaItem?.mediaMetadata?.title.toString())
    }

    @Test
    fun carQueueMarksExternalModeAndKeepsTheContainer() {
        val container = "folder|1|https://nas.local/Rock/|Rock"
        EngineBackend.playCarTracks(
            listOf(track("https://nas.local/Rock/a.mp3", "A")),
            0,
            0,
            container,
        )
        assertTrue(EngineBackend.isPlayingExternal)
        assertEquals(container, EngineBackend.externalContainerUrl)

        val adapter = EngineAdapter()
        tick()
        assertEquals(1, adapter.mediaItemCount)
        assertEquals("A", adapter.getMediaItemAt(0).mediaMetadata.title.toString())

        EngineBackend.playTracks(listOf(track("/tmp/d.mp3", "D")), 0)
        tick()
        assertFalse(EngineBackend.isPlayingExternal)
        assertNull(EngineBackend.externalContainerUrl)
        assertEquals("D", adapter.currentMediaItem?.mediaMetadata?.title.toString())
    }

    @Test
    fun carNextAndPreviousUseTheEngineTransportNotTheFlatIndex() {
        EngineBackend.playTracks(
            listOf(track("/tmp/a.mp3", "A"), track("/tmp/b.mp3", "B")),
            0,
        )
        val adapter = EngineAdapter()
        tick()

        var before = EngineBackend.journalSnapshot.size
        adapter.seekToNextMediaItem()
        var added = EngineBackend.journalSnapshot.drop(before)
        assertTrue(added.any { it.endsWith("next") })
        assertTrue(added.none { it.contains("jump to") })

        before = EngineBackend.journalSnapshot.size
        adapter.seekToPreviousMediaItem()
        added = EngineBackend.journalSnapshot.drop(before)
        assertTrue(added.any { it.endsWith("previous") })
        assertTrue(added.none { it.contains("jump to") })

        // A plain seek to an item still goes through the queue jump.
        before = EngineBackend.journalSnapshot.size
        adapter.seekTo(1, 0)
        added = EngineBackend.journalSnapshot.drop(before)
        assertTrue(added.any { it.contains("jump to 1") })
    }

    @Test
    fun carAdapterStartsWithTheCurrentTrackOfTheSharedQueue() {
        EngineBackend.playTracks(
            listOf(track("/tmp/a.mp3", "A"), track("/tmp/b.mp3", "B")),
            1,
        )
        val adapter = EngineAdapter()
        tick()
        assertEquals(2, adapter.mediaItemCount)
        assertEquals("B", adapter.currentMediaItem?.mediaMetadata?.title.toString())
    }
}
