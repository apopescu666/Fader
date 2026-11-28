package com.fader.mobil.radio

import com.fader.mobil.radio.testutil.RadioTestServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioStreamTesterTest {

    private lateinit var server: RadioTestServer

    @Before
    fun setUp() {
        server = RadioTestServer()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun tester() = RadioStreamTester(secureUrl = { it?.trim()?.takeIf(String::isNotBlank) })

    @Test
    fun audioStreamIsReachable() {
        server.respond("/live", "audio", contentType = "audio/mpeg")
        val result = runBlocking { tester().test(server.baseUrl + "/live") }
        assertTrue(result.detail, result.ok)
        assertTrue(result.detail.contains("audio/mpeg"))
    }

    @Test
    fun hlsManifestContentTypeIsAccepted() {
        server.respond("/hls", "#EXTM3U", contentType = "application/x-mpegURL")
        assertTrue(runBlocking { tester().test(server.baseUrl + "/hls") }.ok)
    }

    @Test
    fun htmlIsNotAnAudioStream() {
        server.respond("/page", "<html></html>", contentType = "text/html")
        val result = runBlocking { tester().test(server.baseUrl + "/page") }
        assertFalse(result.ok)
        assertTrue(result.detail.contains("Not an audio stream"))
    }

    @Test
    fun httpErrorIsReported() {
        server.respond("/missing", "nope", status = 404, contentType = "audio/mpeg")
        val result = runBlocking { tester().test(server.baseUrl + "/missing") }
        assertFalse(result.ok)
        assertTrue(result.detail.contains("404"))
    }

    @Test
    fun productionPolicyRejectsCleartextWithoutAnyRequest() {
        val result = runBlocking { RadioStreamTester().test("http://insecure.example.com/live") }
        assertFalse(result.ok)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun unreachableHostIsReportedAsFailure() {
        val result = runBlocking { tester().test("http://127.0.0.1:1/live") }
        assertFalse(result.ok)
        assertEquals(false, result.ok)
    }
}
