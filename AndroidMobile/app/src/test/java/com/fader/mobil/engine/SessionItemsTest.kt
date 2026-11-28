package com.fader.mobil.engine

import androidx.test.core.app.ApplicationProvider
import com.fader.mobil.core.SessionItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SessionItemsTest {

    @Test
    fun folderContainerForRemoteKeepsTheFolder() {
        assertEquals(
            "folder|1|https://nas.local/music/Rock/|Rock",
            SessionItems.folderContainerFor("https://nas.local/music/Rock/01%20Song.mp3"),
        )
    }

    @Test
    fun folderContainerForLocalUsesTheLocalScheme() {
        assertEquals(
            "folder|0|/local/Internal/Music/Jazz/|Jazz",
            SessionItems.folderContainerFor("/local/Internal/Music/Jazz/track.mp3"),
        )
    }

    @Test
    fun noParentMeansNoContainer() {
        assertNull(SessionItems.folderContainerFor("track.mp3"))
    }

    @Test
    fun folderNameIsUrlDecoded() {
        assertEquals(
            "folder|1|https://nas.local/My%20Music/|My Music",
            SessionItems.folderContainerFor("https://nas.local/My%20Music/a.mp3"),
        )
    }

    @Test
    fun itemCarriesUrlTitleAndContainer() {
        val item = SessionItems.item(
            url = "https://nas.local/My%20Music/a.mp3",
            title = null,
            artist = null,
            album = null,
            artworkUri = null,
            container = "folder|1|https://nas.local/My%20Music/|My Music",
        )
        assertEquals("https://nas.local/My%20Music/a.mp3", SessionItems.urlOf(item))
        assertEquals(
            "folder|1|https://nas.local/My%20Music/|My Music",
            SessionItems.containerOf(item),
        )
        assertEquals("a.mp3", item.mediaMetadata.title.toString())
    }

    @Test
    fun foreignItemsAreRejected() {
        val item = androidx.media3.common.MediaItem.Builder().setMediaId("local").build()
        assertNull(SessionItems.urlOf(item))
        assertNull(SessionItems.containerOf(item))
    }

    private val unused = ApplicationProvider.getApplicationContext<android.content.Context>()
}
