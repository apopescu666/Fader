package com.fader.mobil.ui.radio

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.fader.mobil.radio.RadioBrowserClient
import com.fader.mobil.radio.RadioCustomStore
import com.fader.mobil.radio.RadioFavoritesStore
import com.fader.mobil.radio.RadioHistoryStore
import com.fader.mobil.radio.RadioResult
import com.fader.mobil.radio.RadioSort
import com.fader.mobil.radio.RadioStation
import com.fader.mobil.radio.testutil.RadioTestServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioListsTest {

    private lateinit var context: Context
    private lateinit var server: RadioTestServer

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        server = RadioTestServer()
        RadioFavoritesStore.clear(context)
        RadioHistoryStore.clear(context)
        RadioCustomStore.clear(context)
    }

    @After
    fun tearDown() {
        server.close()
        RadioFavoritesStore.clear(context)
        RadioHistoryStore.clear(context)
        RadioCustomStore.clear(context)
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
    )

    private fun stationsJson(vararg ids: String): String = ids.joinToString(",", "[", "]") { id ->
        """{"stationuuid":"$id","name":"Station $id",
           "url_resolved":"https://stream.example.com/$id",
           "url":"https://stream.example.com/$id"}"""
    }

    @Test
    fun favoritesRecentAndCustomReadLocalStoresWithoutNetwork() {
        RadioFavoritesStore.addAll(context, listOf(station("fav")))
        RadioHistoryStore.record(context, station("recent"))
        RadioCustomStore.add(context, "Custom", "https://stream.example.com/custom")

        val favorites = runBlocking {
            RadioLists.stations(context, RadioListSpec.Favorites, client())
        } as RadioResult.Success
        assertEquals(listOf("fav"), favorites.value.map { it.id })

        val recent = runBlocking {
            RadioLists.stations(context, RadioListSpec.Recent, client())
        } as RadioResult.Success
        assertEquals(listOf("recent"), recent.value.map { it.id })

        val custom = runBlocking {
            RadioLists.stations(context, RadioListSpec.Custom, client())
        } as RadioResult.Success
        assertEquals(1, custom.value.size)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun countryListSendsTheCountryCode() {
        server.respond("/json/stations/search", stationsJson("1", "2"))
        val result = runBlocking {
            RadioLists.stations(context, RadioListSpec.Country("RO", "Romania"), client())
        } as RadioResult.Success

        assertEquals(2, result.value.size)
        val query = server.requests.single().query
        assertEquals("RO", query["countrycode"])
        assertEquals("100", query["limit"])
        assertEquals("true", query["is_https"])
    }

    @Test
    fun genreAndLanguageListsUseTheirFilters() {
        server.respond("/json/stations/search", stationsJson("1"))
        runBlocking { RadioLists.stations(context, RadioListSpec.Genre("jazz"), client()) }
        assertEquals("jazz", server.requests.last().query["tag"])

        runBlocking { RadioLists.stations(context, RadioListSpec.Language("romanian"), client()) }
        assertEquals("romanian", server.requests.last().query["language"])
    }

    @Test
    fun stationListSortIsForwardedToTheDirectory() {
        server.respond("/json/stations/search", stationsJson("1"))
        runBlocking {
            RadioLists.stations(
                context,
                RadioListSpec.Country("RO", "Romania"),
                client(),
                RadioSort.NAME,
            )
        }
        assertEquals("name", server.requests.last().query["order"])
        assertEquals("false", server.requests.last().query["reverse"])

        runBlocking {
            RadioLists.stations(
                context,
                RadioListSpec.Genre("jazz"),
                client(),
                RadioSort.BITRATE,
            )
        }
        assertEquals("bitrate", server.requests.last().query["order"])
        assertEquals("true", server.requests.last().query["reverse"])
    }

    @Test
    fun directoryPagesAndInListSearchAreForwardedToTheDirectory() {
        server.respond("/json/stations/search", stationsJson("p1"))
        runBlocking {
            RadioLists.stations(
                context,
                RadioListSpec.Country("RO", "Romania"),
                client(),
                page = 1,
                query = "jazz",
            )
        }
        val request = server.requests.last()
        assertEquals("100", request.query["offset"])
        assertEquals("100", request.query["limit"])
        assertEquals("jazz", request.query["name"])
        assertTrue(RadioLists.supportsPaging(RadioListSpec.Country("RO", "Romania")))
        assertTrue(RadioLists.hasMore(RadioListSpec.Country("RO", "Romania"), 100))
        assertTrue(!RadioLists.hasMore(RadioListSpec.Country("RO", "Romania"), 99))
        assertTrue(!RadioLists.supportsPaging(RadioListSpec.Favorites))
    }

    @Test
    fun popularStationsCanBeResortedLocallyByName() {
        server.respond(
            "/json/stations/topclick/60",
            stationsJson("z", "a", "m"),
        )
        val result = runBlocking {
            RadioLists.stations(context, RadioListSpec.Popular, client(), RadioSort.NAME)
        } as RadioResult.Success
        assertEquals(listOf("a", "m", "z"), result.value.map { it.id })
    }

    @Test
    fun directoryFailureIsReportedWithAFriendlyMessage() {
        server.respond("/json/stations/search", "boom", status = 503)
        val result = runBlocking {
            RadioLists.stations(context, RadioListSpec.Country("RO", "Romania"), client())
        }
        assertTrue(result is RadioResult.Failure)
        val message = RadioLists.failureMessage((result as RadioResult.Failure).reason)
        assertTrue(message.isNotBlank())
    }
}
