package com.fader.mobil.radio

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RadioSearchControllerTest {

    private class FakeSource : RadioStationSource {
        val queries = mutableListOf<RadioQuery>()
        var respond: suspend (RadioQuery) -> RadioResult<List<RadioStation>> =
            { RadioResult.Success(emptyList()) }

        override suspend fun search(query: RadioQuery): RadioResult<List<RadioStation>> {
            queries += query
            return respond(query)
        }
    }

    private fun station(id: String) = RadioStation(
        id = id,
        name = "Station $id",
        url = "https://stream.example.com/$id",
    )

    @Test
    fun debouncesRapidUpdatesAndOnlyRunsTheLastOne() = runTest {
        val source = FakeSource()
        source.respond = { RadioResult.Success(listOf(station("1"))) }
        val controller = RadioSearchController(source, this, debounceMs = 300)

        controller.update(RadioSearchCriteria(text = "a"))
        advanceTimeBy(100)
        controller.update(RadioSearchCriteria(text = "ab"))
        advanceTimeBy(400)
        runCurrent()

        assertEquals(listOf("ab"), source.queries.map { it.text })
        val state = controller.state.value as RadioSearchState.Loaded
        assertEquals("ab", state.criteria.text)
        assertEquals(1, state.stations.size)
    }

    @Test
    fun trimsTheSearchText() = runTest {
        val source = FakeSource()
        val controller = RadioSearchController(source, this, debounceMs = 0)

        controller.update(RadioSearchCriteria(text = "  jazz  "))
        advanceUntilIdle()

        assertEquals("jazz", source.queries.single().text)
    }

    @Test
    fun staleResponseNeverOverwritesNewerCriteria() = runTest {
        val gate = CompletableDeferred<Unit>()
        val source = FakeSource()
        source.respond = { query ->
            if (query.text == "a") {
                gate.await()
                RadioResult.Success(listOf(station("old")))
            } else {
                RadioResult.Success(listOf(station("new")))
            }
        }
        val controller = RadioSearchController(source, this, debounceMs = 0)

        controller.update(RadioSearchCriteria(text = "a"))
        runCurrent()
        controller.update(RadioSearchCriteria(text = "b"))
        advanceUntilIdle()

        val state = controller.state.value as RadioSearchState.Loaded
        assertEquals("b", state.criteria.text)
        assertEquals(listOf("new"), state.stations.map { it.id })
    }

    @Test
    fun slowInFlightRequestIsCancelledByANewQuery() = runTest {
        val source = FakeSource()
        source.respond = { query ->
            if (query.text == "slow") {
                delay(10_000)
                RadioResult.Success(listOf(station("slow")))
            } else {
                RadioResult.Success(listOf(station("fast")))
            }
        }
        val controller = RadioSearchController(source, this, debounceMs = 0)

        controller.update(RadioSearchCriteria(text = "slow"))
        runCurrent()
        controller.update(RadioSearchCriteria(text = "fast"))
        advanceTimeBy(500)
        runCurrent()

        val state = controller.state.value as RadioSearchState.Loaded
        assertEquals("fast", state.criteria.text)
        assertEquals(listOf("fast"), state.stations.map { it.id })
    }

    @Test
    fun loadMoreAppendsTheNextPageAndStopsAtTheEnd() = runTest {
        val source = FakeSource()
        source.respond = { query ->
            when (query.page) {
                0 -> RadioResult.Success(listOf(station("1"), station("2")))
                else -> RadioResult.Success(listOf(station("3")))
            }
        }
        val controller = RadioSearchController(source, this, debounceMs = 0)
        controller.update(RadioSearchCriteria(text = "x", pageSize = 2))
        advanceUntilIdle()

        val first = controller.state.value as RadioSearchState.Loaded
        assertFalse(first.endReached)
        assertEquals(listOf("1", "2"), first.stations.map { it.id })

        controller.loadMore()
        advanceUntilIdle()

        val second = controller.state.value as RadioSearchState.Loaded
        assertTrue(second.endReached)
        assertEquals(listOf("1", "2", "3"), second.stations.map { it.id })
        assertEquals(listOf(0, 1), source.queries.map { it.page })
    }

    @Test
    fun loadMoreDeduplicatesStations() = runTest {
        val source = FakeSource()
        source.respond = { query ->
            when (query.page) {
                0 -> RadioResult.Success(listOf(station("1"), station("2")))
                else -> RadioResult.Success(listOf(station("2"), station("3")))
            }
        }
        val controller = RadioSearchController(source, this, debounceMs = 0)
        controller.update(RadioSearchCriteria(text = "x", pageSize = 2))
        advanceUntilIdle()
        controller.loadMore()
        advanceUntilIdle()

        val state = controller.state.value as RadioSearchState.Loaded
        assertEquals(listOf("1", "2", "3"), state.stations.map { it.id })
    }

    @Test
    fun doesNotLoadMoreWhenTheFirstPageIsShort() = runTest {
        val source = FakeSource()
        source.respond = { RadioResult.Success(listOf(station("1"))) }
        val controller = RadioSearchController(source, this, debounceMs = 0)
        controller.update(RadioSearchCriteria(text = "x", pageSize = 10))
        advanceUntilIdle()
        controller.loadMore()
        advanceUntilIdle()

        assertEquals(1, source.queries.size)
        assertTrue((controller.state.value as RadioSearchState.Loaded).endReached)
    }

    @Test
    fun failureIsReportedAndRetryIssuesTheSameQueryAgain() = runTest {
        val source = FakeSource()
        source.respond = { RadioResult.Failure(RadioFailure.SERVER, "HTTP 503") }
        val controller = RadioSearchController(source, this, debounceMs = 0)
        controller.update(RadioSearchCriteria(text = "x"))
        advanceUntilIdle()

        val failed = controller.state.value as RadioSearchState.Failed
        assertEquals(RadioFailure.SERVER, failed.reason)

        source.respond = { RadioResult.Success(listOf(station("1"))) }
        controller.retry()
        advanceUntilIdle()

        val loaded = controller.state.value as RadioSearchState.Loaded
        assertEquals(1, loaded.stations.size)
        assertEquals(2, source.queries.size)
    }

    @Test
    fun changingTheSortRestartsFromTheFirstPage() = runTest {
        val source = FakeSource()
        source.respond = { RadioResult.Success(listOf(station("1"))) }
        val controller = RadioSearchController(source, this, debounceMs = 0)
        controller.update(RadioSearchCriteria(text = "x", sort = RadioSort.POPULARITY))
        advanceUntilIdle()
        controller.update(RadioSearchCriteria(text = "x", sort = RadioSort.BITRATE))
        advanceUntilIdle()

        assertEquals(RadioSort.BITRATE, source.queries.last().sort)
        assertEquals(0, source.queries.last().page)
        assertEquals(RadioSort.BITRATE, (controller.state.value as RadioSearchState.Loaded).criteria.sort)
    }

    @Test
    fun cancelDropsThePendingRequest() = runTest {
        val source = FakeSource()
        val controller = RadioSearchController(source, this, debounceMs = 200)
        controller.update(RadioSearchCriteria(text = "x"))
        advanceTimeBy(50)
        controller.cancel()
        advanceTimeBy(500)
        runCurrent()

        assertTrue(controller.state.value is RadioSearchState.Idle)
        assertTrue(source.queries.isEmpty())
    }
}
