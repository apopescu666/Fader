package com.fader.mobil.radio.playback

import android.content.Context
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.metadata.icy.IcyInfo
import com.fader.mobil.radio.OkHttpRadioHttp
import com.fader.mobil.radio.RadioFailure

/**
 * Dedicated ExoPlayer instance for radio, fully separate from the app's
 * MediaCodec/PCM engine.
 *
 * Security posture:
 *  - every request (progressive, HLS manifest, HLS segment, HLS key) goes
 *    through [HttpsOnlyDataSourceFactory];
 *  - cross-protocol redirects are disabled;
 *  - no credentials, no cookies, no NAS HTTP client;
 *  - `Icy-MetaData: 1` is sent so Icecast returns the live title;
 *  - Media3's own load retries are disabled (policy 0); reconnection is owned
 *    by [RadioBackend] so there is exactly one bounded retry loop.
 *
 * Must be created and used on [looper] (main by default).
 */
@UnstableApi
class ExoRadioTransport(
    context: Context,
    looper: Looper = Looper.getMainLooper(),
) : RadioTransport {

    private val appContext = context.applicationContext
    private val player: ExoPlayer = buildPlayer(appContext, looper)

    private var listener: RadioTransport.Listener? = null
    private var token = 0L

    private val playerListener = object : Player.Listener {

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    RadioDiagnostics.log("player state=BUFFERING token=$token")
                    listener?.onBuffering(token, true)
                }

                Player.STATE_READY -> {
                    RadioDiagnostics.log("player state=READY token=$token")
                    listener?.onBuffering(token, false)
                    listener?.onReady(token)
                }

                Player.STATE_ENDED -> {
                    RadioDiagnostics.log("player state=ENDED token=$token")
                    listener?.onEnded(token)
                }

                else -> RadioDiagnostics.log("player state=$playbackState token=$token")
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val mapped = RadioErrorMapping.map(error)
            RadioDiagnostics.warn(
                "player error token=$token code=${error.errorCodeName} " +
                    "type=${(error as? androidx.media3.exoplayer.ExoPlaybackException)?.type} " +
                    "chain=${RadioDiagnostics.describe(error)}",
                error,
            )
            listener?.onError(token, mapped.fatal, mapped.reason, mapped.detail)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            RadioDiagnostics.log("isPlaying=$isPlaying token=$token")
        }

        override fun onPlaybackSuppressionReasonChanged(reason: Int) {
            // 0 = none, 1 = audio focus loss, 2 = transient audio focus loss.
            RadioDiagnostics.log("suppressionReason=$reason token=$token")
        }

        override fun onMetadata(metadata: Metadata) {
            val icy = (0 until metadata.length())
                .map { metadata.get(it) }
                .filterIsInstance<IcyInfo>()
                .lastOrNull()
            if (icy != null) listener?.onMetadata(token, icy.title)
        }
    }

    init {
        player.addListener(playerListener)
        RadioDiagnostics.log("ExoPlayer created (wakeMode=network, loop=${looper.thread.name})")
    }

    override fun setListener(listener: RadioTransport.Listener) {
        this.listener = listener
    }

    override fun prepare(request: RadioRequest, token: Long) {
        this.token = token
        RadioDiagnostics.log(
            "prepare token=$token station=${request.stationId} " +
                "endpoint=${RadioDiagnostics.endpoint(request.url)} hls=${request.hls}",
        )
        player.setMediaItem(RadioMediaItems.forRequest(request))
        player.prepare()
        player.playWhenReady = true
        RadioDiagnostics.log(
            "prepare done token=$token state=${player.playbackState} " +
                "playWhenReady=${player.playWhenReady} mediaItems=${player.mediaItemCount}",
        )
    }

    override fun play() {
        player.play()
    }

    override fun pause() {
        player.pause()
    }

    override fun stop() {
        RadioDiagnostics.log("stop token=$token state=${player.playbackState}")
        player.stop()
        player.clearMediaItems()
    }

    override fun seekToLive() {
        if (player.mediaItemCount > 0) player.seekToDefaultPosition()
    }

    override fun release() {
        RadioDiagnostics.log("release token=$token")
        player.removeListener(playerListener)
        listener = null
        player.release()
    }

    override val isReady: Boolean get() = player.playbackState == Player.STATE_READY

    override val isPlaying: Boolean get() = player.isPlaying

    override val isLive: Boolean
        get() = runCatching { player.isCurrentMediaItemLive }.getOrDefault(true)

    override val bufferedMs: Long get() = player.bufferedPosition

    private companion object {

        const val CONNECT_TIMEOUT_MS = 8_000
        const val READ_TIMEOUT_MS = 12_000

        fun buildPlayer(context: Context, looper: Looper): ExoPlayer {
            val http = DefaultHttpDataSource.Factory()
                .setUserAgent(OkHttpRadioHttp.USER_AGENT)
                .setConnectTimeoutMs(CONNECT_TIMEOUT_MS)
                .setReadTimeoutMs(READ_TIMEOUT_MS)
                // A secure stream must never be redirected to cleartext.
                .setAllowCrossProtocolRedirects(false)
                // Needed for Icecast/Shoutcast to interleave StreamTitle.
                .setDefaultRequestProperties(mapOf("Icy-MetaData" to "1"))

            val mediaSourceFactory = DefaultMediaSourceFactory(
                HttpsOnlyDataSourceFactory(http),
            ).setLoadErrorHandlingPolicy(
                // Exactly one retry loop lives in RadioBackend.
                DefaultLoadErrorHandlingPolicy(0),
            )

            return ExoPlayer.Builder(context)
                .setLooper(looper)
                .setMediaSourceFactory(mediaSourceFactory)
                .setLoadControl(RadioBuffering.loadControl())
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build()
                .apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(C.USAGE_MEDIA)
                            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                            .build(),
                        true,
                    )
                    setHandleAudioBecomingNoisy(true)
                    repeatMode = Player.REPEAT_MODE_OFF
                    shuffleModeEnabled = false
                }
        }
    }
}
