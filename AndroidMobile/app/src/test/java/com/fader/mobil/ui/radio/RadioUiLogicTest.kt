package com.fader.mobil.ui.radio

import com.fader.mobil.radio.RadioListOrigin
import com.fader.mobil.radio.RadioStation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioUiLogicTest {

    @Test
    fun listSpecsHaveStableTitlesKeysAndOrigins() {
        assertEquals("Radio favorites", RadioListSpec.Favorites.title())
        assertEquals("favorites", RadioListSpec.Favorites.key())
        assertEquals(RadioListOrigin.FAVORITES, RadioListSpec.Favorites.origin())

        val country = RadioListSpec.Country("RO", "Romania")
        assertEquals("Romania", country.title())
        assertEquals("country:RO", country.key())
        assertEquals(RadioListOrigin.COUNTRY, country.origin())

        val genre = RadioListSpec.Genre("jazz")
        assertEquals("Jazz", genre.title())
        assertEquals("genre:jazz", genre.key())

        assertEquals(RadioListSpec.Language("romanian"), RadioFacetKind.LANGUAGES.toSpec("romanian", ""))
    }

    @Test
    fun inListSearchMatchesNameCountryAndGenre() {
        val stations = listOf(
            RadioStation("1", "Jazz FM", "https://a", countryName = "Romania", tags = listOf("jazz")),
            RadioStation("2", "Rock Radio", "https://b", countryName = "Hungary", tags = listOf("rock")),
        )
        assertEquals(listOf("1"), filterStations(stations, "jazz").map { it.id })
        assertEquals(listOf("2"), filterStations(stations, "hungary").map { it.id })
        assertEquals(listOf("1", "2"), filterStations(stations, "  ").map { it.id })
        assertTrue(filterStations(stations, "opera").isEmpty())

        val facets = listOf(
            RadioFacetEntry("Romania", 10, "RO"),
            RadioFacetEntry("Hungary", 8, "HU"),
        )
        assertEquals(listOf("Romania"), filterFacets(facets, "rom").map { it.name })
    }

    @Test
    fun countryFlagsComeFromIsoCodes() {
        assertEquals("🇺🇸", countryFlag("US"))
        assertEquals("🇷🇴", countryFlag("ro"))
        assertEquals("🇬🇧", countryFlag(" GB "))
        assertNull(countryFlag("USA"))
        assertNull(countryFlag("1A"))
        assertNull(countryFlag(""))
    }

    @Test
    fun facetSortingCoversNameAndStationCount() {
        val entries = listOf(
            RadioFacetEntry("Romania", 120, "RO"),
            RadioFacetEntry("Germany", 5628, "DE"),
            RadioFacetEntry("France", 2826, "FR"),
        )
        assertEquals(
            listOf("France", "Germany", "Romania"),
            sortFacets(entries, FacetSort.NAME_ASC).map { it.name },
        )
        assertEquals(
            listOf("Romania", "Germany", "France"),
            sortFacets(entries, FacetSort.NAME_DESC).map { it.name },
        )
        assertEquals(
            listOf("Germany", "France", "Romania"),
            sortFacets(entries, FacetSort.STATIONS_DESC).map { it.name },
        )
        assertEquals(
            listOf("Romania", "France", "Germany"),
            sortFacets(entries, FacetSort.STATIONS_ASC).map { it.name },
        )
    }

    @Test
    fun longCountryNamesAreShortenedForTheList() {
        assertEquals("United States", facetDisplayName("The United States Of America"))
        assertEquals("Russia", facetDisplayName("The Russian Federation"))
        assertEquals(
            "United Kingdom",
            facetDisplayName("The United Kingdom Of Great Britain And Northern Ireland"),
        )
        assertEquals("Germany", facetDisplayName("Germany"))
        assertEquals(
            "United States",
            RadioListSpec.Country("US", "The United States Of America").title(),
        )
    }

    @Test
    fun backFromThePlayerReturnsToTheMenuTheStationCameFrom() {
        val search = RadioRoute.Search
        val list = RadioRoute.List(RadioListSpec.Popular)
        assertEquals(RadioRoute.Home, radioBackTarget(null, null))
        assertEquals(search, radioBackTarget(null, search))
        assertEquals(list, radioBackTarget(list, search))
        assertEquals(RadioRoute.Home, radioBackTarget(RadioRoute.Home, search))
    }

    @Test
    fun statusLabelsDescribeRadioPlayback() {
        assertEquals("Connecting…", radioStatusLabel("CONNECTING", isPlaying = false, isLive = true))
        assertEquals("Buffering…", radioStatusLabel("BUFFERING", isPlaying = false, isLive = true))
        assertEquals("Reconnecting…", radioStatusLabel("RECONNECTING", isPlaying = false, isLive = true))
        assertEquals("Station unavailable", radioStatusLabel("ERROR", isPlaying = false, isLive = true))
        assertNull(radioStatusLabel("PLAYING", isPlaying = true, isLive = true))
        assertEquals("Paused", radioStatusLabel("PLAYING", isPlaying = false, isLive = true))
        assertEquals("Paused", radioStatusLabel("PAUSED", isPlaying = false, isLive = true))
        assertNull(radioStatusLabel(null, isPlaying = false, isLive = false))
    }
}
