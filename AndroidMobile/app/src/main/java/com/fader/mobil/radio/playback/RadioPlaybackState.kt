package com.fader.mobil.radio.playback

import com.fader.mobil.radio.RadioFailure

/** Explicit, testable states of the isolated radio backend. */
enum class RadioPlaybackState {
    IDLE,
    CONNECTING,
    BUFFERING,
    PLAYING,
    PAUSED,
    RECONNECTING,
    STOPPED,
    ERROR,
    RELEASED,
    ;

    /** States in which a transport attempt is in flight or audio is flowing. */
    val isActive: Boolean
        get() = this == CONNECTING || this == BUFFERING || this == PLAYING ||
            this == RECONNECTING

    val isTerminal: Boolean get() = this == RELEASED
}

/**
 * Everything the future UI/MediaSession needs, in one immutable object.
 *
 * Metadata is always scoped to [stationId]: switching stations clears the
 * artist/track fields before the new attempt starts.
 */
data class RadioPlaybackSnapshot(
    val state: RadioPlaybackState = RadioPlaybackState.IDLE,
    val stationId: String? = null,
    val stationName: String? = null,
    val stationLogoUrl: String? = null,
    val countryName: String? = null,
    val genre: String? = null,
    val artist: String? = null,
    val trackTitle: String? = null,
    val streamTitle: String? = null,
    val codec: String = "",
    val bitrateKbps: Int = 0,
    val isHls: Boolean = false,
    val isLive: Boolean = true,
    val isBuffering: Boolean = false,
    val isPlaying: Boolean = false,
    val bufferedMs: Long = 0,
    val attempt: Int = 0,
    val error: RadioFailure? = null,
    val errorDetail: String? = null,
    /** Radio never exposes seeking in this release. */
    val canSeek: Boolean = false,
)
