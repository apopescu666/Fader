package com.fader.mobil.radio

import android.content.Context

/**
 * Radio favorites, stored apart from the music favorites.
 *
 * The whole station is persisted (name, stream URL, logo, country, tags), so a
 * favorite stays playable and visible when the Radio Browser directory is
 * unreachable.
 */
object RadioFavoritesStore {

    private const val PREFS = "fader_radio_favorites"
    private const val KEY = "items"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(context: Context): List<RadioStation> =
        RadioStation.decodeList(prefs(context).getString(KEY, null))

    fun isFavorite(context: Context, id: String): Boolean = all(context).any { it.id == id }

    /** Adds or removes the station; returns true when it is now a favorite. */
    fun toggle(context: Context, station: RadioStation): Boolean {
        val items = all(context).toMutableList()
        val index = items.indexOfFirst { it.id == station.id }
        val nowFavorite = index < 0
        if (nowFavorite) items.add(station) else items.removeAt(index)
        save(context, items)
        return nowFavorite
    }

    fun addAll(context: Context, stations: List<RadioStation>) {
        if (stations.isEmpty()) return
        val items = all(context).toMutableList()
        val known = items.mapTo(HashSet()) { it.id }
        stations.forEach { station -> if (known.add(station.id)) items.add(station) }
        save(context, items)
    }

    /** Updates an existing favorite in place, keeping its position. */
    fun replace(context: Context, station: RadioStation) {
        val items = all(context).toMutableList()
        val index = items.indexOfFirst { it.id == station.id }
        if (index < 0) return
        items[index] = station
        save(context, items)
    }

    fun remove(context: Context, id: String) {
        save(context, all(context).filterNot { it.id == id })
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY).apply()
        RadioChangeNotifier.notifyChanged()
    }

    private fun save(context: Context, items: List<RadioStation>) {
        prefs(context).edit()
            .putString(KEY, RadioStation.encodeList(items))
            .apply()
        RadioChangeNotifier.notifyChanged()
    }
}
