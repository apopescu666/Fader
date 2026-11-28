package com.fader.mobil.radio

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioStationParsingTest {

    private fun apiStation(
        uuid: String = "960e57c5-0601-11e8-ae97-52543be04c81",
        name: String = "Radio Jazz",
        resolved: String = "https://stream.example.com/jazz",
        original: String = "https://stream.example.com/jazz.pls",
        favicon: String = "https://cdn.example.com/logo.png",
        tags: String = "jazz, smooth jazz",
        language: String = "romanian, english",
    ) = JSONObject()
        .put("stationuuid", uuid)
        .put("name", name)
        .put("url_resolved", resolved)
        .put("url", original)
        .put("favicon", favicon)
        .put("homepage", "https://example.com")
        .put("tags", tags)
        .put("country", "Romania")
        .put("countrycode", "ro")
        .put("language", language)
        .put("codec", "MP3")
        .put("bitrate", 128)
        .put("hls", 0)
        .put("lastcheckok", 1)
        .put("clickcount", 42)
        .put("votes", 7)

    @Test
    fun parsesFullDirectoryStation() {
        val station = RadioStation.fromApiJson(apiStation())!!
        assertEquals("960e57c5-0601-11e8-ae97-52543be04c81", station.id)
        assertEquals("Radio Jazz", station.name)
        assertEquals("https://stream.example.com/jazz", station.url)
        assertEquals("https://cdn.example.com/logo.png", station.faviconUrl)
        assertEquals(listOf("jazz", "smooth jazz"), station.tags)
        assertEquals(listOf("romanian", "english"), station.languages)
        assertEquals("RO", station.countryCode)
        assertEquals("Romania", station.countryName)
        assertEquals("MP3", station.codec)
        assertEquals(128, station.bitrateKbps)
        assertFalse(station.hls)
        assertTrue(station.playable)
        assertTrue(station.lastCheckOk)
        assertEquals(42, station.clickCount)
        assertEquals(7, station.votes)
        assertEquals("MP3 · 128 kbps", station.qualityLabel)
        assertEquals("Romania · jazz, smooth jazz", station.subtitle)
    }

    @Test
    fun prefersTheSecureResolvedUrl() {
        val station = RadioStation.fromApiJson(
            apiStation(
                resolved = "http://stream.example.com/jazz",
                original = "https://backup.example.com/jazz",
            ),
        )!!
        assertEquals("https://backup.example.com/jazz", station.url)
        assertTrue(station.playable)
    }

    @Test
    fun keepsHttpOnlyStationButMarksItUnplayable() {
        val station = RadioStation.fromApiJson(
            apiStation(
                resolved = "http://stream.example.com/jazz",
                original = "http://stream.example.com/jazz",
                favicon = "http://cdn.example.com/logo.png",
            ),
        )!!
        assertEquals("http://stream.example.com/jazz", station.url)
        assertFalse(station.playable)
        assertNull(station.faviconUrl)
    }

    @Test
    fun fallsBackToHostWhenNameIsBlank() {
        val station = RadioStation.fromApiJson(apiStation(name = "  "))!!
        assertEquals("stream.example.com", station.name)
    }

    @Test
    fun dropsStationWithoutAnyUrl() {
        val json = apiStation().removeUrlFields()
        assertNull(RadioStation.fromApiJson(json))
    }

    @Test
    fun manualStationNeedsHttpsAndHasStableId() {
        val first = RadioStation.manual("My stream", " https://radio.example.com/live ")
        val second = RadioStation.manual("My stream", "https://radio.example.com/live")
        val other = RadioStation.manual("Other", "https://radio.example.com/other")
        assertTrue(first!!.playable)
        assertTrue(first.manual)
        assertEquals(first.id, second!!.id)
        assertNotEquals(first.id, other!!.id)
        assertTrue(first.id.startsWith(RadioStation.MANUAL_PREFIX))
        assertNull(RadioStation.manual("Insecure", "http://radio.example.com/live"))
        assertNull(RadioStation.manual("Bad scheme", "file:///tmp/live.mp3"))
    }

    @Test
    fun storeRoundTripKeepsEveryDisplayField() {
        val station = RadioStation.fromApiJson(
            apiStation(tags = "jazz, smooth jazz", language = "romanian"),
        )!!
        val decoded = RadioStation.decodeList(RadioStation.encodeList(listOf(station))).single()
        assertEquals(station, decoded)
    }

    @Test
    fun storeListSkipsCorruptEntries() {
        val array = JSONArray()
        array.put(JSONObject().put("id", "").put("name", "broken"))
        array.put(apiStation().let { RadioStation.fromApiJson(it)!!.toStoreJson() })
        array.put("not an object")
        val decoded = RadioStation.decodeList(array.toString())
        assertEquals(1, decoded.size)
        assertEquals("Radio Jazz", decoded.single().name)
    }

    @Test
    fun decodeToleratesNullAndGarbage() {
        assertTrue(RadioStation.decodeList(null).isEmpty())
        assertTrue(RadioStation.decodeList("{not json").isEmpty())
    }

    private fun JSONObject.removeUrlFields(): JSONObject {
        remove("url")
        remove("url_resolved")
        return this
    }
}
