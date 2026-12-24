package com.nuvio.app.music

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/**
 * Browse and stream a WebDAV music folder. The page has a setup form, a folder browser and a
 * short line about the search index, and says plainly what to do when the server doesn't answer.
 */
@Composable
internal fun MusicWebDavScreen(
    onClose: () -> Unit,
    onPlay: (List<Song>, Int) -> Unit
) {
    val context = LocalContext.current
    val config by MusicWebDav.config.collectAsState()
    var editing by remember { mutableStateOf(false) }
    var showRemove by remember { mutableStateOf(false) }
    var browseUrl by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<WebDavEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val index by MusicWebDavIndex.state.collectAsState()
    val couldntRead = stringResource(Res.string.music_ui_couldn_t_read_that_folder)
    val rootName = stringResource(Res.string.music_ui_music_library)
    val folderName = stringResource(Res.string.music_ui_folder)

    // Search reads a saved list of the files on the server; this keeps it current.
    LaunchedEffect(config.configured, config.url, config.username) {
        if (config.configured) MusicWebDavIndex.ensureFresh(context)
    }

    LaunchedEffect(Unit) {
        MusicWebDav.init(context)
    }

    LaunchedEffect(config.configured) {
        if (!config.configured) {
            editing = true
            browseUrl = ""
        } else {
            editing = false
            if (browseUrl.isBlank()) browseUrl = config.url
        }
    }

    LaunchedEffect(config.configured, browseUrl, reload) {
        if (!config.configured || browseUrl.isBlank()) return@LaunchedEffect
        loading = true
        error = null
        MusicWebDav.list(context, browseUrl).fold(
            onSuccess = { entries = it },
            onFailure = { error = it.message ?: couldntRead }
        )
        loading = false
    }

    val setup = editing || !config.configured
    val goBack: () -> Unit = {
        if (editing && config.configured) editing = false else onClose()
    }
    BackHandler(onBack = goBack)

    SrcPage(
        title = stringResource(Res.string.music_src_webdav_title),
        subtitle = if (config.configured) {
            srcHost(config.url)
        } else {
            stringResource(Res.string.music_src_webdav_setup_sub)
        },
        onBack = goBack,
        scrollable = setup,
        trailing = {
            if (!setup) {
                SrcIconButton(
                    icon = Icons.Default.Refresh,
                    label = stringResource(Res.string.profile_insights_refresh),
                    onClick = {
                        reload++
                        MusicWebDavIndex.refresh(context)
                    }
                )
                SrcIconButton(
                    icon = Icons.Default.Settings,
                    label = stringResource(Res.string.music_src_server_settings),
                    onClick = { editing = true }
                )
            }
        },
        overlay = {
            if (showRemove) {
                SrcConfirmSheet(
                    title = stringResource(Res.string.music_src_webdav_remove_title),
                    body = stringResource(Res.string.music_src_server_remove_body),
                    confirmLabel = stringResource(Res.string.action_remove),
                    onConfirm = {
                        showRemove = false
                        entries = emptyList()
                        browseUrl = ""
                        MusicWebDav.clear(context)
                    },
                    onDismiss = { showRemove = false }
                )
            }
        }
    ) {
        if (setup) {
            WebDavConnectForm(
                current = config,
                onCancel = if (config.configured) {
                    { editing = false }
                } else {
                    null
                },
                onRemove = if (config.configured) {
                    { showRemove = true }
                } else {
                    null
                },
                onSave = { url, user, password ->
                    MusicWebDav.save(context, url, user, password)
                    browseUrl = if (url.trim().endsWith("/")) url.trim() else url.trim() + "/"
                    editing = false
                }
            )
        } else {
            WebDavIndexStatus(index = index, onRetry = { MusicWebDavIndex.refresh(context) })
            WebDavBrowser(
                entries = entries,
                loading = loading,
                error = error,
                browseUrl = browseUrl,
                rootUrl = config.url,
                rootName = rootName,
                folderName = folderName,
                onUp = {
                    browseUrl = parentUrl(browseUrl.takeIf { it != config.url } ?: config.url)
                        .takeIf { it.length >= config.url.length } ?: config.url
                },
                onFolder = { browseUrl = it.url },
                onFile = { entry ->
                    val audio = entries.filter { !it.isDirectory && MusicWebDav.isAudio(it.name) }
                    val position = audio.indexOfFirst { it.url == entry.url }
                    if (position >= 0) onPlay(audio.map(::webDavSong), position)
                },
                onPlayAll = {
                    val audio = entries.filter { !it.isDirectory && MusicWebDav.isAudio(it.name) }
                    if (audio.isNotEmpty()) onPlay(audio.map(::webDavSong), 0)
                },
                onRetry = { reload++ },
                onServer = { editing = true }
            )
        }
    }
}

@Composable
private fun WebDavConnectForm(
    current: WebDavConfig,
    onCancel: (() -> Unit)?,
    onRemove: (() -> Unit)?,
    onSave: (String, String, String) -> Unit
) {
    var url by remember(current.url) { mutableStateOf(current.url) }
    var user by remember(current.username) { mutableStateOf(current.username) }
    var password by remember(current.password) { mutableStateOf(current.password) }
    var urlError by remember { mutableStateOf<String?>(null) }
    val badUrl = stringResource(Res.string.music_src_webdav_bad_address)

    val save: () -> Unit = {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            urlError = badUrl
        } else {
            urlError = null
            onSave(url, user, password)
        }
    }

    SrcPanel(
        icon = Icons.Default.Cloud,
        title = stringResource(Res.string.music_ui_connect_your_server),
        summary = stringResource(Res.string.music_src_webdav_form_sub)
    ) {
        SrcField(
            label = stringResource(Res.string.music_src_server_address),
            value = url,
            onValueChange = {
                url = it
                urlError = null
            },
            placeholder = stringResource(Res.string.music_ui_https_example_com_music),
            helper = stringResource(Res.string.music_src_webdav_address_helper),
            error = urlError,
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Next
        )
        SrcField(
            label = stringResource(Res.string.live_tv_username),
            value = user,
            onValueChange = { user = it },
            placeholder = stringResource(Res.string.music_ui_optional),
            imeAction = ImeAction.Next
        )
        SrcField(
            label = stringResource(Res.string.compose_auth_password),
            value = password,
            onValueChange = { password = it },
            placeholder = stringResource(Res.string.music_ui_optional),
            password = true,
            imeAction = ImeAction.Done,
            onImeAction = save
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SrcPill(
                label = if (current.configured) {
                    stringResource(Res.string.music_ui_save_changes)
                } else {
                    stringResource(Res.string.live_tv_connect)
                },
                onClick = save,
                icon = Icons.Default.Cloud,
                style = SrcPillStyle.Main,
                enabled = url.isNotBlank()
            )
            if (onCancel != null) {
                SrcPill(label = stringResource(Res.string.action_cancel), onClick = onCancel)
            }
        }
    }
    if (onRemove != null) {
        SrcPill(
            label = stringResource(Res.string.music_src_remove_server),
            onClick = onRemove,
            icon = Icons.Default.Delete,
            style = SrcPillStyle.Danger
        )
    }
}

/** One line about the search index: building, ready, not built, or failed with a way to retry. */
@Composable
private fun WebDavIndexStatus(index: WebDavIndexState, onRetry: () -> Unit) {
    val updated = remember(index.lastIndexedMs) {
        if (index.lastIndexedMs > 0L) {
            DateUtils.getRelativeTimeSpanString(
                index.lastIndexedMs,
                System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS
            ).toString()
        } else {
            ""
        }
    }
    when {
        index.indexing -> SrcLoadingCard(
            stringResource(Res.string.music_webdav_index_building, index.entryCount)
        )
        index.error != null -> SrcStateCard(
            tone = SrcTone.Error,
            title = stringResource(Res.string.music_src_index_failed_title),
            body = stringResource(Res.string.music_src_index_failed_body)
        ) {
            if (index.error.isNotBlank()) SrcDetails(text = index.error)
            SrcPill(
                label = stringResource(Res.string.music_src_try_again),
                onClick = onRetry,
                icon = Icons.Default.Refresh
            )
        }
        else -> Column(
            Modifier.padding(start = 4.dp, top = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            if (index.lastIndexedMs > 0L) MusicPalette.accentTeal else MusicPalette.textMuted
                        )
                )
                Text(
                    text = if (index.lastIndexedMs > 0L) {
                        stringResource(Res.string.music_webdav_index_ready, index.entryCount, updated)
                    } else {
                        stringResource(Res.string.music_webdav_index_not_built)
                    },
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (index.truncated) {
                Text(
                    text = stringResource(Res.string.music_webdav_index_limits),
                    color = MusicPalette.textMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(start = 16.dp)
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.WebDavBrowser(
    entries: List<WebDavEntry>,
    loading: Boolean,
    error: String?,
    browseUrl: String,
    rootUrl: String,
    rootName: String,
    folderName: String,
    onUp: () -> Unit,
    onFolder: (WebDavEntry) -> Unit,
    onFile: (WebDavEntry) -> Unit,
    onPlayAll: () -> Unit,
    onRetry: () -> Unit,
    onServer: () -> Unit
) {
    val audio = entries.filter { !it.isDirectory && MusicWebDav.isAudio(it.name) }
    val atRoot = browseUrl == rootUrl
    val upLabel = stringResource(Res.string.music_src_up_one_folder)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = folderLabel(browseUrl, rootUrl, rootName, folderName),
                color = MusicPalette.text,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!loading && error == null) {
                Text(
                    text = stringResource(
                        Res.string.music_src_folder_counts,
                        entries.count { it.isDirectory },
                        audio.size
                    ),
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp
                )
            }
        }
        if (audio.isNotEmpty()) {
            SrcPill(
                label = stringResource(Res.string.music_ui_play_folder),
                onClick = onPlayAll,
                icon = Icons.Default.PlayArrow,
                style = SrcPillStyle.Main
            )
        }
    }
    when {
        loading -> SrcLoadingCard(stringResource(Res.string.music_src_folder_loading))
        error != null -> SrcStateCard(
            tone = SrcTone.Error,
            title = stringResource(Res.string.music_src_folder_failed_title),
            body = stringResource(Res.string.music_src_folder_failed_body)
        ) {
            if (error.isNotBlank()) SrcDetails(text = error)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SrcPill(
                    label = stringResource(Res.string.music_src_try_again),
                    onClick = onRetry,
                    icon = Icons.Default.Refresh,
                    style = SrcPillStyle.Main
                )
                SrcPill(
                    label = stringResource(Res.string.music_src_server_settings),
                    onClick = onServer,
                    icon = Icons.Default.Settings
                )
            }
            if (!atRoot) {
                SrcPill(label = upLabel, onClick = onUp, icon = Icons.Default.KeyboardArrowUp)
            }
        }
        entries.isEmpty() -> SrcStateCard(
            title = stringResource(Res.string.music_src_folder_empty_title),
            body = stringResource(Res.string.music_ui_no_music_files_in_this_folder)
        ) {
            if (!atRoot) {
                SrcPill(label = upLabel, onClick = onUp, icon = Icons.Default.KeyboardArrowUp)
            }
        }
        else -> LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 28.dp + LocalMusicListBottomInset.current),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (!atRoot) {
                item(key = "up") {
                    SrcListRow(
                        title = upLabel,
                        subtitle = null,
                        onClick = onUp,
                        leading = { SrcIconBox(Icons.Default.KeyboardArrowUp) }
                    )
                }
            }
            items(entries, key = { it.url }) { entry ->
                WebDavRow(
                    entry = entry,
                    folderName = folderName,
                    onClick = { if (entry.isDirectory) onFolder(entry) else onFile(entry) }
                )
            }
        }
    }
}

@Composable
private fun WebDavRow(entry: WebDavEntry, folderName: String, onClick: () -> Unit) {
    SrcListRow(
        title = if (entry.isDirectory) entry.name else entry.name.substringBeforeLast('.'),
        subtitle = if (entry.isDirectory) folderName else formatDownloadBytes(entry.size),
        onClick = onClick,
        leading = {
            SrcIconBox(
                icon = if (entry.isDirectory) Icons.Default.Folder else Icons.Default.MusicNote,
                tint = if (entry.isDirectory) MusicPalette.accent else MusicPalette.accentTeal
            )
        },
        trailing = {
            Icon(
                if (entry.isDirectory) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Default.PlayArrow,
                contentDescription = null,
                tint = MusicPalette.textMuted,
                modifier = Modifier.size(22.dp)
            )
        }
    )
}

private fun webDavSong(entry: WebDavEntry): Song = Song(
    videoId = "webdav:${entry.url}",
    title = entry.name.substringBeforeLast('.').ifBlank { entry.name },
    artist = "WebDAV",
    thumbnailUrl = null,
    localUri = entry.url
)

private fun folderLabel(url: String, rootUrl: String, rootName: String, folderName: String): String {
    if (url == rootUrl) return rootName
    val decoded = runCatching { java.net.URLDecoder.decode(url, "UTF-8") }.getOrDefault(url)
    return decoded.trimEnd('/').substringAfterLast('/').ifBlank { folderName }
}

private fun parentUrl(url: String): String {
    val trimmed = url.trimEnd('/')
    val cut = trimmed.lastIndexOf('/')
    return if (cut > 8) trimmed.substring(0, cut + 1) else url
}
