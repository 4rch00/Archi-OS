package com.nuvio.app.music

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Warm tint behind a state card that needs the user to act on something outside the app. */
internal val MusicStateWarnColor = Color(0xFF23190F)

/** Red tint behind a state card for a failure the user can fix, such as a blocked microphone. */
internal val MusicStateErrorColor = Color(0xFF241315)

/**
 * Bottom sheet that listens for a song nearby and reports the match.
 * [onResult] gets the title and artist so the caller can start a search; the caller decides
 * when to close the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MusicRecognitionSheet(
    onResult: (title: String, artist: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var phase by remember {
        mutableStateOf(
            if (MusicRecognitionService.hasRecordPermission(context)) {
                MusicRecognitionPhase.Listening
            } else {
                MusicRecognitionPhase.AskPermission
            }
        )
    }
    // Bumping this key starts a new listen. The first composition is covered by the initial phase.
    var attempt by remember { mutableIntStateOf(0) }

    fun startListening() {
        phase = MusicRecognitionPhase.Listening
        attempt++
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startListening()
        } else {
            phase = MusicRecognitionPhase.Done(MusicRecognitionOutcome.MicDenied)
        }
    }

    fun retry() {
        if (MusicRecognitionService.hasRecordPermission(context)) {
            startListening()
        } else {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(attempt) {
        if (phase == MusicRecognitionPhase.Listening) {
            phase = MusicRecognitionPhase.Done(MusicRecognitionService.recognize(context))
        }
    }

    NuvioModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MusicPalette.surface,
        contentColor = MusicPalette.text,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(Res.string.music_recognition_title),
                style = TextStyle(
                    color = MusicPalette.text,
                    fontFamily = MusicSans,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                ),
            )

            when (val current = phase) {
                MusicRecognitionPhase.AskPermission -> PermissionExplanation(
                    onAllow = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                    onNotNow = onDismiss,
                )

                MusicRecognitionPhase.Listening -> ListeningContent(onCancel = onDismiss)

                is MusicRecognitionPhase.Done -> when (val outcome = current.outcome) {
                    is MusicRecognitionOutcome.Found -> MatchResult(
                        match = outcome.match,
                        onSearch = { onResult(outcome.match.title, outcome.match.artist) },
                        onTryAgain = ::retry,
                    )

                    else -> ErrorResult(
                        copy = recognitionErrorCopy(outcome),
                        onAction = ::retry,
                    )
                }
            }
        }
    }
}

private sealed interface MusicRecognitionPhase {
    data object AskPermission : MusicRecognitionPhase
    data object Listening : MusicRecognitionPhase
    data class Done(val outcome: MusicRecognitionOutcome) : MusicRecognitionPhase
}

/**
 * A flat charcoal state card: a small icon tile, a one-line plain title, one sentence of
 * explanation, and whatever next-step controls the caller places in [content].
 */
@Composable
internal fun MusicStateCard(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    background: Color = MusicPalette.surface,
    iconTint: Color = MusicPalette.text,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(24.dp)))
            .background(background)
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(musicCorner(12.dp)))
                    .background(MusicPalette.surfaceRaised),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = MusicPalette.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = body,
                    color = MusicPalette.textSecondary,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                )
            }
        }
        content()
    }
}

/** A pill button at least 44dp tall. [primary] is the white next step; otherwise it is a quiet secondary. */
@Composable
internal fun MusicStatePill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    icon: ImageVector? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val background = when {
        primary -> MusicPalette.text
        focused -> MusicPalette.surfaceFocused
        else -> MusicPalette.surfaceRaised
    }
    val contentColor = if (primary) MusicPalette.background else MusicPalette.text
    Row(
        modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(50))
            .background(background)
            .border(
                2.dp,
                if (focused) MusicPalette.accent else Color.Transparent,
                RoundedCornerShape(50),
            )
            .onFocusChanged { focused = it.isFocused }
            .semantics { role = Role.Button }
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        icon?.let {
            Icon(
                imageVector = it,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            text = label,
            color = contentColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PermissionExplanation(
    onAllow: () -> Unit,
    onNotNow: () -> Unit,
) {
    MusicStateCard(
        icon = Icons.Filled.Mic,
        title = stringResource(Res.string.music_recognition_explain_heading),
        body = stringResource(Res.string.music_recognition_explain_body),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MusicStatePill(
                label = stringResource(Res.string.music_recognition_allow),
                onClick = onAllow,
                primary = true,
            )
            MusicStatePill(
                label = stringResource(Res.string.music_recognition_not_now),
                onClick = onNotNow,
            )
        }
    }
}

@Composable
private fun ListeningContent(onCancel: () -> Unit) {
    MusicRecognitionPulse()
    Text(
        text = stringResource(Res.string.music_recognition_listening),
        style = TextStyle(
            color = MusicPalette.text,
            fontFamily = MusicSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
        ),
    )
    Text(
        text = stringResource(Res.string.music_recognition_listening_hint),
        style = TextStyle(
            color = MusicPalette.textSecondary,
            fontFamily = MusicSans,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        ),
    )
    MusicStatePill(
        label = stringResource(Res.string.music_recognition_cancel),
        onClick = onCancel,
    )
}

@Composable
private fun MatchResult(
    match: MusicRecognitionMatch,
    onSearch: () -> Unit,
    onTryAgain: () -> Unit,
) {
    MusicArtwork(
        url = match.coverUrl,
        modifier = Modifier.size(132.dp),
        cornerRadius = 16.dp,
    )
    Text(
        text = match.title,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        style = TextStyle(
            color = MusicPalette.text,
            fontFamily = MusicSans,
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp,
            textAlign = TextAlign.Center,
        ),
    )
    if (match.artist.isNotBlank()) {
        Text(
            text = match.artist,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                color = MusicPalette.textSecondary,
                fontFamily = MusicSans,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
            ),
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MusicStatePill(
            label = stringResource(Res.string.music_recognition_search),
            onClick = onSearch,
            primary = true,
        )
        MusicStatePill(
            label = stringResource(Res.string.music_recognition_try_again),
            onClick = onTryAgain,
        )
    }
}

/** The plain-words copy for one failed listen. [detail] is the exact message, kept behind "Details". */
private class RecognitionErrorCopy(
    val icon: ImageVector,
    val title: StringResource,
    val body: StringResource,
    val detail: StringResource,
    val action: StringResource,
    val actionIcon: ImageVector?,
    val error: Boolean,
)

private fun recognitionErrorCopy(outcome: MusicRecognitionOutcome): RecognitionErrorCopy = when (outcome) {
    MusicRecognitionOutcome.MicDenied -> RecognitionErrorCopy(
        icon = Icons.Filled.MicOff,
        title = Res.string.music_states_mic_title,
        body = Res.string.music_states_mic_body,
        detail = Res.string.music_recognition_error_mic_denied,
        action = Res.string.music_recognition_allow,
        actionIcon = null,
        error = true,
    )
    MusicRecognitionOutcome.MicUnavailable -> RecognitionErrorCopy(
        icon = Icons.Filled.Mic,
        title = Res.string.music_states_mic_busy_title,
        body = Res.string.music_states_mic_busy_body,
        detail = Res.string.music_recognition_error_mic_unavailable,
        action = Res.string.music_recognition_try_again,
        actionIcon = null,
        error = false,
    )
    MusicRecognitionOutcome.NoNetwork -> RecognitionErrorCopy(
        icon = Icons.Filled.WifiOff,
        title = Res.string.music_states_offline_title,
        body = Res.string.music_states_offline_body,
        detail = Res.string.music_recognition_error_no_network,
        action = Res.string.music_recognition_try_again,
        actionIcon = null,
        error = false,
    )
    MusicRecognitionOutcome.NoMatch -> RecognitionErrorCopy(
        icon = Icons.Filled.Search,
        title = Res.string.music_states_nomatch_title,
        body = Res.string.music_states_nomatch_body,
        detail = Res.string.music_recognition_error_no_match,
        action = Res.string.music_states_listen_again,
        actionIcon = Icons.Filled.Mic,
        error = false,
    )
    MusicRecognitionOutcome.ServiceBusy -> RecognitionErrorCopy(
        icon = Icons.Filled.Schedule,
        title = Res.string.music_states_busy_title,
        body = Res.string.music_states_busy_body,
        detail = Res.string.music_recognition_error_busy,
        action = Res.string.music_recognition_try_again,
        actionIcon = null,
        error = false,
    )
    MusicRecognitionOutcome.ServiceUnavailable -> RecognitionErrorCopy(
        icon = Icons.Filled.Warning,
        title = Res.string.music_states_unavailable_title,
        body = Res.string.music_states_unavailable_body,
        detail = Res.string.music_recognition_error_unavailable,
        action = Res.string.music_recognition_try_again,
        actionIcon = null,
        error = false,
    )
    MusicRecognitionOutcome.Failed,
    is MusicRecognitionOutcome.Found -> RecognitionErrorCopy(
        icon = Icons.Filled.Warning,
        title = Res.string.music_states_failed_title,
        body = Res.string.music_states_failed_body,
        detail = Res.string.music_recognition_error_failed,
        action = Res.string.music_recognition_try_again,
        actionIcon = null,
        error = false,
    )
}

@Composable
private fun ErrorResult(
    copy: RecognitionErrorCopy,
    onAction: () -> Unit,
) {
    var showDetails by remember(copy) { mutableStateOf(false) }
    MusicStateCard(
        icon = copy.icon,
        title = stringResource(copy.title),
        body = stringResource(copy.body),
        background = if (copy.error) MusicStateErrorColor else MusicPalette.surface,
        iconTint = if (copy.error) MusicPalette.error else MusicPalette.text,
    ) {
        MusicStatePill(
            label = stringResource(copy.action),
            onClick = onAction,
            primary = true,
            icon = copy.actionIcon,
        )
        Row(
            Modifier
                .heightIn(min = 44.dp)
                .clickable { showDetails = !showDetails }
                .semantics { role = Role.Button },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(
                    if (showDetails) Res.string.music_states_hide_details else Res.string.music_states_details
                ),
                color = MusicPalette.textSecondary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = MusicPalette.textSecondary,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = if (showDetails) 180f else 0f },
            )
        }
        if (showDetails) {
            Text(
                text = stringResource(copy.detail),
                color = MusicPalette.textMuted,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
        }
    }
}

@Composable
private fun MusicRecognitionPulse() {
    val motionScale = LocalMotionScale.current
    val motionOn = motionScale > 0f
    val transition = rememberInfiniteTransition(label = "music_recognition_pulse")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (motionOn) motionDuration(1600, motionScale) else 1600,
                easing = LinearEasing,
            ),
            repeatMode = RepeatMode.Restart,
        ),
        label = "music_recognition_pulse_progress",
    )

    Box(modifier = Modifier.size(140.dp), contentAlignment = Alignment.Center) {
        // With Music animation off the rings stay hidden and the mic sits still.
        if (motionOn) {
            repeat(3) { ring ->
                val ringPhase = (progress + ring / 3f) % 1f
                Box(
                    modifier = Modifier
                        .size(140.dp)
                        .graphicsLayer {
                            scaleX = 0.35f + 0.65f * ringPhase
                            scaleY = scaleX
                            alpha = 1f - ringPhase
                        }
                        .background(MusicPalette.accent.copy(alpha = 0.35f), CircleShape),
                )
            }
        }
        Box(
            modifier = Modifier
                .size(64.dp)
                .background(MusicPalette.accentPurple, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Filled.Mic,
                contentDescription = null,
                tint = MusicPalette.text,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}
