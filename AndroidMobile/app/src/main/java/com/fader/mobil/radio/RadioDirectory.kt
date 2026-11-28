package com.fader.mobil.radio

/** Shared production instances for the radio UI (created lazily). */
object RadioDirectory {

    val client: RadioBrowserClient by lazy { RadioBrowserClient() }

    fun artworkCache(context: android.content.Context): RadioArtworkCache =
        RadioArtworkCache(RadioArtworkCache.defaultDirectory(context.cacheDir))

    val logoResolver: RadioLogoResolver by lazy { RadioLogoResolver() }
}
