package com.fader.mobil.radio.aa

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.fader.mobil.radio.RadioStation

/** Builds the Media3 items Android Auto sees for radio. */
object RadioAaMedia {

    const val EXTRA_CONTAINER = "fader.radio.container"

    // Android Auto hosts sometimes drop MediaItem extras between browsing and
    // onSetMediaItems. Remember which list built the station so tapping it
    // still freezes the whole list for Next/Previous.
    private val containers = java.util.concurrent.ConcurrentHashMap<String, RadioContainer>()

    @Volatile
    private var fallbackArtworkData: ByteArray? = null

    fun setFallbackArtworkData(data: ByteArray?) {
        fallbackArtworkData = data
    }
    val FALLBACK_ARTWORK_URI: String = RadioArtProvider.fallbackUri().toString()

    fun item(station: RadioStation, container: RadioContainer?): MediaItem {
        if (container != null) containers[station.id] = container
        val extras = Bundle().apply {
            if (container != null) putString(EXTRA_CONTAINER, container.encode())
        }
        val artwork = artworkUri(station)
        val fallbackData = if (station.faviconUrl == null &&
            com.fader.mobil.radio.RadioDirectory.logoResolver.cachedUrl(station) == null
        ) {
            fallbackArtworkData
        } else {
            null
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(station.name)
            .setArtist(subtitle(station))
            .setAlbumTitle(station.name)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setArtworkUri(artwork)
            .setExtras(extras)
            .apply {
                fallbackData?.let {
                    setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                }
            }
            .build()
        return MediaItem.Builder()
            .setMediaId(RadioAaIds.station(station.id))
            .setMediaMetadata(metadata)
            .build()
    }

    /** Metadata for the currently playing item: live track when available. */
    fun currentMetadata(
        station: RadioStation,
        trackTitle: String?,
        artist: String?,
    ): MediaMetadata = MediaMetadata.Builder()
        .setTitle(trackTitle?.takeIf { it.isNotBlank() } ?: station.name)
        .setArtist(
            artist?.takeIf { it.isNotBlank() }
                ?: subtitle(station).ifBlank { "Live radio" },
        )
        .setAlbumTitle(station.name)
        .setArtworkUri(artworkUri(station))
        .setIsBrowsable(false)
        .setIsPlayable(true)
        .build()

    /** Search result label that tells the driver it came from Radio. */
    fun searchItem(station: RadioStation, container: RadioContainer): MediaItem {
        val item = item(station, container)
        val metadata = item.mediaMetadata.buildUpon()
            .setArtist("Radio · " + item.mediaMetadata.artist)
            .build()
        return item.buildUpon().setMediaMetadata(metadata).build()
    }

    fun subtitle(station: RadioStation): String = listOf(
        station.countryName,
        station.genreLabel,
        station.qualityLabel,
    ).filter { it.isNotBlank() }.joinToString(" · ")

    fun artworkUri(station: RadioStation): Uri? {
        val url = station.faviconUrl
            ?: com.fader.mobil.radio.RadioDirectory.logoResolver.cachedUrl(station)
        return url?.let { RadioArtProvider.uriFor(it) }
            ?: RadioArtProvider.fallbackUri(station.id)
    }

    fun clearContainerCache() {
        containers.clear()
    }

    fun containerOf(item: MediaItem): RadioContainer? =
        RadioContainer.decode(item.mediaMetadata.extras?.getString(EXTRA_CONTAINER))
            ?: RadioAaIds.stationIdOf(item.mediaId)?.let { containers[it] }
}
