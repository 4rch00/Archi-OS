package com.nuvio.app.music

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** The space above each section of the new Home. */
internal val HomeSectionGap = 30.dp

/** Height of the pinned title block: the "Home" title and the line under it. */
internal val HomePinnedHeaderHeight = 84.dp

/** One entry of the Home list: a stable key, the name the pinned header shows while it scrolls under it, and its content. */
internal class HomeBlock(
    val key: String,
    val title: String?,
    val content: @Composable () -> Unit,
)

/**
 * A section heading: an optional small [label] over the title (or an [avatarUrl] before it), a chevron
 * when [onOpen] opens a full page, an optional [subtitle] under it and a dim [note] on the right.
 */
@Composable
internal fun HomeSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    labelCaps: Boolean = false,
    avatarUrl: String? = null,
    subtitle: String? = null,
    note: String? = null,
    onOpen: (() -> Unit)? = null,
) {
    val openLabel = stringResource(Res.string.music_section_open, title)
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = HomeSideInset)
            .semantics { heading() },
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!avatarUrl.isNullOrBlank()) {
            MusicArtwork(
                url = avatarUrl,
                modifier = Modifier.size(40.dp),
                cornerRadius = 20.dp,
                iconSize = 18.dp,
                artworkPx = 160,
            )
            Spacer(Modifier.size(12.dp))
        }
        Column(Modifier.weight(1f)) {
            if (!label.isNullOrBlank()) {
                Text(
                    text = if (labelCaps) label.uppercase() else label,
                    color = MusicPalette.textMuted,
                    fontSize = if (labelCaps) 12.sp else 14.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = if (labelCaps) 0.8.sp else (-0.2).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                Modifier
                    .then(
                        if (onOpen != null) {
                            Modifier
                                .heightIn(min = 44.dp)
                                .clip(RoundedCornerShape(musicCorner(12.dp)))
                                .semantics {
                                    role = Role.Button
                                    contentDescription = openLabel
                                }
                                .clickable(onClick = onOpen)
                        } else {
                            Modifier
                        }
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = title,
                    color = MusicPalette.text,
                    fontFamily = MusicDisplay,
                    fontSize = 22.sp,
                    lineHeight = 27.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.7).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (onOpen != null) {
                    Icon(
                        Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = MusicPalette.textSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = MusicPalette.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!note.isNullOrBlank()) {
            Spacer(Modifier.size(12.dp))
            Text(
                text = note,
                color = MusicPalette.textMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** What every section shares: the gap above, the heading, and the body under it. */
@Composable
private fun HomeSectionFrame(
    title: String,
    label: String?,
    labelCaps: Boolean,
    avatarUrl: String?,
    subtitle: String?,
    note: String?,
    onOpen: (() -> Unit)?,
    topPadding: Dp,
    body: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = topPadding)) {
        HomeSectionHeader(
            title = title,
            label = label,
            labelCaps = labelCaps,
            avatarUrl = avatarUrl,
            subtitle = subtitle,
            note = note,
            onOpen = onOpen,
        )
        Spacer(Modifier.height(12.dp))
        body()
    }
}

/** A section of big square cards. [leading] is an extra first card (the Liked tile). */
@Composable
internal fun HomeSquareSection(
    title: String,
    items: List<MusicHomeCardItem>,
    onClick: (Int) -> Unit,
    label: String? = null,
    labelCaps: Boolean = false,
    avatarUrl: String? = null,
    subtitle: String? = null,
    note: String? = null,
    onOpen: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
) {
    HomeSectionFrame(title, label, labelCaps, avatarUrl, subtitle, note, onOpen, HomeSectionGap) {
        HomeSquareCardRow(items = items, onClick = onClick, leading = leading)
    }
}

/** A section of paged three-row lists, with rank numbers when [ranked]. */
@Composable
internal fun HomePagedSection(
    title: String,
    items: List<MusicHomeCardItem>,
    onClick: (Int) -> Unit,
    ranked: Boolean = false,
    label: String? = null,
    labelCaps: Boolean = false,
    subtitle: String? = null,
    note: String? = null,
    onOpen: (() -> Unit)? = null,
) {
    HomeSectionFrame(title, label, labelCaps, null, subtitle, note, onOpen, HomeSectionGap) {
        HomePagedList(items = items, onClick = onClick, ranked = ranked)
    }
}

/** A section of wide 16:9 cards. */
@Composable
internal fun HomeWideSection(
    title: String,
    items: List<MusicHomeCardItem>,
    onClick: (Int) -> Unit,
    label: String? = null,
    subtitle: String? = null,
    onOpen: (() -> Unit)? = null,
) {
    HomeSectionFrame(title, label, false, null, subtitle, null, onOpen, HomeSectionGap) {
        HomeWideCardRow(items = items, onClick = onClick)
    }
}

/** A section of open artwork with a year line, for new releases. */
@Composable
internal fun HomeArtworkSection(
    title: String,
    items: List<MusicHomeCardItem>,
    onClick: (Int) -> Unit,
    label: String? = null,
) {
    HomeSectionFrame(title, label, false, null, null, null, null, HomeSectionGap) {
        HomeArtworkRow(items = items, onClick = onClick)
    }
}

/**
 * The pinned title block over the list: a large "Home", the name of the section scrolling under it
 * (with a chevron), the identify button at the right, and a black fade behind them that grows in as the
 * page scrolls. The fade is [scrim], read at draw time so scrolling does not recompose this.
 */
@Composable
internal fun MusicHomePinnedHeader(
    sectionLabel: String?,
    scrim: () -> Float,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Box(modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(HomePinnedHeaderHeight + 30.dp)
                .graphicsLayer { alpha = scrim() }
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.95f),
                        0.62f to Color.Black.copy(alpha = 0.80f),
                        1f to Color.Transparent,
                    )
                )
        )
        Row(
            Modifier
                .fillMaxWidth()
                .height(HomePinnedHeaderHeight)
                .padding(start = HomeSideInset, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Text(
                    text = stringResource(Res.string.music_homex_title_home),
                    color = MusicPalette.text,
                    fontFamily = MusicDisplay,
                    fontSize = 32.sp,
                    lineHeight = 36.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-1.2).sp,
                    maxLines = 1,
                    modifier = Modifier.semantics { heading() }
                )
                Crossfade(
                    targetState = sectionLabel,
                    animationSpec = motionTween<Float>(220),
                    label = "homeSectionLabel",
                ) { name ->
                    Row(
                        Modifier.height(20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (name != null) {
                            Text(
                                text = name,
                                color = MusicPalette.textSecondary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Icon(
                                Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = MusicPalette.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
            if (trailing != null) trailing()
        }
    }
}

/** A small round button in the pinned header that opens song recognition. A match opens Search for it. */
@Composable
internal fun HomeIdentifyButton(onIdentify: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = stringResource(Res.string.music_recognition_title)
    val shape = CircleShape
    Box(
        Modifier
            .size(48.dp)
            .clip(shape)
            .background(Color.Black.copy(alpha = 0.55f))
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .homeFocusRing(shape)
            .clickable { open = true },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Default.Mic,
            contentDescription = null,
            tint = MusicPalette.text,
            modifier = Modifier.size(22.dp)
        )
    }
    if (open) {
        MusicRecognitionSheet(
            onResult = { title, artist ->
                open = false
                onIdentify(listOf(title, artist).filter { it.isNotBlank() }.joinToString(" "))
            },
            onDismiss = { open = false }
        )
    }
}

/** The ghost pill at the foot of Home that opens Customize Home. */
@Composable
internal fun HomeCustomizeEntry(label: String, topPadding: Dp, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(Modifier.fillMaxWidth().padding(top = topPadding), contentAlignment = Alignment.Center) {
        // The touch target is 44 dp tall; the pill itself is 40 dp.
        Box(
            Modifier
                .heightIn(min = 44.dp)
                .musicPressScale(interaction, 0.95f)
                .clip(CircleShape)
                .semantics { role = Role.Button }
                .homeFocusRing(CircleShape)
                .clickable(
                    interactionSource = interaction,
                    indication = LocalIndication.current,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center
        ) {
            Row(
                Modifier
                    .height(40.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
                    .padding(horizontal = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Default.Tune,
                    contentDescription = null,
                    tint = MusicPalette.text,
                    modifier = Modifier.size(19.dp)
                )
                Text(text = label, color = MusicPalette.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
