package com.fader.mobil.radio

import java.util.concurrent.CopyOnWriteArrayList

/**
 * Change signal for radio data that can be shown in more than one surface
 * (phone list, mini-player, Android Auto). The stores own the data; this only
 * tells listeners to re-read. Listeners are invoked on the calling thread.
 */
object RadioChangeNotifier {

    fun interface Listener {
        fun onRadioChanged()
    }

    private val listeners = CopyOnWriteArrayList<Listener>()

    fun addListener(listener: Listener) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun notifyChanged() {
        listeners.toList().forEach { listener ->
            runCatching { listener.onRadioChanged() }
        }
    }

    internal fun clearListeners() {
        listeners.clear()
    }
}
