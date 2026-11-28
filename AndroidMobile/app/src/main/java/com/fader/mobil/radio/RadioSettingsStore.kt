package com.fader.mobil.radio

import android.content.Context

/**
 * Radio-only settings, in their own preference file.
 *
 * The only current option is the optional Radio Browser click report: it is a
 * privacy-relevant, opt-in action that tells the directory which station was
 * played. It is disabled by default and nothing is sent unless the user turns
 * it on (the reporting call itself is wired in a later phase).
 */
object RadioSettingsStore {

    private const val PREFS = "fader_radio_settings"
    private const val KEY_CLICK_REPORTING = "click_reporting"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun clickReporting(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CLICK_REPORTING, false)

    fun setClickReporting(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CLICK_REPORTING, enabled).apply()
        RadioChangeNotifier.notifyChanged()
    }
}
