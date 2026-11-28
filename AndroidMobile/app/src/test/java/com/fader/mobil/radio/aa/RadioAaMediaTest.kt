package com.fader.mobil.radio.aa

import androidx.test.core.app.ApplicationProvider
import com.fader.mobil.radio.RadioStation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioAaMediaTest {

    private fun station(withLogo: Boolean = true) = RadioStation(
        id = "uuid-1",
        name = "Jazz FM",
        url = "https://stream.example.com/jazz",
        faviconUrl = if (withLogo) "https://cdn.example.com/jazz.png" else null,
        countryName = "Romania",
        tags = listOf("jazz"),
        codec = "AAC",
        bitrateKbps = 128,
    )

    @org.junit.Before
    fun clearContainers() {
        RadioAaMedia.clearContainerCache()
    }

    @Test
    fun stationItemCarriesStableIdMetadataAndArtwork() {
        val item = RadioAaMedia.item(station(), RadioContainer.Favorites)

        assertEquals("radio:st:uuid-1", item.mediaId)
        assertEquals("Jazz FM", item.mediaMetadata.title.toString())
        assertTrue(item.mediaMetadata.artist.toString().contains("Romania"))
        assertTrue(item.mediaMetadata.artist.toString().contains("AAC"))
        assertTrue(item.mediaMetadata.isPlayable == true)
        assertTrue(item.mediaMetadata.isBrowsable == false)
        assertEquals(RadioContainer.Favorites, RadioAaMedia.containerOf(item))
        assertEquals(
            RadioArtProvider.AUTHORITY,
            item.mediaMetadata.artworkUri?.authority,
        )
        assertNotNull(item.mediaMetadata.artworkUri)
    }

    @Test
    fun missingLogoUsesTheBundledFallbackArtwork() {
        val item = RadioAaMedia.item(station(withLogo = false), RadioContainer.Popular)
        assertEquals(
            RadioArtProvider.fallbackUri("uuid-1").toString(),
            item.mediaMetadata.artworkUri.toString(),
        )
    }

    @Test
    fun currentMetadataPrefersTheLiveTrackAndKeepsTheStation() {
        val metadata = RadioAaMedia.currentMetadata(station(), "Song title", "Artist")
        assertEquals("Song title", metadata.title.toString())
        assertEquals("Artist", metadata.artist.toString())
        assertEquals("Jazz FM", metadata.albumTitle.toString())
        assertNotNull(metadata.artworkUri)

        val fallback = RadioAaMedia.currentMetadata(station(), null, null)
        assertEquals("Jazz FM", fallback.title.toString())
        assertTrue(fallback.artist.toString().contains("Romania"))
    }

    @Test
    fun containerIsRememberedWhenTheHostDropsExtras() {
        val station = station()
        RadioAaMedia.item(station, RadioContainer.Favorites)
        val stripped = androidx.media3.common.MediaItem.Builder()
            .setMediaId(RadioAaIds.station(station.id))
            .build()
        assertEquals(RadioContainer.Favorites, RadioAaMedia.containerOf(stripped))
    }

    @Test
    fun containerExtraSurvivesTheItem() {
        val item = RadioAaMedia.item(station(), RadioContainer.Country("RO", "Romania"))
        assertEquals(RadioContainer.Country("RO", "Romania"), RadioAaMedia.containerOf(item))
        val plain = station().copy(id = "no-container")
        assertNull(RadioAaMedia.containerOf(RadioAaMedia.item(plain, null)))
    }
}
