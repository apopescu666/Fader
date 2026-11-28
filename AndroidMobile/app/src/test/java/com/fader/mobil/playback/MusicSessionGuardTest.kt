package com.fader.mobil.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSessionGuardTest {

    @Test
    fun musicSessionIsPersistedOnlyForMusic() {
        assertTrue(MusicSessionGuard.shouldPersistMusic(isRadio = false, url = "https://nas.local/song.mp3"))
        assertTrue(MusicSessionGuard.shouldPersistMusic(isRadio = false, url = "content://media/song"))
    }

    @Test
    fun radioNeverOverwritesTheMusicSession() {
        assertFalse(MusicSessionGuard.shouldPersistMusic(isRadio = true, url = "https://stream.example.com/live"))
        assertFalse(MusicSessionGuard.shouldPersistMusic(isRadio = true, url = null))
    }

    @Test
    fun emptyMusicUrlIsNotPersisted() {
        assertFalse(MusicSessionGuard.shouldPersistMusic(isRadio = false, url = null))
        assertFalse(MusicSessionGuard.shouldPersistMusic(isRadio = false, url = ""))
        assertFalse(MusicSessionGuard.shouldPersistMusic(isRadio = false, url = "   "))
    }
}
