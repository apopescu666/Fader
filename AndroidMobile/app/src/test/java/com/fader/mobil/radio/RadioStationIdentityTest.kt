package com.fader.mobil.radio

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.fader.mobil.data.FavoritesStore
import com.fader.mobil.data.PlaybackSessionStore
import com.fader.mobil.data.SessionTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
class RadioStationIdentityTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        RadioCustomStore.clear(context)
        RadioFavoritesStore.clear(context)
        RadioHistoryStore.clear(context)
    }

    private fun add(
        name: String,
        url: String,
        logo: String? = null,
        country: String = "",
        genre: String = "",
        description: String = "",
    ) = RadioCustomStore.add(context, name, url, logo, country, genre, description)!!

    @Test
    fun editingTheUrlKeepsTheStationIdAndSyncsFavoritesAndHistory() {
        val station = add("Station", "https://stream.example.com/one", logo = "https://cdn.example.com/one.png")
        RadioFavoritesStore.addAll(context, listOf(station))
        RadioHistoryStore.record(context, station)

        val edited = RadioCustomStore.update(
            context,
            station.id,
            name = "Station Renamed",
            url = "https://stream.example.com/two",
            logoUrl = "https://cdn.example.com/two.png",
            country = "Romania",
            genre = "jazz, soul",
            description = "edited",
        )!!

        assertEquals("identity must not change", station.id, edited.id)
        assertEquals("https://stream.example.com/two", edited.url)
        assertEquals("Station Renamed", edited.name)
        assertEquals("https://cdn.example.com/two.png", edited.faviconUrl)
        assertEquals(listOf("jazz", "soul"), edited.tags)

        val favorite = RadioFavoritesStore.all(context).single()
        assertEquals(station.id, favorite.id)
        assertEquals("https://stream.example.com/two", favorite.url)
        assertEquals("Station Renamed", favorite.name)

        val history = RadioHistoryStore.all(context).single()
        assertEquals(station.id, history.id)
        assertEquals("https://stream.example.com/two", history.url)
    }

    @Test
    fun editingTheNameKeepsTheId() {
        val station = add("Old name", "https://stream.example.com/name")
        val edited = RadioCustomStore.update(
            context, station.id, "New name", station.url, null, "", "", "",
        )!!
        assertEquals(station.id, edited.id)
        assertEquals("New name", edited.name)
    }

    @Test
    fun favoritesAndHistoryKeepTheirOrder() {
        val a = add("A", "https://stream.example.com/a")
        val b = add("B", "https://stream.example.com/b")
        val c = add("C", "https://stream.example.com/c")
        RadioFavoritesStore.addAll(context, listOf(a, b, c))
        RadioHistoryStore.record(context, a)
        RadioHistoryStore.record(context, b)
        RadioHistoryStore.record(context, c)

        RadioCustomStore.update(
            context, b.id, "B edited", "https://stream.example.com/b2", null, "", "", "",
        )

        assertEquals(listOf(a.id, b.id, c.id), RadioFavoritesStore.all(context).map { it.id })
        assertEquals(listOf(c.id, b.id, a.id), RadioHistoryStore.all(context).map { it.id })
        assertEquals(
            "https://stream.example.com/b2",
            RadioFavoritesStore.all(context).first { it.id == b.id }.url,
        )
    }

    @Test
    fun editedStationSurvivesAReload() {
        val station = add("Persisted", "https://stream.example.com/p1")
        RadioFavoritesStore.addAll(context, listOf(station))
        RadioCustomStore.update(
            context, station.id, "Persisted", "https://stream.example.com/p2", null, "", "", "",
        )

        // Fresh reads of the same persistent stores (equivalent to a restart).
        val custom = RadioCustomStore.all(context).single()
        val favorite = RadioFavoritesStore.all(context).single()
        assertEquals(station.id, custom.id)
        assertEquals("https://stream.example.com/p2", custom.url)
        assertEquals("https://stream.example.com/p2", favorite.url)
    }

    @Test
    fun editingToAnotherCustomStationUrlIsRejected() {
        val a = add("A", "https://stream.example.com/a")
        val b = add("B", "https://stream.example.com/b")
        RadioFavoritesStore.addAll(context, listOf(b))

        assertNull(
            RadioCustomStore.update(
                context, b.id, "B", a.url, null, "", "", "",
            ),
        )
        assertEquals("https://stream.example.com/b", RadioCustomStore.all(context).first { it.id == b.id }.url)
        assertEquals("https://stream.example.com/b", RadioFavoritesStore.all(context).single().url)
    }

    @Test
    fun addingTheOldUrlAfterAnEditDoesNotCollide() {
        val station = add("A", "https://stream.example.com/one")
        RadioCustomStore.update(
            context, station.id, "A", "https://stream.example.com/two", null, "", "", "",
        )

        val reused = add("B", "https://stream.example.com/one")

        assertNotEquals(station.id, reused.id)
        assertEquals(2, RadioCustomStore.all(context).size)
        assertEquals(station.id, RadioCustomStore.all(context).first { it.url.endsWith("/two") }.id)
    }

    @Test
    fun deletingAnEditedStationLeavesSelfContainedFavorites() {
        val station = add("A", "https://stream.example.com/one")
        RadioFavoritesStore.addAll(context, listOf(station))
        val edited = RadioCustomStore.update(
            context, station.id, "A", "https://stream.example.com/two", null, "", "", "",
        )!!
        RadioCustomStore.remove(context, station.id)

        assertTrue(RadioCustomStore.all(context).isEmpty())
        val favorite = RadioFavoritesStore.all(context).single()
        assertEquals(edited.id, favorite.id)
        assertEquals("https://stream.example.com/two", favorite.url)
        assertTrue(favorite.playable)
    }

    @Test
    fun musicFavoritesAndSessionStayUntouched() {
        PlaybackSessionStore.saveQueue(
            context,
            "/music",
            "Music",
            false,
            listOf(SessionTrack("/music/song.mp3", "Song", "Artist", false)),
        )
        PlaybackSessionStore.savePosition(context, 0, 42_000)
        val before = PlaybackSessionStore.load(context)

        val station = add("A", "https://stream.example.com/a")
        RadioFavoritesStore.addAll(context, listOf(station))
        RadioCustomStore.update(
            context, station.id, "A", "https://stream.example.com/b", null, "", "", "",
        )

        assertTrue(FavoritesStore.all(context).isEmpty())
        assertEquals(before, PlaybackSessionStore.load(context))
        assertNotNull(before)
    }
}
