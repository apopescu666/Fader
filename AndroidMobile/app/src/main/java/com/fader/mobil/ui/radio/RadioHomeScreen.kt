package com.fader.mobil.ui.radio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fader.mobil.radio.RadioCustomStore
import com.fader.mobil.radio.RadioFavoritesStore
import com.fader.mobil.radio.RadioHistoryStore
import com.fader.mobil.ui.components.DividerLine
import com.fader.mobil.ui.components.FIcon
import com.fader.mobil.ui.components.FaderCard
import com.fader.mobil.ui.components.FaderIcon
import com.fader.mobil.ui.components.SectionHeader
import com.fader.mobil.ui.components.described
import com.fader.mobil.ui.theme.FieldBg
import com.fader.mobil.ui.theme.TextPrimary
import com.fader.mobil.ui.theme.TextSecondary
import com.fader.mobil.ui.theme.TextTertiary

@Composable
fun RadioHomeScreen(
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onOpenFacets: (RadioFacetKind) -> Unit,
    onOpenList: (RadioListSpec) -> Unit,
    onAddStation: () -> Unit,
    onSettings: () -> Unit,
) {
    val context = LocalContext.current
    val version = rememberRadioVersion()
    val favorites = remember(version) { RadioFavoritesStore.all(context) }
    val recents = remember(version) { RadioHistoryStore.all(context) }
    val customs = remember(version) { RadioCustomStore.all(context) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        RadioHeader(
            title = "Radio",
            subtitle = "Live stations, original logos, real-time track info",
            onBack = onBack,
            action = {
                IconButton(onClick = onSettings, modifier = Modifier.size(44.dp).described("Radio settings")) {
                    FaderIcon(FIcon.Sliders, size = 20.dp, tint = TextSecondary)
                }
            },
        )

        Spacer(Modifier.height(6.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(FieldBg)
                .clickable(onClickLabel = "Search radio stations", role = Role.Button, onClick = onSearch)
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FaderIcon(FIcon.Search, size = 18.dp, tint = TextTertiary)
            Spacer(Modifier.width(10.dp))
            Text(
                "Search stations, genres, countries",
                color = TextTertiary,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        SectionHeader("Your radio")
        FaderCard {
            RadioNavRow(
                icon = FIcon.Heart,
                title = "Favorites",
                subtitle = if (favorites.isEmpty()) "No favorite stations yet" else "${favorites.size} stations",
            ) { onOpenList(RadioListSpec.Favorites) }
            DividerLine()
            RadioNavRow(
                icon = FIcon.Queue,
                title = "Recently played",
                subtitle = if (recents.isEmpty()) "Stations you play will appear here" else "${recents.size} stations",
            ) { onOpenList(RadioListSpec.Recent) }
            DividerLine()
            RadioNavRow(
                icon = FIcon.Target,
                title = "Popular stations",
                subtitle = "Most clicked today",
            ) { onOpenList(RadioListSpec.Popular) }
        }

        SectionHeader("Discover")
        FaderCard {
            RadioNavRow(FIcon.Cloud, "Countries", "Browse stations by country") {
                onOpenFacets(RadioFacetKind.COUNTRIES)
            }
            DividerLine()
            RadioNavRow(FIcon.Albums, "Genres", "Jazz, rock, classical and more") {
                onOpenFacets(RadioFacetKind.GENRES)
            }
            DividerLine()
            RadioNavRow(FIcon.Lines, "Languages", "Stations by spoken language") {
                onOpenFacets(RadioFacetKind.LANGUAGES)
            }
        }

        SectionHeader("Your stations")
        FaderCard {
            RadioNavRow(FIcon.Plus, "Add a station", "Name and an HTTPS stream URL") { onAddStation() }
            if (customs.isNotEmpty()) {
                DividerLine()
                RadioNavRow(
                    FIcon.Server,
                    "Custom stations",
                    "${customs.size} saved",
                ) { onOpenList(RadioListSpec.Custom) }
            }
        }

        SectionHeader("Settings")
        FaderCard {
            RadioNavRow(FIcon.Sliders, "Radio settings", "Privacy and local data") { onSettings() }
        }
        Spacer(Modifier.height(28.dp))
    }
}
