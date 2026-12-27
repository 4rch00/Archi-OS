package com.nuvio.tv.music

import com.nuvio.tv.core.i18n.tr
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.qr.QrCodeGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * The server pages of the Integrations sheet. Each one connects, edits or disconnects a server
 * inside the sheet, the way Last.fm does. Browsing the library stays on its own page, which
 * "Open library" leads to.
 */

/** A code that opens [link] on a phone, drawn on white so it scans. */
@Composable
private fun SheetQr(link: String?) {
    val bitmap = remember(link) {
        link?.let { runCatching { QrCodeGenerator.generate(it, 480, margin = 1).asImageBitmap() }.getOrNull() }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = stringResource(R.string.music_link_with_phone),
            modifier = Modifier
                .size(260.mpx)
                .clip(RoundedCornerShape(20.mpx))
                .background(Color.White)
        )
    }
}

@Composable
private fun SheetError(text: String?) {
    if (!text.isNullOrBlank()) {
        Text(text = text, color = MusicPalette.error, fontSize = 23.msp)
    }
}

/** Navidrome: connect from a phone or by typing, then open the library or disconnect. */
@Composable
internal fun NavidromeSheetPanel(onOpenLibrary: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val config by MusicNavidrome.config.collectAsState()
    val setup by MusicNavidromeSetup.state.collectAsState()
    var url by remember(config.url) { mutableStateOf(config.url) }
    var username by remember(config.username) { mutableStateOf(config.username) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf(false) }
    val showForm = !config.configured || editing

    LaunchedEffect(Unit) { MusicNavidrome.init(context) }
    // The phone link listens on the network, so it runs only while the form is on screen.
    DisposableEffect(showForm) {
        if (showForm) MusicNavidromeSetup.start(context)
        onDispose { MusicNavidromeSetup.stop() }
    }

    if (!showForm) {
        StagePanelCard(
            icon = Icons.Default.Album,
            tint = MusicPalette.accentTeal,
            title = stringResource(R.string.music_integrations_navidrome),
            subtitle = stringResource(R.string.music_integrations_connected_to, config.url)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.mpx)) {
                StagePill(Icons.Default.Album, stringResource(R.string.music_integrations_open_navidrome), primary = true) {
                    onOpenLibrary()
                }
                StagePill(Icons.Default.Edit, stringResource(R.string.music_server)) { editing = true }
            }
            Spacer(Modifier.height(12.mpx))
            StagePill(Icons.Default.Close, stringResource(R.string.music_p2_disconnect)) {
                MusicNavidrome.disconnect(context)
            }
        }
    } else {
        StagePanelCard(
            icon = Icons.Default.QrCode2,
            tint = MusicPalette.accent,
            title = stringResource(R.string.music_link_with_phone),
            subtitle = stringResource(R.string.music_navidrome_scan_help)
        ) {
            SheetQr(setup.url)
            setup.error?.let {
                Spacer(Modifier.height(10.mpx))
                SheetError(it)
                Spacer(Modifier.height(10.mpx))
                StagePill(Icons.Default.QrCode2, stringResource(R.string.music_p2_scan_again)) {
                    MusicNavidromeSetup.stop()
                    MusicNavidromeSetup.start(context)
                }
            }
        }
        StagePanelCard(
            icon = Icons.Default.Cloud,
            tint = MusicPalette.accentTeal,
            title = stringResource(R.string.music_or_type_here),
            subtitle = stringResource(R.string.music_navidrome_remote_help)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.mpx)) {
                MusicTextField(
                    label = stringResource(R.string.music_server_url),
                    value = url,
                    placeholder = "https://music.example.com",
                    onValueChange = { url = it }
                )
                MusicTextField(
                    label = stringResource(R.string.music_integrations_username),
                    value = username,
                    placeholder = stringResource(R.string.music_navidrome_user_placeholder),
                    onValueChange = { username = it }
                )
                MusicTextField(
                    label = stringResource(R.string.music_integrations_password),
                    value = password,
                    placeholder = stringResource(R.string.music_navidrome_password_placeholder),
                    onValueChange = { password = it },
                    password = true
                )
                SheetError(error)
                Row(horizontalArrangement = Arrangement.spacedBy(12.mpx)) {
                    StagePill(
                        icon = Icons.Default.Check,
                        label = if (busy) stringResource(R.string.music_connecting)
                        else stringResource(R.string.music_webdav_connect_button),
                        primary = true,
                        enabled = !busy
                    ) {
                        keyboard?.hide()
                        busy = true
                        error = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                MusicNavidrome.connect(context, url, username, password)
                            }
                            busy = false
                            result.fold(
                                onSuccess = {
                                    password = ""
                                    editing = false
                                },
                                onFailure = {
                                    error = it.message
                                        ?: context.getString(R.string.music_navidrome_connect_failed)
                                }
                            )
                        }
                    }
                    if (config.configured) {
                        StagePill(Icons.Default.Close, stringResource(R.string.action_cancel)) { editing = false }
                    }
                }
            }
        }
    }
}

/** Emby or Jellyfin: sign in with a username and password, then open the library or disconnect. */
@Composable
internal fun EmbySheetPanel(onOpenLibrary: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val config by MusicEmby.config.collectAsState()
    var server by remember(config.server) { mutableStateOf(config.server) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var jellyfin by remember(config.isJellyfin) { mutableStateOf(config.isJellyfin) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { MusicEmby.init(context) }

    if (config.configured && !editing) {
        StagePanelCard(
            icon = Icons.Default.Cloud,
            tint = MusicPalette.accentTeal,
            title = if (config.isJellyfin) "Jellyfin" else "Emby",
            subtitle = stringResource(R.string.music_integrations_connected_to, config.server)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.mpx)) {
                StagePill(Icons.Default.Cloud, "Open", primary = true) { onOpenLibrary() }
                StagePill(Icons.Default.Edit, stringResource(R.string.music_server)) { editing = true }
            }
            Spacer(Modifier.height(12.mpx))
            StagePill(Icons.Default.Close, stringResource(R.string.music_p2_disconnect)) {
                MusicEmby.disconnect(context)
            }
        }
    } else {
        StagePanelCard(
            icon = Icons.Default.Cloud,
            tint = MusicPalette.accentTeal,
            title = "Emby / Jellyfin",
            subtitle = "Signs in to your server and lists its folders and audio files. Your password is used once " +
                "and is not saved; only the access token is kept."
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.mpx)) {
                MusicTextField(
                    label = stringResource(R.string.music_server),
                    value = server,
                    placeholder = "192.168.1.20:8096",
                    onValueChange = { server = it }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.mpx)) {
                    StagePill(Icons.Default.Cloud, "Emby", primary = !jellyfin) { jellyfin = false }
                    StagePill(Icons.Default.Cloud, "Jellyfin", primary = jellyfin) { jellyfin = true }
                }
                MusicTextField(
                    label = stringResource(R.string.music_integrations_username),
                    value = username,
                    placeholder = "",
                    onValueChange = { username = it }
                )
                MusicTextField(
                    label = stringResource(R.string.music_integrations_password),
                    value = password,
                    placeholder = "",
                    onValueChange = { password = it },
                    password = true
                )
                SheetError(error)
                Row(horizontalArrangement = Arrangement.spacedBy(12.mpx)) {
                    StagePill(
                        icon = Icons.Default.Check,
                        label = if (busy) stringResource(R.string.music_connecting)
                        else stringResource(R.string.music_webdav_connect_button),
                        primary = true,
                        enabled = !busy
                    ) {
                        keyboard?.hide()
                        busy = true
                        error = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                MusicEmby.connect(context, server, username, password, jellyfin)
                            }
                            busy = false
                            result.fold(
                                onSuccess = {
                                    password = ""
                                    editing = false
                                },
                                onFailure = { error = it.message ?: tr("Couldn't connect.") }
                            )
                        }
                    }
                    if (config.configured) {
                        StagePill(Icons.Default.Close, stringResource(R.string.action_cancel)) { editing = false }
                    }
                }
            }
        }
    }
}

/** WebDAV: save the address and login, then open the folders or disconnect. */
@Composable
internal fun WebDavSheetPanel(onOpenLibrary: () -> Unit) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val config by MusicWebDav.config.collectAsState()
    var url by remember(config.url) { mutableStateOf(config.url) }
    var user by remember(config.username) { mutableStateOf(config.username) }
    var password by remember(config.password) { mutableStateOf(config.password) }
    var error by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf(false) }
    val urlError = stringResource(R.string.music_webdav_url_error)

    LaunchedEffect(Unit) { MusicWebDav.init(context) }

    if (config.configured && !editing) {
        StagePanelCard(
            icon = Icons.Default.Link,
            tint = MusicPalette.accent,
            title = stringResource(R.string.music_integrations_webdav),
            subtitle = stringResource(R.string.music_integrations_connected_to, config.url)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.mpx)) {
                StagePill(Icons.Default.Link, stringResource(R.string.music_integrations_open_webdav), primary = true) {
                    onOpenLibrary()
                }
                StagePill(Icons.Default.Edit, stringResource(R.string.music_server)) { editing = true }
            }
            Spacer(Modifier.height(12.mpx))
            StagePill(Icons.Default.Close, stringResource(R.string.music_p2_disconnect)) {
                MusicWebDav.clear(context)
            }
        }
    } else {
        StagePanelCard(
            icon = Icons.Default.Link,
            tint = MusicPalette.accent,
            title = stringResource(R.string.music_webdav_connect),
            subtitle = stringResource(R.string.music_webdav_help)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.mpx)) {
                MusicTextField(
                    label = stringResource(R.string.music_server_url),
                    value = url,
                    placeholder = "https://example.com/music/",
                    onValueChange = { url = it }
                )
                MusicTextField(
                    label = stringResource(R.string.music_integrations_username),
                    value = user,
                    placeholder = stringResource(R.string.music_optional),
                    onValueChange = { user = it }
                )
                MusicTextField(
                    label = stringResource(R.string.music_integrations_password),
                    value = password,
                    placeholder = stringResource(R.string.music_optional),
                    onValueChange = { password = it },
                    password = true
                )
                SheetError(error)
                Row(horizontalArrangement = Arrangement.spacedBy(12.mpx)) {
                    StagePill(
                        icon = Icons.Default.Check,
                        label = if (config.configured) stringResource(R.string.music_webdav_save_changes)
                        else stringResource(R.string.music_webdav_connect_button),
                        primary = true
                    ) {
                        keyboard?.hide()
                        val trimmed = url.trim()
                        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
                            error = urlError
                        } else {
                            error = null
                            MusicWebDav.save(context, url, user, password)
                            editing = false
                        }
                    }
                    if (config.configured) {
                        StagePill(Icons.Default.Close, stringResource(R.string.action_cancel)) { editing = false }
                    }
                }
            }
        }
    }
}

/**
 * "Link it on your phone", inside the sheet: a code to scan, then the form opens on the phone and
 * what is entered there is saved on the TV. The link only runs while this card is on screen.
 */
@Composable
internal fun SheetPhoneLink(target: MusicPhoneTarget, onClose: () -> Unit) {
    val context = LocalContext.current
    val state by MusicPhoneSetup.state.collectAsState()
    val doneFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    DisposableEffect(target) {
        MusicPhoneSetup.start(context, target)
        onDispose { MusicPhoneSetup.stop() }
    }
    LaunchedEffect(target) {
        androidx.compose.runtime.withFrameNanos { }
        runCatching { doneFocus.requestFocus() }
    }
    StagePanelCard(
        icon = Icons.Default.QrCode2,
        tint = MusicPalette.accent,
        title = stringResource(R.string.music_phone_link_target, target.label),
        subtitle = stringResource(R.string.music_phone_scan_help)
    ) {
        SheetQr(state.url)
        SheetError(state.error)
        listOfNotNull(state.progress, state.result, state.message).forEach {
            Spacer(Modifier.height(10.mpx))
            Text(text = it, color = MusicPalette.accentTeal, fontSize = 23.msp)
        }
        Spacer(Modifier.height(12.mpx))
        StagePill(
            icon = if (state.connected) Icons.Default.Check else Icons.Default.Close,
            label = if (state.connected) stringResource(R.string.music_phone_done) else stringResource(R.string.action_cancel),
            modifier = Modifier.focusRequester(doneFocus),
            primary = true,
            onClick = onClose
        )
    }
}
