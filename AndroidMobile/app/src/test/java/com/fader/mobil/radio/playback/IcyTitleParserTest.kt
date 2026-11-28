package com.fader.mobil.radio.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IcyTitleParserTest {

    @Test
    fun splitsArtistAndTitle() {
        val parsed = IcyTitleParser.parse("Daft Punk - One More Time")!!
        assertEquals("Daft Punk", parsed.artist)
        assertEquals("One More Time", parsed.title)
    }

    @Test
    fun keepsExtraSeparatorsInsideTheTitle() {
        val parsed = IcyTitleParser.parse("A - B - C")!!
        assertEquals("A", parsed.artist)
        assertEquals("B - C", parsed.title)
    }

    @Test
    fun acceptsEnDashAndEmDash() {
        assertEquals("Artist", IcyTitleParser.parse("Artist – Song")!!.artist)
        assertEquals("Song", IcyTitleParser.parse("Artist – Song")!!.title)
        assertEquals("Artist", IcyTitleParser.parse("Artist — Song")!!.artist)
    }

    @Test
    fun titleOnlyHasNoArtist() {
        val parsed = IcyTitleParser.parse("Just A Title")!!
        assertNull(parsed.artist)
        assertEquals("Just A Title", parsed.title)
    }

    @Test
    fun blankAndLiteralNullAreRejected() {
        assertNull(IcyTitleParser.parse(null))
        assertNull(IcyTitleParser.parse(""))
        assertNull(IcyTitleParser.parse("   "))
        assertNull(IcyTitleParser.parse("null"))
        assertNull(IcyTitleParser.parse("NULL"))
    }

    @Test
    fun controlCharactersAreReplaced() {
        val parsed = IcyTitleParser.parse("Art\u0000ist - Song\nTitle")!!
        assertEquals("Art ist", parsed.artist)
        assertEquals("Song Title", parsed.title)
    }

    @Test
    fun veryLongTitlesAreClipped() {
        val parsed = IcyTitleParser.parse("x".repeat(500))!!
        assertEquals(200, parsed.title.length)
    }
}
