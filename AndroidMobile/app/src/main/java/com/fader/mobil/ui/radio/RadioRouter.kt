package com.fader.mobil.ui.radio

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.fader.mobil.radio.RadioCustomStore
import com.fader.mobil.radio.RadioListOrigin
import com.fader.mobil.radio.RadioStation
import com.fader.mobil.ui.PlaybackState

/**
 * Phone-side radio navigation. The full player is rendered by FaderApp as an
 * overlay, so the list/search screen keeps its state when the player opens.
 */
@Composable
fun RadioRouter(
    route: RadioRoute,
    playback: PlaybackState,
    onExit: () -> Unit,
    onRoute: (RadioRoute) -> Unit,
    onPlay: (List<RadioStation>, Int, String, RadioListOrigin) -> Unit,
) {
    val context = LocalContext.current
    var showDialog by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<RadioStation?>(null) }

    when (route) {
        RadioRoute.Home -> RadioHomeScreen(
            onBack = onExit,
            onSearch = { onRoute(RadioRoute.Search) },
            onOpenFacets = { kind -> onRoute(RadioRoute.Facets(kind)) },
            onOpenList = { spec -> onRoute(RadioRoute.List(spec)) },
            onAddStation = {
                editing = null
                showDialog = true
            },
            onSettings = { onRoute(RadioRoute.Settings) },
        )

        RadioRoute.Search -> RadioSearchScreen(
            onBack = { onRoute(RadioRoute.Home) },
            onPlay = { stations, index ->
                onPlay(stations, index, "Search", RadioListOrigin.SEARCH)
            },
        )

        is RadioRoute.Facets -> RadioFacetsScreen(
            kind = route.kind,
            onBack = { onRoute(RadioRoute.Home) },
            onOpen = { spec -> onRoute(RadioRoute.List(spec)) },
        )

        is RadioRoute.List -> RadioStationsScreen(
            spec = route.spec,
            onBack = {
                onRoute(
                    when (route.spec) {
                        is RadioListSpec.Country -> RadioRoute.Facets(RadioFacetKind.COUNTRIES)
                        is RadioListSpec.Genre -> RadioRoute.Facets(RadioFacetKind.GENRES)
                        is RadioListSpec.Language -> RadioRoute.Facets(RadioFacetKind.LANGUAGES)
                        else -> RadioRoute.Home
                    },
                )
            },
            onPlay = { stations, index ->
                onPlay(stations, index, route.spec.title(), route.spec.origin())
            },
            onAddStation = if (route.spec is RadioListSpec.Custom) {
                {
                    editing = null
                    showDialog = true
                }
            } else {
                null
            },
            onEditStation = if (route.spec is RadioListSpec.Custom) {
                { station ->
                    editing = station
                    showDialog = true
                }
            } else {
                null
            },
            onDeleteStation = if (route.spec is RadioListSpec.Custom) {
                { station ->
                    RadioCustomStore.remove(context, station.id)
                }
            } else {
                null
            },
        )

        RadioRoute.Settings -> RadioSettingsScreen(
            onBack = { onRoute(RadioRoute.Home) },
        )
    }

    if (showDialog) {
        RadioStationDialog(
            initial = editing,
            onDismiss = {
                showDialog = false
                editing = null
            },
            onSave = { name, url, logo, country, genre, description ->
                val current = editing
                val saved = if (current == null) {
                    RadioCustomStore.add(context, name, url, logo, country, genre, description)
                } else {
                    RadioCustomStore.update(
                        context,
                        current.id,
                        name,
                        url,
                        logo,
                        country,
                        genre,
                        description,
                    )
                }
                if (saved == null) {
                    Toast.makeText(
                        context,
                        "Station not saved: check the HTTPS URL or the duplicate entry",
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    if (current != null) {
                        com.fader.mobil.core.FaderPlayer.updateRadioStation(saved)
                    }
                    showDialog = false
                    editing = null
                }
            },
        )
    }
}
