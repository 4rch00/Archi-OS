package com.nuvio.app.features.iptv

import com.nuvio.app.core.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.nio.file.Path
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val RecordingLiveRed = Color(0xFFFF5A6E)
private val RecordingFailedRed = Color(0xFFFF8A9B)
private val RecordingWarnAmber = Color(0xFFFFB020)

/**
 * Recordings page: everything about recording on one screen. What is recording now, what is
 * scheduled, what is on this computer (grouped by programme), and what the TV and phone saved on the
 * SMB share.
 */
@Composable
internal fun IptvRecordingsPane(
    recordings: List<Path>,
    shared: List<SharedRecording>,
    smbConfigured: Boolean,
    smbLabel: String?,
    scanning: Boolean,
    scanError: String?,
    busy: IptvRecordingExport.Progress?,
    busyTitle: String?,
    scheduled: List<IptvCalendarPlan>,
    recordingTitle: String?,
    recordingChannel: String,
    recordingStartedMs: Long,
    nowMs: Long,
    onPlay: (Path) -> Unit,
    onDelete: (Path) -> Unit,
    onRefresh: () -> Unit,
    onOpenFolder: () -> Unit,
    onChangeFolder: () -> Unit,
    onExportLocal: (Path) -> Unit,
    onPlayShared: (SharedRecording) -> Unit,
    onCombineShared: (SharedRecording, Boolean) -> Unit,
    onExportShared: (SharedRecording, Boolean) -> Unit,
    onDeleteShared: (SharedRecording) -> Unit,
    onRecordingSettings: () -> Unit,
    onStopRecording: () -> Unit,
    onCancelScheduled: (String) -> Unit,
) {
    var action by remember { mutableStateOf<Pair<SharedRecording, String>?>(null) }
    var deleteShared by remember { mutableStateOf<SharedRecording?>(null) }
    var deleteLocal by remember { mutableStateOf<Path?>(null) }
    var query by remember { mutableStateOf("") }
    var openSeries by remember { mutableStateOf(setOf<String>()) }
    var openSchedule by remember { mutableStateOf(setOf<String>()) }

    val metaByPath = remember(recordings) { recordings.associateWith { IptvRecordingMetaStore.read(it) } }
    val needle = query.trim()
    val searching = needle.isNotEmpty()

    fun titleOf(path: Path): String =
        metaByPath[path]?.title?.takeIf { it.isNotBlank() } ?: path.fileName.toString().substringBeforeLast('.')

    fun matches(text: String): Boolean = !searching || text.contains(needle, ignoreCase = true)

    val upcoming = scheduled.filter { it.stopMs > nowMs }.sortedBy { it.startMs }
    val shownUpcoming = upcoming.filter { matches(it.title) || matches(it.channelName) }
    // Airings of the same programme on the same channel (a series) share a group.
    val scheduleGroups = shownUpcoming.groupBy { "${it.channelKey}|${it.title.trim().lowercase(Locale.ROOT)}" }
    val overlaps = overlappingPlans(upcoming)
    val shownLocal = recordings.filter { matches(titleOf(it)) || matches(metaByPath[it]?.channelName.orEmpty()) }
    val seriesGroups = shownLocal.groupBy { titleOf(it) }
    val hasAnything = recordingTitle != null || upcoming.isNotEmpty() || recordings.isNotEmpty() || shared.isNotEmpty()

    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("Recordings"), fontSize = 22.sp, fontWeight = FontWeight.Bold, fontFamily = com.nuvio.app.core.ui.headingFont, letterSpacing = (-0.4).sp)
                Text(
                    buildString {
                        append("${recordings.size} on this computer")
                        append(" · ${upcoming.size} scheduled")
                        if (smbConfigured) append(" · ${shared.size} on the share")
                        append(" · ${IptvRecordingStore.folder()}")
                    },
                    fontSize = 11.5.sp,
                    color = IptvDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onRefresh) {
                Icon(Icons.Filled.Refresh, contentDescription = null, tint = IptvMuted, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (scanning) "Scanning..." else "Refresh", fontSize = 12.sp, color = IptvMuted)
            }
            TextButton(onClick = onRecordingSettings) {
                Icon(Icons.Filled.Folder, contentDescription = null, tint = IptvMuted, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(tr("Share & export"), fontSize = 12.sp, color = IptvMuted)
            }
            TextButton(onClick = onChangeFolder) { Text(tr("Change folder"), fontSize = 12.sp, color = IptvMuted) }
            TextButton(onClick = onOpenFolder) { Text(tr("Open folder"), fontSize = 12.sp, color = IptvMuted) }
        }
        Spacer(Modifier.height(14.dp))

        busy?.let { progress ->
            Column(
                Modifier.fillMaxWidth().padding(bottom = 12.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(IptvPanel)
                    .border(1.dp, IptvBorderSoft, RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    "${progress.stage} ${busyTitle.orEmpty()}".trim(),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                LinearProgressIndicator(
                    progress = {
                        if (progress.totalBytes > 0) {
                            (progress.doneBytes.toFloat() / progress.totalBytes).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "${progress.doneBytes / 1024 / 1024} MB of ${progress.totalBytes / 1024 / 1024} MB",
                    fontSize = 10.5.sp,
                    color = IptvDim,
                )
            }
        }

        scanError?.let {
            Text(it, fontSize = 11.5.sp, color = RecordingFailedRed, modifier = Modifier.padding(bottom = 8.dp))
        }

        SearchBox(
            value = query,
            placeholder = tr("Search recordings and schedule"),
            onValueChange = { query = it },
        )
        Spacer(Modifier.height(12.dp))

        if (!hasAnything) {
            Column(
                Modifier.fillMaxWidth().height(240.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(IptvPanel)
                    .border(1.dp, IptvBorderSoft, RoundedCornerShape(14.dp)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Filled.VideoLibrary, contentDescription = null, tint = IptvDim, modifier = Modifier.size(34.dp))
                Spacer(Modifier.height(10.dp))
                Text(tr("No recordings yet."), fontSize = 12.5.sp, color = IptvMuted)
                Spacer(Modifier.height(4.dp))
                Text(
                    tr("Use Record while watching a channel, schedule one from the Calendar, or connect the TV's SMB share in Share & export."),
                    fontSize = 11.sp,
                    color = IptvDim,
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                // Recording now: the one active recording, with its elapsed time and a stop button.
                recordingTitle?.let { title ->
                    item(key = "now-header") { SectionHeader("Recording now") }
                    item(key = "now") {
                        RecordingRowCard(
                            title = title,
                            subtitle = listOf(
                                recordingChannel.ifBlank { null },
                                "started ${formatClock(recordingStartedMs)}",
                                "running ${formatElapsed(nowMs - recordingStartedMs)}",
                            ).filterNotNull().joinToString(" · "),
                            badge = "Recording",
                            badgeColor = RecordingLiveRed,
                        ) {
                            TextButton(onClick = onStopRecording) {
                                Text(tr("Stop"), fontSize = 12.sp, color = IptvMuted)
                            }
                        }
                    }
                }

                // Scheduled: every upcoming plan, grouped by programme, with timing and cancel.
                item(key = "sched-header") { SectionHeader("Scheduled - ${shownUpcoming.size}") }
                if (shownUpcoming.isEmpty()) {
                    item(key = "sched-empty") {
                        Text(
                            if (searching) tr("No scheduled recordings match your search.")
                            else tr("Nothing is scheduled. Use Record once or Record series in the Live TV guide."),
                            fontSize = 11.5.sp,
                            color = IptvDim,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                        )
                    }
                } else {
                    item(key = "sched-note") {
                        Text(
                            tr("Scheduled recordings only start while 4R0S is open."),
                            fontSize = 11.sp,
                            color = IptvDim,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                    if (overlaps.isNotEmpty()) {
                        item(key = "sched-overlap") { OverlapWarning(overlaps) }
                    }
                    scheduleGroups.forEach { (groupKey, plans) ->
                        if (plans.size == 1) {
                            val plan = plans.first()
                            item(key = "sched:${plan.id}") {
                                ScheduledRowCard(plan, nowMs, onCancel = { onCancelScheduled(plan.id) })
                            }
                        } else {
                            val first = plans.first()
                            val open = groupKey in openSchedule
                            item(key = "sched-series:$groupKey") {
                                RecordingRowCard(
                                    title = first.title,
                                    subtitle = tr("{0} airings · {1} · next {2}", plans.size, first.channelName, formatWhen(first.startMs)),
                                    badge = "Series",
                                    badgeColor = IptvAccent,
                                ) {
                                    TextButton(onClick = {
                                        openSchedule = if (open) openSchedule - groupKey else openSchedule + groupKey
                                    }) {
                                        Icon(
                                            if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                            contentDescription = if (open) "Collapse" else "Expand",
                                            tint = IptvMuted,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    TextButton(onClick = { plans.forEach { onCancelScheduled(it.id) } }) {
                                        Text(tr("Cancel all"), fontSize = 12.sp, color = IptvMuted)
                                    }
                                }
                            }
                            if (open) {
                                plans.forEach { plan ->
                                    item(key = "sched:${plan.id}") {
                                        ScheduledRowCard(
                                            plan,
                                            nowMs,
                                            indent = true,
                                            onCancel = { onCancelScheduled(plan.id) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // On this computer, grouped by programme. A programme with one recording is a row;
                // a series (more than one) is a header that expands to its episodes.
                if (seriesGroups.isNotEmpty()) {
                    item(key = "local-header") { SectionHeader("On this computer - ${shownLocal.size}") }
                    seriesGroups.forEach { (title, paths) ->
                        if (paths.size == 1) {
                            val path = paths.first()
                            item(key = "local:$path") {
                                LocalRecordingRow(
                                    path = path,
                                    meta = metaByPath[path],
                                    title = title,
                                    onPlay = { onPlay(path) },
                                    onExport = { onExportLocal(path) },
                                    onDelete = { deleteLocal = path },
                                )
                            }
                        } else {
                            val open = title in openSeries
                            item(key = "series:$title") {
                                RecordingRowCard(
                                    title = title,
                                    subtitle = "${paths.size} recordings",
                                    badge = null,
                                    badgeColor = IptvDim,
                                ) {
                                    TextButton(onClick = {
                                        openSeries = if (open) openSeries - title else openSeries + title
                                    }) {
                                        Icon(
                                            if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                            contentDescription = if (open) "Collapse" else "Expand",
                                            tint = IptvMuted,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                            if (open) {
                                paths.forEach { path ->
                                    item(key = "local:$path") {
                                        LocalRecordingRow(
                                            path = path,
                                            meta = metaByPath[path],
                                            title = title,
                                            indent = true,
                                            onPlay = { onPlay(path) },
                                            onExport = { onExportLocal(path) },
                                            onDelete = { deleteLocal = path },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // On the SMB share: recordings the TV and phone saved there.
                if (smbConfigured) {
                    item(key = "share-header") {
                        SectionHeader(
                            if (shared.isEmpty()) tr("On the SMB share - scanning {0}", smbLabel)
                            else "On the SMB share - ${shared.size} recording${if (shared.size == 1) "" else "s"}",
                        )
                    }
                    if (shared.isEmpty()) {
                        item(key = "share-empty") {
                            Text(
                                if (scanning) tr("Reading the share...") else tr("No other recordings on the share yet."),
                                fontSize = 11.5.sp,
                                color = IptvDim,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                            )
                        }
                    }
                    items(shared, key = { "shared:${it.id}" }) { rec ->
                        RecordingRowCard(
                            title = (if (rec.isRecording) "● " else "") + rec.title,
                            subtitle = buildString {
                                if (rec.channelName.isNotBlank()) append(rec.channelName).append(" · ")
                                append(rec.durationSec.toLong().let(::formatVodDuration))
                                append(" · ").append(rec.sizeBytes / 1024 / 1024).append(" MB")
                                if (rec.isRecording) append(" · recording now")
                            },
                            badge = null,
                            badgeColor = IptvDim,
                        ) {
                            TextButton(onClick = { onPlayShared(rec) }) { Text(tr("Play"), fontSize = 12.sp) }
                            if (!rec.isRecording) {
                                TextButton(onClick = { action = rec to "combine" }) { Text(tr("Combine"), fontSize = 12.sp) }
                                TextButton(onClick = { action = rec to "export" }) { Text(tr("Export MP4"), fontSize = 12.sp) }
                                TextButton(onClick = { deleteShared = rec }) { Text(tr("Delete"), fontSize = 12.sp, color = IptvMuted) }
                            }
                        }
                    }
                }
            }
        }
    }

    deleteLocal?.let { path ->
        AlertDialog(
            onDismissRequest = { deleteLocal = null },
            title = { Text(tr("Delete this recording?")) },
            text = { Text(tr("\"{0}\" will be deleted from this computer. This can't be undone.", titleOf(path))) },
            confirmButton = {
                TextButton(onClick = {
                    deleteLocal = null
                    onDelete(path)
                }) { Text(tr("Delete")) }
            },
            dismissButton = { TextButton(onClick = { deleteLocal = null }) { Text(tr("Cancel")) } },
        )
    }

    action?.let { (rec, kind) ->
        AlertDialog(
            onDismissRequest = { action = null },
            title = { Text(if (kind == "combine") tr("Combine recording") else tr("Export recording")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(rec.title, fontSize = 12.5.sp)
                    Text(
                        if (kind == "combine") tr("One MPEG-TS file, joined without re-encoding.")
                        else tr("Remux to MP4 with ffmpeg. No re-encoding, so the same quality."),
                        fontSize = 11.5.sp,
                        color = IptvDim,
                    )
                    TextButton(onClick = {
                        action = null
                        if (kind == "combine") onCombineShared(rec, true) else onExportShared(rec, true)
                    }) { Text(tr("Save to SMB share (Exports)")) }
                    TextButton(onClick = {
                        action = null
                        if (kind == "combine") onCombineShared(rec, false) else onExportShared(rec, false)
                    }) { Text(tr("Save on this computer")) }
                }
            },
            confirmButton = { TextButton(onClick = { action = null }) { Text(tr("Cancel")) } },
        )
    }

    deleteShared?.let { rec ->
        AlertDialog(
            onDismissRequest = { deleteShared = null },
            title = { Text(tr("Delete this recording?")) },
            text = { Text(tr("\"{0}\" will be removed from the share, for every device.", rec.title)) },
            confirmButton = {
                TextButton(onClick = {
                    deleteShared = null
                    onDeleteShared(rec)
                }) { Text(tr("Delete")) }
            },
            dismissButton = { TextButton(onClick = { deleteShared = null }) { Text(tr("Cancel")) } },
        )
    }
}

/** One scheduled airing: when it runs, how long, how far off it is, and a cancel button. */
@Composable
private fun ScheduledRowCard(
    plan: IptvCalendarPlan,
    nowMs: Long,
    indent: Boolean = false,
    onCancel: () -> Unit,
) {
    val onAir = nowMs in plan.startMs until plan.stopMs
    RecordingRowCard(
        title = plan.title,
        subtitle = listOf(
            plan.channelName.ifBlank { null },
            "${formatWhen(plan.startMs)} to ${formatClock(plan.stopMs)}",
            formatVodDuration(((plan.stopMs - plan.startMs) / 1000).coerceAtLeast(0L)),
            if (onAir) tr("on air now") else formatUntil(plan.startMs, nowMs),
        ).filterNotNull().joinToString(" · "),
        badge = if (onAir) tr("On air") else "Scheduled",
        badgeColor = if (onAir) RecordingLiveRed else IptvAccent,
        indent = indent,
    ) {
        TextButton(onClick = onCancel) { Text(tr("Cancel"), fontSize = 12.sp, color = IptvMuted) }
    }
}

/** A local recording: its title, channel, time, length and size, with its outcome as a badge. */
@Composable
private fun LocalRecordingRow(
    path: Path,
    meta: IptvRecordingMeta?,
    title: String,
    indent: Boolean = false,
    onPlay: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    val startedMs = meta?.startedAtMs?.takeIf { it > 0L }
        ?: runCatching { path.toFile().lastModified() }.getOrDefault(0L)
    val endedMs = meta?.endedAtMs ?: 0L
    val durationSec = if (startedMs > 0L && endedMs > startedMs) (endedMs - startedMs) / 1000 else 0L
    val sizeMb = runCatching { path.toFile().length() / 1024 / 1024 }.getOrDefault(0L)
    // A recording still marked "recording" with no live recorder behind it was cut off by a crash or
    // a closed app, so it is shown as interrupted rather than as something still running.
    val badge = when (meta?.status) {
        IptvRecordingMeta.FAILED -> "Failed"
        IptvRecordingMeta.RECORDING -> "Interrupted"
        else -> null
    }
    val subtitle = listOfNotNull(
        meta?.channelName?.takeIf { it.isNotBlank() },
        startedMs.takeIf { it > 0L }?.let(::formatWhen),
        durationSec.takeIf { it > 0L }?.let(::formatVodDuration),
        "$sizeMb MB",
    ).joinToString(" · ")
    RecordingRowCard(
        title = title,
        subtitle = subtitle,
        badge = badge,
        badgeColor = if (meta?.status == IptvRecordingMeta.FAILED) RecordingFailedRed else RecordingWarnAmber,
        indent = indent,
    ) {
        TextButton(onClick = onPlay) { Text(tr("Play"), fontSize = 12.sp) }
        TextButton(onClick = onExport) { Text(tr("Export MP4"), fontSize = 12.sp) }
        TextButton(onClick = { revealInFolder(path) }) { Text(tr("Show file"), fontSize = 12.sp) }
        TextButton(onClick = onDelete) { Text(tr("Delete"), fontSize = 12.sp, color = IptvMuted) }
    }
}

/** Opens the folder with [path] selected on Windows; elsewhere opens the folder itself. */
private fun revealInFolder(path: Path) {
    runCatching {
        val file = path.toAbsolutePath().toFile()
        if (System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT).contains("win")) {
            ProcessBuilder("explorer.exe", "/select,${file.absolutePath}").start()
        } else {
            java.awt.Desktop.getDesktop().open(file.parentFile)
        }
    }
}

/** The shared card used by every row on the Recordings page. */
@Composable
private fun RecordingRowCard(
    title: String,
    subtitle: String,
    badge: String?,
    badgeColor: Color,
    indent: Boolean = false,
    actions: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .padding(start = if (indent) 22.dp else 0.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(IptvPanel)
            .border(1.dp, IptvBorderSoft, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF241621)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = IptvAccent, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    title,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                badge?.let { StatusPill(it, badgeColor) }
            }
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    fontSize = 11.sp,
                    color = IptvDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) { actions() }
    }
}

@Composable
private fun StatusPill(text: String, color: Color) {
    Text(
        text,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun OverlapWarning(overlaps: List<Pair<IptvCalendarPlan, IptvCalendarPlan>>) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(RecordingWarnAmber.copy(alpha = 0.10f))
            .border(1.dp, RecordingWarnAmber.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = RecordingWarnAmber, modifier = Modifier.size(16.dp))
            Text(
                tr("These overlap, and only one can record at a time."),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        overlaps.forEach { (first, second) ->
            Text(
                "${first.title} and ${second.title}",
                fontSize = 11.sp,
                color = IptvDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Pairs of scheduled plans whose airtimes overlap. [plans] must be sorted by start time. */
internal fun overlappingPlans(plans: List<IptvCalendarPlan>): List<Pair<IptvCalendarPlan, IptvCalendarPlan>> =
    buildList {
        for (i in plans.indices) {
            for (j in i + 1 until plans.size) {
                if (plans[j].startMs >= plans[i].stopMs) break
                add(plans[i] to plans[j])
            }
        }
    }

private fun formatWhen(ms: Long): String = SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault()).format(Date(ms))

private fun formatClock(ms: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

/** How far off an airing is, in words: "starts in 45 min", "starts in 2 h 10 min", or the date. */
private fun formatUntil(startMs: Long, nowMs: Long): String {
    val minutes = ((startMs - nowMs) / 60_000L).coerceAtLeast(0L)
    return when {
        minutes < 1 -> tr("starts now")
        minutes < 60 -> tr("starts in {0} min", minutes)
        minutes < 24 * 60 -> tr("starts in {0} h {1} min", minutes / 60, minutes % 60)
        else -> "starts ${formatWhen(startMs)}"
    }
}

private fun formatElapsed(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0L)
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    else "$minutes:${seconds.toString().padStart(2, '0')}"
}
