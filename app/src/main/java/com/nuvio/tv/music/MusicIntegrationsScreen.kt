package com.nuvio.tv.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class IntegrationSection { NAVIDROME, EMBY, WEBDAV, SOURCES, LASTFM, LIBREFM, SPOTIFY, LINKS, GEMINI }

/** Where your music comes from: a side sheet of services, each opening its own settings. */
@Composable
internal fun MusicIntegrationsScreen(
    onClose: () -> Unit,
    onOpenWebDav: () -> Unit,
    onOpenNavidrome: () -> Unit,
    onOpenEmby: () -> Unit,
    onOpenSources: () -> Unit,
    onOpenAccount: () -> Unit,
    accountStatus: String
) {
    val context = LocalContext.current
    val lastFm by MusicScrobbler.config.collectAsState()
    val webDav by MusicWebDav.config.collectAsState()
    val navidrome by MusicNavidrome.config.collectAsState()
    val emby by MusicEmby.config.collectAsState()
    var showEmbySetup by remember { mutableStateOf(false) }
    val addons by MusicAddonRegistry.configs.collectAsState()
    val geminiViewModel: MusicGeminiViewModel = hiltViewModel()
    val gemini by geminiViewModel.state.collectAsState()
    val spotifyWeb by MusicSpotifyWebSession.state.collectAsState()
    val webSync by MusicSpotifyWebSync.state.collectAsState()
    val libreFm by MusicLibreFm.config.collectAsState()
    val linkImport by MusicLinkImport.state.collectAsState()
    var playlistLink by remember { mutableStateOf("") }
    val linkImportFocus = remember { FocusRequester() }
    var spotifyWebMessage by remember { mutableStateOf<String?>(null) }
    val spotifyLoginLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            spotifyWebMessage = context.getString(R.string.music_integrations_spotify_connected)
        }
    }
    val closeFocus = remember { FocusRequester() }
    val lastFmLoginFocus = remember { FocusRequester() }
    val spotifyImportFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    var lastFmUsername by remember { mutableStateOf("") }
    var lastFmPassword by remember { mutableStateOf("") }
    var lastFmSigningIn by remember { mutableStateOf(false) }
    var lastFmMessage by remember { mutableStateOf<String?>(null) }
    var lastFmError by remember { mutableStateOf<String?>(null) }

    var spotifyUrl by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    var importProgress by remember { mutableStateOf<String?>(null) }
    var importResult by remember { mutableStateOf<String?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }
    var phoneTarget by remember { mutableStateOf<MusicPhoneTarget?>(null) }

    LaunchedEffect(Unit) {
        MusicWebDav.init(context)
        MusicNavidrome.init(context)
        MusicEmby.init(context)
        MusicScrobbler.init(context)
        MusicAddonRegistry.init(context)
        MusicSpotifyWebSession.init(context)
        withFrameNanos { }
        runCatching { closeFocus.requestFocus() }
    }


    var section by remember { mutableStateOf<IntegrationSection?>(null) }
    LaunchedEffect(section) {
        phoneTarget = null
        withFrameNanos { }
        runCatching { closeFocus.requestFocus() }
    }

    Box(Modifier.fillMaxSize()) {
        StageSheet(
            title = when (section) {
                IntegrationSection.NAVIDROME -> stringResource(R.string.music_integrations_navidrome)
                IntegrationSection.EMBY -> "Emby / Jellyfin"
                IntegrationSection.WEBDAV -> stringResource(R.string.music_integrations_webdav)
                IntegrationSection.SOURCES -> stringResource(R.string.music_integrations_sources)
                IntegrationSection.LASTFM -> stringResource(R.string.music_integrations_lastfm)
                IntegrationSection.LIBREFM -> stringResource(R.string.music_librefm)
                IntegrationSection.SPOTIFY -> stringResource(R.string.music_integrations_spotify)
                IntegrationSection.LINKS -> stringResource(R.string.music_link_section)
                IntegrationSection.GEMINI -> stringResource(R.string.music_gemini_picks_title)
                null -> stringResource(R.string.music_integrations_title)
            },
            subtitle = if (section == null) stringResource(R.string.music_sheet_integrations_sub) else null,
            onClose = { if (section != null) section = null else onClose() },
            initialFocus = closeFocus
        ) {
            if (section == null) {
                StageSheetRow(
                    title = stringResource(R.string.music_sheet_youtube_music),
                    detail = accountStatus,
                    icon = Icons.Default.MusicNote,
                    chevron = true,
                    modifier = Modifier.focusRequester(closeFocus),
                    onClick = onOpenAccount
                )
                StageSheetRow(
                    title = stringResource(R.string.music_integrations_navidrome),
                    detail = if (navidrome.configured) {
                        stringResource(R.string.music_integrations_connected_to, navidrome.url)
                    } else {
                        stringResource(R.string.music_sheet_not_set_up)
                    },
                    icon = Icons.Default.Album,
                    chevron = true,
                    onClick = { section = IntegrationSection.NAVIDROME }
                )
                StageSheetRow(
                    title = "Emby / Jellyfin",
                    detail = if (emby.configured) {
                        stringResource(R.string.music_integrations_connected_to, emby.server)
                    } else {
                        stringResource(R.string.music_sheet_not_set_up)
                    },
                    icon = Icons.Default.Cloud,
                    chevron = true,
                    onClick = { section = IntegrationSection.EMBY }
                )
                StageSheetRow(
                    title = stringResource(R.string.music_integrations_webdav),
                    detail = if (webDav.configured) {
                        stringResource(R.string.music_integrations_connected_to, webDav.url)
                    } else {
                        stringResource(R.string.music_sheet_not_set_up)
                    },
                    icon = Icons.Default.Link,
                    chevron = true,
                    onClick = { section = IntegrationSection.WEBDAV }
                )
                StageSheetRow(
                    title = stringResource(R.string.music_integrations_spotify),
                    detail = if (spotifyWeb.connected) {
                        stringResource(
                            R.string.music_p2_connected_as,
                            spotifyWeb.accountName ?: stringResource(R.string.music_integrations_spotify_account)
                        )
                    } else {
                        stringResource(R.string.music_sheet_spotify_detail)
                    },
                    icon = Icons.Default.Sync,
                    chevron = true,
                    onClick = { section = IntegrationSection.SPOTIFY }
                )
                StageSheetRow(
                    title = stringResource(R.string.music_link_section),
                    detail = linkImport.progress ?: stringResource(R.string.music_link_section_detail),
                    icon = Icons.Default.PlaylistAdd,
                    chevron = true,
                    onClick = { section = IntegrationSection.LINKS }
                )
                StageSheetRow(
                    title = stringResource(R.string.music_integrations_lastfm),
                    detail = when {
                        lastFm.configured && lastFm.enabled ->
                            stringResource(R.string.music_integrations_scrobbling_as, lastFm.username)
                        lastFm.configured ->
                            stringResource(R.string.music_integrations_signed_in_off, lastFm.username)
                        else -> stringResource(R.string.music_sheet_not_set_up)
                    },
                    icon = Icons.Default.Favorite,
                    chevron = true,
                    onClick = { section = IntegrationSection.LASTFM }
                )
                StageSheetRow(
                    title = stringResource(R.string.music_librefm),
                    detail = when {
                        libreFm.configured && libreFm.enabled ->
                            stringResource(R.string.music_integrations_scrobbling_as, libreFm.username)
                        libreFm.configured ->
                            stringResource(R.string.music_integrations_signed_in_off, libreFm.username)
                        else -> stringResource(R.string.music_librefm_help)
                    },
                    icon = Icons.Default.Favorite,
                    chevron = true,
                    onClick = { section = IntegrationSection.LIBREFM }
                )
                StageSheetRow(
                    title = stringResource(R.string.music_gemini_picks_title),
                    detail = when {
                        !gemini.configured -> stringResource(R.string.music_sheet_not_set_up)
                        gemini.enabled -> stringResource(R.string.music_sheet_on)
                        else -> stringResource(R.string.music_sheet_off)
                    },
                    icon = Icons.Default.AutoAwesome,
                    chevron = true,
                    onClick = { section = IntegrationSection.GEMINI }
                )
                StageSheetRow(
                    title = stringResource(R.string.music_integrations_sources),
                    detail = when {
                        addons.isEmpty() -> stringResource(R.string.music_sheet_not_set_up)
                        else -> context.getString(R.string.music_integrations_addons_connected, addons.count { it.enabled })
                    },
                    icon = Icons.Default.FolderOpen,
                    chevron = true,
                    onClick = { section = IntegrationSection.SOURCES }
                )
            } else {
                StageSheetRow(
                    title = stringResource(R.string.music_p2_back),
                    detail = null,
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    modifier = Modifier.focusRequester(closeFocus),
                    onClick = { section = null }
                )
            }
            // The phone link: a code to scan, shown above the section it fills in.
            phoneTarget?.let { SheetPhoneLink(target = it, onClose = { phoneTarget = null }) }
            val phoneOffer = when (section) {
                IntegrationSection.EMBY -> MusicPhoneTarget.EMBY.takeIf { !emby.configured }
                IntegrationSection.WEBDAV -> MusicPhoneTarget.WEBDAV.takeIf { !webDav.configured }
                IntegrationSection.SOURCES -> MusicPhoneTarget.SOURCES
                IntegrationSection.GEMINI -> MusicPhoneTarget.GEMINI
                IntegrationSection.LINKS -> MusicPhoneTarget.LINKS
                else -> null
            }
            if (phoneOffer != null && phoneTarget == null) {
                StagePill(
                    icon = Icons.Default.QrCode2,
                    label = stringResource(R.string.music_link_with_phone)
                ) { phoneTarget = phoneOffer }
            }
            if (section == IntegrationSection.NAVIDROME) NavidromeSheetPanel(onOpenLibrary = onOpenNavidrome)
            if (section == IntegrationSection.EMBY) EmbySheetPanel(onOpenLibrary = onOpenEmby)
            if (section == IntegrationSection.WEBDAV) WebDavSheetPanel(onOpenLibrary = onOpenWebDav)
            if (section == IntegrationSection.SOURCES) MusicSourcesPanel()
            if (section == IntegrationSection.LASTFM) {
                IntegrationCard(
                    icon = Icons.Default.Favorite,
                    tint = MusicPalette.accentCoral,
                    title = stringResource(R.string.music_integrations_lastfm),
                    subtitle = when {
                        lastFm.configured && lastFm.enabled -> context.getString(R.string.music_integrations_scrobbling_as, lastFm.username)
                        lastFm.configured -> context.getString(R.string.music_integrations_signed_in_off, lastFm.username)
                        !lastFm.available -> stringResource(R.string.music_integrations_lastfm_unavailable)
                        else -> stringResource(R.string.music_integrations_lastfm_help)
                    }
                ) {
                    if (lastFm.configured) {
                        Text(
                            text = stringResource(R.string.music_integrations_signed_in_as, lastFm.username),
                            color = MusicPalette.textSecondary,
                            fontSize = 23.msp
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            IntegrationPill(
                                icon = Icons.Default.Favorite,
                                label = if (lastFm.enabled) stringResource(R.string.music_integrations_turn_scrobbling_off)
                                else stringResource(R.string.music_integrations_turn_scrobbling_on),
                                primary = !lastFm.enabled,
                                onClick = {
                                    MusicScrobbler.setEnabled(context, !lastFm.enabled)
                                    lastFmMessage = if (lastFm.enabled) {
                                        context.getString(R.string.music_integrations_scrobbling_paused)
                                    } else {
                                        context.getString(R.string.music_integrations_scrobbling_on)
                                    }
                                }
                            )
                            IntegrationPill(
                                icon = Icons.Default.Favorite,
                                label = stringResource(R.string.music_account_sign_out),
                                onClick = {
                                    MusicScrobbler.logout(context)
                                    lastFmUsername = ""
                                    lastFmPassword = ""
                                    lastFmMessage = context.getString(R.string.music_integrations_signed_out)
                                    lastFmError = null
                                }
                            )
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            IntegrationField(
                                label = stringResource(R.string.music_integrations_username),
                                value = lastFmUsername,
                                placeholder = stringResource(R.string.music_integrations_lastfm_username),
                                onValueChange = { lastFmUsername = it },
                                modifier = Modifier.weight(1f)
                            )
                            IntegrationField(
                                label = stringResource(R.string.music_integrations_password),
                                value = lastFmPassword,
                                placeholder = stringResource(R.string.music_integrations_lastfm_password),
                                onValueChange = { lastFmPassword = it },
                                password = true,
                                modifier = Modifier.weight(1f),
                                downFocus = lastFmLoginFocus
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.music_integrations_lastfm_privacy),
                            color = MusicPalette.textMuted,
                            fontSize = 21.msp,
                            lineHeight = 27.msp
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            IntegrationPill(
                                icon = Icons.Default.Favorite,
                                label = if (lastFmSigningIn) stringResource(R.string.auth_email_signing_in)
                                else stringResource(R.string.music_integrations_log_in),
                                modifier = Modifier.focusRequester(lastFmLoginFocus),
                                primary = true,
                                enabled = !lastFmSigningIn && lastFm.available,
                                onClick = {
                                    if (!lastFmSigningIn) {
                                        lastFmSigningIn = true
                                        lastFmError = null
                                        lastFmMessage = null
                                        scope.launch {
                                            MusicScrobbler.login(context, lastFmUsername, lastFmPassword)
                                                .fold(
                                                    onSuccess = { account ->
                                                        lastFmPassword = ""
                                                        lastFmMessage = context.getString(R.string.music_integrations_signed_in_scrobbling, account)
                                                        lastFmSigningIn = false
                                                    },
                                                    onFailure = { error ->
                                                        lastFmError = error.message
                                                            ?: context.getString(R.string.music_integrations_lastfm_rejected)
                                                        lastFmSigningIn = false
                                                    }
                                                )
                                        }
                                    }
                                }
                            )
                            IntegrationPill(
                                icon = Icons.Default.QrCode2,
                                label = stringResource(R.string.music_link_with_phone),
                                onClick = { phoneTarget = MusicPhoneTarget.LASTFM }
                            )
                        }
                    }
                    lastFmMessage?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(text = it, color = MusicPalette.accentTeal, fontSize = 22.msp)
                    }
                    lastFmError?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(text = it, color = MusicPalette.error, fontSize = 22.msp)
                    }
                }
            }
            if (section == IntegrationSection.LIBREFM) LibreFmCard(libreFm)
            if (section == IntegrationSection.GEMINI) {
                MusicGeminiCard(
                    state = gemini,
                    onSaveKey = geminiViewModel::saveKey,
                    onRemoveKey = geminiViewModel::removeKey,
                    onSetEnabled = geminiViewModel::setEnabled,
                    onModelChange = geminiViewModel::setModel,
                    onGenerate = geminiViewModel::generate,
                    onClear = geminiViewModel::clearSuggestions,
                    onShareTopArtists = geminiViewModel::setShareTopArtists,
                    onShareLiked = geminiViewModel::setShareLiked,
                    onShareRecents = geminiViewModel::setShareRecents,
                    onSharePlaylists = geminiViewModel::setSharePlaylists,
                )
            }
            if (section == IntegrationSection.LINKS) {
                IntegrationCard(
                    icon = Icons.Default.PlaylistAdd,
                    tint = MusicPalette.accentTeal,
                    title = stringResource(R.string.music_link_section),
                    subtitle = stringResource(R.string.music_link_section_help)
                ) {
                    IntegrationField(
                        label = stringResource(R.string.music_integrations_playlist_link),
                        value = playlistLink,
                        placeholder = "https://music.apple.com/us/playlist/…",
                        onValueChange = { playlistLink = it },
                        downFocus = linkImportFocus
                    )
                    Spacer(Modifier.height(12.dp))
                    IntegrationPill(
                        icon = if (linkImport.busy) Icons.Default.Close else Icons.Default.PlaylistAdd,
                        label = stringResource(
                            if (linkImport.busy) R.string.music_p2_cancel else R.string.music_integrations_import_playlist
                        ),
                        modifier = Modifier.focusRequester(linkImportFocus),
                        primary = true,
                        onClick = {
                            if (linkImport.busy) MusicLinkImport.cancel() else MusicLinkImport.start(context, playlistLink)
                        }
                    )
                    listOf(
                        linkImport.progress to MusicPalette.textSecondary,
                        linkImport.result to MusicPalette.accentTeal,
                        linkImport.error to MusicPalette.error
                    ).forEach { (line, color) ->
                        if (line != null) {
                            Spacer(Modifier.height(8.dp))
                            Text(text = line, color = color, fontSize = 22.msp)
                        }
                    }
                }
            }
            if (section == IntegrationSection.SPOTIFY) {
                IntegrationCard(
                    icon = Icons.Default.MusicNote,
                    tint = MusicPalette.accentTeal,
                    title = stringResource(R.string.music_integrations_spotify),
                    subtitle = when {
                        spotifyWeb.connected ->
                            stringResource(
                                R.string.music_p2_connected_as,
                                spotifyWeb.accountName
                                    ?: stringResource(R.string.music_integrations_spotify_account)
                            )
                        else -> stringResource(R.string.music_integrations_spotify_subtitle)
                    }
                ) {
                    if (spotifyWeb.connected) {
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            IntegrationPill(
                                icon = Icons.Default.Sync,
                                label = if (webSync.busy) stringResource(R.string.music_integrations_syncing)
                                else stringResource(R.string.music_integrations_sync_spotify),
                                primary = true,
                                // Keep it focusable while syncing: disabling it moved focus to Last.fm.
                                enabled = true,
                                onClick = { if (!webSync.busy) MusicSpotifyWebSync.sync(context) }
                            )
                            IntegrationPill(
                                icon = Icons.Default.Login,
                                label = stringResource(R.string.music_integrations_relink),
                                enabled = !webSync.busy,
                                onClick = {
                                    spotifyLoginLauncher.launch(
                                        android.content.Intent(context, SpotifyLoginActivity::class.java)
                                    )
                                }
                            )
                            IntegrationPill(
                                icon = Icons.Default.Logout,
                                label = stringResource(R.string.music_p2_disconnect),
                                enabled = !webSync.busy,
                                onClick = {
                                    MusicSpotifyWebSession.clear(context)
                                    MusicSpotifyWebSync.reset()
                                    spotifyWebMessage = context.getString(R.string.music_integrations_spotify_disconnected)
                                }
                            )
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            IntegrationPill(
                                icon = Icons.Default.Login,
                                label = stringResource(R.string.music_integrations_spotify_sign_in_tv),
                                primary = true,
                                onClick = {
                                    spotifyLoginLauncher.launch(
                                        android.content.Intent(context, SpotifyLoginActivity::class.java)
                                    )
                                }
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.music_integrations_spotify_sign_in_help),
                            color = MusicPalette.textMuted,
                            fontSize = 21.msp,
                            lineHeight = 27.msp
                        )
                    }
                    spotifyWebMessage?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(text = it, color = MusicPalette.accentTeal, fontSize = 22.msp)
                    }
                    webSync.progress?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(text = it, color = MusicPalette.textSecondary, fontSize = 22.msp)
                    }
                    webSync.result?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(text = it, color = MusicPalette.accentTeal, fontSize = 22.msp)
                    }
                    webSync.error?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(text = it, color = MusicPalette.error, fontSize = 22.msp)
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.music_integrations_or_import),
                        color = MusicPalette.textMuted,
                        fontSize = 21.msp
                    )
                    Spacer(Modifier.height(6.dp))
                    IntegrationField(
                        label = stringResource(R.string.music_integrations_playlist_link),
                        value = spotifyUrl,
                        placeholder = "https://open.spotify.com/playlist/…",
                        onValueChange = { spotifyUrl = it },
                        downFocus = spotifyImportFocus
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IntegrationPill(
                            icon = Icons.Default.MusicNote,
                            label = if (importing) stringResource(R.string.music_integrations_importing)
                            else stringResource(R.string.music_integrations_import_playlist),
                            modifier = Modifier.focusRequester(spotifyImportFocus),
                            primary = true,
                            enabled = !importing,
                            onClick = {
                                if (spotifyUrl.isBlank()) {
                                    importError = context.getString(R.string.music_integrations_paste_spotify_link)
                                } else if (!importing) {
                                    importing = true
                                    importProgress = context.getString(R.string.music_integrations_reading_playlist)
                                    importResult = null
                                    importError = null
                                    scope.launch {
                                        MusicSpotifyImport.import(
                                            context,
                                            spotifyUrl,
                                            onProgress = { done, total ->
                                                withContext(Dispatchers.Main) {
                                                    importProgress = context.getString(R.string.music_integrations_matched_tracks, done, total)
                                                }
                                            }
                                        ).fold(
                                            onSuccess = { result ->
                                                importProgress = null
                                                importResult = context.getString(
                                                    R.string.music_integrations_imported_tracks,
                                                    result.imported,
                                                    result.total,
                                                    result.playlistName
                                                )
                                                importing = false
                                            },
                                            onFailure = { error ->
                                                importProgress = null
                                                importError = error.message
                                                    ?: context.getString(R.string.music_integrations_import_failed)
                                                importing = false
                                            }
                                        )
                                    }
                                }
                            }
                        )
                        IntegrationPill(
                            icon = Icons.Default.QrCode2,
                            label = stringResource(R.string.music_link_with_phone),
                            onClick = { phoneTarget = MusicPhoneTarget.SPOTIFY }
                        )
                    }
                    importProgress?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(text = it, color = MusicPalette.textSecondary, fontSize = 22.msp)
                    }
                    importResult?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(text = it, color = MusicPalette.accentTeal, fontSize = 22.msp)
                    }
                    importError?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(text = it, color = MusicPalette.error, fontSize = 22.msp)
                    }
                }
            }
        }
        if (showEmbySetup) {
            EmbyMusicSetupDialog(initial = emby, onDismiss = { showEmbySetup = false })
        }
    }
}

@Composable
private fun IntegrationCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) = StagePanelCard(icon, tint, title, subtitle, content)

@Composable
private fun IntegrationField(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    downFocus: FocusRequester? = null
) {
    MusicTextField(
        label = label,
        value = value,
        placeholder = placeholder,
        onValueChange = onValueChange,
        modifier = modifier,
        password = password,
        downFocus = downFocus
    )
}

@Composable
private fun IntegrationPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) = StagePill(icon, label, modifier, primary, enabled, onClick)

@Composable
private fun LibreFmCard(config: LibreFmConfig) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val loginFocus = remember { FocusRequester() }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var signingIn by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    IntegrationCard(
        icon = Icons.Default.Favorite,
        tint = MusicPalette.accentTeal,
        title = stringResource(R.string.music_librefm),
        subtitle = when {
            config.configured && config.enabled -> stringResource(R.string.music_integrations_scrobbling_as, config.username)
            config.configured -> stringResource(R.string.music_integrations_signed_in_off, config.username)
            config.expired -> stringResource(R.string.music_librefm_expired)
            else -> stringResource(R.string.music_librefm_help)
        }
    ) {
        if (config.configured) {
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                IntegrationPill(
                    icon = Icons.Default.Favorite,
                    label = stringResource(
                        if (config.enabled) R.string.music_integrations_turn_scrobbling_off
                        else R.string.music_integrations_turn_scrobbling_on
                    ),
                    primary = !config.enabled,
                    onClick = { MusicLibreFm.setEnabled(context, !config.enabled) }
                )
                IntegrationPill(
                    icon = Icons.Default.Favorite,
                    label = stringResource(R.string.music_account_sign_out),
                    onClick = { MusicLibreFm.logout(context) }
                )
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IntegrationField(
                    label = stringResource(R.string.music_integrations_username),
                    value = username,
                    placeholder = stringResource(R.string.music_librefm_username),
                    onValueChange = { username = it },
                    modifier = Modifier.weight(1f)
                )
                IntegrationField(
                    label = stringResource(R.string.music_integrations_password),
                    value = password,
                    placeholder = stringResource(R.string.music_librefm_password),
                    onValueChange = { password = it },
                    password = true,
                    modifier = Modifier.weight(1f),
                    downFocus = loginFocus
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.music_librefm_privacy), color = MusicPalette.textMuted, fontSize = 21.msp)
            Spacer(Modifier.height(12.dp))
            IntegrationPill(
                icon = Icons.Default.Favorite,
                label = stringResource(if (signingIn) R.string.auth_email_signing_in else R.string.music_integrations_log_in),
                modifier = Modifier.focusRequester(loginFocus),
                primary = true,
                enabled = !signingIn,
                onClick = {
                    if (!signingIn) {
                        signingIn = true
                        error = null
                        scope.launch {
                            MusicLibreFm.login(context, username, password)
                                .onSuccess { password = "" }
                                .onFailure { error = it.message }
                            signingIn = false
                        }
                    }
                }
            )
        }
        error?.let {
            Spacer(Modifier.height(8.dp))
            Text(text = it, color = MusicPalette.error, fontSize = 22.msp)
        }
    }
}
