package com.nuvio.app.music

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import coil3.compose.AsyncImage
import android.content.Context
import android.media.AudioManager
import android.os.Build
import kotlin.math.roundToInt
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_more_volume
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One row of the player's More sheet. A row with [checked] set is a switch: it shows the on or off
 * state at the right and [onClick] flips it.
 */
internal data class MoreSheetItem(
    val icon: ImageVector,
    val title: String,
    val detail: String,
    val onClick: () -> Unit,
) {
    var checked: Boolean? = null

    /** A plain action shown as a large tile in the grid at the top of the sheet rather than as a row. */
    var tile: Boolean = false
}

/** Marks this item to be shown as a tile in the sheet's grid. Use it only for actions, not switches. */
internal fun MoreSheetItem.asTile(): MoreSheetItem = also { it.tile = true }

/** A More sheet row that is a switch. */
internal fun moreSheetToggle(
    icon: ImageVector,
    title: String,
    detail: String,
    checked: Boolean,
    onClick: () -> Unit,
): MoreSheetItem = MoreSheetItem(icon, title, detail, onClick).also { it.checked = checked }

/**
 * The frame every Now Playing sheet shares: a dimmed scrim, and a charcoal sheet with a 34 dp top
 * radius and a grabber that rises on a spring (1.0, 350) and falls away when dismissed. With
 * animations off it just appears. Tapping the scrim, dragging down or going back closes it.
 *
 * [content] receives a function that closes the sheet with its exit animation.
 */
@Composable
internal fun NpSheetHost(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    firstFocus: FocusRequester? = null,
    content: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val scale = LocalMotionScale.current
    val chrome = rememberSheetChrome()
    var shown by remember { mutableStateOf(false) }
    var sheetHeight by remember { mutableStateOf(0f) }
    var drag by remember { mutableStateOf(0f) }
    val progress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = motionSpring(dampingRatio = 1f, stiffness = 350f),
        label = "npSheet"
    )
    LaunchedEffect(Unit) {
        shown = true
        delay(60)
        if (firstFocus != null) runCatching { firstFocus.requestFocus() }
    }
    fun close() {
        scope.launch {
            shown = false
            delay(motionDuration(240, scale).toLong())
            onDismiss()
        }
    }
    BackHandler { close() }

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    BoxWithConstraints(modifier.fillMaxSize()) {
        val maxSheetHeight = maxHeight * 0.92f
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = chrome.scrim * progress))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = ::close
                )
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .heightIn(max = maxSheetHeight)
                .onSizeChanged { sheetHeight = it.height.toFloat() }
                .graphicsLayer {
                    alpha = if (sheetHeight > 0f) 1f else 0f
                    translationY = (1f - progress) * sheetHeight + drag
                }
                .draggable(
                    state = rememberDraggableState { delta -> drag = (drag + delta).coerceAtLeast(0f) },
                    orientation = Orientation.Vertical,
                    onDragStopped = { velocity ->
                        if (drag > sheetHeight * 0.3f || velocity > 1400f) {
                            close()
                        } else {
                            animate(drag, 0f, animationSpec = spring(dampingRatio = 1f, stiffness = 400f)) { v, _ -> drag = v }
                        }
                    }
                )
                .clip(RoundedCornerShape(topStart = chrome.corner, topEnd = chrome.corner))
                .background(chrome.surface)
                .then(
                    if (chrome.stroke > 0.dp) {
                        Modifier.border(chrome.stroke, chrome.strokeColor, RoundedCornerShape(topStart = chrome.corner, topEnd = chrome.corner))
                    } else {
                        Modifier
                    }
                )
                .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = maxOf(30.dp, navBottom))
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(44.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.3f))
            )
            Spacer(Modifier.height(16.dp))
            content(::close)
        }
    }
}

/** The title and the one-line subtitle at the top of a sheet (`h4` and `p`). */
@Composable
internal fun NpSheetHeader(title: String, subtitle: String?, modifier: Modifier = Modifier) {
    val chrome = rememberSheetChrome()
    Column(modifier.fillMaxWidth()) {
        Text(
            text = title,
            color = chrome.ink,
            fontFamily = MusicDisplay,
            fontSize = 22.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.88).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                color = chrome.ink.copy(alpha = 0.58f),
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp)
            )
        }
    }
}

/**
 * The player's More sheet. Actions marked [asTile] sit in a two-column grid of large flat tiles at the top (icon at
 * the top left, label at the bottom left); every other item is a row below. With [coverUrl] the header shows the
 * song's cover, and with [showVolume] a card with this phone's name and a volume slider closes the sheet.
 */
@Composable
internal fun MusicMoreSheet(
    title: String,
    subtitle: String,
    items: List<MoreSheetItem>,
    onDismiss: () -> Unit,
    tone: NowPlayingTone? = null,
    coverUrl: String? = null,
    showVolume: Boolean = false,
    headerAction: (@Composable () -> Unit)? = null,
) {
    val firstFocus = remember { FocusRequester() }
    NpSheetHost(onDismiss = onDismiss, firstFocus = firstFocus) { close ->
        Row(
            Modifier.npRise(0, baseDelayMs = 110, stepMs = 30, distance = 12.dp, durationMs = 320, blur = false),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (coverUrl != null) {
                AsyncImage(
                    model = coverUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(musicCorner(14.dp)))
                        .background(NpColors.Chip)
                )
            }
            NpSheetHeader(title = title, subtitle = subtitle, modifier = Modifier.weight(1f))
            headerAction?.invoke()
        }
        Spacer(Modifier.height(14.dp))
        val menu = rememberMenuChrome()
        val tiles = items.filter { it.tile }
        val rows = items.filter { !it.tile }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            tiles.chunked(menu.columns).forEachIndexed { rowIndex, pair ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = menu.gap),
                    horizontalArrangement = Arrangement.spacedBy(menu.gap)
                ) {
                    pair.forEachIndexed { col, item ->
                        NpSheetTile(
                            icon = item.icon,
                            title = item.title,
                            modifier = Modifier
                                .weight(1f)
                                .npRise(rowIndex * menu.columns + col + 1, baseDelayMs = 110, stepMs = 30, distance = 12.dp, durationMs = 320, blur = false)
                                .then(if (rowIndex == 0 && col == 0) Modifier.focusRequester(firstFocus) else Modifier),
                            onClick = {
                                item.onClick()
                                close()
                            }
                        )
                    }
                    repeat(menu.columns - pair.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            if (showVolume) {
                NpVolumeCard(Modifier.padding(bottom = 6.dp))
            }
            rows.forEachIndexed { index, item ->
                NpSheetRow(
                    icon = item.icon,
                    title = item.title,
                    detail = item.detail,
                    checked = item.checked,
                    tone = tone,
                    modifier = Modifier
                        .npRise(index + tiles.size + 1, baseDelayMs = 110, stepMs = 30, distance = 12.dp, durationMs = 320, blur = false)
                        .then(if (tiles.isEmpty() && index == 0) Modifier.focusRequester(firstFocus) else Modifier),
                    onClick = {
                        item.onClick()
                        // a switch stays open so the new state can be seen
                        if (item.checked == null) close()
                    }
                )
            }
        }
    }
}

/** A large flat tile: the icon at the top left, the label at the bottom left. At least 112 dp tall. */
@Composable
internal fun NpSheetTile(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val menu = rememberMenuChrome()
    val shape = RoundedCornerShape(menu.corner)
    Column(
        modifier
            .heightIn(min = 112.dp)
            .clip(shape)
            .background(if (pressed) (menu.activeFill ?: NpColors.Pill) else (menu.fill ?: NpColors.Card))
            .then(if (menu.stroke > 0.dp) Modifier.border(menu.stroke, menu.strokeColor, shape) else Modifier)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Icon(icon, contentDescription = null, tint = menu.ink, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(20.dp))
        Text(
            text = title,
            color = menu.labelColor,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** The phone's media volume: its name, and a slider that sets the music stream volume. */
@Composable
internal fun NpVolumeCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val audio = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val max = remember(audio) { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var level by remember(audio) { mutableStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()) }
    val label = stringResource(Res.string.music_more_volume)
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(20.dp)))
            .background(NpColors.Card)
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(Icons.Default.VolumeUp, contentDescription = null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(24.dp))
            Text(
                text = Build.MODEL,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Slider(
            value = level,
            onValueChange = {
                level = it
                runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, it.roundToInt(), 0) }
            },
            valueRange = 0f..max.toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White,
                inactiveTrackColor = Color.White.copy(alpha = 0.18f),
            ),
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = label }
        )
    }
}

/** A row in a sheet (`.mr`): 62 dp tall, 18 dp radius, a 24 dp glyph and two lines of text. */
@Composable
internal fun NpSheetRow(
    icon: ImageVector?,
    title: String,
    detail: String?,
    modifier: Modifier = Modifier,
    checked: Boolean? = null,
    tone: NowPlayingTone? = null,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    var focused by remember { mutableStateOf(false) }
    val sheet = rememberSheetChrome()
    val shape = RoundedCornerShape(sheet.rowCorner)
    val base = modifier
        .fillMaxWidth()
        .heightIn(min = 62.dp)
        .clip(shape)
        .background(if (pressed) NpColors.Chip else sheet.rowSurface)
        .border(2.dp, if (focused) Color.White else Color.Transparent, shape)
        .onFocusChanged { focused = it.isFocused }
    val interactive = if (checked != null) {
        base.toggleable(
            value = checked,
            interactionSource = source,
            indication = null,
            role = Role.Switch,
            onValueChange = { onClick() }
        )
    } else {
        base.clickable(
            interactionSource = source,
            indication = null,
            role = Role.Button,
            onClick = onClick
        )
    }
    Row(
        interactive.padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = sheet.ink.copy(alpha = 0.85f),
                modifier = Modifier.size(24.dp)
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = sheet.ink,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!detail.isNullOrBlank()) {
                Text(
                    text = detail,
                    color = sheet.ink.copy(alpha = 0.58f),
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (checked != null) {
            NpSwitch(on = checked, onColor = tone?.toggleOn ?: sheet.accent ?: MusicPalette.accent)
        }
    }
}

/** The 50 by 30 dp switch (`.tg`): a 24 dp white knob that slides over a charcoal or song-colour track. */
@Composable
internal fun NpSwitch(on: Boolean, onColor: Color, modifier: Modifier = Modifier) {
    val track by animateColorAsState(
        targetValue = if (on) onColor else NpColors.ToggleOff,
        animationSpec = motionTween(220),
        label = "npSwitchTrack"
    )
    val knobX by animateDpAsState(
        targetValue = if (on) 23.dp else 3.dp,
        animationSpec = motionTween(260, NpEmphasized),
        label = "npSwitchKnob"
    )
    Box(
        modifier
            .size(width = 50.dp, height = 30.dp)
            .clip(CircleShape)
            .background(track)
    ) {
        Box(
            Modifier
                .offset(x = knobX, y = 3.dp)
                .size(24.dp)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

/**
 * A short message with one action, shown for six seconds (`.snack`). Used to let someone take back
 * "Don't recommend" or a removal from the queue without a confirmation dialog first. It sits above the
 * player's transport, 176 dp up from the bottom edge.
 */
@Composable
internal fun MusicUndoBar(
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    onTimeout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(message) {
        delay(6_000)
        onTimeout()
    }
    val arrive = remember { Animatable(0f) }
    val spec = motionSpring<Float>(0.8f, 400f)
    LaunchedEffect(message) {
        arrive.snapTo(0f)
        arrive.animateTo(1f, spec)
    }
    Box(
        modifier
            .fillMaxSize()
            .padding(start = 12.dp, end = 12.dp, bottom = 176.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .heightIn(min = 56.dp)
                .graphicsLayer {
                    val t = arrive.value
                    alpha = t.coerceIn(0f, 1f)
                    translationY = (1f - t) * 24.dp.toPx()
                }
                .clip(RoundedCornerShape(musicCorner(20.dp)))
                .background(NpColors.SnackBackground)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .padding(start = 18.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = message,
                color = NpColors.SnackText,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Box(
                Modifier
                    .height(44.dp)
                    .clip(RoundedCornerShape(musicCorner(14.dp)))
                    .semantics { role = Role.Button }
                    .clickable(onClick = onAction)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = actionLabel,
                    color = NpColors.SnackAction,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }
    }
}
