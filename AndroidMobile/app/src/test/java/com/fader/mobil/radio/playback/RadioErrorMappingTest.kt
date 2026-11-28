package com.fader.mobil.radio.playback

import android.net.Uri
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlaybackException
import com.fader.mobil.radio.RadioFailure
import java.io.IOException
import java.net.SocketTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioErrorMappingTest {

    private fun http(code: Int): HttpDataSource.InvalidResponseCodeException =
        HttpDataSource.InvalidResponseCodeException(
            code,
            "message",
            null,
            emptyMap(),
            DataSpec(Uri.parse("https://stream.example.com/live")),
            ByteArray(0),
        )

    @Test
    fun networkFailureIsTransient() {
        val mapped = RadioErrorMapping.map(
            0,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            IOException("down"),
        )
        assertEquals(RadioFailure.NETWORK, mapped.reason)
        assertFalse(mapped.fatal)
    }

    @Test
    fun socketTimeoutMapsToTimeout() {
        val mapped = RadioErrorMapping.map(0, 0, SocketTimeoutException("slow"))
        assertEquals(RadioFailure.TIMEOUT, mapped.reason)
        assertFalse(mapped.fatal)
    }

    @Test
    fun cleartextIsFatalAndInsightful() {
        val mapped = RadioErrorMapping.map(
            0,
            PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
            null,
        )
        assertEquals(RadioFailure.INSECURE, mapped.reason)
        assertTrue(mapped.fatal)
    }

    @Test
    fun malformedManifestIsAPermanentParseFailure() {
        val mapped = RadioErrorMapping.map(
            0,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            null,
        )
        assertEquals(RadioFailure.PARSE, mapped.reason)
        assertTrue(mapped.fatal)
    }

    @Test
    fun unsupportedDecodingIsPermanent() {
        val mapped = RadioErrorMapping.map(
            0,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            null,
        )
        assertEquals(RadioFailure.UNSUPPORTED, mapped.reason)
        assertTrue(mapped.fatal)
    }

    @Test
    fun rendererTypeIsPermanent() {
        val mapped = RadioErrorMapping.map(ExoPlaybackException.TYPE_RENDERER, 0, null)
        assertEquals(RadioFailure.UNSUPPORTED, mapped.reason)
        assertTrue(mapped.fatal)
    }

    @Test
    fun httpStatusDecidesRetryability() {
        val notFound = RadioErrorMapping.map(0, 0, http(404))
        assertEquals(RadioFailure.CLIENT, notFound.reason)
        assertTrue(notFound.fatal)

        val throttled = RadioErrorMapping.map(0, 0, http(429))
        assertEquals(RadioFailure.SERVER, throttled.reason)
        assertFalse(throttled.fatal)

        val serverError = RadioErrorMapping.map(0, 0, http(503))
        assertEquals(RadioFailure.SERVER, serverError.reason)
        assertFalse(serverError.fatal)

        val timeout = RadioErrorMapping.map(0, 0, http(408))
        assertEquals(RadioFailure.TIMEOUT, timeout.reason)
        assertFalse(timeout.fatal)
    }

    @Test
    fun nestedHttpStatusIsFoundInTheCauseChain() {
        val nested = IOException("wrapper", http(410))
        assertEquals(410, RadioErrorMapping.httpStatusCode(nested))
        assertNull(RadioErrorMapping.httpStatusCode(IOException("no http")))
    }

    @Test
    fun playbackExceptionOverloadUsesItsFields() {
        val error = PlaybackException(
            "boom",
            IOException("net"),
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        )
        val mapped = RadioErrorMapping.map(error)
        assertEquals(RadioFailure.NETWORK, mapped.reason)
        assertFalse(mapped.fatal)
    }
}
