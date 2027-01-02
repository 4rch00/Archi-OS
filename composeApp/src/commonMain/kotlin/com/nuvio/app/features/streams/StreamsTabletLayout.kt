package com.nuvio.app.features.streams

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.i18n.localizedEpisodeTitle
import com.nuvio.app.core.ui.DesktopBackdropVerticalBias
import com.nuvio.app.core.ui.NuvioAsyncImage as AsyncImage
import com.nuvio.app.core.ui.desktopPageHorizontalPaddingForWidth
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** The title as a flat picture on top, the sources over the whole width below it. */
@Composable
internal fun TabletStreamsLayout(
    isEpisode: Boolean,
    title: String,
    logo: String?,
    poster: String?,
    background: String?,
    episodeThumbnail: String?,
    seasonNumber: Int?,
    episodeNumber: Int?,
    episodeTitle: String?,
    uiState: StreamsUiState,
    debridEnabled: Boolean,
    appendInstantServiceToDefaultName: Boolean,
    resumePositionMs: Long?,
    resumeProgressFraction: Float?,
    onStreamSelected: (stream: StreamItem, resumePositionMs: Long?, resumeProgressFraction: Float?) -> Unit,
    onStreamLongPress: (StreamItem) -> Unit,
    onStreamSecondaryClick: (StreamItem, Offset) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val page = MaterialTheme.colorScheme.background
    BoxWithConstraints(modifier.fillMaxSize().background(page)) {
        val side = desktopPageHorizontalPaddingForWidth(maxWidth.value)
        val header = (maxHeight * 0.32f).coerceIn(200.dp, 330.dp)
        (background ?: poster ?: episodeThumbnail)?.let { picture ->
            Box(Modifier.fillMaxWidth().height(header + 60.dp)) {
                AsyncImage(
                    model = picture,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    alignment = BiasAlignment(0f, DesktopBackdropVerticalBias),
                    contentScale = ContentScale.Crop,
                )
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to page.copy(alpha = 0.8f), 0.6f to page.copy(alpha = 0.1f))))
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to page.copy(alpha = 0.1f), 0.5f to page.copy(alpha = 0.3f), 1f to page)))
            }
        }
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().height(header).padding(horizontal = side).padding(bottom = 16.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                TitleLogo(title, logo)
                Column(Modifier.weight(1f)) {
                    if (isEpisode && seasonNumber != null && episodeNumber != null) {
                        Text(
                            stringResource(Res.string.streams_episode_badge, seasonNumber, episodeNumber),
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground,
                        )
                        episodeTitle?.takeIf { it.isNotBlank() }?.let {
                            Text(
                                localizedEpisodeTitle(it, episodeNumber) ?: it,
                                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    TitleFactsBlock(Modifier.padding(top = 6.dp).widthIn(max = 820.dp))
                }
                ResumeBanner(positionMs = resumePositionMs, progressFraction = resumeProgressFraction)
            }
            ProviderFilterRow(
                groups = uiState.groups,
                selectedFilter = uiState.selectedFilter,
                onFilterSelected = { addonId -> StreamsRepository.selectFilter(addonId) },
                orderable = true,
                more = uiState.moreSources,
                onRefresh = onRefresh,
                contentPadding = PaddingValues(horizontal = side, vertical = 8.dp),
            )
            StreamList(
                uiState = uiState,
                debridEnabled = debridEnabled,
                appendInstantServiceToDefaultName = appendInstantServiceToDefaultName,
                onStreamSelected = onStreamSelected,
                onStreamLongPress = onStreamLongPress,
                onStreamSecondaryClick = onStreamSecondaryClick,
                resumePositionMs = resumePositionMs,
                resumeProgressFraction = resumeProgressFraction,
                modifier = Modifier.weight(1f).padding(horizontal = (side - 12.dp).coerceAtLeast(0.dp)),
                columns = if (this@BoxWithConstraints.maxWidth >= 1000.dp) 2 else 1,
            )
        }
    }
}

@Composable
private fun TitleLogo(title: String, logo: String?) {
    var failed by remember(logo) { mutableStateOf(false) }
    if (!logo.isNullOrBlank() && !failed) {
        AsyncImage(
            model = logo,
            contentDescription = title,
            modifier = Modifier.height(84.dp).widthIn(max = 360.dp),
            alignment = Alignment.BottomStart,
            contentScale = ContentScale.Fit,
            onError = { failed = true },
        )
    } else {
        Text(
            title,
            modifier = Modifier.widthIn(max = 560.dp),
            style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}
