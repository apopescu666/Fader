package com.fader.mobil.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListingCacheTest {

    private fun listing(url: String, tracks: Int = 1, folders: Int = 0): Listing =
        Listing(
            url = url,
            name = url,
            folders = (1..folders).map { FolderEntry("f$it", "$url$it/") },
            tracks = (1..tracks).map {
                TrackEntry(
                    name = "t$it.mp3",
                    title = "t$it",
                    artist = "",
                    album = "",
                    durationMs = 0,
                    url = "$url$it.mp3",
                )
            },
            remote = true,
        )

    @After
    fun cleanup() = ListingCache.clear()

    @Test
    fun cachesAndExpiresTheOldestEntries() {
        for (i in 1..5) ListingCache.put("u$i", listing("u$i"))
        assertNull(ListingCache.get("u1"))
        assertEquals("u5", ListingCache.get("u5")?.url)
    }

    @Test
    fun dropsOldFoldersWhenTheTrackBudgetIsExceeded() {
        ListingCache.put("big", listing("big", tracks = 100_000))
        ListingCache.put("small", listing("small", tracks = 1))
        assertEquals(1, ListingCache.get("small")?.tracks?.size)
        ListingCache.put("other", listing("other", tracks = 100_000))
        assertNull(ListingCache.get("big"))
    }

    @Test
    fun signatureChangesWhenContentsChange() {
        val a = listing("u", tracks = 1)
        val b = listing("u", tracks = 2)
        assertEquals(ListingCache.signature(a), ListingCache.signature(a))
        assert(ListingCache.signature(a) != ListingCache.signature(b))
    }
}
