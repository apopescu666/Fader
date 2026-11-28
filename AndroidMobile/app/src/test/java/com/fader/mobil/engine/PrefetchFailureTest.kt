package com.fader.mobil.engine

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * A prefetch that hits a NAS/auth error must never surface as an uncaught
 * exception: it is a background optimisation, not a playback failure.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrefetchFailureTest {

    private lateinit var context: Context
    private lateinit var server: HttpServer

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/track.mp3") { exchange ->
            exchange.sendResponseHeaders(401, -1)
            exchange.close()
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun prefetchDoesNotCrashOnHttp401() {
        val failures = AtomicInteger()
        val seen = CountDownLatch(1)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, _ ->
            failures.incrementAndGet()
            seen.countDown()
        }
        try {
            AudioDecoder.prefetch(
                context,
                AudioSource(
                    url = "http://127.0.0.1:${server.address.port}/track.mp3",
                    remote = true,
                ),
            )
            seen.await(3, TimeUnit.SECONDS)
            assertEquals("prefetch must swallow download errors", 0, failures.get())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
    }
}
