package com.fader.mobil.playback

/**
 * Single decision point for phone-side music session persistence.
 *
 * Radio playback must never overwrite the saved music queue/position with a
 * station URL. Keeping the rule in one place makes it testable without the UI.
 */
object MusicSessionGuard {

    fun shouldPersistMusic(isRadio: Boolean, url: String?): Boolean =
        !isRadio && !url.isNullOrBlank()
}
