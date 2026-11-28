package com.fader.mobil.radio.aa

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.fader.mobil.radio.RadioArtworkCache
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioArtProviderTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun seed(artworkUrl: String, bytes: ByteArray) {
        val directory = RadioArtworkCache.defaultDirectory(context.cacheDir).apply { mkdirs() }
        File(directory, sha1(artworkUrl) + ".img").writeBytes(bytes)
    }

    private fun provider(): RadioArtProvider =
        Robolectric.buildContentProvider(RadioArtProvider::class.java).create().get()

    @Test
    fun cachedLogoIsServedReadOnly() {
        val url = "https://cdn.example.com/logo.png"
        val bytes = byteArrayOf(1, 2, 3, 4, 5)
        seed(url, bytes)

        val descriptor = provider().openFile(RadioArtProvider.uriFor(url), "r")
        val read = FileInputStream(descriptor.fileDescriptor).use { it.readBytes() }
        descriptor.close()

        assertTrue(bytes.contentEquals(read))
    }

    @Test
    fun missingLogoFallsBackToTheBundledCrest() {
        val descriptor = provider().openFile(
            RadioArtProvider.uriFor("https://cdn.example.com/missing.png"),
            "r",
        )
        assertTrue(descriptor.statSize > 0)
        descriptor.close()
    }

    @Test
    fun cleartextLogoUrlIsRejected() {
        assertThrows(FileNotFoundException::class.java) {
            provider().openFile(
                RadioArtProvider.uriFor("http://cdn.example.com/logo.png"),
                "r",
            )
        }
    }

    @Test
    fun traversalAndGarbageSegmentsAreRejected() {
        val provider = provider()
        assertThrows(FileNotFoundException::class.java) {
            provider.openFile(
                android.net.Uri.parse("content://${RadioArtProvider.AUTHORITY}/..%2F..%2Fsecret"),
                "r",
            )
        }
        assertThrows(FileNotFoundException::class.java) {
            provider.openFile(
                android.net.Uri.parse("content://${RadioArtProvider.AUTHORITY}/not-base64!"),
                "r",
            )
        }
    }

    @Test
    fun bundledFallbackIsServedWithoutANetworkFile() {
        val descriptor = provider().openFile(RadioArtProvider.fallbackUri(), "r")
        assertTrue(descriptor.statSize > 0)
        descriptor.close()
        assertEquals("image/png", provider().getType(RadioArtProvider.fallbackUri()))
        val perStation = RadioArtProvider.fallbackUri("station-1")
        assertEquals("image/png", provider().getType(perStation))
        provider().openFile(perStation, "r").close()
    }

    @Test
    fun providerReportsAnImageMimeType() {
        assertEquals("image/*", provider().getType(RadioArtProvider.uriFor("https://x.example/a.png")))
    }

    @Test
    fun urlOfRejectsNonHttpsUris() {
        assertEquals(
            null,
            RadioArtProvider.urlOf(RadioArtProvider.uriFor("http://cdn.example.com/logo.png")),
        )
        assertEquals(
            "https://cdn.example.com/logo.png",
            RadioArtProvider.urlOf(RadioArtProvider.uriFor("https://cdn.example.com/logo.png")),
        )
    }
}
