package com.nuvio.app.music

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_link_cancel
import nuvio.composeapp.generated.resources.music_link_error
import nuvio.composeapp.generated.resources.music_link_hint
import nuvio.composeapp.generated.resources.music_link_open
import nuvio.composeapp.generated.resources.music_link_paste
import nuvio.composeapp.generated.resources.music_link_title
import org.jetbrains.compose.resources.stringResource

/**
 * Asks for a pasted link. [onOpen] returns true when the link was understood and opened; the
 * dialog then closes itself through [onDismiss]. Otherwise it stays open with a plain message.
 */
@Composable
internal fun MusicLinkDialog(
    onOpen: (String) -> Boolean,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    val submit = {
        if (onOpen(text)) onDismiss() else failed = true
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.music_link_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        failed = false
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    singleLine = true,
                    placeholder = { Text(stringResource(Res.string.music_link_hint)) },
                    isError = failed,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }),
                )
                if (failed) {
                    Text(
                        text = stringResource(Res.string.music_link_error),
                        color = androidx.compose.material3.MaterialTheme.colorScheme.error,
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val pasted = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
                            ?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        if (pasted.isNotBlank()) {
                            text = pasted
                            failed = false
                        }
                    }) { Text(stringResource(Res.string.music_link_paste)) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { submit() }, enabled = text.isNotBlank()) {
                Text(stringResource(Res.string.music_link_open))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.music_link_cancel)) }
        },
    )
}
