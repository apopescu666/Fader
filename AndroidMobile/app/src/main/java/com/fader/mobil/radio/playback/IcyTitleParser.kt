package com.fader.mobil.radio.playback

/**
 * Parses the ICY `StreamTitle` value ("Artist - Title", "Title", or a malformed
 * variant) into displayable fields.
 *
 * Missing values are not an error: the station name stays visible and only the
 * now-playing line is empty.
 */
object IcyTitleParser {

    data class Parsed(val artist: String?, val title: String, val raw: String)

    private const val MAX_LENGTH = 200
    private val SEPARATORS = Regex("\\s[-–—]\\s")
    private val CONTROL = Regex("\\p{Cntrl}")

    fun parse(raw: String?): Parsed? {
        val cleaned = raw
            ?.replace(CONTROL, " ")
            ?.trim()
            .orEmpty()
        if (cleaned.isEmpty()) return null
        if (cleaned.equals("null", ignoreCase = true)) return null
        val text = cleaned.take(MAX_LENGTH)
        val match = SEPARATORS.find(text)
        if (match != null) {
            val artist = text.substring(0, match.range.first).trim()
            val title = text.substring(match.range.last + 1).trim()
            if (artist.isNotEmpty() && title.isNotEmpty()) {
                return Parsed(artist = artist, title = title, raw = text)
            }
        }
        return Parsed(artist = null, title = text, raw = text)
    }
}
