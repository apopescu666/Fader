package com.fader.mobil.ui.radio

import com.fader.mobil.radio.RadioListOrigin
import com.fader.mobil.radio.RadioSort
import com.fader.mobil.radio.RadioStation

sealed interface RadioRoute {
    data object Home : RadioRoute
    data object Search : RadioRoute
    data object Settings : RadioRoute
    data class Facets(val kind: RadioFacetKind) : RadioRoute
    data class List(val spec: RadioListSpec) : RadioRoute
}

enum class RadioFacetKind { COUNTRIES, GENRES, LANGUAGES }

sealed interface RadioListSpec {
    data object Favorites : RadioListSpec
    data object Recent : RadioListSpec
    data object Popular : RadioListSpec
    data object Custom : RadioListSpec
    data class Country(val code: String, val name: String) : RadioListSpec
    data class Genre(val tag: String) : RadioListSpec
    data class Language(val language: String) : RadioListSpec
}

/**
 * Short display name for directory facets. The directory keeps long official
 * names ("The United States Of America"); the list shows a compact label while
 * the query keeps the original value/code.
 */
/** Sorting choices for country/genre/language lists. */
enum class FacetSort(val label: String) {
    NAME_ASC("A–Z"),
    NAME_DESC("Z–A"),
    STATIONS_DESC("Most stations"),
    STATIONS_ASC("Fewest stations"),
}

fun sortFacets(
    entries: List<RadioFacetEntry>,
    sort: FacetSort,
): List<RadioFacetEntry> = when (sort) {
    FacetSort.NAME_ASC -> entries.sortedBy { it.name.lowercase() }
    FacetSort.NAME_DESC -> entries.sortedByDescending { it.name.lowercase() }
    FacetSort.STATIONS_DESC -> entries.sortedByDescending { it.count }
    FacetSort.STATIONS_ASC -> entries.sortedBy { it.count }
}

/**
 * Region flag emoji from an ISO 3166-1 alpha-2 code ("US" -> 🇺🇸).
 * Returns null for anything that is not exactly two ASCII letters.
 */
fun countryFlag(code: String): String? {
    val upper = code.trim().uppercase()
    if (upper.length != 2 || upper.any { it !in 'A'..'Z' }) return null
    val base = 0x1F1E6
    return buildString {
        upper.forEach { char -> appendCodePoint(base + (char - 'A')) }
    }
}

fun RadioSort.label(): String = when (this) {
    RadioSort.POPULARITY -> "Popularity"
    RadioSort.NAME -> "Name"
    RadioSort.BITRATE -> "Bitrate"
}

/** Case-insensitive search inside the already loaded phone list. */
fun filterStations(stations: List<RadioStation>, query: String): List<RadioStation> {
    val needle = query.trim()
    if (needle.isEmpty()) return stations
    return stations.filter { station ->
        station.name.contains(needle, ignoreCase = true) ||
            station.countryName.contains(needle, ignoreCase = true) ||
            station.genreLabel.contains(needle, ignoreCase = true)
    }
}

fun filterFacets(entries: List<RadioFacetEntry>, query: String): List<RadioFacetEntry> {
    val needle = query.trim()
    if (needle.isEmpty()) return entries
    return entries.filter { it.name.contains(needle, ignoreCase = true) }
}

fun facetDisplayName(name: String): String {
    val cleaned = name.removePrefix("The ").trim()
    val lower = cleaned.lowercase()
    return when {
        lower == "united states of america" || lower == "united states" -> "United States"
        lower == "russian federation" -> "Russia"
        lower.startsWith("united kingdom of great britain") -> "United Kingdom"
        lower == "czechia" -> "Czechia"
        else -> cleaned
    }
}

fun RadioListSpec.title(): String = when (this) {
    RadioListSpec.Favorites -> "Radio favorites"
    RadioListSpec.Recent -> "Recently played"
    RadioListSpec.Popular -> "Popular stations"
    RadioListSpec.Custom -> "Custom stations"
    is RadioListSpec.Country -> facetDisplayName(name)
    is RadioListSpec.Genre -> tag.replaceFirstChar { it.uppercase() }
    is RadioListSpec.Language -> language.replaceFirstChar { it.uppercase() }
}

fun RadioListSpec.origin(): RadioListOrigin = when (this) {
    RadioListSpec.Favorites -> RadioListOrigin.FAVORITES
    RadioListSpec.Recent -> RadioListOrigin.RECENT
    RadioListSpec.Popular -> RadioListOrigin.POPULAR
    RadioListSpec.Custom -> RadioListOrigin.CUSTOM
    is RadioListSpec.Country -> RadioListOrigin.COUNTRY
    is RadioListSpec.Genre -> RadioListOrigin.GENRE
    is RadioListSpec.Language -> RadioListOrigin.LANGUAGE
}

/** Stable key for list reloading. */
fun RadioListSpec.key(): String = when (this) {
    RadioListSpec.Favorites -> "favorites"
    RadioListSpec.Recent -> "recent"
    RadioListSpec.Popular -> "popular"
    RadioListSpec.Custom -> "custom"
    is RadioListSpec.Country -> "country:$code"
    is RadioListSpec.Genre -> "genre:$tag"
    is RadioListSpec.Language -> "language:$language"
}

/** One entry for the facet lists, independent from the directory JSON. */
data class RadioFacetEntry(
    val name: String,
    val count: Int,
    val code: String = "",
)

/** Converts a facet into the station list it opens. */
fun RadioFacetKind.toSpec(name: String, code: String): RadioListSpec = when (this) {
    RadioFacetKind.COUNTRIES -> RadioListSpec.Country(code = code, name = name)
    RadioFacetKind.GENRES -> RadioListSpec.Genre(tag = name)
    RadioFacetKind.LANGUAGES -> RadioListSpec.Language(language = name)
}

fun List<RadioStation>.withStation(station: RadioStation): List<RadioStation> =
    if (any { it.id == station.id }) this else this + station

/**
 * Where Back should land when the radio player closes.
 *
 * If the user is still inside a radio menu, that menu stays visible behind the
 * player and wins. If the player was opened from the Library mini-player, the
 * menu the station was selected from is restored.
 */
fun radioBackTarget(current: RadioRoute?, lastSelected: RadioRoute?): RadioRoute =
    current ?: lastSelected ?: RadioRoute.Home
