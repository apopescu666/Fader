package com.fader.mobil.core

import android.content.Context
import android.content.Intent
import androidx.media3.common.Player
import com.fader.mobil.radio.ActiveRadioList
import com.fader.mobil.radio.aa.FaderRadioBridge
import com.fader.mobil.radio.aa.RadioSessionAdapter
import com.fader.mobil.radio.playback.ExoRadioTransport
import com.fader.mobil.radio.playback.MainHandlerScheduler
import com.fader.mobil.radio.playback.RadioBackend
import com.fader.mobil.radio.RadioHistoryStore
import com.fader.mobil.radio.RadioListOrigin
import com.fader.mobil.radio.RadioPlaybackController
import com.fader.mobil.radio.RadioSessionStore
import com.fader.mobil.radio.RadioStation

/**
 * Façade over [EngineBackend]: everything the UI, the foreground service and the
 * car session need, expressed as primitives and callbacks.
 */
object FaderPlayer {

    fun interface Listener {
        fun onChanged()
    }

    private val listeners = mutableListOf<Listener>()
    private var bridge: EngineBackend.Listener? = null

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var adapter: com.fader.mobil.engine.EngineAdapter? = null

    @Volatile
    private var coordinatorRef: PlaybackCoordinator? = null

    @Volatile
    private var radioControllerRef: RadioPlaybackController? = null

    @Volatile
    private var radioSessionAdapter: RadioSessionAdapter? = null

    fun init(context: Context) {
        if (bridge != null) return
        val app = context.applicationContext
        appContext = app
        EngineBackend.init(context)
        val listener = EngineBackend.Listener {
            // Android Auto starts music directly through EngineAdapter; adopt
            // that playback so the phone UI and the coordinator see it.
            if (EngineBackend.isPlayingExternal) {
                coordinatorRef?.adoptMusicPlayback()
            }
            listeners.toList().forEach { runCatching { it.onChanged() } }
        }
        bridge = listener
        EngineBackend.addListener(listener)
        buildCoordinator(app)
    }

    /**
     * Creates the source coordinator and the radio station-list controller.
     * Nothing radio-specific is initialised here: ExoPlayer is created lazily
     * by the coordinator on the first explicit radio playback.
     */
    private fun buildCoordinator(context: Context) {
        if (coordinatorRef != null) return
        val coordinator = PlaybackCoordinator(EngineMusicPort) {
            RadioBackendPort(
                RadioBackend(
                    transport = ExoRadioTransport(context),
                    scheduler = MainHandlerScheduler(),
                ),
            )
        }
        coordinator.addListener {
            // Music/stop/pause ownership changes make Radio no longer the last
            // source; the radio snapshot must not survive a music restart.
            when (coordinator.snapshot().source) {
                PlaybackSource.LOCAL_MUSIC,
                PlaybackSource.NAS_MUSIC,
                -> {
                    LastSourceStore.save(context, LastSourceStore.MUSIC)
                    runCatching { RadioSessionStore.clear(context) }
                }

                PlaybackSource.RADIO -> LastSourceStore.save(context, LastSourceStore.RADIO)
                PlaybackSource.NONE -> Unit
            }
            listeners.toList().forEach { runCatching { it.onChanged() } }
        }
        coordinatorRef = coordinator
        radioControllerRef = RadioPlaybackController(
            coordinator,
            onPlayed = { station ->
                runCatching { RadioHistoryStore.record(context, station) }
            },
            onListChanged = { list ->
                if (list == null) {
                    runCatching { RadioSessionStore.clear(context) }
                } else {
                    runCatching { RadioSessionStore.save(context, list) }
                }
            },
        )
    }

    internal fun coordinator(): PlaybackCoordinator? = coordinatorRef

    fun addListener(listener: Listener) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    // ---- transport -----------------------------------------------------

    fun toggle() {
        val current = source
        if (current == PlaybackSource.RADIO) {
            if (isPlaying) pause() else play()
            return
        }
        if (current == PlaybackSource.NONE) {
            if (EngineBackend.currentTrack() == null) return
            if (EngineBackend.engine()?.snapshot()?.playing == true) EngineBackend.pause() else play()
            return
        }
        EngineBackend.toggle()
    }

    fun play() {
        val coordinator = coordinatorRef
        if (coordinator == null) {
            EngineBackend.play()
            return
        }
        when (coordinator.snapshot().source) {
            PlaybackSource.NONE -> {
                if (EngineBackend.currentTrack() != null) {
                    coordinator.startMusic { EngineBackend.play() }
                } else {
                    EngineBackend.play()
                }
            }
            else -> coordinator.play()
        }
    }

    fun pause() {
        val coordinator = coordinatorRef
        if (coordinator != null && coordinator.snapshot().source != PlaybackSource.NONE) {
            coordinator.pause()
        } else {
            EngineBackend.pause()
        }
    }

    fun resumeRestored() = play()

    /**
     * [clearRadioSession] is false when the task is being removed: closing the
     * app must remember the last radio station for the next cold start.
     */
    fun stop(clearRadioSession: Boolean = true) {
        val wasRadio = source == PlaybackSource.RADIO
        coordinatorRef?.stop() ?: EngineBackend.stop()
        if (clearRadioSession) {
            appContext?.let {
                if (wasRadio) runCatching { RadioSessionStore.clear(it) }
                // Explicit Stop must survive a cold start / AA reconnect.
                LastSourceStore.save(it, LastSourceStore.STOPPED)
            }
        }
    }

    fun next() {
        if (isRadio) {
            radioControllerRef?.next()
            return
        }
        EngineBackend.next()
    }

    fun previous() {
        if (isRadio) {
            radioControllerRef?.previous()
            return
        }
        EngineBackend.previous()
    }

    fun seekTo(ms: Int) {
        if (isRadio) return
        EngineBackend.seekTo(ms)
    }

    val isRadio: Boolean
        get() = source == PlaybackSource.RADIO

    private val source: PlaybackSource
        get() = coordinatorRef?.snapshot()?.source ?: PlaybackSource.NONE

    val activeSnapshot: ActivePlaybackSnapshot? get() = coordinatorRef?.snapshot()

    val isPlaying: Boolean
        get() = when (source) {
            PlaybackSource.RADIO -> activeSnapshot?.isPlaying == true
            PlaybackSource.LOCAL_MUSIC, PlaybackSource.NAS_MUSIC -> EngineBackend.isPlaying
            PlaybackSource.NONE -> false
        }

    val positionMs: Int
        get() = when (source) {
            PlaybackSource.RADIO, PlaybackSource.NONE -> 0
            else -> EngineBackend.positionMs
        }

    val durationMs: Int
        get() = when (source) {
            PlaybackSource.RADIO, PlaybackSource.NONE -> 0
            else -> EngineBackend.durationMs
        }

    val currentUrl: String?
        get() = when (source) {
            PlaybackSource.RADIO -> radioControllerRef?.currentStation?.url
            PlaybackSource.NONE -> null
            else -> EngineBackend.currentUrl
        }

    val title: String?
        get() = when (source) {
            PlaybackSource.RADIO -> activeSnapshot?.title
            PlaybackSource.NONE -> null
            else -> EngineBackend.title
        }

    val artist: String?
        get() = when (source) {
            PlaybackSource.RADIO -> activeSnapshot?.artist
            PlaybackSource.NONE -> null
            else -> EngineBackend.artist
        }

    val album: String?
        get() = when (source) {
            PlaybackSource.RADIO -> activeSnapshot?.album
            PlaybackSource.NONE -> null
            else -> EngineBackend.album
        }

    val nextTitle: String?
        get() = when (source) {
            PlaybackSource.RADIO -> radioControllerRef?.current?.let { list ->
                list.stations.getOrNull(list.index + 1)?.name
            }
            PlaybackSource.NONE -> null
            else -> EngineBackend.nextTitle
        }

    val currentSize: Long get() = if (source == PlaybackSource.RADIO) 0L else EngineBackend.currentSize

    val currentName: String
        get() = when (source) {
            PlaybackSource.RADIO -> radioControllerRef?.currentStation?.name.orEmpty()
            PlaybackSource.NONE -> ""
            else -> EngineBackend.currentName
        }

    val currentStation: RadioStation? get() = radioControllerRef?.currentStation

    val activeRadioList: ActiveRadioList? get() = radioControllerRef?.current

    /** Keeps the active station list in sync after an edit, without restarting. */
    fun updateRadioStation(station: RadioStation) {
        radioControllerRef?.updateStation(station)
        refresh()
    }

    val canRadioNext: Boolean get() = radioControllerRef?.canNext == true
    val canRadioPrevious: Boolean get() = radioControllerRef?.canPrevious == true

    /** Stops Radio and returns ownership to Music before a car music tap. */
    fun prepareMusicFromCar() {
        coordinatorRef?.startMusic { }
        // Make the MediaSession hand over to the music adapter even when there
        // is no preserved music queue (source would otherwise be NONE).
        radioControllerRef?.clearActiveList()
        appContext?.let { LastSourceStore.save(it, LastSourceStore.MUSIC) }
    }

    /** Explicit radio playback: copies the station list and starts it. */
    fun playRadio(
        stations: List<RadioStation>,
        index: Int,
        title: String,
        origin: RadioListOrigin,
    ): Boolean {
        val controller = radioControllerRef ?: return false
        appContext?.let { LastSourceStore.save(it, LastSourceStore.RADIO) }
        val started = controller.play(stations, index, title, origin)
        if (started) {
            // Defensive checkpoint: the controller also reports list changes,
            // but the last explicit station must survive even if a later
            // callback is lost during service teardown.
            appContext?.let { context ->
                radioControllerRef?.current?.let { list ->
                    runCatching { RadioSessionStore.save(context, list) }
                }
            }
            startPlaybackService()
        }
        return started
    }

    // ---- settings ------------------------------------------------------

    fun setCrossfade(seconds: Int) = EngineBackend.setCrossfade(seconds)
    fun applyCrossfade(seconds: Int) = EngineBackend.applyCrossfade(seconds)
    val crossfade: Int get() = EngineBackend.crossfade
    fun setGapless(enabled: Boolean) = EngineBackend.setGapless(enabled)

    fun setShuffle(enabled: Boolean) = EngineBackend.setShuffle(enabled)
    val shuffle: Boolean get() = EngineBackend.shuffle
    fun cycleRepeat() = EngineBackend.cycleRepeat()
    val repeatMode: Int get() = EngineBackend.repeat

    // ---- queue ---------------------------------------------------------

    fun queueEntries(): List<QueueEntry> = EngineBackend.queueSnapshot()

    fun queueSignature(): String = EngineBackend.queueSignature()

    val queueIndex: Int get() = EngineBackend.queueIndex

    fun userQueueEntries(): List<QueueEntry> = EngineBackend.userQueueSnapshot()

    fun playUserQueue(index: Int) {
        val coordinator = coordinatorRef
        if (coordinator != null) {
            coordinator.startMusic { EngineBackend.playUserQueue(index) }
        } else {
            EngineBackend.playUserQueue(index)
        }
        startPlaybackService()
    }

    fun removeUserQueueAt(index: Int) = EngineBackend.removeUserQueueAt(index)

    fun addToUserQueue(urls: List<String>) {
        urls.forEach { url ->
            if (url.isBlank()) return@forEach
            EngineBackend.addToUserQueue(trackFor(url))
        }
    }

    /** Mirrors the saved queue into the player, so playback can start from it. */
    fun setUserQueue(items: List<com.fader.mobil.data.Favorite>) {
        EngineBackend.replaceUserQueue(items.map { favorite ->
            PlayTrack(
                url = favorite.url,
                remote = favorite.remote ||
                    favorite.url.startsWith("http://") ||
                    favorite.url.startsWith("https://"),
                title = favorite.title.ifBlank {
                    RemoteLibrary.decodeName(favorite.url.substringAfterLast('/'))
                },
                artist = favorite.artist,
                album = favorite.album,
                headers = EngineBackend.headersFor(favorite.url),
            )
        })
    }

    /** Adds tracks to the queue (or right after the current one). */
    fun enqueue(urls: List<String>, playNext: Boolean) {
        addToUserQueue(urls)
    }

    private fun trackFor(url: String): PlayTrack {
        val remote = url.startsWith("http://") || url.startsWith("https://")
        val stream = if (remote) RemoteLibrary.remoteClient() else LocalLibrary.localClient()
        if (stream != null) {
            return TrackItem(
                stream,
                Entry(RemoteLibrary.decodeName(url.substringAfterLast('/')), url, false, 0, 0),
            )
                .toPlayTrack()
        }
        return PlayTrack(
            url = url,
            remote = remote,
            title = RemoteLibrary.decodeName(
                url.substringAfterLast('/').substringBeforeLast('.'),
            ),
            artist = "Unknown artist",
            album = "",
            headers = EngineBackend.headersFor(url),
        )
    }

    // ---- session / car -------------------------------------------------

    fun mediaItemForSession(
        url: String,
        artworkUri: String?,
    ): androidx.media3.common.MediaItem? = SessionItems.item(
        url, null, null, null,
        runCatching { com.fader.mobil.data.CoverProvider.uriFor(url).toString() }
            .getOrDefault(artworkUri),
    )

    fun mediaItemForSession(
        url: String,
        title: String,
        artist: String,
        album: String,
        artworkUri: String?,
        container: String? = null,
    ): androidx.media3.common.MediaItem? = SessionItems.item(
        url, title, artist, album,
        runCatching { com.fader.mobil.data.CoverProvider.uriFor(url).toString() }
            .getOrDefault(artworkUri),
        container,
    )

    fun prepareExternalQueue() = EngineBackend.prepareExternalQueue()

    fun journal(): List<String> = EngineBackend.journalSnapshot

    /** Rebuilds the saved queue and starts at the saved position. */
    fun restoreSession(
        tracks: List<com.fader.mobil.data.SessionTrack>,
        index: Int,
        positionMs: Int,
    ): Boolean {
        val plays = EngineBackend.sessionTracks(tracks)
        if (plays.isEmpty()) return false
        val coordinator = coordinatorRef
        if (coordinator == null) return EngineBackend.restoreSession(plays, index, positionMs)
        var restored = false
        coordinator.startMusic { restored = EngineBackend.restoreSession(plays, index, positionMs) }
        return restored
    }

    /** Puts the last played song back in the player, paused, after a restart. */
    fun restoreLastTrack(
        url: String,
        title: String,
        artist: String,
        album: String,
        positionMs: Int,
    ): Boolean {
        if (url.isBlank()) return false
        val track = PlayTrack(
            url = url,
            remote = url.startsWith("http://") || url.startsWith("https://"),
            title = title.ifBlank {
                RemoteLibrary.decodeName(url.substringAfterLast('/'))
            },
            artist = artist,
            album = album,
            headers = EngineBackend.headersFor(url),
        )
        val coordinator = coordinatorRef
        if (coordinator == null) return EngineBackend.restoreLastTrack(track, positionMs)
        var restored = false
        coordinator.startMusic { restored = EngineBackend.restoreLastTrack(track, positionMs) }
        return restored
    }

    fun note(message: String) = EngineBackend.note(message)

    /** Late NAS connect: fill the auth headers of the restored queue. */
    fun refreshRemoteHeaders() = EngineBackend.refreshRemoteHeaders()
    fun refresh() = EngineBackend.refresh()

    val playingExternal: Boolean get() = EngineBackend.isPlayingExternal
    val inUserQueue: Boolean get() = EngineBackend.isInUserQueue
    val currentContainer: String? get() = EngineBackend.externalContainerUrl

    fun enterCarMode() = EngineBackend.enterCarMode()
    fun resetForCarPlayback() = EngineBackend.resetForCarPlayback()
    fun exitCarMode() = EngineBackend.exitCarMode()
    val carMode: Boolean get() = EngineBackend.isCarMode

    /** The Media3 player the car session binds to (a thin view over the engine). */
    val sessionPlayer: Player?
        get() {
            if (bridge == null) return null
            if (isRadio) {
                radioSessionAdapter?.let { it.resumeTicker(); return it }
                val created = runCatching { RadioSessionAdapter(FaderRadioBridge) }.getOrNull()
                    ?: return null
                radioSessionAdapter = created
                return created
            }
            if (source == PlaybackSource.NONE && radioControllerRef?.current != null) {
                // Keep the stopped Radio adapter for an empty AA state, but do
                // not keep a 500 ms ticker alive while it is not playing.
                radioSessionAdapter?.let { it.pauseTicker(); return it }
                val created = runCatching { RadioSessionAdapter(FaderRadioBridge) }.getOrNull()
                    ?: return null
                radioSessionAdapter = created
                created.pauseTicker()
                return created
            }
            radioSessionAdapter?.pauseTicker()
            adapter?.let { return it }
            val created = runCatching { com.fader.mobil.engine.EngineAdapter() }.getOrNull() ?: return null
            adapter = created
            return created
        }

    /** Plays search hits, used by the voice command MEDIA_PLAY_FROM_SEARCH. */
    fun playSearchResults(hits: List<SearchHit>, index: Int = 0) {
        if (hits.isEmpty()) return
        TrackQueue.play(hits.map { it.remote }, hits.map { it.url }, index)
    }

    /** Keeps playback alive in the background, also when the car started it. */
    fun ensureBackgroundService() = startPlaybackService()

    /** Last engine error, cleared on the next successful load. */
    val lastError: String?
        get() = when (source) {
            PlaybackSource.RADIO -> activeSnapshot?.error
            PlaybackSource.NONE -> null
            else -> EngineBackend.lastError
        }

    fun currentArt(): ArtworkRef? {
        if (source != PlaybackSource.LOCAL_MUSIC && source != PlaybackSource.NAS_MUSIC) return null
        val url = EngineBackend.currentTrack()?.url ?: return null
        return LocalLibrary.art(url) ?: RemoteLibrary.art(url)
    }

    /** Kept for the car session: the same adapter is the Media3 player. */
    internal fun engine(): Player? = sessionPlayer

    internal fun playQueue(items: List<TrackItem>, index: Int) {
        if (items.isEmpty()) return
        val plays = items.map { it.toPlayTrack() }
        val coordinator = coordinatorRef
        if (coordinator != null) {
            coordinator.startMusic { EngineBackend.playTracks(plays, index) }
        } else {
            EngineBackend.playTracks(plays, index)
        }
        startPlaybackService()
    }

    /** Brings up the foreground media service so playback survives backgrounding. */
    private fun startPlaybackService() {
        val context = appContext ?: return
        runCatching {
            context.startForegroundService(Intent(context, com.fader.mobil.playback.PlaybackService::class.java))
        }
    }
}
