package com.fader.mobil.core

/**
 * Which backend is currently allowed to produce audio.
 *
 * Music is the default so a build that never touches Radio behaves exactly as
 * before. The coordinator transfers ownership before it activates a backend;
 * EngineBackend checks it before any delayed music activation.
 */
enum class PlaybackOwner {
    MUSIC,
    RADIO,
}
