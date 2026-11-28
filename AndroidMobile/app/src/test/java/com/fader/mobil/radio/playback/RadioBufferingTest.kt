package com.fader.mobil.radio.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioBufferingTest {

    @Test
    fun bufferBoundsAreBoundedAndDocumented() {
        assertEquals(5_000, RadioBuffering.MIN_BUFFER_MS)
        assertEquals(20_000, RadioBuffering.MAX_BUFFER_MS)
        assertEquals(2_000, RadioBuffering.BUFFER_FOR_PLAYBACK_MS)
        assertEquals(3_000, RadioBuffering.BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS)
    }

    @Test
    fun loadControlCanBeBuilt() {
        assertNotNull(RadioBuffering.loadControl())
    }
}
