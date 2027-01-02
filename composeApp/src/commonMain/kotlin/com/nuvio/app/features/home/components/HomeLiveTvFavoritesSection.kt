package com.nuvio.app.features.home.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioAsyncImage as AsyncImage
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvioDesktopDragScroll
import com.nuvio.app.features.home.HomeLiveTvFavoritesSource
import com.nuvio.app.features.home.HomeLiveTvFavoriteChannel

@Composable
internal fun HomeLiveTvFavoritesSection(
    channels: List<HomeLiveTvFavoriteChannel>,
    sectionPadding: Dp,
    onChannelClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    canHide: Boolean = true,
) {
    if (channels.isEmpty()) return
    val listState = rememberLazyListState()
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = sectionPadding, end = sectionPadding, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Live TV",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
            )
            if (canHide) IconButton(onClick = {
                HomeLiveTvFavoritesSource.setShown(false)
                NuvioToastController.show(tr("Channels hidden from the home page"), actionLabel = tr("Undo"), onAction = { HomeLiveTvFavoritesSource.setShown(true) })
            }) {
                Icon(Icons.Rounded.VisibilityOff, contentDescription = tr("Hide this row"), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        }
        LazyRow(
            state = listState,
            modifier = Modifier.nuvioDesktopDragScroll(listState),
            contentPadding = PaddingValues(horizontal = sectionPadding),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(channels, key = HomeLiveTvFavoriteChannel::key) { channel ->
                FavoriteLiveChannelCard(channel = channel, onClick = { onChannelClick(channel.key) })
            }
        }
    }
}

@Composable
private fun FavoriteLiveChannelCard(
    channel: HomeLiveTvFavoriteChannel,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(13.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val outline by animateColorAsState(
        if (hovered) Color.White.copy(alpha = 0.86f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f),
        label = "favorite_live_channel_outline",
    )
    Row(
        Modifier.width(430.dp)
            .height(102.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.82f))
            .border(if (hovered) 1.5.dp else 1.dp, outline, shape)
            .hoverable(interactionSource)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(width = 82.dp, height = 78.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = channel.logo,
                contentDescription = "${channel.name} logo",
                modifier = Modifier.fillMaxWidth(0.78f).fillMaxHeight(0.78f),
                contentScale = ContentScale.Fit,
            )
        }
        Spacer(Modifier.width(11.dp))
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "LIVE",
                    modifier = Modifier.clip(RoundedCornerShape(4.dp))
                        .background(Color(0xFF12BFD2))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    color = Color.White,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.35.sp,
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    channel.nowPlaying ?: channel.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                buildString {
                    if (channel.channelNumber > 0) append(channel.channelNumber).append("  ")
                    append(channel.name)
                    channel.remainingLabel?.let { append(" · ").append(it) }
                },
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFD0D4DA),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            channel.progressFraction?.let { progress ->
                Box(
                    Modifier.fillMaxWidth().height(3.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.25f)),
                ) {
                    Box(
                        Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight()
                            .background(Color(0xFF80D5E4)),
                    )
                }
            }
            Text(
                channel.nextProgramLabel.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFD0D4DA),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
