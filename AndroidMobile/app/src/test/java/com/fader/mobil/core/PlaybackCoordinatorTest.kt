package com.fader.mobil.core

import com.fader.mobil.radio.RadioFailure
import com.fader.mobil.radio.RadioStation
import com.fader.mobil.radio.playback.RadioPlaybackSnapshot
import com.fader.mobil.radio.playback.RadioPlaybackState
import com.fader.mobil.testutil.FakeMusicPort
import com.fader.mobil.testutil.FakeRadioPort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackCoordinatorTest {

    private val music = FakeMusicPort()

    private fun station(id: String = "uuid-1", name: String = "Jazz FM") = RadioStation(
        id = id,
        name = name,
        url = "https://stream.example.com/$id",
        faviconUrl = "https://cdn.example.com/$id.png",
    )

    private fun coordinator(radio: FakeRadioPort): PlaybackCoordinator =
        PlaybackCoordinator(music) { radio }

    @Test
    fun musicOnlyNeverCreatesTheRadioBackend() {
        var factoryCalls = 0
        val coordinator = PlaybackCoordinator(music) {
            factoryCalls++
            FakeRadioPort()
        }
        music.playing("Song")

        assertTrue(coordinator.startMusic { })
        assertEquals(0, factoryCalls)
        val snapshot = coordinator.snapshot()
        assertEquals(PlaybackSource.LOCAL_MUSIC, snapshot.source)
        assertEquals(ActivePlaybackState.PLAYING, snapshot.state)
        assertEquals("Song", snapshot.title)
        assertTrue(snapshot.canSeek)
        assertTrue(snapshot.canShuffle)
        assertFalse(snapshot.isLive)
    }

    @Test
    fun nasMusicIsReportedAsNasSource() {
        val coordinator = coordinator(FakeRadioPort())
        music.state = music.state.copy(
            playing = true,
            hasQueue = true,
            remote = true,
            title = "Nas Song",
            durationMs = 10_000,
        )

        coordinator.startMusic { }

        assertEquals(PlaybackSource.NAS_MUSIC, coordinator.snapshot().source)
    }

    @Test
    fun startRadioPausesMusicBeforeStartingTheStation() {
        val radio = FakeRadioPort()
        val coordinator = coordinator(radio)
        music.playing("Song")
        var pausedBeforeStart = false
        radio.onStart = { pausedBeforeStart = !music.state().playing }

        assertTrue(coordinator.startRadio(station()))

        assertTrue(pausedBeforeStart)
        assertEquals(1, music.pauseCalls)
        assertEquals(1, radio.startCalls)
        assertEquals(PlaybackSource.RADIO, coordinator.snapshot().source)
    }

    @Test
    fun radioIsRefusedWhenMusicCannotBeSilenced() {
        val radio = FakeRadioPort()
        val coordinator = coordinator(radio)
        music.playing("Song")
        music.pauseResult = false

        assertFalse(coordinator.startRadio(station()))

        assertEquals(0, radio.startCalls)
        assertEquals(PlaybackSource.LOCAL_MUSIC, coordinator.snapshot().source)
        assertNotNull(coordinator.snapshot().error)
        // Ownership is handed back to music because Radio never started.
        assertEquals(1, music.claimMusicCalls)
    }

    @Test
    fun radioFactoryFailurePublishesAnErrorWithoutStartingMusic() {
        val coordinator = PlaybackCoordinator(music) { error("radio unavailable") }
        music.playing("Song")

        assertFalse(coordinator.startRadio(station()))

        val snapshot = coordinator.snapshot()
        assertEquals(PlaybackSource.NONE, snapshot.source)
        assertEquals(ActivePlaybackState.ERROR, snapshot.state)
        assertNotNull(snapshot.error)
        assertEquals(0, music.playCalls)
    }

    @Test
    fun stationFailureLeavesRadioInErrorState() {
        val radio = FakeRadioPort().apply {
            startResult = false
            state = RadioPlaybackSnapshot(state = RadioPlaybackState.ERROR, error = RadioFailure.CLIENT)
        }
        val coordinator = coordinator(radio)
        music.playing("Song")

        assertFalse(coordinator.startRadio(station()))

        val snapshot = coordinator.snapshot()
        assertEquals(PlaybackSource.RADIO, snapshot.source)
        assertEquals(ActivePlaybackState.ERROR, snapshot.state)
        assertEquals("CLIENT", snapshot.error)
        assertEquals(0, music.playCalls)
    }

    @Test
    fun switchingToMusicStopsAndReleasesRadioBeforeActivation() {
        val radio = FakeRadioPort()
        val coordinator = coordinator(radio)
        music.playing("Song")
        coordinator.startRadio(station())

        val order = mutableListOf<String>()
        radio.onStop = { order += "stop" }
        radio.onRelease = { order += "release" }

        assertTrue(coordinator.startMusic { order += "activate" })

        assertEquals(listOf("stop", "release", "activate"), order)
        assertEquals(1, radio.releaseCalls)
        assertEquals(PlaybackSource.LOCAL_MUSIC, coordinator.snapshot().source)
    }

    @Test
    fun everyReturnToRadioCreatesAFreshBackendAndReleasesTheOldOne() {
        val created = mutableListOf<FakeRadioPort>()
        val coordinator = PlaybackCoordinator(music) {
            FakeRadioPort().also { created += it }
        }
        music.playing("Song")

        coordinator.startRadio(station())
        coordinator.startMusic { }
        coordinator.startRadio(station("uuid-2"))

        assertEquals(2, created.size)
        assertEquals(1, created[0].releaseCalls)
        assertEquals(0, created[1].releaseCalls)
        assertEquals(PlaybackSource.RADIO, coordinator.snapshot().source)
    }

    @Test
    fun pauseAndPlayAreRoutedToTheActiveSource() {
        val radio = FakeRadioPort()
        val coordinator = coordinator(radio)
        coordinator.startRadio(station())

        coordinator.pause()
        assertEquals(1, radio.pauseCalls)
        coordinator.play()
        assertEquals(1, radio.playCalls)
        assertEquals(0, music.playCalls)

        music.state = music.state.copy(hasQueue = true, playing = false, title = "Song")
        coordinator.startMusic { }
        coordinator.pause()
        assertEquals(2, music.pauseCalls)
    }

    @Test
    fun stopRadioReleasesTheBackendAndRestoresMusicOwnership() {
        val radio = FakeRadioPort()
        val coordinator = coordinator(radio)
        music.playing("Song")
        coordinator.startRadio(station())

        coordinator.stop()

        assertEquals(1, radio.stopCalls)
        assertEquals(1, radio.releaseCalls)
        assertEquals(PlaybackSource.NONE, coordinator.snapshot().source)
        assertEquals(ActivePlaybackState.STOPPED, coordinator.snapshot().state)
        assertTrue(music.claimMusicCalls >= 1)
    }

    @Test
    fun stopMusicUsesTheExistingEngineStop() {
        val coordinator = coordinator(FakeRadioPort())
        music.playing("Song")
        coordinator.startMusic { }
        assertEquals(PlaybackSource.LOCAL_MUSIC, coordinator.snapshot().source)

        coordinator.stop()

        assertEquals(1, music.stopCalls)
        assertEquals(PlaybackSource.NONE, coordinator.snapshot().source)
        assertEquals(ActivePlaybackState.STOPPED, coordinator.snapshot().state)
    }

    @Test
    fun radioSnapshotExposesOnlyRadioCapabilities() {
        val coordinator = coordinator(FakeRadioPort())
        music.playing("Song")
        coordinator.startRadio(station())

        val snapshot = coordinator.snapshot()
        assertEquals(PlaybackSource.RADIO, snapshot.source)
        assertTrue(snapshot.isLive)
        assertFalse(snapshot.canSeek)
        assertFalse(snapshot.canShuffle)
        assertFalse(snapshot.canRepeat)
        assertTrue(snapshot.canSkip)
        assertTrue(snapshot.canFavorite)
        assertEquals(0L, snapshot.durationMs)
    }

    @Test
    fun radioErrorNeverResumesMusic() {
        val radio = FakeRadioPort()
        val coordinator = coordinator(radio)
        music.playing("Song")
        coordinator.startRadio(station())

        radio.state = radio.state.copy(state = RadioPlaybackState.ERROR)
        radio.notifyChanged()

        assertEquals(ActivePlaybackState.ERROR, coordinator.snapshot().state)
        assertEquals(0, music.playCalls)
    }

    @Test
    fun radioListenerIsDetachedAfterSwitchingToMusic() {
        val radio = FakeRadioPort()
        val coordinator = coordinator(radio)
        coordinator.startRadio(station())

        coordinator.startMusic { }

        assertEquals(0, radio.listenerCount())
    }

    @Test
    fun stopDuringRadioStartLeavesNoActiveSource() {
        val radio = FakeRadioPort()
        val coordinator = coordinator(radio)
        music.playing("Song")
        radio.onStart = { coordinator.stop() }

        coordinator.startRadio(station())

        assertEquals(PlaybackSource.NONE, coordinator.snapshot().source)
        assertEquals(ActivePlaybackState.STOPPED, coordinator.snapshot().state)
    }

    @Test
    fun releaseDuringRadioStartLeavesTheCoordinatorTerminal() {
        val radio = FakeRadioPort()
        val coordinator = coordinator(radio)
        music.playing("Song")
        radio.onStart = { coordinator.release() }

        coordinator.startRadio(station())

        assertEquals(PlaybackSource.NONE, coordinator.snapshot().source)
        assertTrue(radio.releaseCalls >= 1)
        assertFalse(coordinator.startRadio(station()))
        assertFalse(coordinator.startMusic { })
    }

    @Test
    fun pauseDuringRadioStartIsNotOverwrittenByTheOldStart() {
        val radio = FakeRadioPort()
        val coordinator = coordinator(radio)
        music.playing("Song")
        radio.onStart = { coordinator.pause() }

        coordinator.startRadio(station())

        val snapshot = coordinator.snapshot()
        assertEquals(PlaybackSource.RADIO, snapshot.source)
        assertEquals(ActivePlaybackState.PAUSED, snapshot.state)
    }

    @Test
    fun newerCommandDuringMusicActivationWins() {
        val radio = FakeRadioPort()
        val coordinator = coordinator(radio)
        music.playing("Song")

        val started = coordinator.startMusic {
            // Another controller takes over while the music activation runs.
            coordinator.stop()
        }

        assertFalse(started)
        assertEquals(PlaybackSource.NONE, coordinator.snapshot().source)
        assertEquals(ActivePlaybackState.STOPPED, coordinator.snapshot().state)
    }

    @Test
    fun newerCommandDuringRadioStartWins() {
        val radio = FakeRadioPort()
        val coordinator = coordinator(radio)
        music.playing("Song")
        radio.onStart = {
            music.state = music.state.copy(playing = true, hasQueue = true, title = "New Song")
            coordinator.startMusic { }
        }

        coordinator.startRadio(station())

        assertEquals(PlaybackSource.LOCAL_MUSIC, coordinator.snapshot().source)
        assertEquals("New Song", coordinator.snapshot().title)
        assertEquals(1, radio.releaseCalls)
    }

    @Test
    fun rapidSwitchingKeepsTheLatestSource() {
        val created = mutableListOf<FakeRadioPort>()
        val coordinator = PlaybackCoordinator(music) {
            FakeRadioPort().also { created += it }
        }
        music.playing("Song")

        coordinator.startRadio(station("a"))
        coordinator.startMusic { }
        coordinator.startRadio(station("b"))
        coordinator.startMusic { }

        assertEquals(2, created.size)
        assertEquals(PlaybackSource.LOCAL_MUSIC, coordinator.snapshot().source)
        assertEquals(2, created.count { it.releaseCalls == 1 })
    }

    @Test
    fun carMusicPlaybackIsAdoptedByTheCoordinator() {
        val underTest = coordinator(FakeRadioPort())
        music.state = music.state.copy(hasQueue = true, playing = true, remote = true)

        underTest.adoptMusicPlayback()

        assertEquals(PlaybackSource.NAS_MUSIC, underTest.snapshot().source)
    }

    @Test
    fun adoptingCarMusicNeverOverridesRadio() {
        val underTest = coordinator(FakeRadioPort())
        music.playing("Song")
        underTest.startRadio(station())

        music.state = music.state.copy(hasQueue = true, playing = true, remote = true)
        underTest.adoptMusicPlayback()

        assertEquals(PlaybackSource.RADIO, underTest.snapshot().source)
    }

    @Test
    fun listenersAreNotifiedAndReleasedCleanly() {
        val coordinator = coordinator(FakeRadioPort())
        var changes = 0
        coordinator.addListener { changes++ }
        music.playing("Song")

        coordinator.startMusic { }
        coordinator.pause()
        coordinator.stop()
        coordinator.release()

        assertTrue(changes >= 3)
        assertEquals(0, music.listenerCount())
        assertNull(coordinator.snapshot().error)
        assertEquals(ActivePlaybackState.STOPPED, coordinator.snapshot().state)
    }
}
