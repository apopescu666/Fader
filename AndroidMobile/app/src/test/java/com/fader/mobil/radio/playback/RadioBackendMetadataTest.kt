package com.fader.mobil.radio.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RadioBackendMetadataTest {

    private val fixture = RadioBackendFixture()
    private val backend get() = fixture.backend
    private val transport get() = fixture.transport

    @Test
    fun icyTitleIsSplitIntoArtistAndTrack() {
        backend.select(fixture.station("a", name = "Jazz FM"))
        transport.emitReady()
        transport.emitMetadata("Daft Punk - One More Time")

        val snapshot = backend.snapshot()
        assertEquals("Daft Punk", snapshot.artist)
        assertEquals("One More Time", snapshot.trackTitle)
        assertEquals("Daft Punk - One More Time", snapshot.streamTitle)
        // The station identity is never replaced by track metadata.
        assertEquals("Jazz FM", snapshot.stationName)
        assertEquals("a", snapshot.stationId)
    }

    @Test
    fun titleWithoutArtistIsStillShown() {
        backend.select(fixture.station("a"))
        transport.emitReady()
        transport.emitMetadata("Just A Title")

        assertNull(backend.snapshot().artist)
        assertEquals("Just A Title", backend.snapshot().trackTitle)
    }

    @Test
    fun repeatedMetadataDoesNotSpamListeners() {
        backend.select(fixture.station("a"))
        transport.emitReady()
        var changes = 0
        backend.addListener { changes++ }

        transport.emitMetadata("Artist - Song")
        val afterFirst = changes
        transport.emitMetadata("Artist - Song")

        assertEquals(afterFirst, changes)
    }

    @Test
    fun malformedMetadataKeepsThePreviousValues() {
        backend.select(fixture.station("a"))
        transport.emitReady()
        transport.emitMetadata("Artist - Song")

        transport.emitMetadata("   ")
        transport.emitMetadata(null)
        transport.emitMetadata("null")

        assertEquals("Artist", backend.snapshot().artist)
        assertEquals("Song", backend.snapshot().trackTitle)
    }

    @Test
    fun metadataFromAnOldTokenIsIgnored() {
        backend.select(fixture.station("a"))
        val oldToken = transport.preparedToken
        transport.emitReady()

        backend.select(fixture.station("b"))
        transport.emitMetadata("Ghost - Song", token = oldToken)

        assertNull(backend.snapshot().trackTitle)
    }

    @Test
    fun metadataWhilePausedIsNotApplied() {
        backend.select(fixture.station("a"))
        transport.emitReady()
        backend.pause()
        transport.emitMetadata("Late - Title")

        assertNull(backend.snapshot().trackTitle)
    }

    @Test
    fun metadataCanArriveBeforeReady() {
        backend.select(fixture.station("a"))
        transport.emitMetadata("Early - Bird")

        assertEquals("Early", backend.snapshot().artist)
        assertEquals("Bird", backend.snapshot().trackTitle)
    }
}
