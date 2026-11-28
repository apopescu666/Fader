package com.fader.mobil.radio.aa

import org.junit.Assert.assertEquals
import org.junit.Test

class AaSearchScopeTest {

    @Test
    fun searchScopeFollowsTheCurrentBrowseNode() {
        assertEquals(AaSearchScope.GENERAL, aaSearchScope(null))
        assertEquals(AaSearchScope.GENERAL, aaSearchScope("root"))
        assertEquals(AaSearchScope.RADIO, aaSearchScope(RadioAaIds.ROOT))
        assertEquals(AaSearchScope.RADIO, aaSearchScope(RadioAaIds.FAVORITES))
        assertEquals(AaSearchScope.RADIO_COUNTRIES, aaSearchScope(RadioAaIds.COUNTRIES))
        assertEquals(AaSearchScope.RADIO_GENRES, aaSearchScope(RadioAaIds.GENRES))
        assertEquals(AaSearchScope.RADIO, aaSearchScope("radio:country:RO"))
        assertEquals(AaSearchScope.FOLDER, aaSearchScope("folder:https://nas/Music|Music"))
        assertEquals(AaSearchScope.LIST, aaSearchScope("favorites"))
        assertEquals(AaSearchScope.LIST, aaSearchScope("queue"))
        assertEquals(AaSearchScope.LIST, aaSearchScope("playlist:abc"))
        assertEquals(AaSearchScope.GENERAL, aaSearchScope("local"))
    }
}
