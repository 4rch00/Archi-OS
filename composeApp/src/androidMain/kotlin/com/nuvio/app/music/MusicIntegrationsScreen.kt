package com.nuvio.app.music

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/**
 * Accounts and servers that bring more music to Nuvio: your own servers and sources, Spotify,
 * Last.fm, Libre.fm and Gemini suggestions. The page opens with a count of connected services, then
 * groups them as Servers, Scrobbling, Import and Suggestions. Each panel shows its status and its
 * own states: not set up, working, set up, and what to do next when it fails.
 */
@Composable
internal fun MusicIntegrationsScreen(
    onClose: () -> Unit,
    onOpenWebDav: () -> Unit,
    onOpenNavidrome: () -> Unit,
    onOpenSources: () -> Unit,
    onOpenYouTube: () -> Unit = {}
) {
    androidx.activity.compose.BackHandler(onBack = onClose)
    val context = LocalContext.current
    val lastFm by MusicScrobbler.config.collectAsState()
    val libreFm by MusicLibreFm.config.collectAsState()
    val webDav by MusicWebDav.config.collectAsState()
    val navidrome by MusicNavidrome.config.collectAsState()
    val addons by MusicAddonRegistry.configs.collectAsState()
    val scope = rememberCoroutineScope()

    var lastFmUsername by remember { mutableStateOf("") }
    var lastFmPassword by remember { mutableStateOf("") }
    var lastFmSigningIn by remember { mutableStateOf(false) }
    var lastFmMessage by remember { mutableStateOf<String?>(null) }
    var lastFmError by remember { mutableStateOf<String?>(null) }

    var spotifyUrl by remember { mutableStateOf("") }
    // The link import runs in MusicSpotifyImport, not here, so it carries on if this screen closes.
    val spotifyImport by MusicSpotifyImport.state.collectAsState()
    var importError by remember { mutableStateOf<String?>(null) }
    val spotifyWeb by MusicSpotifyWebSession.state.collectAsState()
    val webSync by MusicSpotifyWebSync.state.collectAsState()
    val gemini by MusicGeminiController.state.collectAsState()
    var geminiKey by remember { mutableStateOf("") }
    var geminiReplacing by remember { mutableStateOf(false) }
    var showModels by remember { mutableStateOf(false) }
    var spotifyMessage by remember { mutableStateOf<String?>(null) }

    val spotifyConnectedText = stringResource(Res.string.music_ui_spotify_connected)
    val spotifyDisconnectedText = stringResource(Res.string.music_ui_spotify_disconnected)
    val pasteLinkFirst = stringResource(Res.string.music_ui_paste_a_spotify_playlist_link_first)
    val lastFmRejected = stringResource(Res.string.music_src_lastfm_failed_body)
    val lastFmSignedOutText = stringResource(Res.string.music_ui_signed_out_of_last_fm)

    val spotifyLogin = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            spotifyMessage = spotifyConnectedText
        }
    }

    // the sheets for signing in to Apple Music or Tidal, choosing what to bring in, and watching the import
    var providerSheet by remember { mutableStateOf<String?>(null) }
    val youtubeSignedIn = MusicAccountRepository.accounts.collectAsState().value.activeId != null
    var signInService by remember { mutableStateOf<MusicService?>(null) }
    var pickerService by remember { mutableStateOf<MusicService?>(null) }
    var progressService by remember { mutableStateOf<MusicService?>(null) }
    var reviewSpotify by remember { mutableStateOf(false) }
    val serviceSessions by MusicServiceSession.state.collectAsState()

    LaunchedEffect(Unit) {
        MusicServiceSession.init(context)
        MusicWebDav.init(context)
        MusicNavidrome.init(context)
        MusicScrobbler.init(context)
        MusicAddonRegistry.init(context)
        MusicSpotifyWebSession.init(context)
        MusicGeminiController.init(context)
    }

    LaunchedEffect(gemini.profileId, gemini.configured) {
        if (gemini.configured) MusicGeminiController.refreshModels()
    }

    val signInSpotify: () -> Unit = {
        spotifyLogin.launch(android.content.Intent(context, SpotifyLoginActivity::class.java))
    }
    val syncSpotify: () -> Unit = {
        spotifyMessage = null
        MusicSpotifyWebSync.sync(context)
    }
    val startImport: () -> Unit = {
        if (spotifyUrl.isBlank()) {
            importError = pasteLinkFirst
        } else if (!spotifyImport.busy) {
            importError = null
            MusicSpotifyImport.start(context, spotifyUrl)
        }
    }
    val lastFmLogin: () -> Unit = {
        if (!lastFmSigningIn) {
            lastFmSigningIn = true
            lastFmError = null
            lastFmMessage = null
            scope.launch {
                MusicScrobbler.login(context, lastFmUsername, lastFmPassword).fold(
                    onSuccess = { account ->
                        lastFmPassword = ""
                        lastFmMessage = getString(Res.string.music_src_lastfm_signed_in, account)
                        lastFmSigningIn = false
                    },
                    onFailure = { error ->
                        lastFmError = error.message ?: ""
                        lastFmSigningIn = false
                    }
                )
            }
        }
    }

    val libreConnected = libreFm.configured && !libreFm.sessionExpired
    val connectedCount = listOf(
        navidrome.configured,
        webDav.configured,
        spotifyWeb.connected,
        serviceSessions[MusicService.APPLE.id]?.connected == true,
        serviceSessions[MusicService.TIDAL.id]?.connected == true,
        lastFm.configured,
        libreConnected,
        gemini.configured
    ).count { it }
    val serviceCount = 8
    val connectedLabel = stringResource(Res.string.music_int_status_connected)
    val notConnectedLabel = stringResource(Res.string.music_int_status_not_connected)

    SrcPage(
        title = stringResource(Res.string.compose_settings_page_integrations),
        subtitle = stringResource(Res.string.music_src_integ_subtitle),
        onBack = onClose,
        overlay = {
            if (showModels) {
                GeminiModelSheet(gemini = gemini, onDismiss = { showModels = false })
            }
            providerSheet?.let { which ->
                SrcSheet(
                    title = when (which) {
                        "spotify" -> "Spotify"
                        "apple" -> "Apple Music"
                        "tidal" -> "Tidal"
                        else -> stringResource(Res.string.music_prov_link)
                    },
                    subtitle = when (which) {
                        "spotify" -> stringResource(Res.string.music_prov_spotify)
                        "apple" -> stringResource(Res.string.music_prov_apple)
                        "tidal" -> stringResource(Res.string.music_prov_tidal)
                        else -> stringResource(Res.string.music_prov_link_detail)
                    },
                    onDismiss = { providerSheet = null }
                ) {
                    // Apple Music and Tidal ask when the playlists are chosen
                    if (which == "spotify" || which == "link") ImportLikesToggle()
                    when (which) {
                        "spotify" -> SpotifyAccountPanel(
                            connected = spotifyWeb.connected,
                            accountName = spotifyWeb.accountName,
                            sync = webSync,
                            message = spotifyMessage,
                            onSignIn = { signInSpotify() },
                            onSync = { syncSpotify() },
                            onCancel = { MusicSpotifyWebSync.cancel() },
                            onReview = { reviewSpotify = true },
                            onDisconnect = {
                                MusicSpotifyWebSession.clear(context)
                                MusicSpotifyWebSync.reset()
                                spotifyMessage = spotifyDisconnectedText
                            }
                        )
                        "apple" -> ServiceAccountPanel(
                            service = MusicService.APPLE,
                            icon = Icons.Default.LibraryMusic,
                            tint = MusicPalette.accentCoral,
                            onSignIn = { signInService = MusicService.APPLE },
                            onChoose = { pickerService = MusicService.APPLE },
                            onOpenProgress = { progressService = MusicService.APPLE }
                        )
                        "tidal" -> ServiceAccountPanel(
                            service = MusicService.TIDAL,
                            icon = Icons.Default.Waves,
                            tint = MusicPalette.accentTeal,
                            onSignIn = { signInService = MusicService.TIDAL },
                            onChoose = { pickerService = MusicService.TIDAL },
                            onOpenProgress = { progressService = MusicService.TIDAL }
                        )
                        else -> {
                            SpotifyImportPanel(
                                link = spotifyUrl,
                                onLink = {
                                    spotifyUrl = it
                                    importError = null
                                },
                                linkError = importError,
                                importState = spotifyImport,
                                onImport = { startImport() },
                                onCancel = { MusicSpotifyImport.cancel() }
                            )
                            AppleMusicImportSection()
                            TidalImportSection()
                        }
                    }
                }
            }
            signInService?.let { service ->
                MusicServiceSignInSheet(
                    service = service,
                    onSignedIn = {
                        signInService = null
                        pickerService = service
                    },
                    onDismiss = { signInService = null }
                )
            }
            pickerService?.let { service ->
                MusicServicePickerSheet(
                    service = service,
                    onImport = { chosen ->
                        pickerService = null
                        MusicServiceSync.sync(context, service, chosen)
                        progressService = service
                    },
                    onDismiss = { pickerService = null }
                )
            }
            progressService?.let { service ->
                MusicServiceProgressPage(service = service, onClose = { progressService = null })
            }
            if (reviewSpotify) {
                MusicMissedSongsPage(
                    misses = webSync.unmatched,
                    onPick = { miss, song -> MusicSpotifyWebSync.resolveMissed(context, miss, song) },
                    onClose = { reviewSpotify = false }
                )
            }
        }
    ) {
        IntegrationHero(
            kicker = stringResource(Res.string.music_int_kicker),
            title = stringResource(Res.string.music_int_hero_title),
            count = stringResource(Res.string.music_int_hero_count, connectedCount, serviceCount),
            hint = stringResource(Res.string.music_int_hero_hint),
            marks = listOf(
                IntegrationMark(Icons.Default.Album, navidrome.configured),
                IntegrationMark(Icons.Default.Cloud, webDav.configured),
                IntegrationMark(Icons.Default.MusicNote, spotifyWeb.connected),
                IntegrationMark(Icons.Default.LibraryMusic, serviceSessions[MusicService.APPLE.id]?.connected == true),
                IntegrationMark(Icons.Default.Waves, serviceSessions[MusicService.TIDAL.id]?.connected == true),
                IntegrationMark(Icons.Default.Favorite, lastFm.configured),
                IntegrationMark(Icons.Default.Link, libreConnected),
                IntegrationMark(Icons.Default.AutoAwesome, gemini.configured)
            )
        )

        // --- Servers: your own music on your network ---
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IntegrationSectionHeading(
                title = stringResource(Res.string.music_int_sec_servers),
                subtitle = stringResource(Res.string.music_int_sec_servers_sub)
            )
            val enabledCount = addons.count { it.enabled }
            IntegrationLinkRow(
                icon = Icons.Default.Album,
                tint = MusicPalette.accentTeal,
                title = stringResource(Res.string.music_src_navidrome_title),
                summary = if (navidrome.configured) {
                    stringResource(Res.string.music_src_connected_to, srcHost(navidrome.url))
                } else {
                    stringResource(Res.string.music_src_navidrome_blank)
                },
                status = if (navidrome.configured) connectedLabel else notConnectedLabel,
                tone = if (navidrome.configured) IntegrationTone.Ok else IntegrationTone.Neutral,
                onClick = onOpenNavidrome
            )
            IntegrationLinkRow(
                icon = Icons.Default.Cloud,
                tint = MusicPalette.accent,
                title = stringResource(Res.string.music_src_webdav_title),
                summary = if (webDav.configured) {
                    stringResource(Res.string.music_src_connected_to, srcHost(webDav.url))
                } else {
                    stringResource(Res.string.music_src_webdav_blank)
                },
                status = if (webDav.configured) connectedLabel else notConnectedLabel,
                tone = if (webDav.configured) IntegrationTone.Ok else IntegrationTone.Neutral,
                onClick = onOpenWebDav
            )
            IntegrationLinkRow(
                icon = Icons.Default.Extension,
                tint = MusicPalette.accent,
                title = stringResource(Res.string.music_ui_music_sources),
                summary = when {
                    addons.isEmpty() -> stringResource(Res.string.music_src_sources_blank)
                    enabledCount == 0 -> stringResource(Res.string.music_src_sources_all_off, addons.size)
                    else -> stringResource(Res.string.music_src_sources_some_on, enabledCount, addons.size)
                },
                onClick = onOpenSources
            )
        }

        // --- Import: playlists from other services ---
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IntegrationSectionHeading(
                title = stringResource(Res.string.music_int_sec_import),
                subtitle = stringResource(Res.string.music_int_sec_import_sub)
            )
            // one list of services; each opens its own card, with the link import as the way that needs no sign-in
            ProviderRow(
                tile = Brush.linearGradient(listOf(Color(0xFF1ED760), Color(0xFF14A44D))),
                icon = Icons.Default.MusicNote,
                iconTint = Color.Black,
                title = "Spotify",
                detail = stringResource(Res.string.music_prov_spotify),
                connected = spotifyWeb.connected,
                onClick = { providerSheet = "spotify" }
            )
            ProviderRow(
                tile = Brush.linearGradient(listOf(Color(0xFFFF5C7A), Color(0xFFFA233B))),
                icon = Icons.Default.LibraryMusic,
                iconTint = Color.White,
                title = "Apple Music",
                detail = stringResource(Res.string.music_prov_apple),
                connected = serviceSessions[MusicService.APPLE.id]?.connected == true,
                onClick = { providerSheet = "apple" }
            )
            ProviderRow(
                tile = Brush.linearGradient(listOf(Color(0xFFFF1A1A), Color(0xFFD40000))),
                icon = Icons.Default.PlayArrow,
                iconTint = Color.White,
                title = "YouTube Music",
                detail = stringResource(Res.string.music_prov_youtube),
                connected = youtubeSignedIn,
                onClick = onOpenYouTube
            )
            ProviderRow(
                tile = Brush.linearGradient(listOf(Color(0xFF1A1A1A), Color(0xFF000000))),
                icon = Icons.Default.Waves,
                iconTint = Color.White,
                title = "Tidal",
                detail = stringResource(Res.string.music_prov_tidal),
                connected = serviceSessions[MusicService.TIDAL.id]?.connected == true,
                onClick = { providerSheet = "tidal" }
            )
            ProviderDivider(stringResource(Res.string.music_prov_or))
            ProviderRow(
                tile = Brush.linearGradient(listOf(Color(0xFFE6E6EA), Color(0xFFCFCFD6))),
                icon = Icons.Default.Link,
                iconTint = Color.Black,
                title = stringResource(Res.string.music_prov_link),
                detail = stringResource(Res.string.music_prov_link_detail),
                connected = false,
                onClick = { providerSheet = "link" }
            )
        }

        // --- Scrobbling: a log of what you play ---
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IntegrationSectionHeading(
                title = stringResource(Res.string.music_int_sec_scrobble),
                subtitle = stringResource(Res.string.music_int_sec_scrobble_sub)
            )
            LastFmSection(
                config = lastFm,
                username = lastFmUsername,
                onUsername = {
                    lastFmUsername = it
                    lastFmError = null
                },
                password = lastFmPassword,
                onPassword = {
                    lastFmPassword = it
                    lastFmError = null
                },
                signingIn = lastFmSigningIn,
                message = lastFmMessage,
                error = lastFmError?.let { it.ifBlank { lastFmRejected } },
                onLogin = { lastFmLogin() },
                onToggle = { MusicScrobbler.setEnabled(context, it) },
                onSignOut = {
                    MusicScrobbler.logout(context)
                    lastFmUsername = ""
                    lastFmPassword = ""
                    lastFmMessage = lastFmSignedOutText
                    lastFmError = null
                }
            )
            LibreFmSection()
        }

        // --- Suggestions: an AI picks from what you choose to share ---
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IntegrationSectionHeading(
                title = stringResource(Res.string.music_int_sec_suggest),
                subtitle = stringResource(Res.string.music_int_sec_suggest_sub)
            )
            GeminiSection(
                context = context,
                gemini = gemini,
                key = geminiKey,
                onKey = { geminiKey = it },
                replacing = geminiReplacing,
                onReplacing = { geminiReplacing = it },
                onOpenModels = { showModels = true }
            )
        }
    }
}

@Composable
private fun SpotifyAccountPanel(
    connected: Boolean,
    accountName: String?,
    sync: SpotifyWebSyncState,
    message: String?,
    onSignIn: () -> Unit,
    onSync: () -> Unit,
    onCancel: () -> Unit,
    onReview: () -> Unit,
    onDisconnect: () -> Unit,
) {
    IntegrationPanel(
        icon = Icons.Default.MusicNote,
        tint = MusicPalette.accentTeal,
        title = stringResource(Res.string.music_ui_spotify_account),
        summary = if (connected) {
            stringResource(
                Res.string.settings_trakt_connected_as,
                accountName ?: stringResource(Res.string.music_ui_spotify_account)
            )
        } else {
            stringResource(Res.string.music_ui_spotify_account_subtitle)
        },
        status = if (connected) {
            stringResource(Res.string.music_int_status_connected)
        } else {
            stringResource(Res.string.music_int_status_not_connected)
        },
        tone = if (connected) IntegrationTone.Ok else IntegrationTone.Neutral
    ) {
        IntegrationBody {
            ImportLastTag("Spotify")
            when {
                sync.busy -> {
                    SrcLoadingCard(
                        text = sync.progress?.resolve() ?: stringResource(Res.string.music_ui_spotify_syncing)
                    )
                    SrcPill(
                        label = stringResource(Res.string.music_imported_cancel),
                        onClick = onCancel,
                        icon = Icons.Default.Close,
                        style = SrcPillStyle.Ghost
                    )
                }
                connected -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SrcPill(
                        label = stringResource(Res.string.music_ui_spotify_sync),
                        onClick = onSync,
                        icon = Icons.Default.Sync,
                        style = SrcPillStyle.Main
                    )
                    SrcPill(
                        label = stringResource(Res.string.settings_debrid_disconnect),
                        onClick = onDisconnect
                    )
                }
                else -> SrcPill(
                    label = stringResource(Res.string.music_ui_spotify_sign_in),
                    onClick = onSignIn,
                    style = SrcPillStyle.Main
                )
            }
            sync.result?.let {
                SrcStateCard(
                    tone = SrcTone.Good,
                    kicker = stringResource(Res.string.music_src_spotify_last_sync),
                    title = it.resolve()
                )
            }
            if (!sync.busy && sync.unmatched.isNotEmpty()) {
                SrcPill(
                    label = stringResource(Res.string.music_pick_review, sync.unmatched.size),
                    onClick = onReview,
                    icon = Icons.Default.Search
                )
            }
            sync.error?.let {
                SrcStateCard(
                    tone = SrcTone.Error,
                    title = stringResource(Res.string.music_src_spotify_sync_failed),
                    body = it.resolve()
                ) {
                    SrcPill(
                        label = stringResource(Res.string.music_src_try_again),
                        onClick = if (connected) onSync else onSignIn,
                        icon = Icons.Default.Refresh
                    )
                }
            }
            message?.let { SrcStateCard(tone = SrcTone.Good, title = it) }
            if (connected) {
                SrcDetails(text = stringResource(Res.string.music_ui_spotify_session_stays_encrypted))
            }
        }
    }
}

@Composable
private fun SpotifyImportPanel(
    link: String,
    onLink: (String) -> Unit,
    linkError: String?,
    importState: SpotifyImportState,
    onImport: () -> Unit,
    onCancel: () -> Unit,
) {
    IntegrationPanel(
        icon = Icons.Default.Link,
        tint = MusicPalette.accentTeal,
        title = stringResource(Res.string.music_ui_spotify_playlists),
        summary = stringResource(Res.string.music_src_import_summary)
    ) {
        IntegrationBody {
            ImportLastTag("Spotify")
            SrcField(
                label = stringResource(Res.string.live_tv_ui_playlist_link),
                value = link,
                onValueChange = onLink,
                placeholder = stringResource(Res.string.music_ui_https_open_spotify_com_playlist),
                helper = stringResource(Res.string.music_src_import_helper),
                error = linkError,
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go,
                enabled = !importState.busy,
                onImeAction = onImport
            )
            if (importState.busy) {
                SrcLoadingCard(
                    text = importState.progress?.resolve() ?: stringResource(Res.string.music_ui_importing)
                )
                SrcPill(
                    label = stringResource(Res.string.music_imported_cancel),
                    onClick = onCancel,
                    icon = Icons.Default.Close,
                    style = SrcPillStyle.Ghost
                )
            } else {
                SrcPill(
                    label = stringResource(Res.string.music_ui_import_playlist),
                    onClick = onImport,
                    style = SrcPillStyle.Main
                )
            }
            importState.result?.let {
                SrcStateCard(tone = SrcTone.Good, title = it.resolve())
            }
            importState.error?.let {
                SrcStateCard(
                    tone = SrcTone.Error,
                    title = stringResource(Res.string.music_src_import_failed),
                    body = it.resolve()
                ) {
                    SrcPill(
                        label = stringResource(Res.string.music_src_try_again),
                        onClick = onImport,
                        icon = Icons.Default.Refresh,
                        enabled = link.isNotBlank()
                    )
                }
            }
        }
    }
}

@Composable
private fun LastFmSection(
    config: LastFmConfig,
    username: String,
    onUsername: (String) -> Unit,
    password: String,
    onPassword: (String) -> Unit,
    signingIn: Boolean,
    message: String?,
    error: String?,
    onLogin: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onSignOut: () -> Unit,
) {
    when {
        config.configured -> {
            IntegrationPanel(
                icon = Icons.Default.Favorite,
                tint = MusicPalette.accentCoral,
                title = stringResource(Res.string.music_src_lastfm_title),
                summary = stringResource(Res.string.music_int_signed_in_as, config.username),
                status = if (config.enabled) {
                    stringResource(Res.string.music_int_status_connected)
                } else {
                    stringResource(Res.string.music_int_status_paused)
                },
                tone = if (config.enabled) IntegrationTone.Ok else IntegrationTone.Neutral
            ) {
                IntegrationRowGroup {
                    ToggleRow(
                        icon = Icons.Default.Favorite,
                        title = stringResource(Res.string.music_src_lastfm_toggle_title),
                        detail = if (config.enabled) {
                            stringResource(Res.string.music_src_lastfm_toggle_on, config.username)
                        } else {
                            stringResource(Res.string.music_src_lastfm_toggle_off, config.username)
                        },
                        checked = config.enabled,
                        onChange = onToggle,
                        flat = true
                    )
                }
                IntegrationBody {
                    Row {
                        SrcPill(
                            label = stringResource(Res.string.music_ui_sign_out),
                            onClick = onSignOut,
                            icon = Icons.Default.Logout
                        )
                    }
                }
            }
        }
        !config.available -> SrcStateCard(
            tone = SrcTone.Warn,
            title = stringResource(Res.string.music_src_lastfm_unavailable_title),
            body = stringResource(Res.string.music_src_lastfm_unavailable_body)
        )
        else -> IntegrationPanel(
            icon = Icons.Default.Favorite,
            tint = MusicPalette.accentCoral,
            title = stringResource(Res.string.music_src_lastfm_title),
            summary = stringResource(Res.string.music_src_lastfm_blank),
            status = stringResource(Res.string.music_int_status_not_connected),
            tone = IntegrationTone.Neutral
        ) {
            IntegrationBody {
                SrcField(
                    label = stringResource(Res.string.live_tv_username),
                    value = username,
                    onValueChange = onUsername,
                    placeholder = stringResource(Res.string.music_ui_last_fm_username),
                    enabled = !signingIn
                )
                SrcField(
                    label = stringResource(Res.string.compose_auth_password),
                    value = password,
                    onValueChange = onPassword,
                    placeholder = stringResource(Res.string.music_ui_last_fm_password),
                    password = true,
                    imeAction = ImeAction.Done,
                    enabled = !signingIn,
                    helper = stringResource(Res.string.music_src_lastfm_privacy),
                    onImeAction = onLogin
                )
                SrcPill(
                    label = if (signingIn) {
                        stringResource(Res.string.music_ui_signing_in)
                    } else {
                        stringResource(Res.string.music_ui_log_in)
                    },
                    onClick = onLogin,
                    style = SrcPillStyle.Main,
                    enabled = username.isNotBlank() && password.isNotBlank(),
                    busy = signingIn
                )
            }
        }
    }
    message?.let { SrcStateCard(tone = SrcTone.Good, title = it) }
    error?.let {
        SrcStateCard(
            tone = SrcTone.Error,
            title = stringResource(Res.string.music_src_lastfm_failed_title),
            body = stringResource(Res.string.music_src_lastfm_failed_body)
        ) {
            if (it != stringResource(Res.string.music_src_lastfm_failed_body)) SrcDetails(text = it)
        }
    }
}

@Composable
private fun GeminiSection(
    context: Context,
    gemini: MusicGeminiUiState,
    key: String,
    onKey: (String) -> Unit,
    replacing: Boolean,
    onReplacing: (Boolean) -> Unit,
    onOpenModels: () -> Unit,
) {
    if (gemini.configured && !replacing) {
        IntegrationPanel(
            icon = Icons.Default.AutoAwesome,
            tint = MusicPalette.accent,
            title = stringResource(Res.string.music_src_gemini_title),
            summary = stringResource(Res.string.music_gemini_key_saved_hidden),
            status = stringResource(Res.string.music_int_status_connected),
            tone = IntegrationTone.Ok
        ) {
            IntegrationRowGroup {
                ToggleRow(
                    icon = Icons.Default.AutoAwesome,
                    title = stringResource(Res.string.music_src_gemini_toggle_title),
                    detail = stringResource(Res.string.music_gemini_key_saved_hidden),
                    checked = gemini.enabled,
                    onChange = { MusicGeminiController.setEnabled(context, it) },
                    flat = true
                )
                LinkRow(
                    icon = Icons.Default.Tune,
                    title = stringResource(Res.string.music_gemini_model),
                    summary = if (gemini.loadingModels && gemini.availableModels.isEmpty()) {
                        stringResource(Res.string.music_src_loading_short)
                    } else {
                        gemini.availableModels.firstOrNull { it.id == gemini.model }?.displayName
                            ?: gemini.model
                    },
                    onClick = onOpenModels,
                    flat = true
                )
            }

            IntegrationBody {
                Head(stringResource(Res.string.music_gemini_share_heading))
            }
            IntegrationRowGroup {
                ToggleRow(
                    icon = Icons.Default.Star,
                    title = stringResource(Res.string.music_gemini_share_top_artists),
                    detail = stringResource(Res.string.music_src_share_top_artists_detail),
                    checked = gemini.shareTopArtists,
                    onChange = { MusicGeminiController.setShareTopArtists(it) },
                    flat = true
                )
                ToggleRow(
                    icon = Icons.Default.Favorite,
                    title = stringResource(Res.string.music_gemini_share_liked),
                    detail = stringResource(Res.string.music_src_share_liked_detail),
                    checked = gemini.shareLiked,
                    onChange = { MusicGeminiController.setShareLiked(it) },
                    flat = true
                )
                ToggleRow(
                    icon = Icons.Default.History,
                    title = stringResource(Res.string.music_gemini_share_recents),
                    detail = stringResource(Res.string.music_src_share_recents_detail),
                    checked = gemini.shareRecents,
                    onChange = { MusicGeminiController.setShareRecents(it) },
                    flat = true
                )
                ToggleRow(
                    icon = Icons.Default.PlaylistPlay,
                    title = stringResource(Res.string.music_gemini_share_playlists),
                    detail = stringResource(Res.string.music_src_share_playlists_detail),
                    checked = gemini.sharePlaylists,
                    onChange = { MusicGeminiController.setSharePlaylists(it) },
                    flat = true
                )
            }

            IntegrationBody {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SrcPill(
                        label = if (gemini.generating) {
                            stringResource(Res.string.music_gemini_generating)
                        } else {
                            stringResource(Res.string.music_gemini_generate)
                        },
                        onClick = { MusicGeminiController.generate(context) },
                        icon = Icons.Default.AutoAwesome,
                        style = SrcPillStyle.Main,
                        enabled = !gemini.generating,
                        busy = gemini.generating
                    )
                    if (gemini.tracks.isNotEmpty() || gemini.albums.isNotEmpty()) {
                        SrcPill(
                            label = stringResource(Res.string.music_gemini_clear_suggestions),
                            onClick = { MusicGeminiController.clearSuggestions(context) }
                        )
                    }
                }
                gemini.error?.let {
                    SrcStateCard(
                        tone = SrcTone.Error,
                        title = stringResource(Res.string.music_src_gemini_failed_title),
                        body = it.resolve()
                    ) {
                        SrcPill(
                            label = stringResource(Res.string.music_src_try_again),
                            onClick = { MusicGeminiController.generate(context) },
                            icon = Icons.Default.Refresh,
                            enabled = !gemini.generating
                        )
                    }
                }
                gemini.notice?.let { SrcStateCard(tone = SrcTone.Good, title = it.resolve()) }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SrcPill(
                        label = stringResource(Res.string.music_gemini_replace_key),
                        onClick = { onReplacing(true) }
                    )
                    SrcPill(
                        label = stringResource(Res.string.music_gemini_remove_key),
                        onClick = {
                            MusicGeminiController.removeKey(context)
                            onKey("")
                            onReplacing(false)
                        },
                        style = SrcPillStyle.Danger
                    )
                }
                SrcDetails(text = stringResource(Res.string.music_gemini_footer))
            }
        }
    } else {
        IntegrationPanel(
            icon = Icons.Default.AutoAwesome,
            tint = MusicPalette.accent,
            title = stringResource(Res.string.music_src_gemini_title),
            summary = stringResource(Res.string.music_src_gemini_blank),
            status = if (gemini.configured) {
                stringResource(Res.string.music_int_status_connected)
            } else {
                stringResource(Res.string.music_int_status_not_connected)
            },
            tone = if (gemini.configured) IntegrationTone.Ok else IntegrationTone.Neutral
        ) {
            IntegrationBody {
                val save: () -> Unit = {
                    if (key.isNotBlank()) {
                        MusicGeminiController.saveKey(context, key)
                        onKey("")
                        onReplacing(false)
                    }
                }
                SrcField(
                    label = stringResource(Res.string.music_gemini_api_key_label),
                    value = key,
                    onValueChange = onKey,
                    placeholder = "AIza…",
                    password = true,
                    imeAction = ImeAction.Done,
                    helper = stringResource(Res.string.music_gemini_key_storage_note),
                    onImeAction = { save() }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SrcPill(
                        label = stringResource(Res.string.music_gemini_save_key),
                        onClick = { save() },
                        style = SrcPillStyle.Main,
                        enabled = key.isNotBlank()
                    )
                    if (gemini.configured) {
                        SrcPill(
                            label = stringResource(Res.string.action_cancel),
                            onClick = {
                                onKey("")
                                onReplacing(false)
                            }
                        )
                    }
                }
                SrcDetails(text = stringResource(Res.string.music_gemini_footer))
            }
        }
    }
}

@Composable
private fun GeminiModelSheet(gemini: MusicGeminiUiState, onDismiss: () -> Unit) {
    SrcSheet(
        title = stringResource(Res.string.music_src_model_title),
        subtitle = stringResource(Res.string.music_src_model_sub),
        onDismiss = onDismiss
    ) {
        val models = gemini.availableModels
        when {
            gemini.loadingModels && models.isEmpty() ->
                SrcLoadingCard(stringResource(Res.string.music_src_model_loading))
            models.isEmpty() -> SrcStateCard(
                tone = if (gemini.modelLoadError != null) SrcTone.Error else SrcTone.Plain,
                title = stringResource(Res.string.music_src_model_none_title),
                body = gemini.modelLoadError ?: stringResource(Res.string.music_src_model_none_body)
            )
            else -> SettingsCard {
                models.forEach { model ->
                    SrcChoiceRow(
                        title = model.displayName,
                        detail = model.id,
                        selected = model.id == gemini.model,
                        onClick = {
                            MusicGeminiController.setModel(model.id)
                            onDismiss()
                        }
                    )
                }
            }
        }
        if (models.isNotEmpty()) {
            gemini.modelLoadError?.let {
                Text(text = it, color = MusicPalette.textMuted, fontSize = 13.sp)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SrcPill(
                label = if (gemini.loadingModels) {
                    stringResource(Res.string.music_src_loading_short)
                } else {
                    stringResource(Res.string.profile_insights_refresh)
                },
                onClick = { MusicGeminiController.refreshModels() },
                icon = Icons.Default.Refresh,
                enabled = gemini.configured && !gemini.loadingModels,
                busy = gemini.loadingModels
            )
        }
    }
}
