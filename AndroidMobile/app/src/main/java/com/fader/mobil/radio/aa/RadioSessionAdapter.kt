package com.fader.mobil.radio.aa

import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.fader.mobil.core.ActivePlaybackState
import com.fader.mobil.core.PlaybackSource
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Media3 Player for the car session while Radio owns playback.
 *
 * It does not own a player: the RadioBackend keeps playing through the same
 * PlaybackCoordinator as the phone. This adapter only exposes state, the frozen
 * active station list and transport commands, so Android Auto and the phone
 * always see the same station, metadata and next/previous order.
 */
@UnstableApi
class RadioSessionAdapter(
    private val bridge: RadioAaBridge,
) : SimpleBasePlayer(Looper.getMainLooper()) {

    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    private var ticking = false

    private val ticker = object : Runnable {
        override fun run() {
            if (!ticking) return
            invalidateState()
            handler.postDelayed(this, 500)
        }
    }

    init {
        resumeTicker()
    }

    /** Detached-from-session work stops when Music owns playback. */
    @Synchronized
    fun pauseTicker() {
        ticking = false
        handler.removeCallbacks(ticker)
    }

    @Synchronized
    fun resumeTicker() {
        if (ticking) return
        ticking = true
        handler.removeCallbacks(ticker)
        handler.postDelayed(ticker, 500)
    }

    private val commands: Player.Commands = Player.Commands.Builder()
        .addAllCommands()
        .remove(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
        .remove(Player.COMMAND_SET_SHUFFLE_MODE)
        .remove(Player.COMMAND_SET_REPEAT_MODE)
        .build()

    override fun getState(): State {
        val snapshot = bridge.snapshot()
        // Radio was explicitly stopped: the car must show an empty, stopped
        // player instead of falling back to stale Music metadata.
        if (snapshot?.source == PlaybackSource.NONE) {
            return State.Builder()
                .setAvailableCommands(commands)
                .setPlaylist(emptyList())
                .setPlaybackState(Player.STATE_IDLE)
                .setPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .setRepeatMode(Player.REPEAT_MODE_OFF)
                .setShuffleModeEnabled(false)
                .build()
        }
        val list = bridge.activeList()
        val stations = list?.stations.orEmpty()
        val index = if (stations.isEmpty()) {
            0
        } else {
            (list?.index ?: 0).coerceIn(0, stations.lastIndex)
        }
        val radioActive = snapshot?.source == PlaybackSource.RADIO
        val playlist = stations.mapIndexed { position, station ->
            val current = position == index
            val metadata = if (current) {
                RadioAaMedia.currentMetadata(station, snapshot?.title, snapshot?.artist)
            } else {
                RadioAaMedia.item(station, null).mediaMetadata
            }
            MediaItemData.Builder(position)
                .setMediaItem(RadioAaMedia.item(station, null))
                .setMediaMetadata(metadata)
                .setDurationUs(C.TIME_UNSET)
                .setIsSeekable(false)
                .setIsDynamic(true)
                .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().build())
                .build()
        }
        val error = radioActive && snapshot?.state == ActivePlaybackState.ERROR
        val builder = State.Builder()
            .setAvailableCommands(commands)
            .setPlaylist(playlist)
            .setCurrentMediaItemIndex(index)
            .setContentPositionMs(0)
            .setPlaybackState(
                when {
                    // SimpleBasePlayer only accepts a player error in IDLE.
                    error || stations.isEmpty() -> Player.STATE_IDLE
                    else -> Player.STATE_READY
                },
            )
            .setPlayWhenReady(
                radioActive && snapshot?.isPlaying == true,
                Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST,
            )
            .setIsLoading(radioActive && snapshot?.isBuffering == true)
            .setRepeatMode(Player.REPEAT_MODE_OFF)
            .setShuffleModeEnabled(false)
        if (error) {
            builder.setPlayerError(
                PlaybackException(
                    "radio station unavailable",
                    null,
                    PlaybackException.ERROR_CODE_UNSPECIFIED,
                ),
            )
        }
        return builder.build()
    }

    // Playback is started by FaderMediaService.onSetMediaItems through the
    // coordinator; the session only mirrors the resulting state.
    override fun handleSetMediaItems(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<*> = Futures.immediateFuture(null)

    override fun handleAddMediaItems(
        index: Int,
        mediaItems: List<MediaItem>,
    ): ListenableFuture<*> = Futures.immediateFuture(null)

    override fun handleReplaceMediaItems(
        fromIndex: Int,
        toIndex: Int,
        mediaItems: List<MediaItem>,
    ): ListenableFuture<*> = Futures.immediateFuture(null)

    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> =
        Futures.immediateFuture(null)

    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateFuture(null)

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady) {
            // Do not let the car resurrect Music through the radio adapter.
            if (bridge.snapshot()?.source == PlaybackSource.RADIO) bridge.play()
        } else {
            bridge.pause()
        }
        invalidateState()
        return Futures.immediateFuture(null)
    }

    override fun handleStop(): ListenableFuture<*> {
        bridge.stop()
        invalidateState()
        return Futures.immediateFuture(null)
    }

    override fun handleSeek(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int,
    ): ListenableFuture<*> {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_NEXT,
            -> bridge.next()

            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            -> bridge.previous()

            else -> {
                val list = bridge.activeList()
                if (list != null && mediaItemIndex in list.stations.indices) {
                    bridge.playList(list.stations, mediaItemIndex, list.title, list.origin)
                }
            }
        }
        invalidateState()
        return Futures.immediateFuture(null)
    }

    // Radio never has shuffle/repeat; ignore host attempts instead of failing.
    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> =
        Futures.immediateFuture(null)

    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> =
        Futures.immediateFuture(null)

    override fun handleRelease(): ListenableFuture<*> {
        pauseTicker()
        return Futures.immediateFuture(null)
    }
}
