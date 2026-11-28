package com.fader.mobil.radio.playback

/**
 * Bounded application-level reconnection.
 *
 * Media3's own retries are disabled (minimum loadable retry count 0), so the
 * only retry loop is this one: at most [maxAttempts] retries per failure run,
 * with exponential backoff capped at [maxDelayMs]. The counter is reset only
 * after [stablePlaybackMs] of uninterrupted playback, so a station that fails
 * every few seconds cannot loop forever.
 */
data class RadioRetryPolicy(
    val maxAttempts: Int = 3,
    val baseDelayMs: Long = 1_000L,
    val maxDelayMs: Long = 8_000L,
    val stablePlaybackMs: Long = 30_000L,
    val connectTimeoutMs: Long = 20_000L,
) {
    init {
        require(maxAttempts >= 0) { "maxAttempts must be >= 0" }
        require(baseDelayMs >= 0) { "baseDelayMs must be >= 0" }
        require(maxDelayMs >= baseDelayMs) { "maxDelayMs must be >= baseDelayMs" }
        require(stablePlaybackMs >= 0) { "stablePlaybackMs must be >= 0" }
        require(connectTimeoutMs > 0) { "connectTimeoutMs must be > 0" }
    }

    /** 1000, 2000, 4000, ... capped at [maxDelayMs]. */
    fun delayForAttempt(attempt: Int): Long {
        if (attempt <= 0) return 0L
        var delay = baseDelayMs
        repeat(attempt - 1) {
            delay = (delay * 2).coerceAtMost(maxDelayMs)
        }
        return delay.coerceAtMost(maxDelayMs)
    }
}
