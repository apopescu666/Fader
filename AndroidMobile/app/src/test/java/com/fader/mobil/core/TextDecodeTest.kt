package com.fader.mobil.core

import org.junit.Assert.assertEquals
import org.junit.Test

class TextDecodeTest {

    @Test
    fun decodesWebDavPercentEscapes() {
        assertEquals(
            "01. Avicii - Wake Me Up.mp3",
            RemoteLibrary.decodeName("01.%20Avicii%20-%20Wake%20Me%20Up.mp3"),
        )
    }

    @Test
    fun keepsPlainNamesUntouched() {
        assertEquals("Bohemian Rhapsody.flac", RemoteLibrary.decodeName("Bohemian Rhapsody.flac"))
        assertEquals("Melodie șî ăâ.flac", RemoteLibrary.decodeName("Melodie șî ăâ.flac"))
    }

    @Test
    fun invalidEscapeFallsBackToTheOriginal() {
        assertEquals("100% live.mp3", RemoteLibrary.decodeName("100% live.mp3"))
    }
}
