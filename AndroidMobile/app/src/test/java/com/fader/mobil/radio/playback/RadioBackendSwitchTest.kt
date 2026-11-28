package com.fader.mobil.radio.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RadioBackendSwitchTest {

    private val fixture = RadioBackendFixture()
    private val backend get() = fixture.backend
    private val transport get() = fixture.transport
    private val scheduler get() = fixture.scheduler

    @Test
    fun switchingStationsIgnoresTheOldReadyCallback() {
        backend.select(fixture.station("a"))
        transport.emitReady()
        val tokenA = transport.preparedToken

        backend.select(fixture.station("b"))
        val tokenB = transport.preparedToken
        assertEquals(RadioPlaybackState.CONNECTING, backend.state)

        transport.emitReady(tokenA)
        assertEquals(RadioPlaybackState.CONNECTING, backend.state)

        transport.emitReady(tokenB)
        assertEquals(RadioPlaybackState.PLAYING, backend.state)
        assertEquals("b", backend.snapshot().stationId)
    }

    @Test
    fun rapidSwitchingKeepsOnlyTheLatestSelection() {
        backend.select(fixture.station("a"))
        val tokenA = transport.preparedToken
        backend.select(fixture.station("b"))
        val tokenB = transport.preparedToken
        backend.select(fixture.station("c"))
        val tokenC = transport.preparedToken

        assertEquals(3, transport.prepared.size)
        assertEquals(listOf("a", "b", "c"), transport.prepared.map { it.first.stationId })

        transport.emitReady(tokenA)
        transport.emitReady(tokenB)
        assertEquals(RadioPlaybackState.CONNECTING, backend.state)

        transport.emitReady(tokenC)
        assertEquals(RadioPlaybackState.PLAYING, backend.state)
        assertEquals("c", backend.snapshot().stationId)
    }

    @Test
    fun staleMetadataFromThePreviousStationIsDropped() {
        backend.select(fixture.station("a"))
        val tokenA = transport.preparedToken
        transport.emitReady()
        transport.emitMetadata("Old Artist - Old Song", tokenA)
        assertEquals("Old Song", backend.snapshot().trackTitle)

        backend.select(fixture.station("b"))
        assertNull(backend.snapshot().trackTitle)
        assertNull(backend.snapshot().artist)

        transport.emitMetadata("Stale Artist - Stale Song", tokenA)
        assertNull(backend.snapshot().trackTitle)

        val tokenB = transport.preparedToken
        transport.emitReady()
        transport.emitMetadata("New Artist - New Song", tokenB)
        assertEquals("New Artist", backend.snapshot().artist)
        assertEquals("New Song", backend.snapshot().trackTitle)
        assertEquals("b", backend.snapshot().stationId)
    }

    @Test
    fun switchingDuringBufferingRestartsFromTheNewStation() {
        backend.select(fixture.station("a"))
        transport.emitBuffering(true)
        val tokenA = transport.preparedToken

        backend.select(fixture.station("b"))
        transport.emitBuffering(false, tokenA)
        transport.emitReady(tokenA)
        assertEquals(RadioPlaybackState.CONNECTING, backend.state)

        transport.emitReady()
        assertEquals("b", backend.snapshot().stationId)
    }

    @Test
    fun switchingDuringReconnectCancelsThePendingRetry() {
        backend.select(fixture.station("a"))
        transport.emitError() // transient -> RECONNECTING, retry in 1000 ms
        assertEquals(RadioPlaybackState.RECONNECTING, backend.state)

        backend.select(fixture.station("b"))
        assertEquals(RadioPlaybackState.CONNECTING, backend.state)
        assertEquals(2, transport.prepared.size)

        // Past the old backoff, but before B's connect watchdog.
        scheduler.advanceBy(5_000)
        assertEquals(2, transport.prepared.size)
        assertEquals("b", transport.prepared.last().first.stationId)
    }

    @Test
    fun reselectingTheSameStationStartsAFreshAttempt() {
        val station = fixture.station("a")
        backend.select(station)
        transport.emitReady()
        val firstToken = transport.preparedToken

        backend.select(station)
        assertEquals(RadioPlaybackState.CONNECTING, backend.state)
        assertEquals(2, transport.prepared.size)

        transport.emitReady(firstToken)
        assertEquals(RadioPlaybackState.CONNECTING, backend.state)

        transport.emitReady()
        assertEquals(RadioPlaybackState.PLAYING, backend.state)
    }
}
