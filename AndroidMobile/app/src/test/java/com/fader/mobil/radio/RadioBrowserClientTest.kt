package com.fader.mobil.radio

import com.fader.mobil.radio.testutil.RadioTestServer
import kotlinx.coroutines.runBlocking
import org.junit.After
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
class RadioBrowserClientTest {

    private lateinit var server: RadioTestServer

    @Before
    fun setUp() {
        server = RadioTestServer()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun station(uuid: String, name: String, url: String, codec: String = "MP3") = """
        {
          "stationuuid": "$uuid",
          "name": "$name",
          "url_resolved": "$url",
          "url": "$url",
          "favicon": "",
          "tags": "jazz",
          "country": "Romania",
          "countrycode": "RO",
          "language": "romanian",
          "codec": "$codec",
          "bitrate": 128,
          "hls": 0,
          "lastcheckok": 1,
          "clickcount": 10,
          "votes": 3
        }
    """.trimIndent()

    private fun stationsJson(vararg entries: String): String =
        entries.joinToString(prefix = "[", postfix = "]", separator = ",")

    private fun client(
        hosts: List<String> = listOf(server.baseUrl),
        clock: () -> Long = { 1_000L },
        ttl: Long = 60_000L,
    ) = RadioBrowserClient(
        http = OkHttpRadioHttp(),
        hosts = hosts,
        clock = clock,
        cacheTtlMs = ttl,
        minIntervalMs = 0,
    )

    @Test
    fun searchSendsCombinedFiltersPaginationAndSort() {
        server.respond(
            "/json/stations/search",
            stationsJson(station("uuid-1", "JAZZ FM", "https://s.example.com/1")),
        )
        val result = runBlocking {
            client().search(
                RadioQuery(
                    text = "  jazz  ",
                    countryCode = "RO",
                    tag = "smooth",
                    language = "romanian",
                    page = 2,
                    pageSize = 25,
                    sort = RadioSort.NAME,
                ),
            )
        }
        assertTrue(result is RadioResult.Success)
        val query = server.requests.single().query
        assertEquals("jazz", query["name"])
        assertEquals("RO", query["countrycode"])
        assertEquals("smooth", query["tag"])
        assertEquals("romanian", query["language"])
        assertEquals("50", query["offset"])
        assertEquals("25", query["limit"])
        assertEquals("name", query["order"])
        assertEquals("false", query["reverse"])
        assertEquals("true", query["hidebroken"])
        assertEquals("true", query["is_https"])
    }

    @Test
    fun searchSendsUserAgentAndNoCredentials() {
        server.respond(
            "/json/stations/search",
            stationsJson(station("uuid-1", "One", "https://s.example.com/1")),
        )
        runBlocking { client().search(RadioQuery(text = "one")) }
        val headers = server.requests.single().headers
        assertEquals(OkHttpRadioHttp.USER_AGENT, headers["user-agent"])
        assertNull(headers["authorization"])
        assertNull(headers["cookie"])
    }

    @Test
    fun parsesStationListInOrder() {
        server.respond(
            "/json/stations/search",
            stationsJson(
                station("uuid-1", "First", "https://s.example.com/1"),
                station("uuid-2", "Second", "https://s.example.com/2", codec = "AAC"),
            ),
        )
        val result = runBlocking { client().search(RadioQuery()) } as RadioResult.Success
        assertEquals(2, result.value.size)
        assertEquals(listOf("First", "Second"), result.value.map { it.name })
        assertEquals("AAC", result.value[1].codec)
    }

    @Test
    fun failsOverToNextHostOnServerError() {
        val failing = RadioTestServer()
        val healthy = RadioTestServer()
        try {
            failing.respond("/json/stations/search", "boom", status = 503)
            healthy.respond(
                "/json/stations/search",
                stationsJson(station("uuid-1", "Backup", "https://s.example.com/1")),
            )
            val result = runBlocking {
                client(hosts = listOf(failing.baseUrl, healthy.baseUrl))
                    .search(RadioQuery(text = "x"))
            }
            assertTrue(result is RadioResult.Success)
            assertEquals(1, failing.requests.size)
            assertEquals(1, healthy.requests.size)
            assertEquals("Backup", (result as RadioResult.Success).value.single().name)
        } finally {
            failing.close()
            healthy.close()
        }
    }

    @Test
    fun doesNotFailOverOnClientError() {
        val first = RadioTestServer()
        val second = RadioTestServer()
        try {
            first.respond("/json/stations/search", "missing", status = 404)
            second.respond("/json/stations/search", stationsJson())
            val result = runBlocking {
                client(hosts = listOf(first.baseUrl, second.baseUrl))
                    .search(RadioQuery(text = "x"))
            }
            assertTrue(result is RadioResult.Failure)
            assertEquals(RadioFailure.CLIENT, (result as RadioResult.Failure).reason)
            assertTrue(second.requests.isEmpty())
        } finally {
            first.close()
            second.close()
        }
    }

    @Test
    fun cachesSuccessfulResponses() {
        server.respond(
            "/json/stations/search",
            stationsJson(station("uuid-1", "One", "https://s.example.com/1")),
        )
        val browser = client()
        runBlocking {
            browser.search(RadioQuery(text = "one"))
            browser.search(RadioQuery(text = "one"))
        }
        assertEquals(1, server.requests.size)
    }

    @Test
    fun cacheExpiresAfterTtl() {
        var now = 1_000L
        server.respond(
            "/json/stations/search",
            stationsJson(station("uuid-1", "One", "https://s.example.com/1")),
        )
        val browser = client(clock = { now }, ttl = 5_000L)
        runBlocking {
            browser.search(RadioQuery(text = "one"))
            now += 6_000L
            browser.search(RadioQuery(text = "one"))
        }
        assertEquals(2, server.requests.size)
    }

    @Test
    fun malformedJsonIsAParseFailure() {
        server.respond("/json/stations/search", "{not-json")
        val result = runBlocking { client().search(RadioQuery()) }
        assertEquals(RadioFailure.PARSE, (result as RadioResult.Failure).reason)
    }

    @Test
    fun parsesCountryLanguageAndGenreFacets() {
        server.respond(
            "/json/countries",
            """[{"name":"Romania","iso_3166_1":"RO","stationcount":"120"},
                {"name":"France","iso_3166_1":"FR","stationcount":"400"}]""",
        )
        server.respond(
            "/json/languages",
            """[{"name":"romanian","iso_639":"ro","stationcount":"60"}]""",
        )
        server.respond(
            "/json/tags",
            """[{"name":"jazz","stationcount":"900"},{"name":"rock","stationcount":"800"}]""",
        )
        val browser = client()
        val countries = runBlocking { browser.countries() } as RadioResult.Success
        assertEquals(2, countries.value.size)
        assertEquals("Romania", countries.value.first().name)
        assertEquals("RO", countries.value.first().code)
        assertEquals(120, countries.value.first().count)

        val languages = runBlocking { browser.languages() } as RadioResult.Success
        assertEquals("RO", languages.value.single().code)

        val genres = runBlocking { browser.genres() } as RadioResult.Success
        assertEquals(listOf("jazz", "rock"), genres.value.map { it.name })
        val genreRequest = server.requests.last { it.path == "/json/tags" }
        assertEquals("stationcount", genreRequest.query["order"])
        assertEquals("true", genreRequest.query["reverse"])
    }

    @Test
    fun cleartextStationsAreDroppedFromResults() {
        server.respond(
            "/json/stations/search",
            stationsJson(
                station("uuid-1", "Secure", "https://s.example.com/1"),
                station("uuid-2", "Cleartext", "http://s.example.com/2"),
            ),
        )
        val result = runBlocking { client().search(RadioQuery()) } as RadioResult.Success
        assertEquals(listOf("uuid-1"), result.value.map { it.id })
    }

    @Test
    fun popularDropsCleartextStationsToo() {
        server.respond(
            "/json/stations/topclick/5",
            stationsJson(
                station("uuid-1", "Secure", "https://s.example.com/1"),
                station("uuid-2", "Cleartext", "http://s.example.com/2"),
            ),
        )
        val result = runBlocking { client().popular(5) } as RadioResult.Success
        assertEquals(listOf("uuid-1"), result.value.map { it.id })
    }

    @Test
    fun popularUsesTheTopClickEndpoint() {
        server.respond(
            "/json/stations/topclick/10",
            stationsJson(station("uuid-1", "Popular", "https://s.example.com/1")),
        )
        val result = runBlocking { client().popular(10) }
        assertTrue(result is RadioResult.Success)
        assertEquals("/json/stations/topclick/10", server.requests.single().path)
    }

    @Test
    fun byIdsSendsUuids() {
        server.respond(
            "/json/stations/byuuid",
            stationsJson(station("uuid-1", "Saved", "https://s.example.com/1")),
        )
        val result = runBlocking { client().byIds(listOf("uuid-1", "uuid-2")) }
        assertTrue(result is RadioResult.Success)
        assertEquals("uuid-1,uuid-2", server.requests.single().query["uuids"])
    }

    @Test
    fun emptyIdListNeedsNoRequest() {
        val result = runBlocking { client().byIds(emptyList()) }
        assertTrue(result is RadioResult.Success)
        assertTrue((result as RadioResult.Success).value.isEmpty())
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun staysOnTheHostThatWorked() {
        val failing = RadioTestServer()
        val healthy = RadioTestServer()
        try {
            failing.respond("/json/stations/search", "boom", status = 500)
            healthy.respond(
                "/json/stations/search",
                stationsJson(station("uuid-1", "One", "https://s.example.com/1")),
            )
            val browser = client(hosts = listOf(failing.baseUrl, healthy.baseUrl))
            runBlocking {
                browser.search(RadioQuery(text = "one"))
                browser.search(RadioQuery(text = "two"))
            }
            assertEquals(1, failing.requests.size)
            assertEquals(2, healthy.requests.size)
        } finally {
            failing.close()
            healthy.close()
        }
    }

    @Test
    fun defaultHostsAreAllHttps() {
        assertNotNull(RadioBrowserClient.DEFAULT_HOSTS)
        assertEquals(3, RadioBrowserClient.DEFAULT_HOSTS.size)
        RadioBrowserClient.DEFAULT_HOSTS.forEach { host ->
            assertTrue(host, host.startsWith("https://"))
        }
    }
}
