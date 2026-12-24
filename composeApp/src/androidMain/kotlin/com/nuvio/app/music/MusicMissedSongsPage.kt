package com.nuvio.app.music

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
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
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private const val MAX_ROWS = 200

/**
 * The songs an import could not match, each one opening the version picker. [onPick] settles one: it is pinned,
 * added where it was missed from, and taken off [misses].
 */
@Composable
internal fun MusicMissedSongsPage(
    misses: List<UnmatchedSong>,
    onPick: suspend (UnmatchedSong, Song) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picking by remember { mutableStateOf<UnmatchedSong?>(null) }
    val addedText = stringResource(Res.string.music_pick_added)

    SrcPage(
        title = stringResource(Res.string.music_svc_page_not_found),
        subtitle = null,
        onBack = onClose,
        overlay = {
            picking?.let { miss ->
                MusicVersionPickerSheet(
                    title = miss.title,
                    artist = miss.artist,
                    onPick = { song ->
                        picking = null
                        scope.launch {
                            onPick(miss, song)
                            Toast.makeText(context, String.format(addedText, song.title), Toast.LENGTH_SHORT).show()
                        }
                    },
                    onDismiss = { picking = null }
                )
            }
        }
    ) {
        if (misses.isEmpty()) {
            SrcStateCard(tone = SrcTone.Good, title = stringResource(Res.string.music_pick_all_done))
        } else {
            Text(
                text = stringResource(Res.string.music_pick_hint),
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(musicCorner(26.dp)))
                    .background(MusicPalette.surface)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                misses.take(MAX_ROWS).forEach { miss ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(musicCorner(14.dp)))
                            .clickable { picking = miss }
                            .padding(vertical = 4.dp)
                    ) {
                        Text(
                            text = miss.title,
                            color = MusicPalette.text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = listOfNotNull(miss.artist.takeIf { it.isNotBlank() }, miss.playlist).joinToString(" · "),
                            color = MusicPalette.textSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (misses.size > MAX_ROWS) {
                    Text(
                        text = stringResource(Res.string.music_pick_more, misses.size - MAX_ROWS),
                        color = MusicPalette.textSecondary,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}
