package com.fader.mobil.radio.aa

import android.content.Context
import com.fader.mobil.radio.RadioBrowserClient
import com.fader.mobil.radio.RadioCustomStore
import com.fader.mobil.radio.RadioDirectory
import com.fader.mobil.radio.RadioFacet
import com.fader.mobil.radio.RadioFavoritesStore
import com.fader.mobil.radio.RadioHistoryStore
import com.fader.mobil.radio.RadioQuery
import com.fader.mobil.radio.RadioResult
import com.fader.mobil.radio.RadioSort
import com.fader.mobil.radio.RadioStation
import java.util.concurrent.ConcurrentHashMap

/**
 * Radio data for Android Auto. Uses the same stores, client and ordering as the
 * phone; keeps a small id -> station cache so MediaLibrarySession can resolve
 * `onGetItem` without another network round trip.
 */
object RadioAaCatalog {

    private val stationsById = ConcurrentHashMap<String, RadioStation>()
    private val countryNames = ConcurrentHashMap<String, String>()

    fun remember(stations: List<RadioStation>) {
        stations.forEach { station ->
            stationsById[station.id] = station
            if (station.countryCode.isNotBlank()) {
                countryNames[station.countryCode.uppercase()] = station.countryName
            }
        }
    }

    fun station(id: String): RadioStation? = stationsById[id]

    fun countryName(code: String): String = countryNames[code.uppercase()] ?: code

    suspend fun favorites(context: Context): List<RadioStation> =
        RadioFavoritesStore.all(context).also(::remember)

    suspend fun recent(context: Context): List<RadioStation> =
        RadioHistoryStore.all(context).also(::remember)

    suspend fun popular(client: RadioBrowserClient = RadioDirectory.client): List<RadioStation> =
        when (val result = client.popular(60)) {
            is RadioResult.Success -> result.value.also(::remember)
            is RadioResult.Failure -> emptyList()
        }

    /** Search radio directories plus the local favorites/recent/custom lists. */
    suspend fun search(
        context: Context,
        query: String,
        limit: Int = 60,
        client: RadioBrowserClient = RadioDirectory.client,
    ): List<RadioStation> {
        val needle = query.trim()
        if (needle.length < 2) return emptyList()
        val local = buildList {
            addAll(RadioFavoritesStore.all(context))
            addAll(RadioHistoryStore.all(context))
            addAll(RadioCustomStore.all(context))
        }.filter { station ->
            station.name.contains(needle, true) ||
                station.countryName.contains(needle, true) ||
                station.genreLabel.contains(needle, true)
        }
        val remote = when (val result = client.search(
            RadioQuery(text = needle, pageSize = limit.coerceIn(1, 200)),
        )) {
            is RadioResult.Success -> result.value
            is RadioResult.Failure -> emptyList()
        }
        return (local + remote).distinctBy { it.id }.take(limit).also(::remember)
    }

    suspend fun searchCountry(
        query: String,
        countryCode: String,
        limit: Int = 60,
        client: RadioBrowserClient = RadioDirectory.client,
    ): List<RadioStation> = search(
        client,
        RadioQuery(
            text = query.trim(),
            countryCode = countryCode,
            pageSize = limit.coerceIn(1, 200),
            sort = RadioSort.POPULARITY,
        ),
    )

    suspend fun searchGenre(
        query: String,
        tag: String,
        limit: Int = 60,
        client: RadioBrowserClient = RadioDirectory.client,
    ): List<RadioStation> = search(
        client,
        RadioQuery(
            text = query.trim(),
            tag = tag,
            pageSize = limit.coerceIn(1, 200),
            sort = RadioSort.POPULARITY,
        ),
    )

    suspend fun countries(client: RadioBrowserClient = RadioDirectory.client): List<RadioFacet> =
        when (val result = client.countries()) {
            is RadioResult.Success -> result.value
            is RadioResult.Failure -> emptyList()
        }

    suspend fun genres(client: RadioBrowserClient = RadioDirectory.client): List<RadioFacet> =
        when (val result = client.genres()) {
            is RadioResult.Success -> result.value
            is RadioResult.Failure -> emptyList()
        }

    suspend fun stationsFor(
        context: Context,
        container: RadioContainer,
        client: RadioBrowserClient = RadioDirectory.client,
        page: Int = 0,
        pageSize: Int = 100,
    ): List<RadioStation> {
        val size = pageSize.coerceIn(1, 200)
        val offset = page.coerceAtLeast(0) * size
        return when (container) {
            RadioContainer.Favorites -> favorites(context).drop(offset).take(size)
            RadioContainer.Recent -> recent(context).drop(offset).take(size)
            RadioContainer.Popular -> popular(client).drop(offset).take(size)
            is RadioContainer.Country -> search(
                client,
                RadioQuery(
                    countryCode = container.code,
                    page = page.coerceAtLeast(0),
                    pageSize = size,
                    sort = RadioSort.POPULARITY,
                ),
            )

            is RadioContainer.Genre -> search(
                client,
                RadioQuery(
                    tag = container.tag,
                    page = page.coerceAtLeast(0),
                    pageSize = size,
                    sort = RadioSort.POPULARITY,
                ),
            )

            is RadioContainer.Search -> search(context, container.query, size, client)
        }
    }

    private suspend fun search(client: RadioBrowserClient, query: RadioQuery): List<RadioStation> =
        when (val result = client.search(query)) {
            is RadioResult.Success -> result.value.also(::remember)
            is RadioResult.Failure -> emptyList()
        }
}
