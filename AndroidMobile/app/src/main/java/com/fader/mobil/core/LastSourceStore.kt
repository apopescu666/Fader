package com.fader.mobil.core

import android.content.Context

/**
 * Which source the user was listening to when the app last changed source.
 * It complements the two session stores: even if a session file is missing, a
 * cold start must not silently replace Radio with an older Music folder.
 */
object LastSourceStore {

    const val RADIO = "radio"
    const val MUSIC = "music"
    const val NONE = "none"
    const val STOPPED = "stopped"

    private const val PREFS = "fader_last_source"
    private const val KEY = "source"

    fun load(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, NONE)
            ?: NONE

    fun save(context: Context, source: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, source)
            .apply()
    }
}
