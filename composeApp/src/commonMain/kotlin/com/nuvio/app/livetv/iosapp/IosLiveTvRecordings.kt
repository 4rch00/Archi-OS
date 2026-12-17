package com.nuvio.app.livetv.iosapp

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.livetv.record.LiveTvRecorder
import com.nuvio.app.livetv.record.LiveTvRecording
import com.nuvio.app.livetv.record.RecordingResume
import com.nuvio.app.livetv.record.RecordingSchedule
import com.nuvio.app.livetv.record.RecordingStatus
import com.nuvio.app.livetv.record.RecordingStorage
import com.nuvio.app.livetv.record.SeriesRule
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * The iOS Recordings tab: storage and status, what is recording now, scheduled recordings,
 * series rules, and the saved recordings (play, combine, delete).
 *
 * State comes from the shared recorder/scheduler flows ([IosLiveTvSession.recorder] /
 * [IosLiveTvSession.scheduler]); every action is handed back to the screen, which calls the
 * session and shows the outcome in the banner. Recordings are played by the existing in-screen
 * On Demand player (with [IosVodPlayback.recordingId] so progress is kept per recording in
 * [RecordingResume] instead of On Demand's resume list).
 */

private val RECORDINGS_WEEKDAYS = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
private val RECORDINGS_MONTHS = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** "Tue 16 Dec · 20:05" (or "8:05 PM" without the 24-hour clock) in the device's time zone. */
internal fun formatRecordingDateTime(epochMs: Long, use24Hour: Boolean): String {
    val dt = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.currentSystemDefault())
    val day = RECORDINGS_WEEKDAYS[dt.dayOfWeek.ordinal.coerceIn(0, 6)]
    val month = RECORDINGS_MONTHS[dt.month.ordinal.coerceIn(0, 11)]
    return "$day ${dt.day} $month · ${formatGuideTime(epochMs, use24Hour)}"
}

/** "1h 5m" / "45 min" / "20s" for a recording's length in seconds. */
internal fun formatRecordingLength(durationSec: Double): String {
    val total = durationSec.toLong().coerceAtLeast(0L)
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    return when {
        hours > 0 -> "${hours}h ${minutes}m"
        minutes > 0 -> "$minutes min"
        total > 0 -> "${total}s"
        else -> "0 min"
    }
}

@Composable
internal fun IosLiveTvRecordingsTab(
    recordings: List<LiveTvRecording>,
    schedules: List<RecordingSchedule>,
    seriesRules: List<SeriesRule>,
    combineProgress: LiveTvRecorder.CombineProgress?,
    storageLabel: String,
    freeBytes: Long,
    use24Hour: Boolean,
    bottomPadding: Dp,
    onPlay: (LiveTvRecording) -> Unit,
    onStop: (LiveTvRecording) -> Unit,
    onDelete: (LiveTvRecording) -> Unit,
    onCombine: (LiveTvRecording) -> Unit,
    onCancelSchedule: (RecordingSchedule) -> Unit,
    onRemoveSeries: (SeriesRule) -> Unit,
    onSetKeepLast: (SeriesRule, Int) -> Unit,
    onRefresh: () -> Unit,
    resumeRevision: Int = 0,
    onOpenGuide: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var confirmDelete by remember { mutableStateOf<LiveTvRecording?>(null) }
    val active = remember(recordings) { recordings.filter { it.isRecording } }
    val saved = remember(recordings) { recordings.filter { !it.isRecording } }
    val usedBytes = remember(recordings) { recordings.sumOf { it.sizeBytes } }

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = bottomPadding + 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "recordings-summary") {
                val shape = RoundedCornerShape(14.dp)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(LiveTvIosColors.surface)
                        .border(1.dp, LiveTvIosColors.border, shape)
                        .padding(14.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Recordings",
                                color = LiveTvIosColors.text,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(2.dp))
                            val summary = if (recordings.isEmpty()) {
                                "Nothing recorded yet"
                            } else {
                                buildString {
                                    append("${active.size} recording now · ${saved.size} saved")
                                    if (usedBytes > 0L) {
                                        append(" · ${RecordingStorage.sizeLabel(usedBytes)} used")
                                    }
                                }
                            }
                            Text(
                                text = summary,
                                color = LiveTvIosColors.textSecondary,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                            )
                        }
                        LtvPillButton(
                            text = "Refresh",
                            onClick = onRefresh,
                            icon = Icons.Default.Refresh,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    val room = if (freeBytes > 0L) RecordingStorage.sizeLabel(freeBytes) else "Unknown"
                    Text(
                        text = "Saving to $storageLabel · Room left: $room",
                        color = LiveTvIosColors.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "On iOS a recording runs while the app is open; a scheduled show triggers a local notification when it starts.",
                        color = LiveTvIosColors.textMuted,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                }
            }

            if (combineProgress != null) {
                item(key = "recordings-combine") {
                    LtvRecordingsCombineCard(combineProgress)
                }
            }

            if (recordings.isEmpty() && schedules.isEmpty() && seriesRules.isEmpty()) {
                item(key = "recordings-empty") {
                    LtvInlineEmptyCard(
                        title = "No recordings yet",
                        message = "Start a recording with the Record button in the player, or tap the record icon next to a programme in the Guide to schedule it. Recordings are saved to this device.",
                        actionText = if (onOpenGuide != null) "Open Guide" else null,
                        actionIcon = Icons.Default.Tv,
                        onAction = onOpenGuide,
                    )
                }
            }

            if (active.isNotEmpty()) {
                item(key = "recordings-active-header") {
                    LtvRecordingsSectionTitle(title = "Recording now", count = active.size)
                }
                items(active, key = { rec -> "active:${rec.id}" }) { rec ->
                    LtvActiveRecordingCard(
                        rec = rec,
                        use24Hour = use24Hour,
                        onPlay = { onPlay(rec) },
                        onStop = { onStop(rec) },
                    )
                }
            }

            if (schedules.isNotEmpty()) {
                item(key = "recordings-schedules-header") {
                    LtvRecordingsSectionTitle(title = "Scheduled", count = schedules.size)
                }
                items(schedules, key = { schedule -> "schedule:${schedule.id}" }) { schedule ->
                    LtvScheduledRecordingCard(
                        schedule = schedule,
                        use24Hour = use24Hour,
                        onCancel = { onCancelSchedule(schedule) },
                    )
                }
            }

            if (seriesRules.isNotEmpty()) {
                item(key = "recordings-series-header") {
                    LtvRecordingsSectionTitle(title = "Series", count = seriesRules.size)
                }
                items(seriesRules, key = { rule -> "series:${rule.id}" }) { rule ->
                    LtvSeriesRuleCard(
                        rule = rule,
                        onRemove = { onRemoveSeries(rule) },
                        onSetKeepLast = { keep -> onSetKeepLast(rule, keep) },
                    )
                }
            }

            if (saved.isNotEmpty()) {
                item(key = "recordings-saved-header") {
                    LtvRecordingsSectionTitle(title = "Saved recordings", count = saved.size)
                }
                items(saved, key = { rec -> "saved:${rec.id}" }) { rec ->
                    LtvSavedRecordingCard(
                        rec = rec,
                        use24Hour = use24Hour,
                        resumeRevision = resumeRevision,
                        combining = combineProgress != null,
                        onPlay = { onPlay(rec) },
                        onCombine = { onCombine(rec) },
                        onDelete = { confirmDelete = rec },
                    )
                }
            }

            item(key = "recordings-note") {
                Text(
                    text = "Recordings are kept in the app's Documents/LiveTvRecordings folder and play on this device. " +
                        "Record every airing of a show with the series button next to the Guide's record icon. " +
                        "Network-folder (SMB) recording isn't available on iOS.",
                    color = LiveTvIosColors.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
        }

        confirmDelete?.let { rec ->
            LtvConfirmDialog(
                title = "Delete \"${rec.title.ifBlank { "this recording" }}\"?",
                message = "The recording's files are removed from this device. This can't be undone.",
                confirmText = "Delete",
                destructive = true,
                onConfirm = {
                    confirmDelete = null
                    onDelete(rec)
                },
                onDismiss = { confirmDelete = null },
            )
        }
    }
}

@Composable
private fun LtvRecordingsSectionTitle(
    title: String,
    count: Int? = null,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = title,
            color = LiveTvIosColors.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
        if (count != null) {
            Text(
                text = count.toString(),
                color = LiveTvIosColors.textMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun LtvRecordingsCombineCard(progress: LiveTvRecorder.CombineProgress) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.border, shape)
            .padding(14.dp),
    ) {
        Text(
            text = "Combining \"${progress.title}\"",
            color = LiveTvIosColors.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        val fraction = if (progress.totalBytes > 0L) {
            (progress.doneBytes.toFloat() / progress.totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = LiveTvIosColors.accent,
            trackColor = LiveTvIosColors.surfaceRaised,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Copying the pieces into one file… " +
                "${RecordingStorage.sizeLabel(progress.doneBytes)} of ${RecordingStorage.sizeLabel(progress.totalBytes)}",
            color = LiveTvIosColors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
    }
}

@Composable
private fun LtvActiveRecordingCard(
    rec: LiveTvRecording,
    use24Hour: Boolean,
    onPlay: () -> Unit,
    onStop: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.accent.copy(alpha = 0.45f), shape)
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = rec.title.ifBlank { rec.channelName.ifBlank { "Recording" } },
                    color = LiveTvIosColors.text,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = rec.channelName.ifBlank { "Live TV" },
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (rec.fromCatchup) LtvTag(text = "CATCH-UP")
                LtvTag(
                    text = "REC",
                    background = LiveTvIosColors.accent.copy(alpha = 0.2f),
                    foreground = LiveTvIosColors.accent,
                )
            }
        }
        Spacer(Modifier.height(5.dp))
        val detail = listOfNotNull(
            rec.stopAtMs.takeIf { it > 0L }?.let { "Until ${formatGuideTime(it, use24Hour)}" },
            "Recorded ${formatRecordingLength(rec.durationSec)}",
            RecordingStorage.sizeLabel(rec.sizeBytes),
        ).joinToString(" · ")
        Text(
            text = detail,
            color = LiveTvIosColors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
        val problem = rec.problem?.takeIf { it.isNotBlank() }
        if (problem != null) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = problem,
                color = LiveTvIosColors.error,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LtvPillButton(
                text = "Watch",
                onClick = onPlay,
                icon = Icons.Default.PlayArrow,
                accent = true,
            )
            Spacer(Modifier.weight(1f))
            LtvPillButton(
                text = "Stop",
                onClick = onStop,
                icon = Icons.Default.Stop,
            )
        }
    }
}

@Composable
private fun LtvSavedRecordingCard(
    rec: LiveTvRecording,
    use24Hour: Boolean,
    resumeRevision: Int,
    combining: Boolean,
    onPlay: () -> Unit,
    onCombine: () -> Unit,
    onDelete: () -> Unit,
) {
    val failed = rec.status == RecordingStatus.FAILED
    val contentId = remember(rec.id) { RecordingResume.contentIdFor(rec.id) }
    // Recomputed when the screen bumps resumeRevision after the player closes (RecordingResume
    // is not an observable state).
    val resumePosMs = remember(rec.id, resumeRevision, rec.status) {
        if (failed) 0L else RecordingResume.load(contentId)?.first ?: 0L
    }
    val watched = remember(rec.id, resumeRevision, rec.status) {
        RecordingResume.isWatched(rec.id)
    }
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.border, shape)
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = rec.title.ifBlank { rec.channelName.ifBlank { "Recording" } },
                    color = LiveTvIosColors.text,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = rec.channelName.ifBlank { "Live TV" },
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            LtvTag(
                text = if (failed) "FAILED" else "DONE",
                background = if (failed) LiveTvIosColors.error.copy(alpha = 0.18f) else LiveTvIosColors.surfaceRaised,
                foreground = if (failed) LiveTvIosColors.error else LiveTvIosColors.textSecondary,
            )
        }
        Spacer(Modifier.height(5.dp))
        val detail = buildString {
            append(formatRecordingDateTime(rec.startedAtMs, use24Hour))
            append(" · ").append(formatRecordingLength(rec.durationSec))
            if (rec.sizeBytes > 0L) append(" · ").append(RecordingStorage.sizeLabel(rec.sizeBytes))
        }
        Text(
            text = detail,
            color = LiveTvIosColors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
        if (watched || rec.fromCatchup || rec.seriesId != null) {
            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (watched) LtvTag(text = "WATCHED")
                if (rec.fromCatchup) LtvTag(text = "CATCH-UP")
                if (rec.seriesId != null) LtvTag(text = "SERIES")
            }
        }
        if (!failed && resumePosMs >= 5_000L) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Continue from ${formatRecordingLength(resumePosMs / 1000.0)}",
                color = LiveTvIosColors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
        val problem = rec.problem?.takeIf { it.isNotBlank() }
        if (problem != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = problem,
                color = if (failed) LiveTvIosColors.error else LiveTvIosColors.textMuted,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!failed) {
                LtvPillButton(
                    text = "Play",
                    onClick = onPlay,
                    icon = Icons.Default.PlayArrow,
                    accent = true,
                )
            }
            Spacer(Modifier.weight(1f))
            if (!failed) {
                LtvPillButton(
                    text = "Combine",
                    onClick = onCombine,
                    enabled = !combining,
                )
            }
            LtvPillButton(
                text = "Delete",
                onClick = onDelete,
            )
        }
    }
}

@Composable
private fun LtvScheduledRecordingCard(
    schedule: RecordingSchedule,
    use24Hour: Boolean,
    onCancel: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.border, shape)
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = schedule.title.ifBlank { "Scheduled recording" },
                    color = LiveTvIosColors.text,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = schedule.channel.name.ifBlank { "Channel" },
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (schedule.seriesId != null) LtvTag(text = "SERIES")
                if (schedule.useCatchup) LtvTag(text = "CATCH-UP")
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = "${formatRecordingDateTime(schedule.startMs, use24Hour)} – ${formatGuideTime(schedule.stopMs, use24Hour)}",
            color = LiveTvIosColors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
        val status = when {
            schedule.nextTryMs > 0L ->
                "Retrying from catch-up after ${formatGuideTime(schedule.nextTryMs, use24Hour)}"
            schedule.useCatchup -> "Saved from catch-up after it ends"
            else -> "Records live from ${formatGuideTime(schedule.startMs - schedule.pre, use24Hour)}"
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = status,
            color = LiveTvIosColors.textMuted,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LtvPillButton(text = "Cancel", onClick = onCancel)
        }
    }
}

@Composable
private fun LtvSeriesRuleCard(
    rule: SeriesRule,
    onRemove: () -> Unit,
    onSetKeepLast: (Int) -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.border, shape)
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Text(
            text = rule.title.ifBlank { "Series" },
            color = LiveTvIosColors.text,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "Every airing on ${rule.channel.name.ifBlank { "this channel" }}",
            color = LiveTvIosColors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (rule.keepLast > 0) {
                "Keeping the newest ${rule.keepLast} episode${if (rule.keepLast == 1) "" else "s"}"
            } else {
                "Keeping every recorded episode"
            },
            color = LiveTvIosColors.textMuted,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            LtvSmallIconButton(
                icon = Icons.Default.Remove,
                contentDescription = "Keep fewer episodes",
                enabled = rule.keepLast > 0,
                onClick = { onSetKeepLast(rule.keepLast - 1) },
            )
            Text(
                text = if (rule.keepLast > 0) rule.keepLast.toString() else "All",
                color = LiveTvIosColors.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(30.dp),
            )
            LtvSmallIconButton(
                icon = Icons.Default.Add,
                contentDescription = "Keep more episodes",
                enabled = rule.keepLast < 30,
                onClick = { onSetKeepLast((rule.keepLast + 1).coerceAtMost(30)) },
            )
            Spacer(Modifier.weight(1f))
            LtvPillButton(text = "Remove", onClick = onRemove)
        }
    }
}
