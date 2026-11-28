package com.fader.mobil.radio

import com.fader.mobil.core.PlaybackCoordinator
import com.fader.mobil.core.PlaybackSource
import com.fader.mobil.testutil.FakeMusicPort
import com.fader.mobil.testutil.FakeRadioPort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioPlaybackControllerTest {

    private val music = FakeMusicPort()
    private val radio = FakeRadioPort()
    private val coordinator = PlaybackCoordinator(music) { radio }
    private val played = mutableListOf<RadioStation>()
    private val controller = RadioPlaybackController(coordinator) { played += it }

    private fun station(id: String) = RadioStation(
        id = id,
        name = "Station $id",
        url = "https://stream.example.com/$id",
    )

    @Test
    fun playStartsTheStationAndFreezesTheList() {
        val original = mutableListOf(station("a"), station("b"))

        assertTrue(controller.play(original, 0, "Favorites", RadioListOrigin.FAVORITES))

        assertEquals(1, radio.startCalls)
        assertEquals("a", controller.currentStation?.id)
        assertEquals(2, controller.current?.stations?.size)

        original += station("c")
        assertEquals(2, controller.current?.stations?.size)
        assertEquals("Favorites", controller.current?.title)
    }

    @Test
    fun listChangesAreReportedForSessionPersistence() {
        val persisted = mutableListOf<ActiveRadioList?>()
        val fresh = RadioPlaybackController(
            coordinator,
            onPlayed = {},
            onListChanged = { persisted += it },
        )

        fresh.play(
            listOf(station("a"), station("b")),
            0,
            "Favorites",
            RadioListOrigin.FAVORITES,
        )
        assertEquals("a", persisted.last()?.station?.id)

        fresh.next()
        assertEquals("b", persisted.last()?.station?.id)

        fresh.clearActiveList()
        assertNull(persisted.last())
    }

    @Test
    fun nextAndPreviousDoNotWrap() {
        val list = listOf(station("a"), station("b"))
        controller.play(list, 0, "Test", RadioListOrigin.SEARCH)

        assertFalse(controller.canPrevious)
        assertFalse(controller.previous())

        assertTrue(controller.canNext)
        assertTrue(controller.next())
        assertEquals("b", controller.currentStation?.id)
        assertFalse("last station must not wrap", controller.canNext)
        assertFalse(controller.next())

        assertTrue(controller.previous())
        assertEquals("a", controller.currentStation?.id)
    }

    @Test
    fun nextIsUnavailableWhileMusicOwnsPlayback() {
        controller.play(listOf(station("a"), station("b")), 0, "Test", RadioListOrigin.SEARCH)
        assertTrue(controller.canNext)

        music.playing("Song")
        coordinator.startMusic { }

        assertFalse(controller.canNext)
        assertFalse(controller.next())
        assertEquals("a", controller.current?.station?.id)
    }

    @Test
    fun stopOnlyStopsRadio() {
        controller.play(listOf(station("a")), 0, "Test", RadioListOrigin.SEARCH)
        controller.stop()
        assertTrue(radio.stopCalls >= 1)
        assertEquals(0, music.stopCalls)

        music.state = music.state.copy(hasQueue = true, playing = true, title = "Song")
        coordinator.startMusic { }
        controller.stop()
        assertEquals(0, music.stopCalls)
    }

    @Test
    fun historyIsWrittenOnlyWhenTheStationPlays() {
        radio.markPlayingOnStart = false
        controller.play(listOf(station("a")), 0, "Test", RadioListOrigin.SEARCH)

        assertTrue("browsing/selecting alone must not write history", played.isEmpty())

        radio.ready()
        assertEquals(listOf("a"), played.map { it.id })

        radio.ready()
        assertEquals("same playback must not duplicate history", 1, played.size)
    }

    @Test
    fun failedStationIsNotWrittenToHistory() {
        radio.startResult = false
        val started = controller.play(listOf(station("a")), 0, "Test", RadioListOrigin.SEARCH)

        assertFalse(started)
        assertTrue(played.isEmpty())
    }

    @Test
    fun rapidSelectionsKeepTheLatestStationInFront() {
        val list = listOf(station("a"), station("b"), station("c"))

        controller.play(list, 0, "Test", RadioListOrigin.SEARCH)
        controller.play(list, 2, "Test", RadioListOrigin.SEARCH)

        assertEquals("c", controller.currentStation?.id)
        assertEquals("c", played.last().id)
        assertEquals(2, controller.current?.index)
        assertFalse(controller.canNext)
    }

    @Test
    fun editingThePlayingStationDoesNotRestartPlayback() {
        val list = listOf(station("a"), station("b"))
        controller.play(list, 0, "Test", RadioListOrigin.CUSTOM)
        assertEquals(1, radio.startCalls)

        val edited = station("a").copy(
            name = "Edited",
            url = "https://stream.example.com/a-new",
            faviconUrl = "https://cdn.example.com/a-new.png",
        )
        controller.updateStation(edited)

        assertEquals("https://stream.example.com/a-new", controller.currentStation?.url)
        assertEquals("Edited", controller.currentStation?.name)
        assertEquals("edited station must not restart audio", 1, radio.startCalls)
        assertEquals(PlaybackSource.RADIO, coordinator.snapshot().source)
    }

    @Test
    fun editedStationInTheActiveListIsUsedByNext() {
        val list = listOf(station("a"), station("b"))
        controller.play(list, 0, "Test", RadioListOrigin.CUSTOM)
        controller.updateStation(
            station("b").copy(url = "https://stream.example.com/b-new"),
        )

        assertTrue(controller.next())
        assertEquals("https://stream.example.com/b-new", radio.stations.last().url)
    }

    @Test
    fun switchingToMusicKeepsTheListButDisablesSkip() {
        val list = listOf(station("a"), station("b"))
        controller.play(list, 0, "Test", RadioListOrigin.SEARCH)
        assertEquals(2, controller.current?.stations?.size)

        music.state = music.state.copy(hasQueue = true, playing = true, title = "Song")
        coordinator.startMusic { }

        assertEquals(2, controller.current?.stations?.size)
        assertFalse(controller.canNext)
    }
}
