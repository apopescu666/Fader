package com.fader.mobil.radio

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Static source check, not a functional test.
 *
 * The radio package must stay independent of NAS authentication, the music
 * artwork provider, the music engine cache and every existing preference file.
 * A functional isolation test (a fake NAS plus a recording stream server)
 * belongs to the playback phase, when radio actually opens streams.
 */
class RadioIsolationStaticTest {

    private val forbidden = listOf(
        "RemoteLibrary",
        "WebDavCredentials",
        "CoverProvider",
        "AudioDecoder",
        "RemoteCacheSource",
        "engine-cache",
        "authorization",
        "http://",
        "fader_favorites",
        "fader_session",
        "fader_settings",
        "fader_playlists",
        "fader_queue",
        "fader_ui",
    )

    @Test
    fun radioSourcesDoNotReferenceNasOrMusicStorage() {
        val directory = radioSourceDirectory()
        val sources = directory.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .toList()
        assertTrue("radio sources not found in ${directory.absolutePath}", sources.size >= 10)

        sources.forEach { file ->
            val text = file.readText()
            forbidden.forEach { token ->
                assertTrue(
                    "${file.name} must not reference '$token'",
                    !text.contains(token, ignoreCase = true),
                )
            }
        }
    }

    private fun radioSourceDirectory(): File {
        val candidates = listOf(
            File("src/main/java/com/fader/mobil/radio"),
            File("app/src/main/java/com/fader/mobil/radio"),
        )
        candidates.firstOrNull { it.isDirectory }?.let { return it }
        var cursor: File? = File("").absoluteFile
        repeat(4) {
            val candidate = cursor?.resolve("src/main/java/com/fader/mobil/radio")
            if (candidate != null && candidate.isDirectory) return candidate
            cursor = cursor?.parentFile
        }
        error("radio sources not found from ${File("").absolutePath}")
    }
}
