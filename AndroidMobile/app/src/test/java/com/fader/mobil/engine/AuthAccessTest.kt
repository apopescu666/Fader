package com.fader.mobil.engine

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.fader.mobil.core.EngineBackend
import com.fader.mobil.core.NasTestSupport
import com.fader.mobil.core.PlayTrack
import com.fader.mobil.testutil.AuthServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The centralized auth resolution: current NAS credentials reach every remote
 * access of the configured endpoint (playback, streaming, resume, prefetch,
 * duration), and never reach another endpoint.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AuthAccessTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        NasTestSupport.disconnect()
    }

    @After
    fun tearDown() {
        NasTestSupport.disconnect()
    }

    private fun source(url: String, headers: Map<String, String> = emptyMap()) =
        AudioSource(url = url, remote = true, headers = headers)

    private fun sha1(url: String): String = MessageDigest.getInstance("SHA-1")
        .digest(url.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun cacheDir(): File = File(context.cacheDir, "engine-cache").apply { mkdirs() }

    private fun partFile(url: String) = File(cacheDir(), sha1(url) + ".part")

    private fun awaitCached(url: String, millis: Long = 5_000): File? {
        val deadline = System.currentTimeMillis() + millis
        while (System.currentTimeMillis() < deadline) {
            AudioDecoder.cachePath(context, source(url))?.let { return it }
            Thread.sleep(20)
        }
        return null
    }

    @Test
    fun sourceWithoutAuthBeforeConnectWorksAfterConnect() {
        val server = AuthServer().start()
        try {
            val url = server.url("t1.mp3")
            val track = source(url)
            assertTrue(
                "unauthenticated access must be rejected before connect",
                runCatching { AudioDecoder.cacheFile(context, track) }.isFailure,
            )
            NasTestSupport.connect(server.root)
            val file = AudioDecoder.cacheFile(context, track)
            assertEquals(server.body.size.toLong(), file.length())
            assertEquals(server.auth, server.lastAuthorization())
        } finally {
            server.stop()
        }
    }

    @Test
    fun obsoleteCredentialsAreReplacedByTheCurrentOnes() {
        val server = AuthServer().start()
        try {
            val old = "Basic " + java.util.Base64.getEncoder()
                .encodeToString("user:old".toByteArray())
            val track = source(server.url("t2.mp3"), mapOf("Authorization" to old))
            NasTestSupport.connect(server.root)
            val file = AudioDecoder.cacheFile(context, track)
            assertEquals(server.body.size.toLong(), file.length())
            assertEquals(server.auth, server.lastAuthorization())
        } finally {
            server.stop()
        }
    }

    @Test
    fun prefetchWithAnOldSourceWorksAfterConnect() {
        val server = AuthServer().start()
        try {
            val track = source(server.url("t3.mp3"))
            NasTestSupport.connect(server.root)
            AudioDecoder.prefetch(context, track)
            val file = awaitCached(track.url)
            assertNotNull("prefetch must complete with current credentials", file)
            assertEquals(server.body.size.toLong(), file!!.length())
            assertTrue(server.requests.any { it["Authorization"] == server.auth })
        } finally {
            server.stop()
        }
    }

    @Test
    fun progressiveStreamingWithAPreConnectSource() {
        val server = AuthServer().start()
        try {
            val track = source(server.url("t4.mp3"))
            NasTestSupport.connect(server.root)
            val stream = RemoteCacheSource.create(context, track)
            try {
                val buffer = ByteArray(256)
                assertEquals(256, stream.readAt(0, buffer, 0, buffer.size))
                assertEquals(server.body[0], buffer[0])
            } finally {
                stream.close()
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun resumableDownloadKeepsAuthAndRangeHeaders() {
        val server = AuthServer().start()
        try {
            val url = server.url("t5.mp3")
            partFile(url).writeBytes(server.body.copyOfRange(0, 1024))
            NasTestSupport.connect(server.root)
            val stream = RemoteCacheSource.create(context, source(url))
            try {
                val head = ByteArray(1024)
                assertEquals(1024, stream.readAt(0, head, 0, head.size))
                assertEquals(server.body[0], head[0])
                val tail = ByteArray(128)
                assertEquals(128, stream.readAt(1024, tail, 0, tail.size))
                assertEquals(server.body[1024], tail[0])
            } finally {
                stream.close()
            }
            val ranged = server.requests.first { it["Range"] != null }
            assertEquals(server.auth, ranged["Authorization"])
            assertTrue(ranged["Range"]!!.startsWith("bytes=1024-"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun durationReaderUsesTheCurrentAuth() {
        val server = AuthServer().start()
        try {
            val track = source(server.url("t6.mp3"))
            NasTestSupport.connect(server.root)
            DurationReader.ensureBlocking(track, null)
            assertTrue(server.awaitFirstRequest(3))
            assertEquals(server.auth, server.lastAuthorization())
        } finally {
            server.stop()
        }
    }

    @Test
    fun concurrentDownloadsAllUseTheCurrentAuth() {
        val server = AuthServer().start()
        try {
            NasTestSupport.connect(server.root)
            val pool = Executors.newFixedThreadPool(4)
            try {
                val futures = (1..4).map { index ->
                    pool.submit<File> {
                        AudioDecoder.cacheFile(context, source(server.url("t7-$index.mp3")))
                    }
                }
                futures.forEach {
                    assertEquals(server.body.size.toLong(), it.get(10, TimeUnit.SECONDS).length())
                }
            } finally {
                pool.shutdown()
            }
            assertEquals(4, server.requests.count { it["Authorization"] == server.auth })
        } finally {
            server.stop()
        }
    }

    @Test
    fun disconnectAndReconnect() {
        val server = AuthServer().start()
        try {
            NasTestSupport.connect(server.root)
            AudioDecoder.cacheFile(context, source(server.url("t8-a.mp3")))
            NasTestSupport.disconnect()
            assertTrue(
                runCatching {
                    AudioDecoder.cacheFile(context, source(server.url("t8-b.mp3")))
                }.isFailure,
            )
            NasTestSupport.connect(server.root)
            val file = AudioDecoder.cacheFile(context, source(server.url("t8-b.mp3")))
            assertEquals(server.body.size.toLong(), file.length())
        } finally {
            server.stop()
        }
    }

    @Test
    fun cachedFileIsPlayableWithoutNasAndNeedsNoRequest() {
        val server = AuthServer().start()
        try {
            NasTestSupport.connect(server.root)
            val track = source(server.url("t9.mp3"))
            AudioDecoder.cacheFile(context, track)
            val requests = server.requests.size
            NasTestSupport.disconnect()
            val file = AudioDecoder.cacheFile(context, track)
            assertTrue(file.isFile)
            assertEquals(requests, server.requests.size)
            assertNotNull(AudioDecoder.cachePath(context, track))
        } finally {
            server.stop()
        }
    }

    @Test
    fun wrongCredentialsFailWithoutCrash() {
        val server = AuthServer().start()
        try {
            NasTestSupport.connect(server.root, "user", "wrong")
            val result = runCatching {
                AudioDecoder.cacheFile(context, source(server.url("t10.mp3")))
            }
            assertTrue(result.isFailure)
        } finally {
            server.stop()
        }
    }

    @Test
    fun unrelatedEndpointNeverGetsNasCredentials() {
        val nas = AuthServer().start()
        val other = AuthServer(requireAuth = false).start()
        try {
            NasTestSupport.connect(nas.root)
            val file = AudioDecoder.cacheFile(context, source(other.url("t11.mp3")))
            assertEquals(other.body.size.toLong(), file.length())
            assertNull(other.lastAuthorization())
            assertTrue(nas.requests.isEmpty())
        } finally {
            other.stop()
            nas.stop()
        }
    }

    @Test
    fun redirectsDoNotLeakCredentials() {
        val other = AuthServer(requireAuth = false).start()
        val nas = AuthServer(redirectTo = other.url("final.mp3")).start()
        try {
            NasTestSupport.connect(nas.root)
            val file = AudioDecoder.cacheFile(context, source(nas.url("start.mp3")))
            assertEquals(other.body.size.toLong(), file.length())
            assertEquals(nas.auth, nas.lastAuthorization())
            assertNull(other.lastAuthorization())
        } finally {
            nas.stop()
            other.stop()
        }
    }

    @Test
    fun newNasConfigurationDoesNotReachTheOldEndpoint() {
        val old = AuthServer().start()
        val new = AuthServer(user = "user2", pass = "pass2").start()
        try {
            NasTestSupport.connect(old.root)
            val oldAuth = NasTestSupport.auth()
            assertNotNull(oldAuth)
            val track = source(old.url("t13.mp3"), mapOf("Authorization" to oldAuth!!))
            NasTestSupport.connect(new.root, "user2", "pass2")
            val file = AudioDecoder.cacheFile(context, track)
            assertEquals(old.body.size.toLong(), file.length())
            assertEquals(oldAuth, old.lastAuthorization())
            assertNotEquals(new.auth, old.lastAuthorization())
            assertTrue(new.requests.isEmpty())
        } finally {
            new.stop()
            old.stop()
        }
    }

    @Test
    fun explicitNonNasAuthIsPreserved() {
        val nas = AuthServer().start()
        val other = AuthServer(requireAuth = false).start()
        try {
            NasTestSupport.connect(nas.root)
            val track = source(other.url("t14.mp3"), mapOf("Authorization" to "Bearer xyz"))
            val file = AudioDecoder.cacheFile(context, track)
            assertEquals(other.body.size.toLong(), file.length())
            assertEquals("Bearer xyz", other.lastAuthorization())
        } finally {
            other.stop()
            nas.stop()
        }
    }

    @Test
    fun prefetchFailureDoesNotTouchTheQueue() {
        val server = AuthServer().start()
        try {
            EngineBackend.init(context)
            EngineBackend.engine()
            EngineBackend.stop()
            EngineBackend.playTracks(
                listOf(
                    PlayTrack(
                        url = server.url("queued.mp3"),
                        remote = true,
                        title = "queued",
                        artist = "artist",
                        album = "album",
                    ),
                ),
                0,
            )
            val token = EngineBackend.queueToken
            val index = EngineBackend.queueIndex
            val urls = EngineBackend.queueSnapshot().map { it.url }

            AudioDecoder.prefetch(context, source(server.url("failing.mp3")))
            assertTrue(server.awaitFirstRequest(3))

            assertEquals(token, EngineBackend.queueToken)
            assertEquals(index, EngineBackend.queueIndex)
            assertEquals(urls, EngineBackend.queueSnapshot().map { it.url })
        } finally {
            server.stop()
        }
    }
}
