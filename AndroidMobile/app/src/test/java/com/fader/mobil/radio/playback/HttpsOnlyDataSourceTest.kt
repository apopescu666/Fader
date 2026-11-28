package com.fader.mobil.radio.playback

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HttpsOnlyDataSourceTest {

    private class RecordingDataSource(var resolved: Uri? = null) : DataSource {
        var openedUri: Uri? = null
        var closeCount = 0

        override fun addTransferListener(transferListener: TransferListener) = Unit
        override fun open(dataSpec: DataSpec): Long {
            openedUri = dataSpec.uri
            return 123L
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = -1
        override fun getUri(): Uri? = resolved
        override fun close() {
            closeCount++
        }
    }

    private fun spec(url: String): DataSpec = DataSpec(Uri.parse(url))

    @Test
    fun secureRequestIsDelegated() {
        val inner = RecordingDataSource(resolved = Uri.parse("https://cdn.example.com/live"))
        val source = HttpsOnlyDataSource(inner)

        assertEquals(123L, source.open(spec("https://stream.example.com/live")))
        assertEquals("https://stream.example.com/live", inner.openedUri.toString())
        assertEquals("https://cdn.example.com/live", source.uri.toString())
    }

    @Test
    fun cleartextRequestIsRejectedBeforeOpening() {
        val inner = RecordingDataSource()
        val source = HttpsOnlyDataSource(inner)

        assertThrows(IOException::class.java) {
            source.open(spec("http://stream.example.com/live"))
        }
        assertNull(inner.openedUri)
    }

    @Test
    fun redirectToCleartextIsRejectedAfterOpening() {
        val inner = RecordingDataSource(resolved = Uri.parse("http://stream.example.com/live"))
        val source = HttpsOnlyDataSource(inner)

        assertThrows(IOException::class.java) {
            source.open(spec("https://stream.example.com/live"))
        }
    }

    @Test
    fun missingResolvedUriIsRejected() {
        val source = HttpsOnlyDataSource(RecordingDataSource(resolved = null))
        assertThrows(IOException::class.java) {
            source.open(spec("https://stream.example.com/live"))
        }
    }

    @Test
    fun readAndCloseAreDelegated() {
        val inner = RecordingDataSource(resolved = Uri.parse("https://cdn.example.com/live"))
        val source = HttpsOnlyDataSource(inner)

        source.open(spec("https://stream.example.com/live"))
        assertEquals(-1, source.read(ByteArray(8), 0, 8))
        source.close()
        assertEquals(1, inner.closeCount)
    }

    @Test
    fun factoryWrapsEveryDataSourceItCreates() {
        val factory = object : DataSource.Factory {
            override fun createDataSource(): DataSource =
                RecordingDataSource(resolved = Uri.parse("https://cdn.example.com/live"))
        }
        val created = HttpsOnlyDataSourceFactory(factory).createDataSource()
        assertEquals(
            "com.fader.mobil.radio.playback.HttpsOnlyDataSource",
            created.javaClass.name,
        )
    }
}
