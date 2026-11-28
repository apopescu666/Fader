package com.fader.mobil.radio.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes

/**
 * Builds the Media3 item for a station.
 *
 * `LiveConfiguration` makes Media3 report the item as live (and is what makes
 * Android Auto show live semantics); HLS gets an explicit MIME type so the
 * default media source factory picks the HLS source instead of guessing from
 * the URL extension.
 */
object RadioMediaItems {

    const val MEDIA_ID_PREFIX = "radio:st:"

    fun mediaId(stationId: String): String = MEDIA_ID_PREFIX + stationId

    fun forRequest(request: RadioRequest): MediaItem {
        val builder = MediaItem.Builder()
            .setMediaId(mediaId(request.stationId))
            .setUri(request.url)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(request.stationName)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build(),
            )
            .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().build())
        if (request.hls) builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        return builder.build()
    }
}
