package com.nuvio.app.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * Libre.fm scrobbling card for the Integrations page: sign in with a username and password, then
 * turn scrobbling on or off, or sign out. Only the session key is kept.
 */
@Composable
internal fun LibreFmSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config by MusicLibreFm.config.collectAsState()
    val signInFocus = remember { FocusRequester() }

    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var signingIn by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<MusicText?>(null) }
    var error by remember { mutableStateOf<MusicText?>(null) }

    LaunchedEffect(Unit) { MusicLibreFm.init(context) }
    LaunchedEffect(config.username) {
        if (username.isBlank() && config.username.isNotBlank()) username = config.username
    }

    val showForm = !config.configured || config.sessionExpired
    val status = when {
        config.configured && config.sessionExpired -> stringResource(Res.string.music_int_status_sign_in_again)
        config.configured && config.enabled -> stringResource(Res.string.music_int_status_connected)
        config.configured -> stringResource(Res.string.music_int_status_paused)
        else -> stringResource(Res.string.music_int_status_not_connected)
    }
    val statusTone = when {
        config.configured && config.sessionExpired -> IntegrationTone.Warn
        config.configured && config.enabled -> IntegrationTone.Ok
        else -> IntegrationTone.Neutral
    }

    IntegrationPanel(
        modifier = modifier,
        icon = Icons.Default.Favorite,
        tint = MusicPalette.accent,
        title = stringResource(Res.string.music_int_librefm_title),
        summary = when {
            config.configured && config.sessionExpired ->
                stringResource(Res.string.music_int_librefm_subtitle_expired, config.username)
            config.configured && config.enabled ->
                stringResource(Res.string.music_int_librefm_subtitle_on, config.username)
            config.configured ->
                stringResource(Res.string.music_int_librefm_subtitle_paused, config.username)
            else -> stringResource(Res.string.music_int_librefm_subtitle_off)
        },
        status = status,
        tone = statusTone
    ) {
        IntegrationBody {
            if (showForm) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MusicTextField(
                        label = stringResource(Res.string.music_int_librefm_username),
                        value = username,
                        placeholder = stringResource(Res.string.music_int_librefm_username_hint),
                        onValueChange = { username = it },
                        modifier = Modifier.weight(1f),
                        downFocus = signInFocus
                    )
                    MusicTextField(
                        label = stringResource(Res.string.music_int_librefm_password),
                        value = password,
                        placeholder = stringResource(Res.string.music_int_librefm_password_hint),
                        onValueChange = { password = it },
                        modifier = Modifier.weight(1f),
                        password = true,
                        downFocus = signInFocus
                    )
                }
                SectionNote(stringResource(Res.string.music_int_librefm_privacy))
                SectionPill(
                    icon = Icons.Default.Favorite,
                    label = if (signingIn) {
                        stringResource(Res.string.music_int_librefm_signing_in)
                    } else {
                        stringResource(Res.string.music_int_librefm_sign_in)
                    },
                    modifier = Modifier.focusRequester(signInFocus),
                    primary = true,
                    enabled = !signingIn,
                    onClick = {
                        signingIn = true
                        error = null
                        message = null
                        scope.launch {
                            MusicLibreFm.login(context, username, password).fold(
                                onSuccess = { account ->
                                    password = ""
                                    message = MusicText.Localized(
                                        Res.string.music_int_librefm_signed_in,
                                        listOf(account)
                                    )
                                },
                                onFailure = { failure ->
                                    error = failure.musicText(Res.string.music_int_librefm_unreachable)
                                }
                            )
                            signingIn = false
                        }
                    }
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    SectionPill(
                        icon = Icons.Default.Favorite,
                        label = if (config.enabled) {
                            stringResource(Res.string.music_int_librefm_turn_off)
                        } else {
                            stringResource(Res.string.music_int_librefm_turn_on)
                        },
                        primary = !config.enabled,
                        onClick = {
                            val turnOn = !config.enabled
                            MusicLibreFm.setEnabled(context, turnOn)
                            error = null
                            message = MusicText.Localized(
                                if (turnOn) Res.string.music_int_librefm_is_on else Res.string.music_int_librefm_is_off
                            )
                        }
                    )
                    SectionPill(
                        icon = Icons.Default.Close,
                        label = stringResource(Res.string.music_int_librefm_sign_out),
                        onClick = {
                            MusicLibreFm.logout(context)
                            username = ""
                            password = ""
                            error = null
                            message = MusicText.Localized(Res.string.music_int_librefm_signed_out)
                        }
                    )
                }
            }
            message?.let {
                SectionStatus(it.resolve(), MusicPalette.accentTeal)
            }
            error?.let {
                SectionStatus(it.resolve(), MusicPalette.error)
            }
        }
    }
}

/** Apple Music playlist import card: paste a public playlist link and import it. */
@Composable
internal fun AppleMusicImportSection(modifier: Modifier = Modifier) {
    val state by MusicAppleMusicImport.state.collectAsState()
    LinkImportCard(
        modifier = modifier,
        icon = Icons.Default.MusicNote,
        tint = MusicPalette.accentCoral,
        title = stringResource(Res.string.music_int_apple_title),
        service = "Apple Music",
        hint = stringResource(Res.string.music_int_apple_hint),
        state = state,
        onStart = { context, link -> MusicAppleMusicImport.start(context, link) },
        onCancel = { MusicAppleMusicImport.cancel() }
    )
}

/** Tidal playlist import card: paste a public playlist link and import it. */
@Composable
internal fun TidalImportSection(modifier: Modifier = Modifier) {
    val state by MusicTidalImport.state.collectAsState()
    LinkImportCard(
        modifier = modifier,
        icon = Icons.Default.Album,
        tint = MusicPalette.accentTeal,
        title = stringResource(Res.string.music_int_tidal_title),
        service = "Tidal",
        hint = stringResource(Res.string.music_int_tidal_hint),
        state = state,
        onStart = { context, link -> MusicTidalImport.start(context, link) },
        onCancel = { MusicTidalImport.cancel() }
    )
}

@Composable
private fun LinkImportCard(
    modifier: Modifier,
    icon: ImageVector,
    tint: Color,
    title: String,
    service: String,
    hint: String,
    state: LinkImportState,
    onStart: (android.content.Context, String) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val importFocus = remember { FocusRequester() }
    var link by remember { mutableStateOf("") }
    var pasteFirst by remember { mutableStateOf(false) }

    IntegrationPanel(
        modifier = modifier,
        icon = icon,
        tint = tint,
        title = title,
        summary = stringResource(Res.string.music_int_link_subtitle)
    ) {
        IntegrationBody {
            ImportLastTag(service)
            MusicTextField(
                label = stringResource(Res.string.music_int_link_label),
                value = link,
                placeholder = hint,
                onValueChange = {
                    link = it
                    pasteFirst = false
                },
                downFocus = importFocus
            )
            SectionNote(stringResource(Res.string.music_int_public_note, service))
            Row(
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionPill(
                    icon = icon,
                    label = if (state.busy) {
                        stringResource(Res.string.music_int_importing)
                    } else {
                        stringResource(Res.string.music_int_import)
                    },
                    modifier = Modifier.focusRequester(importFocus),
                    primary = true,
                    enabled = !state.busy,
                    onClick = {
                        if (link.isBlank()) {
                            pasteFirst = true
                        } else {
                            pasteFirst = false
                            onStart(context, link.trim())
                        }
                    }
                )
                if (state.busy) {
                    SectionPill(
                        icon = Icons.Default.Close,
                        label = stringResource(Res.string.music_int_cancel_import),
                        onClick = onCancel
                    )
                }
            }
            state.progress?.let {
                SectionStatus(it.resolve(), MusicPalette.textSecondary)
            }
            state.result?.let {
                SectionStatus(it.resolve(), MusicPalette.accentTeal)
            }
            if (pasteFirst) {
                SectionStatus(stringResource(Res.string.music_int_paste_first, service), MusicPalette.error)
            }
            state.error?.let {
                SectionStatus(it.resolve(), MusicPalette.error)
            }
        }
    }
}

/**
 * A pill with an icon and a word or two. [primary] is the white main action; the rest are charcoal.
 * The shared Src pill does the drawing, so these match the other Music pages.
 */
@Composable
private fun SectionPill(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    SrcPill(
        label = label,
        onClick = onClick,
        modifier = modifier,
        icon = icon,
        style = if (primary) SrcPillStyle.Main else SrcPillStyle.Quiet,
        enabled = enabled
    )
}

@Composable
private fun SectionNote(text: String) {
    Text(text = text, color = MusicPalette.textMuted, fontSize = 12.sp)
}

@Composable
private fun SectionStatus(text: String, color: Color) {
    Text(text = text, color = color, fontSize = 12.sp)
}
