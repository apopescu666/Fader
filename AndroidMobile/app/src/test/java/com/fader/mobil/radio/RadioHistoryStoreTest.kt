package com.fader.mobil.radio

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioHistoryStoreTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        RadioHistoryStore.clear(context)
    }

    private fun station(id: String) = RadioStation(
        id = id,
        name = "Station $id",
        url = "https://stream.example.com/$id",
    )

    @Test
    fun removeKeepsTheRemainingOrder() {
        RadioHistoryStore.record(context, station("a"))
        RadioHistoryStore.record(context, station("b"))
        RadioHistoryStore.record(context, station("c"))

        RadioHistoryStore.remove(context, setOf("b"))

        assertEquals(listOf("c", "a"), RadioHistoryStore.all(context).map { it.id })
    }

    @Test
    fun removeSeveralAtOnce() {
        listOf("a", "b", "c", "d").forEach { RadioHistoryStore.record(context, station(it)) }

        RadioHistoryStore.remove(context, setOf("a", "d"))

        assertEquals(listOf("c", "b"), RadioHistoryStore.all(context).map { it.id })
    }

    @Test
    fun removeUnknownIdIsANoOp() {
        RadioHistoryStore.record(context, station("a"))
        RadioHistoryStore.remove(context, setOf("missing"))
        assertEquals(listOf("a"), RadioHistoryStore.all(context).map { it.id })
    }

    @Test
    fun clearEmptiesTheList() {
        RadioHistoryStore.record(context, station("a"))
        RadioHistoryStore.clear(context)
        assertEquals(emptyList<String>(), RadioHistoryStore.all(context).map { it.id })
    }
}
