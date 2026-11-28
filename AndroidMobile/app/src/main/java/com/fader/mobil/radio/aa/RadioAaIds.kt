package com.fader.mobil.radio.aa

import com.fader.mobil.radio.RadioListOrigin
import java.util.Base64

/** Container encoded in a station's extras so AA can expand the whole list. */
sealed interface RadioContainer {

    val key: String
    fun title(): String
    fun origin(): RadioListOrigin
    fun encode(): String

    data object Favorites : RadioContainer {
        override val key = "favorites"
        override fun title() = "Favorites"
        override fun origin() = RadioListOrigin.FAVORITES
        override fun encode() = "radio|favorites"
    }

    data object Recent : RadioContainer {
        override val key = "recent"
        override fun title() = "Recently played"
        override fun origin() = RadioListOrigin.RECENT
        override fun encode() = "radio|recent"
    }

    data object Popular : RadioContainer {
        override val key = "popular"
        override fun title() = "Popular stations"
        override fun origin() = RadioListOrigin.POPULAR
        override fun encode() = "radio|popular"
    }

    data class Search(val query: String) : RadioContainer {
        override val key = "search:$query"
        override fun title() = "Search: $query"
        override fun origin() = RadioListOrigin.SEARCH
        override fun encode() = "radio|search|${RadioAaIds.encode(query)}"
    }

    data class Country(val code: String, val name: String) : RadioContainer {
        override val key = "country:$code"
        override fun title() = name.ifBlank { code }
        override fun origin() = RadioListOrigin.COUNTRY
        override fun encode() = "radio|country|$code|${RadioAaIds.encode(name)}"
    }

    data class Genre(val tag: String) : RadioContainer {
        override val key = "genre:$tag"
        override fun title() = tag.replaceFirstChar { it.uppercase() }
        override fun origin() = RadioListOrigin.GENRE
        override fun encode() = "radio|genre|${RadioAaIds.encode(tag)}"
    }

    companion object {
        fun decode(raw: String?): RadioContainer? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split('|')
            if (parts.size < 2 || parts[0] != "radio") return null
            return when (parts[1]) {
                "favorites" -> Favorites
                "recent" -> Recent
                "popular" -> Popular
                "search" -> {
                    val query = RadioAaIds.decode(parts.getOrNull(2))
                    if (query.isBlank()) null else Search(query)
                }

                "country" -> {
                    val code = parts.getOrNull(2).orEmpty()
                    if (code.isBlank()) null else Country(code, RadioAaIds.decode(parts.getOrNull(3)))
                }

                "genre" -> {
                    val tag = RadioAaIds.decode(parts.getOrNull(2))
                    if (tag.isBlank()) null else Genre(tag)
                }

                else -> null
            }
        }
    }
}

/** Stable Android Auto identifiers. Radio always lives under the `radio:` namespace. */
object RadioAaIds {

    const val ROOT = "radio"
    const val FAVORITES = "radio:favorites"
    const val RECENT = "radio:recent"
    const val POPULAR = "radio:popular"
    const val COUNTRIES = "radio:countries"
    const val GENRES = "radio:genres"

    private const val STATION_PREFIX = "radio:st:"
    private const val COUNTRY_PREFIX = "radio:country:"
    private const val GENRE_PREFIX = "radio:genre:"

    fun station(stationId: String): String = STATION_PREFIX + stationId

    fun stationIdOf(mediaId: String?): String? =
        mediaId?.takeIf { it.startsWith(STATION_PREFIX) }?.removePrefix(STATION_PREFIX)

    fun isStation(mediaId: String?): Boolean = stationIdOf(mediaId) != null

    fun countryNode(code: String): String = COUNTRY_PREFIX + code.uppercase()

    fun countryCodeOf(mediaId: String?): String? =
        mediaId?.takeIf { it.startsWith(COUNTRY_PREFIX) }?.removePrefix(COUNTRY_PREFIX)

    fun genreNode(tag: String): String = GENRE_PREFIX + encode(tag)

    fun genreOf(mediaId: String?): String? =
        mediaId?.takeIf { it.startsWith(GENRE_PREFIX) }
            ?.removePrefix(GENRE_PREFIX)
            ?.let(::decode)
            ?.takeIf { it.isNotBlank() }

    fun isNode(mediaId: String?): Boolean = when (mediaId) {
        ROOT, FAVORITES, RECENT, POPULAR, COUNTRIES, GENRES -> true
        else -> countryCodeOf(mediaId) != null || genreOf(mediaId) != null
    }

    fun encode(text: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(text.toByteArray(Charsets.UTF_8))

    fun decode(text: String?): String {
        if (text.isNullOrBlank()) return ""
        return runCatching {
            String(Base64.getUrlDecoder().decode(text), Charsets.UTF_8)
        }.getOrDefault("")
    }
}
