package com.nuvio.app.music

import com.nuvio.app.AppLoadingProfileAvatar
import com.nuvio.app.features.profiles.ProfileRepository

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_entry_profile
import nuvio.composeapp.generated.resources.music_profile_summary
import nuvio.composeapp.generated.resources.music_profile_summary_empty
import org.jetbrains.compose.resources.stringResource

/**
 * The card that opens the listening profile, first on the Settings page. It is tinted with the accent, shows how many
 * plays and artists the profile holds, and, once there is history, the covers of the artists played most.
 */
@Composable
internal fun ListeningProfileCard(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { MusicListeningStore.init(context) }
    // read again whenever the stats change
    @Suppress("UNUSED_VARIABLE")
    val revision by MusicListeningStore.statsRevision.collectAsState()
    val plays = MusicListeningStore.totalPlays
    val artists = MusicListeningStore.artistCount
    val recents by MusicLibrary.recents.collectAsState()
    val liked by MusicLibrary.liked.collectAsState()
    // the covers of the songs played most, taken from the songs the library still knows a picture for
    val covers = remember(revision, recents, liked) {
        runCatching {
            val pictures = (liked + recents).filter { !it.thumbnailUrl.isNullOrBlank() }
                .associate { it.videoId to it.thumbnailUrl.orEmpty() }
            MusicListeningStore.allTracks().sortedByDescending { it.plays }
                .mapNotNull { pictures[it.videoId] }.distinct().take(4)
        }.getOrDefault(emptyList())
    }
    val profile = ProfileRepository.state.collectAsState().value.activeProfile
    val title = stringResource(Res.string.music_entry_profile)
    val stats = if (plays > 0) {
        stringResource(Res.string.music_profile_summary, plays, artists)
    } else {
        stringResource(Res.string.music_profile_summary_empty)
    }
    // whose profile it is: the Nuvio profile in use
    val summary = profile?.name?.takeIf { it.isNotBlank() }?.let { "$it · $stats" } ?: stats
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(musicCorner(24.dp))
    val accent = MusicPalette.accent
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    0f to accent.copy(alpha = if (focused) 0.42f else 0.30f),
                    1f to Color(0xFF101012)
                )
            )
            .semantics { role = Role.Button }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onOpen)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (profile != null) {
            AppLoadingProfileAvatar(profile = profile, modifier = Modifier.size(52.dp))
        } else Box(
            Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(accent),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Default.GraphicEq,
                contentDescription = null,
                tint = Color(0xFF0B0B0D),
                modifier = Modifier.size(28.dp)
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 19.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.6).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = summary,
                color = MusicPalette.textSecondary,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (covers.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy((-10).dp)) {
                covers.forEach { url ->
                    AsyncImage(
                        model = url,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF26262A))
                    )
                }
            }
        }
        Icon(
            Icons.Default.ChevronRight,
            contentDescription = null,
            tint = MusicPalette.textSecondary,
            modifier = Modifier.size(22.dp).padding(start = 0.dp)
        )
    }
}
