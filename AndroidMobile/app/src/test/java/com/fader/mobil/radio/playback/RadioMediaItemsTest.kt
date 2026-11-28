package com.fader.mobil.radio.playback

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioMediaItemsTest {

    private fun request(hls: Boolean = false) = RadioRequest(
        stationId = "uuid-1",
        stationName = "Jazz FM",
        url = "https://stream.example.com/jazz",
        hls = hls,
    )

    @Test
    fun itemCarriesTheStationIdentityAndLiveConfiguration() {
        val item = RadioMediaItems.forRequest(request())

        assertEquals("radio:st:uuid-1", item.mediaId)
        assertEquals("Jazz FM", item.mediaMetadata.title.toString())
        assertEquals(
            "https://stream.example.com/jazz",
            item.localConfiguration?.uri.toString(),
        )
        assertNotNull("live configuration drives the LIVE badge", item.liveConfiguration)
        assertNull(item.localConfiguration?.mimeType)
    }

    @Test
    fun hlsStationsGetAnExplicitMimeType() {
        val item = RadioMediaItems.forRequest(request(hls = true))
        assertEquals(MimeTypes.APPLICATION_M3U8, item.localConfiguration?.mimeType)
    }

    @Test
    fun mediaIdIsStableForTheSameStation() {
        assertEquals(RadioMediaItems.mediaId("uuid-1"), RadioMediaItems.mediaId("uuid-1"))
        assertEquals("radio:st:uuid-2", RadioMediaItems.mediaId("uuid-2"))
    }
}
