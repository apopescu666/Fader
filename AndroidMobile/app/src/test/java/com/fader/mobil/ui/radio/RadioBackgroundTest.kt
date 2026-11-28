package com.fader.mobil.ui.radio

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioBackgroundTest {

    private fun luminance(color: Color): Float =
        0.299f * color.red + 0.587f * color.green + 0.114f * color.blue

    @Test
    fun brightLogoIsDarkenedForTextContrast() {
        val result = backgroundAccent(Color.White)
        assertTrue("bright accents must be capped", luminance(result) <= 0.43f)
        assertEquals(1f, result.alpha, 0.001f)
    }

    @Test
    fun darkLogoKeepsItsColour() {
        val dark = Color(0.1f, 0.2f, 0.15f)
        assertEquals(dark, backgroundAccent(dark))
    }

    @Test
    fun saturatedRedStaysRed() {
        val red = Color(1f, 0f, 0f)
        assertEquals(red, backgroundAccent(red))
    }
}
