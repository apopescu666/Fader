package com.fader.mobil.ui.radio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Artwork decoding is tested against pre-seeded cache files, so the test does
 * not need the network; the download itself is covered by RadioArtworkCacheTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioImagesTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun seed(url: String, width: Int, height: Int, color: Int) {
        val dir = File(context.cacheDir, "radio-art").apply { mkdirs() }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        File(dir, sha1(url) + ".img").outputStream().use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
        }
        bitmap.recycle()
    }

    private fun seedBytes(url: String, bytes: ByteArray) {
        val dir = File(context.cacheDir, "radio-art").apply { mkdirs() }
        File(dir, sha1(url) + ".img").writeBytes(bytes)
    }

    @Test
    fun largeLogoIsDownsampledAndKeepsItsProportions() {
        val url = "https://cdn.example.com/downsample-${System.nanoTime()}.png"
        seed(url, 400, 200, Color.RED)

        val bitmap = runBlocking { RadioImages.load(context, url, 64) }
        assertNotNull(bitmap)
        assertTrue(maxOf(bitmap!!.width, bitmap.height) <= 128)
        assertEquals(2.0, bitmap.width.toDouble() / bitmap.height, 0.05)
    }

    @Test
    fun dominantColorFollowsTheArtwork() {
        val url = "https://cdn.example.com/red-${System.nanoTime()}.png"
        seed(url, 64, 64, Color.RED)
        val bitmap = runBlocking { RadioImages.load(context, url, 128) }!!
        val color = runBlocking { RadioImages.dominantColor(url, bitmap) }
        assertTrue("expected a red-dominant colour", color.red > 0.7f)
    }

    @Test
    fun malformedImageIsRejectedWithoutCrashing() {
        val url = "https://cdn.example.com/broken-${System.nanoTime()}.png"
        seedBytes(url, "not really a png".toByteArray())
        assertNull(runBlocking { RadioImages.load(context, url, 64) })
    }

    @Test
    fun absurdDimensionsAreRejected() {
        val url = "https://cdn.example.com/huge-${System.nanoTime()}.png"
        seed(url, 5000, 1, Color.GREEN)
        assertNull(runBlocking { RadioImages.load(context, url, 64) })
    }

    @Test
    fun differentStationsDoNotShareArtwork() {
        val redUrl = "https://cdn.example.com/a-${System.nanoTime()}.png"
        val blueUrl = "https://cdn.example.com/b-${System.nanoTime()}.png"
        seed(redUrl, 48, 48, Color.RED)
        seed(blueUrl, 48, 48, Color.BLUE)

        val red = runBlocking { RadioImages.load(context, redUrl, 96) }!!
        val blue = runBlocking { RadioImages.load(context, blueUrl, 96) }!!

        assertTrue(runBlocking { RadioImages.dominantColor(redUrl, red) }.red > 0.7f)
        assertTrue(runBlocking { RadioImages.dominantColor(blueUrl, blue) }.blue > 0.7f)
    }

    @Test
    fun secondLoadComesFromMemoryCache() {
        val url = "https://cdn.example.com/cached-${System.nanoTime()}.png"
        seed(url, 32, 32, Color.RED)
        val first = runBlocking { RadioImages.load(context, url, 64) }!!
        File(File(context.cacheDir, "radio-art"), sha1(url) + ".img").delete()
        val second = runBlocking { RadioImages.load(context, url, 64) }
        assertNotNull(second)
        assertEquals(first, second)
    }
}
