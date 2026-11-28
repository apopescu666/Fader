package com.fader.mobil.ui.radio

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fader.mobil.core.FaderPlayer
import com.fader.mobil.radio.RadioStation
import com.fader.mobil.ui.PlaybackState
import com.fader.mobil.ui.components.FIcon
import com.fader.mobil.ui.components.FaderIcon
import com.fader.mobil.ui.components.NowPlayingBars
import com.fader.mobil.ui.components.described
import com.fader.mobil.ui.theme.Accent
import com.fader.mobil.ui.theme.Bg
import com.fader.mobil.ui.theme.FavoriteRed
import com.fader.mobil.ui.theme.Surface1
import com.fader.mobil.ui.theme.Surface2
import com.fader.mobil.ui.theme.TextPrimary
import com.fader.mobil.ui.theme.TextSecondary
import com.fader.mobil.ui.theme.TextTertiary

@Composable
fun RadioPlayerScreen(
    playback: PlaybackState,
    isFavorite: Boolean,
    onClose: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onStop: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val station = FaderPlayer.currentStation
    val logo = station?.faviconUrl
    val bitmap = rememberRadioBitmap(station, 640)
    val rawAccent = rememberRadioAccent(logo, bitmap)
    val accent by animateColorAsState(
        targetValue = backgroundAccent(rawAccent),
        animationSpec = tween(durationMillis = 550),
        label = "radioBackgroundAccent",
    )
    val status = radioStatusLabel(playback.radioState, playback.isPlaying, playback.isLive)
    val showLive = playback.isLive &&
        playback.radioState != "ERROR" &&
        playback.radioState != "STOPPED"

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(accent.copy(alpha = 0.55f), Bg, Bg),
                ),
            ),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose, modifier = Modifier.size(44.dp).described("Close player")) {
                    FaderIcon(FIcon.ChevronDown, size = 22.dp, tint = TextPrimary)
                }
                Spacer(Modifier.weight(1f))
                if (showLive) LiveBadge()
            }

            Spacer(Modifier.height(14.dp))
            Box(
                Modifier
                    .size(300.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(Surface2),
                contentAlignment = Alignment.Center,
            ) {
                if (bitmap != null) {
                    androidx.compose.foundation.Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().padding(10.dp),
                    )
                } else {
                    androidx.compose.foundation.Image(
                        painter = androidx.compose.ui.res.painterResource(
                            com.fader.mobil.R.drawable.radio_station_fallback,
                        ),
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().padding(10.dp),
                    )
                }
            }

            Spacer(Modifier.height(22.dp))
            Text(
                playback.title ?: station?.name ?: "Radio",
                color = TextPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            if (!playback.artist.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    playback.artist,
                    color = TextSecondary,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                station?.name ?: "Radio station",
                color = Accent,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val quality = listOf(station?.qualityLabel.orEmpty(), station?.countryName.orEmpty())
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            if (quality.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(quality, color = TextTertiary, fontSize = 12.sp)
            }

            Spacer(Modifier.height(14.dp))
            if (status != null) {
                Text(status, color = TextSecondary, fontSize = 13.sp)
            }
            playback.radioError?.let { error ->
                Spacer(Modifier.height(6.dp))
                val mapped = runCatching {
                    com.fader.mobil.radio.RadioFailure.valueOf(error)
                }.getOrNull()
                Text(
                    if (mapped != null) {
                        RadioLists.failureMessage(mapped)
                    } else {
                        error
                    },
                    color = Color(0xFFFFB4AB),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
            }

            Spacer(Modifier.height(26.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onPrevious,
                    enabled = playback.canRadioPrevious,
                    modifier = Modifier.size(56.dp).described("Previous station"),
                ) {
                    FaderIcon(
                        FIcon.Previous,
                        size = 24.dp,
                        tint = if (playback.canRadioPrevious) TextPrimary else TextTertiary,
                    )
                }
                Box(
                    Modifier
                        .size(76.dp)
                        .clip(CircleShape)
                        .background(Accent)
                        .clickable(onClickLabel = if (playback.isPlaying) "Pause" else "Play", role = Role.Button, onClick = onToggle),
                    contentAlignment = Alignment.Center,
                ) {
                    FaderIcon(
                        if (playback.isPlaying) FIcon.Pause else FIcon.Play,
                        size = 28.dp,
                        tint = com.fader.mobil.ui.theme.AccentInk,
                    )
                }
                IconButton(
                    onClick = onNext,
                    enabled = playback.canRadioNext,
                    modifier = Modifier.size(56.dp).described("Next station"),
                ) {
                    FaderIcon(
                        FIcon.Next,
                        size = 24.dp,
                        tint = if (playback.canRadioNext) TextPrimary else TextTertiary,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier.size(52.dp).described(
                        if (isFavorite) "Remove station from favorites" else "Add station to favorites",
                    ),
                ) {
                    FaderIcon(
                        FIcon.Heart,
                        size = 24.dp,
                        tint = if (isFavorite) FavoriteRed else TextSecondary,
                    )
                }
                TextButton(onClick = onStop, modifier = Modifier.padding(start = 10.dp)) {
                    Text("Stop radio", color = TextSecondary, fontSize = 14.sp)
                }
            }
            Spacer(Modifier.height(20.dp))
            NowPlayingBars(tint = Accent.copy(alpha = 0.5f), height = 14.dp)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
fun RadioMiniPlayer(
    playback: PlaybackState,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    val station = FaderPlayer.currentStation
    val status = radioStatusLabel(playback.radioState, playback.isPlaying, playback.isLive)
    Surface(
        color = Surface1.copy(alpha = 0.98f),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clickable(onClickLabel = "Open radio player", onClick = onOpen),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioLogo(station, size = 44.dp, corner = 10.dp, targetPx = 160)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        playback.title ?: station?.name ?: "Radio",
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (playback.isLive && playback.radioState != "ERROR" && playback.radioState != "STOPPED") {
                        Spacer(Modifier.width(6.dp))
                        LiveBadge()
                    }
                }
                Text(
                    listOf(status.orEmpty(), playback.artist, station?.name.orEmpty())
                        .filter { it.isNotBlank() }
                        .joinToString(" · "),
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = onPrevious,
                enabled = playback.canRadioPrevious,
                modifier = Modifier.size(40.dp),
            ) {
                FaderIcon(FIcon.Previous, size = 18.dp, tint = if (playback.canRadioPrevious) TextPrimary else TextTertiary)
            }
            IconButton(onClick = onToggle, modifier = Modifier.size(40.dp)) {
                FaderIcon(if (playback.isPlaying) FIcon.Pause else FIcon.Play, size = 20.dp, tint = TextPrimary)
            }
            IconButton(
                onClick = onNext,
                enabled = playback.canRadioNext,
                modifier = Modifier.size(40.dp),
            ) {
                FaderIcon(FIcon.Next, size = 18.dp, tint = if (playback.canRadioNext) TextPrimary else TextTertiary)
            }
        }
    }
}

