package com.fader.mobil.ui.radio

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fader.mobil.core.FaderPlayer
import com.fader.mobil.radio.RadioFavoritesStore
import com.fader.mobil.radio.RadioHistoryStore
import com.fader.mobil.radio.RadioResult
import com.fader.mobil.radio.RadioStation
import com.fader.mobil.ui.components.Chip
import com.fader.mobil.ui.components.DividerLine
import com.fader.mobil.ui.components.EmptyHint
import com.fader.mobil.ui.components.SearchInput
import com.fader.mobil.ui.components.FIcon
import com.fader.mobil.ui.components.FaderIcon
import com.fader.mobil.ui.components.described
import com.fader.mobil.ui.theme.Accent
import com.fader.mobil.ui.theme.TextPrimary
import com.fader.mobil.ui.theme.TextSecondary
import kotlinx.coroutines.launch

private data class RemovalRequest(
    val ids: Set<String>,
    val title: String,
    val message: String,
    val confirmLabel: String = "Remove",
)

@Composable
fun RadioStationsScreen(
    spec: RadioListSpec,
    onBack: () -> Unit,
    onPlay: (List<RadioStation>, Int) -> Unit,
    onAddStation: (() -> Unit)? = null,
    onEditStation: ((RadioStation) -> Unit)? = null,
    onDeleteStation: ((RadioStation) -> Unit)? = null,
) {
    val context = LocalContext.current
    val version = rememberRadioVersion()
    val localSpec = spec is RadioListSpec.Favorites ||
        spec is RadioListSpec.Recent ||
        spec is RadioListSpec.Custom
    var stations by remember { mutableStateOf<List<RadioStation>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }
    var sort by rememberSaveable { mutableStateOf(com.fader.mobil.radio.RadioSort.POPULARITY) }
    // Search belongs to one list; opening another list starts clean.
    var query by rememberSaveable(spec.key()) { mutableStateOf("") }
    var appliedQuery by rememberSaveable(spec.key()) { mutableStateOf("") }
    var page by rememberSaveable(spec.key()) { mutableStateOf(0) }
    var hasMore by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    val isRecent = spec is RadioListSpec.Recent
    var selectionMode by rememberSaveable(spec.key()) { mutableStateOf(false) }
    var selectedIds by remember(spec.key()) { mutableStateOf<Set<String>>(emptySet()) }
    var removal by remember { mutableStateOf<RemovalRequest?>(null) }
    val scope = rememberCoroutineScope()

    // Local lists filter instantly; directory searches are debounced because
    // each keystroke is a different server-side query.
    LaunchedEffect(query, localSpec) {
        if (localSpec) {
            appliedQuery = query.trim()
        } else {
            kotlinx.coroutines.delay(300)
            appliedQuery = query.trim()
        }
    }

    LaunchedEffect(
        spec.key(),
        if (localSpec) version else 0,
        sort.name,
        if (localSpec) "" else appliedQuery,
        reload,
    ) {
        failure = null
        loadingMore = false
        page = 0
        when (val result = RadioLists.stations(
            context,
            spec,
            sort = sort,
            page = 0,
            query = appliedQuery,
        )) {
            is RadioResult.Success -> {
                stations = result.value
                hasMore = RadioLists.hasMore(spec, result.value.size)
            }

            is RadioResult.Failure -> {
                stations = emptyList()
                hasMore = false
                failure = RadioLists.failureMessage(result.reason)
            }
        }
    }

    LaunchedEffect(page) {
        if (page <= 0) return@LaunchedEffect
        loadingMore = true
        when (val result = RadioLists.stations(
            context,
            spec,
            sort = sort,
            page = page,
            query = appliedQuery,
        )) {
            is RadioResult.Success -> {
                val merged = (stations.orEmpty() + result.value).distinctBy { it.id }
                stations = merged
                hasMore = result.value.size >= RadioLists.PAGE_SIZE
            }

            is RadioResult.Failure -> {
                failure = RadioLists.failureMessage(result.reason)
            }
        }
        loadingMore = false
    }

    val favoriteIds = remember(version) {
        RadioFavoritesStore.all(context).mapTo(HashSet()) { it.id }
    }
    val playingId = if (FaderPlayer.isRadio) FaderPlayer.currentStation?.id else null
    val loaded = stations.orEmpty()
    val shown = if (RadioLists.supportsPaging(spec)) loaded else filterStations(loaded, query)
    val searching = query.isNotBlank()

    fun toggleSelection(stationId: String) {
        selectedIds = if (stationId in selectedIds) {
            selectedIds - stationId
        } else {
            selectedIds + stationId
        }
        if (selectedIds.isEmpty()) selectionMode = false
    }

    Column(Modifier.fillMaxSize()) {
        RadioHeader(
            title = listOfNotNull(
                (spec as? RadioListSpec.Country)?.let { countryFlag(it.code) },
                spec.title(),
            ).joinToString(" "),
            subtitle = when {
                isRecent && selectionMode -> "${selectedIds.size} selected"
                failure != null && loaded.isEmpty() -> "Unavailable"
                shown.isEmpty() && searching -> "No matches"
                else -> "${shown.size} stations"
            },
            onBack = onBack,
            action = if (spec is RadioListSpec.Custom && onAddStation != null) {
                {
                    TextButton(onClick = onAddStation) { Text("Add", color = Accent) }
                }
            } else {
                null
            },
            trailing = when {
                isRecent && shown.isNotEmpty() -> {
                    {
                        val actions = if (selectionMode) {
                            listOf(
                                RadioMenuAction(
                                    label = "Delete (${selectedIds.size})",
                                    enabled = selectedIds.isNotEmpty(),
                                    onClick = {
                                        removal = RemovalRequest(
                                            ids = selectedIds,
                                            title = "Remove ${selectedIds.size} stations?",
                                            message = "The selected stations will be removed from Recently played.",
                                        )
                                    },
                                ),
                                RadioMenuAction("Cancel") {
                                    selectionMode = false
                                    selectedIds = emptySet()
                                },
                            )
                        } else {
                            listOf(
                                RadioMenuAction("Select") { selectionMode = true },
                                RadioMenuAction("Clear") {
                                    removal = RemovalRequest(
                                        ids = loaded.map { it.id }.toSet(),
                                        title = "Clear Recently played?",
                                        message = "All ${loaded.size} stations will be removed from Recently played.",
                                        confirmLabel = "Clear",
                                    )
                                },
                            )
                        }
                        RadioActionMenu(actions)
                    }
                }

                !localSpec -> {
                    {
                        RadioSortMenu(
                            selected = sort.label(),
                            options = com.fader.mobil.radio.RadioSort.entries.map { it.label() },
                            onSelect = { label ->
                                com.fader.mobil.radio.RadioSort.entries
                                    .firstOrNull { it.label() == label }
                                    ?.let { sort = it }
                            },
                        )
                    }
                }

                else -> null
            },
        )

        SearchInput(
            value = query,
            onValueChange = { query = it },
            placeholder = "Search in this list",
            autoFocus = false,
        )

        when {
            failure != null && loaded.isEmpty() -> Column(Modifier.padding(24.dp)) {
                EmptyHint(failure.orEmpty())
                TextButton(onClick = { reload++ }) { Text("Try again", color = Accent) }
            }

            shown.isEmpty() -> EmptyHint(
                when {
                    searching -> "No stations in this list match your search."
                    spec is RadioListSpec.Favorites ->
                        "No favorite stations yet. Tap the heart on any station."

                    spec is RadioListSpec.Recent ->
                        "Stations you actually play will appear here."

                    spec is RadioListSpec.Custom ->
                        "Add your first station with a name and an HTTPS stream URL."

                    else -> "No stations here right now."
                },
            )

            else -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 6.dp)) {
                itemsIndexed(shown, key = { _, station -> station.id }) { index, station ->
                    var menu by remember(station.id) { mutableStateOf(false) }
                    val custom = spec is RadioListSpec.Custom && onEditStation != null && onDeleteStation != null
                    val dismissState = rememberSwipeToDismissBoxState()
                    val row: @Composable () -> Unit = {
                        RadioStationRow(
                        station = station,
                        playing = station.id == playingId,
                        favorite = station.id in favoriteIds,
                        selected = isRecent && selectionMode && station.id in selectedIds,
                        onLongClick = if (isRecent) {
                            {
                                if (selectionMode) {
                                    toggleSelection(station.id)
                                } else {
                                    selectionMode = true
                                    selectedIds = setOf(station.id)
                                }
                            }
                        } else {
                            null
                        },
                        onClick = {
                            if (isRecent && selectionMode) {
                                toggleSelection(station.id)
                            } else {
                                onPlay(shown, index)
                            }
                        },
                        onFavorite = { RadioFavoritesStore.toggle(context, station) },
                        trailing = if (custom) {
                            {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { RadioFavoritesStore.toggle(context, station) },
                                        modifier = Modifier.size(40.dp),
                                    ) {
                                        FaderIcon(
                                            FIcon.Heart,
                                            size = 18.dp,
                                            tint = if (station.id in favoriteIds) {
                                                com.fader.mobil.ui.theme.FavoriteRed
                                            } else {
                                                com.fader.mobil.ui.theme.TextTertiary
                                            },
                                        )
                                    }
                                    Box {
                                        IconButton(
                                            onClick = { menu = true },
                                            modifier = Modifier.size(40.dp).described("Station options"),
                                        ) {
                                            FaderIcon(FIcon.More, size = 18.dp, tint = TextSecondary)
                                        }
                                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                            DropdownMenuItem(
                                                text = { Text("Edit") },
                                                onClick = {
                                                    menu = false
                                                    onEditStation?.invoke(station)
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Delete") },
                                                onClick = {
                                                    menu = false
                                                    onDeleteStation?.invoke(station)
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            null
                        },
                        )
                    }
                    if (isRecent) {
                        SwipeToDismissBox(
                            state = dismissState,
                            enableDismissFromStartToEnd = false,
                            enableDismissFromEndToStart = true,
                            gesturesEnabled = !selectionMode,
                            backgroundContent = {
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .background(Color(0xFF8E1B22))
                                        .padding(horizontal = 24.dp),
                                    contentAlignment = Alignment.CenterEnd,
                                ) {
                                    Text(
                                        "Remove",
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                    )
                                }
                            },
                            onDismiss = {
                                removal = RemovalRequest(
                                    ids = setOf(station.id),
                                    title = "Remove station?",
                                    message = "\"${station.name}\" will be removed from Recently played.",
                                )
                                scope.launch { dismissState.reset() }
                            },
                        ) {
                            row()
                        }
                    } else {
                        row()
                    }
                    DividerLine(insetStart = 74.dp)
                }
                if (hasMore) {
                    item(key = "load-more") {
                        LaunchedEffect(shown.size) {
                            if (!loadingMore) page++
                        }
                        RadioLoadingRow("Loading more…")
                    }
                }
            }
        }

        removal?.let { request ->
            AlertDialog(
                onDismissRequest = { removal = null },
                title = { Text(request.title, color = TextPrimary) },
                text = { Text(request.message, color = TextSecondary) },
                confirmButton = {
                    TextButton(onClick = {
                        RadioHistoryStore.remove(context, request.ids)
                        stations = loaded.filterNot { it.id in request.ids }
                        selectedIds = emptySet()
                        selectionMode = false
                        removal = null
                    }) {
                        Text(request.confirmLabel, color = Accent)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { removal = null }) {
                        Text("Cancel", color = TextSecondary)
                    }
                },
            )
        }
    }
}

@Composable
fun RadioFacetsScreen(
    kind: RadioFacetKind,
    onBack: () -> Unit,
    onOpen: (RadioListSpec) -> Unit,
) {
    var entries by remember { mutableStateOf<List<RadioFacetEntry>>(emptyList()) }
    var failure by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var reload by remember { mutableStateOf(0) }
    var sort by rememberSaveable { mutableStateOf(FacetSort.STATIONS_DESC) }
    var query by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(kind, reload) {
        loading = true
        failure = null
        when (val result = RadioLists.facets(kind)) {
            is RadioResult.Success -> entries = result.value.map { RadioFacetEntry(it.name, it.count, it.code) }
                .sortedByDescending { it.count }

            is RadioResult.Failure -> failure = RadioLists.failureMessage(result.reason)
        }
        loading = false
    }

    val title = when (kind) {
        RadioFacetKind.COUNTRIES -> "Countries"
        RadioFacetKind.GENRES -> "Genres"
        RadioFacetKind.LANGUAGES -> "Languages"
    }
    val shown = sortFacets(filterFacets(entries, query), sort)

    Column(Modifier.fillMaxSize()) {
        RadioHeader(
            title = title,
            subtitle = if (entries.isEmpty()) null else "${shown.size} available",
            onBack = onBack,
            trailing = {
                RadioSortMenu(
                    selected = sort.label,
                    options = FacetSort.entries.map { it.label },
                    onSelect = { label ->
                        FacetSort.entries.firstOrNull { it.label == label }?.let { sort = it }
                    },
                )
            },
        )
        SearchInput(
            value = query,
            onValueChange = { query = it },
            placeholder = "Search $title",
            autoFocus = false,
        )

        when {
            loading -> RadioLoadingRow("Loading…")
            failure != null -> Column(Modifier.padding(24.dp)) {
                EmptyHint(failure.orEmpty())
                TextButton(onClick = { reload++ }) { Text("Try again", color = Accent) }
            }

            shown.isEmpty() -> EmptyHint(
                if (query.isBlank()) "Nothing available right now." else "No matches in this list.",
            )

            else -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
                itemsIndexed(shown, key = { _, entry -> entry.name }) { _, entry ->
                    val flag = if (kind == RadioFacetKind.COUNTRIES) countryFlag(entry.code) else null
                    RadioFacetRow(
                        listOfNotNull(flag, facetDisplayName(entry.name)).joinToString(" "),
                        entry.count,
                    ) {
                        onOpen(kind.toSpec(entry.name, entry.code))
                    }
                    DividerLine(insetStart = 16.dp)
                }
            }
        }
    }
}

@Composable
fun RadioSettingsScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var clickReporting by remember { mutableStateOf(com.fader.mobil.radio.RadioSettingsStore.clickReporting(context)) }
    val version = rememberRadioVersion()

    Column(Modifier.fillMaxSize()) {
        RadioHeader("Radio settings", "Privacy and local data", onBack)
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            item {
                com.fader.mobil.ui.components.SectionHeader("Privacy")
                com.fader.mobil.ui.components.FaderCard {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Send station play counts", color = com.fader.mobil.ui.theme.TextPrimary, fontSize = 16.sp)
                            Text(
                                "Off by default. When enabled, Fader tells the Radio Browser " +
                                    "directory which station you started. No account, no tracking.",
                                color = TextSecondary,
                                fontSize = 12.sp,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        androidx.compose.material3.Switch(
                            checked = clickReporting,
                            onCheckedChange = {
                                clickReporting = it
                                com.fader.mobil.radio.RadioSettingsStore.setClickReporting(context, it)
                            },
                        )
                    }
                }
            }
            item {
                com.fader.mobil.ui.components.SectionHeader("Local data")
                com.fader.mobil.ui.components.FaderCard {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Recently played", color = com.fader.mobil.ui.theme.TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { com.fader.mobil.radio.RadioHistoryStore.clear(context) }) {
                            Text("Clear", color = Accent)
                        }
                    }
                    DividerLine()
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Station logo cache", color = com.fader.mobil.ui.theme.TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            com.fader.mobil.radio.RadioDirectory.artworkCache(context).clear()
                        }) {
                            Text("Clear", color = Accent)
                        }
                    }
                }
            }
            item {
                com.fader.mobil.ui.components.SectionHeader("About")
                EmptyHint(
                    "Radio is a third, independent source next to local and NAS music. " +
                        "Only HTTPS streams are played. Favorites and history stay on this phone.",
                )
            }
        }
    }
}
