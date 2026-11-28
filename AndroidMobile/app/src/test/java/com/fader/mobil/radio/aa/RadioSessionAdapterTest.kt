package com.fader.mobil.radio.aa

import androidx.media3.common.C
import androidx.media3.common.Player
import com.fader.mobil.core.ActivePlaybackSnapshot
import com.fader.mobil.core.ActivePlaybackState
import com.fader.mobil.core.PlaybackSource
import com.fader.mobil.radio.ActiveRadioList
import com.fader.mobil.radio.RadioListOrigin
import com.fader.mobil.radio.RadioStation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioSessionAdapterTest {

    private class FakeBridge : RadioAaBridge {
        var snapshot: ActivePlaybackSnapshot? = null
        var list: ActiveRadioList? = null
        var playCalls = 0
        var pauseCalls = 0
        var nextCalls = 0
        var previousCalls = 0
        var stopCalls = 0
        var lastIndex = -1
        var lastStations: List<RadioStation>? = null

        override fun snapshot(): ActivePlaybackSnapshot? = snapshot
        override fun activeList(): ActiveRadioList? = list
        override fun playList(
            stations: List<RadioStation>,
            index: Int,
            title: String,
            origin: RadioListOrigin,
        ) {
            lastIndex = index
            lastStations = stations
            list = ActiveRadioList(title, origin, stations, index)
        }

        override fun play() {
            playCalls++
        }

        override fun pause() {
            pauseCalls++
        }

        override fun next() {
            nextCalls++
        }

        override fun previous() {
            previousCalls++
        }

        override fun stop() {
            stopCalls++
        }
    }

    private fun station(id: String) = RadioStation(
        id = id,
        name = "Station $id",
        url = "https://stream.example.com/$id",
        faviconUrl = "https://cdn.example.com/$id.png",
    )

    private val bridge = FakeBridge()
    private lateinit var adapter: RadioSessionAdapter

    private fun create(list: ActiveRadioList?, snapshot: ActivePlaybackSnapshot?) {
        bridge.list = list
        bridge.snapshot = snapshot
        adapter = RadioSessionAdapter(bridge)
    }

    @After
    fun tearDown() {
        runCatching { adapter.release() }
    }

    @Test
    fun playlistMirrorsTheFrozenActiveList() {
        val stations = listOf(station("a"), station("b"))
        create(
            ActiveRadioList("Favorites", RadioListOrigin.FAVORITES, stations, 1),
            ActivePlaybackSnapshot(
                source = PlaybackSource.RADIO,
                state = ActivePlaybackState.PLAYING,
                title = "Current song",
                artist = "Current artist",
                stationId = "b",
                isLive = true,
                isPlaying = true,
            ),
        )

        assertEquals(2, adapter.mediaItemCount)
        assertEquals(1, adapter.currentMediaItemIndex)
        assertEquals("radio:st:b", adapter.currentMediaItem?.mediaId)
        assertEquals("Current song", adapter.mediaMetadata.title.toString())
        assertEquals("Current artist", adapter.mediaMetadata.artist.toString())
        assertEquals("Station b", adapter.mediaMetadata.albumTitle.toString())
        assertEquals(C.TIME_UNSET, adapter.duration)
        assertTrue(adapter.isCurrentMediaItemLive)
        assertFalse(adapter.isCurrentMediaItemSeekable)
        assertEquals(Player.REPEAT_MODE_OFF, adapter.repeatMode)
        assertFalse(adapter.shuffleModeEnabled)
    }

    @Test
    fun liveSemanticsAreExposedButInItemSeekingIsNot() {
        create(
            ActiveRadioList("Favorites", RadioListOrigin.FAVORITES, listOf(station("a")), 0),
            ActivePlaybackSnapshot(
                source = PlaybackSource.RADIO,
                state = ActivePlaybackState.PLAYING,
                isLive = true,
                isPlaying = true,
            ),
        )
        val commands = adapter.availableCommands
        assertTrue(commands.contains(Player.COMMAND_PLAY_PAUSE))
        assertTrue(commands.contains(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
        assertTrue(commands.contains(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
        assertFalse(commands.contains(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
        assertFalse(commands.contains(Player.COMMAND_SET_SHUFFLE_MODE))
        assertFalse(commands.contains(Player.COMMAND_SET_REPEAT_MODE))
    }

    @Test
    fun transportCommandsAreRoutedToTheSharedRadioController() {
        create(
            ActiveRadioList("Favorites", RadioListOrigin.FAVORITES, listOf(station("a")), 0),
            ActivePlaybackSnapshot(source = PlaybackSource.RADIO, isPlaying = true),
        )

        adapter.play()
        adapter.pause()
        adapter.seekToNextMediaItem()
        adapter.seekToPreviousMediaItem()
        adapter.stop()

        assertEquals(1, bridge.playCalls)
        assertEquals(1, bridge.pauseCalls)
        assertEquals(1, bridge.nextCalls)
        assertEquals(1, bridge.previousCalls)
        assertEquals(1, bridge.stopCalls)
    }

    @Test
    fun selectingAnotherStationUsesTheSameActiveList() {
        val stations = listOf(station("a"), station("b"))
        create(
            ActiveRadioList("Favorites", RadioListOrigin.FAVORITES, stations, 1),
            ActivePlaybackSnapshot(source = PlaybackSource.RADIO, isPlaying = true),
        )

        adapter.seekTo(0, 0)

        assertEquals(0, bridge.lastIndex)
        assertEquals(stations, bridge.lastStations)
    }

    @Test
    fun radioErrorIsExposedAsPlayerError() {
        create(
            ActiveRadioList("Favorites", RadioListOrigin.FAVORITES, listOf(station("a")), 0),
            ActivePlaybackSnapshot(
                source = PlaybackSource.RADIO,
                state = ActivePlaybackState.ERROR,
                error = "NETWORK",
            ),
        )
        assertNotNull(adapter.playerError)
    }

    @Test
    fun stoppedRadioShowsAnEmptyIdlePlayer() {
        create(
            ActiveRadioList("Favorites", RadioListOrigin.FAVORITES, listOf(station("a")), 0),
            ActivePlaybackSnapshot(source = PlaybackSource.NONE),
        )
        assertEquals(0, adapter.mediaItemCount)
        assertEquals(Player.STATE_IDLE, adapter.playbackState)
        assertFalse(adapter.playWhenReady)
    }

    @Test
    fun playOnTheStoppedRadioAdapterDoesNotStartMusic() {
        create(
            ActiveRadioList("Favorites", RadioListOrigin.FAVORITES, listOf(station("a")), 0),
            ActivePlaybackSnapshot(source = PlaybackSource.NONE),
        )
        adapter.play()
        assertEquals(0, bridge.playCalls)
    }

    @Test
    fun emptyRadioStateIsIdle() {
        create(null, ActivePlaybackSnapshot(source = PlaybackSource.NONE))
        assertEquals(0, adapter.mediaItemCount)
        assertEquals(Player.STATE_IDLE, adapter.playbackState)
        assertFalse(adapter.playWhenReady)
    }
}
