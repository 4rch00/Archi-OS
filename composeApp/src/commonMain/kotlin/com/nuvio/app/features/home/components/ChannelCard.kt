package com.nuvio.app.features.home.components

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioAsyncImage as AsyncImage
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.home.MetaPreview

/** A TV channel: a small flat tile with its logo and the whole name, so many fit side by side. */
@Composable
internal fun ChannelCard(
    channel: MetaPreview,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)?,
) {
    val tokens = MaterialTheme.nuvio
    val logo = channel.logo ?: channel.rawPosterUrl ?: channel.poster
    var showsName by remember(logo) { mutableStateOf(logo.isNullOrBlank()) }
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .width(116.dp)
            .clip(shape)
            .combinedClickable(enabled = onClick != null, onLongClick = onLongClick) { onClick?.invoke() },
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().height(66.dp).background(tokens.colors.surface, shape),
            contentAlignment = Alignment.Center,
        ) {
            if (showsName) {
                Text(
                    text = channel.name.take(2).uppercase(),
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.colors.textMuted,
                )
            } else {
                AsyncImage(
                    model = logo,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    onError = { showsName = true },
                    modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
        // Never shortened: long names simply take another line.
        Text(
            text = channel.name,
            style = MaterialTheme.typography.labelMedium,
            color = tokens.colors.textPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
        )
    }
}
