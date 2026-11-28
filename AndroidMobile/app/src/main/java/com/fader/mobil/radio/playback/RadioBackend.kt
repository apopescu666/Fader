package com.fader.mobil.radio.playback

import com.fader.mobil.radio.RadioFailure
import com.fader.mobil.radio.RadioStation

/**
 * Isolated radio playback state machine.
 *
 * It owns one [RadioTransport] (a dedicated ExoPlayer in production) and never
 * talks to the music engine, the MediaSession or Android Auto. Everything is
 * single-threaded: commands and transport callbacks are expected on the same
 * thread (the main thread in production).
 *
 * Concurrency rules:
 *  - every station selection, stop and pause bumps [token]; callbacks carrying
 *    an old token are ignored, so a late connection or metadata event can never
 *    revive a superseded station;
 *  - reconnection and connect-timeout tasks are cancellable and are always
 *    cancelled before a new selection, a pause, a stop or a release;
 *  - the retry counter only resets after [RadioRetryPolicy.stablePlaybackMs]
 *    of playback, which bounds the retry loop.
 */
class RadioBackend(
    private val transport: RadioTransport,
    private val scheduler: RadioScheduler,
    private val policy: RadioRetryPolicy = RadioRetryPolicy(),
    private val clock: () -> Long = System::currentTimeMillis,
) : RadioTransport.Listener {

    fun interface Listener {
        fun onChanged()
    }

    var state: RadioPlaybackState = RadioPlaybackState.IDLE
        private set

    private var station: RadioStation? = null
    private var artist: String? = null
    private var trackTitle: String? = null
    private var streamTitle: String? = null
    private var lastError: RadioFailure? = null
    private var lastErrorDetail: String? = null
    private var attempts = 0
    private var token = 0L
    private var transportActive = false
    private var lastReadyAt = -1L
    private var retryJob: RadioCancelable? = null
    private var timeoutJob: RadioCancelable? = null

    private val listeners = mutableListOf<Listener>()

    init {
        transport.setListener(this)
    }

    fun addListener(listener: Listener) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    // ---- commands ------------------------------------------------------

    /** Selects and starts a station. Returns false for unsafe URLs. */
    fun select(next: RadioStation): Boolean {
        if (state == RadioPlaybackState.RELEASED) return false
        cancelTimers()
        token++
        RadioDiagnostics.log(
            "select token=$token station=${next.id} endpoint=${RadioDiagnostics.endpoint(next.url)} " +
                "playable=${next.playable}",
        )
        transportActive = false
        stopTransport()
        station = next
        clearsMetadata()
        lastError = null
        lastErrorDetail = null
        attempts = 0
        if (!next.playable) {
            lastError = RadioFailure.INSECURE
            lastErrorDetail = "stream is not https"
            setState(RadioPlaybackState.ERROR)
            return false
        }
        startAttempt(token)
        return true
    }

    fun play() {
        when (state) {
            RadioPlaybackState.RELEASED,
            RadioPlaybackState.PLAYING,
            RadioPlaybackState.CONNECTING,
            RadioPlaybackState.BUFFERING,
            RadioPlaybackState.RECONNECTING,
            -> Unit

            RadioPlaybackState.PAUSED -> {
                cancelTimers()
                if (!transportActive) {
                    token++
                    startAttempt(token)
                } else {
                    runCatching { transport.seekToLive() }
                    runCatching { transport.play() }
                    setState(
                        if (transport.isReady) {
                            RadioPlaybackState.PLAYING
                        } else {
                            RadioPlaybackState.BUFFERING
                        },
                    )
                }
            }

            RadioPlaybackState.IDLE,
            RadioPlaybackState.STOPPED,
            RadioPlaybackState.ERROR,
            -> {
                val current = station ?: return
                if (!current.playable) {
                    lastError = RadioFailure.INSECURE
                    lastErrorDetail = "stream is not https"
                    setState(RadioPlaybackState.ERROR)
                    return
                }
                cancelTimers()
                token++
                transportActive = false
                stopTransport()
                clearsMetadata()
                lastError = null
                lastErrorDetail = null
                attempts = 0
                startAttempt(token)
            }
        }
    }

    fun pause() {
        when (state) {
            RadioPlaybackState.RELEASED,
            RadioPlaybackState.IDLE,
            RadioPlaybackState.STOPPED,
            RadioPlaybackState.PAUSED,
            -> Unit

            RadioPlaybackState.PLAYING -> {
                cancelTimers()
                transportActive = true
                runCatching { transport.pause() }
                setState(RadioPlaybackState.PAUSED)
            }

            RadioPlaybackState.CONNECTING,
            RadioPlaybackState.BUFFERING,
            RadioPlaybackState.RECONNECTING,
            -> {
                // Cancels the pending connection or reconnection entirely.
                cancelTimers()
                token++
                transportActive = false
                stopTransport()
                setState(RadioPlaybackState.PAUSED)
            }

            RadioPlaybackState.ERROR -> Unit
        }
    }

    fun stop() {
        if (state == RadioPlaybackState.RELEASED) return
        cancelTimers()
        token++
        transportActive = false
        stopTransport()
        clearsMetadata()
        lastError = null
        lastErrorDetail = null
        attempts = 0
        setState(RadioPlaybackState.STOPPED)
    }

    fun release() {
        if (state == RadioPlaybackState.RELEASED) return
        cancelTimers()
        token++
        transportActive = false
        clearsMetadata()
        RadioDiagnostics.log("backend release token=$token")
        runCatching { transport.release() }
        setState(RadioPlaybackState.RELEASED)
    }

    // ---- transport callbacks -------------------------------------------

    override fun onReady(token: Long) {
        if (token != this.token || !state.isActive) return
        cancelTimers()
        transportActive = true
        lastReadyAt = clock()
        lastError = null
        lastErrorDetail = null
        setState(RadioPlaybackState.PLAYING)
    }

    override fun onBuffering(token: Long, buffering: Boolean) {
        if (token != this.token) return
        if (buffering) {
            if (state == RadioPlaybackState.CONNECTING ||
                state == RadioPlaybackState.PLAYING ||
                state == RadioPlaybackState.BUFFERING
            ) {
                setState(RadioPlaybackState.BUFFERING)
            }
        } else if (state == RadioPlaybackState.BUFFERING && transport.isReady) {
            setState(RadioPlaybackState.PLAYING)
        }
    }

    override fun onError(token: Long, fatal: Boolean, reason: RadioFailure, detail: String?) {
        handleFailure(token, fatal, reason, detail)
    }

    override fun onEnded(token: Long) {
        // A live stream ending is a disconnect, not an end of media.
        handleFailure(
            token,
            fatal = false,
            reason = RadioFailure.NETWORK,
            detail = "stream ended",
        )
    }

    override fun onMetadata(token: Long, streamTitle: String?) {
        if (token != this.token) return
        if (state != RadioPlaybackState.CONNECTING &&
            state != RadioPlaybackState.BUFFERING &&
            state != RadioPlaybackState.PLAYING
        ) {
            return
        }
        val parsed = IcyTitleParser.parse(streamTitle) ?: return
        if (parsed.raw == this.streamTitle) return
        this.streamTitle = parsed.raw
        artist = parsed.artist
        trackTitle = parsed.title
        notifyChanged()
    }

    // ---- snapshot ------------------------------------------------------

    fun snapshot(): RadioPlaybackSnapshot = RadioPlaybackSnapshot(
        state = state,
        stationId = station?.id,
        stationName = station?.name,
        stationLogoUrl = station?.faviconUrl,
        countryName = station?.countryName,
        genre = station?.genreLabel,
        artist = artist,
        trackTitle = trackTitle,
        streamTitle = streamTitle,
        codec = station?.codec.orEmpty(),
        bitrateKbps = station?.bitrateKbps ?: 0,
        isHls = station?.hls ?: false,
        isLive = if (transportActive) transport.isLive else true,
        isBuffering = state == RadioPlaybackState.CONNECTING ||
            state == RadioPlaybackState.BUFFERING ||
            state == RadioPlaybackState.RECONNECTING,
        isPlaying = state == RadioPlaybackState.PLAYING,
        bufferedMs = if (transportActive) transport.bufferedMs.coerceAtLeast(0) else 0,
        attempt = attempts,
        error = lastError,
        errorDetail = lastErrorDetail,
        canSeek = false,
    )

    // ---- internals -----------------------------------------------------

    private fun startAttempt(attemptToken: Long) {
        if (attemptToken != token || state == RadioPlaybackState.RELEASED) return
        val current = station ?: return
        if (!current.playable) {
            lastError = RadioFailure.INSECURE
            lastErrorDetail = "stream is not https"
            setState(RadioPlaybackState.ERROR)
            return
        }
        if (lastReadyAt >= 0 && clock() - lastReadyAt >= policy.stablePlaybackMs) {
            attempts = 0
        }
        timeoutJob?.cancel()
        timeoutJob = null
        transportActive = true
        setState(RadioPlaybackState.CONNECTING)
        val request = RadioRequest(
            stationId = current.id,
            stationName = current.name,
            url = current.url,
            hls = current.hls,
        )
        val started = runCatching { transport.prepare(request, attemptToken) }
            .onFailure { error ->
                RadioDiagnostics.warn(
                    "transport.prepare failed token=$attemptToken " +
                        "chain=${RadioDiagnostics.describe(error)}",
                    error,
                )
            }
            .isSuccess
        if (!started) {
            handleFailure(attemptToken, fatal = true, reason = RadioFailure.NETWORK, detail = "prepare failed")
            return
        }
        if (attemptToken == token &&
            (state == RadioPlaybackState.CONNECTING || state == RadioPlaybackState.BUFFERING)
        ) {
            timeoutJob = scheduler.schedule(policy.connectTimeoutMs) {
                RadioDiagnostics.log("watchdog fired token=$attemptToken state=${state.name}")
                if (attemptToken == token && state.isActive) {
                    handleFailure(
                        attemptToken,
                        fatal = false,
                        reason = RadioFailure.TIMEOUT,
                        detail = "connection timeout",
                    )
                }
            }
        }
    }

    private fun handleFailure(
        attemptToken: Long,
        fatal: Boolean,
        reason: RadioFailure,
        detail: String?,
    ) {
        if (attemptToken != token || state == RadioPlaybackState.RELEASED) return
        if (state == RadioPlaybackState.STOPPED ||
            state == RadioPlaybackState.PAUSED ||
            state == RadioPlaybackState.ERROR ||
            state == RadioPlaybackState.IDLE
        ) {
            return
        }
        cancelTimers()
        transportActive = false
        stopTransport()
        RadioDiagnostics.warn(
            "failure token=$attemptToken fatal=$fatal reason=${reason.name} " +
                "detail=${detail.orEmpty()} attempt=$attempts/${policy.maxAttempts}",
        )
        lastError = reason
        lastErrorDetail = detail
        if (fatal || attempts >= policy.maxAttempts) {
            setState(RadioPlaybackState.ERROR)
            return
        }
        attempts++
        setState(RadioPlaybackState.RECONNECTING)
        val delayMs = policy.delayForAttempt(attempts)
        RadioDiagnostics.log("retry #$attempts in ${delayMs}ms token=$attemptToken")
        retryJob = scheduler.schedule(delayMs) {
            if (attemptToken == token && state == RadioPlaybackState.RECONNECTING) {
                startAttempt(attemptToken)
            }
        }
    }

    private fun stopTransport() {
        runCatching { transport.stop() }
    }

    private fun clearsMetadata() {
        artist = null
        trackTitle = null
        streamTitle = null
    }

    private fun cancelTimers() {
        retryJob?.cancel()
        retryJob = null
        timeoutJob?.cancel()
        timeoutJob = null
    }

    private fun setState(next: RadioPlaybackState) {
        if (state == next) return
        RadioDiagnostics.log("state ${state.name} -> ${next.name} token=$token attempt=$attempts")
        state = next
        notifyChanged()
    }

    private fun notifyChanged() {
        listeners.toList().forEach { listener ->
            runCatching { listener.onChanged() }
        }
    }
}
