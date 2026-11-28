package com.fader.mobil.radio.playback

import android.os.Handler
import android.os.Looper

fun interface RadioCancelable {
    fun cancel()
}

/** Minimal scheduling seam: production uses the main looper, tests a manual one. */
interface RadioScheduler {
    fun schedule(delayMs: Long, task: () -> Unit): RadioCancelable
}

class MainHandlerScheduler(looper: Looper = Looper.getMainLooper()) : RadioScheduler {

    private val handler = Handler(looper)

    override fun schedule(delayMs: Long, task: () -> Unit): RadioCancelable {
        val runnable = Runnable { task() }
        handler.postDelayed(runnable, delayMs.coerceAtLeast(0L))
        return RadioCancelable { handler.removeCallbacks(runnable) }
    }
}
