package com.fader.mobil.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.fader.mobil.engine.AudioSource
import com.fader.mobil.engine.MixerEngine
import com.fader.mobil.testutil.FinalFields
import com.fader.mobil.testutil.PausableExecutor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.Executor

/**
 * How the WebDAV Authorization header reaches the playback sources: at queue
 * construction (headersFor), and after a late connect (refreshRemoteHeaders).
 * Documents the gaps without changing production behaviour.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AuthPropagationTest {

    private lateinit var context: Context
    private lateinit var engine: MixerEngine
    private lateinit var originalWorker: Executor

    private val clientField = RemoteLibrary::class.java
        .getDeclaredField("client").apply { isAccessible = true }
    private val workerField = EngineBackend::class.java
        .getDeclaredField("worker").apply { isAccessible = true }
    private val engineRefField = EngineBackend::class.java
        .getDeclaredField("engineRef").apply { isAccessible = true }
    private val engineQueueField = MixerEngine::class.java
        .getDeclaredField("queue").apply { isAccessible = true }
    private val backendQueueField = EngineBackend::class.java
        .getDeclaredField("queue").apply { isAccessible = true }

    private lateinit var webDav: WebDavClient

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EngineBackend.init(context)
        FinalFields.set(EngineBackend, engineRefField, null)
        EngineBackend.engine()
        EngineBackend.stop()
        engine = EngineBackend.engine()!!
        originalWorker = workerField.get(EngineBackend) as Executor
        webDav = WebDavClient("http://nas.local", "user", "pass")
    }

    @After
    fun tearDown() {
        runCatching { FinalFields.set(RemoteLibrary, clientField, null) }
        runCatching { FinalFields.set(EngineBackend, workerField, originalWorker) }
        runCatching { EngineBackend.stop() }
        runCatching { FinalFields.set(EngineBackend, engineRefField, null) }
    }

    private fun connect() {
        FinalFields.set(RemoteLibrary, clientField, webDav)
    }

    private fun track(url: String, headers: Map<String, String> = emptyMap()) =
        PlayTrack(
            url = url,
            remote = true,
            title = "title",
            artist = "artist",
            album = "album",
            headers = headers,
        )

    private fun engineSourceHeaders(): Map<String, String> {
        @Suppress("UNCHECKED_CAST")
        val queue = engineQueueField.get(engine) as List<AudioSource>
        return queue.firstOrNull()?.headers ?: emptyMap()
    }

    private fun backendPlayTrackHeaders(): Map<String, String> {
        @Suppress("UNCHECKED_CAST")
        val queue = backendQueueField.get(EngineBackend) as List<PlayTrack>
        return queue.firstOrNull()?.headers ?: emptyMap()
    }

    @Test
    fun headersForIsEmptyBeforeTheNasIsConnected() {
        FinalFields.set(RemoteLibrary, clientField, null)
        assertEquals(emptyMap<String, String>(), EngineBackend.headersFor("https://nas.local/a.mp3"))
        assertEquals(emptyMap<String, String>(), EngineBackend.headersFor("/local/a.mp3"))
    }

    @Test
    fun headersForUsesTheCurrentCredentialsAfterConnect() {
        connect()
        val header = RemoteLibrary.authHeader
        assertTrue(header != null && header.startsWith("Basic "))
        assertEquals(
            mapOf("Authorization" to header),
            EngineBackend.headersFor("https://nas.local/a.mp3"),
        )
    }

    @Test
    fun refreshRemoteHeadersFillsSourcesBuiltBeforeConnect() {
        FinalFields.set(RemoteLibrary, clientField, null)
        val worker = PausableExecutor()
        FinalFields.set(EngineBackend, workerField, worker)
        EngineBackend.playTracks(listOf(track("https://nas.local/a.mp3")), 0)
        worker.drain()
        assertEquals(emptyMap<String, String>(), engineSourceHeaders())

        connect()
        EngineBackend.refreshRemoteHeaders()

        val headers = engineSourceHeaders()
        assertEquals(RemoteLibrary.authHeader, headers["Authorization"])
    }

    @Test
    fun refreshRemoteHeadersDoesNotReplaceObsoleteCredentials() {
        connect()
        val worker = PausableExecutor()
        FinalFields.set(EngineBackend, workerField, worker)
        val old = mapOf("Authorization" to "Basic b2xkOm9sZA==")
        EngineBackend.playTracks(listOf(track("https://nas.local/a.mp3", old)), 0)
        worker.drain()

        EngineBackend.refreshRemoteHeaders()

        assertEquals("Basic b2xkOm9sZA==", engineSourceHeaders()["Authorization"])
    }

    @Test
    fun restoredQueueKeepsEmptyHeadersInTheBackendListEvenAfterRefresh() {
        FinalFields.set(RemoteLibrary, clientField, null)
        val worker = PausableExecutor()
        FinalFields.set(EngineBackend, workerField, worker)
        val plays = EngineBackend.sessionTracks(
            listOf(
                com.fader.mobil.data.SessionTrack(
                    url = "https://nas.local/restored.mp3",
                    title = "restored",
                    artist = "artist",
                    remote = true,
                ),
            ),
        )
        assertTrue(plays.all { it.headers.isEmpty() })
        EngineBackend.restoreSession(plays, 0, 0)
        worker.drain()
        assertEquals(emptyMap<String, String>(), backendPlayTrackHeaders())

        connect()
        EngineBackend.refreshRemoteHeaders()

        // The engine copy is patched...
        assertEquals(RemoteLibrary.authHeader, engineSourceHeaders()["Authorization"])
        // ...but the PlayTrack list behind the backend stays empty.
        assertEquals(emptyMap<String, String>(), backendPlayTrackHeaders())
    }
}
