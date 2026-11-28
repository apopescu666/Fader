package com.fader.mobil.ui.radio

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Static source check, not a functional test: the phone radio UI must not
 * reference NAS authentication, the music artwork provider or the music engine
 * cache. Radio artwork and networking stay isolated (P1/P2 guarantee the same
 * for the radio package).
 */
class RadioUiIsolationTest {

    private val forbidden = listOf(
        "RemoteLibrary",
        "WebDavCredentials",
        "CoverProvider",
        "AudioDecoder",
        "RemoteCacheSource",
        "engine-cache",
        "authorization",
    )

    @Test
    fun radioUiDoesNotReferenceNasOrMusicArtwork() {
        val directory = radioUiDirectory()
        val sources = directory.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .toList()
        assertTrue("radio UI sources not found", sources.size >= 8)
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

    private fun radioUiDirectory(): File {
        val candidates = listOf(
            File("src/main/java/com/fader/mobil/ui/radio"),
            File("app/src/main/java/com/fader/mobil/ui/radio"),
        )
        candidates.firstOrNull { it.isDirectory }?.let { return it }
        var cursor: File? = File("").absoluteFile
        repeat(4) {
            val candidate = cursor?.resolve("src/main/java/com/fader/mobil/ui/radio")
            if (candidate != null && candidate.isDirectory) return candidate
            cursor = cursor?.parentFile
        }
        error("radio UI sources not found from ${File("").absolutePath}")
    }
}
