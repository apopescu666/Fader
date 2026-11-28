package com.fader.mobil

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SmokeTest {
    @Test
    fun applicationContextIsAvailable() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertNotNull(context)
        assertEquals("com.fader.mobil", context.packageName)
    }
}
