package com.fader.mobil.ui.radio

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fader.mobil.radio.RadioChangeNotifier
import com.fader.mobil.radio.RadioStation
import com.fader.mobil.ui.components.FaderIcon
import com.fader.mobil.ui.components.FIcon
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

/** Re-reads radio data whenever favorites/history/custom stations change. */
@Composable
fun rememberRadioVersion(): Int {
    var version by remember { mutableStateOf(0) }
    DisposableEffect(Unit) {
        val listener = RadioChangeNotifier.Listener { version++ }
        RadioChangeNotifier.addListener(listener)
        onDispose { RadioChangeNotifier.removeListener(listener) }
    }
    return version
}

/** Station logo, fitted (never stretched), with a calm fallback. */
@Composable
fun RadioLogo(
    station: RadioStation?,
    size: Dp,
    corner: Dp = 12.dp,
    targetPx: Int = 256,
) {
    val bitmap = rememberRadioBitmap(station, targetPx)
    RadioLogoBox(bitmap, size, corner)
}

@Composable
fun RadioLogo(
    url: String?,
    size: Dp,
    corner: Dp = 12.dp,
    targetPx: Int = 256,
) {
    val bitmap = rememberRadioBitmap(url, targetPx)
    RadioLogoBox(bitmap, size, corner)
}

@Composable
private fun RadioLogoBox(bitmap: Bitmap?, size: Dp, corner: Dp) {
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(Surface2),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                // Fit inside both axes: wide or tall logos keep their ratios.
                modifier = Modifier
                    .fillMaxSize()
                    .padding(3.dp),
            )
        } else {
            Image(
                painter = painterResource(com.fader.mobil.R.drawable.radio_station_fallback),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
fun LiveBadge(modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFFE53945))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(5.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color.White),
        )
        Spacer(Modifier.width(4.dp))
        Text("LIVE", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}

/** "Connecting…", "Buffering…", "Reconnecting…" or null when stable. */
fun radioStatusLabel(state: String?, isPlaying: Boolean, isLive: Boolean): String? = when (state) {
    "CONNECTING" -> "Connecting…"
    "BUFFERING" -> "Buffering…"
    "RECONNECTING" -> "Reconnecting…"
    "PAUSED" -> "Paused"
    "ERROR" -> "Station unavailable"
    "STOPPED" -> "Stopped"
    "PLAYING" -> if (isPlaying) null else "Paused"
    else -> null
}

@Composable
fun RadioStationRow(
    station: RadioStation,
    playing: Boolean,
    favorite: Boolean,
    onClick: () -> Unit,
    onFavorite: () -> Unit,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val interaction = if (onLongClick != null) {
        Modifier.combinedClickable(
            onClickLabel = if (selected) "Deselect ${station.name}" else "Play ${station.name}",
            role = Role.Button,
            onClick = onClick,
            onLongClick = onLongClick,
        )
    } else {
        Modifier.clickable(
            onClickLabel = "Play ${station.name}",
            role = Role.Button,
            onClick = onClick,
        )
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .background(
                if (selected) Accent.copy(alpha = 0.14f) else Bg,
            )
            .then(interaction)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioLogo(station, size = 48.dp, targetPx = 160)
        Spacer(Modifier.width(12.dp))
        if (selected) {
            Text("✓", color = Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    station.name,
                    color = if (playing) Accent else TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (playing) {
                    Spacer(Modifier.width(8.dp))
                    NowPlayingBars(height = 12.dp)
                }
            }
            val details = listOf(
                station.countryName,
                station.genreLabel,
                station.qualityLabel,
            ).filter { it.isNotBlank() }.joinToString(" · ")
            if (details.isNotBlank()) {
                Text(
                    details,
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!station.playable) {
                Text(
                    "Not an HTTPS stream",
                    color = Color(0xFFFFB4AB),
                    fontSize = 11.sp,
                )
            }
        }
        if (trailing != null) {
            trailing()
        } else {
            IconButton(
                onClick = onFavorite,
                modifier = Modifier.size(44.dp).described(
                    if (favorite) "Remove ${station.name} from favorites" else "Add ${station.name} to favorites",
                ),
            ) {
                FaderIcon(
                    FIcon.Heart,
                    size = 20.dp,
                    tint = if (favorite) FavoriteRed else TextTertiary,
                )
            }
        }
    }
}

@Composable
fun RadioNavRow(
    icon: FIcon,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClickLabel = title, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(Surface2),
            contentAlignment = Alignment.Center,
        ) {
            FaderIcon(icon, size = 19.dp, tint = Accent)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, color = TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        FaderIcon(FIcon.ChevronRight, size = 13.dp, tint = TextTertiary)
    }
}

@Composable
fun RadioFacetRow(name: String, count: Int, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(onClickLabel = name, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            name,
            color = TextPrimary,
            fontSize = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            "$count",
            color = TextTertiary,
            fontSize = 13.sp,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.End,
            modifier = Modifier
                .padding(start = 12.dp)
                .widthIn(min = 48.dp),
        )
    }
}

@Composable
fun RadioHeader(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    action: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.size(44.dp).described("Back"),
        ) {
            FaderIcon(FIcon.ChevronLeft, size = 20.dp, tint = TextPrimary)
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, color = TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        action?.invoke()
        trailing?.invoke()
    }
}

data class RadioMenuAction(
    val label: String,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/** Three-dot actions menu used in the top-right corner of radio screens. */
@Composable
fun RadioActionMenu(actions: List<RadioMenuAction>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { open = true },
            modifier = Modifier.size(44.dp).described("More options"),
        ) {
            FaderIcon(FIcon.More, size = 20.dp, tint = TextSecondary)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            actions.forEach { action ->
                DropdownMenuItem(
                    text = { Text(action.label, color = TextPrimary) },
                    enabled = action.enabled,
                    onClick = {
                        open = false
                        action.onClick()
                    },
                )
            }
        }
    }
}

/** Three-dot sort menu used in the top-right corner of radio screens. */
@Composable
fun RadioSortMenu(
    selected: String,
    options: List<String>,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { open = true },
            modifier = Modifier.size(44.dp).described("Sort stations"),
        ) {
            FaderIcon(FIcon.More, size = 20.dp, tint = TextSecondary)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            if (option == selected) "✓ $option" else option,
                            color = if (option == selected) Accent else TextPrimary,
                        )
                    },
                    onClick = {
                        open = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

@Composable
fun RadioCardDivider(insetStart: Dp = 62.dp) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = insetStart)
            .size(width = 1.dp, height = 1.dp)
            .background(Color.Transparent),
    )
}
