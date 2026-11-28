package com.fader.mobil.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRestorePolicyTest {

    @Test
    fun explicitStopIsNotRestored() {
        assertFalse(PlaybackRestorePolicy.shouldRestoreOnUiStart(LastSourceStore.STOPPED))
    }

    @Test
    fun radioAndMusicStillRestore() {
        assertTrue(PlaybackRestorePolicy.shouldRestoreOnUiStart(LastSourceStore.RADIO))
        assertTrue(PlaybackRestorePolicy.shouldRestoreOnUiStart(LastSourceStore.MUSIC))
    }

    @Test
    fun legacyNoneStillAllowsSessionRestore() {
        assertTrue(PlaybackRestorePolicy.shouldRestoreOnUiStart(LastSourceStore.NONE))
    }
}
