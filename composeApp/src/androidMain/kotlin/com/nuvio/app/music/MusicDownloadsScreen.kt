package com.nuvio.app.music

import android.os.Environment
import android.os.StatFs
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.features.settings.DownloadLocationPicker
import com.nuvio.app.livetv.ui.PickDialog
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.launch
import java.util.Locale
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/**
 * The viewer's downloaded music: how much storage it uses, what is still arriving (each with a
 * progress ring) and what failed. Everything here plays from the Media3 cache, so the list also
 * works with the network unplugged.
 */
@Composable
internal fun MusicDownloadsScreen(
    onClose: () -> Unit,
    onPlay: (List<Song>, Int) -> Unit,
    // Inside the Library's Downloads page: no top bar, no back handling and no background of its own.
    embedded: Boolean = false,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val downloads by MusicDownloads.state.collectAsState()
    val playback by MusicPlayer.state.collectAsState()
    val closeFocus = remember { FocusRequester() }
    val firstRowFocus = remember { FocusRequester() }
    var exporting by remember { mutableStateOf<Set<String>>(emptySet()) }
    val exportedTracks by MusicSettings.exportedTracks.collectAsState()
    var exportProgress by remember { mutableStateOf(0f) }
    var exportPhase by remember { mutableStateOf<String?>(null) }
    var exportIndeterminate by remember { mutableStateOf(false) }
    var exportMessage by remember { mutableStateOf<String?>(null) }
    // A download that is waiting for its folder to be picked.
    var pendingFolderStart by remember { mutableStateOf<(() -> Unit)?>(null) }
    val scope = rememberCoroutineScope()
    val completed = downloads.completed
    val active = downloads.active
    val failed = downloads.failed
    val freeBytes = remember(downloads.items) {
        runCatching {
            val root = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
                ?: context.filesDir
            StatFs(root.path).availableBytes
        }.getOrDefault(0L)
    }
    // The row that takes the remote's focus first: the top one on the page.
    val firstId = (active.firstOrNull() ?: failed.firstOrNull() ?: completed.firstOrNull())?.videoId

    LaunchedEffect(Unit) {
        MusicDownloads.init(context)
        withFrameNanos { }
        // Only a remote or keyboard needs focus placed for it; on a touch screen it would draw a ring.
        if (!embedded && !view.isInTouchMode) runCatching { closeFocus.requestFocus() }
    }

    BackHandler(enabled = !embedded, onBack = onClose)

    pendingFolderStart?.let { start ->
        DownloadLocationPicker(
            onLocationSelected = {
                MusicSettings.setExportTreeUri(it)
                pendingFolderStart = null
                start()
            },
            onDismiss = { pendingFolderStart = null },
        )
    }

    val songCountText = when (completed.size) {
        0 -> null
        1 -> stringResource(Res.string.music_lib_song_count_one)
        else -> stringResource(Res.string.music_lib_song_count, completed.size)
    }

    Box(
        Modifier
            .fillMaxSize()
            .then(
                if (embedded) {
                    Modifier
                } else {
                    Modifier
                        .background(MusicPalette.background)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                }
            )
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = if (embedded) 0.dp else 12.dp, bottom = 24.dp)
        ) {
            if (!embedded) {
                item(key = "downloads-head") {
                    PgTopBar(
                        title = stringResource(Res.string.compose_settings_root_downloads_title),
                        subtitle = songCountText,
                        onBack = onClose,
                        backModifier = Modifier.focusRequester(closeFocus),
                        onBackDown = { runCatching { firstRowFocus.requestFocus() } },
                        modifier = Modifier.padding(horizontal = 20.dp)
                    )
                }
            }

            item(key = "downloads-storage") {
                val total = downloads.totalBytes
                val usageDescription = stringResource(Res.string.music_pg_dl_storage_description)
                PgGroup(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)) {
                    PgRow(
                        title = if (total > 0L) {
                            stringResource(Res.string.music_pg_dl_storage_title, formatDownloadBytes(total))
                        } else {
                            stringResource(Res.string.music_pg_dl_storage_none)
                        },
                        subtitle = if (freeBytes > 0L) {
                            stringResource(Res.string.music_pg_dl_storage_free, formatDownloadBytes(freeBytes))
                        } else {
                            null
                        },
                        icon = Icons.Default.Storage
                    )
                    if (total > 0L && freeBytes > 0L) {
                        Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                            PgProgressBar(
                                fraction = total.toFloat() / (total + freeBytes).toFloat(),
                                description = usageDescription
                            )
                        }
                    }
                }
            }

            if (active.isNotEmpty() || completed.isNotEmpty() || failed.isNotEmpty()) {
                item(key = "downloads-actions") {
                    Row(
                        Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (active.isNotEmpty()) {
                            PgPill(
                                icon = if (downloads.paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                label = if (downloads.paused) {
                                    stringResource(Res.string.music_ui_resume_all)
                                } else {
                                    stringResource(Res.string.music_ui_pause_all)
                                },
                                main = true,
                                onClick = {
                                    if (downloads.paused) MusicDownloads.resumeAll()
                                    else MusicDownloads.pauseAll()
                                }
                            )
                        }
                        if (completed.isNotEmpty() || failed.isNotEmpty()) {
                            PgPill(
                                icon = Icons.Default.Delete,
                                label = stringResource(Res.string.music_ui_clear_finished),
                                onClick = { MusicDownloads.clearCompleted() }
                            )
                        }
                    }
                }
            }

            if (downloads.waitingForWifi) {
                item(key = "downloads-wifi") {
                    PgStateCard(
                        title = stringResource(Res.string.music_pg_dl_waiting_title),
                        body = stringResource(Res.string.music_ui_waiting_for_wi_fi_downloads_resume_on_an_unmetered_network),
                        tone = PgTone.Warn,
                        icon = Icons.Default.WifiOff,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)
                    )
                }
            }

            downloads.error?.let { message ->
                item(key = "downloads-error") {
                    PgStateCard(
                        title = stringResource(Res.string.person_something_wrong),
                        body = message,
                        tone = PgTone.Error,
                        icon = Icons.Default.Warning,
                        live = true,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)
                    )
                }
            }

            exportMessage?.let { message ->
                item(key = "downloads-export-message") {
                    PgStateCard(
                        title = stringResource(Res.string.music_ui_export),
                        body = message,
                        icon = Icons.Default.SaveAlt,
                        live = true,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)
                    ) {
                        PgPill(
                            label = stringResource(Res.string.music_pg_dl_dismiss),
                            onClick = { exportMessage = null }
                        )
                    }
                }
            }

            if (downloads.starting.isNotEmpty()) {
                item(key = "downloads-starting") {
                    PgLoadingCard(
                        title = if (downloads.starting.size == 1) {
                            stringResource(Res.string.music_pg_dl_preparing_one)
                        } else {
                            stringResource(Res.string.music_pg_dl_preparing_many, downloads.starting.size)
                        },
                        body = stringResource(Res.string.music_pg_dl_preparing_body),
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)
                    )
                }
            }

            if (downloads.items.isEmpty() && downloads.starting.isEmpty()) {
                item(key = "downloads-empty") {
                    PgStateCard(
                        title = stringResource(Res.string.downloads_empty_title),
                        body = stringResource(Res.string.music_ui_choose_download_on_an_album_playlist_or_track_to_keep_it_off),
                        icon = Icons.Default.Storage,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)
                    )
                }
            }

            if (active.isNotEmpty()) {
                item(key = "downloads-active-header") {
                    PgSectionLabel(
                        stringResource(Res.string.music_ui_downloading),
                        Modifier.padding(horizontal = 20.dp)
                    )
                }
                itemsIndexed(
                    items = active,
                    key = { _, item -> "active:${item.videoId}" }
                ) { index, item ->
                    DownloadRow(
                        item = item,
                        index = index,
                        count = active.size,
                        isCurrent = playback.song?.videoId == item.videoId,
                        focusModifier = if (item.videoId == firstId) Modifier.focusRequester(firstRowFocus) else Modifier,
                        onPrimary = { MusicDownloads.cancel(item.videoId) }
                    )
                }
            }

            if (failed.isNotEmpty()) {
                item(key = "downloads-failed-header") {
                    PgSectionLabel(
                        stringResource(Res.string.music_ui_needs_attention),
                        Modifier.padding(horizontal = 20.dp)
                    )
                }
                itemsIndexed(
                    items = failed,
                    key = { _, item -> "failed:${item.videoId}" }
                ) { index, item ->
                    DownloadRow(
                        item = item,
                        index = index,
                        count = failed.size,
                        isCurrent = false,
                        focusModifier = if (item.videoId == firstId) Modifier.focusRequester(firstRowFocus) else Modifier,
                        onPrimary = { MusicDownloads.retry(item) },
                        onDelete = { MusicDownloads.remove(item.videoId) }
                    )
                }
            }

            if (completed.isNotEmpty()) {
                item(key = "downloads-complete-header") {
                    PgSectionLabel(
                        stringResource(Res.string.music_ui_on_this_device),
                        Modifier.padding(horizontal = 20.dp)
                    )
                }
                itemsIndexed(
                    items = completed,
                    key = { _, item -> "complete:${item.videoId}" }
                ) { index, item ->
                    DownloadRow(
                        item = item,
                        index = index,
                        count = completed.size,
                        isCurrent = playback.song?.videoId == item.videoId,
                        focusModifier = if (item.videoId == firstId) Modifier.focusRequester(firstRowFocus) else Modifier,
                        onPrimary = {
                            onPlay(completed.map { it.song }, index.coerceAtLeast(0))
                        },
                        onDelete = { MusicDownloads.remove(item.videoId) },
                        onExport = if (item.videoId in exporting) {
                            null
                        } else {
                            { format ->
                                val start: () -> Unit = {
                                    exporting = exporting + item.videoId
                                    exportProgress = 0f
                                    exportPhase = null
                                    exportIndeterminate = true
                                    exportMessage = null
                                    MusicExporter.exportInBackground(
                                        context = context,
                                        song = item.song,
                                        format = format,
                                        onUpdate = { update ->
                                            exportPhase = update.phase
                                            exportIndeterminate = update.fraction == null
                                            update.fraction?.let { exportProgress = it }
                                        },
                                    ) { result ->
                                        exporting = exporting - item.videoId
                                        scope.launch {
                                            exportMessage = when (result) {
                                                MusicExportResult.Exported -> getString(
                                                    Res.string.music_pg_dl_exported_to,
                                                    item.song.title,
                                                    "${MusicExporter.ExportAttempt.lastSavedLocation}"
                                                )
                                                MusicExportResult.NotExportable -> getString(
                                                    Res.string.music_pg_dl_not_exportable,
                                                    item.song.title,
                                                    MusicExporter.ExportAttempt.lastReason
                                                        ?: getString(Res.string.music_pg_dl_not_exportable_reason)
                                                )
                                                MusicExportResult.Failed -> getString(
                                                    Res.string.music_pg_dl_export_failed,
                                                    item.song.title,
                                                    MusicExporter.ExportAttempt.lastReason.orEmpty()
                                                )
                                            }
                                        }
                                    }
                                }
                                // No download starts until a folder is picked: the picker opens first, then the download starts.
                                if (MusicSettings.exportTreeUri.value == null) {
                                    pendingFolderStart = start
                                } else {
                                    start()
                                }
                            }
                        },
                        exporting = item.videoId in exporting,
                        exportProgress = exportProgress,
                        exportPhase = exportPhase,
                        exportIndeterminate = exportIndeterminate,
                        savedAs = exportedTracks
                            .filter { it.startsWith("${item.videoId}|") }
                            .map { it.substringAfter('|') },
                    )
                }
            }
        }
    }
}

/**
 * One download as a row in a rounded group: the cover, the song and what is happening to it. A
 * download that is arriving has a progress ring that doubles as its Cancel button; a finished one
 * has Export and Remove; a failed one has Try again and Remove.
 */
@Composable
private fun DownloadRow(
    item: MusicDownloadItem,
    index: Int,
    count: Int,
    isCurrent: Boolean,
    focusModifier: Modifier,
    onPrimary: () -> Unit,
    onDelete: (() -> Unit)? = null,
    onExport: ((MusicExportFormat) -> Unit)? = null,
    exporting: Boolean = false,
    exportProgress: Float = 0f,
    exportPhase: String? = null,
    exportIndeterminate: Boolean = false,
    savedAs: List<String> = emptyList(),
) {
    val savedLabel = if (savedAs.isEmpty()) {
        null
    } else {
        stringResource(
            Res.string.music_ui_saved_as,
            savedAs.joinToString(" · ") { it.uppercase(Locale.ROOT) },
        )
    }
    var formatMenuOpen by remember { mutableStateOf(false) }
    val title = item.song.title
    val percent = "${(item.progress * 100).toInt()}%"
    val status = when (item.status) {
        MusicDownloadStatus.QUEUED -> stringResource(Res.string.music_pg_dl_status_waiting)
        MusicDownloadStatus.DOWNLOADING ->
            if (item.totalBytes > 0) {
                stringResource(Res.string.music_pg_dl_status_downloading_of, percent, formatDownloadBytes(item.totalBytes))
            } else {
                stringResource(Res.string.music_pg_dl_status_downloading, percent)
            }
        MusicDownloadStatus.PAUSED -> stringResource(Res.string.music_pg_dl_status_paused, percent)
        MusicDownloadStatus.COMPLETE -> formatDownloadBytes(item.totalBytes.coerceAtLeast(item.bytes))
        MusicDownloadStatus.FAILED -> stringResource(Res.string.music_pg_dl_status_failed)
    }
    val subtitle = listOf(item.song.artist.withoutMusicServiceBrand(), status)
        .filter { it.isNotBlank() }
        .joinToString(" · ")
    val arriving = item.status == MusicDownloadStatus.DOWNLOADING ||
        item.status == MusicDownloadStatus.QUEUED ||
        item.status == MusicDownloadStatus.PAUSED

    PgRow(
        title = title,
        subtitle = subtitle,
        subtitleColor = if (item.status == MusicDownloadStatus.FAILED) MusicPalette.error else Color.White.copy(alpha = 0.55f),
        titleColor = if (isCurrent) MusicPalette.accent else MusicPalette.text,
        subtitleLines = 1,
        leading = {
            MusicArtwork(
                url = item.song.thumbnailUrl,
                modifier = Modifier.size(46.dp),
                cornerRadius = 12.dp,
                iconSize = 20.dp
            )
        },
        divider = index > 0,
        dividerStart = 76.dp,
        shape = pgGroupShape(index, count),
        background = if (isCurrent) MusicPalette.accentSoft else MusicPalette.surface,
        onClick = onPrimary,
        modifier = focusModifier.padding(horizontal = 20.dp),
        extra = {
            if (savedLabel != null) {
                Text(
                    text = savedLabel,
                    color = MusicPalette.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (exporting) {
                Spacer(Modifier.height(8.dp))
                PgProgressBar(
                    fraction = if (exportIndeterminate) null else exportProgress,
                    description = exportPhase ?: stringResource(Res.string.music_ui_exporting)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = buildString {
                        append(exportPhase ?: stringResource(Res.string.music_ui_exporting))
                        if (!exportIndeterminate) append(" ${(exportProgress * 100).toInt()}%")
                    },
                    color = MusicPalette.accent,
                    fontSize = 12.sp,
                    maxLines = 1
                )
            }
        },
        trailing = {
            if (arriving) {
                DownloadRing(
                    progress = item.progress,
                    status = item.status,
                    label = stringResource(Res.string.music_pg_dl_cancel_download, title),
                    onClick = onPrimary
                )
            }
            if (item.status == MusicDownloadStatus.FAILED) {
                PgCircleButton(
                    icon = Icons.Default.Refresh,
                    label = stringResource(Res.string.music_pg_dl_retry_download, title),
                    onClick = onPrimary,
                    fill = Color.Transparent,
                    tint = MusicPalette.textSecondary,
                    iconSize = 20.dp
                )
            }
            if (onExport != null || exporting) {
                PgCircleButton(
                    icon = if (exporting) Icons.Default.Refresh else Icons.Default.SaveAlt,
                    label = if (exporting) {
                        stringResource(Res.string.music_ui_exporting)
                    } else {
                        stringResource(Res.string.music_pg_dl_export_named, title)
                    },
                    onClick = { if (!exporting) formatMenuOpen = true },
                    enabled = !exporting,
                    fill = Color.Transparent,
                    tint = MusicPalette.textSecondary,
                    iconSize = 20.dp
                )
            }
            if (onDelete != null) {
                PgCircleButton(
                    icon = Icons.Default.Delete,
                    label = stringResource(Res.string.music_pg_dl_remove_named, title),
                    onClick = onDelete,
                    fill = Color.Transparent,
                    tint = MusicPalette.textSecondary,
                    iconSize = 20.dp
                )
            }
        }
    )

    if (formatMenuOpen && onExport != null) {
        val defaultFormat by MusicSettings.exportFormat.collectAsState()
        ExportFormatSheet(
            songTitle = item.song.title,
            defaultExtension = defaultFormat,
            onPick = { format, remember ->
                formatMenuOpen = false
                if (remember) MusicSettings.setExportFormat(format.extension)
                onExport(format)
            },
            onDismiss = { formatMenuOpen = false },
        )
    }
}

/**
 * A progress ring with a Close mark in the middle, 44 dp to touch. It fills as the download
 * does; waiting shows a short arc that turns (still when animation is off) and paused dims it.
 */
@Composable
private fun DownloadRing(
    progress: Float,
    status: MusicDownloadStatus,
    label: String,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val scale = LocalMotionScale.current
    val waiting = status == MusicDownloadStatus.QUEUED
    val shown by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = motionTween<Float>(240),
        label = "downloadRing"
    )
    val spin = if (waiting && scale > 0f) {
        val transition = rememberInfiniteTransition(label = "downloadRingSpin")
        val angle by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(motionDuration(1100, scale), easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "downloadRingAngle"
        )
        angle
    } else {
        0f
    }
    val ringColor = if (status == MusicDownloadStatus.PAUSED) {
        MusicPalette.accent.copy(alpha = 0.5f)
    } else {
        MusicPalette.accent
    }
    Box(
        Modifier
            .size(44.dp)
            .musicPressScale(interaction, 0.95f)
            .clip(CircleShape)
            .pgFocusRing(CircleShape)
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(34.dp)) {
            val stroke = 3.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(
                color = Color.White.copy(alpha = 0.18f),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke)
            )
            drawArc(
                color = ringColor,
                startAngle = -90f + spin,
                sweepAngle = if (waiting) 90f else 360f * shown,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
        }
        Icon(
            Icons.Default.Close,
            contentDescription = null,
            tint = MusicPalette.text,
            modifier = Modifier.size(16.dp)
        )
    }
}

internal fun formatDownloadBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val units = arrayOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1000 && index < units.lastIndex) {
        value /= 1000.0
        index++
    }
    return if (index <= 1) {
        String.format(Locale.US, "%.0f %s", value, units[index])
    } else {
        String.format(Locale.US, "%.1f %s", value, units[index])
    }
}
