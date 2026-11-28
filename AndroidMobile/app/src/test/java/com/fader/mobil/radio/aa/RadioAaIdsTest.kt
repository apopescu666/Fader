package com.fader.mobil.radio.aa

import com.fader.mobil.radio.RadioListOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioAaIdsTest {

    @Test
    fun stationIdsAreStableAndCannotCollideWithMusic() {
        val id = RadioAaIds.station("uuid-1")
        assertEquals("radio:st:uuid-1", id)
        assertEquals("uuid-1", RadioAaIds.stationIdOf(id))
        assertTrue(RadioAaIds.isStation(id))
        assertFalse(RadioAaIds.isStation("track:uuid-1"))
        assertNull(RadioAaIds.stationIdOf("track:uuid-1"))
    }

    @Test
    fun containersRoundTripThroughTheExtrasString() {
        listOf(
            RadioContainer.Favorites,
            RadioContainer.Recent,
            RadioContainer.Popular,
            RadioContainer.Country("RO", "Romania"),
            RadioContainer.Genre("jazz & soul"),
            RadioContainer.Search("europa fm"),
        ).forEach { container ->
            val decoded = RadioContainer.decode(container.encode())
            assertEquals(container, decoded)
        }
        assertNull(RadioContainer.decode(null))
        assertNull(RadioContainer.decode("radio|unknown"))
        assertNull(RadioContainer.decode("track|folder"))
    }

    @Test
    fun containerOriginsMatchThePhoneLists() {
        assertEquals(RadioListOrigin.FAVORITES, RadioContainer.Favorites.origin())
        assertEquals(RadioListOrigin.RECENT, RadioContainer.Recent.origin())
        assertEquals(RadioListOrigin.POPULAR, RadioContainer.Popular.origin())
        assertEquals(RadioListOrigin.COUNTRY, RadioContainer.Country("RO", "Romania").origin())
        assertEquals(RadioListOrigin.GENRE, RadioContainer.Genre("jazz").origin())
    }

    @Test
    fun countryFlagsComeFromIsoCodes() {
        assertEquals("🇷🇴", com.fader.mobil.radio.RadioCountryFlag.of("ro"))
        assertEquals("🇺🇸", com.fader.mobil.radio.RadioCountryFlag.of("US"))
        assertNull(com.fader.mobil.radio.RadioCountryFlag.of("USA"))
        assertNull(com.fader.mobil.radio.RadioCountryFlag.of("1A"))
    }

    @Test
    fun countryAndGenreNodesCarryTheirValue() {
        assertEquals("radio:country:RO", RadioAaIds.countryNode("ro"))
        assertEquals("RO", RadioAaIds.countryCodeOf("radio:country:RO"))
        assertNull(RadioAaIds.countryCodeOf("radio:genres"))

        val genre = RadioAaIds.genreNode("jazz & soul")
        assertEquals("jazz & soul", RadioAaIds.genreOf(genre))
        assertTrue(RadioAaIds.isNode(genre))
        assertTrue(RadioAaIds.isNode(RadioAaIds.ROOT))
        assertFalse(RadioAaIds.isNode("radio:st:uuid"))
    }

    @Test
    fun unicodeRoundTripsThroughTheNodeEncoding() {
        val tag = "muzică populară"
        assertEquals(tag, RadioAaIds.decode(RadioAaIds.encode(tag)))
        assertEquals("", RadioAaIds.decode("not base64!"))
    }
}
