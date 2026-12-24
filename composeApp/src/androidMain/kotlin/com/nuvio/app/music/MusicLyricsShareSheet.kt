// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
package com.nuvio.app.music

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * Lets the listener pick up to six lines of the song's lyrics, choose a card style, and share
 * the card as a PNG through the system share sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyricsShareSheet(
    song: Song,
    lines: List<String>,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val cleaned = remember(lines) { LyricsShareText.cleanLines(lines) }
    var selected by remember(cleaned) {
        mutableStateOf(if (cleaned.isEmpty()) emptySet() else setOf(0))
    }
    var style by remember { mutableStateOf(LyricsShareStyle.CoverGradient) }
    var sharing by remember { mutableStateOf(false) }
    val chooserTitle = stringResource(Res.string.music_lyrics_share_chooser)
    val failedMessage = stringResource(Res.string.music_lyrics_share_failed)
    val maxLines = LyricsShareText.MAX_LINES

    fun dismiss() {
        scope.launch { dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = onDismiss) }
    }

    fun shareCard() {
        if (sharing || selected.isEmpty()) return
        val picked = selected.sorted().map { cleaned[it] }
        sharing = true
        scope.launch {
            val cover = loadLyricsShareCover(context, song)
            val file = runCatching {
                val bitmap = LyricsShareRenderer.render(
                    LyricsShareCard(
                        title = song.title,
                        artist = song.artist,
                        lines = picked,
                        style = style,
                        cover = cover,
                    ),
                )
                val written = LyricsShareFiles.write(context, bitmap)
                bitmap.recycle()
                written
            }.getOrNull()
            sharing = false
            val shared = file != null && runCatching {
                shareLyricsCardImage(context, file, chooserTitle)
            }.isSuccess
            if (!shared) Toast.makeText(context, failedMessage, Toast.LENGTH_SHORT).show()
        }
    }

    NuvioModalBottomSheet(
        onDismissRequest = { dismiss() },
        sheetState = sheetState,
        containerColor = NpColors.Sheet,
        contentColor = MusicPalette.text,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = stringResource(Res.string.music_lyrics_share_title),
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.88).sp,
            )
            Spacer(Modifier.height(4.dp))
            if (cleaned.isEmpty()) {
                Text(
                    text = stringResource(Res.string.music_lyrics_share_empty),
                    color = MusicPalette.textSecondary,
                    fontSize = 14.sp,
                )
                return@NuvioModalBottomSheet
            }
            Text(
                text = if (selected.size >= maxLines) {
                    stringResource(Res.string.music_lyrics_share_limit)
                } else {
                    stringResource(Res.string.music_lyrics_share_pick_hint)
                },
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(12.dp))
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp),
            ) {
                itemsIndexed(cleaned) { index, line ->
                    val picked = index in selected
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(musicCorner(14.dp)))
                            .background(if (picked) MusicPalette.accentSoft else MusicPalette.surface)
                            .border(
                                width = 1.dp,
                                color = if (picked) MusicPalette.accent else MusicPalette.border,
                                shape = RoundedCornerShape(musicCorner(14.dp)),
                            )
                            .clickable {
                                selected = LyricsShareText.toggleSelection(selected, index)
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text(
                            text = line,
                            color = if (picked) MusicPalette.text else MusicPalette.textSecondary,
                            fontSize = 16.sp,
                            fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(Res.string.music_lyrics_share_count, selected.size, maxLines),
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(Res.string.music_lyrics_share_style_heading),
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LyricsShareStyle.entries.forEach { option ->
                    MusicPill(
                        label = lyricsShareStyleLabel(option),
                        selected = style == option,
                        onClick = { style = option },
                        compact = true,
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            MusicPill(
                label = stringResource(Res.string.music_lyrics_share_action),
                selected = true,
                onClick = { shareCard() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun lyricsShareStyleLabel(style: LyricsShareStyle): String = when (style) {
    LyricsShareStyle.CoverGradient -> stringResource(Res.string.music_lyrics_share_style_gradient)
    LyricsShareStyle.BlurredCover -> stringResource(Res.string.music_lyrics_share_style_blurred)
    LyricsShareStyle.DarkPlain -> stringResource(Res.string.music_lyrics_share_style_dark)
    LyricsShareStyle.LightPlain -> stringResource(Res.string.music_lyrics_share_style_light)
}
