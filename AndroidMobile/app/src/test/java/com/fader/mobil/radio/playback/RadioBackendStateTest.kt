package com.fader.mobil.radio.playback

import com.fader.mobil.radio.RadioFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioBackendStateTest {

    private val fixture = RadioBackendFixture()
    private val backend get() = fixture.backend
    private val transport get() = fixture.transport
    private val scheduler get() = fixture.scheduler

    @Test
    fun idleBackendHasNoStationAndNoError() {
        val snapshot = backend.snapshot()
        assertEquals(RadioPlaybackState.IDLE, snapshot.state)
        assertNull(snapshot.stationId)
        assertFalse(snapshot.isPlaying)
        assertTrue(snapshot.isLive)
        assertFalse(snapshot.canSeek)
    }

    @Test
    fun selectingAStationConnectsWithAFreshToken() {
        val station = fixture.station("a")
        assertTrue(backend.select(station))

        assertEquals(RadioPlaybackState.CONNECTING, backend.state)
        assertEquals(1, transport.prepared.size)
        assertEquals(station.id, transport.prepared.single().first.stationId)
        assertEquals(station.url, transport.prepared.single().first.url)
        assertEquals(1, scheduler.pending)
        assertTrue(backend.snapshot().isBuffering)
    }

    @Test
    fun readyMovesToPlayingAndCancelsTheConnectWatchdog() {
        backend.select(fixture.station("a"))
        transport.emitReady()

        assertEquals(RadioPlaybackState.PLAYING, backend.state)
        assertEquals(0, scheduler.pending)
        assertTrue(backend.snapshot().isPlaying)
        assertFalse(backend.snapshot().isBuffering)
        assertNull(backend.snapshot().error)
    }

    @Test
    fun bufferingDuringPlaybackIsVisibleAndRecovers() {
        backend.select(fixture.station("a"))
        transport.emitReady()

        transport.emitBuffering(true)
        assertEquals(RadioPlaybackState.BUFFERING, backend.state)
        assertTrue(backend.snapshot().isBuffering)

        transport.emitBuffering(false)
        assertEquals(RadioPlaybackState.PLAYING, backend.state)
    }

    @Test
    fun pauseAndResumeStayOnTheLiveEdge() {
        backend.select(fixture.station("a"))
        transport.emitReady()

        backend.pause()
        assertEquals(RadioPlaybackState.PAUSED, backend.state)
        assertEquals(1, transport.pauseCalls)

        backend.play()
        assertEquals(RadioPlaybackState.PLAYING, backend.state)
        assertEquals(1, transport.seekLiveCalls)
        assertEquals(1, transport.playCalls)
    }

    @Test
    fun pauseWhileConnectingCancelsThePendingConnection() {
        backend.select(fixture.station("a"))
        val token = transport.preparedToken

        backend.pause()
        assertEquals(RadioPlaybackState.PAUSED, backend.state)
        assertEquals(0, scheduler.pending)
        assertTrue(transport.stopCalls >= 1)

        // A late "ready" from the cancelled attempt must not start playback.
        transport.emitReady(token)
        assertEquals(RadioPlaybackState.PAUSED, backend.state)

        backend.play()
        assertEquals(RadioPlaybackState.CONNECTING, backend.state)
        assertEquals(2, transport.prepared.size)
    }

    @Test
    fun stopWhileConnectingIsImmediateAndIgnoresLateCallbacks() {
        backend.select(fixture.station("a"))
        val token = transport.preparedToken

        backend.stop()
        assertEquals(RadioPlaybackState.STOPPED, backend.state)
        assertEquals(0, scheduler.pending)

        transport.emitReady(token)
        transport.emitMetadata("Late - Title", token)
        assertEquals(RadioPlaybackState.STOPPED, backend.state)
        assertNull(backend.snapshot().trackTitle)
    }

    @Test
    fun unsafeStreamIsRejectedWithoutTouchingTheTransport() {
        val insecure = fixture.station("x", url = "http://stream.example.com/x")
        assertFalse(backend.select(insecure))

        assertEquals(RadioPlaybackState.ERROR, backend.state)
        assertEquals(RadioFailure.INSECURE, backend.snapshot().error)
        assertTrue(transport.prepared.isEmpty())

        backend.play()
        assertEquals(RadioPlaybackState.ERROR, backend.state)
        assertTrue(transport.prepared.isEmpty())
    }

    @Test
    fun releaseIsTerminalAndCommandsAreIgnored() {
        backend.select(fixture.station("a"))
        backend.release()

        assertEquals(RadioPlaybackState.RELEASED, backend.state)
        assertEquals(1, transport.releaseCalls)
        assertEquals(0, scheduler.pending)

        assertFalse(backend.select(fixture.station("b")))
        backend.play()
        backend.pause()
        backend.stop()
        backend.release()

        assertEquals(RadioPlaybackState.RELEASED, backend.state)
        assertEquals(1, transport.releaseCalls)
        assertEquals(1, transport.prepared.size)
        assertEquals(RadioPlaybackState.RELEASED, backend.snapshot().state)
    }

    @Test
    fun callbacksAfterReleaseAreIgnored() {
        backend.select(fixture.station("a"))
        val token = transport.preparedToken
        backend.release()

        transport.emitReady(token)
        transport.emitError(token)
        transport.emitMetadata("Ghost - Song", token)
        transport.emitEnded(token)

        assertEquals(RadioPlaybackState.RELEASED, backend.state)
        assertNull(backend.snapshot().trackTitle)
        assertEquals(1, transport.releaseCalls)
    }

    @Test
    fun prepareFailureEndsInErrorWithoutRetry() {
        transport.throwOnPrepare = true
        backend.select(fixture.station("a"))

        assertEquals(RadioPlaybackState.ERROR, backend.state)
        assertEquals(0, scheduler.pending)
        assertNotNull(backend.snapshot().error)
    }

    @Test
    fun snapshotExposesStationDisplayFields() {
        val station = fixture.station("a", codec = "AAC", bitrate = 192, hls = true)
        backend.select(station)
        val snapshot = backend.snapshot()

        assertEquals(station.id, snapshot.stationId)
        assertEquals(station.name, snapshot.stationName)
        assertEquals(station.faviconUrl, snapshot.stationLogoUrl)
        assertEquals("AAC", snapshot.codec)
        assertEquals(192, snapshot.bitrateKbps)
        assertEquals("Romania", snapshot.countryName)
        assertEquals("jazz, smooth", snapshot.genre)
        assertTrue(snapshot.isHls)
        assertTrue(snapshot.isLive)
        assertEquals(0L, snapshot.bufferedMs)
    }

    @Test
    fun listenersAreNotifiedOnEveryStateChange() {
        var changes = 0
        backend.addListener { changes++ }

        backend.select(fixture.station("a"))
        transport.emitReady()
        backend.pause()
        backend.stop()

        assertTrue(changes >= 4)
    }

    @Test
    fun bufferedPositionComesFromTheTransportWhileActive() {
        backend.select(fixture.station("a"))
        transport.buffered = 6_000L
        assertEquals(6_000L, backend.snapshot().bufferedMs)

        backend.stop()
        assertEquals(0L, backend.snapshot().bufferedMs)
    }
}
