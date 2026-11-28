package com.fader.mobil.engine

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.Base64

/**
 * What an unauthenticated AudioSource does against a real (local) WebDAV-like
 * endpoint: the same source feeds playback, progressive streaming, resumable
 * downloads, crossfade and prefetch. No mocks, real HTTP and real cache files.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AuthSourceTest {

    private lateinit var context: Context
    private lateinit var server: HttpServer
    private var port: Int = 0
    private val body = ByteArray(256 * 1024) { (it % 251).toByte() }

    private val validAuth = "Basic " + Base64.getEncoder().encodeToString("user:pass".toByteArray())

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange: HttpExchange ->
            if (exchange.requestHeaders.getFirst("Authorization") != validAuth) {
                exchange.sendResponseHeaders(401, -1)
                exchange.close()
                return@createContext
            }
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
            exchange.close()
        }
        server.start()
        port = server.address.port
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    private fun source(path: String, headers: Map<String, String>) = AudioSource(
        url = "http://127.0.0.1:$port/$path",
        remote = true,
        headers = headers,
    )

    @Test
    fun cacheFileWithoutAuthFailsWith401() {
        val result = runCatching { AudioDecoder.cacheFile(context, source("noauth-1.mp3", emptyMap())) }
        assertTrue("download must fail without Authorization", result.isFailure)
        assertTrue(
            "expected HTTP 401, got ${result.exceptionOrNull()}",
            result.exceptionOrNull()?.message?.contains("401") == true,
        )
        assertEquals(null, AudioDecoder.cachePath(context, source("noauth-1.mp3", emptyMap())))
    }

    @Test
    fun cacheFileWithAuthDownloadsTheTrack() {
        val file = AudioDecoder.cacheFile(
            context,
            source("auth-1.mp3", mapOf("Authorization" to validAuth)),
        )
        assertNotNull(file)
        assertEquals(body.size.toLong(), file.length())
        assertNotNull(
            AudioDecoder.cachePath(context, source("auth-1.mp3", emptyMap())),
        )
    }

    @Test
    fun progressiveSourceWithoutAuthYieldsNoAudio() {
        val stream = RemoteCacheSource.create(context, source("noauth-2.mp3", emptyMap()))
        try {
            val buffer = ByteArray(16)
            assertEquals(-1, stream.readAt(0, buffer, 0, buffer.size))
        } finally {
            stream.close()
        }
    }

    @Test
    fun progressiveSourceWithAuthStreamsBytes() {
        val stream = RemoteCacheSource.create(
            context,
            source("auth-2.mp3", mapOf("Authorization" to validAuth)),
        )
        try {
            val buffer = ByteArray(64)
            val read = stream.readAt(0, buffer, 0, buffer.size)
            assertEquals(64, read)
            assertEquals(body[0], buffer[0])
        } finally {
            stream.close()
        }
    }

    @Test
    fun staleCredentialsAreRejectedByTheServer() {
        val old = "Basic " + Base64.getEncoder().encodeToString("user:old".toByteArray())
        val result = runCatching {
            AudioDecoder.cacheFile(context, source("stale-1.mp3", mapOf("Authorization" to old)))
        }
        assertTrue(result.isFailure)
        assertEquals(null, AudioDecoder.cachePath(context, source("stale-1.mp3", emptyMap())))
    }
}
