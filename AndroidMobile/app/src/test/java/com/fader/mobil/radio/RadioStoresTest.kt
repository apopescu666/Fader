package com.fader.mobil.radio

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.fader.mobil.data.FavoritesStore
import com.fader.mobil.data.PlaybackSessionStore
import com.fader.mobil.data.SettingsStore
import com.fader.mobil.data.UiState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioStoresTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        RadioFavoritesStore.clear(context)
        RadioHistoryStore.clear(context)
        RadioCustomStore.clear(context)
        RadioChangeNotifier.clearListeners()
    }

    @After
    fun tearDown() {
        RadioFavoritesStore.clear(context)
        RadioHistoryStore.clear(context)
        RadioCustomStore.clear(context)
        RadioChangeNotifier.clearListeners()
    }

    private fun station(index: Int) = RadioStation(
        id = "uuid-$index",
        name = "Station $index",
        url = "https://stream.example.com/$index",
        countryName = "Romania",
        codec = "MP3",
        bitrateKbps = 128,
    )

    @Test
    fun favoritesToggleAndPersist() {
        val first = station(1)
        assertTrue(RadioFavoritesStore.toggle(context, first))
        assertTrue(RadioFavoritesStore.isFavorite(context, first.id))
        assertEquals(1, RadioFavoritesStore.all(context).size)

        // A fresh read goes through the same preference file.
        val stored = RadioFavoritesStore.all(context).single()
        assertEquals(first.name, stored.name)
        assertEquals(first.url, stored.url)

        assertFalse(RadioFavoritesStore.toggle(context, first))
        assertTrue(RadioFavoritesStore.all(context).isEmpty())
    }

    @Test
    fun favoritesNotifyListeners() {
        var changes = 0
        RadioChangeNotifier.addListener { changes++ }
        RadioFavoritesStore.toggle(context, station(1))
        RadioFavoritesStore.toggle(context, station(2))
        assertEquals(2, changes)
    }

    @Test
    fun favoritesRemainReadableWithoutTheDirectory() {
        // No network is involved: a favorite always keeps the full station.
        RadioFavoritesStore.addAll(context, listOf(station(1), station(2)))
        val all = RadioFavoritesStore.all(context)
        assertEquals(2, all.size)
        assertTrue(all.all { it.playable })
        assertEquals("https://stream.example.com/1", all.first().url)
    }

    @Test
    fun historyIsNewestFirstAndCapped() {
        (1..55).forEach { RadioHistoryStore.record(context, station(it)) }
        val all = RadioHistoryStore.all(context)
        assertEquals(50, all.size)
        assertEquals("uuid-55", all.first().id)
        assertEquals("uuid-6", all.last().id)
    }

    @Test
    fun historyMovesARepeatedStationToTheFront() {
        RadioHistoryStore.record(context, station(1))
        RadioHistoryStore.record(context, station(2))
        RadioHistoryStore.record(context, station(1))
        val all = RadioHistoryStore.all(context)
        assertEquals(listOf("uuid-1", "uuid-2"), all.map { it.id })
    }

    @Test
    fun customStationIsValidatedPersistedAndRemovable() {
        assertNull(RadioCustomStore.add(context, "Insecure", "http://stream.example.com/live"))

        val added = RadioCustomStore.add(context, "My stream", "https://stream.example.com/live")
        assertNotNull(added)
        assertTrue(added!!.manual)
        assertTrue(added.playable)
        assertEquals(1, RadioCustomStore.all(context).size)

        assertNull(RadioCustomStore.add(context, "Duplicate", "https://stream.example.com/live"))

        RadioCustomStore.remove(context, added.id)
        assertTrue(RadioCustomStore.all(context).isEmpty())
    }

    @Test
    fun clickReportingIsOffByDefaultAndStoredSeparately() {
        assertFalse(RadioSettingsStore.clickReporting(context))
        RadioSettingsStore.setClickReporting(context, true)
        assertTrue(RadioSettingsStore.clickReporting(context))
    }

    @Test
    fun radioDataNeverTouchesMusicData() {
        RadioFavoritesStore.addAll(context, listOf(station(1)))
        RadioHistoryStore.record(context, station(1))
        RadioCustomStore.add(context, "Custom", "https://stream.example.com/custom")
        RadioSettingsStore.setClickReporting(context, true)

        assertTrue(FavoritesStore.all(context).isEmpty())
        assertNull(PlaybackSessionStore.load(context))
        assertNull(UiState.playback(context))
        assertEquals(0, SettingsStore.fade(context))
        assertFalse(SettingsStore.shuffle(context))
    }
}
