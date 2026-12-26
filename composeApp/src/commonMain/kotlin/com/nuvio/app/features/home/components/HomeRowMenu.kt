package com.nuvio.app.features.home.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.home_row_customize
import nuvio.composeapp.generated.resources.home_row_down
import nuvio.composeapp.generated.resources.home_row_hidden
import nuvio.composeapp.generated.resources.home_row_hide
import nuvio.composeapp.generated.resources.home_row_options
import nuvio.composeapp.generated.resources.home_row_to_top
import nuvio.composeapp.generated.resources.home_row_undo
import nuvio.composeapp.generated.resources.home_row_up
import org.jetbrains.compose.resources.stringResource

/** Hide and move a row right where it is. */
@Composable
internal fun HomeRowMenu(
    rowKey: String,
    title: String,
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    onCustomize: (() -> Unit)?,
) {
    val tokens = MaterialTheme.nuvio
    val hidden = stringResource(Res.string.home_row_hidden, title)
    val undo = stringResource(Res.string.home_row_undo)
    Box {
        Box(
            modifier = Modifier.size(32.dp).clip(CircleShape).clickable { onOpenChange(true) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreHoriz,
                contentDescription = stringResource(Res.string.home_row_options),
                tint = tokens.colors.textMuted,
                modifier = Modifier.size(20.dp),
            )
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { onOpenChange(false) },
            containerColor = tokens.colors.surfacePopover,
            shape = tokens.shapes.compactCard,
        ) {
            @Composable
            fun entry(text: String, action: () -> Unit) = DropdownMenuItem(
                text = { Text(text) },
                onClick = {
                    onOpenChange(false)
                    action()
                },
            )
            entry(stringResource(Res.string.home_row_hide)) {
                HomeCatalogSettingsRepository.setEnabled(rowKey, false)
                NuvioToastController.show(
                    message = hidden,
                    durationMillis = 6000L,
                    actionLabel = undo,
                    onAction = { HomeCatalogSettingsRepository.setEnabled(rowKey, true) },
                )
            }
            entry(stringResource(Res.string.home_row_to_top)) { HomeCatalogSettingsRepository.moveToTop(rowKey) }
            entry(stringResource(Res.string.home_row_up)) { HomeCatalogSettingsRepository.moveVisible(rowKey, -1) }
            entry(stringResource(Res.string.home_row_down)) { HomeCatalogSettingsRepository.moveVisible(rowKey, 1) }
            if (onCustomize != null) entry(stringResource(Res.string.home_row_customize), onCustomize)
        }
    }
}
