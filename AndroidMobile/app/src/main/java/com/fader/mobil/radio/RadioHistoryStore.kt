package com.fader.mobil.radio

import android.content.Context

/**
 * Recently played stations, newest first, bounded to [MAX_ITEMS].
 * Kept apart from the music history and from the music queue.
 */
object RadioHistoryStore {

    private const val PREFS = "fader_radio_recent"
    private const val KEY = "items"
    private const val MAX_ITEMS = 50

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(context: Context): List<RadioStation> =
        RadioStation.decodeList(prefs(context).getString(KEY, null))

    /** Moves the station to the front and drops the oldest entries. */
    fun record(context: Context, station: RadioStation) {
        val items = all(context).filterNot { it.id == station.id }
        val updated = (listOf(station) + items).take(MAX_ITEMS)
        prefs(context).edit()
            .putString(KEY, RadioStation.encodeList(updated))
            .apply()
        RadioChangeNotifier.notifyChanged()
    }

    /** Updates an existing history entry in place, keeping its position. */
    fun replace(context: Context, station: RadioStation) {
        val items = all(context).toMutableList()
        val index = items.indexOfFirst { it.id == station.id }
        if (index < 0) return
        items[index] = station
        prefs(context).edit()
            .putString(KEY, RadioStation.encodeList(items))
            .apply()
        RadioChangeNotifier.notifyChanged()
    }

    /** Removes only the given station ids; order of the rest is preserved. */
    fun remove(context: Context, ids: Set<String>) {
        if (ids.isEmpty()) return
        val items = all(context)
        val updated = items.filterNot { it.id in ids }
        if (updated.size == items.size) return
        prefs(context).edit()
            .putString(KEY, RadioStation.encodeList(updated))
            .apply()
        RadioChangeNotifier.notifyChanged()
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY).apply()
        RadioChangeNotifier.notifyChanged()
    }
}
