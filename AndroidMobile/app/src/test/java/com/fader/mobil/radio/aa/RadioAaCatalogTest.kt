package com.fader.mobil.radio.aa

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.fader.mobil.radio.RadioBrowserClient
import com.fader.mobil.radio.RadioFavoritesStore
import com.fader.mobil.radio.RadioStation
import com.fader.mobil.radio.testutil.RadioTestServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioAaCatalogTest {

    private lateinit var context: Context
    private lateinit var server: RadioTestServer

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        RadioFavoritesStore.clear(context)
        server = RadioTestServer()
    }

    @After
    fun tearDown() {
        server.close()
        RadioFavoritesStore.clear(context)
    }

    private fun client() = RadioBrowserClient(
        hosts = listOf(server.baseUrl),
        clock = { 1_000L },
        minIntervalMs = 0,
    )

    private fun station(id: String) = RadioStation(
        id = id,
        name = "Station $id",
        url = "https://stream.example.com/$id",
        countryCode = "RO",
        countryName = "Romania",
    )

    private fun stationsJson(vararg ids: String): String = ids.joinToString(",", "[", "]") { id ->
        """{"stationuuid":"$id","name":"Station $id",
           "url_resolved":"https://stream.example.com/$id",
           "url":"https://stream.example.com/$id","countrycode":"RO"}"""
    }

    @Test
    fun favoritesAreSharedWithThePhoneAndCachedForGetItem() {
        RadioFavoritesStore.addAll(context, listOf(station("fav")))
        val loaded = runBlocking { RadioAaCatalog.favorites(context) }

        assertEquals(listOf("fav"), loaded.map { it.id })
        assertNotNull(RadioAaCatalog.station("fav"))
        assertEquals("Romania", RadioAaCatalog.countryName("RO"))
    }

    @Test
    fun popularStationsComeFromTheTopClickFeed() {
        server.respond("/json/stations/topclick/60", stationsJson("a", "b"))
        val loaded = runBlocking { RadioAaCatalog.popular(client()) }

        assertEquals(listOf("a", "b"), loaded.map { it.id })
        assertTrue(server.requests.single().path.endsWith("/topclick/60"))
    }

    @Test
    fun countryContainerAsksForTheCountryCode() {
        server.respond("/json/stations/search", stationsJson("ro-1"))
        val loaded = runBlocking {
            RadioAaCatalog.stationsFor(
                context,
                RadioContainer.Country("RO", "Romania"),
                client(),
            )
        }
        assertEquals(listOf("ro-1"), loaded.map { it.id })
        assertEquals("RO", server.requests.single().query["countrycode"])
        assertEquals("true", server.requests.single().query["is_https"])
    }

    @Test
    fun androidAutoPagesUseTheDirectoryOffset() {
        server.respond("/json/stations/search", stationsJson("ro-2"))
        runBlocking {
            RadioAaCatalog.stationsFor(
                context,
                RadioContainer.Country("RO", "Romania"),
                client(),
                page = 2,
                pageSize = 25,
            )
        }
        assertEquals("50", server.requests.single().query["offset"])
        assertEquals("25", server.requests.single().query["limit"])
    }

    @Test
    fun localContainersArePagedWithoutNetwork() {
        RadioFavoritesStore.addAll(context, listOf(station("a"), station("b"), station("c")))
        val page = runBlocking {
            RadioAaCatalog.stationsFor(
                context,
                RadioContainer.Favorites,
                client(),
                page = 1,
                pageSize = 2,
            )
        }
        assertEquals(listOf("c"), page.map { it.id })
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun genreContainerAsksForTheTag() {
        server.respond("/json/stations/search", stationsJson("jazz-1"))
        runBlocking {
            RadioAaCatalog.stationsFor(context, RadioContainer.Genre("jazz"), client())
        }
        assertEquals("jazz", server.requests.single().query["tag"])
    }

    @Test
    fun radioSearchMergesLocalAndDirectoryResults() {
        RadioFavoritesStore.addAll(context, listOf(station("fav").copy(name = "Europa FM")))
        server.respond("/json/stations/search", stationsJson("dir-1"))
        val results = runBlocking {
            RadioAaCatalog.search(context, "europa", 20, client())
        }
        assertEquals(listOf("fav", "dir-1"), results.map { it.id }.distinct())
        assertEquals("europa", server.requests.single().query["name"])
    }

    @Test
    fun directoryFailureBecomesAnEmptyRadioList() {
        server.respond("/json/stations/search", "boom", status = 503)
        val loaded = runBlocking {
            RadioAaCatalog.stationsFor(
                context,
                RadioContainer.Country("RO", "Romania"),
                client(),
            )
        }
        assertTrue(loaded.isEmpty())
    }
}
