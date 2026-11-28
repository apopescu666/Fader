package com.fader.mobil.radio.playback.testutil

import com.fader.mobil.radio.playback.RadioCancelable
import com.fader.mobil.radio.playback.RadioScheduler

/**
 * Deterministic scheduler: nothing runs until the test advances virtual time.
 * Tasks run in (due time, submission) order, exactly once.
 */
class ManualScheduler : RadioScheduler {

    private data class Task(val at: Long, val order: Long, val action: () -> Unit)

    private val tasks = mutableListOf<Task>()
    private var now = 0L
    private var order = 0L

    val currentTimeMs: Long get() = synchronized(tasks) { now }

    val pending: Int get() = synchronized(tasks) { tasks.size }

    override fun schedule(delayMs: Long, task: () -> Unit): RadioCancelable {
        val scheduled = Task(
            at = currentTimeMs + delayMs.coerceAtLeast(0L),
            order = synchronized(tasks) { order++ },
            action = task,
        )
        synchronized(tasks) { tasks += scheduled }
        return RadioCancelable {
            synchronized(tasks) { tasks.removeAll { it === scheduled } }
        }
    }

    /** Advances virtual time, running every task due up to the new instant. */
    fun advanceBy(millis: Long) {
        val target = currentTimeMs + millis
        while (true) {
            val next = synchronized(tasks) {
                tasks.filter { it.at <= target }
                    .minWithOrNull(compareBy<Task>({ it.at }, { it.order }))
                    ?.also { tasks.remove(it) }
            } ?: break
            synchronized(tasks) { now = next.at }
            next.action()
        }
        synchronized(tasks) { now = target }
    }
}
