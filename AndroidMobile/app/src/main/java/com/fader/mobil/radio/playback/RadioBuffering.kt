package com.fader.mobil.radio.playback

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl

/**
 * Bounded live buffering.
 *
 * Enough to absorb normal network jitter (2 s before starting, 3 s after a
 * rebuffer) but capped at 20 s so pause/live-edge semantics stay predictable
 * and memory stays small. No permanent caching: radio never writes audio to
 * disk.
 */
@UnstableApi
object RadioBuffering {

    const val MIN_BUFFER_MS = 5_000
    const val MAX_BUFFER_MS = 20_000
    const val BUFFER_FOR_PLAYBACK_MS = 2_000
    const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 3_000

    fun loadControl(): DefaultLoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            MIN_BUFFER_MS,
            MAX_BUFFER_MS,
            BUFFER_FOR_PLAYBACK_MS,
            BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
        )
        .setBackBuffer(0, false)
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()
}
