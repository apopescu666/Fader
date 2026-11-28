package com.fader.mobil.radio

import com.fader.mobil.core.ActivePlaybackState
import com.fader.mobil.core.PlaybackCoordinator
import com.fader.mobil.core.PlaybackSource

/** Where the active station list came from (used for history/UI labels). */
enum class RadioListOrigin {
    FAVORITES,
    RECENT,
    POPULAR,
    COUNTRY,
    GENRE,
    LANGUAGE,
    SEARCH,
    CUSTOM,
    OTHER,
}

/** A frozen snapshot of the list Next/Previous walk. */
data class ActiveRadioList(
    val title: String,
    val origin: RadioListOrigin,
    val stations: List<RadioStation>,
    val index: Int,
) {
    val station: RadioStation? get() = stations.getOrNull(index)
}

/**
 * Owns the active radio station list and drives station changes through the
 * PlaybackCoordinator (never directly through RadioBackend).
 *
 * The list is copied on play, so later filtering, pagination, favorite changes
 * or browsing do not reorder what Next/Previous will play.
 */
class RadioPlaybackController(
    private val coordinator: PlaybackCoordinator,
    private val onListChanged: (ActiveRadioList?) -> Unit = {},
    private val onPlayed: (RadioStation) -> Unit = {},
) {

    private var active: ActiveRadioList? = null
    private var recorded = false

    private val watcher: () -> Unit = { onCoordinatorChanged() }

    init {
        coordinator.addListener(watcher)
    }

    val current: ActiveRadioList? get() = active

    val currentStation: RadioStation? get() = active?.station

    val canNext: Boolean
        get() {
            val list = active ?: return false
            return coordinator.snapshot().source == PlaybackSource.RADIO &&
                list.index < list.stations.lastIndex
        }

    val canPrevious: Boolean
        get() {
            val list = active ?: return false
            return coordinator.snapshot().source == PlaybackSource.RADIO && list.index > 0
        }

    /** Explicit user action: starts [index] from a frozen copy of [stations]. */
    fun play(
        stations: List<RadioStation>,
        index: Int,
        title: String,
        origin: RadioListOrigin,
    ): Boolean {
        if (stations.isEmpty()) return false
        val safeIndex = index.coerceIn(0, stations.lastIndex)
        val snapshot = stations.toList()
        active = ActiveRadioList(title, origin, snapshot, safeIndex)
        recorded = false
        val started = coordinator.startRadio(snapshot[safeIndex])
        if (started) onListChanged(active)
        return started
    }

    /** Next station in the frozen list; no wrap at the end. */
    fun next(): Boolean {
        val list = active ?: return false
        if (coordinator.snapshot().source != PlaybackSource.RADIO) return false
        if (list.index >= list.stations.lastIndex) return false
        return playIndex(list, list.index + 1)
    }

    /** Previous station in the frozen list; no wrap at the start. */
    fun previous(): Boolean {
        val list = active ?: return false
        if (coordinator.snapshot().source != PlaybackSource.RADIO) return false
        if (list.index <= 0) return false
        return playIndex(list, list.index - 1)
    }

    /**
     * Replaces a station in the frozen active list after an edit. Playback is
     * not restarted: the new URL takes effect the next time the station starts.
     */
    fun updateStation(station: RadioStation) {
        val list = active ?: return
        val index = list.stations.indexOfFirst { it.id == station.id }
        if (index < 0) return
        val stations = list.stations.toMutableList().also { it[index] = station }
        active = list.copy(stations = stations)
        onListChanged(active)
    }

    /** Drops the frozen list when the car explicitly switches to Music. */
    fun clearActiveList() {
        active = null
        recorded = false
        onListChanged(null)
    }

    /** Stops radio only; music is never touched by the radio controller. */
    fun stop() {
        if (coordinator.snapshot().source == PlaybackSource.RADIO) coordinator.stop()
    }

    fun release() {
        coordinator.removeListener(watcher)
    }

    private fun playIndex(list: ActiveRadioList, index: Int): Boolean {
        val station = list.stations.getOrNull(index) ?: return false
        active = list.copy(index = index)
        recorded = false
        val started = coordinator.startRadio(station)
        if (started) onListChanged(active)
        return started
    }

    /**
     * History is written only when the station actually reaches PLAYING, not
     * when it is merely selected or browsing it.
     */
    private fun onCoordinatorChanged() {
        val snapshot = coordinator.snapshot()
        if (snapshot.source != PlaybackSource.RADIO) return
        if (snapshot.state != ActivePlaybackState.PLAYING) return
        if (recorded) return
        val station = active?.station ?: return
        if (snapshot.stationId != station.id) return
        recorded = true
        runCatching { onPlayed(station) }
    }
}
