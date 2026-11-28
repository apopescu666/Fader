package com.fader.mobil.radio

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioSessionStoreTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        RadioSessionStore.clear(context)
    }

    private fun station(id: String) = RadioStation(
        id = id,
        name = "Station $id",
        url = "https://stream.example.com/$id",
        faviconUrl = "https://cdn.example.com/$id.png",
        countryCode = "RO",
        countryName = "Romania",
        tags = listOf("jazz"),
        codec = "AAC",
        bitrateKbps = 128,
    )

    @Test
    fun lastRadioListSurvivesARestart() {
        val list = ActiveRadioList(
            title = "Favorites",
            origin = RadioListOrigin.FAVORITES,
            stations = listOf(station("a"), station("b")),
            index = 1,
        )

        RadioSessionStore.save(context, list)
        val restored = RadioSessionStore.load(context)!!

        assertEquals("Favorites", restored.title)
        assertEquals(RadioListOrigin.FAVORITES, restored.origin)
        assertEquals(listOf("a", "b"), restored.stations.map { it.id })
        assertEquals(1, restored.index)
        assertEquals("Romania", restored.stations[0].countryName)
        assertEquals("AAC", restored.stations[0].codec)
        assertEquals(128, restored.stations[0].bitrateKbps)
    }

    @Test
    fun clearRemovesTheRadioSession() {
        RadioSessionStore.save(
            context,
            ActiveRadioList("Test", RadioListOrigin.SEARCH, listOf(station("a")), 0),
        )
        RadioSessionStore.clear(context)
        assertNull(RadioSessionStore.load(context))
    }

    @Test
    fun corruptOrEmptySessionIsIgnored() {
        context.getSharedPreferences("fader_radio_session", Context.MODE_PRIVATE)
            .edit().putString("session", "{not json").commit()
        assertNull(RadioSessionStore.load(context))
    }

    @Test
    fun indexIsClampedToTheStoredList() {
        RadioSessionStore.save(
            context,
            ActiveRadioList("Test", RadioListOrigin.OTHER, listOf(station("a")), 99),
        )
        assertEquals(0, RadioSessionStore.load(context)!!.index)
    }
}
