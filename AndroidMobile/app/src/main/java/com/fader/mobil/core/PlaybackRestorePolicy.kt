package com.fader.mobil.core

/**
 * Explicit Stop is user intent, not a crash: a cold UI start must not restore
 * Radio or Music after it. Pause keeps the source marker, so it still restores.
 */
object PlaybackRestorePolicy {

    fun shouldRestoreOnUiStart(lastSource: String): Boolean =
        lastSource != LastSourceStore.STOPPED
}
