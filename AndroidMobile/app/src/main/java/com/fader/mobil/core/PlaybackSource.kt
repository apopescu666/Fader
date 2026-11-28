package com.fader.mobil.core

/** Which backend currently owns playback. */
enum class PlaybackSource {
    NONE,
    LOCAL_MUSIC,
    NAS_MUSIC,
    RADIO,
    ;

    val isMusic: Boolean get() = this == LOCAL_MUSIC || this == NAS_MUSIC
}

/** Normalised playback state across both backends. */
enum class ActivePlaybackState {
    IDLE,
    CONNECTING,
    BUFFERING,
    PLAYING,
    PAUSED,
    RECONNECTING,
    STOPPED,
    ERROR,
}

/**
 * One authoritative view of what is playing, for the future phone UI and
 * Android Auto facade. Capabilities are derived from the active source, so a
 * radio station never reports seek/shuffle/repeat as usable.
 */
data class ActivePlaybackSnapshot(
    val source: PlaybackSource = PlaybackSource.NONE,
    val state: ActivePlaybackState = ActivePlaybackState.IDLE,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val artworkRef: String? = null,
    val stationId: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val isLive: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val canSeek: Boolean = false,
    val canSkip: Boolean = false,
    val canShuffle: Boolean = false,
    val canRepeat: Boolean = false,
    val canFavorite: Boolean = false,
    val error: String? = null,
)
