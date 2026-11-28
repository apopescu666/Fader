package com.fader.mobil.radio.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioDiagnosticsTest {

    @Test
    fun endpointDropsPathAndQueryTokens() {
        assertEquals(
            "https://stream.example.com",
            RadioDiagnostics.endpoint("https://stream.example.com/live/secret?token=abc&user=1"),
        )
        assertEquals("<none>", RadioDiagnostics.endpoint(null))
        assertEquals("<invalid>", RadioDiagnostics.endpoint("not a url"))
    }

    @Test
    fun scrubRemovesSensitiveUrlPartsFromMessages() {
        val scrubbed = RadioDiagnostics.scrub(
            "failed to open https://cdn.example.com/hls/index.m3u8?Policy=secret&Signature=x",
        )
        assertFalse(scrubbed.contains("secret"))
        assertFalse(scrubbed.contains("Signature"))
        assertTrue(scrubbed.contains("https://cdn.example.com"))
    }

    @Test
    fun exceptionChainIsDescribedWithoutLeakingTheQuery() {
        val error = IllegalStateException(
            "HTTP 403 for https://stream.example.com/live?token=abc",
            RuntimeException("cause"),
        )
        val description = RadioDiagnostics.describe(error)
        assertTrue(description.contains("IllegalStateException"))
        assertTrue(description.contains("RuntimeException"))
        assertFalse(description.contains("token=abc"))
    }
}
