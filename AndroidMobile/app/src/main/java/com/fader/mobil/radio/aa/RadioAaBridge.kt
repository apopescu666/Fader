package com.fader.mobil.radio.aa

import androidx.media3.common.util.UnstableApi
import com.fader.mobil.core.ActivePlaybackSnapshot
import com.fader.mobil.radio.ActiveRadioList
import com.fader.mobil.radio.RadioListOrigin
import com.fader.mobil.radio.RadioStation

/**
 * Everything the Android Auto player adapter needs from the phone playback
 * layer. Production implementation delegates to FaderPlayer; tests fake it.
 */
interface RadioAaBridge {
    fun snapshot(): ActivePlaybackSnapshot?
    fun activeList(): ActiveRadioList?
    fun playList(stations: List<RadioStation>, index: Int, title: String, origin: RadioListOrigin)
    fun play()
    fun pause()
    fun next()
    fun previous()
    fun stop()
}

/** Production bridge: the same coordinator/controller used by the phone. */
@UnstableApi
object FaderRadioBridge : RadioAaBridge {

    override fun snapshot(): ActivePlaybackSnapshot? =
        com.fader.mobil.core.FaderPlayer.activeSnapshot

    override fun activeList(): ActiveRadioList? =
        com.fader.mobil.core.FaderPlayer.activeRadioList

    override fun playList(
        stations: List<RadioStation>,
        index: Int,
        title: String,
        origin: RadioListOrigin,
    ) {
        com.fader.mobil.core.FaderPlayer.playRadio(stations, index, title, origin)
    }

    override fun play() = com.fader.mobil.core.FaderPlayer.play()

    override fun pause() = com.fader.mobil.core.FaderPlayer.pause()

    override fun next() = com.fader.mobil.core.FaderPlayer.next()

    override fun previous() = com.fader.mobil.core.FaderPlayer.previous()

    override fun stop() = com.fader.mobil.core.FaderPlayer.stop()
}
