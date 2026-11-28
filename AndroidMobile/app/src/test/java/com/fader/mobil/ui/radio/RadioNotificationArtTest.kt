package com.fader.mobil.ui.radio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.fader.mobil.radio.RadioStation
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioNotificationArtTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun station(id: String = "s1", favicon: String? = "https://cdn.example.com/s1.png") =
        RadioStation(id = id, name = "Station $id", url = "https://stream.example.com/$id", faviconUrl = favicon)

    private fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun seed(url: String) {
        val dir = File(context.cacheDir, "radio-art").apply { mkdirs() }
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.RED)
        File(dir, sha1(url) + ".img").outputStream().use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
        }
        bitmap.recycle()
    }

    @Test
    fun fallbackIsTheAmbientPlaceholderAtNotificationSize() {
        val bitmap = RadioNotificationArt.fallback(context, station())
        assertEquals(RadioNotificationArt.TARGET_PX, bitmap.width)
        assertEquals(RadioNotificationArt.TARGET_PX, bitmap.height)
        assertNotNull(bitmap)
    }

    @Test
    fun stationLogoIsOnlyUsedOnceDecoded() {
        val url = "https://cdn.example.com/notification-${System.nanoTime()}.png"
        val station = station("notification", url)
        assertNull(RadioNotificationArt.cached(station))

        seed(url)
        runBlocking { RadioImages.load(context, url, RadioNotificationArt.TARGET_PX) }
        assertNotNull(RadioNotificationArt.cached(station))
    }

    @Test
    fun noLogoStillProducesFallbackArtwork() {
        val bitmap = RadioNotificationArt.fallback(context, station("no-logo", null))
        assertNotNull(bitmap)
        assertFalse(bitmap.isRecycled)
    }
}
