package com.fader.mobil.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioUrlPolicyTest {

    @Test
    fun acceptsHttpsStreamOnDefaultAndCustomPorts() {
        assertTrue(RadioUrlPolicy.isSecure("https://stream.example.com/live.mp3"))
        assertTrue(RadioUrlPolicy.isSecure("https://stream.example.com:8443/live"))
        assertTrue(RadioUrlPolicy.isSecure("  https://stream.example.com/live  "))
    }

    @Test
    fun rejectsCleartext() {
        assertFalse(RadioUrlPolicy.isSecure("http://stream.example.com/live"))
        assertFalse(RadioUrlPolicy.isSecure("HTTP://stream.example.com/live"))
        assertNull(RadioUrlPolicy.secure("http://stream.example.com/live"))
    }

    @Test
    fun rejectsCredentialsInUrl() {
        assertFalse(RadioUrlPolicy.isSecure("https://user:secret@stream.example.com/live"))
    }

    @Test
    fun rejectsUnsafeSchemes() {
        listOf(
            "file:///etc/passwd",
            "javascript:alert(1)",
            "data:audio/mpeg;base64,AAAA",
            "ftp://example.com/live",
            "content://com.fader.mobil.covers/x",
            "rtsp://example.com/live",
        ).forEach { assertFalse(it, RadioUrlPolicy.isSecure(it)) }
    }

    @Test
    fun rejectsGarbageAndOverlongUrls() {
        assertFalse(RadioUrlPolicy.isSecure(null))
        assertFalse(RadioUrlPolicy.isSecure(""))
        assertFalse(RadioUrlPolicy.isSecure("   "))
        assertFalse(RadioUrlPolicy.isSecure("https://"))
        assertFalse(RadioUrlPolicy.isSecure("https://exa mple.com/live"))
        assertFalse(RadioUrlPolicy.isSecure("https://example.com/" + "a".repeat(2100)))
    }

    @Test
    fun detectsHttpsToHttpDowngrade() {
        assertTrue(
            RadioUrlPolicy.isDowngrade(
                "https://stream.example.com/live",
                "http://stream.example.com/live",
            ),
        )
        assertFalse(
            RadioUrlPolicy.isDowngrade(
                "https://stream.example.com/live",
                "https://cdn.example.com/live",
            ),
        )
        assertFalse(
            RadioUrlPolicy.isDowngrade("http://a.example.com", "http://b.example.com"),
        )
    }

    @Test
    fun safeHostNeverExposesPathOrQuery() {
        assertEquals(
            "stream.example.com",
            RadioUrlPolicy.safeHost("https://stream.example.com:8443/live?token=secret"),
        )
        assertNull(RadioUrlPolicy.safeHost("not a url"))
    }
}
