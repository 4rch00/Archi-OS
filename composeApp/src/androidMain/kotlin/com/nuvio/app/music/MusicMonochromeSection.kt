// Adapted from Mochy Music's Monochrome module (https://github.com/realidkroo/Mochy-Music), GPL-3.0. Lossless streams come from Monochrome (https://monochrome.st), a third-party service.

package com.nuvio.app.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_monochrome_add_server
import nuvio.composeapp.generated.resources.music_monochrome_added
import nuvio.composeapp.generated.resources.music_monochrome_built_in
import nuvio.composeapp.generated.resources.music_monochrome_check
import nuvio.composeapp.generated.resources.music_monochrome_check_busy
import nuvio.composeapp.generated.resources.music_monochrome_check_reachable
import nuvio.composeapp.generated.resources.music_monochrome_check_unreachable
import nuvio.composeapp.generated.resources.music_monochrome_checking
import nuvio.composeapp.generated.resources.music_monochrome_problem_already_added
import nuvio.composeapp.generated.resources.music_monochrome_problem_not_link
import nuvio.composeapp.generated.resources.music_monochrome_problem_not_server
import nuvio.composeapp.generated.resources.music_monochrome_problem_unreachable
import nuvio.composeapp.generated.resources.music_monochrome_server_hint
import nuvio.composeapp.generated.resources.music_monochrome_servers
import nuvio.composeapp.generated.resources.music_monochrome_title
import nuvio.composeapp.generated.resources.music_setp_mono_data_saver
import nuvio.composeapp.generated.resources.music_setp_mono_remove_a11y
import nuvio.composeapp.generated.resources.music_setp_mono_switch_detail
import nuvio.composeapp.generated.resources.music_setp_mono_third_party_body
import nuvio.composeapp.generated.resources.music_setp_mono_third_party_title
import nuvio.composeapp.generated.resources.music_monochrome_remove
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The Sources page: the Monochrome switch, its servers and a place to add one. Off by default; a card says
 * plainly that it is a third-party service that can change or go offline.
 */
@Composable
internal fun MonochromeSettingsSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(false) }
    var servers by remember { mutableStateOf<List<MonochromeServer>>(emptyList()) }
    var link by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<StringResource?>(null) }
    val saving by MusicSettings.dataSaverActive.collectAsState()

    LaunchedEffect(Unit) {
        MusicMonochrome.init(context)
        MusicInnertubeXStreams.init(context)
        enabled = MusicMonochrome.enabled
        servers = MusicMonochrome.servers
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsCard {
            ToggleRow(
                icon = Icons.Default.HighQuality,
                title = stringResource(Res.string.music_monochrome_title),
                detail = stringResource(Res.string.music_setp_mono_switch_detail),
                checked = enabled,
                onChange = { on ->
                    MusicMonochrome.enabled = on
                    enabled = on
                },
                flat = true
            )
        }
        if (enabled && saving) SettingsNote(stringResource(Res.string.music_setp_mono_data_saver))

        MusicStateCard(
            icon = Icons.Default.Info,
            title = stringResource(Res.string.music_setp_mono_third_party_title),
            body = stringResource(Res.string.music_setp_mono_third_party_body),
        )

        Head(stringResource(Res.string.music_monochrome_servers))
        SettingsCard {
            servers.forEach { server ->
                ActionRow(
                    icon = Icons.Default.Dns,
                    title = server.name,
                    detail = server.url,
                ) {
                    if (server.builtIn) {
                        Text(
                            text = stringResource(Res.string.music_monochrome_built_in),
                            color = MusicPalette.textMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(end = 6.dp)
                        )
                    } else {
                        RoundIconButton(
                            icon = Icons.Default.Delete,
                            description = stringResource(Res.string.music_setp_mono_remove_a11y, server.name),
                            onClick = {
                                MusicMonochrome.removeServer(server.url)
                                servers = MusicMonochrome.servers
                            },
                        )
                    }
                }
            }
        }

        SettingsPanel(title = stringResource(Res.string.music_monochrome_add_server)) {
            MusicTextField(
                label = stringResource(Res.string.music_monochrome_add_server),
                value = link,
                placeholder = stringResource(Res.string.music_monochrome_server_hint),
                onValueChange = { link = it },
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MusicStatePill(
                    label = stringResource(Res.string.music_monochrome_add_server),
                    primary = true,
                    onClick = {
                        if (!working) {
                            scope.launch {
                                working = true
                                val problem = MusicMonochrome.addServer(link)
                                working = false
                                if (problem == null) {
                                    link = ""
                                    servers = MusicMonochrome.servers
                                    message = Res.string.music_monochrome_added
                                } else {
                                    message = monochromeProblemMessage(problem)
                                }
                            }
                        }
                    }
                )
                MusicStatePill(
                    label = stringResource(
                        if (working) Res.string.music_monochrome_checking else Res.string.music_monochrome_check
                    ),
                    onClick = {
                        if (!working) {
                            scope.launch {
                                working = true
                                message = monochromeConnectionMessage(MusicMonochrome.checkConnection())
                                working = false
                            }
                        }
                    }
                )
            }
            // A status line that is read out when it changes, so the result of a press is heard as well as seen.
            Text(
                text = message?.let { stringResource(it) }.orEmpty(),
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
    }
}

private fun monochromeProblemMessage(problem: MonochromeServerProblem): StringResource = when (problem) {
    MonochromeServerProblem.NotALink -> Res.string.music_monochrome_problem_not_link
    MonochromeServerProblem.Unreachable -> Res.string.music_monochrome_problem_unreachable
    MonochromeServerProblem.NotAServer -> Res.string.music_monochrome_problem_not_server
    MonochromeServerProblem.AlreadyAdded -> Res.string.music_monochrome_problem_already_added
}

private fun monochromeConnectionMessage(connection: MonochromeConnection): StringResource = when (connection) {
    MonochromeConnection.Reachable -> Res.string.music_monochrome_check_reachable
    MonochromeConnection.Busy -> Res.string.music_monochrome_check_busy
    MonochromeConnection.Unreachable -> Res.string.music_monochrome_check_unreachable
}
