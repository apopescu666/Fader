package com.fader.mobil.radio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Everything the user can combine in one search. */
data class RadioSearchCriteria(
    val text: String = "",
    val countryCode: String = "",
    val tag: String = "",
    val language: String = "",
    val sort: RadioSort = RadioSort.POPULARITY,
    val pageSize: Int = 50,
) {
    fun toQuery(page: Int): RadioQuery = RadioQuery(
        text = text,
        countryCode = countryCode,
        tag = tag,
        language = language,
        page = page,
        pageSize = pageSize,
        sort = sort,
    )
}

sealed interface RadioSearchState {

    data class Idle(val criteria: RadioSearchCriteria = RadioSearchCriteria()) : RadioSearchState

    data class Loading(
        val criteria: RadioSearchCriteria,
        val firstPage: Boolean,
    ) : RadioSearchState

    data class Loaded(
        val criteria: RadioSearchCriteria,
        val stations: List<RadioStation>,
        val page: Int,
        val endReached: Boolean,
        val loadingMore: Boolean = false,
    ) : RadioSearchState

    data class Failed(
        val criteria: RadioSearchCriteria,
        val reason: RadioFailure,
        val detail: String? = null,
    ) : RadioSearchState
}

/**
 * Debounced, cancellable, paginated search over a [RadioStationSource].
 *
 * Every update bumps a generation token: a response (or a failure) from an
 * older generation is dropped, so a slow request can never overwrite the
 * results of newer criteria. Paging appends to the same list and stops as soon
 * as the directory returns a short page.
 */
class RadioSearchController(
    private val source: RadioStationSource,
    private val scope: CoroutineScope,
    private val debounceMs: Long = 350L,
) {

    private val _state = MutableStateFlow<RadioSearchState>(RadioSearchState.Idle())
    val state: StateFlow<RadioSearchState> = _state.asStateFlow()

    private var searchJob: Job? = null
    private var token = 0L
    private var criteria = RadioSearchCriteria()
    private var stations: List<RadioStation> = emptyList()
    private var nextPage = 0
    private var endReached = true

    /** New criteria: cancels the pending request and debounces a fresh first page. */
    fun update(next: RadioSearchCriteria) {
        val normalized = next.copy(text = next.text.trim())
        if (normalized == criteria && _state.value is RadioSearchState.Loaded) return
        criteria = normalized
        token++
        val mine = token
        searchJob?.cancel()
        searchJob = scope.launch {
            if (debounceMs > 0) delay(debounceMs)
            if (mine != token) return@launch
            _state.value = RadioSearchState.Loading(normalized, firstPage = true)
            when (val result = source.search(normalized.toQuery(0))) {
                is RadioResult.Success -> {
                    if (mine != token) return@launch
                    stations = result.value
                    nextPage = 1
                    endReached = result.value.size < normalized.pageSize
                    _state.value = RadioSearchState.Loaded(
                        criteria = normalized,
                        stations = stations,
                        page = 0,
                        endReached = endReached,
                    )
                }

                is RadioResult.Failure -> {
                    if (mine != token) return@launch
                    stations = emptyList()
                    _state.value = RadioSearchState.Failed(
                        criteria = normalized,
                        reason = result.reason,
                        detail = result.detail,
                    )
                }
            }
        }
    }

    /** Loads the next page, if the current list is not complete yet. */
    fun loadMore() {
        val current = _state.value as? RadioSearchState.Loaded ?: return
        if (current.endReached || current.loadingMore) return
        val mine = token
        val page = nextPage
        _state.value = current.copy(loadingMore = true)
        scope.launch {
            when (val result = source.search(current.criteria.toQuery(page))) {
                is RadioResult.Success -> {
                    if (mine != token) return@launch
                    val known = stations.mapTo(HashSet()) { it.id }
                    val fresh = result.value.filter { known.add(it.id) }
                    stations = stations + fresh
                    nextPage = page + 1
                    endReached = result.value.size < current.criteria.pageSize
                    _state.value = RadioSearchState.Loaded(
                        criteria = current.criteria,
                        stations = stations,
                        page = page,
                        endReached = endReached,
                    )
                }

                is RadioResult.Failure -> {
                    if (mine != token) return@launch
                    // Keep the page already shown; the next scroll retries.
                    _state.value = current.copy(loadingMore = false)
                }
            }
        }
    }

    /** Drops any pending request and returns to an empty state. */
    fun cancel() {
        token++
        searchJob?.cancel()
        criteria = RadioSearchCriteria()
        stations = emptyList()
        nextPage = 0
        endReached = true
        _state.value = RadioSearchState.Idle()
    }

    /** Retries the current criteria without waiting for a new keystroke. */
    fun retry() {
        val failed = _state.value as? RadioSearchState.Failed ?: return
        update(failed.criteria)
    }
}
