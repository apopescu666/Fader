package com.fader.mobil.testutil

import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/**
 * Deterministic executor for concurrency tests: submitted tasks run only when
 * the test drains them, in submission order. No sleeps, no random scheduling.
 * It implements ExecutorService because the production fields are typed so.
 */
class PausableExecutor : ExecutorService {

    private val tasks = ArrayDeque<Runnable>()

    @Volatile
    private var shutdown = false

    override fun execute(command: Runnable) {
        if (shutdown) throw RejectedExecutionException("pausable executor is shut down")
        synchronized(tasks) { tasks.addLast(command) }
    }

    /** Runs every task queued so far, including tasks they enqueue. */
    fun drain() {
        while (true) {
            val next = synchronized(tasks) {
                if (tasks.isEmpty()) null else tasks.removeFirst()
            } ?: return
            next.run()
        }
    }

    fun runOne() {
        val next = synchronized(tasks) {
            if (tasks.isEmpty()) null else tasks.removeFirst()
        } ?: return
        next.run()
    }

    fun size(): Int = synchronized(tasks) { tasks.size }

    fun clear() {
        synchronized(tasks) { tasks.clear() }
    }

    override fun shutdown() {
        shutdown = true
    }

    override fun shutdownNow(): MutableList<Runnable> {
        shutdown = true
        synchronized(tasks) {
            val pending = tasks.toMutableList()
            tasks.clear()
            return pending
        }
    }

    override fun isShutdown(): Boolean = shutdown

    override fun isTerminated(): Boolean = shutdown && synchronized(tasks) { tasks.isEmpty() }

    override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = isTerminated()

    override fun <T : Any?> submit(task: Callable<T>): Future<T> {
        val future = FutureTask(task)
        execute(future)
        return future
    }

    override fun <T : Any?> submit(task: Runnable, result: T): Future<T> {
        val future = FutureTask(task, result)
        execute(future)
        return future
    }

    override fun submit(task: Runnable): Future<*> = submit(task, null)

    override fun <T : Any?> invokeAll(tasks: Collection<Callable<T>>): MutableList<Future<T>> =
        tasks.map { submit(it) }.toMutableList()

    override fun <T : Any?> invokeAll(
        tasks: Collection<Callable<T>>,
        timeout: Long,
        unit: TimeUnit,
    ): MutableList<Future<T>> = invokeAll(tasks)

    override fun <T : Any?> invokeAny(tasks: Collection<Callable<T>>): T =
        throw UnsupportedOperationException("not needed in tests")

    override fun <T : Any?> invokeAny(
        tasks: Collection<Callable<T>>,
        timeout: Long,
        unit: TimeUnit,
    ): T = throw UnsupportedOperationException("not needed in tests")
}
