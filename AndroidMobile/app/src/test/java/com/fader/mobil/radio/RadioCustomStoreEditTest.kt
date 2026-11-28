package com.fader.mobil.radio

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.fader.mobil.data.FavoritesStore
import org.junit.Assert.assertEquals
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
class RadioCustomStoreEditTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        RadioCustomStore.clear(context)
        FavoritesStore.clear(context)
    }

    @Test
    fun customStationKeepsOptionalIdentityFields() {
        val added = RadioCustomStore.add(
            context,
            name = "My Jazz",
            url = "https://stream.example.com/jazz",
            logoUrl = "https://cdn.example.com/jazz.png",
            country = "Romania",
            genre = "jazz, smooth",
            description = "A test station",
        )
        assertNotNull(added)
        assertEquals("https://cdn.example.com/jazz.png", added!!.faviconUrl)
        assertEquals("Romania", added.countryName)
        assertEquals(listOf("jazz", "smooth"), added.tags)
        assertEquals("A test station", added.description)
        assertEquals(1, RadioCustomStore.all(context).size)
    }

    @Test
    fun customStationCanBeEditedInPlace() {
        val added = RadioCustomStore.add(context, "Old", "https://stream.example.com/old")!!
        val updated = RadioCustomStore.update(
            context,
            added.id,
            name = "New",
            url = "https://stream.example.com/new",
            logoUrl = null,
            country = "France",
            genre = "pop",
            description = "edited",
        )
        assertNotNull(updated)
        val all = RadioCustomStore.all(context)
        assertEquals(1, all.size)
        assertEquals("New", all.single().name)
        assertEquals("https://stream.example.com/new", all.single().url)
        assertEquals("France", all.single().countryName)
    }

    @Test
    fun updateRejectsDuplicateUrlAndInvalidScheme() {
        RadioCustomStore.add(context, "One", "https://stream.example.com/one")
        val two = RadioCustomStore.add(context, "Two", "https://stream.example.com/two")!!

        assertNull(
            RadioCustomStore.update(
                context, two.id, "Two", "https://stream.example.com/one", null, "", "", "",
            ),
        )
        assertNull(
            RadioCustomStore.update(
                context, two.id, "Two", "http://stream.example.com/two", null, "", "", "",
            ),
        )
        assertEquals("https://stream.example.com/two", RadioCustomStore.all(context)
            .first { it.id == two.id }.url)
    }

    @Test
    fun customStationCanBeDeleted() {
        val added = RadioCustomStore.add(context, "Gone", "https://stream.example.com/gone")!!
        RadioCustomStore.remove(context, added.id)
        assertTrue(RadioCustomStore.all(context).isEmpty())
    }

    @Test
    fun customStationNeverTouchesMusicFavorites() {
        RadioCustomStore.add(context, "Radio", "https://stream.example.com/radio")
        assertTrue(FavoritesStore.all(context).isEmpty())
    }
}
