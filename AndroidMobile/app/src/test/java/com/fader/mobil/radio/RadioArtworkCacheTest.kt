package com.fader.mobil.radio

import com.fader.mobil.radio.testutil.RadioTestServer
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RadioArtworkCacheTest {

    @get:Rule
    val temporary = TemporaryFolder()

    private lateinit var server: RadioTestServer
    private lateinit var directory: File

    @Before
    fun setUp() {
        server = RadioTestServer()
        directory = temporary.newFolder("radio-art")
    }

    @After
    fun tearDown() {
        server.close()
    }

    /** Production policy: HTTPS only. */
    private fun cache(maxBytes: Int = 4096, maxFiles: Int = 200) =
        RadioArtworkCache(directory = directory, maxBytes = maxBytes, maxFiles = maxFiles)

    /**
     * Loopback test seam: the local test server speaks plain HTTP, so the
     * HTTPS gate is swapped for an identity policy. The gate itself is covered
     * by [RadioUrlPolicyTest] and by the insecure-URL case below.
     */
    private fun testCache(maxBytes: Int = 4096, maxFiles: Int = 200) = RadioArtworkCache(
        directory = directory,
        maxBytes = maxBytes,
        maxFiles = maxFiles,
        secureUrl = { it?.trim()?.takeIf(String::isNotBlank) },
    )

    @Test
    fun fetchesAndCachesAnImage() {
        val bytes = ByteArray(64) { it.toByte() }
        server.respondBytes("/logo.png", bytes, contentType = "image/png")
        val url = server.baseUrl + "/logo.png"

        val file = runBlocking { testCache().artworkFor(url) }
        assertNotNull(file)
        assertTrue(file!!.isFile)
        assertArrayEquals(bytes, file.readBytes())
    }

    @Test
    fun secondFetchUsesDiskWithoutNetwork() {
        server.respondBytes("/logo.png", ByteArray(32) { 1 }, contentType = "image/png")
        val url = server.baseUrl + "/logo.png"
        val artwork = testCache()

        runBlocking {
            artwork.artworkFor(url)
            artwork.artworkFor(url)
        }
        assertEquals(1, server.requests.size)
        assertNotNull(artwork.cachedFile(url))
    }

    @Test
    fun rejectsNonImageContent() {
        server.respond("/logo.png", "<html>nope</html>", contentType = "text/html")
        assertNull(runBlocking { testCache().artworkFor(server.baseUrl + "/logo.png") })
    }

    @Test
    fun rejectsOversizedPayload() {
        server.respondBytes("/big.png", ByteArray(64) { 1 }, contentType = "image/png")
        assertNull(runBlocking { testCache(maxBytes = 16).artworkFor(server.baseUrl + "/big.png") })
    }

    @Test
    fun productionPolicyNeverFetchesAnInsecureUrl() {
        assertNull(runBlocking { cache().artworkFor("http://insecure.example.com/logo.png") })
        assertNull(runBlocking { cache().artworkFor("file:///tmp/logo.png") })
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun trimsTheOldestFiles() {
        val first = File(directory, "a.img").apply { writeBytes(ByteArray(4)) }
        val second = File(directory, "b.img").apply { writeBytes(ByteArray(4)) }
        val third = File(directory, "c.img").apply { writeBytes(ByteArray(4)) }
        first.setLastModified(1_000L)
        second.setLastModified(2_000L)
        third.setLastModified(3_000L)

        cache(maxFiles = 2).trim()

        val remaining = directory.listFiles()!!.map { it.name }.sorted()
        assertEquals(listOf("b.img", "c.img"), remaining)
    }

    @Test
    fun clearRemovesEverything() {
        server.respondBytes("/logo.png", ByteArray(8) { 1 }, contentType = "image/png")
        val artwork = testCache()
        runBlocking { artwork.artworkFor(server.baseUrl + "/logo.png") }
        artwork.clear()
        assertTrue(directory.listFiles().isNullOrEmpty())
    }

    private fun assertArrayEquals(expected: ByteArray, actual: ByteArray) {
        assertEquals(expected.size, actual.size)
        expected.indices.forEach { index -> assertEquals(expected[index], actual[index]) }
    }
}
