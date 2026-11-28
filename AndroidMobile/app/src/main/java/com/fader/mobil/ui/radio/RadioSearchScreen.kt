package com.fader.mobil.ui.radio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fader.mobil.core.FaderPlayer
import com.fader.mobil.radio.RadioDirectory
import com.fader.mobil.radio.RadioFacet
import com.fader.mobil.radio.RadioFavoritesStore
import com.fader.mobil.radio.RadioResult
import com.fader.mobil.radio.RadioSearchController
import com.fader.mobil.radio.RadioSearchCriteria
import com.fader.mobil.radio.RadioSearchState
import com.fader.mobil.radio.RadioSort
import com.fader.mobil.radio.RadioStation
import com.fader.mobil.ui.components.Chip
import com.fader.mobil.ui.components.DividerLine
import com.fader.mobil.ui.components.EmptyHint
import com.fader.mobil.ui.components.FIcon
import com.fader.mobil.ui.components.FaderIcon
import com.fader.mobil.ui.components.SearchInput
import com.fader.mobil.ui.theme.Accent
import com.fader.mobil.ui.theme.TextSecondary
import com.fader.mobil.ui.theme.TextTertiary

@Composable
fun RadioSearchScreen(
    onBack: () -> Unit,
    onPlay: (List<RadioStation>, Int) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var sortName by rememberSaveable { mutableStateOf(RadioSort.POPULARITY.name) }
    var countryName by rememberSaveable { mutableStateOf("") }
    var countryCode by rememberSaveable { mutableStateOf("") }
    var genre by rememberSaveable { mutableStateOf("") }
    var language by rememberSaveable { mutableStateOf("") }
    var picker by remember { mutableStateOf<RadioFacetKind?>(null) }

    val sort = runCatching { RadioSort.valueOf(sortName) }.getOrDefault(RadioSort.POPULARITY)
    val controller = remember { RadioSearchController(RadioDirectory.client, scope, debounceMs = 350) }

    LaunchedEffect(text, sortName, countryCode, genre, language) {
        controller.update(
            RadioSearchCriteria(
                text = text,
                countryCode = countryCode,
                tag = genre,
                language = language,
                sort = sort,
            ),
        )
    }
    DisposableEffect(Unit) {
        onDispose { controller.cancel() }
    }

    val state by controller.state.collectAsState()
    val version = rememberRadioVersion()
    val favoriteIds = remember(version) {
        RadioFavoritesStore.all(context).mapTo(HashSet()) { it.id }
    }
    val playingId = if (FaderPlayer.isRadio) FaderPlayer.currentStation?.id else null
    val listState = rememberLazyListState()

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        RadioHeader(
            title = "Search stations",
            subtitle = "Name, country, genre and language",
            onBack = onBack,
            trailing = {
                RadioSortMenu(
                    selected = sort.label(),
                    options = RadioSort.entries.map { it.label() },
                    onSelect = { label ->
                        RadioSort.entries.firstOrNull { it.label() == label }?.let {
                            sortName = it.name
                        }
                    },
                )
            },
        )
        SearchInput(
            value = text,
            onValueChange = { text = it },
            placeholder = "Europa FM, jazz, radio romania…",
            autoFocus = true,
        )
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Chip(
                if (countryName.isBlank()) "Country" else countryName,
                active = countryName.isNotBlank(),
            ) { picker = RadioFacetKind.COUNTRIES }
            Chip(if (genre.isBlank()) "Genre" else genre, active = genre.isNotBlank()) {
                picker = RadioFacetKind.GENRES
            }
            Chip(if (language.isBlank()) "Language" else language, active = language.isNotBlank()) {
                picker = RadioFacetKind.LANGUAGES
            }
            if (countryName.isNotBlank() || genre.isNotBlank() || language.isNotBlank()) {
                Chip("Clear filters", active = false) {
                    countryName = ""
                    countryCode = ""
                    genre = ""
                    language = ""
                }
            }
        }
        Spacer(Modifier.height(8.dp))

        val loaded = state as? RadioSearchState.Loaded
        if (loaded != null && loaded.stations.isNotEmpty()) {
            Text(
                "${loaded.stations.size} stations",
                color = TextTertiary,
                fontSize = 12.sp,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }

        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            when (val current = state) {
                is RadioSearchState.Idle -> item {
                    EmptyHint("Search by station name, or combine country, genre and language.")
                }

                is RadioSearchState.Failed -> item {
                    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            RadioLists.failureMessage(current.reason),
                            color = TextSecondary,
                            fontSize = 15.sp,
                        )
                        Spacer(Modifier.height(10.dp))
                        TextButton(onClick = { controller.retry() }) { Text("Try again", color = Accent) }
                    }
                }

                is RadioSearchState.Loading -> item { RadioLoadingRow("Searching…") }

                is RadioSearchState.Loaded -> {
                    if (current.stations.isEmpty()) {
                        item {
                            EmptyHint("No stations match these filters. Try a shorter name or clear a filter.")
                        }
                    }
                    itemsIndexed(current.stations, key = { _, station -> station.id }) { index, station ->
                        RadioStationRow(
                            station = station,
                            playing = station.id == playingId,
                            favorite = station.id in favoriteIds,
                            onClick = { onPlay(current.stations, index) },
                            onFavorite = { RadioFavoritesStore.toggle(context, station) },
                        )
                        DividerLine(insetStart = 74.dp)
                    }
                    if (!current.endReached) {
                        item(key = "more") {
                            LaunchedEffect(current.stations.size) { controller.loadMore() }
                            RadioLoadingRow("Loading more stations…")
                        }
                    }
                }
            }
        }
    }

    picker?.let { kind ->
        RadioFacetPickerDialog(
            kind = kind,
            onDismiss = { picker = null },
            onPick = { entry ->
                when (kind) {
                    RadioFacetKind.COUNTRIES -> {
                        countryName = entry?.name.orEmpty()
                        countryCode = entry?.code.orEmpty()
                    }

                    RadioFacetKind.GENRES -> genre = entry?.name.orEmpty()
                    RadioFacetKind.LANGUAGES -> language = entry?.name.orEmpty()
                }
                picker = null
            },
        )
    }
}

@Composable
fun RadioLoadingRow(label: String) {
    Row(
        Modifier.fillMaxWidth().padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(color = Accent, strokeWidth = 2.dp, modifier = Modifier.width(18.dp).height(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, color = TextSecondary, fontSize = 13.sp)
    }
}

@Composable
fun RadioFacetPickerDialog(
    kind: RadioFacetKind,
    onDismiss: () -> Unit,
    onPick: (RadioFacetEntry?) -> Unit,
) {
    var items by remember { mutableStateOf<List<RadioFacetEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(kind) {
        loading = true
        when (val result = RadioLists.facets(kind)) {
            is RadioResult.Success -> items = result.value.map { facet ->
                RadioFacetEntry(facet.name, facet.count, facet.code)
            }.sortedByDescending { it.count }

            is RadioResult.Failure -> error = RadioLists.failureMessage(result.reason)
        }
        loading = false
    }

    val title = when (kind) {
        RadioFacetKind.COUNTRIES -> "Choose a country"
        RadioFacetKind.GENRES -> "Choose a genre"
        RadioFacetKind.LANGUAGES -> "Choose a language"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = com.fader.mobil.ui.theme.Surface1,
        title = { Text(title, color = com.fader.mobil.ui.theme.TextPrimary) },
        text = {
            Box(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                when {
                    loading -> RadioLoadingRow("Loading…")
                    error != null -> EmptyHint(error.orEmpty())
                    else -> LazyColumn {
                        item {
                            RadioFacetRow("Any", items.size) { onPick(null) }
                            DividerLine(insetStart = 16.dp)
                        }
                        itemsIndexed(items) { _, entry ->
                            val flag = if (kind == RadioFacetKind.COUNTRIES) countryFlag(entry.code) else null
                            RadioFacetRow(
                                listOfNotNull(flag, facetDisplayName(entry.name)).joinToString(" "),
                                entry.count,
                            ) {
                                onPick(entry)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close", color = Accent) }
        },
    )
}

internal fun RadioFacet.toEntry(): RadioFacetEntry = RadioFacetEntry(name, count, code)

@Composable
fun RadioEmptyIcon(text: String) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        FaderIcon(FIcon.Search, size = 26.dp, tint = TextTertiary)
        Spacer(Modifier.height(8.dp))
        Text(text, color = TextSecondary, fontSize = 13.sp)
    }
}
