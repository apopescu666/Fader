package com.fader.mobil.radio.playback

import com.fader.mobil.radio.RadioFailure
import org.junit.Assert.assertEquals
import org.junit.Test

class RadioBackendRetryTest {

    private val fixture = RadioBackendFixture()
    private val backend get() = fixture.backend
    private val transport get() = fixture.transport
    private val scheduler get() = fixture.scheduler

    @Test
    fun transientErrorSchedulesAFirstRetryAfterOneSecond() {
        backend.select(fixture.station("a"))
        transport.emitError()

        assertEquals(RadioPlaybackState.RECONNECTING, backend.state)
        assertEquals(1, backend.snapshot().attempt)
        assertEquals(RadioFailure.NETWORK, backend.snapshot().error)
        assertEquals(1, scheduler.pending)

        scheduler.advanceBy(1_000)
        assertEquals(RadioPlaybackState.CONNECTING, backend.state)
        assertEquals(2, transport.prepared.size)
    }

    @Test
    fun retriesAreBoundedAndStopInError() {
        backend.select(fixture.station("a"))

        transport.emitError() // attempt 1 -> retry in 1000 ms
        scheduler.advanceBy(1_000)
        transport.emitError() // attempt 2 -> retry in 2000 ms
        scheduler.advanceBy(2_000)
        transport.emitError() // attempt 3 -> retry in 4000 ms
        scheduler.advanceBy(4_000)
        transport.emitError() // budget exhausted

        assertEquals(RadioPlaybackState.ERROR, backend.state)
        assertEquals(3, backend.snapshot().attempt)
        assertEquals(4, transport.prepared.size)
        assertEquals(0, scheduler.pending)

        scheduler.advanceBy(60_000)
        assertEquals(4, transport.prepared.size)
        assertEquals(RadioPlaybackState.ERROR, backend.state)
    }

    @Test
    fun fatalErrorIsNotRetried() {
        backend.select(fixture.station("a"))
        transport.emitError(fatal = true, reason = RadioFailure.CLIENT)

        assertEquals(RadioPlaybackState.ERROR, backend.state)
        assertEquals(0, scheduler.pending)
        assertEquals(1, transport.prepared.size)
    }

    @Test
    fun connectWatchdogUnsticksASilentConnection() {
        backend.select(fixture.station("a"))
        assertEquals(RadioPlaybackState.CONNECTING, backend.state)

        scheduler.advanceBy(20_000)
        assertEquals(RadioPlaybackState.RECONNECTING, backend.state)
        assertEquals(RadioFailure.TIMEOUT, backend.snapshot().error)

        scheduler.advanceBy(1_000)
        assertEquals(RadioPlaybackState.CONNECTING, backend.state)
        assertEquals(2, transport.prepared.size)
    }

    @Test
    fun pauseCancelsAPendingReconnect() {
        backend.select(fixture.station("a"))
        transport.emitError()
        assertEquals(RadioPlaybackState.RECONNECTING, backend.state)

        backend.pause()
        assertEquals(RadioPlaybackState.PAUSED, backend.state)
        assertEquals(0, scheduler.pending)

        scheduler.advanceBy(30_000)
        assertEquals(1, transport.prepared.size)
        assertEquals(RadioPlaybackState.PAUSED, backend.state)
    }

    @Test
    fun stopCancelsAPendingReconnect() {
        backend.select(fixture.station("a"))
        transport.emitError()
        backend.stop()

        assertEquals(RadioPlaybackState.STOPPED, backend.state)
        assertEquals(0, scheduler.pending)
        scheduler.advanceBy(30_000)
        assertEquals(1, transport.prepared.size)
    }

    @Test
    fun stablePlaybackResetsTheAttemptCounter() {
        backend.select(fixture.station("a"))
        transport.emitReady()

        scheduler.advanceBy(31_000)
        transport.emitError()
        assertEquals(1, backend.snapshot().attempt)

        scheduler.advanceBy(1_000)
        assertEquals(RadioPlaybackState.CONNECTING, backend.state)
        // The previous run was stable long enough, so the retry budget is fresh.
        assertEquals(0, backend.snapshot().attempt)
    }

    @Test
    fun streamEndedIsTreatedAsADisconnect() {
        backend.select(fixture.station("a"))
        transport.emitReady()
        transport.emitEnded()

        assertEquals(RadioPlaybackState.RECONNECTING, backend.state)
        assertEquals(1, scheduler.pending)
    }
}
