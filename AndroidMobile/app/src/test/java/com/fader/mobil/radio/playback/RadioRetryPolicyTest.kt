package com.fader.mobil.radio.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RadioRetryPolicyTest {

    @Test
    fun backoffDoublesAndStopsAtTheCap() {
        val policy = RadioRetryPolicy()
        assertEquals(0L, policy.delayForAttempt(0))
        assertEquals(1_000L, policy.delayForAttempt(1))
        assertEquals(2_000L, policy.delayForAttempt(2))
        assertEquals(4_000L, policy.delayForAttempt(3))
        assertEquals(8_000L, policy.delayForAttempt(4))
        assertEquals(8_000L, policy.delayForAttempt(10))
    }

    @Test
    fun defaultsDocumentTheBounds() {
        val policy = RadioRetryPolicy()
        assertEquals(3, policy.maxAttempts)
        assertEquals(30_000L, policy.stablePlaybackMs)
        assertEquals(20_000L, policy.connectTimeoutMs)
    }

    @Test
    fun invalidConfigurationIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            RadioRetryPolicy(maxAttempts = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            RadioRetryPolicy(baseDelayMs = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            RadioRetryPolicy(baseDelayMs = 5_000, maxDelayMs = 1_000)
        }
        assertThrows(IllegalArgumentException::class.java) {
            RadioRetryPolicy(connectTimeoutMs = 0)
        }
    }
}
