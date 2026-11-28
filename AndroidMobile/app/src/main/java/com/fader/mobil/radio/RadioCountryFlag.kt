package com.fader.mobil.radio

/** Regional-indicator flag for an ISO 3166-1 alpha-2 code. */
object RadioCountryFlag {
    fun of(code: String?): String? {
        val upper = code?.trim()?.uppercase() ?: return null
        if (upper.length != 2 || upper.any { it !in 'A'..'Z' }) return null
        val base = 0x1F1E6
        return buildString {
            upper.forEach { char -> appendCodePoint(base + (char - 'A')) }
        }
    }
}
