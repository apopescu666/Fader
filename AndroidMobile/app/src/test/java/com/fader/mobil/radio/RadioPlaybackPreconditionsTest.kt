package com.fader.mobil.radio

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Static precondition test for the real-device playback failure: ExoPlayer is
 * built with C.WAKE_MODE_NETWORK, which makes it acquire a wake lock in its
 * constructor. Without android.permission.WAKE_LOCK that throws
 * SecurityException, the radio backend factory fails and every station shows
 * "Station unavailable".
 */
class RadioPlaybackPreconditionsTest {

    private fun source(relative: String): String {
        val candidates = listOf(File(relative), File("app/$relative"))
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("file not found: $relative from ${File("").absolutePath}")
    }

    @Test
    fun networkWakeModeRequiresTheWakeLockPermission() {
        val manifest = source("src/main/AndroidManifest.xml")
        val transport = source("src/main/java/com/fader/mobil/radio/playback/ExoRadioTransport.kt")

        if (transport.contains("C.WAKE_MODE_NETWORK")) {
            assertTrue(
                "C.WAKE_MODE_NETWORK needs android.permission.WAKE_LOCK",
                manifest.contains("android.permission.WAKE_LOCK"),
            )
        }
    }

    @Test
    fun radioNeverEnablesGlobalCleartext() {
        val manifest = source("src/main/AndroidManifest.xml")
        assertFalse(manifest.contains("usesCleartextTraffic=\"true\""))
    }
}
