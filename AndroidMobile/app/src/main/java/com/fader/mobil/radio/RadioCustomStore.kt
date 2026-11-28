package com.fader.mobil.radio

import android.content.Context

/**
 * Manual stations: streams the Radio Browser directory does not list.
 * URLs are validated HTTPS-only before they are stored.
 */
object RadioCustomStore {

    private const val PREFS = "fader_radio_custom"
    private const val KEY = "items"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(context: Context): List<RadioStation> =
        RadioStation.decodeList(prefs(context).getString(KEY, null))

    /** Adds a station with only a name and an HTTPS URL. */
    fun add(context: Context, name: String, url: String): RadioStation? =
        add(context, name, url, logoUrl = null, country = "", genre = "", description = "")

    /**
     * Adds a station by name and stream URL plus optional identity fields.
     * Returns null for an unsafe URL, a blank name/URL or a duplicate URL.
     */
    fun add(
        context: Context,
        name: String,
        url: String,
        logoUrl: String?,
        country: String,
        genre: String,
        description: String,
    ): RadioStation? {
        val tags = genre.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val station = RadioStation.manual(
            name = name,
            url = url,
            faviconUrl = logoUrl,
            countryName = country,
            tags = tags,
            description = description,
        ) ?: return null
        val items = all(context)
        if (items.any { it.url.equals(station.url, ignoreCase = true) }) return null
        // A previous edit keeps its old URL-derived id, so adding the old URL
        // back could collide. Give the new station a unique stable id instead.
        val unique = if (items.any { it.id == station.id }) {
            var suffix = 2
            var candidate = station
            while (items.any { it.id == candidate.id }) {
                candidate = station.copy(id = station.id + "#$suffix")
                suffix++
            }
            candidate
        } else {
            station
        }
        save(context, items + unique)
        return unique
    }

    /** Edits a custom station in place. A new URL creates a new stable id. */
    fun update(
        context: Context,
        id: String,
        name: String,
        url: String,
        logoUrl: String?,
        country: String,
        genre: String,
        description: String,
    ): RadioStation? {
        val items = all(context).toMutableList()
        val index = items.indexOfFirst { it.id == id }
        if (index < 0) return null
        val existing = items[index]
        val tags = genre.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val edited = RadioStation.manual(
            name = name,
            url = url,
            faviconUrl = logoUrl,
            countryName = country,
            tags = tags,
            description = description,
        ) ?: return null
        if (items.any { it.id != id && it.url.equals(edited.url, ignoreCase = true) }) {
            return null
        }
        // Keep the existing logical identity: a URL change must not create a
        // new station id. Favorites/history are updated in place by id.
        val updated = edited.copy(id = existing.id)
        items[index] = updated
        save(context, items)
        RadioFavoritesStore.replace(context, updated)
        RadioHistoryStore.replace(context, updated)
        return updated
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
