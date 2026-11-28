package com.fader.mobil.ui.radio

import android.content.Context
import com.fader.mobil.radio.RadioBrowserClient
import com.fader.mobil.radio.RadioCustomStore
import com.fader.mobil.radio.RadioDirectory
import com.fader.mobil.radio.RadioFailure
import com.fader.mobil.radio.RadioFacet
import com.fader.mobil.radio.RadioFavoritesStore
import com.fader.mobil.radio.RadioHistoryStore
import com.fader.mobil.radio.RadioQuery
import com.fader.mobil.radio.RadioResult
import com.fader.mobil.radio.RadioStation
import com.fader.mobil.radio.RadioSort

/**
 * Loaders for the phone lists. Local lists never touch the network; directory
 * lists go through the existing client (bounded, cached, HTTPS-only).
 */
object RadioLists {

    suspend fun stations(
        context: Context,
        spec: RadioListSpec,
        client: RadioBrowserClient = RadioDirectory.client,
        sort: RadioSort = RadioSort.POPULARITY,
        page: Int = 0,
        query: String = "",
    ): RadioResult<List<RadioStation>> = when (spec) {
        RadioListSpec.Favorites -> RadioResult.Success(RadioFavoritesStore.all(context))
        RadioListSpec.Recent -> RadioResult.Success(RadioHistoryStore.all(context))
        RadioListSpec.Custom -> RadioResult.Success(RadioCustomStore.all(context))
        RadioListSpec.Popular -> when (val result = client.popular(POPULAR_LIMIT)) {
            is RadioResult.Success -> RadioResult.Success(sortLocal(result.value, sort))
            is RadioResult.Failure -> result
        }

        is RadioListSpec.Country -> client.search(
            RadioQuery(
                text = query.trim(),
                countryCode = spec.code,
                page = page,
                pageSize = PAGE_SIZE,
                sort = sort,
            ),
        )

        is RadioListSpec.Genre -> client.search(
            RadioQuery(
                text = query.trim(),
                tag = spec.tag,
                page = page,
                pageSize = PAGE_SIZE,
                sort = sort,
            ),
        )

        is RadioListSpec.Language -> client.search(
            RadioQuery(
                text = query.trim(),
                language = spec.language,
                page = page,
                pageSize = PAGE_SIZE,
                sort = sort,
            ),
        )
    }

    /** Directory lists are paginated; local lists and the fixed top-click feed are not. */
    fun supportsPaging(spec: RadioListSpec): Boolean = when (spec) {
        is RadioListSpec.Country, is RadioListSpec.Genre, is RadioListSpec.Language -> true
        else -> false
    }

    fun hasMore(spec: RadioListSpec, loadedCount: Int): Boolean =
        supportsPaging(spec) && loadedCount >= PAGE_SIZE

    /** Popular is a fixed top-click feed; reorder its 60 entries locally. */
    private fun sortLocal(stations: List<RadioStation>, sort: RadioSort): List<RadioStation> =
        when (sort) {
            RadioSort.NAME -> stations.sortedBy { it.name.lowercase() }
            RadioSort.BITRATE -> stations.sortedByDescending { it.bitrateKbps }
            RadioSort.POPULARITY -> stations
        }

    suspend fun facets(
        kind: RadioFacetKind,
        client: RadioBrowserClient = RadioDirectory.client,
    ): RadioResult<List<RadioFacet>> = when (kind) {
        RadioFacetKind.COUNTRIES -> client.countries()
        RadioFacetKind.GENRES -> client.genres()
        RadioFacetKind.LANGUAGES -> client.languages()
    }

    fun failureMessage(reason: RadioFailure?): String = when (reason) {
        RadioFailure.NETWORK -> "No internet connection"
        RadioFailure.TIMEOUT -> "The station directory timed out"
        RadioFailure.SERVER -> "The radio directory is unavailable"
        RadioFailure.CLIENT -> "The radio directory rejected the request"
        RadioFailure.PARSE -> "The station list could not be read"
        RadioFailure.INSECURE -> "Insecure stream blocked"
        RadioFailure.TOO_LARGE -> "Image too large"
        RadioFailure.UNSUPPORTED -> "Unsupported stream"
        RadioFailure.UNAVAILABLE -> "Radio directory unavailable"
        null -> "Radio directory unavailable"
    }

    private const val POPULAR_LIMIT = 60
    const val PAGE_SIZE = 100
}
