package com.nuvio.app.music

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/*
 * Shared pieces of the Music section's wide layouts (tablets, landscape phones and TVs): the width
 * limits, a centring wrapper, and the pill, button and header components the wide Library uses.
 * Every control has a visible focus ring, so a remote or keyboard always shows where it is.
 */

/** Longest a single-column list (Liked, Downloads, Imported) grows on a wide window. */
internal val MusicWideListMaxWidth = 720.dp

/** Longest the two-column Songs list grows. */
internal val MusicWideSongsMaxWidth = 1120.dp

/** Longest the cover grids grow. */
internal val MusicWideGridMaxWidth = 1280.dp

/** The width of a playlist page on a wide window. */
internal val MusicWidePlaylistMaxWidth = 640.dp

/** The narrowest a cover tile in the Library grids is: about 150 dp, so a landscape phone fits a few across. */
internal val MusicWideTileMinWidth = 150.dp

/** The card corner used for covers and tiles, the same as the phone Library. */
internal val MusicWideCoverCorner = 24.dp

/** Puts [content] in a column no wider than [maxWidth], centred at the top of the space it is given. */
@Composable
internal fun MusicWideCentered(
    maxWidth: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = maxWidth).fillMaxSize()) { content() }
    }
}

/**
 * Fades the left and right [edge] of whatever is drawn, so a page that paints its own wash (the
 * playlist page) does not end in a hard line when it sits in a centred column.
 */
internal fun Modifier.musicWideEdgeFade(edge: Dp = 16.dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        if (size.width > 0f) {
            val fraction = (edge.toPx() / size.width).coerceIn(0f, 0.49f)
            drawRect(
                brush = Brush.horizontalGradient(
                    0f to Color.Transparent,
                    fraction to Color.Black,
                    1f - fraction to Color.Black,
                    1f to Color.Transparent
                ),
                blendMode = BlendMode.DstIn
            )
        }
    }

/** True on an Android TV or other device driven by a remote, where focus must start inside a page. */
@Composable
internal fun rememberMusicWideRemoteInput(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        val leanback = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        val ui = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        leanback || ui?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }
}

/**
 * Moves focus to [requester] once, a frame after the page appears, when a remote is in use. Touch
 * devices skip it so no control shows a focus ring that nobody asked for.
 */
@Composable
internal fun MusicWideInitialFocus(requester: FocusRequester, key: Any? = Unit) {
    val remote = rememberMusicWideRemoteInput()
    LaunchedEffect(key) {
        if (!remote) return@LaunchedEffect
        withFrameNanos { }
        runCatching { requester.requestFocus() }
    }
}

/**
 * One section pill. In the column on the left ([vertical]) it fills the width and shows a count at
 * the end; in the row on top it is just its label. The selected pill is white, as on the phone.
 */
@Composable
internal fun MusicWideNavPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    count: Int? = null,
    vertical: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = CircleShape
    Row(
        modifier
            .then(if (vertical) Modifier.fillMaxWidth() else Modifier)
            .heightIn(min = if (vertical) 52.dp else 44.dp)
            .clip(shape)
            .background(
                when {
                    selected -> Color.White
                    focused -> MusicPalette.surfaceFocused
                    else -> MusicPalette.surfaceRaised
                }
            )
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .semantics {
                role = Role.Tab
                this.selected = selected
            }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = if (vertical) 20.dp else 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            color = if (selected) MusicPalette.background else MusicPalette.text,
            fontSize = if (vertical) 15.sp else 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = if (vertical) Modifier.weight(1f) else Modifier
        )
        if (vertical && count != null) {
            Text(
                text = count.toString(),
                color = if (selected) MusicPalette.background.copy(alpha = 0.6f) else MusicPalette.textMuted,
                fontSize = 13.sp,
                maxLines = 1
            )
        }
    }
}

/** A round 48 dp icon button with a focus ring. [description] is read by screen readers. */
@Composable
internal fun MusicWideIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MusicPalette.text,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(if (focused) MusicPalette.surfaceFocused else Color.Transparent)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, CircleShape)
            .semantics {
                role = Role.Button
                contentDescription = description
            }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    }
}

/** A pill with an icon and a label: white when [primary], charcoal otherwise. */
@Composable
internal fun MusicWideActionPill(
    label: String,
    icon: ImageVector,
    primary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(
                when {
                    primary -> MusicPalette.text
                    focused -> MusicPalette.surfaceFocused
                    else -> MusicPalette.surfaceRaised
                }
            )
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, CircleShape)
            .semantics { role = Role.Button }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (primary) MusicPalette.background else MusicPalette.text,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            color = if (primary) MusicPalette.background else MusicPalette.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

/**
 * A back button with a big title and a line under it, shared by the pages opened from a tile. On a
 * remote the Back button takes focus as the page opens, so the D-pad is inside the new page.
 */
@Composable
internal fun MusicWideSubPageHeader(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    backFocus: FocusRequester,
) {
    val backLabel = stringResource(Res.string.action_back)
    var focused by remember { mutableStateOf(false) }
    MusicWideInitialFocus(backFocus)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(if (focused) MusicPalette.surfaceFocused else MusicPalette.surfaceRaised)
                .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, CircleShape)
                .semantics {
                    role = Role.Button
                    contentDescription = backLabel
                }
                .focusRequester(backFocus)
                .onFocusChanged { focused = it.isFocused }
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = null,
                tint = MusicPalette.text,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(
                text = title,
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 32.sp,
                lineHeight = 34.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-1.44).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(text = subtitle, color = MusicPalette.textSecondary, fontSize = 14.sp)
        }
    }
}

/** The empty-state card: a flat charcoal card with a bold line and one plain sentence. */
@Composable
internal fun MusicWideEmpty(text: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 10.dp)
            .clip(RoundedCornerShape(musicCorner(24.dp)))
            .background(MusicPalette.surface)
            .padding(16.dp)
    ) {
        Text(
            text = stringResource(Res.string.music_lib_empty_title),
            color = MusicPalette.text,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = text,
            color = MusicPalette.textSecondary,
            fontSize = 14.sp,
            lineHeight = 20.sp
        )
    }
}

/** "1 song" or "12 songs". */
@Composable
internal fun musicWideSongCount(count: Int): String =
    if (count == 1) {
        stringResource(Res.string.music_lib_song_count_one)
    } else {
        stringResource(Res.string.music_lib_song_count, count)
    }
