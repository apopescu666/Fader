package com.fader.mobil.radio

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioLogoResolverTest {

    private class FakeHttp(
        private val html: String,
    ) : RadioHttp {
        var calls = 0
        var lastUrl: String? = null
        override suspend fun get(url: String, headers: Map<String, String>): RadioHttpResponse {
            calls++
            lastUrl = url
            return RadioHttpResponse(200, html.toByteArray(), "text/html; charset=utf-8", url)
        }
    }

    private fun station(homepage: String? = "https://station.example/") = RadioStation(
        id = "station-1",
        name = "Station",
        url = "https://stream.example/live",
        homepage = homepage,
    )

    @Test
    fun homepageIconsAreOrderedAndUnsupportedFormatsAreSkipped() {
        val html = """
            <html><head>
              <link rel="icon" href="/favicon.ico">
              <link rel="apple-touch-icon" sizes="180x180" href="/apple.png">
              <link rel="shortcut icon" href="/small.png">
              <link rel="icon" href="/vector.svg">
              <meta property="og:image" content="/social.jpg">
            </head></html>
        """.trimIndent()

        val candidates = RadioLogoResolver.iconCandidates(html, "https://station.example/page")

        assertEquals(
            listOf(
                "https://station.example/apple.png",
                "https://station.example/small.png",
                "https://station.example/social.jpg",
            ),
            candidates,
        )
    }

    @Test
    fun resolverFallsBackToTheHomepageIconOnce() {
        val http = FakeHttp(
            """<link rel="apple-touch-icon" href="/logo.png">""",
        )
        val resolver = RadioLogoResolver(http, secureUrl = { it })

        val first = runBlocking { resolver.resolve(station()) }
        val second = runBlocking { resolver.resolve(station()) }

        assertEquals("https://station.example/logo.png", first)
        assertEquals(first, second)
        assertEquals(1, http.calls)
        assertEquals(first, resolver.cachedUrl(station()))
    }

    @Test
    fun streamOriginIsUsedWhenHomepageIsMissing() {
        val http = FakeHttp("""<meta property="og:image" content="https://cdn.example/logo.jpg">""")
        val resolver = RadioLogoResolver(http, secureUrl = { it })

        val result = runBlocking { resolver.resolve(station(homepage = null)) }

        assertEquals("https://cdn.example/logo.jpg", result)
        assertEquals("https://stream.example/", http.lastUrl)
    }

    @Test
    fun noUsableCandidateIsCachedAsNegative() {
        val http = FakeHttp("""<link rel="icon" href="/favicon.ico">""")
        val resolver = RadioLogoResolver(http, secureUrl = { it })

        assertNull(runBlocking { resolver.resolve(station()) })
        assertNull(runBlocking { resolver.resolve(station()) })
        assertEquals(1, http.calls)
    }

    @Test
    fun httpHomepageIsUpgradedToHttps() {
        val http = FakeHttp("""<link rel="apple-touch-icon" href="/logo.png">""")
        val resolver = RadioLogoResolver(
            http,
            secureUrl = { value ->
                value?.replaceFirst("http://", "https://")
            },
        )

        val result = runBlocking {
            resolver.resolve(station(homepage = "http://station.example/"))
        }

        assertEquals("https://station.example/logo.png", result)
        assertEquals("https://station.example/", http.lastUrl)
    }

    @Test
    fun largeHomepageStillFindsAnIcon() {
        val big = "x".repeat(600_000) + """<link rel="icon" href="/logo.png">"""
        val http = FakeHttp(big)
        val resolver = RadioLogoResolver(http, secureUrl = { it })

        assertEquals(
            "https://station.example/logo.png",
            runBlocking { resolver.resolve(station()) },
        )
    }

    @Test
    fun candidateMustBeHttps() {
        val html = """<link rel="icon" href="http://cdn.example/logo.png">"""
        val candidates = RadioLogoResolver.iconCandidates(html, "https://station.example/")
        assertTrue(candidates.isEmpty())
    }
}
