package com.fader.mobil.radio

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Last radio station list, so a cold start can put the station back on. */
data class RadioSession(
    val title: String,
    val origin: RadioListOrigin,
    val stations: List<RadioStation>,
    val index: Int,
)

/**
 * Separate from the music session preferences: Radio must never overwrite the
 * saved music queue, and Music must never be restored as a station.
 */
object RadioSessionStore {

    private const val PREFS = "fader_radio_session"
    private const val KEY = "session"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun save(context: Context, list: ActiveRadioList) {
        if (list.stations.isEmpty()) return
        val json = JSONObject().apply {
            put("title", list.title)
            put("origin", list.origin.name)
            put("index", list.index.coerceIn(0, list.stations.lastIndex))
            put("stations", JSONArray().apply {
                list.stations.forEach { put(it.toStoreJson()) }
            })
        }
        prefs(context).edit().putString(KEY, json.toString()).apply()
        android.util.Log.i("FaderRadio", "session saved: ${list.title} (${list.stations.size} stations, index ${list.index})")
    }

    fun load(context: Context): RadioSession? {
        val session = runCatching {
        val raw = prefs(context).getString(KEY, null) ?: return null
        val json = JSONObject(raw)
        val array = json.optJSONArray("stations") ?: return null
        val stations = (0 until array.length()).mapNotNull { i ->
            array.optJSONObject(i)?.let(RadioStation::fromStoreJson)
        }
        if (stations.isEmpty()) return null
        RadioSession(
            title = json.optString("title", "Radio"),
            origin = runCatching {
                RadioListOrigin.valueOf(json.optString("origin"))
            }.getOrDefault(RadioListOrigin.OTHER),
            stations = stations,
            index = json.optInt("index", 0).coerceIn(0, stations.lastIndex),
        )
        }.getOrNull()
        android.util.Log.i(
            "FaderRadio",
            if (session == null) "session empty" else
                "session loaded: ${session.title} (${session.stations.size} stations, index ${session.index})",
        )
        return session
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY).apply()
        android.util.Log.i("FaderRadio", "session cleared")
    }
}
