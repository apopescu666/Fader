package com.fader.mobil.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LastSourceStoreTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        LastSourceStore.save(context, LastSourceStore.NONE)
    }

    @Test
    fun lastSourceRoundTrips() {
        assertEquals(LastSourceStore.NONE, LastSourceStore.load(context))
        LastSourceStore.save(context, LastSourceStore.RADIO)
        assertEquals(LastSourceStore.RADIO, LastSourceStore.load(context))
        LastSourceStore.save(context, LastSourceStore.MUSIC)
        assertEquals(LastSourceStore.MUSIC, LastSourceStore.load(context))
        LastSourceStore.save(context, LastSourceStore.STOPPED)
        assertEquals(LastSourceStore.STOPPED, LastSourceStore.load(context))
    }

    @Test
    fun defaultsToNone() {
        context.getSharedPreferences("fader_last_source", Context.MODE_PRIVATE)
            .edit().clear().commit()
        assertEquals(LastSourceStore.NONE, LastSourceStore.load(context))
    }
}
