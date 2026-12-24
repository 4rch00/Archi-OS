package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_export_default_tag
import nuvio.composeapp.generated.resources.music_export_m4a_detail
import nuvio.composeapp.generated.resources.music_export_mp3_detail
import nuvio.composeapp.generated.resources.music_export_remember
import nuvio.composeapp.generated.resources.music_export_remember_detail
import nuvio.composeapp.generated.resources.music_export_sheet_title
import org.jetbrains.compose.resources.stringResource

/** What each export format is, in a line a listener can choose by. */
@Composable
internal fun exportFormatDetail(format: MusicExportFormat): String = stringResource(
    when (format) {
        MusicExportFormat.M4a -> Res.string.music_export_m4a_detail
        MusicExportFormat.Mp3 -> Res.string.music_export_mp3_detail
    }
)

/**
 * The sheet for saving a copy of a downloaded song: the two formats as large cards side by side, each saying what it
 * is, the one used before marked. Tapping a card saves in that format. With the switch on, that choice also becomes
 * the default shown in Downloads settings.
 */
@Composable
internal fun ExportFormatSheet(
    songTitle: String,
    defaultExtension: String,
    onPick: (format: MusicExportFormat, makeDefault: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var makeDefault by remember { mutableStateOf(false) }
    DetailDialog {
        NpSheetHost(onDismiss = onDismiss) {
            NpSheetHeader(title = stringResource(Res.string.music_export_sheet_title), subtitle = songTitle)
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MusicExportFormat.entries.forEach { format ->
                    ExportFormatCard(
                        format = format,
                        isDefault = format.extension == defaultExtension,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        onClick = { onPick(format, makeDefault) }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            NpSheetRow(
                icon = null,
                title = stringResource(Res.string.music_export_remember),
                detail = stringResource(Res.string.music_export_remember_detail),
                checked = makeDefault,
                onClick = { makeDefault = !makeDefault },
            )
        }
    }
}

/** One format as a card: its name large, what it means under it, and a tag when it is the usual choice. */
@Composable
private fun ExportFormatCard(
    format: MusicExportFormat,
    isDefault: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(musicCorner(20.dp))
    Column(
        modifier
            .clip(shape)
            .background(NpColors.Card)
            .border(2.dp, if (isDefault) Color.White.copy(alpha = 0.85f) else Color.Transparent, shape)
            .semantics {
                role = Role.Button
                selected = isDefault
            }
            .clickable(onClick = onClick)
            .heightIn(min = 132.dp)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = format.extension.uppercase(),
                color = Color.White,
                fontFamily = MusicDisplay,
                fontSize = 28.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-1).sp
            )
            if (isDefault) {
                Text(
                    text = stringResource(Res.string.music_export_default_tag),
                    color = Color.Black,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }
        Text(
            text = exportFormatDetail(format),
            color = Color.White.copy(alpha = 0.68f),
            fontSize = 13.sp,
            lineHeight = 17.sp
        )
    }
}
